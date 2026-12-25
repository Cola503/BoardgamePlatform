#!/usr/bin/env bash
# BoardgamePlatform · 阿瓦隆 —— Ubuntu 一键部署
#
#   sudo ./deploy.sh                          # 默认：Nginx 80 端口，Java 监听 127.0.0.1:18080
#   sudo ./deploy.sh --domain game.example.com --email me@example.com   # 额外签发 HTTPS 证书
#   sudo ./deploy.sh --uninstall              # 卸载（保留 data）
#   sudo ./deploy.sh --uninstall --purge      # 卸载并删除存档
#   ./deploy.sh --dry-run                     # 只生成配置并校验，不落盘、不改系统
#
set -Eeuo pipefail
trap 'echo "部署在脚本第 $LINENO 行失败，请把上面的输出发给我" >&2' ERR

APP_NAME="boardgame"
RUN_USER="boardgame"
PREFIX="/opt/boardgame"
APP_PORT="18080"
HTTP_PORT="80"
DOMAIN=""
EMAIL=""
DO_UNINSTALL=0
DO_PURGE=0
DRY_RUN=0
SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
JAR_SRC="$SCRIPT_DIR/app/boardgame-platform.jar"

usage() { sed -n '2,9p' "${BASH_SOURCE[0]}" | sed 's/^# \{0,1\}//'; exit 0; }

while [[ $# -gt 0 ]]; do
    case "$1" in
        --port)     HTTP_PORT="${2:?}"; shift 2 ;;
        --app-port) APP_PORT="${2:?}"; shift 2 ;;
        --domain)   DOMAIN="${2:?}"; shift 2 ;;
        --email)    EMAIL="${2:?}"; shift 2 ;;
        --jar)      JAR_SRC="${2:?}"; shift 2 ;;
        --uninstall) DO_UNINSTALL=1; shift ;;
        --purge)    DO_PURGE=1; shift ;;
        --dry-run)  DRY_RUN=1; shift ;;
        -h|--help)  usage ;;
        *) echo "未知参数: $1（用 --help 看用法）" >&2; exit 2 ;;
    esac
done

log()  { printf '\n\033[1;36m==> %s\033[0m\n' "$*"; }
warn() { printf '\033[1;33m[!] %s\033[0m\n' "$*"; }
die()  { printf '\033[1;31m[x] %s\033[0m\n' "$*" >&2; exit 1; }

require_root() { [[ ${EUID:-$(id -u)} -eq 0 ]] || die "请用 root 运行：sudo ./deploy.sh"; }
have() { command -v "$1" >/dev/null 2>&1; }
systemd_ready() { [[ -d /run/systemd/system ]]; }
port_listening() {
    if have ss; then ss -Hltn "sport = :$1" 2>/dev/null | grep -q .
    else curl -fsS --max-time 1 "http://127.0.0.1:$1/health" >/dev/null 2>&1; fi
}

# ---------- 卸载 ----------
uninstall() {
    require_root
    log "停止服务"
    if systemd_ready && systemctl list-unit-files | grep -q "^${APP_NAME}.service"; then
        systemctl disable --now "$APP_NAME" 2>/dev/null || true
        rm -f "/etc/systemd/system/${APP_NAME}.service"
        systemctl daemon-reload || true
    fi
    [[ -f "$PREFIX/app.pid" ]] && kill "$(cat "$PREFIX/app.pid")" 2>/dev/null || true
    pkill -f "boardgame-platform.jar" 2>/dev/null || true
    log "移除 Nginx 站点"
    rm -f "/etc/nginx/sites-enabled/${APP_NAME}" "/etc/nginx/sites-available/${APP_NAME}"
    [[ -d /etc/nginx/sites-enabled ]] && ! ls /etc/nginx/sites-enabled/* >/dev/null 2>&1 && \
        ln -sf /etc/nginx/sites-available/default /etc/nginx/sites-enabled/default 2>/dev/null || true
    if [[ -d /run/systemd/system ]] && have nginx; then
        nginx -t >/dev/null 2>&1 && systemctl reload nginx 2>/dev/null || true
    fi
    if [[ $DO_PURGE -eq 1 ]]; then
        log "删除程序与数据"
        rm -rf "$PREFIX"
        id -u "$RUN_USER" >/dev/null 2>&1 && userdel "$RUN_USER" 2>/dev/null || true
    else
        log "保留数据目录 $PREFIX/data（如需清理：--purge）"
        rm -rf "$PREFIX/app" "$PREFIX/jre"
    fi
    echo; echo "已卸载。"
}

# ---------- Java 21 ----------
java_major() { "$1" -version 2>&1 | sed -n 's/.*version "\([0-9]*\).*/\1/p' | head -1; }

find_java() {
    local cand
    for cand in "${JAVA_HOME:-}/bin/java" /usr/lib/jvm/*21*/bin/java /usr/lib/jvm/java-21/bin/java "$(command -v java 2>/dev/null || true)"; do
        [[ -x "$cand" ]] || continue
        local major; major="$(java_major "$cand")"
        [[ -n "$major" && "$major" -ge 21 ]] && { echo "$cand"; return 0; }
    done
    return 1
}

install_java() {
    if JAVA_BIN="$(find_java)"; then
        log "已有 Java 21+：$JAVA_BIN（$(java_major "$JAVA_BIN")）"
        return
    fi
    log "安装 Java 21 运行时"
    if have apt-get; then
        apt-get update -qq || warn "apt update 有报错，继续尝试安装"
        DEBIAN_FRONTEND=noninteractive apt-get install -y -qq openjdk-21-jre-headless 2>/dev/null \
            || warn "apt 源里没有 openjdk-21，改用 Adoptium 官方 JRE"
    fi
    if JAVA_BIN="$(find_java)"; then log "Java OK：$JAVA_BIN"; return; fi

    local arch jre_url tmp
    case "$(uname -m)" in
        x86_64|amd64) arch="x64" ;;
        aarch64|arm64) arch="aarch64" ;;
        *) die "不支持的架构 $(uname -m)" ;;
    esac
    jre_url="https://api.adoptium.net/v3/binary/latest/21/ga/linux/${arch}/jre/hotspot/normal/eclipse"
    tmp="$(mktemp -d)"
    log "从 Adoptium 下载 JRE 21（$arch）"
    curl -fsSL --retry 3 "$jre_url" -o "$tmp/jre.tar.gz" || die "JRE 下载失败（服务器无法访问外网时请先手动安装 openjdk-21-jre-headless）"
    mkdir -p "$PREFIX/jre"
    tar -xzf "$tmp/jre.tar.gz" -C "$PREFIX/jre" --strip-components=1
    rm -rf "$tmp"
    JAVA_BIN="$PREFIX/jre/bin/java"
    [[ -x "$JAVA_BIN" ]] || die "JRE 解压异常"
    log "Java OK：$JAVA_BIN（$("$JAVA_BIN" -version 2>&1 | head -1)）"
}

# ---------- 配置渲染 ----------
unit_config() {
    cat <<EOF
[Unit]
Description=BoardgamePlatform (Avalon)
After=network-online.target
Wants=network-online.target

[Service]
Type=simple
User=$RUN_USER
Group=$RUN_USER
WorkingDirectory=$PREFIX
ExecStart=$JAVA_BIN -Xms64m -Xmx512m -Dfile.encoding=UTF-8 -jar $PREFIX/app/boardgame-platform.jar --server.address=127.0.0.1 --server.port=$APP_PORT --platform.database=$PREFIX/data/platform.sqlite --server.forward-headers-strategy=framework
Restart=always
RestartSec=3
SuccessExitStatus=143
LimitNOFILE=65535
NoNewPrivileges=true
PrivateTmp=true
ProtectSystem=full
ProtectHome=true
ReadWritePaths=$PREFIX/data $PREFIX/logs
StandardOutput=append:$PREFIX/logs/app.log
StandardError=append:$PREFIX/logs/app.err.log

[Install]
WantedBy=multi-user.target
EOF
}

nginx_config() {
    local server_name="${DOMAIN:-_}"
    cat <<EOF
# BoardgamePlatform · 阿瓦隆（由 deploy.sh 生成，重跑会覆盖）
server {
    listen $HTTP_PORT default_server;
    listen [::]:$HTTP_PORT default_server;
    server_name $server_name;

    client_max_body_size 128k;

    # 健康检查不写访问日志，方便脚本轮询
    location = /health {
        access_log off;
        proxy_pass http://127.0.0.1:$APP_PORT;
        proxy_http_version 1.1;
        proxy_set_header Connection "";
        proxy_set_header Host \$http_host;
        proxy_set_header X-Forwarded-Proto \$scheme;
    }

    location / {
        proxy_pass http://127.0.0.1:$APP_PORT;
        proxy_http_version 1.1;

        # Host 必须原样透传：Spring 侧同源校验比对 scheme + Host 与浏览器 Origin
        proxy_set_header Host              \$http_host;
        proxy_set_header Connection        "";
        proxy_set_header X-Real-IP         \$remote_addr;
        proxy_set_header X-Forwarded-For   \$proxy_add_x_forwarded_for;
        proxy_set_header X-Forwarded-Proto \$scheme;

        # SSE（/api/events）与语音要实时透传，禁止缓冲/缓存
        proxy_buffering         off;
        proxy_request_buffering off;
        proxy_cache             off;
        proxy_read_timeout      3600s;
        proxy_send_timeout      60s;
    }
}
EOF
}

# ---------- 主流程 ----------
if [[ $DO_UNINSTALL -eq 1 ]]; then uninstall; exit 0; fi

[[ -f "$JAR_SRC" ]] || die "找不到 jar：$JAR_SRC（应与 deploy.sh 同级放在 app/ 目录）"

if [[ $DRY_RUN -eq 1 ]]; then
    JAVA_BIN="$(find_java || echo /usr/bin/java)"
    out="$(mktemp -d)"
    unit_config > "$out/boardgame.service"
    nginx_config > "$out/boardgame.conf"
    echo "--- 生成的 systemd unit（$out/boardgame.service）---"; cat "$out/boardgame.service"
    echo "--- 生成的 Nginx 站点（$out/boardgame.conf）---"; cat "$out/boardgame.conf"
    if have nginx; then
        mkdir -p "$out/logs"
        cat > "$out/nginx.conf" <<EOF
pid $out/nginx.pid;
error_log $out/logs/error.log;
events { worker_connections 64; }
http {
    include /etc/nginx/mime.types;
    access_log off;
    client_body_temp_path $out/body;
    proxy_temp_path $out/proxy;
    include $out/boardgame.conf;
}
EOF
        echo "--- nginx -t 校验 ---"
        t_out="$(nginx -p "$out" -c "$out/nginx.conf" -t 2>&1 || true)"
        echo "$t_out"
        if grep -q "syntax is ok" <<<"$t_out"; then
            echo "Nginx 配置语法校验通过"
            [[ ${EUID:-$(id -u)} -ne 0 ]] && warn "非 root 运行时无法绑定 80 端口属于正常现象，正式部署请用 sudo"
        else
            die "Nginx 配置语法有误"
        fi
    else
        warn "本机没有 nginx，跳过配置校验"
    fi
    exit 0
fi

require_root
log "目标：$PREFIX，Nginx ${HTTP_PORT} → Java 127.0.0.1:${APP_PORT}"

install_java

if ! have nginx; then
    log "安装 Nginx"
    have apt-get || die "缺少 apt-get，请先手动安装 nginx"
    apt-get update -qq || warn "apt update 有报错，继续"
    DEBIAN_FRONTEND=noninteractive apt-get install -y -qq nginx || die "Nginx 安装失败"
fi
log "Nginx OK：$(nginx -v 2>&1)"

log "创建运行用户与目录"
id -u "$RUN_USER" >/dev/null 2>&1 || useradd --system --home-dir "$PREFIX" --shell /usr/sbin/nologin "$RUN_USER"
install -d -m 755 "$PREFIX" "$PREFIX/app" "$PREFIX/logs"
install -d -m 700 "$PREFIX/data"
install -m 644 "$JAR_SRC" "$PREFIX/app/boardgame-platform.jar"
if [[ -f "$SCRIPT_DIR/data/platform.sqlite" && ! -f "$PREFIX/data/platform.sqlite" ]]; then
    log "导入随包存档 data/platform.sqlite"
    install -m 600 "$SCRIPT_DIR/data/platform.sqlite" "$PREFIX/data/platform.sqlite"
fi
chown -R "$RUN_USER:$RUN_USER" "$PREFIX"

log "写入 Nginx 站点"
install -d -m 755 /etc/nginx/sites-available /etc/nginx/sites-enabled
nginx_config > "/etc/nginx/sites-available/${APP_NAME}"
ln -sf "/etc/nginx/sites-available/${APP_NAME}" "/etc/nginx/sites-enabled/${APP_NAME}"
# 默认站点抢占 80 default_server，必须让位
rm -f /etc/nginx/sites-enabled/default
nginx -t || die "Nginx 配置校验失败，已停止部署（旧配置未被覆盖）"

if systemd_ready; then
    log "配置 systemd 服务"
    unit_config > "/etc/systemd/system/${APP_NAME}.service"
    systemctl daemon-reload
    systemctl enable "$APP_NAME" >/dev/null 2>&1 || true
    systemctl restart "$APP_NAME"
else
    warn "当前环境没有 systemd（容器里常见），改用 nohup 启动"
    cat > "$PREFIX/start.sh" <<EOF
#!/usr/bin/env bash
cd "$PREFIX"
[[ -f app.pid ]] && kill "\$(cat app.pid)" 2>/dev/null
nohup $JAVA_BIN -Xms64m -Xmx512m -jar $PREFIX/app/boardgame-platform.jar \\
  --server.address=127.0.0.1 --server.port=$APP_PORT \\
  --platform.database=$PREFIX/data/platform.sqlite \\
  --server.forward-headers-strategy=framework \\
  >> "$PREFIX/logs/app.log" 2>&1 &
echo \$! > app.pid
EOF
    cat > "$PREFIX/stop.sh" <<'EOF'
#!/usr/bin/env bash
cd "$(dirname "$0")"
[[ -f app.pid ]] && kill "$(cat app.pid)" 2>/dev/null && rm -f app.pid
pkill -f boardgame-platform.jar 2>/dev/null || true
EOF
    chmod +x "$PREFIX/start.sh" "$PREFIX/stop.sh"
    su -s /bin/bash "$RUN_USER" -c "$PREFIX/start.sh"
fi

log "启动 Nginx"
nginx -t
if systemd_ready && systemctl is-active --quiet nginx 2>/dev/null; then
    systemctl reload nginx || systemctl restart nginx
elif port_listening "$HTTP_PORT"; then
    nginx -s reload          # 已在运行：平滑重载新配置
else
    nginx                    # 首次部署：直接拉起
fi
# 确认真的在监听，而不是“配置写好了但没起来”
nginx_up=0
for _ in $(seq 1 20); do
    if port_listening "$HTTP_PORT"; then nginx_up=1; break; fi
    sleep 0.5
done
[[ $nginx_up -eq 1 ]] || die "Nginx 没有在 $HTTP_PORT 端口监听，检查 /var/log/nginx/error.log 或 $PREFIX/logs/"

if have ufw && ufw status 2>/dev/null | grep -q "Status: active"; then
    log "放行防火墙端口"
    ufw allow "$HTTP_PORT"/tcp >/dev/null 2>&1 || true
    [[ -n "$DOMAIN" ]] && ufw allow 443/tcp >/dev/null 2>&1 || true
fi

log "等待应用健康检查"
ok=0
for _ in $(seq 1 60); do
    if curl -fsS --max-time 2 "http://127.0.0.1:$APP_PORT/health" >/dev/null 2>&1; then ok=1; break; fi
    sleep 1
done
[[ $ok -eq 1 ]] || die "应用 60 秒内没有就绪，看日志：tail -50 $PREFIX/logs/app.err.log"

if [[ -n "$DOMAIN" ]]; then
    log "申请 HTTPS 证书（$DOMAIN）"
    have certbot || DEBIAN_FRONTEND=noninteractive apt-get install -y -qq certbot python3-certbot-nginx || warn "certbot 安装失败"
    if have certbot; then
        certbot --nginx -d "$DOMAIN" --non-interactive --agree-tos -m "${EMAIL:-admin@$DOMAIN}" --redirect \
            || warn "证书申请失败（域名未解析到本机或 80 端口不通），HTTP 仍可用"
    fi
fi

ip="$(hostname -I 2>/dev/null | awk '{print $1}')"
log "部署完成"
echo "  健康检查 : http://127.0.0.1:$APP_PORT/health"
echo "  访问地址 : http://${DOMAIN:-${ip:-<服务器IP>}}$( [[ $HTTP_PORT -ne 80 ]] && echo ":$HTTP_PORT" )"
[[ -n "$DOMAIN" ]] && have certbot && echo "  建议开启 : https://$DOMAIN（已尝试签发证书）"
echo "  日志     : $PREFIX/logs/app.log  /  $PREFIX/logs/app.err.log"
echo "  重启     : systemctl restart $APP_NAME   （无 systemd 时：$PREFIX/start.sh）"
echo "  卸载     : sudo ./deploy.sh --uninstall [--purge]"
