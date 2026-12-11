package com.wintersold1er.bilitv;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * GM-027：影视页「热门排行榜」section（官方影视页底部内嵌模块，SPEC.md:161-167 /
 * main_initial.xml 1184x720 dump 实测：[热门排行榜] LinearLayout (0,646)-(1184,720)）。
 *
 * <p>官方结构：</p>
 * <ul>
 *   <li>标题行 ll_title_parent (43,646)-(1141,675) 高 29px→19.33dp；tv_title
 *       '热门排行榜' (48,646)-(143,673) ~19px 字→12.67sp（与 section_title 同值）；</li>
 *   <li>4 子 tab（dump 起点 164,649，顺序 电影榜/纪录片榜/电视剧榜/综艺榜——
 *       dump 实测文本；官方口径为服务端下发，本地按实测常量固化，见 strings.xml）：
 *       item 0x7f0c02ed 高 26.67px（0x7f070379→17.78dp）、焦点白底圆角（bg
 *       0x7f080603 focused=grey_white 圆角 26.67px 全圆→17.78dp pill）、文本
 *       14.93px bold grey_70（0x7f070284→9.95sp；tv_tab_title_name 固定色无
 *       selector）、选中下划线 19.2×3.2px 底部居中（bg 0x7f080485 渐变
 *       #fe4f78→#ff6473 angle135 圆角 4.27px，visibility 代码按选中切换）、
 *       竖分割线 0.53×10.67px grey_40（每 item 右缘，含末项——0x7f0c02ed 布局
 *       无条件含 view_divider）；dump 实测 item 相邻无间距（item2 x=222=item1 右缘）；</li>
 *   <li>排行行 rv_membership_top_chart (0,685)-(1184,720) 横向卡行：卡宽 227px
 *       （0x7f070327）间距 10px（dump 实测 pitch 237），卡复用 item_rank_card.xml
 *       （GM-027 lead 指令，见 {@link PgcRankRowAdapter}）。</li>
 * </ul>
 *
 * <p>replica 挂载：FeedPage 网格 header（span 6 全宽，{@link FeedPage#setHeaderView}）。
 * 官方 section 位于影视页底部，replica 影视页 = 热门 6 列网格（无 hero/索引行），
 * 纵向绝对坐标不复用（replica 画布 576px &lt; 官方 720px），仅复用官方尺寸
 * （高度/字号/间距）。坐标口径：官方 1024 桶 1px=1px；dp=px÷1.5；
 * UiScale/ScaledLayout 运行时 ×1.25。</p>
 *
 * <p>数据：{@link BiliClient#fetchPgcRankList}（/pgc/season/rank/list，gaps4-p1
 * G-12 实测）→ {@link Models.PgcRankData}；season 映射 1=番剧 2=电影 3=纪录片
 * 4=国创 5=电视剧（{@link Season} javadoc 实测惯例）；综艺=7 未实测（Season.java
 * 注释「7=特殊活动」），tab 保留，无数据显示空态「暂无内容」。缓存：每 season_type
 * 5min TTL（{@link JxHistoryBlock} 同惯例，static 跨页面重建存活）；全部请求经
 * {@link HomeFetchGate}（≥2s 串行风控）+ 在途去重双闸。失败保留旧数据+轻提示；
 * section 不参与 FeedPage 分页（header 独立于数据适配器状态机）。</p>
 *
 * <p>焦点：tab 焦点即选中（官方入口行同惯例）；LEFT/RIGHT 切榜单不越界（内部
 * 切换、边界消费保持，view 级 OnKeyListener 先于 Activity handleDirectionKey
 * 消费）；OK=确认当前 tab 并强制刷新（绕 TTL，焦点保持 tab 行）；切 tab 排行行
 * 滚回 position 0；DOWN 几何搜索入首张排行卡；卡点击 → fetchPgcSeasonDetail
 * 解首集（section_type=0 正片优先）→ 构 Season{first_ep} → playPgc；BACK 不拦截
 * （Activity 正常分发）。</p>
 */
public class PopularRankSectionView extends LinearLayout {

    private static final String TAG = "BiliTV.PopRank";

    /** 榜单缓存 TTL：与 JxHistoryBlock 同口径（5min）。 */
    private static final long CACHE_TTL_MS = 5 * 60 * 1000L;

    /**
     * 跨页面重建存活的数据缓存（season_type → 榜单/时间戳，JxHistoryBlock 同惯例：
     * pages[] 缓存页面 View，但 Activity 重建需重取）。全部访问主线程
     * （HomeFetchGate 回调主线程），无需并发防护。
     */
    private static final Map<Integer, List<Models.PgcRankData.RankItem>> sRankCache = new HashMap<>();
    private static final Map<Integer, Long> sRankCacheAt = new HashMap<>();

    private final List<View> tabItems = new ArrayList<>();
    private final List<View> tabUnderlines = new ArrayList<>();
    private final List<TextView> tabLabels = new ArrayList<>();
    private LinearLayout tabRow;
    private RecyclerView rankRv;
    private TextView emptyView;
    private PgcRankRowAdapter rankAdapter;
    @Nullable
    private final FeedPage.ItemCallback<Season> activateCallback;

    /** 当前选中 tab 的 season_type（默认首 tab=电影榜=2）。 */
    private int selectedSeasonType;
    /** 榜单请求在途的 season_type（-1=无在途；单飞去重，HomeFetchGate 另保证 ≥2s 串行）。 */
    private int loadingSeason = -1;
    /** 卡点击 season 详情请求在途去重（连点/请求在途时点其他卡）。 */
    private boolean detailLoading;

    public PopularRankSectionView(Context context,
                                  FeedPage.ItemCallback<Season> activateCallback) {
        super(context);
        this.activateCallback = activateCallback;
        LayoutInflater.from(context).inflate(R.layout.view_popular_rank_section, this, true);
        tabRow = findViewById(R.id.popular_rank_tab_row);
        rankRv = findViewById(R.id.popular_rank_rv);
        emptyView = findViewById(R.id.tv_popular_rank_empty);
        rankRv.setLayoutManager(new LinearLayoutManager(
                context, LinearLayoutManager.HORIZONTAL, false));
        rankAdapter = new PgcRankRowAdapter(new PgcRankRowAdapter.OnRankClick() {
            @Override
            public void onRankClick(Models.PgcRankData.RankItem item) {
                onRankActivate(item);
            }
        });
        rankRv.setAdapter(rankAdapter);
        buildTabs();
        selectedSeasonType = officialTabSeasonTypes()[0];
        updateTabVisuals();
    }

    /**
     * GM-027：tab → season_type 映射（纯函数，可单测）。
     * 顺序 = 官方 dump 实测子 tab 顺序（电影榜/纪录片榜/电视剧榜/综艺榜，
     * main_initial.xml 1184x720）；值 = PGC season 惯例（Season.java:7 javadoc
     * 实测：1=番剧 2=电影 3=纪录片 4=国创 5=电视剧）。综艺=7 未实测（Season.java
     * 注释「7=特殊活动」）——tab 保留，接口无数据时显示空态「暂无内容」。
     */
    static int[] officialTabSeasonTypes() {
        return new int[]{2, 3, 5, 7};
    }

    /**
     * GM-027 fix-tab-double-jump：该按键事件是否应触发 tab 切换（纯函数，可单测）。
     *
     * <p>仅 DPAD_LEFT/DPAD_RIGHT 的 ACTION_DOWN 触发。一次按键 = DOWN+UP 事件对，
     * DOWN 切 tab 时 requestFocus 已把焦点移到新 tab；随后的 ACTION_UP 派发给
     * <b>当时持焦</b>的视图（即新 tab）的同一 listener——UP 不过滤则新 tab 再切
     * 一次（一次按键跳 2 个 tab、并发 2 次请求；反例：电影榜单次 RIGHT → 3 再 5，
     * 综艺单次 LEFT → 5 再 3）。与 PlayerActivity.wireSeekBarFocusKeys 同惯例：
     * 方向键仅 DOWN 动作、UP 消费。</p>
     *
     * <p>口径备注（设备实测）：长按产生的系统重复事件 action 仍为 ACTION_DOWN
     * （repeatCount&gt;0），按本口径会逐个触发切换（长按 = 逐 tab 连切）——与
     * PlayerActivity 方向键惯例一致（seek 长按连进同机制）。若产品口径改为
     * 「一次按压 = 一步」，在调用处追加 {@code event.getRepeatCount() > 0}
     * 消费即可，不影响本函数判定。</p>
     */
    static boolean shouldHandleTabKey(int action, int keyCode) {
        return (keyCode == KeyEvent.KEYCODE_DPAD_LEFT
                || keyCode == KeyEvent.KEYCODE_DPAD_RIGHT)
                && action == KeyEvent.ACTION_DOWN;
    }

    /**
     * GM-027：首个可播集 ep_id（纯函数，可单测）。RankItem 无 ep_id，点击后先取
     * season 详情（/pgc/view/web/season）：正片优先（section_type=0，Episode.java
     * 实测惯例 0=正片 2=花絮），无正片兜底首个有效 id 集；无 episodes → 0
     * （调用方提示「该节目暂无可播放剧集」，与 playPgc 的 first_ep 守卫同口径）。
     */
    static long firstPlayableEpId(@Nullable Models.PgcSeasonDetail data) {
        if (data == null || data.episodes == null) {
            return 0L;
        }
        List<Episode> episodes = data.episodes;
        for (Episode ep : episodes) {
            if (ep != null && ep.id > 0 && ep.section_type == 0) {
                return ep.id;
            }
        }
        for (Episode ep : episodes) {
            if (ep != null && ep.id > 0) {
                return ep.id;
            }
        }
        return 0L;
    }

    /**
     * GM-027：刷新入口（MainActivity 影视页选中时调用）。force=false 走 5min TTL
     * 缓存（命中零请求）；force=true 强制刷新（tab OK 确认语义）。
     */
    public void refresh(boolean force) {
        loadRankList(selectedSeasonType, force);
    }

    // ------------------------------------------------------------------ tab 构建

    private void buildTabs() {
        final int[] seasonTypes = officialTabSeasonTypes();
        final int[] labelRes = {
                R.string.popular_rank_tab_movie,
                R.string.popular_rank_tab_documentary,
                R.string.popular_rank_tab_tvseries,
                R.string.popular_rank_tab_variety,
        };
        if (seasonTypes.length != labelRes.length) {
            throw new IllegalStateException("GM-027 tab 映射与文案数量不一致");
        }
        final Context ctx = getContext();
        for (int i = 0; i < seasonTypes.length; i++) {
            final int index = i;
            // 官方 tab item 0x7f0c02ed：高 26.67px→17.78dp；dump 实测 item 相邻无间距。
            FrameLayout item = new FrameLayout(ctx);
            item.setId(View.generateViewId());
            item.setFocusable(true);
            item.setFocusableInTouchMode(true);
            item.setClickable(true);
            // 每 item 独立 Drawable 实例（Drawable 实例不可跨 View 共享：
            // bounds/callback 为实例态，共享会互相覆盖）。
            item.setBackground(buildFocusPillDrawable(ctx));
            tabRow.addView(item, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, dp(17.78f)));

            TextView label = new TextView(ctx);
            label.setId(View.generateViewId());
            label.setText(labelRes[i]);
            label.setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.95f); // 官方 14.93px ÷1.5
            label.setTypeface(label.getTypeface(), Typeface.BOLD);
            label.setTextColor(ContextCompat.getColor(ctx, R.color.grey_70));
            label.setMaxLines(1);
            FrameLayout.LayoutParams labelLp = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            labelLp.gravity = Gravity.CENTER;
            // 官方文本 margin 13.33px（0x7f070263）→ 8.89dp；setMarginStart/End
            // （与 PlayerActivity/MainActivity 既有口径一致）。
            labelLp.setMarginStart(dp(8.89f));
            labelLp.setMarginEnd(dp(8.89f));
            item.addView(label, labelLp);

            // 选中下划线：19.2×3.2px 底部居中（0x7f0702dd×0x7f0703e7），bg 0x7f080485；
            // visibility 代码按选中切换（官方同口径，非 selector）。
            View underline = new View(ctx);
            underline.setId(View.generateViewId());
            underline.setBackground(buildUnderlineDrawable(ctx));
            FrameLayout.LayoutParams lineLp = new FrameLayout.LayoutParams(
                    dp(12.8f), dp(2.13f));
            lineLp.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
            item.addView(underline, lineLp);

            // 竖分割线：0.53×10.67px grey_40，每 item 右缘（0x7f0c02ed 无条件含，
            // 含末项——与官方布局一致）。
            View divider = new View(ctx);
            divider.setId(View.generateViewId());
            divider.setBackgroundColor(ContextCompat.getColor(ctx, R.color.grey_40));
            FrameLayout.LayoutParams divLp = new FrameLayout.LayoutParams(
                    dp(0.35f), dp(7.11f));
            divLp.gravity = Gravity.END | Gravity.CENTER_VERTICAL;
            item.addView(divider, divLp);

            tabItems.add(item);
            tabUnderlines.add(underline);
            tabLabels.add(label);

            // 焦点即选中（官方入口行同惯例）：焦点切换 = 切榜单。
            item.setOnFocusChangeListener(new View.OnFocusChangeListener() {
                @Override
                public void onFocusChange(View v, boolean hasFocus) {
                    // 焦点字色：官方焦点字色惯例（focus_text_color_black_text_white70
                    // 同族 selector：focused=black_grey_100 #212121、default=white70/
                    // grey_70）。0x7f0c02ed 布局文本固定 grey_70，但 grey_70 落在
                    // grey_white 白 pill 上同色族不可见 → focused 切 black_grey_100
                    // 保证可读（官方 TV 端焦点 tab 白底深字同视觉）。
                    TextView label = tabLabels.get(index);
                    label.setTextColor(ContextCompat.getColor(v.getContext(),
                            hasFocus ? R.color.black_grey_100 : R.color.grey_70));
                    if (hasFocus) {
                        selectTab(index);
                    }
                }
            });
            // OK = 确认当前 tab 并刷新（强制刷新绕 TTL；在途去重防请求放大）。
            item.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    loadRankList(seasonTypes[index], true);
                }
            });
            // LEFT/RIGHT = 切榜单不越界：内部 tab 切换（焦点即选中），边界消费
            // 保持。view 级 OnKeyListener 先于 Activity handleDirectionKey 消费，
            // 两端行为确定（另一端由本监听 clamp，不依赖几何搜索）。
            // fix-tab-double-jump：仅 ACTION_DOWN 动作（{@link #shouldHandleTabKey}）；
            // UP 消费但不动作，防 UP 派发到新持焦 tab 的同一 listener 二次切换。
            item.setOnKeyListener(new View.OnKeyListener() {
                @Override
                public boolean onKey(View v, int keyCode, KeyEvent event) {
                    if (keyCode != KeyEvent.KEYCODE_DPAD_LEFT
                            && keyCode != KeyEvent.KEYCODE_DPAD_RIGHT) {
                        return false; // 其它键冒泡：DOWN/OK/BACK 等走既有路径
                    }
                    if (!shouldHandleTabKey(event.getAction(), keyCode)) {
                        return true; // 消费 ACTION_UP 但不动作（见 shouldHandleTabKey javadoc）
                    }
                    int next = index + (keyCode == KeyEvent.KEYCODE_DPAD_RIGHT ? 1 : -1);
                    if (next < 0 || next >= tabItems.size()) {
                        return true; // 边界：消费，焦点保持
                    }
                    tabItems.get(next).requestFocus();
                    return true;
                }
            });
        }
    }

    private void selectTab(int index) {
        if (index < 0 || index >= tabItems.size()) {
            return;
        }
        int seasonType = officialTabSeasonTypes()[index];
        boolean changed = seasonType != selectedSeasonType;
        selectedSeasonType = seasonType;
        updateTabVisuals();
        if (changed) {
            // 切 tab：排行行滚回 position 0（焦点保持在 tab 行，任务口径）。
            rankRv.scrollToPosition(0);
            Log.i(TAG, "tab select: season_type=" + seasonType + " index=" + index);
        }
        loadRankList(seasonType, false);
    }

    private void updateTabVisuals() {
        int[] seasonTypes = officialTabSeasonTypes();
        for (int i = 0; i < tabUnderlines.size() && i < seasonTypes.length; i++) {
            tabUnderlines.get(i).setVisibility(
                    seasonTypes[i] == selectedSeasonType ? View.VISIBLE : View.GONE);
        }
    }

    // ------------------------------------------------------------------ 数据加载

    private void loadRankList(final int seasonType, final boolean force) {
        List<Models.PgcRankData.RankItem> cached = sRankCache.get(seasonType);
        Long cachedAt = sRankCacheAt.get(seasonType);
        if (!force && cached != null && cachedAt != null
                && System.currentTimeMillis() - cachedAt < CACHE_TTL_MS) {
            // 缓存命中：零请求（5min TTL）。
            renderRankList(seasonType, cached);
            return;
        }
        if (loadingSeason == seasonType) {
            return; // 在途去重（连点当前 tab OK / 重复选中）。
        }
        loadingSeason = seasonType;
        Log.i(TAG, "fetch rank list: season_type=" + seasonType + " force=" + force);
        HomeFetchGate.run(new Runnable() {
            @Override
            public void run() {
                BiliClient.fetchPgcRankList(seasonType,
                        new BiliClient.Callback<Models.PgcRankData>() {
                    @Override
                    public void onSuccess(Models.PgcRankData data) {
                        if (loadingSeason == seasonType) {
                            loadingSeason = -1;
                        }
                        List<Models.PgcRankData.RankItem> list =
                                data == null ? null : data.list;
                        if (list != null) {
                            sRankCache.put(seasonType, list);
                            sRankCacheAt.put(seasonType, System.currentTimeMillis());
                            Log.i(TAG, "rank list ok: season_type=" + seasonType
                                    + " size=" + list.size());
                            renderRankList(seasonType, list);
                        } else if (selectedSeasonType == seasonType) {
                            // data.list 缺失（接口异常或该 season 无榜数据）：
                            // 保留旧数据+轻提示；无旧数据→空态。
                            if (cached != null) {
                                renderRankList(seasonType, cached);
                            } else {
                                renderEmpty();
                            }
                            toast(R.string.load_failed, "数据缺失");
                        }
                        // 非当前 tab：只缓存不渲染（请求在途期间已切 tab）。
                    }

                    @Override
                    public void onError(String reason) {
                        if (loadingSeason == seasonType) {
                            loadingSeason = -1;
                        }
                        Log.w(TAG, "rank list failed: season_type=" + seasonType
                                + " reason=" + reason);
                        // 失败保留旧数据+轻提示（任务口径）；无旧数据→空态。
                        if (selectedSeasonType == seasonType) {
                            if (cached != null) {
                                renderRankList(seasonType, cached);
                            } else {
                                renderEmpty();
                            }
                            toast(R.string.load_failed, reason);
                        }
                    }
                });
            }
        });
    }

    private void renderRankList(int seasonType,
                                @Nullable List<Models.PgcRankData.RankItem> list) {
        if (selectedSeasonType != seasonType) {
            return; // 代际守卫：请求在途期间已切 tab，不渲染旧 tab 数据。
        }
        rankAdapter.setItems(list);
        emptyView.setVisibility(list == null || list.isEmpty()
                ? View.VISIBLE : View.GONE);
    }

    private void renderEmpty() {
        rankAdapter.setItems(null);
        emptyView.setVisibility(View.VISIBLE);
    }

    // ------------------------------------------------------------------ 卡点击播放

    private void onRankActivate(Models.PgcRankData.RankItem item) {
        if (item == null || item.season_id <= 0) {
            return; // 无效项：无播放动作（防御；服务端数据保证 season_id 有效）。
        }
        if (detailLoading) {
            return; // 在途去重（连点/请求在途时点其他卡）。
        }
        detailLoading = true;
        final long seasonId = item.season_id;
        final String title = item.title;
        Log.i(TAG, "rank card click: season_id=" + seasonId);
        HomeFetchGate.run(new Runnable() {
            @Override
            public void run() {
                BiliClient.fetchPgcSeasonDetail(seasonId,
                        new BiliClient.Callback<Models.PgcSeasonDetail>() {
                    @Override
                    public void onSuccess(Models.PgcSeasonDetail data) {
                        detailLoading = false;
                        long epId = firstPlayableEpId(data);
                        if (epId <= 0) {
                            toast(R.string.popular_rank_no_episode);
                            return;
                        }
                        if (activateCallback == null) {
                            return;
                        }
                        // RankItem 无 ep_id → 构 first_ep 的 Season 复用 playPgc
                        // 链路（MainActivity.playPgc 要求 first_ep.ep_id>0）。
                        Season season = new Season();
                        season.season_id = seasonId;
                        season.title = title;
                        Season.FirstEp firstEp = new Season.FirstEp();
                        firstEp.ep_id = epId;
                        season.first_ep = firstEp;
                        activateCallback.onActivate(season);
                    }

                    @Override
                    public void onError(String reason) {
                        detailLoading = false;
                        Log.w(TAG, "season detail failed: season_id=" + seasonId
                                + " reason=" + reason);
                        toast(R.string.load_failed, reason);
                    }
                });
            }
        });
    }

    // ------------------------------------------------------------------ 视觉资源

    /**
     * 官方 0x7f080603（tab item 焦点底）：focused = grey_white 实底圆角 26.67px
     * （0x7f070379 item 高 → 全圆 pill）；默认 = 透明。程序化构建（GM-027 写界
     * 不含新 drawable 文件）。
     */
    private static Drawable buildFocusPillDrawable(Context context) {
        StateListDrawable states = new StateListDrawable();
        GradientDrawable focused = new GradientDrawable();
        focused.setShape(GradientDrawable.RECTANGLE);
        focused.setColor(ContextCompat.getColor(context, R.color.grey_white));
        focused.setCornerRadius(dp(context, 17.78f)); // 26.67px ÷1.5
        states.addState(new int[]{android.R.attr.state_focused}, focused);
        GradientDrawable normal = new GradientDrawable();
        normal.setShape(GradientDrawable.RECTANGLE);
        normal.setColor(Color.TRANSPARENT);
        states.addState(new int[]{}, normal);
        return states;
    }

    /**
     * 官方 0x7f080485（选中下划线底）：渐变 #fe4f78→#ff6473 angle 135
     * （→GradientDrawable BR_TL），圆角 4.27px→2.85dp。
     */
    private static Drawable buildUnderlineDrawable(Context context) {
        GradientDrawable line = new GradientDrawable();
        line.setShape(GradientDrawable.RECTANGLE);
        line.setOrientation(GradientDrawable.Orientation.BR_TL);
        line.setColors(new int[]{0xFFFE4F78, 0xFFFF6473});
        line.setCornerRadius(dp(context, 2.85f)); // 4.27px ÷1.5
        return line;
    }

    private int dp(float value) {
        return dp(getContext(), value);
    }

    private static int dp(Context context, float value) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, value, context.getResources().getDisplayMetrics()));
    }

    private void toast(int resId) {
        Toast.makeText(getContext(), getContext().getString(resId), Toast.LENGTH_SHORT).show();
    }

    private void toast(int resId, @Nullable String detail) {
        Toast.makeText(getContext(),
                getContext().getString(resId, detail == null ? "" : detail),
                Toast.LENGTH_SHORT).show();
    }
}
