# defects — round-012

## App 缺陷（4）

### EMU-04-mine-anchor-settings-title  [NEW] severity=medium
- step: 04 bubble-mine（MineActivity）
- assert: `mine_anchor:settings_title`
- 预期: settings_title=常用功能
- 实际: missing
- 证据: `screenshots/04-bubble-mine-bottom.png`, `screenshots/04-bubble-mine.png`, `dumps/04-exitdlg.xml`, `dumps/04-home.xml`, `dumps/04-mine-bottom.xml`, `dumps/04-mine-top.xml`, `asserts/04-bubble-mine.asserts.tsv`

### EMU-04-mine-anchor-setting-rv  [NEW] severity=medium
- step: 04 bubble-mine（MineActivity）
- assert: `mine_anchor:setting_rv`
- 预期: setting_rv
- 实际: missing
- 证据: `screenshots/04-bubble-mine-bottom.png`, `screenshots/04-bubble-mine.png`, `dumps/04-exitdlg.xml`, `dumps/04-home.xml`, `dumps/04-mine-bottom.xml`, `dumps/04-mine-top.xml`, `asserts/04-bubble-mine.asserts.tsv`

### EMU-04-mine-anchor-setting-grid  [NEW] severity=medium
- step: 04 bubble-mine（MineActivity）
- assert: `mine_anchor:setting_grid`
- 预期: ≥1 setting_item_root
- 实际: missing
- 证据: `screenshots/04-bubble-mine-bottom.png`, `screenshots/04-bubble-mine.png`, `dumps/04-exitdlg.xml`, `dumps/04-home.xml`, `dumps/04-mine-bottom.xml`, `dumps/04-mine-top.xml`, `asserts/04-bubble-mine.asserts.tsv`

### EMU-12-playback-screens  [NEW] severity=high
- step: 12 player-vod（PlayerActivity）
- assert: `playback_screens`
- 预期: 任一帧非黑
- 实际: [('12-player-vod.png', 'FAIL', 'VERDICT=FAIL mean=79.014 stddev=0.255 reason=uniform(std<1)'), ('12-player-vod-2.png', 'PASS', 'VERDICT=PASS mean=94.464 stddev=67.274')]
- 证据: `screenshots/12-menu-probe-shot.png`, `screenshots/12-player-vod-2.png`, `screenshots/12-player-vod.png`, `dumps/12-exitdlg.xml`, `dumps/12-home.xml`, `dumps/12-loading.xml`, `dumps/12-menu-probe.xml`, `dumps/12-preview-check.xml`, `dumps/12-preview-wait1.xml`, `asserts/12-player-vod.asserts.tsv`

## 工具/环境问题（0）

（无）
