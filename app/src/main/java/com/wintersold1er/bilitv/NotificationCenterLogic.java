package com.wintersold1er.bilitv;

import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonSyntaxException;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 通知中心（个人中心 Mine grid code 14，官方 {@code NotificationCenterActivity}）
 * 纯逻辑：Tab → type 映射、分页游标、响应解析、jump_url 判定、已读本地状态。
 * 零 Android 依赖（仅 Gson + {@link Models} + {@link H5Url}），JVM 可测。
 *
 * <p>官方对齐（ibili-spec decoded，reviewer-31 调研 + 本轮 smali 复核）：</p>
 * <ul>
 *   <li>Tab：系统通知 type=1（{@code SystemNotificationFragment}）/
 *       预约提醒 type=2（{@code AppointmentNotificationFragment}），
 *       文案逐字取自 {@code NotificationCenterActivity.smali}；</li>
 *   <li>{@code GET /x/tv/message/list} 参数
 *       {@code access_key} / {@code cursor_id}（int）/ {@code type}（int），
 *       首屏 {@code cursor_id=0}；下一页取响应 {@code cursor.cursor_id}。
 *       首屏空列表 → 空态；后续页空列表 → 无更多（官方
 *       {@code SystemNotificationFragment.G1} 的 {@code g} 标志）；</li>
 *   <li>响应 {@code NotificationsResponse}：列表键 {@code "list"}、
 *       {@code has_read_all}（int，1 才启用全部已读）、{@code cursor}；</li>
 *   <li>点击条目：{@code jump_url} 为空/空白 → return；非空先
 *       {@code submitReadIt(id)} 再 {@code RouteHelper.handStrUrl(jump_url)}。
 *       本应用无深链路由宿主，https 合法才经 {@link WebViewActivity} 打开，
 *       其余安全 no-op；</li>
 *   <li>无 access_key 时官方仍以 {@code ""} 调用（Fragment smali:6-8）。</li>
 * </ul>
 */
public final class NotificationCenterLogic {

    private NotificationCenterLogic() {
    }

    /** 系统通知 Tab 的 type（官方 SystemNotificationFragment 恒用 1）。 */
    public static final int TYPE_SYSTEM = 1;
    /** 预约提醒 Tab 的 type（官方 AppointmentNotificationFragment 恒用 2）。 */
    public static final int TYPE_APPOINTMENT = 2;
    /** 首屏请求游标（官方 Fragment 字段 d 初值 0）。 */
    public static final int INITIAL_CURSOR_ID = 0;
    /** Tab 数量（系统通知 + 预约提醒）。 */
    public static final int TAB_COUNT = 2;

    /** Tab 下标 → type；越界返回 -1。 */
    public static int tabTypeForIndex(int index) {
        if (index == 0) {
            return TYPE_SYSTEM;
        }
        if (index == 1) {
            return TYPE_APPOINTMENT;
        }
        return -1;
    }

    /** type → Tab 下标；未知 type 返回 -1。 */
    public static int tabIndexForType(int type) {
        if (type == TYPE_SYSTEM) {
            return 0;
        }
        if (type == TYPE_APPOINTMENT) {
            return 1;
        }
        return -1;
    }

    /** 是否为已知通知 type（1 / 2）。 */
    public static boolean isValidType(int type) {
        return tabIndexForType(type) >= 0;
    }

    /** access_key 归一：null → ""（官方无登录时仍以空 access_key 调用）。 */
    public static String accessKeyOrEmpty(String accessKey) {
        return accessKey == null ? "" : accessKey;
    }

    private static final Gson GSON = new Gson();

    /**
     * 解析 {@code /x/tv/message/list} 响应文本（Envelope 包裹 {@code data}，
     * 兼容裸 data 对象）。null / 空白 / 非 JSON / 非对象 / {@code code!=0} /
     * {@code data} 缺失或非对象 → null（调用方走错误/重试，不抛异常）。
     */
    public static Models.NotificationsResponse parseNotificationsResponse(String json) {
        if (json == null || json.trim().isEmpty()) {
            return null;
        }
        final JsonElement rootElement;
        try {
            rootElement = JsonParser.parseString(json);
        } catch (JsonSyntaxException e) {
            return null;
        }
        if (!rootElement.isJsonObject()) {
            return null;
        }
        JsonObject root = rootElement.getAsJsonObject();
        JsonElement code = root.get("code");
        // code 仅数字形态参与比较：布尔 / 字符串 / 数组 / 对象等非数字 code
        // 一律视为非法信封返回 null（直接取数值对 true/"abc" 会抛
        // IllegalStateException / NumberFormatException，违反不抛异常契约）。
        if (code != null) {
            if (!code.isJsonPrimitive() || !code.getAsJsonPrimitive().isNumber()) {
                return null;
            }
            try {
                // 必须先判整数再判零：Gson LazyNumber.intValue() 对分数会
                // 截断（0.5 / -0.5 -> 0），直接 getAsInt() 会把非整数 code
                // 误当合法 code==0。用 BigDecimal 判定：stripTrailingZeros
                // 后 scale <= 0 即整数形态（0.0 / 1e0 / 1E+2 均合法形态），
                // 再要求 compareTo(ZERO) == 0（非零整数如 1 / 1e0 亦拒绝）。
                BigDecimal codeValue = code.getAsJsonPrimitive().getAsBigDecimal();
                if (codeValue.stripTrailingZeros().scale() > 0
                        || codeValue.compareTo(BigDecimal.ZERO) != 0) {
                    return null;
                }
            } catch (RuntimeException e) {
                // 超大 / 无法解析为 BigDecimal 的数字 code：按非法信封处理，
                // 不外抛（保持本方法不抛异常契约）。
                return null;
            }
        }
        JsonElement data = root.get("data");
        if (data == null) {
            // 裸 data 对象形态：含 list/cursor/has_read_all 键即按 data 解析。
            if (!root.has("list") && !root.has("cursor") && !root.has("has_read_all")) {
                return null;
            }
            data = root;
        }
        if (!data.isJsonObject()) {
            return null;
        }
        try {
            Models.NotificationsResponse parsed = GSON.fromJson(
                    data, Models.NotificationsResponse.class);
            return parsed;
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** 响应列表的安全视图：null 响应 / null 列表 → 空列表（不抛 NPE）。 */
    public static List<Models.Notification> safeList(Models.NotificationsResponse response) {
        if (response == null || response.notifications == null) {
            return Collections.emptyList();
        }
        return response.notifications;
    }

    /** 是否首屏请求（cursor_id==0）。 */
    public static boolean isFirstPage(int requestedCursorId) {
        return requestedCursorId == INITIAL_CURSOR_ID;
    }

    /** 下一页游标：无 cursor 或负游标 → 0（官方 d 取 cursorId 缺省 0；
     *  负游标无合法下一页语义，钳制为首屏游标防以负值发起请求）。 */
    public static int nextCursorId(Models.NotificationsResponse response) {
        if (response == null || response.cursor == null) {
            return INITIAL_CURSOR_ID;
        }
        return response.cursor.cursorId < INITIAL_CURSOR_ID
                ? INITIAL_CURSOR_ID : response.cursor.cursorId;
    }

    /**
     * 是否还有下一页：列表非空且 cursor 存在、cursor_id 严格大于 0（首屏
     * 游标）且与本次请求不同（防服务端回相同游标导致无限翻页；负游标无
     * 合法下一页语义，同样判无更多）。后续页空列表 → 无更多。
     */
    public static boolean hasMore(Models.NotificationsResponse response,
                                  int requestedCursorId) {
        if (response == null || response.cursor == null) {
            return false;
        }
        if (safeList(response).isEmpty()) {
            return false;
        }
        int next = response.cursor.cursorId;
        return next > INITIAL_CURSOR_ID && next != requestedCursorId;
    }

    /** 首屏且列表为空 → 显示空态（官方 G1 首屏空 → 空态视图）。 */
    public static boolean shouldShowEmpty(boolean firstPage, int itemCount) {
        return firstPage && itemCount == 0;
    }

    /** 是否已读（官方 has_read==1）。 */
    public static boolean isRead(Models.Notification notification) {
        return notification != null && notification.hasRead == 1;
    }

    /**
     * 本地标记已读：把列表中首个 id 匹配的条目置 has_read=1（点击后官方
     * submitReadIt 与 UI 刷新同源）。返回是否命中；列表 / 条目为 null 安全。
     */
    public static boolean markReadLocally(List<Models.Notification> items, int id) {
        if (items == null) {
            return false;
        }
        for (Models.Notification item : items) {
            if (item != null && item.id == id) {
                item.hasRead = 1;
                return true;
            }
        }
        return false;
    }

    /** 全部已读：把列表全部条目置 has_read=1，返回实际改动条数。 */
    public static int markAllReadLocally(List<Models.Notification> items) {
        if (items == null) {
            return 0;
        }
        int changed = 0;
        for (Models.Notification item : items) {
            if (item != null && item.hasRead != 1) {
                item.hasRead = 1;
                changed++;
            }
        }
        return changed;
    }

    /**
     * 是否处理点击跳转：jump_url 非空且非空白（官方 isBlank → return，
     * 此时不调 submitReadIt 也不跳转）。
     */
    public static boolean shouldHandleJump(String jumpUrl) {
        return jumpUrl != null && !jumpUrl.trim().isEmpty();
    }

    /**
     * 可打开的跳转 URL：须先过 {@link #shouldHandleJump} 再过
     * {@link H5Url#isAllowedUrl}（仅 https + host 非空）。返回修剪后的 URL；
     * 空/空白/非 https/无宿主 scheme → null（调用方安全 no-op，不伪造路由）。
     */
    public static String resolveJumpUrl(String jumpUrl) {
        if (!shouldHandleJump(jumpUrl)) {
            return null;
        }
        String trimmed = jumpUrl.trim();
        return H5Url.isAllowedUrl(trimmed) ? trimmed : null;
    }

    /**
     * 单 Tab 独立状态：列表 / 下一页游标 / 加载与已载标志 / has_read_all。
     * 每个 Tab 各持一份，切换 Tab 不互相污染（官方两 Fragment 各自字段 d/g）。
     */
    public static final class TabState {
        public final int type;
        public final List<Models.Notification> items = new ArrayList<>();
        /** 下一页请求用游标，初值 0（首屏）。 */
        public int cursorId = INITIAL_CURSOR_ID;
        /** 本 Tab 是否正在加载（防重复请求）。 */
        public boolean loading;
        /** 是否还有下一页（首屏未加载前为 true，加载后按响应判定）。 */
        public boolean hasMore = true;
        /** 是否已成功加载过一次（区分「未加载」与「空列表」）。 */
        public boolean loaded;
        /** 最近响应 has_read_all（1=可全部已读，官方 G1/N1 门控）。 */
        public int hasReadAll;

        public TabState(int type) {
            this.type = type;
        }

        public boolean isEmpty() {
            return items.isEmpty();
        }

        /** 首屏 / 刷新：清空后写入；后续页：追加。返回是否写入了数据。 */
        public boolean applyPage(Models.NotificationsResponse response,
                                 int requestedCursorId) {
            if (response == null) {
                return false;
            }
            if (isFirstPage(requestedCursorId)) {
                items.clear();
            }
            items.addAll(safeList(response));
            cursorId = nextCursorId(response);
            hasMore = hasMore(response, requestedCursorId);
            loaded = true;
            hasReadAll = response.hasReadAll;
            return true;
        }

        public void reset() {
            items.clear();
            cursorId = INITIAL_CURSOR_ID;
            loading = false;
            hasMore = true;
            loaded = false;
            hasReadAll = 0;
        }
    }
}
