package com.wintersold1er.bilitv;

/**
 * P0⑧ 历史/收藏页——历史入口（GM-034/035）。
 *
 * <p>两级导航与全部交互由 {@link HistFavBase} 承担：左 rail「历史记录/我的收藏」
 * 原位切换、子 tab「全部/连载/影视/视频/课堂」按官方 business 码过滤、历史横向卡片流
 * （官方 rv_cards，卡 pitch 229.5px）、未登录右侧浮层三段式。本类只声明入口模式。
 */
public class HistoryActivity extends HistFavBase {

    @Override
    protected int initialMode() {
        return MODE_HISTORY;
    }
}
