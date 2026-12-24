# round-037 step 26 `danmaku-more` FAIL 诊断

结论：**harness 开面板方式错误（tap），不是面板导航逻辑错误、不是 DOWN 次数/等待问题。**
`PlayerSettingsPanel` 初始 `selectedRow=0`、DOWN 环形 +1、仅 `selectedRow==4`（「更多」）
的 CENTER 进二级——DOWN×4+CENTER 在正确开面板路径下完全成立（901 实测 PASS +
本轮 D-pad 复现 PASS）。tap 开面板后**首个 DPAD_DOWN 被焦点层夺焦**（focus
`(none)` → `btn_icon_next`，且不进面板，`selectedRow` 保持 0），其余 DOWN 被
`dispatchKeyEvent` 预路由消费（焦点冻结），计数整体偏移一格：try1 的 CENTER 落在
行 3「全屏长按【OK】效果」、整组重发的 try2 落在行 2「线路」，均无操作。修复只需
把 harness 改为 901 的纯 D-pad 开面板路径，**不需改 app 代码**。

## 1. 源码证据

### 1.1 一级面板导航（app 侧无 bug）

- `app/src/main/java/com/wintersold1er/bilitv/PlayerSettingsPanel.java:392`
  `loadValues()` 末尾 `selectedRow = 0`；`open()`（:324-332）先 `loadValues()`
  再 `rebuildRows()`——开面板恒从首行 0 开始。
- `PlayerSettingsPanel.java:1017-1025` `moveSelection()`：DOWN
  `(current + 1) % MAIN_ROWS`（`MAIN_ROWS=5`，:129），环形。
- `PlayerSettingsPanel.java:440-457` `onConfirm()`：仅 `selectedRow == 4`
  （「更多」行，行序 :132-137：播放方式/弹幕设置/线路/全屏长按【OK】效果/更多）
  才置 `moreOpen=true; moreSelectedRow=0; rebuildRows()`。
- 故从刚开面板起 `DOWN×4 + CENTER` 必然进二级；二级首行 906、第二位 901
  （`ALL_MORE_ROW_IDS` :159-160）。

### 1.2 tap 开面板后首键被焦点层夺焦（已在源码注释中预言）

- `app/src/main/java/com/wintersold1er/bilitv/PlayerActivity.java:5652-5660`
  `dispatchKeyEvent` 预路由注释自述缺陷：面板行不可聚焦、开面板不移动焦点，
  「触摸/tap 开面板、或焦点残留在控制条项」时方向键会被焦点视图抢键，
  「实测：tap 开面板后 DOWN，面板停『播放方式』、焦点跳到行 1『开启』」。
  预路由（:5669-5688）对**后续**键生效，但本轮实测 tap 后**首个** DOWN 仍
  逃逸到焦点层（见 §2），其后键才被预路由消费（焦点冻结）。
- `PlayerActivity.java:8443-8471` `openSettingsPanel()`：经按钮 `onClick`
  （tap 与 D-pad CENTER 共用，`MENU_SETTINGS` :10060-10065）调用 `open()`，
  本身不放置焦点——tap 路径开面板后 `focused=(none)`（dump 实证）。
- `PlayerActivity.java:1629-1632`（verify-v39 既有记录）：无焦点锚点时默认
  焦点搜索会把焦点夺回图标行可点击项 `btn_icon_next`。

### 1.3 harness 错在 tap + 盲数 DOWN

- `tools/emulator-e2e/run_round.py:7177-7181` step_26 用
  `btn_menu_settings` bounds 中心 `rnd.tap(cx, cy)` 开一级面板，随后
  `time.sleep(1)` + dump（:7181）确认行序即可进入进二级逻辑。
- `run_round.py:7223-7243` 进二级：`DOWN×idx_more`（`idx_more=4`）+
  `DPAD_CENTER`，首 dump 仍一级则**整组重发一次**。注释（:7224-7227）称
  「整组重发对齐 run_901.py 最终 PASS 路径」——**误读**：run_901.py 的
  DOWN×4+CENTER 之所以能重发，是因为它开面板用的是纯 D-pad 路径
  （§1.4），selectedRow 恒从 0 出发；tap 路径首键被夺后计数已偏移，
  整组重发不是幂等补偿：try1 有效 DOWN=3 → 行 3，try2 再 +4 → 行 2，
  两次 CENTER 都落在无确认动作的行上。
- `_panel_rows`（`run_round.py:7043-7081`）本身无误：round-037
  `26-panel.xml` 正确提取 5 行、`idx_more=4`。

### 1.4 901 成功路径（对照基准）

`docs/e2e/rounds/round-036/evidence/danmaku-901-supplement-work/run_901.py:77-131`：
注释明写「tap 开面板后 DPAD 被焦点层抢键（源码注释实测），故从菜单焦点
自适应 DOWN 到播控行、RIGHT 到 btn_menu_settings 后 OK 开面板」。具体：
菜单 dump 后 `DPAD_DOWN settle=0.6` 最多 6 次、每发 dump 查 `focused`
rid 落入 `ROW2`（btn_menu_next/quality/speed/follow/settings/line/playlist）；
再 `DPAD_RIGHT settle=0.6` 最多 8 次、每发 dump 查 `focused==btn_menu_settings`；
`DPAD_CENTER settle=1.0` + `sleep(1.0)` → dump 901-settings；然后
`DOWN×4 settle=0.5` + `CENTER settle=0.5` + `sleep(1.0)` → dump，
未进二级则整组重试一次。结果：901 `more_901_row` PASS（第 2 位、初始「开启」），
切换翻转 + hint + logcat `danmaku toggled` + 切回 PASS（`901-result.json`）。

## 2. round-037 dump 证据

`docs/e2e/rounds/round-037/dumps/26-panel.xml`（tap 后）：5 行在场，
**无任何 `focused="true"` 节点**（focus=(none)）。

`26-more-try1.xml` / `26-more-try2.xml`（DOWN×4+CENTER ×2 之后）：

- 行序不变：`['播放方式','弹幕设置','线路','全屏长按【OK】效果','更多']`，
  无「弹幕开关」；与 `26-panel.xml` 的**唯一 diff** 是
  `btn_icon_next [60,410][108,458]` 的 `focused: false → true`。
- 即首个 DOWN 把焦点夺到图标行首项，之后所有 DOWN/CENTER 未改变面板行
  （uiautomator 不记录行高亮，但行集/焦点冻结 + CENTER 无二级重建 =
  selectedRow 未达 4 的直接证据）。

## 3. emulator 复现（emulator-5556，ANDROID_ADB_SERVER_PORT=5041，脚本在 /tmp，未改仓库）

### 3.1 复现 harness tap 路径（A2，每发 DOWN 后 dump）

| 步骤 | focus | 行序 |
|---|---|---|
| tap (569,636) 后 | `(none)` | 一级 5 行 |
| DOWN1 | **btn_icon_next** | 一级 5 行 |
| DOWN2 / DOWN3 / DOWN4 | btn_icon_next（冻结） | 一级 5 行 |
| CENTER | btn_icon_next | 一级 5 行（未进二级） |

与 round-037 try1 完全一致。

### 3.2 复现 901 纯 D-pad 路径（B，每发 dump 查 focused）

```
DOWN0 focus=player_seek_bar → DOWN1 btn_menu_danmaku → DOWN2 btn_menu_next
RIGHT0 btn_menu_quality → RIGHT1 btn_menu_speed → RIGHT2 btn_menu_settings
CENTER → 一级 5 行，focus 保持 btn_menu_settings
DOWN1..DOWN4 → focus 保持 btn_menu_settings（预路由消费）
CENTER → ['进度显示','弹幕开关','视频信息','问题反馈','镜像播放','在线人数显示']  ✅ 进二级
```

### 3.3 首键夺焦假说证伪/证实（C，tap 后 DOWN×5）

tap 开面板后发 **DOWN×5 + CENTER**：DOWN1 焦点夺到 btn_icon_next，
DOWN2-5 焦点冻结，CENTER 后**成功进二级**（行序同 §3.2）。
说明：tap 路径恰好丢失首个 DOWN（selectedRow 停 0），其后 4 个 DOWN
有效步进 0→4；DOWN×4 时有效步进只有 3，CENTER 落行 3。DOWN×5 是
对症补偿，但依赖「恰好丢一键」这一脆弱不变量，不推荐作为 harness 修复。

## 4. 正确键序列（直接用于 harness 修复）

**首选：替换 step_26 的 tap 开面板段为 901 纯 D-pad 路径**
（`run_round.py:7177-7181` 的 tap 段 → 下列序列；进二级段
`run_round.py:7223-7243` 的 DOWN×idx_more + CENTER + 整组重试可保留）：

```python
ROW2 = ("btn_menu_next", "btn_menu_quality", "btn_menu_speed",
        "btn_menu_follow", "btn_menu_settings", "btn_menu_line", "btn_menu_playlist")
def focus_tail(root):
    for n in rr.iter_nodes(root):
        if n.get("focused") == "true":
            return (n.get("resource-id") or "").rsplit("/", 1)[-1]
    return ""

ft = ""
for i in range(6):                       # DOWN 直至焦点落播控行（每发 dump 查 focused）
    rnd.key("DPAD_DOWN", settle=0.6)
    _, root_f, _ = rnd.dump(f"26-focus-down{i}")
    ft = focus_tail(root_f)
    if ft in ROW2:
        break
for i in range(8):                       # RIGHT 直至 btn_menu_settings（每发 dump 查 focused）
    if ft == "btn_menu_settings":
        break
    rnd.key("DPAD_RIGHT", settle=0.6)
    _, root_f, _ = rnd.dump(f"26-focus-right{i}")
    ft = focus_tail(root_f)
    if ft not in ROW2:
        break
# ft != "btn_menu_settings" → UNVERIFIED（焦点未达设置项），不盲发 CENTER
rnd.key("DPAD_CENTER", settle=1.0); time.sleep(1.0)
_, root2, _ = rnd.dump("26-panel")       # 随后走现有 _panel_rows / idx_more 逻辑
# 进二级（现有逻辑即可）：DOWN×idx_more(settle=0.5) → CENTER(settle=0.5) → sleep(1.0) → dump
```

**备选（仅 tap 路径保留时）：** `DOWN×(idx_more + 1)` + `CENTER`，并以
dump 的 `focused` 变化（首发夺焦到 btn_icon_next）作为补偿判据；不推荐——
若未来首键不再丢失（app 修复预路由），+1 会把 CENTER 落到行 0。

## 5. 是否需改 app 代码

**不需要。** 同一 APK（round-037 `6c2542b5412eb12a…`，含预路由修复）
上 D-pad 路径与 DOWN×5 补偿均进二级；面板 `selectedRow` 初始/环形/
`onConfirm` 条件均正确。tap 后首键夺焦是 app 侧既有隐患
（`PlayerActivity.java:5652-5660` 注释已记录、预路由未完全堵住首键），
但 harness 只要不走 tap 开面板即绕开；如后续要修 app，方向是让
`openSettingsPanel()` 开面板时放置确定性焦点锚点（类比
`placeSettingsCloseFocus`），不在本次修复范围。
