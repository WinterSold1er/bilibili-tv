# tools/tv-e2e/explorer — 真机模型驱动 E2E 穷尽探索器

针对 TCL 真机（`127.0.0.1:15555`，bilibili-tv `com.wintersold1er.bilitv`）的**有界模型驱动探索器**：
用双通道（View Hierarchy + uiautomator）采集页面状态，以哈希签名去重构建状态图 JSONL，
在预算内枚举方向键/OK/BACK/MENU 转移与长尾组合，并自动捕获异常与关键行为证据。

所有设备操作由入口脚本自动通过 `tools/tv-e2e/tvlock.sh` 重执行自身，**整轮持有
`/tmp/tv-device.lock`**；只操作显式 serial（默认 `127.0.0.1:15555`），绝不触碰 emulator-5554/5556。

## 文件

| 文件 | 作用 |
|---|---|
| `explorer.py` | CLI 入口：`selftest` / `probe` / `run`；未持锁时自动经 `tvlock.sh` 重执行 |
| `state.py` | 状态采集与签名：`dumpsys activity top` View Hierarchy（ScaledLayout 坐标换算、焦点/选中 flags）+ uiautomator XML（文本/焦点/scrollable/弹窗）；易变文本脱敏 |
| `device.py` | adb 通道封装：一次 shell 带回 window/activities/top；uiautomator dump 带超时；PlayerActivity 跳过 uiautomator；dropbox 崩溃快照 |
| `engine.py` | 安全策略 `Policy`、预算 `Budget`、状态图 `Graph`、`Explorer`（capture/press/long_press/model_explore/navigate_to/recover_to_home/safety_escape）、异常检测与 JSONL 记录 |
| `scenarios.py` | 首轮场景：bounded_model_dfs、home_focus_scroll、long_tail_probes、profile_overlay、search_page、player_safe、follow_page、channel_page、region_manage；导航/滚动 trace/BACK 行为分类辅助 |
| `report.py` | 生成 `summary.json` / `summary.md` / `anomalies.md` / `evidence_index.md` / `evidence_index.json` |
| `selftest.py` | 离线自测：真实格式夹具解析、签名脱敏、策略硬拦截、假设备状态机（转移/去重/预算/异常/model_explore）、报告 JSONL 断言（不碰设备） |

## 用法

```bash
# 1) 离线自测（不碰设备）
python3 tools/tv-e2e/explorer/explorer.py selftest

# 2) 干跑：采集一次当前状态并打印摘要（自动持锁）
python3 tools/tv-e2e/explorer/explorer.py probe --out /tmp/explorer-probe

# 3) 真机有界探索（输出目录必须不存在或为空）
python3 tools/tv-e2e/explorer/explorer.py run \
  --out docs/e2e/explorer/run-001 \
  --max-actions 230 --max-states 180 --max-seconds 1100 \
  --max-feed-down 30 --max-channel-down 16 --max-overlay-down 10 \
  --model-states 4 --model-depth 2 --repeat-up 6

# 只跑部分场景
python3 tools/tv-e2e/explorer/explorer.py run --out /tmp/run-x \
  --scenarios home_focus_scroll,profile_overlay

# 跳过结束时的 tvlaunch --cold（默认会冷启动恢复干净 MainActivity 首页）
python3 tools/tv-e2e/explorer/explorer.py run --out /tmp/run-x --no-cold-restore
```

通道断开时先恢复（不执行设备 UI 操作）：
```bash
TV_TARGET_HOST=192.168.15.127 TV_ADB_SERIAL=127.0.0.1:15555 tools/tv-e2e/tvconnect.sh
```

## 观测通道

- **View Hierarchy**：`dumpsys window`（mCurrentFocus/mFocusedApp）+ `dumpsys activity activities`
  （mResumedActivity）+ `dumpsys activity top`。解析 `Class{hash <flags> <stateflags> bounds #id res}`
  行：第一组 flags 取可见性/focusable/enabled/clickable，第二组第 2 位 `F`=focused、第 3 位 `S`=selected；
  bounds 相对父视图，`ScaledLayout` 子树按实际屏幕宽度 / 1024 设计画布换算为屏幕像素。
- **uiautomator dump**：非播放页补齐文本/content-desc/focusable/clickable/scrollable/focused/selected；
  `ExitConfirmDialog` 是独立窗口（View Hierarchy 看不到），靠 uiautomator 的 `exit_dialog_root`/
  `exit_confirm`/`exit_cancel`/标题文本识别。dump 超时或失败时回退 hierarchy-only 并把状态标记
  `channel=hier`/`dialog=unknown`，策略禁止 CENTER。
- **播放器**：`mResumedActivity` 为 `PlayerActivity` 时跳过 uiautomator（Surface 失明 / 不 idle），
  只用 View Hierarchy，因此单次采集约 0.4s（满足播放器双按 BACK 退出窗口时序观测）。
- **状态签名**：sha1(canonical JSON) 前 16 位，输入 = activity/package/dialog/channel/focus(rid, cls,
  label, bounds, selected)/texts(rid,text,bounds)/interactives(rid,cls,bounds,flags)/scrollables/visible_ids；
  `tv_time` 等易变文本替换为 `<tv_time>` 防止时钟导致状态爆炸。

## 安全策略（硬约束）

- **退出确认弹窗**：`exit_confirm` 是默认焦点（OK 会直接退出 App）。`Policy.hard_center_block`
  无条件拒绝 CENTER（任何场景 override 都不能绕过）；只允许 BACK 关闭 / 左右切换焦点。
- **我的覆盖页**（页面含 `mine_scroll`）：只读，CENTER 被硬拒绝；只做方向键遍历与 BACK。
- **分区管理 Activity**：只读遍历，禁止 CENTER（避免启停分区持久化）。
- **搜索页 Activity**：只读遍历（不输入、不 CENTER），只测方向键与 BACK。
- **支付/开通/登录/退出登录**：焦点 label/id 含 购买/支付/开通/续费/充值/退出登录/大会员/VIP/
  logout/btn_logout/pay/... 时 CENTER 被拒绝；目标页面文本/ID 命中强风险模式时自动 BACK 脱离
  （`SAFETY_ESCAPE`）。
- **播放器**：仅做「进入 + BACK 退出」探测，不按方向键/CENTER 操作播放控制。
- 绝不退出登录、清数据、卸载、支付、发弹幕/评论/点赞/投币；绝不发 POWER（keyevent 26）。
- **有界预算**：`--max-actions`（按键序列/动作数，批量重复键序列按 1 次计）/ `--max-states` /
  `--max-seconds`；达到预算优雅停止并继续恢复与报告。结束默认 `tvlaunch.sh --cold` 冷启动
  回到干净 MainActivity 首页（`tvlaunch.sh` 内置 watchdog 过渡窗静置），失败则 `recover_to_home`
  兜底，并在报告写出最终 Activity/dialog/focus 与恢复校验结果。

## 输出（run 目录）

```
docs/e2e/explorer/run-NNN/
├── state_graph.jsonl     # type=state / type=edge（from/key/to/blocked/changed/sig/note）
├── states/sNNNN.json     # 每个唯一状态的完整归一化快照（focus/texts/interactives/visible_ids...）
├── artifacts/            # 关键状态/异常/证据状态的原始通道留档
│                         # sNNNN.{top.txt,window.txt,activities.txt,ui.xml}
├── anomalies.jsonl       # 异常清单（type_name/severity/from/to/key/repro_keys/evidence）
├── anomalies.md          # 异常 + BACK 行为 + 滚动到底证据（人类可读）
├── findings.jsonl        # 发现/证据条目（SCROLL_END_EVIDENCE / BACK_BEHAVIOR / ...）
├── scroll_traces.jsonl   # 滚动探测逐步 trace（步数/焦点/标题/新标题/loading/状态 sid）
├── evidence_index.jsonl  # artifacts 落盘记录
├── evidence_index.md/.json
├── summary.md / summary.json
├── run.log / run_config.json
├── dropbox_baseline.json / dropbox_final.json（/ dropbox_new_entries.txt）
```

## 异常与证据类型

- `FOCUS_LOST`：按键后焦点消失但页面仍有可聚焦节点。
- `DIRECTION_NO_RESPONSE_SUSPECT`：方向键无状态变化但几何上该方向存在可聚焦可点击邻节点。
- `FOCUS_DIRECTION_REVERSAL` / `FOCUS_LARGE_JUMP`：方向键焦点反向移动 / 单步垂直跳变 > 780px。
- `UNEXPECTED_APP_EXIT`：前台包变成非目标包（意外退出）。
- `UNEXPECTED_ACTIVITY_TRANSITION`：方向键/MENU 引起跨 Activity 跳转。
- `UI_DUMP_FALLBACK`：uiautomator dump 失败回退 hierarchy-only。
- 关键证据（findings）：`SCROLL_END_EVIDENCE`（触底加载/加载态/重复/卡死）、`BACK_BEHAVIOR`
  （深层滚动/覆盖页/搜索/分区管理/播放器等 BACK 结果分类）、`BACK_DIALOG_BEHAVIOR`
  （退出弹窗默认焦点、CENTER 拒绝、关闭后滚动/焦点是否保持）、`FOCUS_BOUNDARY_PROBES`、
  `LONG_PRESS_OK`、`SHORT_KEY_COMBO`、`REPEAT_KEY_PROBE`、`SAFETY_ESCAPE`、`CENTER_BLOCKED` 等。

## selftest

`python3 tools/tv-e2e/explorer/explorer.py selftest` 离线覆盖：
View Hierarchy/uiautomator 夹具解析与 ScaledLayout 坐标断言 [81,684,729,855]、focused/selected 标记、
时钟脱敏签名稳定、焦点变化/弹窗签名变化、hierarchy-only 回退、安全策略硬拦截与 override 不可绕过、
假设备状态机转移/签名去重/弹窗 CENTER 拦截/弹窗焦点切换、DIRECTION_NO_RESPONSE/FOCUS_LOST/
UNEXPECTED_APP_EXIT 异常、动作/状态预算抛错、model_explore 有界 DFS、报告 JSONL/文本生成断言。
