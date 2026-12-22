package com.wintersold1er.bilitv;

import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import com.google.gson.JsonSyntaxException;

import java.io.UnsupportedEncodingException;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 「稍后再看」纯逻辑（零 Android 依赖，JVM 可测）：URL 构建、响应解析、
 * hasMore / 去重追加 / 封面兜底 / 点击决策 / 空态文案键 / 请求 access_key。
 *
 * <p>官方证据（ibili-spec/decoded，reviewer-63 取证 #1562）：
 * <ul>
 *   <li>{@code BiliApiApiService.getWatchLater}：{@code GET /x/tv/to_views}
 *       Query {@code access_key/pn/ps/login_guide_type} →
 *       {@code GeneralResponse<WatchLaterContent>}；</li>
 *   <li>{@code WatchLaterFragment.P1}：{@code ps=0x64=100}、pn 初值 1、
 *       {@code access_key=BiliAccount.getAccessKey()}（空则照传）、
 *       {@code login_guide_type=ContentFilterSwitch.getSwitchFilter()}；</li>
 *   <li>{@code WatchLaterContent}：{@code cards}（{@code @JSONField("cards")}）
 *       + {@code page}（{@code @JSONField("page")}）→ {@code WatchPage}
 *       裸 int 字段 {@code num/pages/size/total}（无 JSONField 注解）；</li>
 *   <li>{@code AutoPlayCard}：{@code card_id/card_type/desc/subtitle/
 *       horizontal_url/vertical_url/cornermark/uploader}（@JSONField 名）+
 *       {@code title}（父类 {@code AbstractPlayCard} 裸字段，无 JSONField）；
 *       {@code Uploader.up_name/up_mid}、{@code Cornermark.text} 同为
 *       @JSONField 名。封面 {@code AutoPlayUtils.getCover}：
 *       horizontal_url 优先、vertical_url 兜底；</li>
 *   <li>空态：首屏空且已登录 {@code no_watch_later_data}
 *       「什么都没有哦~可在手机上添加」、未登录 {@code not_login_watch_later}
 *       「登录后查看你的稍后再看内容」；</li>
 *   <li>点击 {@code O1}：按 cardId（aid）进连续播放——本应用只做
 *       aid 通路（{@code PlayerActivity.EXTRA_AID}），PGC/课堂/直播分流
 *       未证实，不臆造。</li>
 * </ul>
 *
 * <p>有据偏离：官方 hasMore 用 {@code ceil(total/32)}（与 ps=100 不一致，
 * 官方 quirk），本类改用 {@code pn < pages}（有 page）或
 * {@code pn*ps < total} / 满页判定（无 page），更稳且不照抄 quirk。
 */
public final class WatchLaterLogic {

    private WatchLaterLogic() {
    }

    /** 官方 WatchLaterFragment.P1 的 ps=0x64。 */
    public static final int PAGE_SIZE_DEFAULT = 100;

    /** 首屏页码。 */
    public static final int FIRST_PAGE = 1;

    /** 空态文案键：已登录（decoded strings.xml no_watch_later_data）。 */
    public static final String EMPTY_KEY_LOGGED_IN = "no_watch_later_data";

    /** 空态文案键：未登录（decoded strings.xml not_login_watch_later）。 */
    public static final String EMPTY_KEY_LOGGED_OUT = "not_login_watch_later";

    /** 点击决策：card_id>0 可播（aid 通路）；否则 Toast，不静默。 */
    public enum ClickAction {
        PLAY,
        TOAST_UNPLAYABLE
    }

    /** 信封解析结果：code!=0 / 畸形时 content 为 null，message 保留服务端原因。 */
    public static final class Parsed {
        public final int code;
        public final String message;
        public final Models.WatchLaterContent content;

        Parsed(int code, String message, Models.WatchLaterContent content) {
            this.code = code;
            this.message = message;
            this.content = content;
        }

        public boolean isSuccess() {
            return code == 0 && content != null;
        }
    }

    private static final Gson GSON = new Gson();

    private static String enc(String s) {
        try {
            return URLEncoder.encode(s, "UTF-8");
        } catch (UnsupportedEncodingException e) {
            return s == null ? "" : s;
        }
    }

    /**
     * 构建 {@code /x/tv/to_views} URL。access_key 为 null 照传空串（官方
     * BiliAccount.getAccessKey() 空则照传）；pn 钳制 ≥1；ps ≤0 退回官方默认 100。
     * loginGuideType 为 null 退回 "0"（ContentFilterSwitch 默认）。
     */
    public static String buildUrl(String base, String accessKey, int pn, int ps,
                                  String loginGuideType) {
        int safePn = Math.max(FIRST_PAGE, pn);
        int safePs = ps > 0 ? ps : PAGE_SIZE_DEFAULT;
        String guide = loginGuideType == null ? "0" : loginGuideType;
        return base + "/x/tv/to_views?access_key="
                + enc(accessKey == null ? "" : accessKey)
                + "&pn=" + safePn
                + "&ps=" + safePs
                + "&login_guide_type=" + enc(guide);
    }

    /**
     * 解析信封 JSON：永不抛。null/空白/非 JSON/非对象/非零 code/data 缺失
     * → content=null（code 与 message 尽量保留，畸形时 code=-1）。
     * cards/page 缺失时 Gson 置 null，调用方按空列表/无分页处理。
     */
    public static Parsed parseEnvelope(String json) {
        if (json == null || json.trim().isEmpty()) {
            return new Parsed(-1, "响应为空", null);
        }
        final JsonElement root;
        try {
            root = JsonParser.parseString(json);
        } catch (JsonParseException e) {
            return new Parsed(-1, "响应解析失败", null);
        }
        if (root == null || !root.isJsonObject()) {
            return new Parsed(-1, "响应解析失败", null);
        }
        JsonObject obj = root.getAsJsonObject();
        int code = intField(obj, "code", -1);
        String message = strField(obj, "message");
        if (code != 0) {
            return new Parsed(code, message == null ? "接口错误 code=" + code : message, null);
        }
        JsonElement data = obj.get("data");
        if (data == null || data.isJsonNull()) {
            return new Parsed(0, "接口数据为空", null);
        }
        try {
            Models.WatchLaterContent content = GSON.fromJson(data, Models.WatchLaterContent.class);
            if (content == null) {
                return new Parsed(0, "接口数据为空", null);
            }
            return new Parsed(0, message, content);
        } catch (JsonSyntaxException | IllegalStateException e) {
            return new Parsed(-1, "响应解析失败", null);
        }
    }

    /** 便捷解析：成功返回 content，否则 null（不抛）。 */
    public static Models.WatchLaterContent parseResponse(String json) {
        Parsed parsed = parseEnvelope(json);
        return parsed.isSuccess() ? parsed.content : null;
    }

    private static int intField(JsonObject obj, String name, int fallback) {
        try {
            JsonElement el = obj.get(name);
            if (el != null && el.isJsonPrimitive()) {
                return el.getAsInt();
            }
        } catch (RuntimeException ignored) {
            // code 字段类型异常 → 按畸形处理（fallback=-1）
        }
        return fallback;
    }

    private static String strField(JsonObject obj, String name) {
        try {
            JsonElement el = obj.get(name);
            if (el != null && el.isJsonPrimitive()) {
                return el.getAsString();
            }
        } catch (RuntimeException ignored) {
            // message 类型异常 → 视为无文案
        }
        return null;
    }

    /**
     * 是否还有下一页（有据偏离官方 ceil(total/32) quirk）：
     * page 存在且 pages>0 且 num>0 → {@code num < pages}；否则 total>0 且
     * ps>0 → {@code num*ps < total}（num<=0 按首屏 1 计）；无 page（或
     * num<=0 畸形且无可用 total）→ 满页（cards.size()>=ps）才可能还有
     * 下一页；cards 空 → false。num<=0 不得直接判 {@code 0 < pages}
     * 为 true，否则畸形首屏会多拉一页。
     */
    public static boolean hasMore(List<Models.AutoPlayCard> cards,
                                  Models.WatchLaterContent.WatchPage page, int ps) {
        if (cards == null || cards.isEmpty()) {
            return false;
        }
        if (page != null && page.pages > 0 && page.num > 0) {
            return page.num < page.pages;
        }
        if (page != null && page.total > 0 && ps > 0) {
            return (long) Math.max(FIRST_PAGE, page.num) * ps < page.total;
        }
        return ps > 0 && cards.size() >= ps;
    }

    /**
     * 按 card_id 保序去重追加：existing 原样在前，newCards 中 card_id
     * 未见过的按序追加（card_id<=0 的条目不参与去重，保留——它们不可播
     * 但仍展示，点击走 Toast）。任一入参 null 视为该侧为空；不修改入参。
     */
    public static List<Models.AutoPlayCard> dedupeAppend(
            List<Models.AutoPlayCard> existing, List<Models.AutoPlayCard> newCards) {
        List<Models.AutoPlayCard> out = new ArrayList<>();
        Set<Long> seen = new HashSet<>();
        if (existing != null) {
            for (Models.AutoPlayCard c : existing) {
                if (c == null) {
                    continue;
                }
                out.add(c);
                if (c.cardId > 0) {
                    seen.add(c.cardId);
                }
            }
        }
        if (newCards != null) {
            for (Models.AutoPlayCard c : newCards) {
                if (c == null) {
                    continue;
                }
                if (c.cardId > 0 && !seen.add(c.cardId)) {
                    continue; // 已见 → 去重
                }
                out.add(c);
            }
        }
        return out;
    }

    /** 封面选择（官方 AutoPlayUtils.getCover）：horizontal_url 优先，vertical_url 兜底。 */
    public static String coverUrl(Models.AutoPlayCard card) {
        if (card == null) {
            return null;
        }
        if (isNonBlank(card.horizontalUrl)) {
            return card.horizontalUrl;
        }
        if (isNonBlank(card.verticalUrl)) {
            return card.verticalUrl;
        }
        return null;
    }

    /** 副标题展示：subtitle 优先，desc 兜底，再兜底 UP 名；皆无返回 ""。 */
    public static String subtitleText(Models.AutoPlayCard card) {
        if (card == null) {
            return "";
        }
        if (isNonBlank(card.subtitle)) {
            return card.subtitle;
        }
        if (isNonBlank(card.desc)) {
            return card.desc;
        }
        return upName(card);
    }

    /** 元信息行：角标 text 与 UP 名（" · " 连接）；皆无返回 ""。 */
    public static String metaText(Models.AutoPlayCard card) {
        if (card == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        if (card.cornermark != null && isNonBlank(card.cornermark.text)) {
            sb.append(card.cornermark.text);
        }
        String up = upName(card);
        if (!up.isEmpty()) {
            if (sb.length() > 0) {
                sb.append(" · ");
            }
            sb.append(up);
        }
        return sb.toString();
    }

    private static String upName(Models.AutoPlayCard card) {
        return card.uploader != null && isNonBlank(card.uploader.upName)
                ? card.uploader.upName : "";
    }

    /** 点击决策：card_id>0 → 播放（aid=card_id）；其余（含 null 条目）→ Toast。 */
    public static ClickAction clickAction(Models.AutoPlayCard card) {
        return card != null && card.cardId > 0 ? ClickAction.PLAY
                : ClickAction.TOAST_UNPLAYABLE;
    }

    /** 空态文案键：已登录 no_watch_later_data，未登录 not_login_watch_later。 */
    public static String emptyKey(boolean loggedIn) {
        return loggedIn ? EMPTY_KEY_LOGGED_IN : EMPTY_KEY_LOGGED_OUT;
    }

    /**
     * 请求 access_key：仅 TvAuthStore 有效时取其 access_key（null→""），
     * 否则 ""。Web Cookie（SESSDATA）不等同于 TV access_key——官方
     * to_views 只认 access_key 查询参数，Cookie 由传输层另行携带。
     */
    public static String accessKeyForRequest(boolean tvValid, String tvAccessKey) {
        return tvValid ? (tvAccessKey == null ? "" : tvAccessKey) : "";
    }

    public static boolean isNonBlank(String s) {
        return s != null && !s.trim().isEmpty();
    }
}
