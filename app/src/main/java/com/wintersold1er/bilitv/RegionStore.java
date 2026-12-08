package com.wintersold1er.bilitv;

import android.content.Context;
import android.text.TextUtils;

import org.json.JSONArray;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * regionpage-p1：分区管理自定义的持久化与应用。
 *
 * <p>官方「分区管理」（tab 行右端 setting_custom_tab 入口 →
 * ui/settingsecondary/category/HomeCategorySettingsFragment，解码取证：页面为
 * rvCategoryManage 垂直分区列表 0x7f0c03c0，操作口径
 * ystui_click_ok_to_adjust_and_back_to_save「点击【OK键】进入调整状态，按返回
 * 保存并退出状态」、恢复项 setting_reverse_default「恢复默认配置」）支持对首页
 * tab 行做排序/启停自定义。本复刻的可管理子集 = tab 行文字 tab
 * （{@link CategoryMeta#type} != {@link CategoryMeta#TYPE_IMAGE}）；图片 tab
 * （首页/推广位）为官方锚点位，不参与排序/启停（reconcileToOfficial 同名图片
 * tab 仅换图，名称不变，故以 tab 名为持久化键对服务端列表同样成立）。</p>
 *
 * <p>持久化经 {@link Prefs}（region_order_json / region_disabled_json，JSON
 * 数组）。未知键（服务端列表变更导致缺失）自动忽略；自定义顺序中缺失的默认
 * tab 按默认序尾随追加，保证不丢 tab。</p>
 */
public final class RegionStore {

    private RegionStore() {
    }

    // ---------------------------------------------------------------- 持久化读写

    /** 用户自定义顺序（tab 名；解析失败回退空表=默认序）。 */
    public static List<String> loadOrder(Context context) {
        Prefs.init(context);
        return parseNames(Prefs.getRegionOrderJson());
    }

    /** 停用 tab 名集合（解析失败回退空集=全启用）。 */
    public static Set<String> loadDisabled(Context context) {
        Prefs.init(context);
        return new LinkedHashSet<>(parseNames(Prefs.getRegionDisabledJson()));
    }

    /** 保存顺序 + 停用集合（分区管理页每次变更即时落盘）。 */
    public static void save(Context context, List<String> order, Set<String> disabled) {
        Prefs.init(context);
        Prefs.setRegionOrderJson(toJson(order));
        List<String> disabledList = disabled == null
                ? new ArrayList<String>() : new ArrayList<>(disabled);
        Prefs.setRegionDisabledJson(toJson(disabledList));
    }

    /** 清除自定义（恢复默认配置）。 */
    public static void clear(Context context) {
        Prefs.init(context);
        Prefs.clearRegionCustom();
    }

    // ---------------------------------------------------------------- 应用逻辑

    /**
     * 完整骨架 → 管理页展示列表：文字 tab 按自定义顺序重排（含停用项，管理页
     * 需展示停用项供重新启用），图片 tab 不参与。无自定义时=默认序。
     */
    public static List<CategoryMeta> orderedTextTabs(Context context, List<CategoryMeta> base) {
        return applyOrder(context, base, false);
    }

    /**
     * 完整骨架 → tab 行生效列表：文字 tab 按自定义顺序重排且过滤停用项；
     * 图片 tab 保持原位不过滤（首页/推广位锚点）。
     */
    public static List<CategoryMeta> managedTabs(Context context, List<CategoryMeta> base) {
        List<CategoryMeta> ordered = applyOrder(context, base, true);
        List<CategoryMeta> result = new ArrayList<>();
        int ti = 0;
        for (CategoryMeta tab : base) {
            if (tab == null) {
                continue;
            }
            if (tab.type == CategoryMeta.TYPE_IMAGE) {
                result.add(tab);
            } else if (ti < ordered.size()) {
                result.add(ordered.get(ti++));
            }
        }
        return result;
    }

    /**
     * 文字 tab 重排核心：自定义顺序中的键按序取用（重复键只取首个），
     * 未列出的文字 tab 按默认序尾随；skipDisabled=true 时剔除停用项。
     */
    private static List<CategoryMeta> applyOrder(Context context, List<CategoryMeta> base,
                                                 boolean skipDisabled) {
        List<String> order = loadOrder(context);
        Set<String> disabled = skipDisabled ? loadDisabled(context) : new HashSet<String>();
        List<CategoryMeta> textTabs = new ArrayList<>();
        if (base != null) {
            for (CategoryMeta tab : base) {
                if (tab != null && tab.type != CategoryMeta.TYPE_IMAGE) {
                    textTabs.add(tab);
                }
            }
        }
        List<CategoryMeta> ordered = new ArrayList<>();
        Set<String> used = new HashSet<>();
        for (String key : order) {
            if (TextUtils.isEmpty(key)) {
                continue;
            }
            for (CategoryMeta tab : textTabs) {
                if (!used.contains(tab.name) && TextUtils.equals(tab.name, key)) {
                    ordered.add(tab);
                    used.add(tab.name);
                    break;
                }
            }
        }
        for (CategoryMeta tab : textTabs) {
            if (!used.contains(tab.name)) {
                ordered.add(tab);
                used.add(tab.name);
            }
        }
        if (!skipDisabled) {
            return ordered;
        }
        List<CategoryMeta> enabled = new ArrayList<>();
        for (CategoryMeta tab : ordered) {
            if (!disabled.contains(tab.name)) {
                enabled.add(tab);
            }
        }
        return enabled;
    }

    // ---------------------------------------------------------------- JSON 工具

    private static List<String> parseNames(String json) {
        List<String> names = new ArrayList<>();
        if (TextUtils.isEmpty(json)) {
            return names;
        }
        try {
            JSONArray arr = new JSONArray(json);
            for (int i = 0; i < arr.length(); i++) {
                String name = arr.optString(i, "");
                if (!TextUtils.isEmpty(name)) {
                    names.add(name);
                }
            }
        } catch (Exception ignored) {
            // 损坏数据回退默认序（不抛断 Activity）
        }
        return names;
    }

    private static String toJson(List<String> names) {
        JSONArray arr = new JSONArray();
        if (names != null) {
            for (String name : names) {
                if (!TextUtils.isEmpty(name)) {
                    try {
                        arr.put(name);
                    } catch (Exception ignored) {
                        // 不可序列化元素跳过（tab 名均为 String，理论不达）
                    }
                }
            }
        }
        return arr.toString();
    }
}