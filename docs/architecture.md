# 多桌游平台架构与阿瓦隆迁移决策

沿用 **Java 21 + Spring Boot 4.0.9 的模块化单体**。一个服务持有活跃连接、房间状态和计时器，每个运行模式使用独立的 SQLite 文件。阿瓦隆与 UNO 在同一进程内注册，分别维护版本化的规则状态。接口字段和调用示例见[接口功能说明](接口功能.md)。

## 1. 代码边界

```mermaid
flowchart LR
  Client["游戏大厅与按需加载的牌桌"] -->|"HTTP 命令"| API["WebApi · Sessions"]
  API --> Service["RoomService · 房间索引"]
  Service --> Registry["GameRegistry · 按游戏 ID 选择"]
  Service --> Table["LiveRoom · 每个房间一个对象"]
  Table --> Engine["RoomEngine · 成员与生命周期"]
  Engine --> Game["Game&lt;S&gt; · 规则接口"]
  Game -.-> Avalon["Avalon · 规则和状态"]
  Game -.-> Uno["Uno · 规则和状态"]
  Table -->|"单次提交"| DB[("SQLite · 房间快照")]
  Table -->|"按座位投影"| Stream["EventStream · 有界队列"]
  Stream -->|"SSE"| Client
```

| Maven 模块 | 依赖方向 | 负责的决策 |
| --- | --- | --- |
| `platform-core` | 只依赖 JDK | 谁拥有座位、能否准备或开始、何时更新阶段、通用视图包含哪些字段 |
| `game-avalon` | 引用 `platform-core` | 牌组、角色线索、任务表、阶段推进、发言、胜负、查验、电脑策略 |
| `game-uno` | 引用 `platform-core` | 牌库、时限、动作和牌效、质疑证据、公开与个人投影、电脑策略 |
| `platform-server` | 引用上述三个模块，组装 Spring Bean | 请求解析、路由、连接接管、定时调度、存档、静态页面 |

[Game](../platform-core/src/main/java/io/boardgame/core/Game.java) 是游戏接入接口。实现类可被多个房间共用。可变对局数据放入 `Room<S>.state`，阿瓦隆使用 [AvalonState](../game-avalon/src/main/java/io/boardgame/avalon/AvalonState.java)。平台只识别 `lobby`、`end`、`aborted` 三个生命周期状态，其余阶段由游戏自行解释。房主与队长分别存放，管理权移交不会改变本轮队长或角色。

应用启动时，`GameRegistry` 从 Spring 注入的游戏列表构建索引，拒绝重复 ID。创建时按 `game` 选择规则，缺省值由 `platform.default-game` 指定。加入、恢复和操作通过全平台唯一的六位房间码定位规则。即便请求传入其他游戏 ID，也无法切换已创建房间的规则。

UNO 的创建开关只影响建房与公开目录。关闭后仍注册 `Uno`，服务启动时可以解码与恢复已有房间，老链接与同房再开继续有效。客户端通过 [hub](../platform-server/src/main/resources/static/hub/hub.js) 中的静态映射选择游戏，不拼接外部脚本地址。[公共连接](../platform-server/src/main/resources/static/shared/room-client.js) 管理会话、窗口接管与事件流。退出或切换房间时，页面清除牌区、选择、弹窗、订阅和计时器。阿瓦隆自己的模块负责身份、语音和音效。

## 2. 一次操作如何提交

```mermaid
sequenceDiagram
  participant P as 玩家
  participant W as WebApi
  participant L as LiveRoom
  participant G as RoomEngine / Game
  participant D as SQLite
  P->>W: Cookie + code + window + stage + 命令
  W->>L: 会话摘要与严格类型的字段
  L->>L: 锁定本房间并核验活跃窗口
  L->>G: 从已提交快照生成草稿，按座位执行
  alt 操作过期或越权
    G-->>W: 拒绝，丢弃草稿
    W-->>P: 400 与错误信息
  else 规则允许
    G-->>L: 更新后的草稿
    L->>D: 按旧 rev 条件更新一行
    D-->>L: 写入成功
    L->>L: 替换当前状态，逐个生成视图
    L-->>P: 当前座位的新视图和 SSE 更新
  end
```

- 同一房间的命令、连接变更和定时动作由同一个对象串行处理。不同房间有各自的锁。共用的 SQLite 连接串行执行短语句。网络写入由虚拟线程消费队列完成。
- 投票按 `stage` 和座位校验。其他玩家交票只增加 `rev`，不会让同阶段尚未投票的人失去投票权。换人发言、重新提名或换局都会更新 `stage`。每次开局生成新 `gameId`，旧局身份请求随之失效。
- 更新条件包含旧版本号。写入异常或更新行数不符时放弃草稿，保留上一份已提交视图。SSE 只入队已经提交的个人视图。重复入座返回原座位，重复投票被拒绝。创建接口目前未实现跨请求幂等键。
- 在线状态和收听名单由当前连接推导，可以在同一 `rev` 更新。单连接队列最多 32 帧，积压到 8 帧时优先丢弃新语音。状态队列满时断开，让 EventSource 重连取完整视图。

- UNO 每次决定都更新 `stage`，包括两人局中的连续行动。房间锁内读取当前时间。到达截止时刻后游戏动作失效，由计时器执行默认选择。抓漏和质疑分别使用完整的新时限。出 +4 时冻结同色证据，先处理漏喊，再决定罚抽和赢家。
- [UnoRules](../game-uno/src/main/java/io/boardgame/uno/UnoRules.java) 只操作草稿。[UnoDeck](../game-uno/src/main/java/io/boardgame/uno/UnoDeck.java) 先检查总量再补牌，保留顶牌。电脑策略只接收个人可见信息。过期重连采用游戏钩子 `settleOnResume`，UNO 在首帧前处理一次过期决定，阿瓦隆保持原调度顺序。

## 3. 存档、隐私与恢复

表 `platform_rooms` 的主键是字符串 `code`。另有 `game`、`version`、`rev`、`expires_at` 和 UTF-8 JSON 字节快照 `snapshot`。存储版本来自游戏模块。恢复时只从注册表选择已知状态类型，并检查码、游戏 ID、版本和修订号。遇到不支持的版本会停止启动，避免用新规则覆写旧数据。

| 数据 | 保存位置 | 接收者 |
| --- | --- | --- |
| 原始会话凭据 | 浏览器 HttpOnly Cookie | 仅请求携带，服务端按摘要绑定座位 |
| 角色、开局线索、私人查验 | 数据库快照中的私有牌表 | 本人单独调用身份接口。正常结算只在座位列表公开角色 |
| 未收齐的组队票 | 当前阶段的投票表 | 各人只看提交数量和本人是否已交。收齐后完整票型进入公开历史 |
| 匿名任务 | 统一的已交标记和累计失败数 | 不保存按座位区分的牌值。结算保留任务成败，清空标记和计数 |
| UNO 手牌、刚摸实例与可用动作 | [UnoState](../game-uno/src/main/java/io/boardgame/uno/UnoState.java) 持久化手牌和当前实例，按请求计算动作 | 只有本人有效窗口的 SSE 和 act 通过 `projectActive` 取得 `self`。建房、加入、恢复和等候室均无此字段 |
| UNO 摸牌堆、弃牌堆和质疑证据 | v1 快照，含时间、方向、待处理牌效与回合计数 | [UnoViews](../game-uno/src/main/java/io/boardgame/uno/UnoViews.java) 只投影牌顶、张数、有效色、公开阶段及最多 50 条记录。终局也不公开其他手牌 |
| 聊天、收听、语音 | 进程内最近 100 条聊天、连接和短队列 | 聊天在房内公开。语音只发给已加入收听的其他座位 |

全部玩家离线时开始 30 分钟回收计时。若最后一次断线的截止时间写入失败，当前进程仍按原截止时间判断，调度和正常停机都会重试写入。回收前重新连接会清除待写入的离线时限。服务重启时沿用已记录的过期时间，没有持久化截止时间的房间从恢复时重新计时。没有在线连接时不替玩家推进对局。重连后沿用已持久化的发言截止时刻，过期时推进到下一位。房主离线满 60 秒后由在线的最小真人座号接手。连接断开检测取决于下一次写入或 10 秒心跳。

数据库含明文对局秘密，管理员可读。权限校验只约束应用访问。服务默认绑定回环地址，LAN 配置只适合可信局域网。

[腾讯云部署](tencent.md)使用独立的 `cloud` 配置。Nginx 在 443 端口终止 TLS，重写代理头，关闭响应缓冲，将网页、语音帧、SSE 和其他 API 转发给本机的 `127.0.0.1:18080`。Java 仅信任本机代理传递的协议和来源信息，校验公开来源地址，按客户端 IP 限流。邀请地址通过 `PUBLIC_ORIGIN` 指定，浏览器通过 HTTPS 使用带 Secure 属性的会话 Cookie。云端未开放 Java 和数据库端口。

两种快照当前均为版本 1，按 `(game, version)` 联合判断兼容性。只支持阿瓦隆的程序不能读取混合库。恢复和回退先对副本执行完整性及模块检查，操作见[发布手册](阿瓦隆腾讯云迁移与版本发布手册.md)。

排障时将进程内临时 `trace` 与 `game / phase / rev` 对照。INFO 记录房间生命周期、房主变化与写入耗时，DEBUG 记录换阶段、恢复和接管，ERROR 对同桌连续失败限频 30 秒。避免输出请求体、会话、窗口、身份、牌序或聊天，避免为每个心跳和音频帧打日志。

## 4. 阿瓦隆原方案与现有实现

以 `阿瓦隆多人网页版方案.md`、`阿瓦隆多人网页版技术设计.md` 的场景和验收条件为基础。涉及已有玩家体验的差异时，采用 `RoundTable` v1.4.1 代码与测试所定义的行为。

| 主题 | 方案稿 | 本次迁移 |
| --- | --- | --- |
| 网页和通道 | React、Socket.IO、版本化接口 | 复用原生模块网页、HTTP JSON 和 SSE，保留原路由 |
| 角色 | 固定四个特殊角色 | 保留人数推荐牌组及可选角色、湖中仙女和自由顺序 |
| 组队前发言 | 讨论与提案合并 | 每次提案前从队长开始限时轮流发言，按现有代码允许语音和电脑补位 |
| 任务结算 | 展示失败票总数 | 只公布成败。七人第四任务一张失败仍成功 |
| 刺杀讨论 | 坏人私聊 | 与现有页面相同，只有红方可发言，全房能听到并看到讨论 |
| 中止 | 以全部座位计算多数 | 当前阶段满三分钟可发起，按全部真人严格过半计算，隐藏身份 |
| 存储 | 分表与多语句事务 | 单房间单行快照，单语句原子提交，独立新库 |

## 5. 下一款游戏如何接入

1. 新建独立 Maven 模块，引用 `platform-core`，声明游戏 ID、人数范围、状态类型和快照版本。实现 `Game<S>` 的初始化、开局、行动、个人视图、身份和结算接口。
2. 把私有状态与公开记录分开。按需实现 `deadline` 与 `tick`，定时任务使用服务端传入的时间。通过可见信息驱动电脑行动。测试个人视图不含底牌、超时、越权、重复提交、重启和胜负。
3. 在父工程和 `platform-server` 添加模块依赖，在 [BoardgameApplication](../platform-server/src/main/java/io/boardgame/server/BoardgameApplication.java) 注册 Bean。确认 `/api/games` 列出新项，并验证两种游戏的同名命令不会串房。
4. 在 `static/games/` 实现牌桌、规则说明及释放资源的方法，在大厅静态映射注册按需加载入口。验证缺少对应前端时禁止建房，已保存游戏通过原邀请地址恢复。

当前将所有存量房间载入内存，适合单实例好友房。增加实例前要明确每个房间的唯一写入者、连接路由、定时任务归属和存档升级策略。只共享 SQLite 文件无法解决这些问题。
