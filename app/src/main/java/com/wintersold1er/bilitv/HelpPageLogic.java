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

    // ------------------------------------------------------------ type1 反馈展示
    // 官方 FeedBackFragment（decoded FeedBackFragment.smali）：
    // 布局 fragment_feedback 的 reprot1..6 点击 → 本地埋点 + 选中分类
    // （文案 + type 键），再调 FeedbackModel.d() 拉
    // GET /x/tv/short_feedback_docs，回调按 type 等值匹配首条
    // FeedBackTipRes.doc 展示引导文案。无输入框、无提交。
    // ll_qr 双 QR 为图片 URL（ConfigManager feedback.left_qr/right_qr
    // 默认值，FeedBackFragment.smali:938-1034），经 BiliImageView 加载。

    // 短反馈引导文案接口 URL 由 BiliClient.shortFeedbackDocsUrl() 单一提供
    // （本类不再重复定义，避免两处 URL 漂移）。

    /** 左 QR：反馈 QQ 群（feedback.left_qr 默认值）。 */
    public static final String FEEDBACK_LEFT_QR_URL =
            "https://i0.hdslb.com/bfs/activity-plat/static/20230207/704b55e9b972baf7a38c1412859ea03a/sl7TuSshsP.png";
    /** 右 QR：微信公众号（feedback.right_qr 默认值）。 */
    public static final String FEEDBACK_RIGHT_QR_URL =
            "https://i0.hdslb.com/bfs/activity-plat/static/20230207/704b55e9b972baf7a38c1412859ea03a/IZxSBvcSK4.png";
    // 左/右 QR 标题（feedback.left_text/right_text 默认值）由
    // strings_help.xml 的 help_feedback_qr_left/right 承载，布局直接引用，
    // 本类不再重复定义未用常量。

    private static final List<Models.FeedbackCategory> FEEDBACK_CATEGORIES =
            java.util.Arrays.asList(
                    // reprot1..6 顺序与文案/type 逐字取自 FeedBackFragment.smali onClick。
                    new Models.FeedbackCategory("播放卡顿", "483"),
                    new Models.FeedbackCategory("音画不同步", "484"),
                    new Models.FeedbackCategory("黑屏 花屏", "482"),
                    new Models.FeedbackCategory("频繁加载失败", "486"),
                    new Models.FeedbackCategory("闪退、设备响应慢", "487"),
                    new Models.FeedbackCategory("无法播放", "488"));

    /** 6 个反馈分类（reprot1..6 顺序）。返回只读视图。 */
    public static List<Models.FeedbackCategory> feedbackCategories() {
        return Collections.unmodifiableList(FEEDBACK_CATEGORIES);
    }

    /**
     * 反馈分类每行列数（help_feedback_pane.xml 的
     * {@code help_feedback_grid} 为 vertical LinearLayout，Activity 按
     * 本常量动态建 horizontal 行，每行 {@code columns} 项、子项
     * width=0 + layout_weight=1 均分宽度；仅作纯逻辑测试锚点）。
     */
    public static final int FEEDBACK_GRID_COLUMNS = 3;

    /**
     * 反馈分类在 {@code columns} 列行布局中的 {@code {row, column}}（行优先）：
     * index 0..5、columns=3 → (0,0)(0,1)(0,2)(1,0)(1,1)(1,2)。
     * 纯函数（零 Android 依赖）：index &lt; 0 按 0 处理，columns &le; 0
     * 回退 {@link #FEEDBACK_GRID_COLUMNS}。Activity 据 row 决定是否新建
     * 一行 horizontal LinearLayout、据 column 决定是否加左间距；子项
     * 恒为 width=0 + layout_weight=1（GridLayout 列权重 spec + width=0
     * 实测未分配宽度、6 项零宽，round-024 已弃用）。
     */
    public static int[] feedbackGridCell(int index, int columns) {
        int cols = columns <= 0 ? FEEDBACK_GRID_COLUMNS : columns;
        int safeIndex = Math.max(0, index);
        return new int[]{safeIndex / cols, safeIndex % cols};
    }

    /** 下标取分类：越界 / 负数 → null。 */
    public static Models.FeedbackCategory categoryAt(int index) {
        return index < 0 || index >= FEEDBACK_CATEGORIES.size()
                ? null : FEEDBACK_CATEGORIES.get(index);
    }

    /**
     * 解析 short_feedback_docs 原始文本。支持 Envelope 包裹
     * {@code {"code":0,"data":[{type,doc},...]}} 与裸数组；
     * null / 空白 / 非 JSON / 非对象或非数组 / code 非整型或非 0 /
     * data 缺失或非数组 → 空列表；坏元素逐个跳过，字段缺失靠
     * {@link Models.FeedbackDoc} 默认（null）兜底，不抛异常。
     */
    public static List<Models.FeedbackDoc> parseFeedbackDocs(String json) {
        if (json == null || json.trim().isEmpty()) {
            return Collections.emptyList();
        }
        try {
            JsonElement rootElement = JsonParser.parseString(json);
            if (rootElement == null) {
                return Collections.emptyList();
            }
            JsonArray array;
            if (rootElement.isJsonArray()) {
                array = rootElement.getAsJsonArray();
            } else if (rootElement.isJsonObject()) {
                JsonObject root = rootElement.getAsJsonObject();
                JsonElement code = root.get("code");
                if (code != null && !code.isJsonNull()) {
                    if (!code.isJsonPrimitive() || !code.getAsJsonPrimitive().isNumber()) {
                        return Collections.emptyList();
                    }
                    BigDecimal codeValue = code.getAsBigDecimal();
                    if (codeValue.stripTrailingZeros().scale() > 0
                            || codeValue.compareTo(BigDecimal.ZERO) != 0) {
                        return Collections.emptyList();
                    }
                }
                JsonElement data = root.get("data");
                if (data == null || data.isJsonNull() || !data.isJsonArray()) {
                    return Collections.emptyList();
                }
                array = data.getAsJsonArray();
            } else {
                return Collections.emptyList();
            }
            List<Models.FeedbackDoc> docs = new ArrayList<>();
            for (JsonElement element : array) {
                if (element == null || element.isJsonNull() || !element.isJsonObject()) {
                    continue;
                }
                try {
                    Models.FeedbackDoc doc = GSON.fromJson(element, Models.FeedbackDoc.class);
                    if (doc != null) {
                        docs.add(doc);
                    }
                } catch (RuntimeException e) {
                    continue;
                }
            }
            return docs;
        } catch (JsonSyntaxException | NumberFormatException | IllegalStateException
                | ClassCastException e) {
            return Collections.emptyList();
        }
    }

    /**
     * 按 type 匹配首条引导文案（官方 FeedBackFragment 回调：遍历列表，
     * type 非空且与选中分类 type 等值即定，取首条——首条匹配后不再
     * 继续查找；无匹配 → null）。首条匹配的 doc 为 null 或空白时
     * 亦返回 null（不跳过改取后续同 type 条目，与官方首条即定口径一致）。
     * docs / type 为 null 或空白、条目为 null 或 type 为 null → 跳过该条目。
     */
    public static String feedbackDocForType(List<Models.FeedbackDoc> docs, String type) {
        if (docs == null || type == null || type.trim().isEmpty()) {
            return null;
        }
        String wanted = type.trim();
        for (Models.FeedbackDoc doc : docs) {
            if (doc == null || doc.type == null) {
                continue;
            }
            if (doc.type.trim().equals(wanted)) {
                return doc.doc == null || doc.doc.trim().isEmpty() ? null : doc.doc;
            }
        }
        return null;
    }

    /** 按分类取引导文案：分类为 null → null。 */
    public static String feedbackDocForCategory(List<Models.FeedbackDoc> docs,
                                                Models.FeedbackCategory category) {
        return category == null ? null : feedbackDocForType(docs, category.type);
    }

    /** 按分类下标取引导文案：下标越界 → null。 */
    public static String feedbackDocForIndex(List<Models.FeedbackDoc> docs, int index) {
        return feedbackDocForCategory(docs, categoryAt(index));
    }

    // ------------------------------------------------------------ type3 客服展示
    // 官方 KefuFragment（decoded KefuFragment.smali）：
    // x1() 拼设备信息文本（设备型号/设备ID=buvid/MID/当前版本/编码格式
    // H265|H264）；initView：ext.feed_link 非空 → 直接作图片加载到
    // iv_customer_qrcode，否则取 ConfigManager feedback.kefu_qr 默认值
    // 生成二维码 Bitmap；文案 feedback.kefu_text 默认「扫码反馈问题」。
    // 本 app 无 H265/H264 缓存格式来源，编码格式行仅在调用方能判定
    // 时传入，否则不显示（见 deviceInfoLines）。

    /** 客服二维码 URL（feedback.kefu_qr 默认值）。 */
    public static final String KEFU_QR_URL_DEFAULT =
            "https://service.bilibili.com/v2/chat/pc/index.html?sysNum=102d1b48515346ec8e9fb543b54ec454&groupId=ed7e9ca5d4d542c08fe35e1e0956b4d6&robotFlag=32";
    /** 客服文案（feedback.kefu_text 默认值）。 */
    public static final String KEFU_TEXT_DEFAULT = "扫码反馈问题";

    /** 客服二维码 URL：本 app 无远程配置，恒用官方默认值。 */
    public static String kefuQrUrl() {
        return KEFU_QR_URL_DEFAULT;
    }

    /** 客服文案：本 app 无远程配置，恒用官方默认值。 */
    public static String kefuText() {
        return KEFU_TEXT_DEFAULT;
    }

    /**
     * 设备信息行（官方 x1() 标签逐字：设备型号：/设备ID：/MID：/当前版本：/
     * 编码格式：，全角冒号）。model / deviceId / version 空白 → 「-」；
     * mid &lt;= 0 → 「-」（官方 mid&gt;0 才拼 MID 行，本类为缺值可视化统一
     * 保留该行，见 Activity 注释）；codec 空白 → 不生成编码格式行
     * （无可靠来源时不伪造 H264/H265）。返回新列表，永不为 null。
     */
    public static List<String> deviceInfoLines(String model, String deviceId, long mid,
                                               String version, String codec) {
        List<String> lines = new ArrayList<>();
        lines.add("设备型号：" + (isBlank(model) ? "-" : model.trim()));
        lines.add("设备ID：" + (isBlank(deviceId) ? "-" : deviceId.trim()));
        lines.add("MID：" + (mid > 0 ? String.valueOf(mid) : "-"));
        lines.add("当前版本：" + (isBlank(version) ? "-" : version.trim()));
        if (!isBlank(codec)) {
            lines.add("编码格式：" + codec.trim());
        }
        return lines;
    }

    private static boolean isBlank(String s) {
        return s == null || s.trim().isEmpty();
    }

    /**
     * 客服 feed_link：仅当 {@code ext.feed_link} 经
     * {@link H5Url#isAllowedUrl} 校验通过（https + host 非空）时返回
     * 修剪后 URL；ext 缺失或非法 → null，调用方改用客服二维码默认 URL。
     */
    public static String resolveFeedLink(Models.FeedbackExt ext) {
        if (ext == null) {
            return null;
        }
        String url = ext.feedbackLink;
        if (!H5Url.isAllowedUrl(url)) {
            return null;
        }
        return url.trim();
    }
}
