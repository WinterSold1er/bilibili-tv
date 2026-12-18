# tools/tv-e2e — TCL 电视实机 E2E 工具链

针对 TCL `tcl_m7642`（Android 9，固件 `V8-T652T01-LF1V446`，1920x1080，无 root）的
adb 实机操作工具集。设备经 ssh 隧道暴露为 `adb serial = 127.0.0.1:15555`。
**所有脚本都支持 `TV_ADB_SERIAL` 环境变量覆盖 serial，默认即 `127.0.0.1:15555`；
每条 adb 命令都显式 `-s` 指定，绝不触碰其他设备（本机另有 emulator-5554 /
emulator-5556 两个 redroid，禁止操作）。禁止 `adb kill-server`；禁止 `adb install`。**

**证据铁律（2026-12-13 修订）：失败、证据不可用一律显式状态 + 非零退出码；
绝不把 `UNKNOWN` 呈现为 `PASS`，绝不把「拿不到日志」呈现为「没有 FATAL」。**

## ⚠ 硬事实：本固件阻断 logcat，FATAL 计数不可信（实测，勿回退）

`tcl_m7642` 固件阻断用户态日志的写入→读取路径。以下全部为 2026-12-13 真机取证：

| 取证命令 | 实测结果 |
|---|---|
| `adb -s 127.0.0.1:15555 logcat -d` | rc=0，603 行——**全部是内核 audit/avc 噪音**（`top` 进程 SELinux 拒绝，pid 8740/8744 等），无任何应用日志 |
| `adb -s 127.0.0.1:15555 logcat -d -b crash` | **恒 0 行 0 字节**；`logcat -g` 显示 crash 环形缓冲 consumed **0b**（从未写入） |
| `adb -s 127.0.0.1:15555 logcat --pid=<app> -d` | App 空闲时 0 行；播放中仅出现归属 app pid 的**内核 audit 行**与 1 条 libc 属性错误行——不构成可计数证据 |
| `adb -s 127.0.0.1:15555 logcat -d -s AndroidRuntime:E MediaCodec:E` | 仅 1 行（`--------- beginning of main` 头），0 条实际日志 |
| **阳性对照（决定性）**：`adb shell log -t TV_E2E_PROBE -p i msg` 注入 | 注入 rc=0，但 `logcat -d -s TV_E2E_PROBE` **永远读不回**（多次复测，含 `logcat -c` 清空后注入） |
| **冷启动对照（决定性）**：force-stop + am start + 6s 窗口 | 新 pid 存活，`logcat -d` 中该 pid 日志 **0 行**、app tag 0 行（缓冲仅 171 行内核噪音） |

机制属性（同次取证）：`persist.sys.logd.level=[S]`（静默）、`init.svc.tclklogd=[stopped]`
（TCL 自有日志服务未运行）、`logd.klogd=false`。

**结论：在本机型上，logcat 的任何计数（FATAL/ERROR/行数）都不具证据效力。
「0 行」既不能证明健康，也不能证明异常——正确状态是 `UNKNOWN`/`LOGCAT_UNAVAILABLE`。
旧版工具链把「0 行」解释为「窗口内无关键字，属正常」并标注「实测通过」，是制造虚假
安全结论的缺陷，已废弃。`tvlog.sh` / `tvhealth.sh` 现以阳性对照探测通道可用性，
不可用即拒绝给出健康结论。**

## 三态健康检查（tvhealth.sh）

| 状态 | 退出码 | 含义 |
|---|---|---|
| `HEALTHY` | 0 | 证据通道可用且无负面证据 |
| `DEGRADED` | 1 | 有实锤负面证据（可信通道 FATAL>0 / dropbox 有目标包崩溃 / App 版本不可读） |
| `UNKNOWN` | 2 | 证据通道不可用（本机型 logcat 被阻断即此态）——**≠ 有问题，也 ≠ 健康** |
| `CONNECT_FAIL` | 3 | 隧道/adb 连通性失败（基础设施问题） |

**在 tcl_m7642 上本体检恒为 UNKNOWN 或 DEGRADED——这是预期行为（证据通道确实
不存在），不是脚本故障。**替代证据通道状态（dropbox / media.metrics / tombstones）
会随体检一并输出。

## 脚本清单与用法

> **并发铁律：所有触碰设备的操作必须经 `tvlock.sh` 包裹串行。**各设备脚本自身
> 不取锁；未经 tvlock 包裹运行时会在 stderr 打 `WARN: 未持有设备锁`（不改退出码）。
> tvlock.sh 通过 `TV_LOCK_HELD=1` 环境变量向子命令传播持锁状态。

### tvlock.sh `<command...>` — 设备互斥包装
```bash
tools/tv-e2e/tvlock.sh tools/tv-e2e/tvscreen.sh /tmp/shot.png
tools/tv-e2e/tvlock.sh tools/tv-e2e/tvhealth.sh
```
- 基于 `flock -w 600 /tmp/tv-device.lock`；600s 拿不到锁报错退出 1；子命令退出码原样透传。
- `TV_LOCK_FILE` / `TV_LOCK_TIMEOUT` 可覆盖。

### tvconnect.sh — 电视通道恢复（ssh 隧道 + adb connect + 等待 device）
```bash
tools/tv-e2e/tvconnect.sh                   # 常规恢复
tools/tv-e2e/tvconnect.sh --rebuild-tunnel  # 强制重建隧道（疑似半开死隧道）
```
- 流程：跳板机可达性检查 → 复用/重建 `ssh -f -N -L 15555:192.168.15.126:5555 weather`
  → `adb connect 127.0.0.1:15555` → 轮询直到 `adb devices` 出现 `device`（每阶段
  默认 45s；失败且跳板仍可达时自动重建隧道再试一次）。
- 退出码 0 仅当目标 serial 真正 `device`；否则打印诊断证据链后 exit 1——**绝不静默成功**。
- 会顺带清理被 clash-meta TUN 劫持产生的 `192.168.15.126:5555 offline` 假条目
  （只 disconnect 该 serial，不触碰 emulator-5554/5556）。
- 环境变量：`TV_JUMP_HOST` / `TV_TARGET_HOST` / `TV_TARGET_PORT` / `TV_TUNNEL_PORT` /
  `TV_ADB_SERIAL` / `TV_CONNECT_TIMEOUT`。
- 本脚本不执行设备操作（无按键/UI 影响），无需 tvlock；恢复后的设备操作仍须走
  `tvlock.sh`。故障背景与实证见下文「通道恢复」小节。

### tvhealth.sh — 三态体检
```bash
tools/tv-e2e/tvlock.sh tools/tv-e2e/tvhealth.sh
```
输出：TCP 隧道 → adb 状态 → 前台焦点/Activity → App 进程/版本 → **logcat 阳性对照**
（`tvlib.sh probe_logcat`：注入已知日志→读回）→ FATAL 计数（**标注证据效力**）→
dropbox / tombstones / media.metrics 通道状态 → 三态判定。退出码见上表。

### tvlog.sh `start|dump|stop` — logcat 采集（带通道可用性门禁）
```bash
tools/tv-e2e/tvlock.sh tools/tv-e2e/tvlog.sh start   # 阳性对照通过才建立采集
tools/tv-e2e/tvlock.sh tools/tv-e2e/tvlog.sh dump    # 0 行必附 LOGCAT_STATUS 警告
tools/tv-e2e/tvlock.sh tools/tv-e2e/tvlog.sh stop
```
- `start` 先做阳性对照；失败 → `LOGCAT_UNAVAILABLE` + **退出码 3**，拒绝建立采集
  （空文件会被误读为「无 FATAL」）。通过 → 清空缓冲 + 后台采集（过滤
  `FATAL|AndroidRuntime|MediaCodec|ExoPlayer|error`）。
- `dump` 行数为 0 时强制重新探测并打印 `LOGCAT_STATUS: OK|UNAVAILABLE`；UNAVAILABLE
  时附明确 WARNING——**0 行不可解读为「无 FATAL / 应用健康」**。
- 退出码：0=成功 1=错误 3=LOGCAT_UNAVAILABLE。`TV_LOG_DIR` 默认 `/tmp/tv-e2e-logs`。
- **本机型实测：start 恒报 LOGCAT_UNAVAILABLE（rc=3）——预期行为。取证改用
  tvcrash.sh / tvmetrics.sh / tvdump.sh。**

### tvscreen.sh `<out.png>` — 截图 + 画面内容判据
```bash
tools/tv-e2e/tvlock.sh tools/tv-e2e/tvscreen.sh /tmp/shot.png
```
- 自动剥离固件 banner（实测 44-45 字节，按 PNG 魔数定位，幂等）；校验魔数 + IEND。
- **画面内容判据（2026-12-13 新增）**：PNG 合法 ≠ 画面正常。播放中 screencap 受
  HWC 限制常全黑（实测 mean≈0.25/255）。按灰度直方图判：
  - `mean < 2/255` → **FRAME_BLACK**（rc=2）：截图不构成界面证据，改用 tvdump.sh/tvmetrics.sh；
  - `mean>=2 且 stdev<1` → **SUSPECT_BLACK**（rc=3）：近单色帧，证据存疑；
  - 其余 → OK（rc=0，附 mean/stdev 实测值）；
  - python3-PIL 缺失 → FRAME_ANALYSIS_UNAVAILABLE（rc=4，画面未验证，绝不当 OK）。
- 退出码：0=OK 1=硬错误 2=FRAME_BLACK 3=SUSPECT_BLACK 4=PIL 缺失。

### tvkey.sh `<KEYCODE>` / tvtap.sh `<x> <y>` — 按键/坐标点击
```bash
tools/tv-e2e/tvlock.sh tools/tv-e2e/tvkey.sh DPAD_CENTER
tools/tv-e2e/tvlock.sh tools/tv-e2e/tvtap.sh 960 540
```
- **证据强度边界：仅证明 `input` 命令已发出（adb rc=0），不证明电视消费了按键、
  焦点发生转移或 UI 有响应。**验证 UI 响应必须另取证据：tvdump.sh（View 层文案
  变化）/ tvscreen.sh（画面，注意黑帧判据）/ tvmetrics.sh（播放指标变化）。
- tvkey 别名：`DPAD_UP/DOWN/LEFT/RIGHT/CENTER`、`BACK`、`HOME`、`MENU`、`ENTER`、
  `EXIT`、`MEDIA_PLAY_PAUSE`（`PLAY/PAUSE/PLAYPAUSE` 同义）、`VOLUME_UP/DOWN`、`POWER`；
  也可直接给十进制数字键码。`TV_SETTLE` 默认 0.8s。tvtap 坐标为物理像素（1920x1080），
  超界打 WARN 但仍发送。
- **⚠ 禁止用 `POWER` 键做黑屏测试**：实测 keyevent 26 使电视待机并**切断网络 adb**
  （设备 offline，ping 不可达，adb 无法再发唤醒键），只能等物理唤醒——见「已知坑 8」。

### tvlaunch.sh [--cold|--warm] — 拉起/重启 App 并等待稳定
```bash
tools/tv-e2e/tvlock.sh tools/tv-e2e/tvlaunch.sh --cold
```
- 目标 `com.wintersold1er.bilitv/.MainActivity`；稳定判据：前台 Activity 属于该包
  且连续 2 次（间隔 1s）不变。`TV_LAUNCH_TIMEOUT` 默认 20s。
- **证据强度边界：只证明前台 Activity 字符串稳定，不证明 UI 已正确渲染——
  ANR 黑屏、Surface 未出图照样通过。**界面正确性须用 tvdump.sh / tvscreen.sh 取证。

### tvcrash.sh [--pkg NAME] [--all] — 崩溃痕迹取证
```bash
tools/tv-e2e/tvlock.sh tools/tv-e2e/tvcrash.sh          # 默认目标包 bilitv
tools/tv-e2e/tvlock.sh tools/tv-e2e/tvcrash.sh --all   # 整机全部条目全文
```
- 逐通道如实输出可用性：`dropbox`（本机型**可用**，含 data_app_crash /
  data_app_native_crash / data_app_anr 全文）、`/data/tombstones`（无 root
  **不可读**，预期内）、`logcat crash 缓冲`（**不可信**——固件阻断写入路径，
  0 行不构成「无崩溃」证据）。
- 退出码：0=采集完成且可用通道内无目标包崩溃（结论行附通道限定，不外推「绝对
  无崩溃」）1=基础设施错误 2=发现目标包崩溃证据 3=所有崩溃通道均不可用。

### tvmetrics.sh [--raw|--pkg|--pid|--uid] — 解码指标摘要
```bash
tools/tv-e2e/tvlock.sh tools/tv-e2e/tvmetrics.sh
tools/tv-e2e/tvlock.sh tools/tv-e2e/tvmetrics.sh --pid $(adb -s 127.0.0.1:15555 shell pidof com.wintersold1er.bilitv)
```
- 封装 `dumpsys media.metrics`（**本机型唯一的解码诊断通道**，实测可用）：
  按记录 id 排序、kv 按 key 排序的可 diff 摘要 + 聚合行（records_total /
  dropped_frames_total / codecs 计数）。记录字段语义按 2026-12-13 样本反推：
  f3=uid、f6=pid（与 dropbox 崩溃 pid 交叉验证一致）、f8=纳秒时间戳；pkg 字段
  仅部分记录携带（有时是 uid 名）——按包过滤落空时改用 --pid/--uid。
- **0 条记录 / 0 条匹配 ≠ 解码健康**，仅表示无已结算指标（指标有结算周期）。
- 退出码：0=通道可用（含 0 条，会明示）1=设备错误 3=MEDIA_METRICS_UNAVAILABLE。

### tvdump.sh [out.xml] — View 层界面取证（黑屏时唯一手段）
```bash
tools/tv-e2e/tvlock.sh tools/tv-e2e/tvdump.sh
```
- 封装 `uiautomator dump` + 解析：节点总数、可见文案清单（文案 + bounds +
  resource-id + 焦点态）。播放中 screencap 全黑时这是**唯一**的界面取证手段。
- dump 成功但 0 条文案时明示「播放画面可能无文本节点；不等于界面异常，也不
  等于界面正常」。设备端临时文件用后清理。
- 退出码：0=dump 成功 1=设备错误 3=UI_DUMP_UNAVAILABLE（未生成文件/XML 不可解析）。
- 注意：该固件 dump 前先打一条 `mkdir: '/data/local/tmp/dalvik-cache': Permission
  denied` 噪音——无害，以文件是否生成为准。

### tvlib.sh — 共享库（被 source，不单独执行）
- `probe_logcat`：logcat 阳性对照探测的**唯一实现**（tvlog/tvhealth/tvcrash 共用，
  避免语义漂移）。注入唯一 tag 日志→读回；读不回即 UNAVAILABLE。
- `lock_warn` / `device_online`。

## 已知设备坑

1. **screencap banner 污染**：`adb exec-out screencap -p` 输出前部有
   `Init wrapper sys mutex successfully. Pid:xxxx\n`（实测 44-45 字节），PNG 魔数
   不在第 0 字节。`tvscreen.sh` 按魔数定位剥离；已是合法 PNG 则不动（幂等）。
2. **无 root 只读边界**：`/data/data/...`、`/data/tombstones/`、`/data/anr`、
   `dmesg` 均 Permission denied（实测）。崩溃痕迹靠 dropbox；内核日志靠 logcat
   里归属的内核 audit 行（且仅内核类）。
3. **并发污染**：同一台电视多个成员并发操作会互相污染 UI 状态。
   **所有设备操作必须经 `tvlock.sh` 串行化**；脚本未持锁运行会打 WARN。
4. **禁止安装**：TCL 固件硬禁 `adb install`（必须走 TCL PackageInstallerService），
   本工具链不含也不得加入安装操作。
5. **禁止 `adb kill-server`**：会连带打断其他 redroid 容器与隧道会话。
6. **前台 Activity 提取**：`dumpsys activity activities` 的 `mResumedActivity` 行
   格式为 `ActivityRecord{hash u0 pkg/.Activity tN}`，需提取组件段；`dumpsys window`
   的 `mCurrentFocus` 为焦点权威来源，两者并列输出。
7. **播放中 screencap 全黑（HWC 限制）**：视频 overlay 不被截图捕获，实测黑帧
   mean≈0.25/255。旧版 tvscreen 对黑帧打印「OK」是虚假成功——现有 FRAME_BLACK
   判据（mean<2）拦截。黑屏期间界面取证用 tvdump.sh / tvmetrics.sh。
8. **POWER 键待机切断网络 adb（2026-12-13 实测事故）**：`input keyevent 26` 使
   电视待机后，设备从 adb 列表消失（offline）、局域网 ping 不可达、5555 端口关闭、
   ARP 条目老化——**adb 无法再发任何键（包括唤醒键）**，只能等物理遥控器/电源键
   唤醒或设备自行恢复。禁止用 POWER 键做黑屏/待机测试；黑屏判据用播放中截图
   （HWC 全黑）验证，不用 POWER。
9. **logcat 被固件阻断**：见文首「硬事实」。一切基于 logcat 计数的「健康」结论
   在本机型无效。
10. **uiautomator dump 噪音**：dump 前打印 `mkdir: '/data/local/tmp/dalvik-cache':
    Permission denied`，无害；以 `/sdcard` 下文件是否生成为成功判据。

## 证据强度总览（勿越界解读）

| 脚本 | 它证明什么 | 它不能证明什么 |
|---|---|---|
| tvkey.sh / tvtap.sh | input 命令已发出（adb rc=0） | 电视消费了事件、焦点转移、UI 响应 |
| tvlaunch.sh | 前台 Activity 字符串稳定 | UI 正确渲染（ANR/黑屏照样通过） |
| tvscreen.sh | PNG 完整 + 画面非黑（mean/stdev 判据） | 画面内容正确（文案/UI 逻辑用 tvdump） |
| tvlog.sh | 仅当阳性对照通过时的日志计数 | 本机型：什么都不能（通道不存在） |
| tvhealth.sh | 三态结论 + 各通道状态 | 本机型恒 UNKNOWN/DEGRADED（预期） |
| tvcrash.sh | 可用通道（dropbox）内的崩溃痕迹 | 被阻断通道（crash 缓冲）外的崩溃 |
| tvmetrics.sh | 已结算的解码/播放指标 | 未结算窗口；0 条 ≠ 健康 |
| tvdump.sh | dump 时刻的 View 层文案/坐标 | dump 之后的 UI 变化；无文案 ≠ 界面异常 |

## 失效恢复步骤

隧道断（报 connection refused / 端口不可达）：
```bash
ssh -f -N -L 15555:192.168.15.126:5555 weather
adb connect 127.0.0.1:15555
```
设备 offline：`adb disconnect 127.0.0.1:15555` 后重新 connect。
App 卡死：`tvlaunch.sh --cold`。
**电视待机（POWER 事故/人工待机）**：网络 adb 不可达，adb 侧无任何唤醒手段；
需物理遥控器/机身按键唤醒，或等待设备自行恢复（可后台轮询
`adb connect 127.0.0.1:15555` 直至 state=device，或直接跑 `tvconnect.sh`——
它内置等待与诊断）。

## 通道恢复（tvconnect.sh 与 2026-12-13 失联排查实录）

### 一键恢复

```bash
tools/tv-e2e/tvconnect.sh    # 建隧道 + adb connect + 等待 device，失败给诊断
```

### 2026-12-13 20:0x 失联事件：根因判定（真实输出，未加修饰）

**现象**：`ssh weather` 连接超时；`adb connect 192.168.15.126:5555` 后 state=offline；
但同一时刻 `ping 192.168.15.126` 竟 0% 丢包、RTT 0.27ms，TCP 5555 也能"连上"——
表面矛盾，极具迷惑性。

**根因①（主因）：weather 跳板机离线。** 它是本机到电视网段 192.168.15.0/24 的
唯一通路，它一睡通道必断：

```text
$ tailscale status | grep weather-report
100.124.117.30  weather-report  ...  active; relay "sfo"; offline, last seen 1h ago, tx 8580 rx 0
$ tailscale ping -c 5 100.124.117.30     # 5 次全部 timed out / no reply
$ ssh -o ConnectTimeout=8 weather true   # Connection timed out（8s 与 20s 两档均超时）
```

**根因②（混淆源）：本机 clash-meta TUN 伪造应答。** `Meta` 接口是
`~/.local/share/clash-meta/clash-meta` 的 TUN（config：`tun.enable: true`、
`enhanced-mode: fake-ip`、`fake-ip-range: 172.20.0.1/16`）。策略路由把发往
192.168.15.0/24 的包全部吸进 TUN（`ip rule` 9002 → table 2022 →
`default via 172.20.0.2 dev Meta`），而本机物理网段是 192.168.0.0/24，主路由表
对 15.x 无任何路由——clash-meta 的 gvisor netstack 在**本地**应答了 ping 和 TCP
握手，真实报文一个都没出门。tcpdump 决定性实证：

```text
$ sudo tcpdump -ni Meta icmp                     # ping 期间
20:13:36.916 IP 172.20.0.1 > 192.168.15.126: ICMP echo request ...
20:13:36.916 IP 192.168.15.126 > 172.20.0.1: ICMP echo reply ...   # ← 0.3ms 后由 TUN 内本地生成
$ sudo tcpdump -ni eno1np0 'icmp and host 192.168.15.126'
0 packets captured                               # ← 物理网卡零真实报文
$ sudo tcpdump -ni Meta 'tcp port 5555'          # 手工发 000chost::\0 期间
SYN → 0.3ms 后 SYN-ACK（gvisor 本地握手）→ 发出 11 字节 adb CNXN → 只收到空 ACK，无任何数据
```

这正是「TCP 层 OPEN 但 adb 协议不应答 / offline」的成因。
**铁律：从本机对 192.168.15.126 的 ping/TCP 结果永远不能作为电视可达性证据；
唯一有效判据是隧道 serial 上的 adb state。**（clash-meta 的 `Private_IP → direct`
规则即使生效，direct socket 经 fwmark 走主表 → 无路由 → 同样到不了电视。）

**尝试过的全部恢复路径（均失败，均实测）**：

| # | 路径 | 结果 |
|---|------|------|
| 1 | `ssh weather`（ConnectTimeout 8s/20s） | Connection timed out |
| 2 | `tailscale ping 100.124.117.30` ×5 | 全部无应答（节点 offline，last seen 1h ago，rx 0） |
| 3 | 临时路由 `192.168.15.0/24 via 192.168.0.1`（绕过 TUN，table 2022，测毕已清理还原） | ping 100% 丢包、TCP 无应答——网关不路由 15.x 网段 |
| 4 | conan（192.168.0.93，同网段）上 ping 电视 | 100% 丢包 |
| 5 | gpu-5090-minor / gpu-5090-major（Tailscale active）上 ping 电视 | 均 100% 丢包（不在电视网段） |
| 6 | 扫描本机网段 192.168.0.0/24 全部 254 台的 :5555 | 无主机开放（电视不在本网段） |
| 7 | eno2np1 第二网口（carrier=1 但无 IP） | 抓包所见 ARP/NBNS 均为 192.168.0.x 流量——同属本网段，非 15.x |
| 8 | Tailscale 子网路由 | `status --json` 确认无任何 peer 宣告 192.168.15.0/24 |

**结论：需用户现场处理，远端已无可为。**
1. 现场唤醒/开机 weather 跳板机（Windows 睡眠是 `last seen 1h ago` 的最可能解释）；
2. weather 恢复后跑 `tools/tv-e2e/tvconnect.sh`；
3. 若跳板通了但电视仍不可达：电视自 POWER 事故（已知坑 8）后一直处于待机，
   需物理遥控器/机身按键唤醒——**待机电视的网络 adb 已断，adb 侧任何唤醒键都
   送不进去**；严禁再对电视发 keyevent 26。

## 实测记录（2026-12-13，真机 TCL tcl_m7642）

以下均为真实执行输出（未加修饰）：

### logcat 阻断取证（文首硬事实的原始数据）
```text
$ adb -s 127.0.0.1:15555 logcat -d | wc -l
603          # 全部为内核 audit/avc 噪音（top 进程 SELinux 拒绝），无应用日志
$ adb -s 127.0.0.1:15555 logcat -d -b crash | wc -l
0
$ adb -s 127.0.0.1:15555 logcat -d -s AndroidRuntime:E MediaCodec:E | wc -l
1            # 仅 "--------- beginning of main" 头行
$ adb -s 127.0.0.1:15555 shell log -t TV_E2E_PROBE -p i probe-message; echo rc=$?
rc=0         # 注入"成功"
$ adb -s 127.0.0.1:15555 logcat -d -s TV_E2E_PROBE | grep -c TV_E2E_PROBE
0            # 永远读不回——阳性对照失败（logcat -c 清空后注入同样读不回）
$ adb -s 127.0.0.1:15555 shell 'logcat -g'
main: ring buffer is 1Mb (27Kb consumed), ...
crash: ring buffer is 256Kb (0b consumed), ...   # crash 缓冲从未写入
$ adb -s 127.0.0.1:15555 shell getprop | grep -E 'logd|log\.tag'
[init.svc.logd]: [running]
[init.svc.tclklogd]: [stopped]
[persist.sys.logd.level]: [S]
# 冷启动对照：force-stop + am start 后 6s 窗口，新 pid 存活：
#   logcat -d 共 171 行（全内核噪音），其中该 pid 行 0、bilitv tag 行 0、
#   logcat --pid=<新pid> -d 空。
```

### tvhealth.sh（直接运行 = 未持锁；经 tvlock 运行无 WARN，判定一致）
```text
$ tools/tv-e2e/tvhealth.sh
WARN: 未持有设备锁——本操作可能与其他成员并发冲突；建议: tools/tv-e2e/tvlock.sh <本命令>（见 README「并发污染」）
== TV 三态健康检查: 127.0.0.1:15555 ==
[OK]   TCP 隧道 127.0.0.1:15555 可达
[OK]   adb 设备 127.0.0.1:15555 在线
[INFO] 前台焦点: Window{1dc0b79 u0 app.orchard.tv/app.orchard.tv.MainActivity}；mResumedActivity: app.orchard.tv/.MainActivity
[INFO] com.wintersold1er.bilitv 进程未运行（可能尚未启动；不影响证据通道判定）
[OK]   com.wintersold1er.bilitv versionName=0.10.0-beta
[probe] logcat 阳性对照...
[UNKNOWN] logcat 通道不可用: 注入日志 TV_E2E_PROBE_1938244 未能读回——写入→读取路径被固件阻断（persist.sys.logd.level='S'；tcl_m7642 实测即此形态），FATAL/ERROR 计数不具证据效力
[UNKNOWN ] logcat 证据通道被阻断——后续 FATAL 计数无证据效力
[INFO] 最近 FATAL 计数（⚠ 通道不可信，数字无证据效力）: main=0，crash=0
[OK]   dropbox 可读: 共 1 条；其中目标包 com.wintersold1er.bilitv 崩溃条目 0 条（详见 tvcrash.sh）
[INFO] /data/tombstones 不可读（无 root，预期内）——tombstone 通道不可用；崩溃痕迹以 dropbox 为准
[OK]   dumpsys media.metrics 可读（解码指标通道，本机型唯一；摘要用 tvmetrics.sh）
== 证据通道状态汇总 ==
  logcat:         不可用
  dropbox:        可用（1 条，目标包 0 条）
  tombstones:     不可用（无 root，预期内）
  media.metrics:  可用（摘要: tvmetrics.sh）
  （View 层文案通道 uiautomator 按需使用: tvdump.sh）
== 体检结果: UNKNOWN (rc=2) ==
   注意: UNKNOWN ≠ 应用有问题，也 ≠ 应用健康——是「现有通道无法证明健康」。
   本机型 logcat 被固件阻断，FATAL 0/0 类计数一律无证据效力；
   需要进一步证据时用: tvcrash.sh（崩溃痕迹）/ tvmetrics.sh（解码指标）/ tvdump.sh（界面文案）。
EXIT_CODE=2    # 经 tvlock.sh 包裹运行：无 WARN，判定与退出码一致
```

### tvlog.sh（start 拒绝建立采集；dump 0 行强制附通道状态）
```text
$ tools/tv-e2e/tvlock.sh tools/tv-e2e/tvlog.sh start
[tvlock] 已持有设备锁，执行: tools/tv-e2e/tvlog.sh start
[probe] logcat 阳性对照（注入已知日志→读回）...
LOGCAT_UNAVAILABLE: 注入日志 TV_E2E_PROBE_1939102 未能读回——写入→读取路径被固件阻断（persist.sys.logd.level='S'；tcl_m7642 实测即此形态），FATAL/ERROR 计数不具证据效力
LOGCAT_UNAVAILABLE: logcat 证据通道不存在——拒绝建立采集（空文件会被误读为「无 FATAL」）。
替代取证: tools/tv-e2e/tvcrash.sh（dropbox 崩溃痕迹）/ tvmetrics.sh（解码指标）/ tvdump.sh（View 层文案）。
EXIT_CODE=3

$ tools/tv-e2e/tvlock.sh tools/tv-e2e/tvlog.sh dump   # 对遗留 0 行采集文件
文件: /tmp/tv-e2e-logs/logcat-20261213-045423.log
行数: 0
LOGCAT_STATUS: UNAVAILABLE（注入日志 TV_E2E_PROBE_1939810 未能读回——写入→读取路径被固件阻断（...））
WARNING: 0 行不可解读为「无 FATAL / 应用健康」——logcat 证据通道不存在，
         采集文件行数不构成任何证据。请改用 tvcrash.sh / tvmetrics.sh / tvdump.sh。
状态: 已停止
```

### tvlaunch.sh
```text
$ tools/tv-e2e/tvlock.sh tools/tv-e2e/tvlaunch.sh --cold
OK: App 已启动并稳定，前台 Activity = com.wintersold1er.bilitv/.MainActivity   (rc=0)
```

### tvdump.sh（View 层取证——播放黑屏时的唯一界面通道）
```text
$ tools/tv-e2e/tvlock.sh tools/tv-e2e/tvdump.sh
[dump] uiautomator dump -> /sdcard/tv-e2e-uidump.xml ...
[dump] 设备输出: mkdir: '/data/local/tmp/dalvik-cache': Permission denied UI hierchary dumped to: /sdcard/tv-e2e-uidump.xml
[dump] XML 已取回: /tmp/tv-e2e-dumps/uidump-20261213-050613.xml（44742 字节）
UI_DUMP_OK: 节点总数=120  可见文案=45 条
焦点控件:
  text='' class=LinearLayout bounds=[81,210][729,381]
可见文案清单:
  [90,219][362,371] id=iv_cover focused=false '视频封面'
  [386,240][696,321] id=tv_title focused=false '雨果4-0横扫松岛辉空，25分钟速通，可怕'
  [407,328][716,349] id=tv_source focused=false '按【OK】键，全屏播放'
  ...（共 45 条，完整清单见当次输出）
[dump] 完成: /tmp/tv-e2e-dumps/uidump-20261213-050613.xml   (rc=0)
# 设备端临时文件已清理（ls /sdcard/tv-e2e-uidump.xml → No such file）
```

### tvmetrics.sh（解码指标摘要——本机型唯一解码诊断通道）
```text
$ tools/tv-e2e/tvlock.sh tools/tv-e2e/tvmetrics.sh
# Protocol Version: 1
# Metrics gathering: enabled
# Since Boot: Submissions:      860 Accepted:      845
# Records Discarded:      681 (by Count: 0 by Expiration: 681)
[nuplayer] id=696 uid=10058 pkg=- pid=3264 ts=2026-12-11 19:32:13 android.media.mediaplayer.audio.codec=OMX.google.aac.decoder android.media.mediaplayer.dataSource=HTTPLive android.media.mediaplayer.dropped=8 android.media.mediaplayer.frames=78409 android.media.mediaplayer.height=1088 android.media.mediaplayer.playingMs=3136705 android.media.mediaplayer.video.codec=OMX.MS.AVC.Decoder android.media.mediaplayer.width=1920 ...
[codec] id=698 uid=1013 pkg=media pid=3264 ts=2026-12-11 19:32:13 android.media.mediacodec.codec=OMX.MS.AVC.Decoder android.media.mediacodec.height=1080 android.media.mediacodec.latency.avg=584883 ... width=1920
  ...（共 164 条记录，按 id 排序、kv 按 key 排序，可 diff）
# --- 聚合（可 diff） ---
# records_total=164 types=audiotrack:80 codec:77 drm.vendor.Google.WidevineCDM:1 mediadrm:5 nuplayer:1
# dropped_frames_total=8
# codecs: OMX.MS.AVC.Decoderx20 OMX.MS.AVC.Encoderx1 OMX.MS.HEVC.Decoderx27 OMX.google.aac.decoderx28
EXIT_CODE=0

$ tools/tv-e2e/tvlock.sh tools/tv-e2e/tvmetrics.sh --pid 12203   # 当前 app pid
0 条记录匹配 pid=12203（共 164 条）
# 0 条匹配 ≠ 解码健康，仅表示无匹配记录    # （app 刚重启未播放，无已结算指标——如实呈现）
```

### tvcrash.sh（崩溃痕迹——三通道状态如实报告）
```text
$ tools/tv-e2e/tvlock.sh tools/tv-e2e/tvcrash.sh
== 崩溃痕迹取证: 目标包 com.wintersold1er.bilitv ==
[dropbox] AVAILABLE: 1 条
[dropbox] 目标包条目: 0 条
[tombstones] UNAVAILABLE: Permission denied（无 root，预期内——如实报告，不粉饰）
[crash-buffer] UNTRUSTWORTHY: 读出 0 行，但阳性对照失败（注入日志 TV_E2E_PROBE_1941473 未能读回——...）
               —— 0 行不构成「无崩溃」证据；tcl_m7642 固件即此形态
== 崩溃证据采集完成 ==
  通道状态: dropbox=可用 tombstones=不可用 crash-buffer=不可信
== 结论: NO_CRASH_EVIDENCE (rc=0) —— 在可用通道（dropbox）内未发现目标包崩溃记录。
   限定: crash 缓冲被固件阻断、tombstones 不可读，本结论仅覆盖 dropbox 通道，
   不能外推为「绝对无崩溃」。需要更强证据时用 tvmetrics.sh / tvdump.sh 交叉验证。 ==
EXIT_CODE=0

$ tools/tv-e2e/tvlock.sh tools/tv-e2e/tvcrash.sh --all   # 唯一 dropbox 条目全文（其他应用）
2026-12-11 20:54:40 data_app_native_crash (text, 2145 bytes)
SoftwareVersion: V8-T652T01-LF1V446
Process: com.douyu.xl.douyutv   # signal 11 (SIGSEGV) null pointer dereference——非本工具链目标包，
                                 # 证明 dropbox 通道真实可用且全文可打印
```

### tvscreen.sh（画面内容判据）
```text
$ tools/tv-e2e/tvlock.sh tools/tv-e2e/tvscreen.sh /tmp/tv_frame_before.png
OK: 截图 191053 字节 -> /tmp/tv_frame_before.png（已剥离 45 字节 banner）
画面检查: mean=5.74/255 stdev=21.46（正常帧，非黑屏判据 mean>=2 且 stdev>=1）
前台焦点: Window{505ee19 u0 com.wintersold1er.bilitv/com.wintersold1er.bilitv.SearchActivity}；
mResumedActivity: com.wintersold1er.bilitv/.SearchActivity
EXIT_CODE=0
# 深色主题 UI（mean=5.74）与真黑帧（播放中 HWC 实测 mean≈0.25/255，见「已知坑 7」）
# 在判据上区分明显；FRAME_BLACK/SUSPECT_BLACK 路径的完整真机触发受「已知坑 8」
# （POWER 待机切断 adb）限制未能复演，判据逻辑以播放中 HWC 黑帧实测均值为准。
# 合成帧阈值验证（与脚本同一算法，主机侧）：
#   HWC 黑帧形态（mean=0.50 stdev=0.50）      -> FRAME_BLACK ✓
#   深色 UI 形态（mean=11.24 stdev=14.00）    -> OK ✓
#   近单色帧（mean=10.00 stdev=0.00）         -> SUSPECT_BLACK ✓
#   正常明亮 UI（mean=119.59 stdev=49.44）    -> OK ✓
```

### POWER 待机事故记录（2026-12-13，如实记录）
```text
# 测试黑帧判据时发送 input keyevent 26（POWER）后：
#   - 电视待机，设备从 adb 列表消失（state=offline）
#   - 局域网诊断（经 weather 跳板）：ping 192.168.15.126 → 无法访问目标主机；
#     TCP 5555 → closed；ARP 条目老化
#   - adb 无法发送任何键（含唤醒键）；后台轮询 adb connect 等待恢复
# 教训（已写入「已知坑 8」）：POWER 键会切断远程可达性，禁止用于黑屏测试。
```