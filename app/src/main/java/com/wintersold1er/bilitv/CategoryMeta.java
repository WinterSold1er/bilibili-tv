package com.wintersold1er.bilitv;

/**
 * tabstart P1：官方 iBiliTV tab 元数据模型（fix-tabstart GM 复审⑤）。
 *
 * <p>官方 smali 取证（ibili-spec/decoded
 * com/xiaodianshi/tv/yst/api/category/CategoryMeta.smali）：tab 列表由服务端
 * CategoryMeta 下发，字段含 name / type / imageDefault / imageFocused /
 * imageSelected / position / is_show 等。本复刻取验收子集：
 * <b>name / type / image / focusable</b>（+ 页面路由 page/pgcType/targetTab）。</p>
 *
 * <p>type：{@link #TYPE_TEXT} 文字 tab（可聚焦、焦点即选中）；{@link #TYPE_IMAGE}
 * 图片 tab（ScalableImageView iv_title 服务端 banner，官方焦点搜索跳过 →
 * focusable=false）。image/imageFocused 为服务端 banner URL 语义字段；服务端
 * 未接入时用 {@link #imageRes} 本地默认 banner（官方当前态实测默认数据）。</p>
 */
public final class CategoryMeta {

    /** 文字 tab（官方 item_main_title 0x7f0c012f）。 */
    public static final int TYPE_TEXT = 0;
    /** 图片 tab（官方 iv_title ScalableImageView，banner 图，不可聚焦）。 */
    public static final int TYPE_IMAGE = 1;

    /** tab 名称（官方 CategoryMeta.name）。 */
    public final String name;
    /** tab 类型（TYPE_TEXT / TYPE_IMAGE）。 */
    public final int type;
    /** 服务端默认 banner URL（官方 imageDefault）；空 = 用 {@link #imageRes}。 */
    public final String image;
    /** 服务端焦点态 banner URL（官方 imageFocused）；空 = 复用 {@link #image}。 */
    public final String imageFocused;
    /** 本地默认 banner 资源 id（服务端图缺失时的官方当前态默认图）；0 = 灰块占位。 */
    public final int imageRes;
    /** 是否可聚焦：图片 tab 官方焦点搜索跳过 = false；文字 tab = true。 */
    public final boolean focusable;
    /** 内容页类型（MainActivity 页面工厂分发，见 {@link HomeTabs#PAGE_HOME} 等）。 */
    public final int page;
    /** PAGE_PGC 的 seasonType（BiliClient.PGC_SEASON_*）。 */
    public final int pgcType;
    /** TYPE_IMAGE 点击跳转的目标 tab 索引；-1 = 无跳转。 */
    public final int targetTab;
    /**
     * R-05 服务端驱动：图片 tab 宽度资源（官方 CategoryMeta.imageSize←{@code image_size}
     * 映射，见 {@link ServerTabSource#reconcileToOfficial}）；0 = 未指定（按页面类型取
     * img_tab_w_home / img_tab_w_promo，静态 14 tab 行为不变）。
     */
    public final int imageWidthRes;

    public CategoryMeta(String name, int type, String image, String imageFocused,
                        int imageRes, boolean focusable, int page, int pgcType,
                        int targetTab) {
        this(name, type, image, imageFocused, imageRes, focusable, page, pgcType,
                targetTab, 0);
    }

    public CategoryMeta(String name, int type, String image, String imageFocused,
                        int imageRes, boolean focusable, int page, int pgcType,
                        int targetTab, int imageWidthRes) {
        this.name = name;
        this.type = type;
        this.image = image;
        this.imageFocused = imageFocused;
        this.imageRes = imageRes;
        this.focusable = focusable;
        this.page = page;
        this.pgcType = pgcType;
        this.targetTab = targetTab;
        this.imageWidthRes = imageWidthRes;
    }

    /** 文字 tab 便捷构造（可聚焦，无图）。 */
    public static CategoryMeta text(String name, int page, int pgcType) {
        return new CategoryMeta(name, TYPE_TEXT, "", "", 0, true, page, pgcType, -1);
    }

    /** 图片 tab 便捷构造（不可聚焦；imageRes=本地默认 banner）。 */
    public static CategoryMeta image(String name, int imageRes, int page, int targetTab) {
        return new CategoryMeta(name, TYPE_IMAGE, "", "", imageRes, false, page, 0, targetTab);
    }

    /**
     * R-05 服务端驱动图片 tab 构造：banner URL 来自官方 CategoryMeta
     * image/imageSelectedV2/imageFocusV2（{@code image}/{@code image_selected_v2}/
     * {@code image_focus_v2}）；宽度资源由 image_size 映射（imageWidthRes）。
     * 官方图片 tab 焦点搜索跳过 → focusable=false。
     */
    public static CategoryMeta imageServer(String name, String image, String imageFocused,
                                           int imageWidthRes, int page, int pgcType,
                                           int targetTab) {
        return new CategoryMeta(name, TYPE_IMAGE, image, imageFocused, 0, false,
                page, pgcType, targetTab, imageWidthRes);
    }

    public boolean isImage() {
        return type == TYPE_IMAGE;
    }
}