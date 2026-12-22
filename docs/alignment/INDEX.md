# 官方行为契约库索引

- 抽取器：`tools/alignment/extract_contracts.py` v1.0.0
- 官方资产根：`/home/csy/Downloads/tv-bili/ibili-spec/decoded`
- 契约总条目：**18173**
- 机器可读：`contracts.jsonl`（全量）+ 分类别 `contracts_*.jsonl` + `index.csv`
- 重点清单：`FOCUS_PAGINATION_BACK.md`（无限列表/分页/返回键/回顶）

## 1. 类别统计

| 类别 | 条目数 | 说明 |
|---|---:|---|
| `ui` | 9642 | layout 节点/摘要 + selector + anim/animator 资源 |
| `menu` | 1080 | menu_v2_default.json 页面/行/菜单项/行元数据 |
| `strings` | 1230 | values*/strings.xml 文案 + string-array |
| `behavior` | 6221 | smali 行为钩子（按键/焦点/点击/滚动分页/返回/生命周期网络）+ 类级模式候选 |

### 子类别明细

| 类别 | 子类别 | 条目数 |
|---|---|---:|
| `ui` | `layout_node` | 7931 |
| `ui` | `layout_summary` | 1050 |
| `ui` | `selector` | 580 |
| `ui` | `animation` | 63 |
| `ui` | `animator` | 18 |
| `menu` | `menu_item` | 1039 |
| `menu` | `menu_page` | 39 |
| `menu` | `menu_row_meta` | 2 |
| `strings` | `string` | 1227 |
| `strings` | `string_array` | 3 |
| `behavior` | `lifecycle_network` | 1914 |
| `behavior` | `focus` | 1595 |
| `behavior` | `key` | 979 |
| `behavior` | `scroll_load` | 844 |
| `behavior` | `click` | 454 |
| `behavior` | `back` | 349 |
| `behavior` | `pattern_candidate` | 86 |

## 2. 关键标记（flags）统计

| flag | 条目数 |
|---|---:|
| `back_to_top_candidate` | 1202 |
| `focus_key_handler` | 979 |
| `focus_user_example_keyword` | 923 |
| `focus_infinite_list` | 869 |
| `infinite_list_candidate` | 593 |
| `menu_button` | 591 |
| `focus_back_key` | 498 |
| `menu_tab` | 448 |
| `pattern_candidate` | 86 |
| `has_checked_state` | 24 |
| `has_icon` | 17 |
| `has_toast` | 10 |
| `menu_row_meta` | 2 |

## 3. 重点模式分类计数

| flag | ui | menu | strings | behavior |
|---|---:|---:|---:|---:|
| `back_to_top_candidate` | 0 | 0 | 0 | 1202 |
| `focus_back_key` | 0 | 0 | 0 | 498 |
| `focus_infinite_list` | 0 | 0 | 0 | 869 |
| `focus_key_handler` | 0 | 0 | 0 | 979 |
| `focus_user_example_keyword` | 59 | 0 | 56 | 808 |
| `infinite_list_candidate` | 0 | 0 | 0 | 593 |

## 4. 契约 Schema（核心字段）

所有条目共享 `contract_id` / `category` / `subcategory` / `stable_key` / `stable_hash` / `title` / `source_file` / `line` / `flags` / `confidence`。

- `ui/layout_node`：`layout_ref, xpath, node_index, tag, id, id_name, text, text_ref, focusable, clickable, visibility, layout_width, layout_height, margins, padding, next_focus, background, src, style, state_list_animator, resolved_dimensions, resources_referenced, extra_attrs`
- `ui/layout_summary`：`layout_ref, qualifier, node_count, id_count, ids, text_literals, string_refs, resource_refs, include_refs, tag_histogram, focusable_count, clickable_count, gone_count, next_focus_edges, owner_classes`
- `ui/selector|animation|animator`：`resource_ref, qualifier, states/steps, root_tag`
- `menu/menu_item`：`page, page_index, line_index, line_number, group, item_index, order_in_line, menu_type, name, extras, json_path`
- `menu/menu_page`：`page, row_count, item_count, group_histogram, type_histogram, json_path`
- `strings/string`：`name, value, qualifier, is_framework, placeholders, has_chinese`
- `strings/string_array`：`name, array_type, items, qualifier`
- `behavior/*`：`hook, class, method, kind, target, action, signals{strings,resources,keycode_const_ints}, flags, occurrences, evidence[{file,line,kind,snippet}]`
- `behavior/pattern_candidate`：`kind=pattern_candidate`, `hook=pattern_back_to_top|pattern_infinite_list`, 组合类内多条证据 `evidence`

## 5. 文件清单

- `contracts.jsonl`
- `contracts_ui.jsonl`
- `contracts_menu.jsonl`
- `contracts_strings.jsonl`
- `contracts_behavior.jsonl`
- `index.csv`
- `FOCUS_PAGINATION_BACK.md`
- `COVERAGE_MATRIX.md`
- `coverage.jsonl`
- `coverage.csv`
- `coverage_stats.json`
- `stats.json`
- `README.md`

## 6. 样例条目

- **UI-000001** (`ui/animation`): `{"category": "ui", "confidence": "static_parse_exact", "contract_id": "UI-000001", "line": 0, "qualifier": "anim-v21", "resource_ref": "@anim/APKTOOL_RENAMED_0x7f01000c", "root_attrs": {"controlX1": "0.33", "controlX2": "0.68", "controlY1": "1.0", "controlY2": "1.0"}, "root_tag": "pathInterpolator", "source_file": "res/anim-v21/APKTOOL_RENAMED_0x7f01000c.xml", "stable_hash": "3106efb34b32", "stable_key": "ui_animatio`
- **UI-000064** (`ui/animator`): `{"category": "ui", "confidence": "static_parse_exact", "contract_id": "UI-000064", "line": 0, "qualifier": "animator-v19", "resource_ref": "@animator/APKTOOL_RENAMED_0x7f020009", "root_attrs": {}, "root_tag": "selector", "source_file": "res/animator-v19/APKTOOL_RENAMED_0x7f020009.xml", "stable_hash": "e41b81eaa702", "stable_key": "ui_animator:res/animator-v19/APKTOOL_RENAMED_0x7f020009.xml", "steps": [{"attrs": {"sta`
- **UI-000082** (`ui/layout_node`): `{"background": null, "category": "ui", "clickable": null, "confidence": "static_parse_exact", "content_description": null, "contract_id": "UI-000082", "depth": 1, "duplicate_parent_state": null, "enabled": null, "extra_attrs": {"class": "com.google.android.material.snackbar.Snackbar$SnackbarLayout", "theme": "@style/APKTOOL_RENAMED_0x7f1101f1"}, "focusable": null, "focusable_in_touch_mode": null, "hint": null, "id": `
- **UI-008013** (`ui/layout_summary`): `{"category": "ui", "clickable_count": 0, "confidence": "static_parse_exact", "contract_id": "UI-008013", "focusable_count": 0, "gone_count": 0, "id_count": 0, "ids": [], "include_refs": [], "layout_hex": "0x7f0c009a", "layout_name": "APKTOOL_RENAMED_0x7f0c009a", "layout_ref": "res/layout-sw600dp/APKTOOL_RENAMED_0x7f0c009a.xml", "line": 0, "max_depth": 1, "next_focus_edges": [], "node_count": 1, "owner_classes": [], "`
- **UI-009063** (`ui/selector`): `{"category": "ui", "confidence": "static_parse_exact", "contract_id": "UI-009063", "line": 0, "qualifier": "color-v21", "resource_ref": "@drawable/abc_btn_colored_borderless_text_material", "source_file": "res/color-v21/abc_btn_colored_borderless_text_material.xml", "stable_hash": "b3838bacccec", "stable_key": "ui_selector:res/color-v21/abc_btn_colored_borderless_text_material.xml", "state_count": 2, "states": [{"col`
- **MENU-000001** (`menu/menu_item`): `{"category": "menu", "confidence": "static_json_exact", "contract_id": "MENU-000001", "extras": {}, "flags": ["menu_tab"], "group": "tab", "item_index": 0, "json_file": "assets/menu_v2_default.json", "json_path": "$[16].list[0].tab[0]", "line": 0, "line_index": 0, "line_number": 1, "menu_type": 28, "name": "收藏", "order_in_line": 0, "page": "carousel", "page_index": 16, "source_file": "assets/menu_v2_default.json", "s`
- **MENU-001040** (`menu/menu_page`): `{"category": "menu", "confidence": "static_json_exact", "contract_id": "MENU-001040", "group_histogram": {"button": 14, "tab": 9}, "item_count": 23, "json_file": "assets/menu_v2_default.json", "json_path": "$[16]", "line": 0, "page": "carousel", "page_index": 16, "row_count": 4, "source_file": "assets/menu_v2_default.json", "stable_hash": "db2d152c8505", "stable_key": "menu_page:carousel", "subcategory": "menu_page",`
- **MENU-001079** (`menu/menu_row_meta`): `{"category": "menu", "confidence": "static_json_exact", "contract_id": "MENU-001079", "flags": ["menu_row_meta"], "json_file": "assets/menu_v2_default.json", "json_path": "$[29].list[5].tab", "line": 0, "line_index": 5, "line_number": 6, "meta_key": "tab", "meta_value": null, "page": "common_live_v2", "page_index": 29, "source_file": "assets/menu_v2_default.json", "stable_hash": "778e499e05e2", "stable_key": "menu_me`
- **STR-000001** (`strings/string`): `{"category": "strings", "confidence": "static_parse_exact", "contract_id": "STR-000001", "has_chinese": true, "is_framework": true, "line": 3, "name": "abc_action_bar_home_description", "placeholders": [], "qualifier": "-zh-rCN", "source_file": "res/values-zh-rCN/strings.xml", "stable_hash": "9faf1f26a59f", "stable_key": "string:-zh-rCN:abc_action_bar_home_description", "subcategory": "string", "title": "abc_action_b`
- **STR-001228** (`strings/string_array`): `{"array_type": "string-array", "category": "strings", "confidence": "static_parse_exact", "contract_id": "STR-001228", "is_framework": false, "items": ["@string/adjust_screen", "@string/adjust_content"], "line": 0, "name": "APKTOOL_RENAMED_0x7f030001", "qualifier": "default", "source_file": "res/values/arrays.xml", "stable_hash": "1013620bad8d", "stable_key": "string_array:default:string-array:APKTOOL_RENAMED_0x7f030`
- **BEH-000001** (`behavior/back`): `{"action": "重写/调用返回键处理", "category": "behavior", "class": "com.bilibili.common.chronoscommon.EnhancedChronosFragment", "confidence": "static_exact_hit", "contract_id": "BEH-000001", "evidence": [{"file": "smali_classes4/com/bilibili/common/chronoscommon/EnhancedChronosFragment.smali", "kind": "def", "line": 370, "snippet": ".method public onBackPressed()Z"}], "flags": ["focus_back_key", "focus_user_example_keyword"],`
- **BEH-000350** (`behavior/click`): `{"action": "注册长按监听器", "category": "behavior", "class": "com.bilibili.app.comm.bh.BiliWebView", "confidence": "static_exact_hit", "contract_id": "BEH-000350", "evidence": [{"file": "smali_classes3/com/bilibili/app/comm/bh/BiliWebView.smali", "kind": "call", "line": 1968, "snippet": "invoke-virtual {v0, p1}, Landroid/view/ViewGroup;->setOnLongClickListener(Landroid/view/View$OnLongClickListener;)V"}], "flags": [], "hoo`
- **BEH-000804** (`behavior/focus`): `{"action": "请求焦点", "category": "behavior", "class": "com.bilibili.app.comm.bh.BHWebViewNative", "confidence": "static_exact_hit", "contract_id": "BEH-000804", "evidence": [{"file": "smali_classes3/com/bilibili/app/comm/bh/BHWebViewNative.smali", "kind": "call", "line": 1038, "snippet": "invoke-virtual {p0}, Landroid/webkit/WebView;->requestFocus()Z"}], "flags": [], "hook": "requestFocus", "kind": "call", "line": 1038`
- **BEH-002399** (`behavior/key`): `{"action": "注册 View 按键监听器", "category": "behavior", "class": "com.bilibili.common.chronoscommon.effects.presenter.ChronosEffectsActivityAdaptivePresenter$FullScreenEffectsDialog", "confidence": "static_exact_hit", "contract_id": "BEH-002399", "evidence": [{"file": "smali_classes4/com/bilibili/common/chronoscommon/effects/presenter/ChronosEffectsActivityAdaptivePresenter$FullScreenEffectsDialog.smali", "kind": "call",`
- **BEH-003378** (`behavior/lifecycle_network`): `{"action": "生命周期 onPause", "category": "behavior", "class": "com.bili.svgaplayer.SVGAImageView", "confidence": "static_exact_hit", "contract_id": "BEH-003378", "evidence": [{"file": "smali_classes3/com/bili/svgaplayer/SVGAImageView.smali", "kind": "call", "line": 876, "snippet": "invoke-interface {v0}, Lbl/zx4;->onPause()V"}], "flags": [], "hook": "onPause", "kind": "call", "line": 876, "method": "pauseAnimation()V",`
- **BEH-005292** (`behavior/pattern_candidate`): `{"action": "同类类内同时存在返回/按键处理与回顶(go2Top/scrollToPosition(0))证据，疑似返回键回顶模式", "category": "behavior", "class": "com.xiaodianshi.tv.yst.activity.VipActivity", "confidence": "static_pattern_candidate", "contract_id": "BEH-005292", "evidence": [{"file": "smali/com/xiaodianshi/tv/yst/activity/VipActivity.smali", "kind": "top_evidence", "line": 7680, "snippet": ".method public final go2Top()V"}, {"file": "smali/com/xiaodianshi`
- **BEH-005378** (`behavior/scroll_load`): `{"action": "相对滚动", "category": "behavior", "class": "com.bilibili.app.comm.bh.BiliWebView", "confidence": "static_exact_hit", "contract_id": "BEH-005378", "evidence": [{"file": "smali_classes3/com/bilibili/app/comm/bh/BiliWebView.smali", "kind": "call", "line": 1796, "snippet": "invoke-virtual {v0, p1, p2}, Landroid/view/ViewGroup;->scrollBy(II)V"}], "flags": ["focus_infinite_list"], "hook": "scrollBy", "kind": "call`

