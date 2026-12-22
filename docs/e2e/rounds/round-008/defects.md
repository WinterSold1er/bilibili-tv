# defects — round-008

## App 缺陷（2）

### EMU-17-pixel-diff-  [NEW] severity=medium
- step: 17 exit-dialog（MainActivity(弹窗)）
- assert: `pixel_diff:退出弹窗出现`
- 预期: >=2.0
- 实际: meandiff=1.097
- 证据: `screenshots/17-exit-dialog-before.png`, `screenshots/17-exit-dialog.png`, `dumps/17-dialog.xml`, `asserts/17-exit-dialog.asserts.tsv`

### EMU-17-exit-dialog  [NEW] severity=medium
- step: 17 exit-dialog（MainActivity(弹窗)）
- assert: `exit_dialog`
- 预期: exit_cancel+exit_confirm 或 取消|确定 文案
- 实际: docs/e2e/rounds/round-008/dumps/17-dialog.xml
- 证据: `screenshots/17-exit-dialog-before.png`, `screenshots/17-exit-dialog.png`, `dumps/17-dialog.xml`, `asserts/17-exit-dialog.asserts.tsv`

## 工具/环境问题（0）

（无）
