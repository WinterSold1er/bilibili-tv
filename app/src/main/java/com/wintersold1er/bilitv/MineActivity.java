package com.wintersold1er.bilitv;

import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.util.Log;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.bumptech.glide.Glide;

import java.util.ArrayList;
import java.util.List;

/**
 * 个人中心（官方 MainMyActivity → MainMyFragment / fragment_main_my_ex 独立 Activity，
 * Phase 1：页面骨架 + 数据 + 可落地交互）。
 *
 * <p>入口：MainActivity 个人中心气泡 / 首页登录卡 → startActivity(MineActivity)；
 * BACK 默认 finish 回栈。旧 MainActivity 内覆盖页（buildMinePage/page_account.xml）
 * 已删除。</p>
 *
 * <p>数据：personal_center（settings fallback [0,8,11,1,4,5,6,7,12,15]）、
 * myinfo（无 access_key/失败 → AuthSession 本地缓存兜底）、combine（vip_bar gating）、
 * 三大容器独立接口（收藏容器走普通收藏夹 fav/folder/created/list-all
 * 的 Σmedia_count&gt;0 门控、to_views、follow；非空才 VISIBLE）、
 * history_rv 复用 LocalHistoryStore 本地历史。setting_rv：about→AboutActivity、
 * net_diagnosis(5)→NetDiagnosisActivity、permission_info(7)→ScrollableWebViewActivity、
 * help_feedback(11)→HelpFeedbackActivity、proj_guide(15)→WebViewActivity
 * 真实可用；其余目标页未实现 → 安全 no-op 并登记 Phase 2/3，未造页面/假路由。
 * vip_bar：privilege/capital 仅 H5Url 派生出合法 https URL 时进 WebViewActivity，
 * 否则安全 no-op（coupon /coupon 页未实现）。</p>
 */
public class MineActivity extends ScaledActivityBase {

    private static final String TAG = "MineActivity";

    /** player_check（code 12）AB 配置 {@code player.enable_lab}：本 app 无
     *  AB 配置来源，官方默认非 TRUE 时点击无动作，故恒 FALSE；code 12 实际
     *  跳转只来自设置行 uri 优先路径（合法 https），见 MinePageLogic.resolvePlayerCheckUrl。 */
    private static final Boolean PLAYER_CHECK_ENABLE_LAB = Boolean.FALSE;

    private final Handler focusHandler = new Handler(Looper.getMainLooper());

    private View infoBar;
    private View vipBar;
    private TextView tvVipDeadline;
    private TextView tvVipStatus;
    private TextView vipBuyBtn;
    private TextView privilegeButton;
    private TextView capitalBtn;
    private TextView couponButton;
    private TextView couponBage;
    private View containerFavorite;
    private View containerWatchLater;
    private View containerHot;
    private View clMyAsset;
    private TextView favoriteDesc;
    private TextView watchLaterDesc;
    private TextView hotDesc;
    private TextView tsMyAssetDesc;
    private TextView tvCouponCount;
    private View historyTitle;
    private RecyclerView historyRv;
    private RecyclerView settingRv;

    private Models.VipCombineData combineData;
    private Models.PersonalCenterData personalCenterData;
    /** 异步回调代次守卫：loadData 每次自增，回调捕获旧代次即丢弃（防销毁后触 View）。 */
    private volatile int loadGeneration;
    private boolean settingDecorationAdded;
    /** code 1 检查升级防重入（请求级，仿官方 upgrade.b:Z：请求中恒 true，
     *  成功/错误回调清零；Activity 级 {@code i} 初值语义由本守卫覆盖）。 */
    private boolean upgradeCheckInFlight;

    private final List<SettingRow> settingRows = new ArrayList<>();
    private final List<Models.HistoryItem> historyItems = new ArrayList<>();

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        // 冷态直启须先 Prefs.init：loadData 经 get/getRaw → AuthSession.getCookieHeader()
        // → Prefs.buvid3() 兜底，未 init 抛 IllegalStateException 崩溃（与各 Activity 同口径）。
        Prefs.init(this);
        AuthSession.init(this);
        TvAuthStore.init(this);
        setContentViewScaled(R.layout.activity_mine);
        bindViews();
        bindHistory();
        bindSettingsFallback();
        loadData();
        focusFirst();
    }

    @Override
    protected void onDestroy() {
        focusHandler.removeCallbacksAndMessages(null);
        super.onDestroy();
    }

    /** 回调是否过期：Activity 正在销毁，或已进入新一轮 loadData。 */
    private boolean isStale(int generation) {
        return isFinishing() || isDestroyed() || generation != loadGeneration;
    }

    private void bindViews() {
        infoBar = findViewById(R.id.info_bar);
        vipBar = findViewById(R.id.vip_bar);
        tvVipDeadline = findViewById(R.id.tv_vip_deadline);
        tvVipStatus = findViewById(R.id.tv_vip_status);
        vipBuyBtn = findViewById(R.id.vip_buy_btn);
        privilegeButton = findViewById(R.id.privilege_button);
        capitalBtn = findViewById(R.id.capital_btn);
        couponButton = findViewById(R.id.coupon_button);
        couponBage = findViewById(R.id.coupon_bage);
        containerFavorite = findViewById(R.id.container_favorite_v2);
        containerWatchLater = findViewById(R.id.container_watch_later);
        containerHot = findViewById(R.id.container_hot);
        clMyAsset = findViewById(R.id.cl_my_asset);
        favoriteDesc = findViewById(R.id.favorite_description_v2);
        watchLaterDesc = findViewById(R.id.watch_later_description);
        hotDesc = findViewById(R.id.hot_description);
        tsMyAssetDesc = findViewById(R.id.ts_my_asset_desc);
        tvCouponCount = findViewById(R.id.tvCouponCount);
        historyTitle = findViewById(R.id.history_title);
        historyRv = findViewById(R.id.history_rv);
        settingRv = findViewById(R.id.setting_rv);

        // 钮行（官方 nextFocusDown→container_favorite_v2 已在布局声明）
        View switchAccount = findViewById(R.id.switch_account);
        if (switchAccount != null) {
            switchAccount.setOnClickListener(v -> {
                if (!MinePageLogic.isLoggedIn(AuthSession.isLogin(), TvAuthStore.isValid())) {
                    // 官方未登录：loginOrSwitchAccount → openSignInManager → /login
                    // → LoginActivity（不自动提交任何东西、不退出登录）。
                    startActivity(new Intent(this, LoginActivity.class));
                } else {
                    // 已登录：账号管理页未实现 → 安全 no-op（延期，不假跳/假成功）。
                    Log.i(TAG, "switch_account: account manager not implemented");
                }
            });
        }
        View privacy = findViewById(R.id.privacy_settings);
        if (privacy != null) {
            privacy.setOnClickListener(v -> onSettingClicked(13));
        }
        View notif = findViewById(R.id.tvNotificationCenter);
        if (notif != null) {
            notif.setOnClickListener(v -> onSettingClicked(14));
        }
        // vip_bar 四钮：privilege/capital 仅当 H5Url 派生出合法 https URL 时
        // 进 WebViewActivity（数据未加载/字段空/非法 → 安全 no-op，不假跳）；
        // vip_buy_btn 与 coupon_button 的目标页未实现 → 安全 no-op。
        if (vipBuyBtn != null) {
            vipBuyBtn.setOnClickListener(v -> Log.i(TAG, "vip_buy_btn: Phase 2/3 not implemented"));
        }
        if (privilegeButton != null) {
            privilegeButton.setOnClickListener(v -> {
                String url = H5Url.privilegeUrl(combineData);
                if (url != null) {
                    WebViewActivity.open(this, url);
                } else {
                    Log.i(TAG, "privilege_button: no valid vipJumpUrl, no-op");
                }
            });
        }
        if (capitalBtn != null) {
            capitalBtn.setOnClickListener(v -> openCapitalUrl());
        }
        if (couponButton != null) {
            // /coupon 页未实现 → 安全 no-op（不假跳）
            couponButton.setOnClickListener(v -> Log.i(TAG, "coupon_button: /coupon page not implemented"));
        }
        // 收藏 → 现有 FavActivity（MODE_FAV）；稍后再看已落地
        // WatchLaterActivity（登录门控，见下）；最近常看 Phase 1 无对应页 → no-op
        if (containerFavorite != null) {
            bindForwardingClick(containerFavorite, v -> {
                Intent intent = new Intent(this, FavActivity.class);
                intent.putExtra(HistFavBase.EXTRA_MODE, HistFavBase.MODE_FAV);
                startActivity(intent);
            });
        }
        if (containerWatchLater != null) {
            bindForwardingClick(containerWatchLater, v -> {
                // 官方 MainMyFragment.u2：未登录先登录（AccountHelper.login），
                // 已登录路由稍后再看。本 app 无 homeModeSwitch 游客例外配置，
                // 简化为统一登录谓词判定；未登录 → LoginActivity，已登录 → WatchLaterActivity。
                if (!MinePageLogic.isLoggedIn(AuthSession.isLogin(), TvAuthStore.isValid())) {
                    startActivity(new Intent(this, LoginActivity.class));
                } else {
                    startActivity(new Intent(this, WatchLaterActivity.class));
                }
            });
        }
        if (containerHot != null) {
            bindForwardingClick(containerHot,
                    v -> Log.i(TAG, "container_hot: Phase 2 not implemented"));
        }
        if (clMyAsset != null) {
            bindForwardingClick(clMyAsset, v -> openCapitalUrl());
        }
    }

    /** capital_btn / cl_my_asset 共用：capitalUrl 合法才进 WebViewActivity；
     *  空/非法 → 安全 no-op（/coupon 页未实现，不假跳）。 */
    private void openCapitalUrl() {
        String url = H5Url.capitalUrl(combineData);
        if (url != null) {
            WebViewActivity.open(this, url);
        } else {
            Log.i(TAG, "capital: no valid asset jumpUrl, no-op");
        }
    }

    /** 子视图点击转发（根因修复）：root 与其全部后代挂同一 OnClickListener。
     *  子 TextView/ImageView 会先于父 View 接收 ACTION_DOWN 并消费，父 root
     *  的监听不触发（实测 tap setting_title 中心无反应、tap root 角落才进
     *  AboutActivity）；DPAD 走焦点派发故不受影响。转发后点任意子视图直接
     *  触发同一动作；后代显式不可聚焦，保证 DPAD 仍只聚焦 root，
     *  不改布局结构/文案。 */
    private static void bindForwardingClick(View root, View.OnClickListener listener) {
        if (root == null || listener == null) {
            return;
        }
        root.setOnClickListener(listener);
        forwardClickToDescendants(root, listener);
    }

    private static void forwardClickToDescendants(View view, View.OnClickListener listener) {
        if (!(view instanceof ViewGroup)) {
            return;
        }
        ViewGroup group = (ViewGroup) view;
        for (int i = 0; i < group.getChildCount(); i++) {
            View child = group.getChildAt(i);
            if (child == null) {
                continue;
            }
            child.setOnClickListener(listener);
            child.setFocusable(false);
            child.setFocusableInTouchMode(false);
            child.setLongClickable(false);
            forwardClickToDescendants(child, listener);
        }
    }

    private void loadData() {
        final int generation = ++loadGeneration;
        // 统一登录态门控（Web Cookie 或 TV 任一）：Web Cookie 态无 access_key
        // 时照传空串，get/getRaw 通道自动携带 AuthSession Cookie，服务端判定；
        // 失败走各回调 onError 保留本地 fallback，不显示假数据。
        boolean loggedIn = MinePageLogic.isLoggedIn(
                AuthSession.isLogin(), TvAuthStore.isValid());
        String accessKey = TvAuthStore.isValid() ? TvAuthStore.accessKey() : "";

        // info_bar：先用本地缓存兜底，再以 myinfo 覆盖（未登录/失败保留兜底）
        applyLocalAccountFallback();
        if (loggedIn) {
            BiliClient.fetchMyInfo(accessKey, new BiliClient.Callback<Models.AccountInfo>() {
                @Override
                public void onSuccess(Models.AccountInfo data) {
                    if (isStale(generation)) return;
                    if (data != null) {
                        applyAccountInfo(data);
                    }
                    showInfoBar();
                }

                @Override
                public void onError(String reason) {
                    if (isStale(generation)) return;
                    Log.w(TAG, "myinfo failed, keep local fallback");
                    showInfoBar();
                }
            });
            BiliClient.fetchCombine(accessKey, new BiliClient.Callback<Models.VipCombineData>() {
                @Override
                public void onSuccess(Models.VipCombineData data) {
                    if (isStale(generation)) return;
                    combineData = data;
                    applyVipBar();
                }

                @Override
                public void onError(String reason) {
                    if (isStale(generation)) return;
                    Log.w(TAG, "combine failed, vip_bar stays hidden");
                }
            });
            BiliClient.fetchPersonalCenter(accessKey,
                    new BiliClient.Callback<Models.PersonalCenterData>() {
                        @Override
                        public void onSuccess(Models.PersonalCenterData data) {
                            if (isStale(generation)) return;
                            personalCenterData = data;
                            bindSettingsFromServer(data);
                        }

                        @Override
                        public void onError(String reason) {
                            if (isStale(generation)) return;
                            Log.w(TAG, "personal_center failed, keep fallback settings");
                        }
                    });
            // container_favorite_v2：按登录态分流。
            // - Web Cookie 态（AuthSession.isLogin()）：普通收藏夹门控
            //   （fetchFavFolders，Cookie 可用）。旧 cheese/fav/list 在该态
            //   code=0 但 data 空 → 恒隐藏，而账号有普通收藏（FavActivity
            //   走同一 fetchFavFolders）；改为 Σmedia_count>0 才显示，
            //   点击仍进 FavActivity（MODE_FAV）。
            // - TV-only 态（仅 TvAuthStore，无 Cookie）：fetchFavFolders
            //   仅带 Cookie 无 access_key → 返回空恒隐藏，故保留改动前的
            //   TV 通道 fetchCheeseFavList(accessKey)，非空才显示。
            if (AuthSession.isLogin()) {
            final BiliClient.Callback<Models.FavFoldersData> favFoldersCallback =
                    new BiliClient.Callback<Models.FavFoldersData>() {
                        @Override
                        public void onSuccess(Models.FavFoldersData data) {
                            if (isStale(generation)) return;
                            boolean hasFav = MinePageLogic.hasFavoriteForContainer(data);
                            Log.i(TAG, "favorite container: folders="
                                    + (data == null || data.list == null ? 0 : data.list.size())
                                    + " totalMedia="
                                    + MinePageLogic.totalFavMediaCount(
                                            data == null ? null : data.list)
                                    + " visible=" + hasFav);
                            setContainerVisible(containerFavorite, hasFav);
                            // 收藏夹列表无 desc 来源，不伪造副文案。
                            if (favoriteDesc != null) {
                                favoriteDesc.setVisibility(View.GONE);
                            }
                        }

                        @Override
                        public void onError(String reason) {
                            if (isStale(generation)) return;
                            Log.w(TAG, "fav folders failed, favorite container hidden");
                            setContainerVisible(containerFavorite, false);
                            if (favoriteDesc != null) {
                                favoriteDesc.setVisibility(View.GONE);
                            }
                        }
                    };
            long favMid = TvAuthStore.isValid() ? TvAuthStore.mid() : 0;
            if (favMid <= 0) {
                favMid = AuthSession.mid();
            }
            if (favMid > 0) {
                BiliClient.fetchFavFolders(favMid, favFoldersCallback);
            } else {
                BiliClient.fetchNav(new BiliClient.Callback<Models.NavData>() {
                    @Override
                    public void onSuccess(Models.NavData data) {
                        if (isStale(generation)) return;
                        if (data != null && data.mid > 0) {
                            BiliClient.fetchFavFolders(data.mid, favFoldersCallback);
                        } else {
                            Log.w(TAG, "nav returned no mid, favorite container hidden");
                            setContainerVisible(containerFavorite, false);
                            if (favoriteDesc != null) {
                                favoriteDesc.setVisibility(View.GONE);
                            }
                        }
                    }

                    @Override
                    public void onError(String reason) {
                        if (isStale(generation)) return;
                        Log.w(TAG, "nav failed, favorite container hidden");
                        setContainerVisible(containerFavorite, false);
                        if (favoriteDesc != null) {
                            favoriteDesc.setVisibility(View.GONE);
                        }
                    }
                });
            }
            } else {
                // TV-only：access_key 通道（改动前行为）；applyContainer 内
                // countContainerItems>0 才显示，onError 隐藏容器与 desc。
                BiliClient.fetchCheeseFavList(accessKey, new BiliClient.Callback<String>() {
                    @Override
                    public void onSuccess(String text) {
                        if (isStale(generation)) return;
                        applyContainer(containerFavorite, favoriteDesc, text);
                    }

                    @Override
                    public void onError(String reason) {
                        if (isStale(generation)) return;
                        setContainerVisible(containerFavorite, false);
                        if (favoriteDesc != null) {
                            favoriteDesc.setVisibility(View.GONE);
                        }
                    }
                });
            }
            BiliClient.fetchWatchLater(accessKey, new BiliClient.Callback<String>() {
                @Override
                public void onSuccess(String text) {
                    if (isStale(generation)) return;
                    applyContainer(containerWatchLater, watchLaterDesc, text);
                }

                @Override
                public void onError(String reason) {
                    if (isStale(generation)) return;
                    setContainerVisible(containerWatchLater, false);
                }
            });
            BiliClient.fetchFollow(accessKey, 1, new BiliClient.Callback<String>() {
                @Override
                public void onSuccess(String text) {
                    if (isStale(generation)) return;
                    applyContainer(containerHot, hotDesc, text);
                }

                @Override
                public void onError(String reason) {
                    if (isStale(generation)) return;
                    setContainerVisible(containerHot, false);
                }
            });
            // follow_type=2 不再请求：官方 L()(follow 1) 驱动 container_hot，
            // a1()(follow 2) 驱动另一容器；cl_my_asset 可见性由 combine
            // personalCard.assertInfo 决定（applyVipBar），与 follow 无关。
        } else {
            showInfoBar();
            // 未登录：不调任何数据接口，vip_bar 与三大容器保持 GONE（官方未登录态）
        }
    }

    private void applyLocalAccountFallback() {
        TextView name = findViewById(R.id.name);
        TextView logoutTip = findViewById(R.id.logout_tip);
        TextView guestName = findViewById(R.id.guest_name);
        TextView tvUid = findViewById(R.id.tv_uid);
        TextView tvLevel = findViewById(R.id.tv_level);
        ImageView avatar = findViewById(R.id.img_avatar);
        TextView switchAccount = findViewById(R.id.switch_account);
        if (MinePageLogic.isLoggedIn(AuthSession.isLogin(), TvAuthStore.isValid())) {
            if (name != null) {
                name.setText(TextUtils.isEmpty(AuthSession.uname())
                        ? getString(R.string.account_login_done) : AuthSession.uname());
                name.setVisibility(View.VISIBLE);
            }
            if (logoutTip != null) {
                logoutTip.setVisibility(View.GONE);
            }
            if (switchAccount != null) {
                switchAccount.setText(R.string.personal_switch_account);
            }
            if (!TextUtils.isEmpty(AuthSession.face()) && avatar != null) {
                Glide.with(this).load(AuthSession.face()).into(avatar);
            }
            if (tvLevel != null) {
                tvLevel.setText(AuthSession.isVip() ? AuthSession.vipLabel()
                        : getString(R.string.home_vip_inactive));
            }
            if (tvUid != null) {
                long mid = TvAuthStore.mid();
                tvUid.setText(mid > 0 ? getString(R.string.mine_uid, String.valueOf(mid)) : "UID");
            }
        } else {
            if (name != null) {
                name.setVisibility(View.GONE);
            }
            if (logoutTip != null) {
                // 官方 LOGOUT_NAME：未登录提示文案（非「未登录」）。
                logoutTip.setText(R.string.mine_logout_tip);
                logoutTip.setVisibility(View.VISIBLE);
            }
            if (guestName != null) {
                // 官方 guestName 仅取服务端 AccountInfo.guestName（applyAccountInfo）；
                // 未登录无服务端数据 → 隐藏，不兜底臆造。
                guestName.setVisibility(View.GONE);
            }
            if (switchAccount != null) {
                // 官方 LOGIN_TEXT：未登录 switch_account 文案。
                switchAccount.setText(R.string.mine_login_now);
            }
        }
    }

    private void applyAccountInfo(Models.AccountInfo info) {
        TextView name = findViewById(R.id.name);
        TextView logoutTip = findViewById(R.id.logout_tip);
        TextView guestName = findViewById(R.id.guest_name);
        TextView tvUid = findViewById(R.id.tv_uid);
        TextView tvLevel = findViewById(R.id.tv_level);
        ImageView avatar = findViewById(R.id.img_avatar);
        TextView switchAccount = findViewById(R.id.switch_account);
        if (name != null && !TextUtils.isEmpty(info.userName)) {
            name.setText(info.userName);
            name.setVisibility(View.VISIBLE);
        }
        if (logoutTip != null) {
            logoutTip.setVisibility(View.GONE);
        }
        // myinfo 已到达即已登录：复位 switch_account 为已登录态文案
        // 「账号管理」（与 applyLocalAccountFallback 已登录分支一致），
        // 避免兜底文案残留；点击侧亦按统一登录谓词 no-op，不再打开
        // LoginActivity。
        if (switchAccount != null) {
            switchAccount.setText(R.string.personal_switch_account);
        }
        if (guestName != null) {
            if (!TextUtils.isEmpty(info.guestName)) {
                guestName.setText(info.guestName);
                guestName.setVisibility(View.VISIBLE);
            } else {
                // 服务端 guestName 为空 → 隐藏，不兜底臆造。
                guestName.setVisibility(View.GONE);
            }
        }
        if (tvUid != null && info.mid > 0) {
            tvUid.setText(getString(R.string.mine_uid, String.valueOf(info.mid)));
        }
        if (tvLevel != null && info.level > 0) {
            tvLevel.setText("Lv." + info.level);
        }
        if (avatar != null && !TextUtils.isEmpty(info.face)) {
            Glide.with(this).load(info.face).into(avatar);
        }
    }

    private void showInfoBar() {
        if (infoBar != null) {
            infoBar.setVisibility(View.VISIBLE);
        }
        // 数据到达/无 key 兜底后 info_bar 才可见：此时兜底聚焦（focusFirst
        // 的延时尝试可能在 invisible 期已放弃，见 ensureInitialFocus）。
        ensureInitialFocus();
    }

    private void applyVipBar() {
        // 统一登录谓词：TV-only 登录用户 combine 已由 TvAuthStore access_key
        // 拉到，vip_bar 不应因 AuthSession 恒 false 而被隐藏；shouldShowVipBar
        // 的 loggedIn 语义不变（仍要求 combine.personalCard 非空）。
        if (!MinePageLogic.shouldShowVipBar(
                MinePageLogic.isLoggedIn(AuthSession.isLogin(), TvAuthStore.isValid()),
                combineData)) {
            if (vipBar != null) {
                vipBar.setVisibility(View.GONE);
            }
            return;
        }
        if (vipBar != null) {
            vipBar.setVisibility(View.VISIBLE);
        }
        if (tvVipDeadline != null) {
            tvVipDeadline.setText(MinePageLogic.vipDeadlineText(combineData));
        }
        if (tvVipStatus != null) {
            // 自动续费状态未证实字段 → 保持 GONE，不伪造
            tvVipStatus.setVisibility(View.GONE);
        }
        if (vipBuyBtn != null) {
            String buyText = MinePageLogic.vipBuyText(combineData);
            if (!TextUtils.isEmpty(buyText)) {
                vipBuyBtn.setText(buyText);
            }
        }
        if (privilegeButton != null) {
            String privilege = MinePageLogic.privilegeText(combineData);
            if (!TextUtils.isEmpty(privilege)) {
                privilegeButton.setText(privilege);
            }
        }
        if (capitalBtn != null) {
            capitalBtn.setVisibility(MinePageLogic.shouldShowCapitalBtn(combineData)
                    ? View.VISIBLE : View.GONE);
            if (combineData != null && combineData.personalCard != null
                    && combineData.personalCard.assetInfo != null
                    && !TextUtils.isEmpty(combineData.personalCard.assetInfo.iconText)) {
                capitalBtn.setText(combineData.personalCard.assetInfo.iconText);
            }
        }
        if (couponButton != null) {
            couponButton.setVisibility(MinePageLogic.shouldShowCouponBtn(combineData)
                    ? View.VISIBLE : View.GONE);
            if (combineData != null && combineData.personalCard != null
                    && !TextUtils.isEmpty(combineData.personalCard.orderIconText)) {
                couponButton.setText(combineData.personalCard.orderIconText);
            }
        }
        if (couponBage != null) {
            couponBage.setVisibility(MinePageLogic.shouldShowCouponBadge(combineData)
                    ? View.VISIBLE : View.GONE);
            if (combineData != null && combineData.couponInfo != null
                    && combineData.couponInfo.couponNum != null) {
                couponBage.setText(combineData.couponInfo.couponNum);
            }
        }
        // 我的资产卡：仅 assertInfo 非空时 VISIBLE（点击走 openCapitalUrl：
        // capitalUrl 合法才进 WebViewActivity，否则 no-op；无 assertInfo 保持 GONE）
        if (clMyAsset != null) {
            boolean show = MinePageLogic.shouldShowCapitalBtn(combineData);
            clMyAsset.setVisibility(show ? View.VISIBLE : View.GONE);
            if (show && tsMyAssetDesc != null) {
                tsMyAssetDesc.setVisibility(View.GONE); // ts_my_asset_desc 未证实 → 隐藏不伪造
            }
            if (show && tvCouponCount != null) {
                tvCouponCount.setVisibility(MinePageLogic.shouldShowCouponBadge(combineData)
                        ? View.VISIBLE : View.GONE);
                if (combineData != null && combineData.couponInfo != null
                        && combineData.couponInfo.couponNum != null) {
                    tvCouponCount.setText(combineData.couponInfo.couponNum);
                }
            }
        }
    }

    private void applyContainer(View container, TextView desc, String raw) {
        int count = MinePageLogic.countContainerItems(raw);
        boolean visible = MinePageLogic.containerVisible(count);
        setContainerVisible(container, visible);
        if (visible && desc != null) {
            String d = MinePageLogic.extractContainerDesc(raw);
            desc.setText(d == null ? "" : d);
            desc.setVisibility(d == null ? View.GONE : View.VISIBLE);
        }
    }

    private void setContainerVisible(View container, boolean visible) {
        if (container != null) {
            container.setVisibility(visible ? View.VISIBLE : View.GONE);
        }
    }

    // ------------------------------------------------------------ 历史

    private void bindHistory() {
        historyItems.clear();
        historyItems.addAll(LocalHistoryStore.list(this));
        boolean show = MinePageLogic.historyVisible(historyItems.size());
        if (historyTitle != null) {
            historyTitle.setVisibility(show ? View.VISIBLE : View.GONE);
        }
        if (historyRv != null) {
            historyRv.setVisibility(show ? View.VISIBLE : View.GONE);
            historyRv.setLayoutManager(
                    new LinearLayoutManager(this, LinearLayoutManager.HORIZONTAL, false));
            historyRv.setFocusable(false);
            historyRv.setFocusableInTouchMode(false);
            historyRv.setAdapter(new HistoryAdapter(historyItems, this::playHistoryItem));
        }
    }

    private void playHistoryItem(Models.HistoryItem item) {
        if (item == null || item.history == null) {
            return;
        }
        Intent intent = new Intent(this, PlayerActivity.class);
        intent.putExtra(PlayerActivity.EXTRA_TITLE, item.title);
        if (item.history.epid > 0) {
            if (item.kid > 0) {
                intent.putExtra(PlayerActivity.EXTRA_SEASON_ID, item.kid);
            }
            intent.putExtra(PlayerActivity.EXTRA_EP_ID, item.history.epid);
        } else {
            intent.putExtra(PlayerActivity.EXTRA_BVID, item.history.bvid);
            intent.putExtra(PlayerActivity.EXTRA_AID, item.history.oid);
            intent.putExtra(PlayerActivity.EXTRA_CID, item.history.cid);
        }
        startActivity(intent);
    }

    // ------------------------------------------------------------ 设置

    private void bindSettingsFallback() {
        settingRows.clear();
        for (int code : MinePageLogic.resolveSettingCodes(null)) {
            settingRows.add(new SettingRow(code, MinePageLogic.labelForCode(code),
                    MinePageLogic.fallbackTitle(code), null, null));
        }
        bindSettingRv();
    }

    private void bindSettingsFromServer(Models.PersonalCenterData data) {
        List<Integer> codes = MinePageLogic.resolveSettingCodes(
                data == null ? null : data.settings);
        settingRows.clear();
        for (int code : codes) {
            String title = null;
            String uri = null;
            if (data != null && data.settings != null) {
                for (Models.PersonalCenterData.SettingItem it : data.settings) {
                    if (it != null && MinePageLogic.codeForLabel(it.label) == code) {
                        title = it.title;
                        uri = it.uri;
                        break;
                    }
                }
            }
            settingRows.add(new SettingRow(code, MinePageLogic.labelForCode(code),
                    TextUtils.isEmpty(title) ? MinePageLogic.fallbackTitle(code) : title, uri,
                    // code 1 副文案保留 data.version.hasUpdate（官方 SettingAdapter
                    // onBind code 1）；无 version / 未登录兜底 → null → tv_prompt GONE。
                    code == 1 ? UpgradeLogic.promptText(data.version, PassportCrypto.CHANNEL)
                            : null));
        }
        bindSettingRv();
    }

    private void bindSettingRv() {
        if (settingRv == null) {
            return;
        }
        settingRv.setLayoutManager(new GridLayoutManager(this, 6));
        if (!settingDecorationAdded) {
            settingDecorationAdded = true;
            settingRv.addItemDecoration(new RecyclerView.ItemDecoration() {
                @Override
                public void getItemOffsets(@NonNull android.graphics.Rect outRect,
                                           @NonNull View view, @NonNull RecyclerView parent,
                                           @NonNull RecyclerView.State state) {
                    outRect.right = 12;
                    outRect.bottom = 10;
                }
            });
        }
        settingRv.setFocusable(false);
        settingRv.setFocusableInTouchMode(false);
        settingRv.setAdapter(new SettingAdapter(settingRows, this::onSettingClicked));
    }

    private void onSettingClicked(int code) {
        onSettingClicked(code, null);
    }

    private void onSettingClicked(int code, String uri) {
        if (isFinishing() || isDestroyed()) {
            return;
        }
        if (!MinePageLogic.isImplementedCode(code)) {
            // Phase 2/3 未实现目标（change_mode/tv_assistant）→ 安全 no-op
            Log.i(TAG, "setting code=" + code + ": Phase 2/3 not implemented");
            return;
        }
        switch (code) {
            case 0: // setting → SettingActivity（bundle_position="0" 播放设置）
            case 13: // privacy_settings → SettingActivity（bundle_position="1" 隐私设置）
                SettingActivity.open(this, code);
                break;
            case 1: // upgrade → 检查升级（Toast 检查中 + 防重入 + upgradeV2）
                checkUpgrade();
                break;
            case 4: // about
                startActivity(new Intent(this, AboutActivity.class));
                break;
            case 5: // net_diagnosis
                startActivity(new Intent(this, NetDiagnosisActivity.class));
                break;
            case 6: // player_lab → PlayerLabActivity（官方 SettingAdapter uri 优先
                // 路径本 app 暂略：直接打开本地项页，见 PlayerLabLogic）
                startActivity(new Intent(this, PlayerLabActivity.class));
                break;
            case 7: // permission_info → ScrollableWebViewActivity（autoFocus=true）
                ScrollableWebViewActivity.open(this, H5Url.resolvePermissionInfoUrl(uri));
                break;
            case 11: // help_feedback
                startActivity(new Intent(this, HelpFeedbackActivity.class));
                break;
            case 12: { // player_check → uri 优先：合法 https 经 WebViewActivity 打开；
                // 无 uri / 非 https / enable_lab 非 TRUE → no-op（不新增检测页面）
                String playerCheckUrl = MinePageLogic.resolvePlayerCheckUrl(
                        uri, PLAYER_CHECK_ENABLE_LAB);
                if (playerCheckUrl != null) {
                    WebViewActivity.open(this, playerCheckUrl);
                } else {
                    Log.i(TAG, "setting code=12: no valid https uri, no-op");
                }
                break;
            }
            case 14: // notification_center → NotificationCenterActivity
                startActivity(new Intent(this, NotificationCenterActivity.class));
                break;
            case 15: // proj_guide → WebViewActivity（带 from）
                WebViewActivity.open(this, H5Url.resolveProjGuideUrl(uri),
                        false, H5Url.PROJ_GUIDE_FROM);
                break;
            default:
                Log.i(TAG, "setting code=" + code + ": no route");
                break;
        }
    }

    /** code 1：Toast「检查中」→ 防重入 → fetchUpgradeV2 → 状态机：
     *  null/错误 → Toast「已经是最新版本」；isChannel → 无动作；
     *  其余 → UpgradeActivity（带 info）。有意简化（reviewer-49 缺陷 6 选
     *  (b)）：isUpgrade==1 亦开弹窗内下载，非官方 a$d 后台下载路径——登记见
     *  {@link UpgradeLogic} 类注释。文案取 strings 资源。 */
    private void checkUpgrade() {
        Toast.makeText(this, R.string.upgrade_checking, Toast.LENGTH_SHORT).show();
        if (upgradeCheckInFlight) {
            Log.i(TAG, "upgrade check already in flight, ignored");
            return;
        }
        upgradeCheckInFlight = true;
        BiliClient.fetchUpgradeV2(new BiliClient.Callback<Models.BiliUpgradeInfoV2>() {
            @Override
            public void onSuccess(Models.BiliUpgradeInfoV2 info) {
                upgradeCheckInFlight = false;
                if (isFinishing() || isDestroyed()) {
                    return;
                }
                switch (UpgradeLogic.decide(info)) {
                    case LATEST_TOAST:
                        Toast.makeText(MineActivity.this, R.string.upgrade_already_latest,
                                Toast.LENGTH_SHORT).show();
                        break;
                    case IGNORE:
                        break; // isChannel：官方仅 listener(true)，无 Toast / 无弹窗
                    case OPEN_DIALOG:
                        UpgradeActivity.open(MineActivity.this, info);
                        break;
                }
            }

            @Override
            public void onError(String reason) {
                upgradeCheckInFlight = false;
                // 记录真实原因（不再静默吞掉），文案仍 fail-closed 走官方口径。
                Log.w(TAG, "upgrade check failed: " + reason);
                if (isFinishing() || isDestroyed()) {
                    return;
                }
                // 官方错误在无品牌旁路时最终走同一「已经是最新版本」Toast。
                Toast.makeText(MineActivity.this, R.string.upgrade_already_latest,
                        Toast.LENGTH_SHORT).show();
            }
        });
    }

    /** 初始焦点（参照 MainActivity.ensureInitialFocus 幂等模式）：已有有效
     *  焦点则不抢占；否则有界重试聚焦 switch_account，info_bar 未可见
     *  （慢网 myinfo 未回）时退避等待 showInfoBar 触发；仍失败则按
     *  钮行 → setting_rv 首个可聚焦项 → 容器行的顺序找可用落点。
     *  最多 10 次、间隔 200ms，全部失败即放弃（不死循环）。 */
    private void focusFirst() {
        scheduleFocusAttempt(0);
    }

    private void ensureInitialFocus() {
        if (isFinishing() || isDestroyed()) {
            return;
        }
        View current = getCurrentFocus();
        if (current != null && current.isShown() && current.isFocusable()) {
            return; // 已有有效焦点，不抢占用户操作
        }
        scheduleFocusAttempt(0);
    }

    private void scheduleFocusAttempt(final int attempt) {
        if (attempt >= 10 || isFinishing() || isDestroyed()) {
            return;
        }
        focusHandler.postDelayed(() -> {
            if (isFinishing() || isDestroyed()) {
                return;
            }
            View current = getCurrentFocus();
            if (current != null && current.isShown() && current.isFocusable()) {
                return;
            }
            View target = findInitialFocusTarget();
            if (target != null && target.requestFocus()) {
                return;
            }
            scheduleFocusAttempt(attempt + 1);
        }, attempt == 0 ? 100 : 200);
    }

    private View findInitialFocusTarget() {
        int[] ids = {R.id.switch_account, R.id.privacy_settings, R.id.tvNotificationCenter,
                R.id.vip_buy_btn, R.id.privilege_button};
        for (int id : ids) {
            View v = findViewById(id);
            if (v != null && v.isShown() && v.isFocusable()) {
                return v;
            }
        }
        // setting_rv 恒有 fallback 项：取首个可见可聚焦子项。
        if (settingRv != null && settingRv.isShown() && settingRv.getChildCount() > 0) {
            for (int i = 0; i < settingRv.getChildCount(); i++) {
                View child = settingRv.getChildAt(i);
                if (child != null && child.isShown() && child.isFocusable()) {
                    return child;
                }
            }
        }
        int[] containers = {R.id.container_favorite_v2, R.id.container_watch_later,
                R.id.container_hot, R.id.cl_my_asset};
        for (int id : containers) {
            View v = findViewById(id);
            if (v != null && v.isShown() && v.isFocusable()) {
                return v;
            }
        }
        return null;
    }

    // ------------------------------------------------------------ Adapters

    static final class SettingRow {
        final int code;
        final String label;
        final String title;
        final String uri;
        /** code 1 副文案（tv_prompt）；其它行 null → GONE。 */
        final String prompt;

        SettingRow(int code, String label, String title, String uri) {
            this(code, label, title, uri, null);
        }

        SettingRow(int code, String label, String title, String uri, String prompt) {
            this.code = code;
            this.label = label;
            this.title = title;
            this.uri = uri;
            this.prompt = prompt;
        }
    }

    private static final class SettingAdapter extends RecyclerView.Adapter<SettingAdapter.Holder> {
        private final List<SettingRow> rows;
        private final java.util.function.BiConsumer<Integer, String> onClick;

        SettingAdapter(List<SettingRow> rows,
                       java.util.function.BiConsumer<Integer, String> onClick) {
            this.rows = rows;
            this.onClick = onClick;
        }

        @NonNull
        @Override
        public Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            View v = android.view.LayoutInflater.from(parent.getContext())
                    .inflate(R.layout.item_setting, parent, false);
            return new Holder(v);
        }

        @Override
        public void onBindViewHolder(@NonNull Holder holder, int position) {
            SettingRow row = rows.get(position);
            holder.title.setText(row.title == null ? "" : row.title);
            // tv_prompt（code 1）：有新版本 → 橙 #e9653a + 加粗 + shape 背景；
            // 已是最新版本 → grey_40；无 prompt → GONE。颜色/加粗判定走 UpgradeLogic。
            if (holder.prompt != null && !TextUtils.isEmpty(row.prompt)) {
                holder.prompt.setText(row.prompt);
                holder.prompt.setTextColor(UpgradeLogic.promptColorForText(row.prompt));
                holder.prompt.setTypeface(null, UpgradeLogic.promptBoldForText(row.prompt)
                        ? android.graphics.Typeface.BOLD : android.graphics.Typeface.NORMAL);
                holder.prompt.setBackgroundResource(UpgradeLogic.isNeedUpgradePrompt(row.prompt)
                        ? R.drawable.shape_e9653a_4radius : 0);
                holder.prompt.setVisibility(View.VISIBLE);
            } else if (holder.prompt != null) {
                holder.prompt.setVisibility(View.GONE);
            }
            // root + setting_title 子视图同一回调：点 title 中心不被子视图吞掉。
            // 透传 row.uri：code 7/15 优先用服务端 uri，无 uri 时 H5Url 兜底。
            bindForwardingClick(holder.root, v -> onClick.accept(row.code, row.uri));
        }

        @Override
        public int getItemCount() {
            return rows.size();
        }

        static final class Holder extends RecyclerView.ViewHolder {
            final View root;
            final TextView title;
            final TextView prompt;

            Holder(@NonNull View itemView) {
                super(itemView);
                root = itemView;
                title = itemView.findViewById(R.id.setting_title);
                prompt = itemView.findViewById(R.id.tv_prompt);
            }
        }
    }

    private static final class HistoryAdapter extends RecyclerView.Adapter<HistoryAdapter.Holder> {
        private final List<Models.HistoryItem> items;
        private final java.util.function.Consumer<Models.HistoryItem> onClick;

        HistoryAdapter(List<Models.HistoryItem> items,
                       java.util.function.Consumer<Models.HistoryItem> onClick) {
            this.items = items;
            this.onClick = onClick;
        }

        @NonNull
        @Override
        public Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            View v = android.view.LayoutInflater.from(parent.getContext())
                    .inflate(R.layout.item_mine_history, parent, false);
            return new Holder(v);
        }

        @Override
        public void onBindViewHolder(@NonNull Holder holder, int position) {
            Models.HistoryItem item = items.get(position);
            holder.title.setText(item.title == null ? "" : item.title);
            if (!TextUtils.isEmpty(item.cover)) {
                Glide.with(holder.cover.getContext()).load(item.cover).into(holder.cover);
            }
            // root + cover/title 子视图同一回调：点封面/标题不被子视图吞掉。
            bindForwardingClick(holder.root, v -> onClick.accept(item));
        }

        @Override
        public int getItemCount() {
            return items.size();
        }

        static final class Holder extends RecyclerView.ViewHolder {
            final View root;
            final ImageView cover;
            final TextView title;

            Holder(@NonNull View itemView) {
                super(itemView);
                root = itemView;
                cover = itemView.findViewById(R.id.mine_history_cover);
                title = itemView.findViewById(R.id.mine_history_title);
            }
        }
    }
}
