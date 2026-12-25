# BoardgamePlatform · 阿瓦隆 —— Ubuntu 一键部署包

Java 21 可执行包 + 一条命令完成安装。目标机要求：**Ubuntu 20.04 / 22.04 / 24.04（x86_64 或 arm64）**，有 sudo 权限，能访问外网（装 Java 和 Nginx 用）。

## 一、三步上线

```bash
tar xzf boardgame-avalon-ubuntu-0.1.0.tar.gz
cd boardgame-avalon-ubuntu
chmod +x deploy.sh
sudo ./deploy.sh
```

跑完会打印访问地址，形如 `http://<服务器IP>`。脚本自己会做：

1. 找到或装好 **Java 21**（先试 apt 的 `openjdk-21-jre-headless`，源里没有就从 Adoptium 官方下载 Temurin JRE 到 `/opt/boardgame/jre`）
2. 装 **Nginx**（没装时用 apt），写入站点配置并接管 80 端口
3. 建系统用户 `boardgame`，放到 `/opt/boardgame/{app,data,logs}`
4. 注册 **systemd 服务** `boardgame`（容器等无 systemd 环境自动降级为 `start.sh` + nohup）
5. 等健康检查通过后才算成功，失败会打印日志位置
6. 有 ufw 且开着时自动放行端口

## 二、可选参数

| 参数 | 作用 |
| --- | --- |
| `--port 8080` | 改 Nginx 监听端口（默认 80） |
| `--app-port 18080` | 改 Java 监听端口（默认 18080，仅本机回环） |
| `--domain game.example.com --email me@x.com` | 用 certbot 自动签发 HTTPS 并强制跳转 |
| `--uninstall` | 停止并移除服务、站点，**保留** `data/` |
| `--uninstall --purge` | 连数据一起删 |
| `--dry-run` | 只渲染配置 + `nginx -t` 校验，不改系统（普通用户可跑） |

常用组合：

```bash
sudo ./deploy.sh --domain game.example.com --email me@example.com   # 带证书的正式站点
sudo ./deploy.sh --port 8088                                       # 80 被占用时换端口
./deploy.sh --dry-run                                              # 先看它要写什么配置
```

## 三、运行时布局

| 路径 | 内容 |
| --- | --- |
| `/opt/boardgame/app/boardgame-platform.jar` | 应用包（替换它 + 重启即升级） |
| `/opt/boardgame/data/platform.sqlite` | 房间存档（权限 700，含身份牌明文） |
| `/opt/boardgame/logs/app.log` `app.err.log` | 应用日志（systemd 直接追加写） |
| `/etc/nginx/sites-available/boardgame` | Nginx 站点（脚本生成，重跑会覆盖） |
| `/etc/systemd/system/boardgame.service` | systemd 单元 |

进程模型：Nginx 对公网监听，Java 只绑 `127.0.0.1:18080`，外部无法直连 Java 端口。

## 四、日常运维

```bash
sudo systemctl status boardgame        # 看状态
sudo systemctl restart boardgame       # 重启
sudo tail -f /opt/boardgame/logs/app.log
curl -s http://127.0.0.1:18080/health  # 应用自检
```

**升级**：把新 jar 覆盖到 `app/boardgame-platform.jar` 后重跑 `sudo ./deploy.sh`（幂等，会自动重启并 reload Nginx，数据保留）。

**迁移存档**：把旧的 `data/platform.sqlite` 放到包内 `data/` 目录再执行部署，脚本会导入（目标已有库时不覆盖）。

**无 systemd 环境**（Docker、部分精简镜像）：用 `/opt/boardgame/start.sh` / `stop.sh` 控制进程。

## 五、必须知道的三点

1. **同源校验**：Spring 侧要求 `Origin == scheme://Host`。Nginx 必须 `proxy_set_header Host $http_host` 且带 `X-Forwarded-Proto $scheme`，脚本已配好，别改成 `Host 127.0.0.1:18080`，否则所有 POST 返回 403。
2. **单实例**：一个 SQLite 库只能被一个进程写。不要同时跑 Windows 版和这台 Ubuntu 版指向同一个库文件。
3. **麦克风**：浏览器只在 HTTPS 或 localhost 下允许开麦。要让玩家用手机语音，请带 `--domain` 走 HTTPS；纯 IP 的 HTTP 只能文字聊天。
