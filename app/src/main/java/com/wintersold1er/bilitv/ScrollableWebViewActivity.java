package com.wintersold1er.bilitv;

import android.content.Context;
import android.content.Intent;

/**
 * 可滚动 H5 宿主（官方 {@code ScrollableWebViewActivity}，路由
 * {@code /web_v2_scrollable}；{@code /web_v2} → {@link WebViewActivity}）。
 *
 * <p>与 WebViewActivity 共享加载/BACK/错误态实现，仅入口语义不同：
 * 官方 {@code ScrollableWebViewActivity$a.a(ctx, url)} 只 put {@code url} +
 * {@code autoFocus=true}（不转发 Fragment 键，Activity {@code L()==true}），
 * 故 {@link #open(Context, String)} 固定 autoFocus=true。permission_info
 * （code 7）走本类，proj_guide（code 15）走 {@link WebViewActivity}。</p>
 */
public class ScrollableWebViewActivity extends WebViewActivity {

    /** 官方 a.a 等价启动器：只带 url + autoFocus=true。 */
    public static void open(Context context, String url) {
        Intent intent = new Intent(context, ScrollableWebViewActivity.class);
        intent.putExtra(H5Url.EXTRA_URL, url);
        intent.putExtra(H5Url.EXTRA_AUTO_FOCUS, true);
        context.startActivity(intent);
    }
}
