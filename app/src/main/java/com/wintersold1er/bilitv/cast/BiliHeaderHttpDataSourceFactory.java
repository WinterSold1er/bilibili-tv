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
 * 按 URL 域条件化注入 B 站 UA/Referer/Cookie 的 {@link HttpDataSource.Factory}。
 *
 * <p>背景（PlayerActivity buildPlayer）：B 站 CDN 流必须带浏览器 UA/Referer
 * （无 UA 403），登录后附 Cookie。投屏入口（SetAVTransportURI）推来的 URL
 * 既可能是 B 站 CDN 直链（需要这些头），也可能是任意公网直链（不应带 B 站头，
 * 避免向第三方 CDN 发送错误 Referer/凭据）。
 *
 * <p>实现约束（media3 1.3.1 javap 实证）：{@code DefaultHttpDataSource.Factory}
 * 为 final 不可子类化；{@code HttpDataSource.Factory.createDataSource()} 无
 * DataSpec 参数，DataSpec 经 {@code open(DataSpec)} 才到达数据源——故包装
 * HttpDataSource 本体，在 open 时按 {@link BiliStreamHosts#isBiliHost} 判定
 * 是否对底层源 setRequestProperty 注入 B 站头。底层源始终不带 B 站头创建。
 *
 * <p>域判定逻辑在纯函数 {@link BiliStreamHosts}（JVM 单测覆盖）；本类仅做
 * media3 接线。非 B 站 URL：底层 DefaultHttpDataSource 默认请求属性
 * （无 B 站 UA/Referer/Cookie），超时与既有播放路径一致。
 */
public final class BiliHeaderHttpDataSourceFactory implements HttpDataSource.Factory {

    private final int connectTimeoutMs;
    private final int readTimeoutMs;

    /**
     * 调用方默认请求属性（{@link #setDefaultRequestProperties} 存储）。注意：
     * open 时的域条件注入/清除会覆盖 User-Agent/Referer/Cookie 三项——本工厂
     * 的语义就是「B 站头条件化」，默认属性中这三项以条件逻辑为准。
     */
    private final Map<String, String> defaultRequestProperties = new HashMap<>();

    public BiliHeaderHttpDataSourceFactory(int connectTimeoutMs, int readTimeoutMs) {
        this.connectTimeoutMs = connectTimeoutMs;
        this.readTimeoutMs = readTimeoutMs;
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
        BiliHeaderDataSource ds = new BiliHeaderDataSource(connectTimeoutMs, readTimeoutMs);
        for (Map.Entry<String, String> entry : defaultRequestProperties.entrySet()) {
            ds.delegate.setRequestProperty(entry.getKey(), entry.getValue());
        }
        return ds;
    }

    /** HttpDataSource 委托包装：open 时按目标域条件注入 B 站头。 */
    private static final class BiliHeaderDataSource implements HttpDataSource {

        private final DefaultHttpDataSource delegate;

        BiliHeaderDataSource(int connectTimeoutMs, int readTimeoutMs) {
            // 底层源不带任何 B 站头（默认请求属性 + 超时）
            delegate = new DefaultHttpDataSource.Factory()
                    .setConnectTimeoutMs(connectTimeoutMs)
                    .setReadTimeoutMs(readTimeoutMs)
                    .createDataSource();
        }

        @Override
        public long open(DataSpec dataSpec) throws HttpDataSource.HttpDataSourceException {
            if (dataSpec != null && dataSpec.uri != null
                    && BiliStreamHosts.isBiliHost(dataSpec.uri.toString())) {
                delegate.setRequestProperty("User-Agent", BiliClient.UA);
                delegate.setRequestProperty("Referer", BiliClient.REFERER);
                String cookie = AuthSession.getCookieHeader();
                if (cookie != null && !cookie.isEmpty()) {
                    delegate.setRequestProperty("Cookie", cookie);
                }
            } else {
                // 非 B 站域（或无 DataSpec 上下文）：显式清除 B 站头，防同一
                // 实例先后服务 B 站/非 B 站 URL 时头残留（HLS 播放列表+分段
                // 同源不会触发，防御性兜底）
                delegate.clearRequestProperty("User-Agent");
                delegate.clearRequestProperty("Referer");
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