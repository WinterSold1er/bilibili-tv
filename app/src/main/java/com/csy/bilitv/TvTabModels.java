package com.csy.bilitv;

import com.google.gson.annotations.SerializedName;

import java.util.List;

/**
 * R-05 服务端驱动 Tab/CategoryMeta + 气泡 TopBar：官方 iBiliTV 接口响应模型。
 *
 * <p>勘察证据（/home/csy/Downloads/tv-bili/tvapi-recon/API.md + samples/*.json，
 * 2026-12-08 匿名实测）：官方 smali 模型
 * com/xiaodianshi/tv/yst/api/category/CategoryMeta 的 fastjson @JSONField 映射为
 * imageDefault←{@code image}、imageSelected←{@code image_selected_v2}、
 * imageFocused←{@code image_focus_v2}、imageType←{@code image_size}
 * （decoded CategoryMeta.smali 注解取证）。</p>
 *
 * <p>本文件只承载两接口的 data 载荷（Envelope 壳复用 Models.Envelope）：
 * <ul>
 *   <li>{@code GET /x/tv/region/list} → {@code Models.Envelope<List<RegionTab>>}
 *       （tab 配置，data[] = CategoryMeta，含图片 tab 字段；匿名可用）；</li>
 *   <li>{@code GET /x/tv/topbar/combine} → {@link Models.Envelope}<{@link TopBarData}>
 *       （TopBar/气泡：items 搜索 101/个人中心 103/营销位 4/红点/lottie/bubble 提示；
 *       匿名可用，guest/transfer_bubble 需登录 -101）。</li>
 * </ul>
 * 字段命名 snake_case 用 @SerializedName 显式映射（Gson 默认实例无命名策略）。</p>
 */
public final class TvTabModels {

    private TvTabModels() {
    }

    /**
     * 官方 CategoryMeta 验收子集（tab 元数据）。
     * type：1=内容分区、15=会员（图片 tab，image 有值）。
     */
    public static class RegionTab {
        public int id;
        public String name;
        /** 官方 CategoryMeta.type：1 内容 / 15 会员。 */
        public int type;
        /** 图片 tab 默认图（@JSONField name=image；普通 tab 为空串）。 */
        public String image;
        /** 选中图 v2（官方 imageSelected）。 */
        @SerializedName("image_selected_v2")
        public String imageSelectedV2;
        /** 焦点图 v2（官方 imageFocused；App 实际用此字段）。 */
        @SerializedName("image_focus_v2")
        public String imageFocusV2;
        /** 图片规格（官方 imageType）：1/3；复刻映射 tab 宽（见 ServerTabSource）。 */
        @SerializedName("image_size")
        public int imageSize;
        /** 关联分区 tid（1 番剧/3 纪录片/5 电视剧/4 国创/2 电影…）。 */
        @SerializedName("index_tid")
        public int indexTid;
        public int indexType;
        public int styleId;
        @SerializedName("custom_style_id")
        public int customStyleId;
        @SerializedName("feed_id")
        public int feedId;
        /** 1=锁定（儿童锁）；本复刻不锁定，仅记录。 */
        public int locked;
        public int rank;
        @SerializedName("region_tid")
        public int regionTid;
        /** 1=PGC 分区、2=普通分区。 */
        @SerializedName("region_type")
        public int regionType;
    }

    /** /x/tv/topbar/combine 的 data 载荷（TopBarData 复刻验收子集）。 */
    public static class TopBarData {
        /** TopBar 项列表（搜索/个人中心/营销位/占位…）。 */
        public List<TopBarItem> items;
        /** 气泡提示（text/duration/frequency；样例响应中可缺省）。 */
        public TopBarBubble bubble;
        /** EventModel 埋点/跳转（本复刻不消费）。 */
        public TopBarEvent event;
    }

    /** TopBar 单项（官方 TopBarItem 验收子集）。 */
    public static class TopBarItem {
        public String name;
        /** 101=搜索、103=个人中心、4=营销位（yst://uri）、104=占位。 */
        public int type;
        @SerializedName("sub_type")
        public int subType;
        /** 营销位跳转 yst:// URI；其余项通常空。 */
        public String uri;
        /** 图标 URL（搜索/个人中心/营销位 logo）。 */
        public String icon;
        @SerializedName("icon_focus")
        public String iconFocus;
        @SerializedName("icon_type")
        public int iconType;
        /** 红点：>0 显示。 */
        @SerializedName("red_dot")
        public int redDot;
        @SerializedName("lottie_url")
        public String lottieUrl;
        /** 搜索热词（搜索项文案兜底）。 */
        public String searchExtWord;
        public Integer expand;
        public Integer countdown;
    }

    /** 气泡提示（官方 TopBarData.bubble：duration/frequency/text/uniqueId）。 */
    public static class TopBarBubble {
        public String text;
        /** 展示时长（秒；官方弹窗语义）。 */
        public int duration;
        /** 展示频率：0=不展示；1=每日一次；>1=每次加载。 */
        public int frequency;
        @SerializedName("uniqueId")
        public String uniqueId;
    }

    /** TopBar 埋点事件（不消费，仅保结构完整）。 */
    public static class TopBarEvent {
        public Object params;
    }
}