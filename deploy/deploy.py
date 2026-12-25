#!/usr/bin/env python3
"""BoardgamePlatform 一键构建 + 部署（在本地机器执行）

流程：本地 mvn 打包 → 计算 SHA-256 → scp 上传 → 调用服务器上的
/root/app_release.py 做「建新容器 → 停旧容器 → 起新容器 → 健康校验」的原子切换。
切换失败时服务器侧会自动回滚到上一个 release。

用法（改下面 DEFAULTS 里任何一项都行，也可以用命令行参数临时覆盖）：

    python deploy.py                          # 构建并部署
    python deploy.py --with-tests             # 构建时跑 mvn verify（默认跳过单测）
    python deploy.py --skip-build --jar path\to\app.jar   # 直接部署现成 jar
    python deploy.py --status                 # 只看远端当前版本与健康状态
    python deploy.py --rollback <操作号>       # 回滚到某次发布
    python deploy.py --dry-run                # 只打印将执行的命令，不改任何东西

认证：优先 ssh 密钥（--key 或已 ssh-copy-id），也可 --password 临时传密码。
只依赖 Python 3.8+ 标准库 + 系统自带 ssh/scp（Windows 为系统自带 OpenSSH 客户端）。
"""

from __future__ import annotations

import argparse
import glob
import hashlib
import os
import shlex
import shutil
import subprocess
import sys
import tempfile
import time
from pathlib import Path

# ============================ 可改的参数 ============================
DEFAULTS = {
    "host": "43.161.204.32",          # 服务器地址
    "port": 22,                        # SSH 端口
    "user": "root",                    # SSH 用户
    "password": "",                    # 留空用密钥；填了则临时走 askpass
    "key": "",                         # 私钥路径，如 C:\Users\you\.ssh\id_ed25519
    "url": "https://43.161.204.32",    # 部署完成后展示的访问地址
    "remote_tool": "/root/app_release.py",   # 服务器上的发布工具
    "remote_upload_dir": "/root",      # jar 上传目录（工具从 avalon-<sha16>.jar 读取）
    "mvn": "mvn",                      # maven 可执行文件（可写绝对路径）
    "mvn_args": ["-B", "-ntp", "-DskipTests", "package"],
    "jar": "platform-server/target/boardgame-platform.jar",  # 相对工程根目录
}
# ===================================================================

SSH_OPTS = [
    "-o", "StrictHostKeyChecking=accept-new",
    "-o", "UserKnownHostsFile=" + os.devnull,
    "-o", "ConnectTimeout=15",
    "-o", "NumberOfPasswordPrompts=1",
    "-o", "ServerAliveInterval=15",
]

# 传输层抖动，可以安全重试
RETRY_HINTS = ("connection closed", "lost connection", "connection reset",
               "connection timed out", "broken pipe", "kex_exchange_identification")

# PATH 里找不到时的兜底安装位置（Windows）
WINDOWS_TOOL_FALLBACK = {
    "ssh": [r"C:\Windows\System32\OpenSSH\ssh.exe", r"C:\Program Files\OpenSSH\ssh.exe"],
    "scp": [r"C:\Windows\System32\OpenSSH\scp.exe", r"C:\Program Files\OpenSSH\scp.exe"],
}
WINDOWS_MVN_FALLBACK = [
    r"D:\DevTools\Maven\*\bin\mvn.cmd",
    r"C:\Program Files\apache-maven-*\bin\mvn.cmd",
    r"C:\apache-maven-*\bin\mvn.cmd",
]
WINDOWS_JDK_FALLBACK = [
    r"C:\Program Files\Java\jdk-21*",
    r"C:\Program Files\Java\jdk-*",
    r"C:\Program Files\Eclipse Adoptium\jdk-21*",
]


def say(msg: str) -> None:
    print(msg, flush=True)


def fail(msg: str) -> "None":
    print("\n[x] " + msg, file=sys.stderr, flush=True)
    sys.exit(1)


def resolve_tool(name: str) -> str:
    """先查 PATH，再查 Windows 常见安装位置。"""
    found = shutil.which(name)
    if found:
        return found
    if os.name == "nt":
        for candidate in WINDOWS_TOOL_FALLBACK.get(name, []):
            if Path(candidate).is_file():
                return candidate
    fail(f"找不到 {name}，请安装 OpenSSH 客户端（Windows 设置→应用→可选功能）")


def resolve_mvn(name: str) -> str:
    found = shutil.which(name)
    if found:
        return found
    if Path(name).is_file():
        return name
    if os.name == "nt":
        for pattern in WINDOWS_MVN_FALLBACK:
            for hit in sorted(glob.glob(pattern), reverse=True):
                if Path(hit).is_file():
                    return hit
    fail(f"找不到 maven（{name}），用 --mvn 指定，例如 "
         r'--mvn "D:\DevTools\Maven\apache-maven-3.10.0\bin\mvn.cmd"')


def build_env() -> dict:
    """Windows 下 mvn.cmd 需要 JAVA_HOME，缺了就按常见位置补一个。"""
    env = dict(os.environ)
    if os.name == "nt" and not env.get("JAVA_HOME"):
        for pattern in WINDOWS_JDK_FALLBACK:
            hits = sorted(glob.glob(pattern), reverse=True)
            if hits:
                env["JAVA_HOME"] = hits[0]
                break
    return env


def sha256_file(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as stream:
        for chunk in iter(lambda: stream.read(1 << 20), b""):
            digest.update(chunk)
    return digest.hexdigest()


class Remote:
    """把 ssh / scp 包一层：支持密钥与临时密码（askpass）两种认证。"""

    def __init__(self, cfg: dict, dry_run: bool = False):
        self.cfg = cfg
        self.dry_run = dry_run
        self.target = f"{cfg['user']}@{cfg['host']}"
        self.ssh = resolve_tool("ssh")
        self.scp = resolve_tool("scp")
        self._askpass: Path | None = None
        self._env = dict(os.environ)
        if cfg.get("password"):
            self._askpass = self._write_askpass(cfg["password"])
            self._env.update({
                "SSH_ASKPASS": str(self._askpass),
                "SSH_ASKPASS_REQUIRE": "force",   # 没有终端时也走 askpass
                "DISPLAY": "localhost:0",
            })
        self._extra = ["-i", os.path.expanduser(cfg["key"])] if cfg.get("key") else []

    def _write_askpass(self, password: str) -> Path:
        """临时凭据助手，用完即删。"""
        if os.name == "nt":
            handle, name = tempfile.mkstemp(suffix=".cmd")
            body = "@echo off\r\necho " + password + "\r\n"
        else:
            handle, name = tempfile.mkstemp(suffix=".sh")
            body = "#!/bin/sh\nprintf '%s\\n' " + shlex.quote(password) + "\n"
        with os.fdopen(handle, "w", newline="") as stream:
            stream.write(body)
        path = Path(name)
        if os.name != "nt":
            path.chmod(0o700)
        return path

    def close(self) -> None:
        if self._askpass and self._askpass.exists():
            self._askpass.unlink(missing_ok=True)

    def _base(self, program: str, executable: str) -> list[str]:
        flag = "-p" if program == "ssh" else "-P"
        return [executable, flag, str(self.cfg["port"])] + SSH_OPTS + self._extra

    def run(self, command: str, timeout: int = 600, quiet: bool = False,
            retries: int = 0) -> str:
        cmd = self._base("ssh", self.ssh) + [self.target, command]
        return self._exec(cmd, timeout, quiet=quiet, retries=retries)

    def upload(self, local: Path, remote_path: str, timeout: int = 900, retries: int = 2) -> None:
        cmd = self._base("scp", self.scp) + [str(local), f"{self.target}:{remote_path}"]
        self._exec(cmd, timeout, quiet=True, retries=retries)

    def _exec(self, cmd: list[str], timeout: int, quiet: bool = False,
              retries: int = 0) -> str:
        if self.dry_run:
            say("    [dry-run] " + " ".join(shlex.quote(c) for c in cmd))
            return ""
        attempt = 0
        while True:
            result = subprocess.run(
                cmd, env=self._env, stdin=subprocess.DEVNULL,
                stdout=subprocess.PIPE, stderr=subprocess.PIPE, timeout=timeout,
            )
            if result.returncode == 0:
                break
            detail = (result.stderr or result.stdout or b"").decode(errors="replace").strip()
            transient = result.returncode == 255 or any(
                hint in detail.lower() for hint in RETRY_HINTS)
            if not transient or attempt >= retries:
                fail(f"远端命令失败（退出码 {result.returncode}）：\n{detail}")
            attempt += 1
            say(f"      连接中断，{3 * attempt} 秒后重试（{attempt}/{retries}）")
            time.sleep(3 * attempt)
        out = result.stdout.decode(errors="replace")
        if not quiet and out:
            print(out, end="" if out.endswith("\n") else "\n", flush=True)
        return out


def build(cfg: dict, project: Path, with_tests: bool, dry_run: bool = False) -> Path:
    executable = cfg["mvn"] if dry_run else resolve_mvn(cfg["mvn"])
    args = list(cfg["mvn_args"])
    if with_tests:
        args = [a for a in args if a not in ("-DskipTests", "package")] + ["verify"]
    elif "package" not in args:
        args.append("package")
    cmd = [executable] + args
    # Windows 下 mvn 是 .cmd，必须先经 cmd.exe
    if os.name == "nt" and executable.lower().endswith((".cmd", ".bat")):
        cmd = ["cmd", "/c"] + cmd
    say("[1/4] 构建：" + " ".join(cmd))
    jar = project / cfg["jar"]
    if dry_run:
        say(f"    [dry-run] 产物：{jar}")
        return jar
    result = subprocess.run(cmd, cwd=project, env=build_env())
    if result.returncode != 0:
        fail("Maven 构建失败，未做任何远端改动")
    if not jar.is_file():
        fail(f"构建成功但找不到产物：{jar}")
    say(f"      产物 {jar.name}  {jar.stat().st_size / 1048576:.1f} MB")
    return jar


def ensure_tool(remote: Remote, project: Path, cfg: dict) -> None:
    """服务器上缺发布工具时，把仓库里那份传上去。"""
    if remote.dry_run:
        say(f"    [dry-run] 检查远端 {cfg['remote_tool']} 是否存在（缺则上传）")
        return
    exists = remote.run(f"test -f {cfg['remote_tool']} && echo yes || echo no",
                        quiet=True, retries=2).strip()
    if exists == "yes":
        return
    local = project / "deploy" / "tencent" / "app_release.py"
    if not local.is_file():
        fail(f"服务器上没有 {cfg['remote_tool']}，本地也找不到 {local}")
    say(f"      服务器缺少发布工具，上传 {local.name}")
    remote.upload(local, cfg["remote_tool"], retries=2)


def main() -> None:
    parser = argparse.ArgumentParser(
        description="构建本地 Java 项目并部署到远端（默认参数见脚本顶部 DEFAULTS）",
        formatter_class=argparse.ArgumentDefaultsHelpFormatter,
    )
    parser.add_argument("--host", default=DEFAULTS["host"])
    parser.add_argument("--port", type=int, default=DEFAULTS["port"])
    parser.add_argument("--user", default=DEFAULTS["user"])
    parser.add_argument("--password", default=DEFAULTS["password"])
    parser.add_argument("--key", default=DEFAULTS["key"])
    parser.add_argument("--url", default=DEFAULTS["url"], help="仅用于最终展示")
    parser.add_argument("--mvn", default=DEFAULTS["mvn"], help="maven 可执行文件路径")
    parser.add_argument("--project", default=None, help="工程根目录，默认脚本所在目录的上一级")
    parser.add_argument("--jar", default=DEFAULTS["jar"], help="产物路径（相对工程根，或配合 --skip-build 用绝对路径）")
    parser.add_argument("--skip-build", action="store_true", help="跳过 mvn，直接上传 --jar")
    parser.add_argument("--with-tests", action="store_true", help="构建时执行 mvn verify")
    parser.add_argument("--skip-tests", action="store_true", help="构建时跳过单测（默认行为）")
    parser.add_argument("--status", action="store_true", help="只查询远端当前版本与健康状态")
    parser.add_argument("--rollback", metavar="OPERATION", help="回滚到某次发布的操作号")
    parser.add_argument("--dry-run", action="store_true", help="只打印命令，不执行")
    args = parser.parse_args()

    cfg = dict(DEFAULTS)
    cfg.update({
        "host": args.host, "port": args.port, "user": args.user,
        "password": args.password, "key": args.key, "url": args.url, "mvn": args.mvn,
    })

    project = Path(args.project).resolve() if args.project else Path(__file__).resolve().parents[1]
    if not (project / "pom.xml").is_file():
        fail(f"{project} 不像是工程根目录（缺 pom.xml），用 --project 指定")

    remote = Remote(cfg, dry_run=args.dry_run)
    try:
        if args.status:
            say(f"[status] {remote.target}")
            remote.run(f"python3 {cfg['remote_tool']} status", retries=2)
            return
        if args.rollback:
            say(f"[rollback] {args.rollback}")
            remote.run(f"python3 {cfg['remote_tool']} rollback {shlex.quote(args.rollback)}")
            return

        if args.skip_build:
            jar = Path(args.jar).resolve()
            if not jar.is_file():
                fail(f"找不到 jar：{jar}")
            say(f"[1/4] 跳过构建，直接使用 {jar.name}")
        else:
            jar = build(cfg, project, args.with_tests, args.dry_run)

        if jar.is_file():
            digest = sha256_file(jar)
            short = digest[:16]
        elif args.dry_run:
            digest = short = "<sha256>"
        else:
            fail(f"找不到 jar：{jar}")
        say(f"[2/4] SHA-256 {digest}")

        say("[3/4] 上传与远端切换（真换容器时要十几秒）")
        ensure_tool(remote, project, cfg)
        upload_path = f"{cfg['remote_upload_dir'].rstrip('/')}/avalon-{short}.jar"
        remote.upload(jar, upload_path)
        # 切换动作不重试：连接断了要人工确认状态，避免重复执行
        remote.run(f"python3 {cfg['remote_tool']} deploy {digest}", timeout=900)
    finally:
        remote.close()

    if args.dry_run:
        say("")
        say("[dry-run] 以上是要执行的命令，未做任何改动")
        return

    say("")
    say("[4/4] 完成")
    say(f"      访问地址：{cfg['url']}")
    say("      复查状态：python deploy.py --status")


if __name__ == "__main__":
    try:
        main()
    except KeyboardInterrupt:
        sys.exit("\n已取消")
