package com.wintersold1er.bilitv;

import com.google.gson.JsonElement;
import com.google.gson.annotations.SerializedName;

import java.util.List;

/**
 * 官方 TV 反馈（不感兴趣 34 / 直播举报 47）响应模型，字段名与官方 JSON 对齐
 * （ibili-spec/decoded smali 取证，2026-12-21）：
 * <ul>
 *   <li>{@link FeedFeedbackData} ← {@code FeedBackRes}
 *       （smali/com/xiaodianshi/tv/yst/api/play/FeedBackRes.smali）：
 *       {@code list} / {@code teenager_mode_entry} / {@code kid_blacklist_entry}；</li>
 *   <li>{@link FeedFeedbackGroup} ← {@code FeedBack}（同文件目录 FeedBack.smali）：
 *       {@code id} / {@code content} / {@code sub_title} / {@code type}；</li>
 *   <li>{@link FeedFeedbackContent} ← {@code Content}
 *       （smali_classes5/.../api/play/Content.smali）：{@code id} / {@code content}；</li>
 *   <li>{@link TeenagerEntry} ← {@code TeenagerEntry}：{@code button_text} /
 *       {@code infos} / {@code jump_schema} / {@code show} / {@code title}；</li>
 *   <li>{@link LiveFeedbackData} ← {@code LiveFeedBackRes}
 *       （smali/.../api/play/LiveFeedBackRes.smali）：
 *       {@code contents}（String 列表）/ {@code sub_title} / {@code title}。</li>
 * </ul>
 * 青少年/儿童黑名单分支（teenager_mode_entry 的 infos、kid_blacklist_entry 全量
 * 字段）本轮只作数据层保留，不复刻青少年模式 UI；kid_blacklist_entry 保留为
 * 原始 {@link JsonElement}，不臆造其全量 schema。
 */
public final class FeedbackModels {

    private FeedbackModels() {
    }

    /** {@code GET /x/tv/feed/feedback/list} 的 data（FeedBackRes）。 */
    public static class FeedFeedbackData {
        /** 原因分组；缺失/为空时为 null（UI 须按空态处理，不得展示假原因）。 */
        public List<FeedFeedbackGroup> list;
        @SerializedName("teenager_mode_entry")
        public TeenagerEntry teenEntry;
        /** 儿童黑名单入口原始 JSON（KidBlacklistEntry 全量字段未建模，见类注释）。 */
        @SerializedName("kid_blacklist_entry")
        public JsonElement kidBlacklistEntry;
    }

    /** 反馈原因分组（FeedBack）：一个分组含多条可选项。 */
    public static class FeedFeedbackGroup {
        /** 提交时作 {@code type_id}（NegativeFeedbackService op3 首参 = FeedBack.getId()）。 */
        public int id;
        /** 分组内选项；null 表示该分组无可选子项。 */
        public List<FeedFeedbackContent> content;
        @SerializedName("sub_title")
        public String subTitle;
        /** 分组标题（官方默认 ""）；缺失时为 null。 */
        public String type = "";
    }

    /** 反馈选项（Content）：提交时 {@code content} 字段 = {@code String.valueOf(id)}。 */
    public static class FeedFeedbackContent {
        public int id;
        public String content;
    }

    /** 青少年模式入口（TeenagerEntry）。 */
    public static class TeenagerEntry {
        @SerializedName("button_text")
        public String buttonText;
        public List<TeenagerInfo> infos;
        @SerializedName("jump_schema")
        public String jumpSchema;
        public boolean show;
        public String title;
    }

    /** TeenagerEntry.infos[]（Info）：{@code icon} / {@code text}。 */
    public static class TeenagerInfo {
        public String icon;
        public String text;
    }

    /** {@code GET /x/tv/live/feedback/list} 的 data（LiveFeedBackRes）。 */
    public static class LiveFeedbackData {
        /** 举报原因原文列表；提交时 {@code reason} = 选中项原文（LiveFeedbackService.onItemClick）。 */
        public List<String> contents;
        @SerializedName("sub_title")
        public String subTitle;
        public String title = "";
    }
}
