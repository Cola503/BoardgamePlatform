# 阿瓦隆在腾讯云的部署与维护

## 玩家入口

[打开阿瓦隆](https://43.161.239.207/) 后，选择「创建房间」，在等候室点「邀请好友」。把链接或二维码分享给同桌玩家。每人使用独立的浏览器会话。多人共用同一浏览器的不同标签页会触发座位接管。

这是公开站点，任何能连接到此地址的人都能开房。房间码和邀请链接只发给同桌玩家。云端存档与原项目、本机和局域网存档分开。关闭本地 IDEA 或电脑不影响云端运行。

## 当前部署

| 项目 | 配置 |
| --- | --- |
| 主机 | 腾讯云轻量应用服务器 `boardgame-prod-hk-01`，香港二区锐驰型，2 核 4 GB，Ubuntu 24.04 |
| 版本 | Java 21，JAR 的 SHA-256 前 16 位为 `2e5eea3150035492` |
| Web | 容器 `boardgame-edge` 使用 Nginx，TCP 443 提供 HTTPS。TCP 80 公开 ACME 校验文件，其余请求返回 308 跳转 |
| 应用 | 容器 `boardgame-app` 使用 Spring 的 `cloud` 配置，监听 `127.0.0.1:18080`，公开来源为 `https://43.161.239.207` |
| 程序和配置 | 宿主机 `/opt/boardgame/app/2e5eea3150035492/app.jar` 和 `/etc/boardgame-edge/` |
| 存档 | 宿主机 `/opt/boardgame/data/platform.sqlite`，容器中为 `/data/platform.sqlite` |
| 证书 | 宿主机 `/var/lib/boardgame-acme/certs/`，校验目录为 `/var/lib/boardgame-acme/www/` |
| 开机启动 | Docker 服务已启用，两个容器的重启策略均为 `unless-stopped` |

本次只在已有防火墙规则上增加了允许全部 IPv4 访问 TCP 443 的规则。Java 端口仅供本机访问，SQLite 使用本地文件。云端以新库启动，未上传旧房间、私钥或本机配置。

首次部署时，云主机通过公网地址完成双会话测试，电脑及手机访问仍然超时。详见[网络故障记录](tencent-network.md)。控制台当时显示实例于 2027 年 1 月 19 日 15:48:46 到期。

## 证书与检查

首张证书由 Let’s Encrypt 签发，覆盖 IP 地址 `43.161.239.207`。本次授权包含[订户协议](https://letsencrypt.org/repository/)。IP 使用[短期证书](https://letsencrypt.org/2026/03/11/shorter-certs-certbot)。`boardgame-renew.timer` 在启动约 30 分钟后检查，此后每 12 小时检查一次，允许 10 分钟随机延迟。任务按需续签，再检查 Nginx 配置并热加载证书。保留 80 端口的校验路径。实例续费与证书自动续期是两件独立的事。

在腾讯云控制台进入该实例的「执行命令」页，可运行以下只读检查。

```bash
docker ps --filter name=boardgame-
curl -fsS http://127.0.0.1:18080/health
curl -fsS https://43.161.239.207/health
docker exec boardgame-edge nginx -t -c /etc/game/nginx.conf
systemctl list-timers --no-pager boardgame-renew.timer
systemctl show boardgame-renew.service -p Result
openssl x509 -in /var/lib/boardgame-acme/certs/live/boardgame-ip/fullchain.pem -noout -issuer -dates -ext subjectAltName
```

健康响应应包括 `"ok":true` 和 `"backend":"boardgame-platform-java"`。站点的 `/api/session` 应返回 `public: true` 和正确的 HTTPS 邀请地址。需要排查时可查看 `docker logs --tail 80 boardgame-app`、`docker logs --tail 80 boardgame-edge` 和 `journalctl -u boardgame-renew.service -n 40 --no-pager`。请勿公开原始日志、会话 Cookie、数据库和证书私钥。

服务正常但某个网络访问超时时，从另一条网络访问[健康检查](https://43.161.239.207/health)，并核对[实例自助检测](https://cloud.tencent.com/document/product/1207/74704)中的网络情况。腾讯云列出了[不同地域间的网络连通性限制](https://cloud.tencent.com/document/product/1207/50103/)。避免仅凭一次超时重装服务或开放其他端口。

## 首次部署与维护

向已有实例发布新版本、保留存档或回退程序，详见[版本发布手册](阿瓦隆腾讯云迁移与版本发布手册.md)。

在 Windows 项目根目录运行下列命令。打包脚本只收录 JAR、安装脚本、两个 Nginx 模板、续期服务、定时器和校验清单。

```powershell
mvn -B -ntp verify
node --test --test-reporter=spec verification/roundtable.test.mjs
.\deploy\tencent\package.ps1
```

将 `.cache\boardgame-avalon-release.tar` 上传到目标主机，使用 `sha256sum` 和打包时输出的 SHA-256 核对。在独立目录解包。仅在已确认公开服务并接受证书协议的目标实例上，以 root 从解包目录运行 `bash install.sh 43.161.239.207 --accept-letsencrypt-terms`。安装脚本按当前 Ubuntu 主机编写，依赖 Docker、systemd、curl 和 ubuntu 用户。入口模板已按实例的文件描述符上限设置为每个工作进程 960 个连接。

- [安装脚本](../deploy/tencent/install.sh)用于首次部署和同一版本中断后重试。发现已有容器的版本不同会主动停止安装。切换版本前须先验证快照兼容性，保留旧 JAR 和可恢复的存档，避免两份服务同时写同一数据库。
- 数据库启用了 WAL。在线备份应使用 SQLite 备份接口，也可以在维护窗口停服后备份完整数据目录。仅复制运行中的主数据库文件可能漏掉最新提交。当前没有配置自动异地备份。
- 如果公网 IP 变化，证书、Nginx 的主机和跳转地址、Java 的 `PUBLIC_ORIGIN` 与邀请链接均需同步更新。变更后重新检查开房、加入、实时推送与续期任务。
