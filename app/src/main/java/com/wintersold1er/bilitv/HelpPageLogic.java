package com.wintersold1er.bilitv;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonSyntaxException;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 帮助与反馈（Mine grid code 11，官方 {@code HelpFeedbackActivity}）纯逻辑：
 * type → 内容种类分派、help_self JSON 解析、问答展开/选中态、H5 跳转 URL
 * 安全校验。零 Android 依赖（仅 Gson + {@link H5Url} + {@link Models}），JVM 可测。
 *
 * <p>官方对齐（ibili-spec decoded）：</p>
 * <ul>
 *   <li>{@code HelpContentPagerAdapter.createFragment} 经混淆枚举
 *       {@code bl/pr1} 分派：{@code $b}=1 → FeedBackFragment，
 *       {@code $c}=2 → WebViewFragment（加载 {@code ext.jump_url}），
 *       {@code $a}=3 → KefuFragment；其余（含 null type）→ CommonQAFragment
 *       本地问答列表。本类 {@link #kindForType} 同口径。</li>
 *   <li>数据源 {@code GET /x/tv/personal_center/help_self}（无参数）返回
 *       {@code Envelope&lt;HelpFeedbackData{tabs}&gt;}；字段映射见
 *       {@link Models.HelpTabPage} / {@link Models.FeedbackExt} /
 *       {@link Models.QuestionAnswer} 的 @SerializedName 注释。</li>
 * </ul>
 *
 * <p>解析口径：null / 空白 / 非 JSON / 非对象 / {@code code} 非数字、非整型或
 * {@code code!=0} / {@code data} 缺失或非对象 / {@code tabs} 缺失或非数组
 * → 空列表，不抛异常；{@code tabs} 中非对象或单元素解析失败的元素逐个
 * 跳过、保留其余合法 tab，字段缺失靠 Models 默认值（type=-1 等）兜底。
 * 仅支持 Envelope 包裹与裸 data 对象两种形态。</p>
 */
public final class HelpPageLogic {

    private HelpPageLogic() {
    }

    /** Tab 内容种类：反馈表单引导 / H5 / 客服 / 本地问答。 */
    public enum Kind {
        FEEDBACK,
        WEBVIEW,
        KEFU,
        QA
    }

    /** 官方 type 常量（HelpContentPagerAdapter 经 bl/pr1 枚举分派）。 */
    public static final int TYPE_FEEDBACK = 1;
    public static final int TYPE_WEBVIEW = 2;
    public static final int TYPE_KEFU = 3;

    private static final Gson GSON = new Gson();

    /** type → 内容种类：1 FEEDBACK、2 WEBVIEW、3 KEFU，其余（含 0/-1/未知）QA。 */
    public static Kind kindForType(int type) {
        switch (type) {
            case TYPE_FEEDBACK:
                return Kind.FEEDBACK;
            case TYPE_WEBVIEW:
                return Kind.WEBVIEW;
            case TYPE_KEFU:
                return Kind.KEFU;
            default:
                return Kind.QA;
        }
    }

    /** tab 为 null → QA（官方 null type 同样落 CommonQAFragment）。 */
    public static Kind kindOf(Models.HelpTabPage tab) {
        return tab == null ? Kind.QA : kindForType(tab.type);
    }

    /**
     * 解析 help_self 原始文本为 Tab 列表。支持
     * {@code {"code":0,"data":{"tabs":[...]}}} 与裸 {@code {"tabs":[...]}}；
     * 任一结构异常返回空列表（调用方据此展示空态+重试，不崩）。
     */
    public static List<Models.HelpTabPage> resolveTabs(String json) {
        if (json == null || json.trim().isEmpty()) {
            return Collections.emptyList();
        }
        try {
            JsonElement rootElement = JsonParser.parseString(json);
            if (rootElement == null || !rootElement.isJsonObject()) {
                return Collections.emptyList();
            }
            JsonObject root = rootElement.getAsJsonObject();
            JsonElement code = root.get("code");
            if (code != null && !code.isJsonNull()) {
                // code 必须是 JSON 数字：非数字字符串/布尔/数组/对象属结构异常，
                // 直接判空列表（避免 getAsInt() 对 "abc" 抛 NumberFormatException
                // 逸出 catch；官方 Envelope code 恒为数字）。
                if (!code.isJsonPrimitive() || !code.getAsJsonPrimitive().isNumber()) {
                    return Collections.emptyList();
                }
                // code 必须是整型：0.5 等小数经 getAsInt() 截断为 0 会误放行，
                // 故先校验数值无小数部分（0.0 / 1e2 等整值形式放行），再判 == 0。
                BigDecimal codeValue = code.getAsBigDecimal();
                if (codeValue.stripTrailingZeros().scale() > 0
                        || codeValue.compareTo(BigDecimal.ZERO) != 0) {
                    return Collections.emptyList();
                }
            }
            JsonObject data = root;
            JsonElement dataElement = root.get("data");
            if (dataElement != null && !dataElement.isJsonNull()) {
                if (!dataElement.isJsonObject()) {
                    return Collections.emptyList();
                }
                data = dataElement.getAsJsonObject();
            }
            JsonElement tabsElement = data.get("tabs");
            if (tabsElement == null || tabsElement.isJsonNull()
                    || !tabsElement.isJsonArray()) {
                return Collections.emptyList();
            }
            List<Models.HelpTabPage> tabs = new ArrayList<>();
            for (JsonElement element : (JsonArray) tabsElement) {
                if (element == null || element.isJsonNull() || !element.isJsonObject()) {
                    continue;
                }
                // 逐元素隔离：单个坏元素（如 type/imgs 字段类型错误触发
                // NumberFormatException / JsonSyntaxException）只跳过自身，
                // 不丢弃其余合法 tab。
                try {
                    Models.HelpTabPage tab = GSON.fromJson(element, Models.HelpTabPage.class);
                    if (tab != null) {
                        tabs.add(tab);
                    }
                } catch (RuntimeException e) {
                    continue;
                }
            }
            return tabs;
        } catch (JsonSyntaxException | NumberFormatException | IllegalStateException
                | ClassCastException e) {
            return Collections.emptyList();
        }
    }

    /** QA 列表：tab / list 为 null → 空列表；过滤 null 条目，保留顺序。 */
    public static List<Models.QuestionAnswer> answersOf(Models.HelpTabPage tab) {
        if (tab == null || tab.list == null) {
            return Collections.emptyList();
        }
        List<Models.QuestionAnswer> answers = new ArrayList<>();
        for (Models.QuestionAnswer answer : tab.list) {
            if (answer != null) {
                answers.add(answer);
            }
        }
        return answers;
    }

    /** Tab 展示名：null/空白 → 空字符串（调用方决定占位文案）。 */
    public static String displayName(Models.HelpTabPage tab) {
        if (tab == null || tab.name == null) {
            return "";
        }
        return tab.name.trim();
    }

    /** 问题标题：null 安全 → 空字符串。 */
    public static String questionTitle(Models.QuestionAnswer answer) {
        return answer == null || answer.title == null ? "" : answer.title;
    }

    /** 答案正文：null 安全 → 空字符串。 */
    public static String answerText(Models.QuestionAnswer answer) {
        return answer == null || answer.solution == null ? "" : answer.solution;
    }

    /** 是否显示联系客服入口（官方 {@code show_entry} → showContactService）。 */
    public static boolean showContactEntry(Models.HelpTabPage tab) {
        return tab != null && tab.showContactService;
    }

    /**
     * 展开态切换：点中的行是当前展开行 → 收起（返回 -1）；否则展开该行
     * （返回 clickedIndex）。expandedIndex / clickedIndex 越界由调用方
     * 保证在 answers 范围内；负的 expandedIndex 表示全部收起。
     */
    public static int toggleExpandedIndex(int expandedIndex, int clickedIndex) {
        return clickedIndex == expandedIndex ? -1 : clickedIndex;
    }

    public static boolean isExpanded(int expandedIndex, int index) {
        return expandedIndex >= 0 && expandedIndex == index;
    }

    /** 按展开下标取答案：越界 / 无展开 → null。 */
    public static Models.QuestionAnswer expandedAnswer(Models.HelpTabPage tab,
                                                       int expandedIndex) {
        List<Models.QuestionAnswer> answers = answersOf(tab);
        if (expandedIndex < 0 || expandedIndex >= answers.size()) {
            return null;
        }
        return answers.get(expandedIndex);
    }

    /**
     * H5 跳转 URL：仅当 {@code ext.jump_url} 经 {@link H5Url#isAllowedUrl}
     * 校验通过（https + host 非空）时返回修剪后 URL；tab/ext/jumpUrl 缺失
     * 或非法（http/javascript/空等）→ null，调用方展示空态不跳转。
     */
    public static String resolveWebUrl(Models.HelpTabPage tab) {
        if (tab == null || tab.ext == null) {
            return null;
        }
        String url = tab.ext.jumpUrl;
        if (!H5Url.isAllowedUrl(url)) {
            return null;
        }
        return url.trim();
    }

    /**
     * QA 跳转 URL：仅当 {@code jump_info.jump_schema} 经 {@link H5Url#isAllowedUrl}
     * 校验通过（https + host 非空）时返回修剪后 URL。官方 expandable
     * （CommonQAFragment$a）对任意非空 scheme 走 RouteHelper.handStrUrl
     * （含 bilibili:// 等深链）；本项目无同等路由宿主，故非 https 一律返回
     * null，调用方只做不可用占位、不跳转、不伪造深链。缺失/空白亦 null。
     */
    public static String resolveJumpUrl(Models.QuestionAnswer answer) {
        if (answer == null || answer.jumpInfo == null) {
            return null;
        }
        String scheme = answer.jumpInfo.jumpScheme;
        if (!H5Url.isAllowedUrl(scheme)) {
            return null;
        }
        return scheme.trim();
    }

    /** 是否带 jump_info（任意非空 scheme）：决定展开时是否显示跳转入口。 */
    public static boolean hasJumpInfo(Models.QuestionAnswer answer) {
        return answer != null && answer.jumpInfo != null
                && answer.jumpInfo.jumpScheme != null
                && !answer.jumpInfo.jumpScheme.trim().isEmpty();
    }

    /**
     * 首图 URL（官方 expandable a.smali:204-237 展开时取 images.get(0)）：
     * images 为 null/空或首元素空白 → null；其余原样返回（不做网络加载，
     * 展示占位由 Activity 用文本呈现）。
     */
    public static String firstImageUrl(Models.QuestionAnswer answer) {
        if (answer == null || answer.images == null || answer.images.isEmpty()) {
            return null;
        }
        String first = answer.images.get(0);
        return first == null || first.trim().isEmpty() ? null : first.trim();
    }

    /** 是否有可展示图片（非空首图），与 {@link #firstImageUrl} 同口径。 */
    public static boolean hasImages(Models.QuestionAnswer answer) {
        return firstImageUrl(answer) != null;
    }
}
