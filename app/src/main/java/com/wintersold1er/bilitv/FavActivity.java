package com.wintersold1er.bilitv;

/**
 * P0⑧ 历史/收藏页——收藏入口（GM-034/035）。
 *
 * <p>两级导航与全部交互由 {@link HistFavBase} 承担：收藏夹列表 → 夹内网格
 * （BACK 逐级返回），未登录右侧浮层三段式。官方收藏态左 rail2 为收藏夹列表；
 * 本复刻保留内容区夹列表导航，故收藏态隐藏历史分类子 rail2，不做无功能的伪装筛选。
 * 本类只声明入口模式。
 *
 * <p>注：原 FavActivity 自带的 isAuthError/isRiskError/friendlyApiError 静态助手
 * 已上移至 {@link HistFavBase}（历史/收藏共用）。
 */
public class FavActivity extends HistFavBase {

    @Override
    protected int initialMode() {
        return MODE_FAV;
    }
}
