"""Select a BoardgamePlatform JAR on an existing Ubuntu/Docker installation."""
import argparse
import contextlib
import hashlib
import json
import os
from pathlib import Path
import re
import secrets
import shutil
import sqlite3
import subprocess
import sys
import tempfile
import time
import zipfile
from datetime import datetime, timezone
from urllib.parse import urlsplit


BASE = Path("/opt/boardgame")
DATA = BASE / "data"
RECORDS = BASE / "backups" / "app-releases"
UPLOADS = Path("/root")
APP, EDGE = "boardgame-app", "boardgame-edge"
LABEL = "io.boardgame.release"


def require(condition, message):
    if not condition:
        raise RuntimeError(message)


def run(*args):
    return subprocess.check_output(args, text=True).strip()


def inspect(name):
    return json.loads(run("docker", "container", "inspect", name))[0]


def digest(path):
    with path.open("rb") as stream:
        return hashlib.file_digest(stream, "sha256").hexdigest()


def installed(container):
    mounts = {item["Destination"]: Path(item["Source"]) for item in container["Mounts"]}
    require(mounts.get("/data") == DATA, "Unexpected data mount. Check docker inspect.")
    jar = mounts["/app.jar"]
    version = container["Config"]["Labels"].get(LABEL, "")
    require(re.fullmatch(r"[0-9a-f]{16}", version) and jar == BASE / "app" / version / "app.jar",
            "Unexpected application mount or release label.")
    sha = digest(jar)
    require(sha.startswith(version), "The installed JAR differs from its release label.")
    return sha


def public_origin(container):
    env = dict(entry.split("=", 1) for entry in container["Config"]["Env"] if "=" in entry)
    origin = env["PUBLIC_ORIGIN"]
    require(env.get("SPRING_PROFILES_ACTIVE") == "cloud" and
            re.fullmatch(r"https://[a-zA-Z0-9.-]+", origin), "Expected the project's cloud profile and HTTPS origin.")
    return origin


def health(origin=None):
    args = ["curl", "-fs", "--noproxy", "*", "--max-time", "4"]
    if origin:
        args += ["--connect-to", f"{urlsplit(origin).hostname}:443:127.0.0.1:443"]
    url = origin or "http://127.0.0.1:18080"
    body = json.loads(run(*args, url + "/health"))
    require(body.get("ok") is True and body.get("backend") == "boardgame-platform-java", "Unexpected /health response.")
    if origin:
        session = json.loads(run(*args, url + "/api/session"))
        require(session.get("public") is True and origin in session.get("local", []), "Unexpected public invitation URL.")


def wait_for_service(origin=None):
    for attempt in range(35):
        try:
            health(origin)
            return
        except (subprocess.CalledProcessError, ValueError, RuntimeError):
            if attempt == 34:
                raise
            time.sleep(1)


def check_database(directory):
    path = directory / "platform.sqlite"
    require(path.is_file() and path.stat().st_size > 0, "Expected a non-empty platform.sqlite.")
    url = path.as_uri() + "?mode=ro"
    with contextlib.closing(sqlite3.connect(url, uri=True)) as db:
        require(db.execute("PRAGMA quick_check").fetchall() == [("ok",)], "SQLite quick_check failed.")


def snapshot_versions(directory):
    url = (directory / "platform.sqlite").as_uri() + "?mode=ro"
    with contextlib.closing(sqlite3.connect(url, uri=True)) as db:
        return db.execute("SELECT game,version,COUNT(*) FROM platform_rooms GROUP BY game,version").fetchall()


def check_compatibility(directory, jar):
    """Both current modules read v1. Older Avalon-only JARs cannot read mixed databases."""
    with zipfile.ZipFile(jar) as bundle:
        modules = {match.group(1) for name in bundle.namelist()
                   if (match := re.fullmatch(r"BOOT-INF/lib/game-(avalon|uno)-[^/]+\.jar", name))}
    for game, version, _ in snapshot_versions(directory):
        require(game in modules and version == 1,
                f"Target JAR cannot read {game} v{version}. Keep a compatible application and the current data.")


def uno_enabled(container):
    return "UNO_CREATE_ENABLED=true" in container["Config"]["Env"]


def copy_directory(source, dest):
    require(not dest.exists(), "Backup destination already exists.")
    run("cp", "-a", "--reflink=auto", "--", source, dest)
    check_database(dest)


def restore_directory(snapshot, record):
    # Both moves are on the data directory's filesystem. Keep displaced data for inspection.
    stash = Path(tempfile.mkdtemp(prefix=".restore-" + record.name + "-", dir=BASE))
    copy_directory(snapshot, stash / "restored")
    if DATA.exists():
        DATA.rename(stash / "displaced")
    (stash / "restored").rename(DATA)
    print("Preserved data directory:", stash, flush=True)


def stop(container):
    if inspect(container)["State"]["Running"]:
        run("docker", "stop", "--time", "30", container)


def restart_policy(container, policy):
    run("docker", "update", "--restart", policy, container)


def rename(container, new_name):
    if inspect(container)["Name"] != "/" + new_name:
        run("docker", "rename", container, new_name)


def held(container_id):
    return "boardgame-held-" + container_id[:12]


def record_for(key):
    require(re.fullmatch(r"[0-9]{8}T[0-9]{6}Z-[0-9a-f]{8}", key), "Use the operation ID printed by deploy.")
    record = RECORDS / key
    return record, json.loads((record / "operation.json").read_text())


def recover(record, op):
    # Only touch the two containers in this operation. Reject stale records.
    require((RECORDS / "latest").read_text() == record.name, "A later operation exists. Check status first.")
    names = run("docker", "ps", "-a", "--no-trunc", "--format", "{{.Names}} {{.ID}}")
    active = dict(line.split() for line in names.splitlines()).get(APP)
    old, new = op["old"], op["new"]
    require(active in (None, old, new), "A different release owns boardgame-app.")
    if (record / "opening").exists():
        require(active == new, "This operation is no longer current.")
        run("docker", "start", new)
        wait_for_service()
        run("docker", "start", EDGE)
        wait_for_service(op["origin"])
        return
    if (record / "recovered").exists():
        require(active == old, "This recovery is no longer current.")
        run("docker", "start", old)
        wait_for_service()
        run("docker", "start", EDGE)
        wait_for_service(op["origin"])
        return
    stop(EDGE)
    stop(new)
    restart_policy(new, "no")
    if (record / "switching").exists():
        stop(old)
        restore_directory(record / "before", record)
    rename(new, held(new))
    rename(old, APP)
    restart_policy(old, "unless-stopped")
    run("docker", "start", old)
    wait_for_service()
    # Write before reopening traffic so retrying recovery will never discard live writes.
    (record / "recovered").touch()
    run("docker", "start", EDGE)
    wait_for_service(op["origin"])


def switch(old, new, origin, snapshot=None):
    require(not inspect(new)["State"]["Running"], "Target container is already running.")
    require(DATA.is_dir() and not DATA.is_symlink() and not DATA.is_mount() and (DATA / "platform.sqlite").is_file(),
            "Expected a local project data directory containing platform.sqlite.")
    if snapshot:
        check_database(snapshot)
    key = datetime.now(timezone.utc).strftime("%Y%m%dT%H%M%SZ-") + secrets.token_hex(4)
    record = RECORDS / key
    record.mkdir(mode=0o700)
    op = {"old": old["Id"], "new": new, "origin": origin}
    (record / "operation.json").write_text(json.dumps(op))
    pointer = record / "latest.tmp"
    pointer.write_text(key)
    pointer.replace(RECORDS / "latest")
    print("OPERATION", key, flush=True)
    try:
        stop(EDGE)
        stop(old["Id"])
        restart_policy(old["Id"], "no")
        copy_directory(DATA, record / "before")
        candidate = inspect(new)
        jar = next(Path(m["Source"]) for m in candidate["Mounts"] if m["Destination"] == "/app.jar")
        check_compatibility(snapshot or record / "before", jar)
        (record / "switching").touch()
        if snapshot:
            restore_directory(snapshot, record)
        rename(old["Id"], held(old["Id"]))
        rename(new, APP)
        restart_policy(new, "unless-stopped")
        run("docker", "start", new)
        wait_for_service()
    except Exception:
        print("Cutover failed before public traffic. Recovering the previous service.", flush=True)
        recover(record, op)
        print("Previous service restored.", flush=True)
        raise
    (record / "opening").touch()
    run("docker", "start", EDGE)
    wait_for_service(origin)
    print("LIVE", installed(inspect(APP)), "OPERATION", key)


def deploy(sha, old, origin, uno=None):
    require(re.fullmatch(r"[0-9a-f]{64}", sha), "Paste the full SHA-256 of the JAR.")
    incoming = UPLOADS / f"avalon-{sha[:16]}.jar"
    require(digest(incoming) == sha, "Uploaded JAR checksum mismatch.")
    require(old["State"]["Running"], "Check status and recover the current service before deploying.")
    health(origin)
    enabled = uno_enabled(old) if uno is None else uno == "on"
    if installed(old) == sha and enabled == uno_enabled(old):
        print("ALREADY LIVE", sha)
        return
    release = BASE / "app" / sha[:16]
    release.mkdir(mode=0o755, exist_ok=True)
    release.chmod(0o755)
    jar = release / "app.jar"
    if not jar.exists():
        with tempfile.NamedTemporaryFile(dir=release, delete=False) as temp:
            staged = Path(temp.name)
        try:
            shutil.copyfile(incoming, staged)
            require(digest(staged) == sha, "Staged JAR checksum mismatch.")
            staged.chmod(0o644)
            staged.replace(jar)
        finally:
            staged.unlink(missing_ok=True)
    require(digest(jar) == sha, "Version directory contains a different JAR.")
    candidate = run("docker", "create", "--name", "boardgame-next-" + secrets.token_hex(6),
                    "--label", f"{LABEL}={sha[:16]}", "--restart", "no",
                    "--network", "host", "--user", old["Config"]["User"], "--read-only",
                    "--cap-drop", "ALL", "--security-opt", "no-new-privileges",
                    "--memory", "1100m", "--tmpfs", "/tmp:rw,exec,nosuid,nodev,size=128m",
                    "--log-opt", "max-size=10m", "--log-opt", "max-file=3",
                    "--mount", f"type=bind,source={jar},target=/app.jar,readonly",
                    "--mount", f"type=bind,source={DATA},target=/data",
                    "-e", "SPRING_PROFILES_ACTIVE=cloud", "-e", "PUBLIC_ORIGIN=" + origin,
                    "-e", "UNO_CREATE_ENABLED=" + str(enabled).lower(),
                    old["Image"], "java", "-Xms64m", "-Xmx512m", "-jar", "/app.jar")
    switch(old, candidate, origin)


def main():
    import fcntl  # Linux host lock, released by the OS when the command exits.
    parser = argparse.ArgumentParser(description=__doc__)
    commands = parser.add_subparsers(dest="action", required=True)
    commands.add_parser("status")
    publish = commands.add_parser("deploy")
    publish.add_argument("sha256")
    publish.add_argument("--uno", choices=("on", "off"), help="Limit only new UNO rooms, including practice.")
    commands.add_parser("recover").add_argument("operation")
    rollback = commands.add_parser("rollback")
    rollback.add_argument("operation")
    rollback.add_argument("--restore-data", action="store_true")
    args = parser.parse_args()
    require(os.geteuid() == 0, "Run on the selected Ubuntu host as root.")
    os.umask(0o077)
    with open("/run/lock/boardgame-app-release.lock", "a") as lock:
        fcntl.flock(lock, fcntl.LOCK_EX | fcntl.LOCK_NB)
        RECORDS.mkdir(mode=0o700, parents=True, exist_ok=True)
        if args.action == "recover":
            recover(*record_for(args.operation))
            print("RECOVERED", args.operation)
            return
        pointer = RECORDS / "latest"
        if pointer.exists():
            print("LATEST OPERATION", pointer.read_text(), flush=True)
        old = inspect(APP)
        origin = public_origin(old)
        sha = installed(old)
        if args.action == "status":
            print("ACTIVE JAR", sha, "ORIGIN", origin, "STATE", old["State"]["Status"], flush=True)
            print("UNO CREATE", uno_enabled(old), "SNAPSHOTS", snapshot_versions(DATA), flush=True)
            health(origin)
        elif args.action == "deploy":
            deploy(args.sha256.lower(), old, origin, args.uno)
        else:
            record, op = record_for(args.operation)
            require(old["Id"] == op["new"] and (record / "opening").exists(),
                    "This operation does not describe the current release.")
            previous = inspect(op["old"])
            installed(previous)
            require(public_origin(previous) == origin, "The public origin changed.")
            switch(old, previous["Id"], origin, record / "before" if args.restore_data else None)


if __name__ == "__main__":
    try:
        main()
    except (OSError, RuntimeError, ValueError, sqlite3.Error, zipfile.BadZipFile, subprocess.CalledProcessError) as error:
        sys.exit(str(error))
