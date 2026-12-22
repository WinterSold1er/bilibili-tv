# docs/e2e/explorer — 真机模型驱动探索运行产物

- 工具源码：`tools/tv-e2e/explorer/`（用法见 `tools/tv-e2e/explorer/README.md`）
- 首轮真机运行：`run-001/`（2026-12-20 19:01:44 → 19:14:11，耗时 746.7s，预算 230 actions / 180 states / 1100s）
- 设备：TCL 真机 `127.0.0.1:15555`（`tvlock.sh` 整轮持锁，仅操作该 serial）
- 结束恢复：`tvlaunch.sh --cold` 冷启动回干净 `MainActivity` 首页（verified=true，dialog=none，focus=row_card_root）；屏幕 Awake/ON

## 首轮规模

| 指标 | 值 |
|---|---|
| 唯一状态（签名去重） | 100 |
| 边（state/edge JSONL） | 155（非阻断 151、状态变化 135、CENTER 安全拦截 4） |
| 访问 Activity | MainActivity×90、SearchActivity×5、RegionManageActivity×4、PlayerActivity×1 |
| 原始异常 anomalies | 9（复核后：7 条频道列表滚动重定位真实观测；2 条启发式几何误报，见 `run-001/summary.md` triage） |
| 证据/发现 findings | 38 |
| dropbox 目标包崩溃 | baseline 0 / final 0 / 新增 0（仅 dropbox 可用通道；logcat 被固件阻断） |

## 关键实证（详见 `run-001/summary.md`）

1. **首页推荐 feed 滚动到底**：19 步 DOWN（含 2 步状态不变）到达第 18 个唯一标题后焦点停在末卡不再移动；全程无 `state_progress`/加载中/缓冲态，post-wait 两次状态一致，无新标题追加，单帧同屏标题重复=0。
   → 到底后**未触发加载更多**（非无限列表），无加载指示、无重复、无加载卡死。
   （代码侧线索：`FeedPage.maybeLoadMore` 入口仅接受 `GridLayoutManager`，而推荐 tab 行卡模式使用 `LinearLayoutManager`；本轮未修改源码。）
2. **频道页 ChannelPage**：16 步 DOWN 未触底（steps_exhausted），无加载态、单帧重复=0；观测到每次“DOWN 先滚动居中同项、再按一次才换下一行”的两步/行滚动重定位（A001–A007，同一焦点 label 上移 182px）。
3. **BACK 行为矩阵**：
   - MainActivity 内页（推荐 feed 深层滚动 / 干净首页 / 在追 tab / 频道 tab 深层滚动 / 覆盖页关闭后）→ **直接弹退出确认弹窗**（不滚回顶部、不退上层 tab；默认焦点 `exit_confirm`=确定，已被策略硬拒绝 CENTER）；弹窗内 BACK 关闭后焦点/滚动位置保持（`position_preserved=true`）。
   - 我的覆盖页（个人中心，`mine_scroll`）→ BACK 关闭覆盖页，焦点回顶栏「个人中心」气泡。
   - SearchActivity → 单次 BACK 直接回到 MainActivity。
   - RegionManageActivity 常规态 → 单次 BACK 直接回到 MainActivity。
   - PlayerActivity（首页首卡进入的是封面预览页，焦点 `btn_preview_play`）→ 单次 BACK 直接退出回 MainActivity（本轮未进入播放态）。
4. **边界/长尾**：首卡 UP→tab 行（推荐）→UP→最近气泡（购买超大）→UP 被消费；气泡行 LEFT/RIGHT 在 3 个气泡间移动；DOWN→tab 行→DOWN→首卡；单列行卡 LEFT/RIGHT 被消费（焦点保持）；MENU 在首页无可见变化；tab 行 LONG OK 有状态变化；重复 UP×6 回到气泡行；短组合结果见 findings。
5. **安全边界**：退出弹窗/我的覆盖页/RegionManageActivity CENTER 均被策略拒绝（4 条 CENTER_BLOCKED，含弹窗显式守卫）；覆盖页初始焦点为 `login`「开通超级大会员」也从未发送 OK；全程无退出登录/清数据/支付/弹幕/评论/点赞/投币。

## 目录结构（run-001）

- `state_graph.jsonl`：state/edge 流（可机读）
- `states/*.json`：每个唯一状态快照（100 个）
- `artifacts/`：关键状态原始通道留档（`.top.txt` / `.window.txt` / `.activities.txt` / `.ui.xml`）
- `anomalies.jsonl` / `anomalies.md`：异常清单 + BACK/滚动证据
- `findings.jsonl` / `scroll_traces.jsonl`：发现与逐步滚动 trace
- `summary.md` / `summary.json` / `evidence_index.md` / `evidence_index.json`
- `run.log` / `run_config.json` / `dropbox_baseline.json` / `dropbox_final.json`

## 复现与重建

```bash
# 离线自测（64 项断言，不碰设备）
python3 tools/tv-e2e/explorer/explorer.py selftest

# 真机新一轮（新目录，自动持锁）
python3 tools/tv-e2e/explorer/explorer.py run --out docs/e2e/explorer/run-002 \
  --max-actions 230 --max-states 180 --max-seconds 1100

# 由已有 run 目录重建报告（口径修正/复核，不碰设备）
python3 tools/tv-e2e/explorer/rebuild_report.py docs/e2e/explorer/run-001
```

## 已知限制

- 频道页 16 步未触底，无法对其“到底加载更多”下结论；需后续扩大 `--max-channel-down` 或单独深滚会话。
- 播放器本轮仅走封面预览进入/退出，未进入播放态（未测播放中双 BACK）。
- 搜索页/分区管理/我的覆盖页按只读策略遍历（未输入搜索词、未进入调整态、未点覆盖页任何按钮）。
- `bounded_model_dfs` 受 `--model-states 4` 限制并在 2 次导航回放失配后结束扩展（仅覆盖首页顶层少量转移；完整状态图由场景探索补足）。
- 本机型 logcat 固件阻断，崩溃证据仅覆盖 dropbox 可用通道；`duplicates_in_traces` 字段为初版跨帧累计口径，正确单帧重复口径=0 已在报告修正说明。
