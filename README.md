# BoardgamePlatform · 圆桌游馆

在原 Java 21 + Spring Boot 服务中运行阿瓦隆与 UNO。选择「创建房间」邀请好友，或用「单人试玩」补齐电脑。旧邀请链接和六位房间码直接定位原桌。两款游戏共用会话、房间、存档与实时连接，按房间分别执行规则。

## 腾讯云联机

以下为原服务入口。本轮只验证本地构建和隔离数据副本，未更新线上实例。新包在 cloud 默认只开放阿瓦隆建房。

打开 [阿瓦隆 · 圆桌夜议](https://43.161.239.207/)，输入昵称并创建房间。用「邀请好友」把房间链接发给其他玩家，各人用自己的浏览器加入。云端服务独立运行，本机可以关机。任何能访问网址的人都可以创建房间，请只把房间码分享给一起玩的朋友。

云端使用独立的 SQLite 数据库。原项目和本机的房间、座位与历史数据留在原处。证书、服务维护和检查方法见[腾讯云部署与维护](docs/tencent.md)。

给现有服务器换新版、恢复上一次发布或迁入新实例，请按[阿瓦隆腾讯云迁移与版本发布手册](docs/阿瓦隆腾讯云迁移与版本发布手册.md)操作。

## 本机试玩

双击 [Start.cmd](Start.cmd)，等终端出现 `Started BoardgameApplication`，访问 [http://127.0.0.1:8080](http://127.0.0.1:8080)。在大厅选择游戏和「单人试玩」，输入昵称、选人数，再点击开始。按 Ctrl+C 停服。

- 阿瓦隆支持 5–10 人。翻开身份牌并确认后，由首任队长开始发言。
- UNO 支持 2–10 人，默认 4 人。每人 7 张，按颜色、数字或符号出牌。支持质疑和抓漏，罚抽不能叠加。牌效处理完毕后先出完手牌者获胜，房主决定何时再开。仅文字聊天。

已有可执行 JAR 时只需 JDK 21。首次从源码构建或修改源码后，在工程根目录执行以下命令。

```powershell
Set-Location D:\Project\BoardgamePlatform
mvn -B -ntp verify
.\Start.cmd
```

构建产物为 [platform-server/target/boardgame-platform.jar](platform-server/target/boardgame-platform.jar)。本机已验证 JDK 21、Maven 3.10.0、Spring Boot 4.0.9。项目的 [Maven 配置](.mvn/maven.config) 把依赖放在根目录下的 `.cache/m2`。缓存齐全时可用 `mvn -o verify`。运行游戏无需 Node.js。

## 同一局域网联机

仅在可信网络双击 [Play-LAN.cmd](Play-LAN.cmd)。房主打开 [http://127.0.0.1:3231](http://127.0.0.1:3231)，创建房间并选择「邀请好友」。朋友用各自设备打开包含房主局域网 IP 的邀请链接。原 Node 局域网服务也使用 3231，同一时间只启动一个。

| 运行方式 | 默认监听 | 从工程根目录启动时的独立存档 |
| --- | --- | --- |
| 本机 | `127.0.0.1:8080` | `data/platform.sqlite` |
| 局域网 | `0.0.0.0:3231` | `data/platform-lan.sqlite` |
| 腾讯云 | Nginx 接入 `443`，Java 监听 `127.0.0.1:18080` | 宿主机 `/opt/boardgame/data/platform.sqlite` |

局域网 HTTP 流量未加密，普通手机浏览器可能无法开麦。原版 Windows 加入工具需要的 `/health`、会话及语音协议已保留。Windows 语音加入工具仍在原项目中。

## 代码与接口

| 入口 | 职责 |
| --- | --- |
| [平台核心](platform-core/src/main/java/io/boardgame/core) | 通用房间生命周期、命令字段校验、按座位构建视图、游戏扩展接口 |
| [阿瓦隆规则](game-avalon/src/main/java/io/boardgame/avalon) | 身份线索、组队与任务、发言、湖中仙女、自由顺序、刺杀、电脑玩家 |
| [UNO 规则](game-uno/src/main/java/io/boardgame/uno) | 发牌、出牌与时限、抓漏、质疑、结算、私牌视图、电脑玩家 |
| [服务入口](platform-server/src/main/java/io/boardgame/server) | Spring MVC、SSE、Cookie、同源检查、限流、SQLite、定时任务 |
| [网页](platform-server/src/main/resources/static) | 大厅、共用连接和等候室、按游戏加载的牌桌及资源 |
| [接口功能说明](docs/接口功能.md) | 全部路由、权限、字段、动作示例、推送、错误码和日志 |
| [规则与验收记录](docs/圆桌游馆/02-开发任务与验收清单.md) | 用例、版本、实测截图与待验收范围 |
| [架构与迁移决策](docs/architecture.md) | 模块边界、快照提交、隐私策略、接入下一款游戏的步骤 |
| [阿瓦隆协议](docs/protocol.md) | 会话、操作示例、实时事件、七人局和测试对应关系 |

`GET /api/games` 返回允许新建的游戏。省略 `game` 时默认使用 `avalon`，创建 UNO 时传 `"game":"uno"` 和布尔值 `practice`。启动参数 `--platform.uno-create-enabled=false` 可关闭 UNO 新建与试玩，已有房间仍能加入、恢复和再开。cloud 配置通过 `UNO_CREATE_ENABLED=true` 启用。

## 回归验证

在工程根目录执行。构建可去掉 `-Pcoverage`。启用时会在各模块的 `target/site/jacoco/index.html` 生成覆盖率报告。

```powershell
mvn -B -ntp -Pcoverage clean verify
node --test --test-reporter=spec verification/roundtable.test.mjs verification/uno.test.mjs
node --test --test-reporter=spec verification/ui.test.mjs
python -B verification/release_test.py
```

- 联机与界面测试使用 Node.js 24+ 在随机回环端口启动打好的 JAR。设置 `AVALON_BASELINE_JAR` 可用修改前的 Java 包生成兼容性样本，否则由当前包生成。只使用测试库。
- 界面测试需要 Node 能加载 `playwright`，浏览器可用已安装的 Chrome、Edge 或 Playwright Chromium。可用 `CHROME_PATH` 指定可执行文件。截图默认保存在 `platform-server/target/screens`。
- 发布脚本的兼容性测试使用 Python 3、本次构建的 JAR 和本地临时样本，不调用云端或 Docker。

## 数据与适用范围

- 原项目 `C:\Users\Cola\Documents\ChatGPT\Mini Program\RoundTable` 保留原样。Java 服务继续读写本项目的 SQLite，兼容原 Java 版阿瓦隆 v1 存档。原 Node 服务的存档和部署参数仍独立。
- 同一浏览器凭 Cookie 续接座位。刷新或重连时可能需要确认接管。聊天在内存保留最近 100 条，重启或再开即清空。语音不落盘。
- 数据库包含身份、手牌、牌序与对局记录。含 UNO 快照的数据库需使用支持双游戏的版本。请保护整个 `data` 目录，不要随程序分发。所有人离线 30 分钟后回收房间。每个库只运行一个服务实例。
- 已验证本机接口和规则。真实手机开麦、耳机播放和移动网络切换仍需实机验收。
