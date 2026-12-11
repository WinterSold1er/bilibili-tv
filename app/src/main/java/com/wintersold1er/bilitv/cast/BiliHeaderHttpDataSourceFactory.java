package com.wintersold1er.bilitv.cast;

import android.net.Uri;

import androidx.media3.datasource.DataSpec;
import androidx.media3.datasource.DefaultHttpDataSource;
import androidx.media3.datasource.HttpDataSource;
import androidx.media3.datasource.TransferListener;

import com.wintersold1er.bilitv.AuthSession;
import com.wintersold1er.bilitv.BiliClient;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 按 URL 域 + 来源信任级条件化注入 B 站 UA/Referer/Cookie 的
 * {@link HttpDataSource.Factory}。
 *
 * <p>背景（PlayerActivity buildPlayer）：B 站 CDN 流必须带浏览器 UA/Referer
 * （无 UA 403），登录后附 Cookie。URL 来源按信任级分两类（fix-pgc-cdn）：
 * <ul>
 *   <li><b>播放链路（trusted）</b>：URL 来自本应用自己的 playurl/liveinfo
 *       响应（可信源）。目标可能是 B 站合作 CDN——非 bilibili.com 系域
 *       （如 edge.mountaintoys.cn，bughunt-3 实测：无头 403、Chrome UA +
 *       Referer https://www.bilibili.com/ 200），同样必须带浏览器头。故
 *       trusted 模式对任意 URL 无条件注入 UA/Referer；Cookie 按隐私最小化
 *       仅 B 站域注入（第三方 CDN 不发凭据）。</li>
 *   <li><b>外部来源（untrusted）</b>：投屏入口（SetAVTransportURI）推来的
 *       URL 既可能是 B 站 CDN 直链（需要这些头），也可能是任意公网直链
 *       （不应带 B 站 UA/Referer/凭据）。维持域条件注入：B 站域注入，
 *       非 B 站域显式清头。</li>
 * </ul>
 * 不为合作 CDN 等具体域名加白名单（域集合随 B 站 CDN 调度变化，脆弱）。
 *
 * <p>实现约束（media3 1.3.1 javap 实证）：{@code DefaultHttpDataSource.Factory}
 * 为 final 不可子类化；{@code HttpDataSource.Factory.createDataSource()} 无
 * DataSpec 参数，DataSpec 经 {@code open(DataSpec)} 才到达数据源——故包装
 * HttpDataSource 本体，在 open 时按 {@link BiliStreamHosts#isBiliHost} +
 * 信任级判定注入头。底层源始终不带 B 站头创建。
 *
 * <p>模式切换时序：{@link #setTrustedPlayback} 由 PlayerActivity 在两种播放
 * 模式入口（startPlaybackFlow=true / startDirectUrlFlow=false）设置，volatile
 * 可见；每个数据源实例在 createDataSource() 时把模式快照为 final 字段——
 * 已创建的旧源模式不随切换变化（ProgressiveMediaSource.createPeriod 等
 * 在装载线程创建数据源，早于其任何 open()），模式切换窗口内旧源的在途
 * 请求不会读到新标志；旧源随模式切换即被释放，无错位请求窗口。
 *
 * <p>纯函数（JVM 单测覆盖）：域判定 {@link BiliStreamHosts}；头/Cookie 注入
 * 判定 {@link #injectsBrowserHeaders} / {@link #injectsCookie}。本类仅做
 * media3 接线。untrusted + 非 B 站 URL：底层 DefaultHttpDataSource 默认
 * 请求属性（无 B 站 UA/Referer/Cookie），超时与既有播放路径一致。
 */
public final class BiliHeaderHttpDataSourceFactory implements HttpDataSource.Factory {

    private final int connectTimeoutMs;
    private final int readTimeoutMs;

    /**
     * 调用方默认请求属性（{@link #setDefaultRequestProperties} 存储）。注意：
     * open 时的条件注入/清除会覆盖 User-Agent/Referer/Cookie 三项——本工厂
     * 的语义就是「B 站头条件化」，默认属性中这三项以条件逻辑为准。
     */
    private final Map<String, String> defaultRequestProperties = new HashMap<>();

    /**
     * 来源信任级（volatile：UI 线程在播放模式入口写，createDataSource 在
     * 装载线程读快照）。true=播放链路（本应用 playurl 响应，无条件注入
     * UA/Referer）；false=外部来源（投屏直链，域条件注入、非 B 站域清头）。
     */
    private volatile boolean trustedPlayback;

    public BiliHeaderHttpDataSourceFactory(int connectTimeoutMs, int readTimeoutMs,
            boolean trustedPlayback) {
        this.connectTimeoutMs = connectTimeoutMs;
        this.readTimeoutMs = readTimeoutMs;
        this.trustedPlayback = trustedPlayback;
    }

    /**
     * 设置来源信任级（PlayerActivity 两种播放模式入口调用；竞态时序说明见
     * 类注释「模式切换时序」）。
     */
    public void setTrustedPlayback(boolean trustedPlayback) {
        this.trustedPlayback = trustedPlayback;
    }

    @Override
    public HttpDataSource.Factory setDefaultRequestProperties(Map<String, String> defaultRequestProperties) {
        this.defaultRequestProperties.clear();
        if (defaultRequestProperties != null) {
            this.defaultRequestProperties.putAll(defaultRequestProperties);
        }
        return this;
    }

    @Override
    public HttpDataSource createDataSource() {
        // 模式快照进实例：源生命周期内模式恒定（见类注释「模式切换时序」）
        BiliHeaderDataSource ds = new BiliHeaderDataSource(connectTimeoutMs, readTimeoutMs,
                trustedPlayback);
        for (Map.Entry<String, String> entry : defaultRequestProperties.entrySet()) {
            ds.delegate.setRequestProperty(entry.getKey(), entry.getValue());
        }
        return ds;
    }

    /**
     * 纯函数：该 URL 是否应注入浏览器头（UA/Referer）。
     *
     * <p>trusted 播放源恒 true——播放链路 URL 来自本应用自己的 playurl 响应
     * （可信源），B 站 CDN 与合作 CDN（非 B 站域）都要求浏览器头，无头 403
     * （bughunt-3 根因）。外部来源仅 B 站域 true（避免向第三方 CDN 发送
     * 错误 Referer）。url 为 null（无 DataSpec 上下文）按非 B 站域处理：
     * trusted 仍注入（播放链路语义），untrusted 清头（现行为）。
     */
    static boolean injectsBrowserHeaders(String url, boolean trustedPlayback) {
        return trustedPlayback || BiliStreamHosts.isBiliHost(url);
    }

    /**
     * 纯函数：该 URL 是否应注入 Cookie。隐私最小化——仅 B 站域注入（两种
     * 信任级同口径）：第三方 CDN（含合作 CDN）绝不注入，避免登录凭据发往
     * 非 B 站主机。
     */
    static boolean injectsCookie(String url) {
        return BiliStreamHosts.isBiliHost(url);
    }

    /** HttpDataSource 委托包装：open 时按目标域 + 信任级条件注入 B 站头。 */
    private static final class BiliHeaderDataSource implements HttpDataSource {

        private final DefaultHttpDataSource delegate;

        /** createDataSource 时的信任级快照（见工厂类注释「模式切换时序」）。 */
        private final boolean trustedPlayback;

        BiliHeaderDataSource(int connectTimeoutMs, int readTimeoutMs, boolean trustedPlayback) {
            // 底层源不带任何 B 站头（默认请求属性 + 超时）
            delegate = new DefaultHttpDataSource.Factory()
                    .setConnectTimeoutMs(connectTimeoutMs)
                    .setReadTimeoutMs(readTimeoutMs)
                    .createDataSource();
            this.trustedPlayback = trustedPlayback;
        }

        @Override
        public long open(DataSpec dataSpec) throws HttpDataSource.HttpDataSourceException {
            String url = dataSpec != null && dataSpec.uri != null
                    ? dataSpec.uri.toString() : null;
            if (injectsBrowserHeaders(url, trustedPlayback)) {
                delegate.setRequestProperty("User-Agent", BiliClient.UA);
                delegate.setRequestProperty("Referer", BiliClient.REFERER);
            } else {
                // 外部来源 + 非 B 站域：显式清除 B 站头，防同一实例先后服务
                // B 站/非 B 站 URL 时头残留（HLS 播放列表+分段同源不会触发，
                // 防御性兜底）
                delegate.clearRequestProperty("User-Agent");
                delegate.clearRequestProperty("Referer");
            }
            if (injectsCookie(url)) {
                String cookie = AuthSession.getCookieHeader();
                if (cookie != null && !cookie.isEmpty()) {
                    delegate.setRequestProperty("Cookie", cookie);
                }
            } else {
                // 非 B 站域（或无 URL 上下文）：不发凭据，并清残留头
                delegate.clearRequestProperty("Cookie");
            }
            return delegate.open(dataSpec);
        }

        @Override
        public void close() throws HttpDataSource.HttpDataSourceException {
            delegate.close();
        }

        @Override
        public int read(byte[] buffer, int offset, int readLength)
                throws HttpDataSource.HttpDataSourceException {
            return delegate.read(buffer, offset, readLength);
        }

        @Override
        public void setRequestProperty(String name, String value) {
            delegate.setRequestProperty(name, value);
        }

        @Override
        public void clearRequestProperty(String name) {
            delegate.clearRequestProperty(name);
        }

        @Override
        public void clearAllRequestProperties() {
            delegate.clearAllRequestProperties();
        }

        @Override
        public int getResponseCode() {
            return delegate.getResponseCode();
        }

        @Override
        public Map<String, List<String>> getResponseHeaders() {
            return delegate.getResponseHeaders();
        }

        @Override
        public void addTransferListener(TransferListener transferListener) {
            delegate.addTransferListener(transferListener);
        }

        @Override
        public Uri getUri() {
            return delegate.getUri();
        }
    }
}