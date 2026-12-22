# 官方行为契约库 + 静态覆盖矩阵

本目录把「官方 TV 版（云视听小电视，`com.xiaodianshi.tv.yst`）」的一手反编译资产，
系统化、机器化地拆成可验证的行为契约清单，并用当前自研 `app/src` 做启发式静态映射，
形成可穷尽追踪的 **契约库 → 覆盖矩阵 → 真机/模拟器探索 → 差分检测 → findings → 修复回归** 闭环。

> 核心原则：**不靠人脑零散记细节**。所有条目都来自对官方资产的确定性脚本扫描，
> 每条都带稳定 ID 与证据位置（`source_file:line` / `json_path`），可重复生成、可 diff、可关联测试。

---

## 1. 当前资产与真实统计（脚本实跑）

生成命令（幂等，无时间戳，重跑字节一致）：

```bash
python3 tools/alignment/run_alignment.py
# 或分步：
python3 tools/alignment/extract_contracts.py \
  --decoded /home/csy/Downloads/tv-bili/ibili-spec/decoded --out docs/alignment
python3 tools/alignment/build_coverage.py --repo . --out docs/alignment
```

### 1.1 输入规模

| 输入 | 规模 |
|---|---:|
| layout XML（`res/layout*`） | 1,050 个文件 / 7,931 个节点 |
| selector XML（`res/drawable*` / `color*` 中 `<selector>`） | 580 个 |
| animation / animator XML（`res/anim*` / `animator*`） | 63 + 18 个 |
| `assets/menu_v2_default.json` | 39 个页面 / 1,039 个菜单项 |
| `res/values*/strings.xml` | 1,227 条字符串（框架/库资源 70，业务/应用 1,157）+ 3 个 string-array |
| 业务 smali 扫描范围 | 16,985 个 `.smali` 文件（`com/xiaodianshi`、`com/yst`、`com/bilibili`、`com/bili`、`tv/danmaku`） |
| smali 方法扫描量 | 131,582 个 `.method` / 原始 hook 命中 7,564 次 |
| 当前 `app/src` 索引 | 136 个 Java 文件、469 个 app 资源 id、165 个字符串名、141 个资源文件名 |

### 1.2 契约库总数（**18,173 条**去重契约）

| 类别 | 条目数 | 子类别明细 |
|---|---:|---|
| `ui` | **9,642** | `layout_node` 7,931；`layout_summary` 1,050；`selector` 580；`animation` 63；`animator` 18 |
| `menu` | **1,080** | `menu_item` 1,039；`menu_page` 39；`menu_row_meta` 2 |
| `strings` | **1,230** | `string` 1,227；`string_array` 3 |
| `behavior` | **6,221** | `lifecycle_network` 1,914；`focus` 1,595；`key` 979；`scroll_load` 844；`click` 454；`back` 349；`pattern_candidate` 86 |
| **合计** | **18,173** | |

重点自动标记（可多条重叠）：

| flag | 条目数 |
|---|---:|
| `back_to_top_candidate` | 1,202 |
| `focus_key_handler` | 979 |
| `focus_user_example_keyword` | 923 |
| `focus_infinite_list` | 869 |
| `infinite_list_candidate` | 593 |
| `focus_back_key` | 498 |
| `pattern_candidate`（类级模式候选） | 86（`pattern_back_to_top` 61 + `pattern_infinite_list` 25） |

### 1.3 静态覆盖矩阵（启发式，非语义证明）

| 类别 | 总数 | aligned | suspect | missing | unknown |
|---|---:|---:|---:|---:|---:|
| `ui` | 9,642 | 758 | 2,944 | 3,944 | 1,996 |
| `menu` | 1,080 | 134 | 544 | 400 | 2 |
| `strings` | 1,230 | 121 | 174 | 863 | 72 |
| `behavior` | 6,221 | 565 | 4,782 | 874 | 0 |
| **合计** | **18,173** | **1,578 (8.7%)** | **8,444 (46.5%)** | **6,081 (33.5%)** | **2,070 (11.4%)** |

重点 flag 覆盖：

| flag | 总数 | aligned | suspect | missing | unknown |
|---|---:|---:|---:|---:|---:|
| `back_to_top_candidate` | 1,202 | 75 | 831 | 296 | 0 |
| `focus_infinite_list` | 869 | 64 | 534 | 271 | 0 |
| `infinite_list_candidate` | 593 | 32 | 410 | 151 | 0 |
| `focus_back_key` | 498 | 21 | 240 | 237 | 0 |
| `pattern_candidate` | 86 | 2 | 84 | 0 | 0 |

> **不要夸大**：`aligned` 只表示静态信号较强，`suspect` 仅表示关键词/片段弱命中，
> `missing` 表示启发式未找到信号（可能是自研架构/命名不同，并非断言官方行为缺失），
> `unknown` 表示契约本身缺少可映射信号（混淆资源名、框架库资源、无 id/文案节点等）。
> 完整判定规则与边界见 `COVERAGE_MATRIX.md` §6。

---

## 2. 穷尽式方法论（六阶段闭环）

### 阶段 1：官方一手资产 → 机器可读契约库（`extract_contracts.py`）

- **UI 节点契约**：遍历全部 `res/layout*/*.xml`，按 layout 生成摘要条目 + 每个节点条目，
  记录 `id/@string/字面量 text/focusable/clickable/nextFocus*/visibility=gone/尺寸/边距/padding/
  background/src/style/stateListAnimator/extra_attrs`，并把 `@dimen/...` 解析为真实值；
  另扫描 `selector`、`anim`/`animator` XML 记录状态/动画步骤；同时用 smali 中对 layout id 的
  显式常量引用反推 owner class（注意：官方布局名大量被混淆，反推能力有限，当前仅 1 个真实 owner）。
- **菜单契约**：完整遍历 `assets/menu_v2_default.json`，保留 `page → list 行 → tab/button 分组 → 项序号`
  全路径与原始 `type/name` 及全部附加字段（icon、checked 状态/toast 等），逐项成条；
  另产出页面摘要与行级元数据。
- **文案资源契约**：解析全部 `res/values*/strings.xml`（含 `values-zh-rCN`）与 `arrays.xml`，
  记录资源名、原文、限定符、占位符、是否框架/库资源、中文标记。
- **行为钩子契约**：单次扫描 16,985 个业务 smali 文件，按 7 个子类（key/focus/click/scroll_load/back/
  lifecycle_network）提取调用/定义/字段/字面量命中；解析所在`.method`、类名、目标符号、
  方法内 `const-string` 信号、`0x7f...` 资源 id、按键常量候选；用
  `(子类, 类, 方法, hook, target)` 去重，保留最多 30 条证据位置与原始指令片段。
- **类级模式候选**：在同一类内组合真实证据行，生成 `pattern_candidate`：
  - `pattern_back_to_top`：类内同时存在返回/按键处理 + `go2Top/go2Title` 或 `scrollToPosition(0)`；
  - `pattern_infinite_list`：类内同时存在 `loadMore/loadData/...` 触发 + `hasMore/pageNum/滚动列表` 状态。
  这些是**证据组合候选**，不是凭空推断的运行期结论。

### 阶段 2：静态覆盖矩阵（`build_coverage.py`）

读取契约库与当前 `app/src`（Java 源码去注释后的标识符/方法名/字符串字面量、资源 id、
字符串资源名/值、layout 文案、资源文件名），按类别做启发式求交，输出 `aligned/suspect/missing/unknown`
与原因、命中明细、置信度。所有规则与边界在 `COVERAGE_MATRIX.md` §6 明示；
明细可机读（`coverage.jsonl` / `coverage.csv`）。

### 阶段 3：模型驱动真机 / 模拟器探索（下一步接入现有 E2E）

契约库作为测试生成源，而不是一次性人工检查表：

1. **页面/菜单路径生成**：按 `menu_page` 与 `menu_item` 的 `page/line/group/order` 生成遥控器 D-pad
   导航脚本（上/下/左/右/OK/MENU/BACK），验证菜单行、分组、顺序、选中态、check 状态与 toast。
2. **焦点图验证**：由 `layout_node` 的 `focusable/nextFocus*/visibility` 生成焦点不变量
   （方向键可达、焦点不丢失、gone 节点不可聚焦、进入/退出覆盖页时焦点恢复位置）。
3. **行为场景模板**：由 `behavior` 钩子与 `pattern_candidate` 生成场景，例如：
   - 无限列表：连续向下翻页 N 次、触底加载、`hasMore=false` 停止、加载失败重试、返回后再进入是否保留位置；
   - 返回键：列表中部按 BACK → 回顶并聚焦顶栏；再按 BACK → 返回上层层级/选中 Tab 或退出确认；
     500ms 内连按去抖；覆盖页/登录半屏/播放器页各自的返回语义；
   - 定时/网络：亮屏/息屏恢复、网络切换、`postDelayed` 轮询/提示。
4. **模型驱动探索**：用 LLM/规则基于当前 dump（hierarchy、截图、当前焦点）选择下一个契约条目执行，
   产出可复现的轨迹（key sequence + dump + screenshot + log）。

### 阶段 4：差分 / 不变量检测

对同一条 `contract_id` 比较官方（或契约期望）与自研 TV 的行为：

- **UI 结构不变量**：节点存在性、焦点路径、可见性、布局尺寸/边距比例（1280x720 设计画布缩放）、
  文案/空态/加载态/错误态；
- **交互不变量**：BACK 回顶与再按退出/返回上层、无限列表加载阈值与停止条件、菜单顺序与开关状态、
  焦点不丢失、Toast 文案；
- **差分信号**：截图 diff / hierarchy diff / 关键日志事件计数 / 网络请求分页参数（page/pn/has_more）；
- 结果写回 findings 台账（防重复、可判定 UNVERIFIED 与 FAIL 的区别）。

### 阶段 5：Findings 台账

每条 finding 必带：`contract_id`（或 pattern）、设备/轮次、复现按键序列、实际/期望、证据文件、
状态（NEW / CONFIRMED / FIXED / VERIFIED / UNVERIFIED / WONTFIX）、根因分类（产品/工具/环境）。
契约 ID 让「修复是否真的覆盖了该细节」可回归验证。

### 阶段 6：修复与回归闭环

- 修复对应 `app/` 后，运行阶段 3/4 回归脚本，更新 finding 状态；
- 重新运行 `run_alignment.py` 刷新静态覆盖矩阵，观察对应子类 `aligned/suspect/missing` 变化；
- 连续轮次无新增缺陷且已知缺陷验证通过后收敛。

---

## 3. 契约库 Schema

所有条目共享字段：

```json
{
  "contract_id": "BEH-000107",
  "category": "behavior|ui|menu|strings",
  "subcategory": "layout_node|layout_summary|selector|animation|animator|menu_item|menu_page|menu_row_meta|string|string_array|key|focus|click|scroll_load|back|lifecycle_network|pattern_candidate",
  "stable_key": "确定性去重键（脚本按它排序并分配 contract_id）",
  "stable_hash": "stable_key 的 sha1 前 12 位",
  "title": "人类可读标题",
  "source_file": "官方资产相对路径（decoded 下）",
  "line": "smali/strings 的 1-based 行号；XML/JSON 无行号时为 0（菜单用 json_path）",
  "flags": ["focus_back_key", "back_to_top_candidate", "..."],
  "confidence": "static_parse_exact | static_json_exact | static_exact_hit | static_pattern_candidate"
}
```

分类特有字段：

- **`ui/layout_node`**：`layout_ref, layout_name, layout_hex, qualifier, node_index, xpath, depth, tag, id, id_name, text, text_ref, focusable, focusable_in_touch_mode, clickable, visibility, layout_width, layout_height, margins, padding, next_focus, background, src, style, state_list_animator, content_description, hint, enabled, selected, duplicate_parent_state, include_layout, resolved_dimensions, resources_referenced, extra_attrs`
- **`ui/layout_summary`**：`node_count, max_depth, id_count, ids, text_literal_count, text_literals, string_refs, resource_refs, include_refs, tag_histogram, focusable_count, clickable_count, gone_count, next_focus_edges, owner_classes`
- **`ui/selector|animation|animator`**：`resource_ref, qualifier, states`（selector 各 state 属性）或 `root_tag/root_attrs/steps`（animator）
- **`menu/menu_item`**：`page, page_index, line_index, line_number, group(tab/button/...), item_index, order_in_line, menu_type, name, extras, json_path, json_file`
- **`menu/menu_page`**：`page, row_count, item_count, group_histogram, type_histogram, json_path`
- **`strings/string`**：`name, value, qualifier, is_framework, placeholders, has_chinese`
- **`strings/string_array`**：`name, array_type, items, qualifier`
- **`behavior/*`**：`hook, class, method, kind(definition|call|literal|field|reference|pattern_candidate), target, action, signals{strings, resources, keycode_const_ints}, occurrences, evidence[{file, line, kind, snippet}]`
- **`behavior/pattern_candidate`**：`hook=pattern_back_to_top|pattern_infinite_list`, `method="<class>"`, `evidence` 中带 `top_evidence/back_evidence/load_trigger/load_state/scroll_list/load_state_field` 标签

覆盖明细字段（`coverage.jsonl` / `coverage.csv`）：

- `coverage_status`: `aligned | suspect | missing | unknown`
- `coverage_reason`: 规则原因码（如 `id_overlap`、`exact_string_value_match`、`hook_keyword_present_semantics_unverified`）
- `coverage_confidence`: `high | medium | low`
- `coverage_matches`: 命中的 id/string/text/owner、hook tokens、signal matches、matched_counts 等（`coverage.csv` 扁平化为主列）

---

## 4. 关键新发现（自动抽取 + 人工核对得到的官方行为证据）

以下行号来自官方 decoded smali，均为实际核对过的证据位置：

### 4.1 返回键先回顶、再走退出/返回上层（与用户举例同类，且更细）

1. **`MainActivity.dispatchKeyEvent` 拦截 BACK 键**
   - `smali_classes5/com/xiaodianshi/tv/yst/ui/main/MainActivity.smali:3640-3647`：
     `:cond_13` 比较 `keyCode`，`const/4 v4, 0x4`（`KEYCODE_BACK`）时跳转 `:cond_24`。
   - `:cond_24`（`3906-3940`）：先 `TvToastHelper.cancel()`；读取 `MainFragment.f2()`，
     若 `f2()==false` 则取当前 `IMainPagerFragment` 调 `go2Top()`（`3937`）并消费返回键；
     若 `f2()==true` 则继续 `super.dispatchKeyEvent` 走 `onBackPressed()`。
   - `MainFragment.f2()`（`smali/com/xiaodianshi/tv/yst/ui/main/MainFragment.smali:3539-3603`）：
     判断顶栏 `MagicIndicator` 是否有焦点，且焦点 tag **不是** `"region-management"`。
     即：焦点不在顶栏 Tab 行时，BACK 先触发回顶；焦点已在顶栏时，BACK 才进入返回/退出流程。
2. **`go2Top()` 的具体动作**（以主推荐页为例）
   - `MainRecommendFragment.go2Top()`（`smali_classes5/.../MainRecommendFragment.smali:2113-2160`）：
     - `RecyclerView.scrollToPosition(0)`（`2125`）；
     - `onScrollTop(true)`（`2131`）；
     - `IMain.go2Title()`（`2152`，聚焦顶部标题/栏）；
     - `showTab(true, 0)`（`2158`）。
   - 其他页面同样有 `go2Top()`：`MainOtherFragment`（`4287`）、`DynamicFragment`（`10593`）、
     `ChildPlayListFragment`（`8369`）、`IndividuationFragment`（`11898`）、`ChildFragment`
     在按键处理中调用 `IChildPageListener.go2Top()`（`4855`、`5169`）。
3. **第二段 `onBackPressed()` 的细节**
   - `MainActivity.onBackPressed()`（`8394-8599`）：
     - 先用 `ServerClock.now()` 与上次时间戳做 **500ms**（`0x1f4`，`8415`）去抖；
     - 比较 `ViewPager.getCurrentItem()` 与当前选中 Tab `MainFragment.N1()`：不一致则
       `setCurrentItem(..., false)` 返回选中 Tab；一致则调用 `t1()`（登录半屏/退出流程）；
     - `t1()`（`4897-4935`）在非特定状态调用 `Q0()`；`Q0()`（`6411-6438`）执行
       `CategoryManager.reset()`、`finish()`、`killMyProcessIfNeed()` 等。
   - 这说明「返回键回顶」不是简单 `scrollTo(0)`，而是有 **焦点位置状态机、去抖、两级返回语义**。

### 4.2 无限列表 / 分页加载

- **`LoadMoreHelper`**（`smali_classes5/com/xiaodianshi/tv/yst/ui/main/content/dynamicview/LoadMoreHelper.smali`）：
  - 状态字段：`hasMore`（`58`）、`lastPagePosition`（`62`）、`pageNum`（`69`）、`isLoading` 等；
  - `loadMore()`（`269-320`）：必须存在 `mData`、`recyclerView` 和当前焦点子 View；
    记录当前焦点与 adapter position，当 `position >= lastPagePosition - prePosition` 时调用 `safeLoadData()`；
  - `safeLoadData()`（`322-343`）：仅当 `hasMore && !isLoading` 时调用 `loadData()`；
  - `dispatchKeyEvent()`（`347-383`）：`getAction()==ACTION_DOWN(0)` 且
    `getKeyCode()==0x14`（`KEYCODE_DPAD_DOWN` = 20）时直接触发 `loadMore()`。
    契约信号里已抽出 `keycode_const_ints=[1, 20]`。
- **滚动监听加载**：`MainOtherFragment$RecommendCallback`（`1707`）、
  `ChildSelectedFragment$RecommendCallback`（`1575`）、`OGVV2Fragment`（`8436`）、
  `ChildRegionOGVTabFragment`（`22363`/`22368`）、`NewDynamicAdapter`（`640`）、
  `FeedsAdapter`（`262`）等注册 `addOnScrollListener`。
- 契约库自动生成的 `pattern_infinite_list` 共 25 个类级候选、`focus_infinite_list` 869 条、
  `infinite_list_candidate` 593 条，可在 `FOCUS_PAGINATION_BACK.md` 与 `contracts.jsonl` 中按 flag 过滤。

### 4.3 覆盖矩阵里的重点现状

- 86 个 `pattern_candidate`：`aligned` 2（`MainActivity` 等 owner 类+关键词双命中），其余 84 为
  `suspect`——说明自研代码里存在对应关键词/概念，但未从静态层面证明状态机完全一致。
- 覆盖矩阵目前暴露出的大缺口：`ui/layout_summary` 仅 91 aligned / 669 missing / 45 unknown
  （官方 layout 大量混淆命名，且自研布局命名为另一套）；`strings` 中 860 条业务/应用文案未在
  app 找到精确字面量；`behavior/back` 349 条里 225 条 missing（自研未用同名方法/类名，需真机行为验证），
  这些正是下一阶段端到端对比应优先抽样验证的集合，而不是直接当作缺陷。

---

## 5. 产物文件说明

| 文件 | 内容 |
|---|---|
| `contracts.jsonl` | **18,173** 条完整契约（全量，JSONL，每行一条，含 `contract_id/stable_key`） |
| `contracts_ui.jsonl` | UI 契约（9,642） |
| `contracts_menu.jsonl` | 菜单契约（1,080） |
| `contracts_strings.jsonl` | 文案契约（1,230） |
| `contracts_behavior.jsonl` | 行为契约（6,221，含 86 条 pattern_candidate） |
| `index.csv` | 全量索引（contract_id/category/subcategory/title/source_file/line/flags/stable_hash） |
| `INDEX.md` | 类别统计、子类别、flags、schema、样例条目索引 |
| `FOCUS_PAGINATION_BACK.md` | 无限列表/分页/返回键/回顶重点清单 + 关键类证据摘录（~180KB） |
| `coverage.jsonl` | 契约 + coverage 字段的全量机读明细（25MB） |
| `coverage.csv` | 扁平覆盖明细（18,173 行；3.3MB） |
| `coverage_stats.json` | 覆盖聚合统计（按类别/子类/flag/页面/owner/模块/模式） |
| `COVERAGE_MATRIX.md` | 静态覆盖矩阵报告（总览、页面/模块聚合、缺口示例、置信度边界） |
| `stats.json` | 抽取 + 覆盖合并统计（机器可读） |
| `tools/alignment/extract_contracts.py` | 抽取脚本（25s 左右，仅标准库） |
| `tools/alignment/build_coverage.py` | 覆盖矩阵映射脚本（~2.5s，仅标准库） |
| `tools/alignment/run_alignment.py` | 一键运行入口（幂等） |

---

## 6. 脚本用法与验证

```bash
# 一键生成（约 25 秒）
python3 tools/alignment/run_alignment.py

# 指定官方 decoded 路径 / 输出目录
python3 tools/alignment/run_alignment.py \
  --decoded /home/csy/Downloads/tv-bili/ibili-spec/decoded \
  --repo . --out docs/alignment --quiet

# 仅重跑覆盖矩阵（不重扫 smali）
python3 tools/alignment/run_alignment.py --skip-extract

# 幂等性验证（已执行：两次运行 13 个产物 sha256 完全一致）
sha256sum docs/alignment/*.jsonl docs/alignment/*.csv docs/alignment/*.md docs/alignment/*.json
python3 tools/alignment/run_alignment.py --quiet
```

依赖：Python 3 标准库（`xml.etree.ElementTree`、`json`、`csv`、`re`、`hashlib`），无第三方包。
只写入 `tools/alignment/**` 与 `docs/alignment/**`，不修改 `app/`、`tools/tv-e2e`、`tools/emulator-e2e`。

---

## 7. 下一步建议（如何从 18k 条契约走到真机穷尽验证）

1. **契约 → 可执行用例生成器**：优先从高价值子集生成脚本（不要一次全跑 18k 条）：
   - 全部 39 个菜单页 × 1,039 个菜单项的 D-pad 导航与选中态验证；
   - 61 个 `pattern_back_to_top` + 25 个 `pattern_infinite_list` 类对应场景（首页/推荐/动态/频道/搜索/历史/收藏/直播）；
   - 焦点图不变量与空态/错误态文案（strings 中 1,157 条业务文案按页面抽样）。
2. **建立契约 ID ↔ 真机证据台账**：每条 finding 绑定 `contract_id`，用 `tools/tv-e2e`（TCL 电视）与
   `tools/emulator-e2e`（redroid）产出按键轨迹、dump、截图、log；对 `UNVERIFIED` 单独记账。
3. **增强静态分析**：
   - 解析 `const/16` keyCode 分支表（把 keyCode 4/19/20/21/22/23/82→动作）自动生成按键路由契约；
   - 用 `public.xml` + data binding/布局 inflate 调用建立更可靠的官方 layout ↔ 页面/类映射；
   - 扫描 `res/values/styles.xml`、`dimens.xml`、`colors.xml` 与 `AndroidManifest.xml` 活动/权限/tv banner 契约；
   - 对 behavior 命中增加调用链（call graph）聚合，区分库代码与业务代码、减少关键词级 suspect 噪声。
4. **差分/不变量自动化**：为回顶（列表从第 N 项到第 0 项 + 焦点到顶栏）、再按 BACK（返回选中 Tab/退出确认）、
   无限加载（连续 DPAD_DOWN/触底加载、hasMore=false 停止、加载中不重复请求）写像素/层级/日志断言。
5. **持续回归**：把 `run_alignment.py` 纳入 CI/每轮验收，diff `coverage_stats.json` 与 `contracts.jsonl`
   检测静态漂移；配合 findings 台账收敛直到无新增缺陷。

> 对齐阶段最终收口：34 项 TRI 最终状态权威表见 [RESOLUTION.md](RESOLUTION.md)（2026-12-22；`BACKLOG.md` / `triage.jsonl` 为初始分诊快照，状态以 RESOLUTION.md 为准）。
