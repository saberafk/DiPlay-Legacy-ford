# 福特 SYNC+ 仪表投射

现象：CarPlay 连上后中控有导航，仪表上只有一个指南针，没有转向箭头。

SYNC+ 的仪表不读 CarPlay，也不读我们自己的界面。它认两条出口，都是百度导航那套词汇：

| 出口 | 谁在画 | 依赖 | 代码 |
|---|---|---|---|
| 广播 | 车机预装的仪表应用 | 装了 `com.baidu.xiaoduos.instrumentcluster` | `BaiduClusterOutput` + `BaiduClusterBroadcast` |
| 本地 TCP | 原厂仪表进程自己连过来 | 它能连 127.0.0.1 的 9293 等端口 | `FordHudGateway` |

两条出口同一份数据，同时开、同时关，由设置里**导航 → 福特 SYNC+ 仪表 → 仪表投射**一个开关控制，
默认开启。

## 数据从哪来

`CarPlayGlance.Snapshot`（iAP2 0x5201 / 0x5202）：`maneuverType`、`distanceMeters`、`road`、
`remainingMeters`、`remainingSeconds`、`arrivalEpochSeconds`、`song`。三条通道都只吃这个结构。

iAP2 没有"路线结束"字段，所以用"转向、剩余距离、剩余时间、到达时间全空"等价判定；只判转向为空会把
路口等待误杀，于是再加 8 秒静默兜底。连上断开时先保持 1 秒再关，避免一次重连抖动就闪卡片。

## 广播

四条一起发（开）：`ACTION_PHONE_NAV_ACTIVE_OPEN`、`com.baidu.naviauto.STANDARD_BROADCAST_SEND`
（`KEY_TYPE=10101`、`MODULE_TYPE=NAVI`）、`com.baidu.naviauto.start_navigation`、
`com.baidu.car.navi.STATE(state=TRUE)`。关闭换成 CLOSE / 10100 / stop_navigation / state=FALSE。

单个转向同一条广播，字段名重复塞（不同版本的仪表读不同的键）：`KEY_TURNTYPE` / `turnType` /
`maneuverId` / `resid` 都是转向码；`distance` / `remainDistance` / `remainDist` / `remain_dist` /
`DistanceToNextManeuver` 都是距离；`StreetName` / `CurentStreetName`（拼写就这么写的）/ `road_name`
都是路名。

节流：转向变化立刻发；同一转向每 2 秒重发一次，剩余距离每 15 秒重发一次。仪表端会丢帧，重发比握手便宜。

## 本地 TCP

内置端口表 `9293, 9394, 9410, 54321..54326`，逐个绑，绑上的留下；5 秒一轮的守护线程会补绑被百度地图
先占走、后来让出来的端口。一个都没绑上就整条通道不工作（日志 `no free navigation port`）。

**不同车型连的端口不一样。** 内置表覆盖的是 i.MX8 SYNC+ 那批（9293）和更早期那批（9394 /
54321..54326），林肯冒险家之类的车型可能改用别的端口——那时网关一个口都收不到连接，仪表不亮，
日志里 `dialledPort=none`。

### 绑定前先看内核表

`/proc/net/tcp` 与 `/proc/net/tcp6` 里每一行就是一个 socket：`st=0A` 是 LISTEN，`local_address` 是
`IP:PORT`（十六进制），`uid` 说明谁持有。一次文件读就能拿到全部监听口，比「连一次试试、每个口等超时」
便宜得多；拿不到时（Android 10+ 普通应用已不可读）退回到「bind 失败即跳过」的老行为，不报错。

`LocalPortTable` 做三件事：解析表（只认 LISTEN）、把别人持有的口剔出来、把 uid 翻译成包名。网关在
`bindPorts` 里先用它把「别人正占着的口」跳过并记一次日志（`port 9293 held by uid 10086`），守护线程
每 5 秒重试时同样走这条路——所以百度地图退出后 9293 会被自然接管，不用等 bind 失败。

`describe()` 里三个字段连起来看就能定位现场：

```
primary=9293 ports=9394,9410,54321..        ← 我们绑上了哪些
dialledPort=9293                            ← 仪表实际连的哪个（鉴权成功那一刻）
heldBy=9293=com.baidu.BaiduMap              ← 别人占着的口及其包名
```

主口 9293 单列，不和备选口混：它会被百度地图长期占用，也可能长期没人监听（只有导航真正开始才出现），
这两种现场混在一起时日志读不出结论。

### 端口是怎么定下来的

- **不能被动检测**：仪表 connect() 一个我们没监听的口，内核直接回 RST；车机上没有 root 也没有
  loopback 抓包权限，我们看不到任何痕迹。唯一的"检测"就是先占住候选口，看谁真的连上来并鉴权。
- **候选集**：内置表 + 手填（`9294`、`9300-9310` 都认，范围会展开）+ **学到的端口**。
- **记忆**：仪表在某个口上鉴权成功，就把这个口写进 `ford_cluster_learned_port`，下次启动排在
  候选集最前面（日志 `instrument dialled port N; remembered for the next start`）。设置里那一行会
  显示「已记 N」。
- **学习时不重绑**：鉴权那一刻正连着客户端，重绑会把它踢掉；学到的端口从下一次 start 生效。
- 只追加不去掉内置表：多绑一个空闲端口没有代价，少绑一个就整条通道哑掉。

### 两种用法

1. 已知端口：设置 → 导航 → 福特 SYNC+ 仪表 → **额外端口**，填 `9294` 或 `9300-9310`，保存即重绑。
2. 未知端口：把手头可疑的口一次填进去（用范围最省事），启动网关让仪表连；哪个口鉴权成功就被
   记住，之后可以清空额外端口，靠记忆的那个口继续工作。

帧 = 4 字节大端长度 + JSON + `\r\n`，单帧上限 262144。信封：

```json
{"data":{"messageType":100,"messageData":{...}},
 "error":{"errorCode":0,"errorMessage":"ok"},"msgId":7,"sendTime":1733567890123}
```

- 收到 10 心跳、11 鉴权；鉴权回 12，内容 `repMsg=AUTHORIZE_SUCCESS_MSG`、`serverVersion=3.0.2.124`
- 鉴权后依次发 108 / 107 / 112 / 113 握手（新旧版本要求不一样，多一条无害，少一条可能整套不亮）
- 之后推 100 转向、103 剩余、104 路名；每两秒补一次 14 心跳，否则仪表判超时断开
- 路线结束发 109 并断开

推送线程 1 秒一轮，内容有变化才发。

## 转向码

苹果类型 → 仪表图标码，表在 `BaiduTurn`。环岛是 `28..46 → 10 (ring_out)`，`6 → 9 (ring)`；
右前 `21 / 48 / 53 … → 2`；左 `1 / 20 / 47 → 7`；左前 `13 / 22 / 49 / 52 → 8`；掉头 `4 / 18 / 19 / 26 → 0`；
到达 `10 / 12 / 24 / 25 / 27 → 24`；其余兜底 `1 (turn_front)`。

兜底会画成直行——安全但会把没见过的类型藏起来。没映射过的类型记在
`diplay_cluster_diag/unknown_types`（形如 `99:2,57:1`），跑几天就知道该补哪些。

## 调试

- 关掉开关：`FordClusterSettings.setEnabled(context, false)`，两条出口一起停，端口释放
- 状态一行：`BaiduClusterOutput.describe()`，含 `listening/open/turn/remain` 与网关的
  `ports/clients/handshaked/lastApp`
- 广播失败不会报错（没人接就静默丢弃），先看 `available()` 的包是否存在

## 已知未验

- 广播通道在 SYNC+ 实车未采样：车机若没装那个包，只有 TCP 通道在工作
- 转向码三族（环岛 / type 21 / type 48）需要实车确认
