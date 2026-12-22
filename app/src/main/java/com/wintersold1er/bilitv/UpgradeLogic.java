package com.wintersold1er.bilitv;

import com.google.gson.Gson;
import com.google.gson.JsonSyntaxException;
import com.google.gson.reflect.TypeToken;

import java.io.UnsupportedEncodingException;
import java.lang.reflect.Type;
import java.net.URI;
import java.net.URLEncoder;

/**
 * 版本升级（code 1，官方 {@code /x/tv/upgradeV2} + UpgradeActivity）纯逻辑，
 * 零 Android 依赖、JVM 可测。MineActivity / UpgradeActivity 只做视图与调度，
 * 参数构建、响应解析、状态机、副文案与下载校验一律走本类。
 *
 * <p>取证（reviewer-47 / decoded）：请求 {@code BiliApiApiService} {@code @GET
 * /x/tv/upgradeV2}，{@code b.l} 取值 {@code mobi_app=BiliConfig.getMobiApp()
 * (=android_tv_yst)}、{@code model=Build.MODEL}、{@code sdkint}、
 * {@code channel=ChannelHelper.getChannel()}（assets channel 去后缀，兜底 APK；
 * 本 app 简化为既有 {@link PassportCrypto#CHANNEL}="master" 并在此注明）、
 * {@code seed=50}（0x32 固定）、{@code sysver=Build.VERSION.RELEASE}、
 * {@code brand=Build.BRAND}、{@code fawkes_app_key=Apps.getFawkesAppKey()}。
 * <b>未证实点</b>：{@code fawkes_app_key} 字面值/是否必填无任何来源——本类
 * <b>不臆造</b>，不发送该参数（见 {@link #buildUpgradeV2Query}）。无
 * access_key / 签名 / 特殊头证据。</p>
 *
 * <p>延后（不做，登记于 {@link UpgradeActivity}）：品牌旁路 {@code b.s()}
 * （kukai/konka/TCL 市场）、自动检查 {@code a.d}、patch/is_force 自动升级
 * 语义、{@code is_upgrade==2} 特殊语义（本实现按 {@code !=1} 统一开弹窗）。</p>
 *
 * <p><b>有意简化（reviewer-49 缺陷 6，选 (b)，非官方行为）</b>：官方
 * {@code a$d} 中 {@code isUpgrade==1} 时<b>不弹窗</b>，直接经 util/d 后台
 * 下载（已下载直装，见 a$d:152-186 的 {@code b.q} 路径），仅 {@code !=1}
 * 才经 {@code b.r} 打开 UpgradeActivity。本实现<b>保留「弹窗内下载」</b>的
 * 简化：{@code isUpgrade==1} 与 {@code !=1} 均 {@link UpgradeAction#OPEN_DIALOG}
 * ，下载在弹窗内由 ensure 触发、完成后安装。原因：MineActivity 无后台
 * 下载任务持有者与跨 Activity 的下载状态/完成回调，复刻 a$d 的后台下载
 * 路径需新增任务托管层，超出本次 code 1 范围；弹窗内下载已覆盖
 * 已下载直装与 MD5 校验。测试断言此<b>新语义</b>，不得表述为官方行为。</p>
 */
public final class UpgradeLogic {

    private UpgradeLogic() {
    }

    public static final String UPGRADE_V2_PATH = "/x/tv/upgradeV2";
    public static final String UPGRADE_V2_BASE = "https://api.bilibili.com";
    public static final String DEFAULT_MOBI_APP = "android_tv_yst";
    public static final String DEFAULT_CHANNEL = "master";
    /** 官方 seed 固定 0x32。 */
    public static final int SEED = 50;

    // 官方 strings.xml / Toast 字面量（decoded 核实）。
    public static final String PROMPT_NEED_UPGRADE = "有新版本";
    public static final String PROMPT_NEWEST = "已是最新版本";
    public static final String TOAST_CHECKING = "检查中";
    public static final String TOAST_ALREADY_LATEST = "已经是最新版本";
    public static final String TOAST_PREPARE_DOWNLOAD = "准备下载";
    public static final String TOAST_DOWNLOADING = "正在下载";
    public static final String TOAST_MD5_FAILED = "md5校验失败";
    public static final String TOAST_DOWNLOAD_FAILED = "下载失败";
    /** 官方 util/d Content-Type 不符时抛 d$b("下载文件类型异常")。 */
    public static final String TOAST_CONTENT_TYPE_ERROR = "下载文件类型异常";
    public static final String TOAST_ERROR = "出错啦！请稍后再试吧～";
    public static final String ENSURE_UPDATE = "前往更新";
    public static final String ENSURE_KNOWN = "知道啦～";

    /** 官方 color_e9653a（#e9653a，SettingAdapter onBind code 1）。 */
    public static final int COLOR_NEED_UPGRADE = 0xFFE9653A;
    /** 官方 grey_40（#66eeeeee，alpha 0x66）。 */
    public static final int COLOR_NEWEST = 0x66EEEEEE;

    /** 点击检查后的状态机结果：null/错误→最新 Toast；isChannel→无动作；其余开弹窗。 */
    public enum UpgradeAction {
        /** 响应 null / 错误：Toast「已经是最新版本」。 */
        LATEST_TOAST,
        /** {@code isChannel==true}：官方仅 listener(true)，不做任何事。 */
        IGNORE,
        /** 打开 UpgradeActivity——有意简化（见类注释）：isUpgrade==1 与
         *  !=1（含 0）均开弹窗，官方 a$d 对 isUpgrade==1 不弹窗直接后台下载。 */
        OPEN_DIALOG
    }

    // ------------------------------------------------------------ 请求构建

    /** URLEncoder UTF-8；异常时原样返回（UTF-8 恒可用，兜底不抛）。 */
    static String enc(String s) {
        if (s == null) {
            return "";
        }
        try {
            return URLEncoder.encode(s, "UTF-8");
        } catch (UnsupportedEncodingException e) {
            return s;
        }
    }

    /**
     * upgradeV2 查询串，参数顺序与官方 {@code b.l} 一致：
     * {@code mobi_app, model, sdkint, channel, seed, sysver, brand}。
     * 缺省策略：{@code mobiApp} 空 → {@link #DEFAULT_MOBI_APP}；
     * {@code channel} 空 → {@link #DEFAULT_CHANNEL}；{@code model/sysver/brand}
     * 空 → 发空串（官方恒传 Build 值，不省略）。<b>不发送
     * {@code fawkes_app_key}</b>：字面值未证实，臆造会污染签名/渠道校验。
     */
    public static String buildUpgradeV2Query(String mobiApp, String model, int sdkInt,
                                             String channel, String sysver, String brand) {
        return "mobi_app=" + enc(isBlank(mobiApp) ? DEFAULT_MOBI_APP : mobiApp)
                + "&model=" + enc(model)
                + "&sdkint=" + sdkInt
                + "&channel=" + enc(isBlank(channel) ? DEFAULT_CHANNEL : channel)
                + "&seed=" + SEED
                + "&sysver=" + enc(sysver)
                + "&brand=" + enc(brand);
    }

    /** 完整 upgradeV2 URL（无 access_key、无签名）。 */
    public static String buildUpgradeV2Url(String mobiApp, String model, int sdkInt,
                                           String channel, String sysver, String brand) {
        return UPGRADE_V2_BASE + UPGRADE_V2_PATH + "?"
                + buildUpgradeV2Query(mobiApp, model, sdkInt, channel, sysver, brand);
    }

    private static boolean isBlank(String s) {
        return s == null || s.trim().isEmpty();
    }

    // ------------------------------------------------------------ 响应解析

    /**
     * 解析 upgradeV2 响应信封（{@code GeneralResponse<BiliUpgradeInfoV2>}）：
     * 空/null、畸形 JSON、{@code code!=0}、{@code data} 缺失/为 null → 返回
     * {@code null}，<b>不抛异常</b>（调用方按「已经是最新版本」处理）。
     */
    public static Models.BiliUpgradeInfoV2 parseUpgradeInfo(String json) {
        if (json == null || json.trim().isEmpty()) {
            return null;
        }
        try {
            Type type = new TypeToken<Models.Envelope<Models.BiliUpgradeInfoV2>>() {
            }.getType();
            Models.Envelope<Models.BiliUpgradeInfoV2> env =
                    new Gson().fromJson(json, type);
            if (env == null || env.code != 0 || env.data == null) {
                return null;
            }
            return env.data;
        } catch (JsonSyntaxException | IllegalStateException e) {
            return null;
        }
    }

    // ------------------------------------------------------------ 状态机

    /** 响应 → 动作：null→最新 Toast；isChannel→忽略；其余（isUpgrade 1 或 ≠1）
     *  开弹窗——有意简化（见类注释），非官方 a$d 的 isUpgrade==1 后台下载路径。 */
    public static UpgradeAction decide(Models.BiliUpgradeInfoV2 info) {
        if (info == null) {
            return UpgradeAction.LATEST_TOAST;
        }
        if (info.isChannel) {
            return UpgradeAction.IGNORE;
        }
        return UpgradeAction.OPEN_DIALOG;
    }

    /** 是否应打开 UpgradeActivity（isChannel 除外，null 不开）。 */
    public static boolean shouldOpenDialog(Models.BiliUpgradeInfoV2 info) {
        return decide(info) == UpgradeAction.OPEN_DIALOG;
    }

    // ------------------------------------------------------------ 副文案（Mine 行）

    /**
     * code 1 副文案：{@code hasUpdate && channel != "tcl"} →「有新版本」，
     * 否则「已是最新版本」。官方 tcl 分支依赖 SP
     * {@code upgrade/tcl_upgrade} 远程开关，app 无该来源 → 简化为 tcl 恒「已是
     * 最新版本」（注明，不臆造开关）。
     */
    public static String promptText(boolean hasUpdate, String channel) {
        if (hasUpdate && !"tcl".equalsIgnoreCase(channel == null ? "" : channel.trim())) {
            return PROMPT_NEED_UPGRADE;
        }
        return PROMPT_NEWEST;
    }

    public static String promptText(Models.PersonalCenterData.VersionBean version, String channel) {
        return promptText(version != null && version.hasUpdate, channel);
    }

    public static int promptColor(boolean hasUpdate) {
        return hasUpdate ? COLOR_NEED_UPGRADE : COLOR_NEWEST;
    }

    public static boolean promptBold(boolean hasUpdate) {
        return hasUpdate;
    }

    /** 由已渲染副文案反推是否为「有新版本」态（Holder 绑定颜色/加粗用）。 */
    public static boolean isNeedUpgradePrompt(String prompt) {
        return PROMPT_NEED_UPGRADE.equals(prompt);
    }

    public static int promptColorForText(String prompt) {
        return isNeedUpgradePrompt(prompt) ? COLOR_NEED_UPGRADE : COLOR_NEWEST;
    }

    public static boolean promptBoldForText(String prompt) {
        return isNeedUpgradePrompt(prompt);
    }

    // ------------------------------------------------------------ 弹窗判定

    /** ensure 文案：{@code isUpgrade==0} →「知道啦～」，否则「前往更新」。 */
    public static String ensureLabel(Models.BiliUpgradeInfoV2 info) {
        return info != null && info.isUpgrade == 0 ? ENSURE_KNOWN : ENSURE_UPDATE;
    }

    /** cancel 是否隐藏：{@code isForce==1 || isUpgrade==0}。 */
    public static boolean isCancelHidden(Models.BiliUpgradeInfoV2 info) {
        return info != null && (info.isForce == 1 || info.isUpgrade == 0);
    }

    // ------------------------------------------------------------ 下载校验

    /** 下载文件合法：info 非空、size&gt;0、实际大小==info.size 且 MD5（大小写不敏感）==info.hash。 */
    public static boolean isDownloadValid(long downloadedSize, String actualMd5,
                                          Models.BiliUpgradeInfoV2 info) {
        if (info == null || info.size <= 0 || downloadedSize != info.size
                || isBlank(info.hash) || actualMd5 == null) {
            return false;
        }
        return actualMd5.equalsIgnoreCase(info.hash.trim());
    }

    /** 升级包 URL 校验：仅 https 且 host 非空（拒空/http/javascript: 等）。 */
    public static boolean isUpgradeUrl(String url) {
        if (isBlank(url)) {
            return false;
        }
        try {
            URI uri = new URI(url.trim());
            return "https".equalsIgnoreCase(uri.getScheme())
                    && uri.getHost() != null && !uri.getHost().isEmpty();
        } catch (Exception e) {
            return false;
        }
    }

    /** 官方 util/d:954-963：仅允许这两个 Content-Type（忽略 "; charset=..."
     *  等参数段与大小写）；其余（含 null/空）视为类型异常。MD5 校验仍保留
     *  为兜底，Content-Type 校验在读流前先行拦截。 */
    public static boolean isAllowedContentType(String contentType) {
        if (isBlank(contentType)) {
            return false;
        }
        String mime = contentType.split(";", 2)[0].trim();
        return "application/vnd.android.package-archive".equalsIgnoreCase(mime)
                || "application/octet-stream".equalsIgnoreCase(mime);
    }

    /** 下载文件名：{@code bilibili_<build>.apk}（build&lt;=0 → bilibili.apk）。 */
    public static String downloadFileName(Models.BiliUpgradeInfoV2 info) {
        return info != null && info.build > 0
                ? "bilibili_" + info.build + ".apk" : "bilibili.apk";
    }
}
