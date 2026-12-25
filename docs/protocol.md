# 阿瓦隆接口与验收

本文保留原游戏的调用示例。双游戏的路由、错误码、请求与返回字段以[接口功能说明](接口功能.md)为准。

## 双游戏兼容变化

- 旧请求省略 `game` 仍创建阿瓦隆，原 `/r/{code}`、Cookie、`/health` 与身份和语音路径保留。首页改为大厅。进房后按服务端记录选择牌桌，传入错配的 `game` 会被拒绝。
- 新增 `game=uno`，建房必传 2–10 的整数 `size` 和布尔值 `practice`，不传 `config`。配置变更只传新人数。不支持身份、发言和语音接口。云端启动配置默认关闭 UNO 新建，存量恢复独立于目录。
- UNO 对外仍是同一份视图。公共字段与游戏字段都在顶层。已发牌的本人活动连接另有 `self`，只经 SSE 和 act 返回。握手不含私牌。个人可选动作和牌实例每次重新计算。阿瓦隆通过 `/api/identity` 取得个人资料，保持原状。
- UNO 每一个决定使用新 `stage`，服务端以锁内时钟判定是否过期。规则包含首翻选色、摸后选择、补喊与抓漏、回应 +4、异常流局换庄，详见[边界回归](圆桌游馆/03-接口与边界判例.md)。

Java 服务保留 RoundTable v1.4.1 的页面协议。HTTP 使用 JSON，推送使用 SSE。文中地址以默认本机模式为例。

## 1. 请求顺序

| 请求 | 关键参数 | 响应 |
| --- | --- | --- |
| `GET /health` | 无 | 服务状态、兼容协议版本、后端标识和 LAN 模式 |
| `GET /api/games` | 无 | 当前允许新建的游戏。默认本机为 `avalon`、`uno` |
| `GET /api/session` | 首次访问或续接 | 设定或沿用 `avalon_session` Cookie，返回可邀请地址 |
| `POST /api/create` | `name`、`size`，可选 `game`、`practice`、`config` | 房主视图。默认普通房，试玩自动补齐电脑并发牌 |
| `POST /api/join` | `code`、`name` | 同一会话返回原座位，否则分配最小空座 |
| `POST /api/recover` | `code` | 本人视图。无座位或房间不存在返回 JSON `null` |
| `GET /api/events` | 查询参数 `room`、`window`，接管时增加 `replace` | SSE 完整个人视图与命名事件 |
| `POST /api/identity` | `code`、`window`、`gameId` 或 `stage` | 本人角色、线索、查验记录 |
| `POST /api/act` | `code`、`window`、`stage`、`type` 和对应字段 | 提交后的本人视图，离开后为 JSON `null` |
| `POST /api/listen` | `code`、`window`、`enabled` | 切换当前连接的收听状态 |
| `POST /api/voice` | `code`、`window`、`stage`、`seq`、`pcm` | 服务端核验发言权，仅转发同房其他收听者 |

所有 POST 请求携带与页面地址一致的 `Origin`、`Content-Type: application/json` 和会话 Cookie。请求体上限 4096 字节。通过 Cookie 和活跃窗口确定操作者。客户端传来的角色、房主和操作者座号没有授权作用。

### 创建一个试玩房间

```json
{
  "game": "avalon",
  "name": "青山",
  "size": 7,
  "practice": true,
  "config": {
    "percival": true,
    "morgana": true,
    "mordred": true,
    "oberon": false,
    "lady": false,
    "free": false
  }
}
```

`config` 可整体省略，指定时六个字段都要是布尔值。每个浏览器窗口生成一个随机的 32 位小写十六进制字符串。获取建房结果中的 `code` 后建立如下连接。示例中的房间码和窗口标识需要替换。

```text
GET /api/events?room=012345&window=0123456789abcdef0123456789abcdef
```

收到首个视图后，可用当前的 `gameId` 查看身份，用当前的 `stage` 确认认牌。通过 `gameId` 翻牌可以跨阶段进行。对局结束前，其他座位的角色不会出现在公共座位表。

```json
{
  "code": "012345",
  "window": "0123456789abcdef0123456789abcdef",
  "stage": "替换为个人视图中的 stage",
  "type": "confirm"
}
```

### SSE 事件

| 事件 | 客户端动作 |
| --- | --- |
| 默认 `message` | 接收完整个人视图。忽略低于当前 `rev` 的旧消息，允许同版本在线状态更新 |
| `occupied` | 另一窗口持有座位。询问用户后才把原窗口标识作为 `replace` 重连 |
| `replaced` | 关闭旧连接，收起身份和麦克风，停止发送操作 |
| `gone` | 座位已释放或无权进入，关闭连接 |
| `voice` | 校验阶段后播放其他收听成员的音频。16 kHz 单声道，80 ms 一帧，2560 字节 PCM 编码为 Base64 |

## 2. 行动与阶段

```mermaid
stateDiagram-v2
  [*] --> lobby
  lobby --> reveal: 全员在线准备后开局或试玩
  reveal --> discuss: 全员确认
  discuss --> discuss: 下一位发言
  discuss --> propose: 全员说完
  propose --> vote: 队长提交名单
  vote --> discuss: 否决并换队长
  vote --> end: 本轮第五次否决
  vote --> mission: 严格过半
  mission --> discuss: 下一次任务
  mission --> inspect: 需要查验
  inspect --> discuss: 标记转交
  mission --> assassin: 第三次成功
  mission --> end: 第三次失败
  assassin --> end: 刺客确认目标
  end --> lobby: 普通房再开
  aborted --> lobby: 普通房再开
```

任一进行中阶段都可按超时规则投票中止。中止后进入 `aborted`，不公开角色。试玩房再开时直接重新发牌。

| 场景 | `type` 与附加字段 |
| --- | --- |
| 等候室 | `ready(ready)`、`leave`。房主另有 `kick(seat)`、`fill`、`speech(seconds)`、`config(size, config)`、`start` |
| 认牌和发言 | `confirm`、`passMic`。每人 30–300 秒，步长 30 秒，默认 60 秒 |
| 组队与表决 | `propose(quest, team)`、`vote(yes)`。每次否决更换队长，平票否决 |
| 任务和查验 | `mission(success)`、`inspect(target)`。蓝方只能交成功 |
| 刺杀与再开 | `strike(target)`、`rematch` |
| 聊天、提醒、中止 | `chat(text)`、`remind`、`abort(pollId)`。当前阶段满 60 秒可提醒一次，满 180 秒可发起中止，首次不传表决 ID，后续 60 秒内须带返回的 ID |

非法操作返回 HTTP 400 与 `{"error":"原因"}`，来源不符返回 403，按 IP 限流返回 429。收到阶段变化错误后重新获取视图，不应在新阶段自动重放上一阶段的动作。

## 3. 测试对应关系

| 验收项 | 可执行测试 |
| --- | --- |
| 六种人数、角色数量、任务人数及配置校验 | [AvalonRulesTest](../game-avalon/src/test/java/io/boardgame/avalon/AvalonRulesTest.java) |
| 发言截止时间、身份隔离、五次否决、任务门槛、查验、自由顺序、中止与 600 局模拟 | [AvalonTest](../game-avalon/src/test/java/io/boardgame/avalon/AvalonTest.java) |
| 技术设计第 8 节固定七人局 | 同文件 `sevenSeatAcceptanceScenario`。3 号提案 3∶4 否决，4 号提案 4∶3 通过，只有 6 号改票。第四任务一张失败仍成功，分别验证刺中和刺错 |
| 准备失效、房主移交、回收、重启恢复发言、写入失败回滚 | [RoomServiceTest](../platform-server/src/test/java/io/boardgame/server/RoomServiceTest.java) |
| 实际 JAR、持久化重启、接管、来源校验、语音隔离、卡图、并发抢座和完整五人局 | [roundtable.test.mjs](../verification/roundtable.test.mjs) |

本机集成测试以独立 Cookie 和 SSE 连接模拟玩家，语音测试采用固定样本帧。设备麦克风权限、扬声器播放、移动网络切换和公网证书属于实机验收范围。
