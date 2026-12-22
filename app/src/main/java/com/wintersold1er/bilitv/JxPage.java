package com.wintersold1er.bilitv;

import android.content.Context;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.TextView;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import com.bumptech.glide.Glide;
import java.util.ArrayList;
import java.util.List;

/**
 * jxpage-p1：精选页 R-01 sections 复刻（官方 off_12_jx.xml 纵向结构 1:1）。
 *
 * <p>官方结构（dump 1184x720，recycler_view [0,102][1184,720] 纵向列表）：
 * <ul>
 *   <li>双图行 llTwoPicture [43,120][980,386] 937x266：双图卡 458x260（间距 15），
 *       标题叠层 view_title 53px + tv_cover_title，cmv_tag 角标 76x21，时长角标 33x16；</li>
 *   <li>历史行 y396-539（高 143）：JxHistoryBlock（入口卡 + 横滑历史卡，GM-025 组件复用）；</li>
 *   <li>分区 sections：分区标题 tv_module_title 81x29（x=43）+ 单列行卡 346x91（pitch 96=91+5）。</li>
 * </ul>
 *
 * <p>画布换算（calib-p1 统一口径）：官方 dump px == 官方 1024 桶 px == 画布 px（×1.0）；
 * dp/sp = dump px ÷1.5。详见 dimens.xml jx_banner_* 、jx_section_* 、jx_hist_* 。</p>
 *
 * <p>数据映射（现有接口；官方 banner/分区内容无公开拉取 API，任务允许「可用现有接口，
 * 不可用时按官方空态」）：popular p1 → 双图行（前 2 条）+「为你推荐」行卡（其余），
 * 触底加载 p2（分页 ≤2）；rcmd → 「大家都在看」行卡。全部请求经 HomeFetchGate ≥2s 串行风控。
 * 失败/空 → 官方空态（可点重试行卡）；双图行无数据时保留卡结构（占位卡，不可聚焦）。</p>
 *
 * <p>焦点语义：双图卡/历史卡/分区行卡 focusable，CENTER → 播放/历史页/登录；
 * 焦点样式 = 全站 bg_card_focus 白描边 + 封面 1.05 + 副标替换提示（同 HomeRowAdapter 约定）。
 * 实现 PageController（start/isAtTop），不影响 MainActivity 14-tab 体系与其他页。</p>
 */
public class JxPage extends FrameLayout implements PageController {

    /** 精选页回调：卡片播放 + 历史块三回调（由 MainActivity 注入现有链路）。 */
    public interface Callbacks {
        void onPlayCard(Models.VideoCard card);

        void onOpenHistory();

        void onNeedLogin();

        void onPlayHistory(Models.HistoryItem item);
    }

    // ---- 扁平 item 类型（官方 recycler_view 纵向流） ----
    private static final int T_BANNER = 0;   // 双图行
    private static final int T_HISTORY = 1;  // 历史记录块（JxHistoryBlock）
    private static final int T_HEADER = 2;   // 分区标题（tv_module_title）
    private static final int T_ROW = 3;      // 分区单列行卡（346x91 换算）
    private static final int T_EMPTY = 4;    // 分区空态/失败重试行

    private static final int SEC_POPULAR = 0;
    private static final int SEC_RCMD = 1;

    private static final class Item {
        final int type;
        final int section;                 // -1 无；0=popular；1=rcmd
        final String title;                // 分区标题文案
        final Models.VideoCard card;       // 行卡数据
        final boolean failed;              // 空态行：true=加载失败（可重试）

        Item(int type) {
            this(type, -1, null, null, false);
        }

        Item(int type, int section, String title, Models.VideoCard card, boolean failed) {
            this.type = type;
            this.section = section;
            this.title = title;
            this.card = card;
            this.failed = failed;
        }
    }

    private final RecyclerView rv;
    private final JxAdapter adapter;
    private final JxHistoryBlock histBlock;
    private final Callbacks callbacks;
    private final List<Item> items = new ArrayList<>();
    private ViewGroup historySlot;

    // ---- 数据状态 ----
    private final List<Models.VideoCard> bannerCards = new ArrayList<>();
    private final List<Models.VideoCard> popularRows = new ArrayList<>();
    private final List<Models.VideoCard> rcmdRows = new ArrayList<>();
    private boolean popularLoaded;
    private boolean popularHasNext;
    private boolean popularFailed;
    private boolean rcmdLoaded;
    private boolean rcmdFailed;
    private int popularPage;

    public JxPage(Context context, Callbacks callbacks) {
        super(context);
        this.callbacks = callbacks;

        rv = new RecyclerView(context);
        rv.setId(View.generateViewId());
        rv.setLayoutManager(new LinearLayoutManager(context));
        rv.setClipToPadding(false);
        rv.setPadding(0, 0, 0, dp(context, 16f));
        adapter = new JxAdapter();
        rv.setAdapter(adapter);
        addView(rv, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
        // P2-⑨ 同口径：精选页内容容器不得成为焦点落点。RecyclerView 默认可持焦
        // （5560 实测 rv focused=true 而卡片无焦；focusFirstIfNeeded 的 firstFocusable(rv)
        // 旧实现也会把容器自身当补位目标 → 死焦点）。显式关闭：补位/几何寻焦直接落
        // 具体卡片；容器只负责滚动（scroll-to-focus 与容器焦点位无关）。
        rv.setFocusable(false);
        rv.setFocusableInTouchMode(false);

        // 历史块（GM-025 组件复用；作为纵向流第 2 个 item，官方位于双图行之后）。
        histBlock = new JxHistoryBlock(context, new JxHistoryBlock.Callbacks() {
            @Override
            public void onOpenHistory() {
                callbacks.onOpenHistory();
            }

            @Override
            public void onNeedLogin() {
                callbacks.onNeedLogin();
            }

            @Override
            public void onPlayHistory(Models.HistoryItem item) {
                callbacks.onPlayHistory(item);
            }
        });

        // 触底加载：「为你推荐」末行可见且 hasNext 且分页 <2 → 拉 p2（分页 ≤2 风控）。
        rv.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override
            public void onScrolled(@NonNull RecyclerView v, int dx, int dy) {
                if (dy <= 0) {
                    return;
                }
                if (!popularLoaded || !popularHasNext || popularPage >= 2) {
                    return;
                }
                LinearLayoutManager lm = (LinearLayoutManager) v.getLayoutManager();
                if (lm == null || items.isEmpty()) {
                    return;
                }
                int last = lm.findLastVisibleItemPosition();
                if (last < items.size() - 1) {
                    return;
                }
                Item bottom = items.get(last);
                if (bottom.type == T_ROW && bottom.section == SEC_POPULAR) {
                    loadPopular(popularPage + 1);
                }
            }
        });
    }

    /** MainActivity selectTab 经此引用每次选中刷新历史块（5min TTL + 风控）。 */
    public JxHistoryBlock getHistoryBlock() {
        return histBlock;
    }

    @Override
    public void start() {
        bannerCards.clear();
        popularRows.clear();
        rcmdRows.clear();
        popularLoaded = popularHasNext = popularFailed = false;
        rcmdLoaded = rcmdFailed = false;
        popularPage = 0;
        rebuildItems();
        loadPopular(1);
        loadRcmd();
    }

    @Override
    public boolean isAtTop() {
        return rv.computeVerticalScrollOffset() == 0;
    }

    /** 官方 BACK → go2Top：精选纵向 sections 流回到 position 0。 */
    @Override
    public void scrollToTop() {
        rv.scrollToPosition(0);
    }

    /** focus-nav-fix：卡内容容器 = 纵向 sections 流 RecyclerView（双图行/历史块/
     *  分区标题/行卡/空态行同容器；按 item type 区分横向邻卡语义，见
     *  {@link #isSingleColumnCardFocus(View)}）。 */
    @Override
    public View getFeedContainer() {
        return rv;
    }

    /**
     * focus-nav-fix：精选页纵向流「单列卡」横向焦点判定——按持焦视图所在 item
     * type 区分：
     * <ul>
     *   <li>T_ROW（分区单列行卡 346x91）/ T_EMPTY（空态/重试行）：无横向邻卡 →
     *       消费 LEFT/RIGHT 保持焦点（旧 id 白名单漏判 jx_section_row_root 的
     *       同族缺陷修复点）；</li>
     *   <li>T_HISTORY（历史块）：块内为横滑流（入口卡 + 历史卡 ×N）。有历史卡时
     *       保留几何横移（入口 ↔ 历史卡）；未登录/空历史（仅入口卡，无邻卡）时
     *       消费——否则入口卡 RIGHT 被几何搜索抛出页外（integrator10 同族）；</li>
     *   <li>T_BANNER（双图行）：双卡并排有横向邻卡 → 不消费（几何横移保留）；</li>
     *   <li>T_HEADER（分区标题）：不可聚焦，理论不触达 → 不消费。</li>
     * </ul>
     */
    @Override
    public boolean isSingleColumnCardFocus(View focused) {
        if (focused == null) {
            return false;
        }
        // 持焦视图上溯至 rv 直接子视图（item 根），再取 adapter 位置定 item type。
        View cur = focused;
        while (cur != null && cur.getParent() != rv) {
            if (!(cur.getParent() instanceof View)) {
                return false;
            }
            cur = (View) cur.getParent();
        }
        if (cur == null || cur.getParent() != rv) {
            return false; // 不在 rv 子树内
        }
        int pos = rv.getChildAdapterPosition(cur);
        if (pos == RecyclerView.NO_POSITION || pos < 0 || pos >= items.size()) {
            return false;
        }
        switch (items.get(pos).type) {
            case T_ROW:
            case T_EMPTY:
                return true;
            case T_HISTORY:
                return !histBlock.hasHorizontalNeighbor();
            default:
                return false;
        }
    }

    // ---------------------------------------------------------------- 数据加载

    private void loadPopular(final int page) {
        HomeFetchGate.run(new Runnable() {
            @Override
            public void run() {
                BiliClient.fetchPopular(page, new BiliClient.Callback<Models.PopularData>() {
                    @Override
                    public void onSuccess(Models.PopularData data) {
                        List<Models.VideoCard> list = data == null ? null : data.list;
                        if (list == null || list.isEmpty()) {
                            // p1 空 → 官方空态；p2 空 → 仅不再 hasNext。
                            popularLoaded = true;
                            popularFailed = false;
                            popularHasNext = false;
                            if (page == 1) {
                                bannerCards.clear();
                                popularRows.clear();
                            }
                        } else {
                            if (page == 1) {
                                bannerCards.clear();
                                int n = Math.min(2, list.size());
                                for (int i = 0; i < n; i++) {
                                    bannerCards.add(list.get(i));
                                }
                                popularRows.clear();
                                for (int i = n; i < list.size(); i++) {
                                    popularRows.add(list.get(i));
                                }
                            } else {
                                popularRows.addAll(list);
                            }
                            popularLoaded = true;
                            popularFailed = false;
                            popularHasNext = list.size() >= 20;
                            popularPage = page;
                        }
                        rebuildItems();
                    }

                    @Override
                    public void onError(String reason) {
                        popularFailed = true;
                        popularLoaded = false;
                        rebuildItems();
                    }
                });
            }
        });
    }

    private void loadRcmd() {
        HomeFetchGate.run(new Runnable() {
            @Override
            public void run() {
                BiliClient.fetchRcmd(1, new BiliClient.Callback<Models.RcmdData>() {
                    @Override
                    public void onSuccess(Models.RcmdData data) {
                        List<Models.VideoCard> list = data == null ? null : data.item;
                        rcmdRows.clear();
                        if (list != null) {
                            // G-04：rcmd 流混入的广告卡（goto=ad / business_info.is_ad=true，
                            // 顶层 bvid/pic/title/duration/owner/stat 全空）入列前过滤——
                            // filterPlayableCards 返回保序新列表，不就地修改接口返回值；
                            // 全部被滤空时 addSection 走既有空态行，不白屏、无死焦点位。
                            rcmdRows.addAll(filterPlayableCards(list));
                        }
                        rcmdLoaded = true;
                        rcmdFailed = false;
                        rebuildItems();
                    }

                    @Override
                    public void onError(String reason) {
                        rcmdFailed = true;
                        rcmdLoaded = false;
                        rebuildItems();
                    }
                });
            }
        });
    }

    /** G-04 可播性判定（口径与 MainActivity.isPlayableCard 逐字一致）：可播卡 = bvid 非空
     *  且（标题 或 封面非空）。rcmd 流混入的广告卡（goto=ad / business_info.is_ad=true）
     *  顶层字段全空，由此剔除；官方 TV 端广告走独立广告基础设施自渲染、不会出现空卡，
     *  我方无广告渲染，过滤即正确处置——不以 business_info 硬造广告卡。 */
    private static boolean isPlayableCard(@Nullable Models.VideoCard c) {
        return c != null && !TextUtils.isEmpty(c.bvid)
                && (!TextUtils.isEmpty(c.title) || !TextUtils.isEmpty(c.pic));
    }

    /** G-04 过滤：返回保序新列表，剔除 null 项与不可播卡（广告卡/空卡）；
     *  入参 null 返回空列表（调用方 loadRcmd 已判空，此为防御）。 */
    private static List<Models.VideoCard> filterPlayableCards(List<Models.VideoCard> items) {
        if (items == null) {
            return new ArrayList<>();
        }
        List<Models.VideoCard> out = new ArrayList<>(items.size());
        for (Models.VideoCard c : items) {
            if (isPlayableCard(c)) {
                out.add(c);
            }
        }
        return out;
    }

    // ---------------------------------------------------------------- item 流组装

    private void rebuildItems() {
        items.clear();
        items.add(new Item(T_BANNER));
        items.add(new Item(T_HISTORY));
        addSection(SEC_POPULAR, getContext().getString(R.string.jx_section_popular));
        addSection(SEC_RCMD, getContext().getString(R.string.jx_section_rcmd));
        adapter.notifyDataSetChanged();
        focusFirstIfNeeded();
    }

    /**
     * 数据到达后焦点补位：切 tab 时 start() 内数据未加载、无可聚焦卡 → 焦点悬空
     * （无焦点或落在 activity root）。数据/空态重建后若焦点仍悬空，补到第一个可聚焦卡
     * （双图卡/历史入口/行卡），与全站「内容区首个可见卡」焦点落位链约定一致；
     * 焦点已在 tab 行或内容卡上时不抢占。
     *
     * <p>P2-④：焦点有效性必须用窗口级判定（getRootView().findFocus()）——旧实现用本页
     * findFocus()，页作用域看不到页外焦点（tab 行/其它页），把「当前焦点不在本页」误判
     * 为 vacant → 切页后抢走焦点（与本方法注释「焦点已在 tab 行或内容卡上时不抢占」
     * 矛盾）。有效性口径与 MainActivity.isValidFocus 一致：null/root/滚动容器自身持焦/
     * 未挂载/不可见/不可聚焦 = vacant（N/A，才收敛）；任何其它有效焦点（tab 行/本页卡/
     * 其它页残留卡）= 不抢占。时序：post 于当前消息后运行；RecyclerView 焦点恢复
     * （mPreserveFocusAfterLayout）与旧视图 detach 在布局中完成——焦点卡随重建回收时
     * 恢复落到同位置新卡（有效 → 不抢占），恢复失败（列表变空/缩短）→ NONE = vacant
     * → 收敛到首卡。</p>
     */
    private void focusFirstIfNeeded() {
        post(new Runnable() {
            @Override
            public void run() {
                if (!isShown()) {
                    return;
                }
                // P2-④：窗口级焦点（等价 Activity.getCurrentFocus：DecorView.findFocus），
                // 不再用页作用域 findFocus()。
                View focused = getRootView().findFocus();
                if (!isFocusVacant(focused)) {
                    return;
                }
                View first = firstFocusable(rv);
                if (first != null) {
                    requestFocusForPlace(first);
                }
            }
        });
    }

    /**
     * P2-④：焦点 vacant 判定（MainActivity.isValidFocus 口径，窗口级）：
     * null/未挂载/不可见/不可聚焦/root 自身/滚动容器自身持焦 → vacant（N/A，允许收敛
     * 到本页首卡）；任何其它有效焦点（tab 行/本页卡/其它页残留卡）→ 不 vacant，不抢占。
     * integration12 语义保留：本页 rv 容器持焦等价悬空（rv 已显式去焦，此处为防御）。
     */
    private boolean isFocusVacant(@Nullable View focused) {
        if (focused == null || !focused.isAttachedToWindow() || !focused.isShown()
                || !focused.isFocusable()) {
            return true;
        }
        if (focused == getRootView() || focused == rv) {
            return true;
        }
        // 滚动容器自身持焦 = 无效（MainActivity integration12 同口径：容器持焦 = 焦点
        // 分发异常，需重放到具体卡；亦覆盖 jx_hist_rv/其它页容器残留的死焦点）。
        return focused instanceof RecyclerView
                || focused instanceof android.widget.ScrollView
                || focused instanceof android.widget.HorizontalScrollView;
    }

    /** 触摸模式感知 requestFocus（5557 redroid 触摸模式窗口：仅 focusable 拿不到焦；
     *  MainActivity.requestFocusForPlace 同口径）。 */
    private static void requestFocusForPlace(View target) {
        if (target == null) {
            return;
        }
        if (target.isInTouchMode() && !target.isFocusableInTouchMode()) {
            target.setFocusableInTouchMode(true);
        }
        if (!target.requestFocus()) {
            target.requestFocusFromTouch();
        }
    }

    /**
     * 深度优先找第一个「可见 + 可聚焦 + 可点击 + 非滚动容器」的具体控件（焦点补位用；
     * MainActivity.findFirstFocusableCard 同严格口径）。P2-④ 配套：旧实现直接返回
     * focusable 的滚动容器——双图行无数据时会返回历史块内 jx_hist_rv 容器（死焦点，
     * OK no-op）；滚动容器一律只递归其子视图。
     */
    private static View firstFocusable(View v) {
        if (v == null || v.getVisibility() != View.VISIBLE) {
            return null;
        }
        if (v instanceof RecyclerView || v instanceof android.widget.ScrollView
                || v instanceof android.widget.HorizontalScrollView) {
            // 滚动容器自身不可落焦（持焦 = CENTER no-op / 焦点分发异常）：仅递归子视图。
            if (v instanceof ViewGroup) {
                ViewGroup g = (ViewGroup) v;
                for (int i = 0; i < g.getChildCount(); i++) {
                    View r = firstFocusable(g.getChildAt(i));
                    if (r != null) {
                        return r;
                    }
                }
            }
            return null;
        }
        if (v.isFocusable() && v.isClickable()) {
            return v;
        }
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) {
                View r = firstFocusable(g.getChildAt(i));
                if (r != null) {
                    return r;
                }
            }
        }
        return null;
    }

    private void addSection(int section, String title) {
        items.add(new Item(T_HEADER, section, title, null, false));
        List<Models.VideoCard> rows = section == SEC_POPULAR ? popularRows : rcmdRows;
        boolean failed = section == SEC_POPULAR ? popularFailed : rcmdFailed;
        boolean loaded = section == SEC_POPULAR ? popularLoaded : rcmdLoaded;
        if (rows.isEmpty()) {
            // 未加载完成 → 仅标题（结构先行）；失败 → 重试行；空 → 官方空态行。
            if (failed) {
                items.add(new Item(T_EMPTY, section, null, null, true));
            } else if (loaded) {
                items.add(new Item(T_EMPTY, section, null, null, false));
            }
        } else {
            for (Models.VideoCard card : rows) {
                items.add(new Item(T_ROW, section, null, card, false));
            }
        }
    }

    // ---------------------------------------------------------------- Adapter

    private final class JxAdapter extends RecyclerView.Adapter<RecyclerView.ViewHolder> {
        private final LayoutInflater inflater = LayoutInflater.from(getContext());

        @Override
        public int getItemViewType(int position) {
            return items.get(position).type;
        }

        @Override
        public int getItemCount() {
            return items.size();
        }

        @NonNull
        @Override
        public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            switch (viewType) {
                case T_BANNER:
                    return new BannerHolder(
                            inflater.inflate(R.layout.item_jx_banner_row, parent, false));
                case T_HISTORY:
                    // 官方历史行与双图行底间距 10px：RecyclerView item margin 语义不保证 →
                    // 用 slot 容器 paddingTop 承载（item_jx_history_slot.xml）。
                    if (historySlot == null) {
                        historySlot = (ViewGroup) inflater.inflate(
                                R.layout.item_jx_history_slot, parent, false);
                    }
                    if (histBlock.getParent() == null) {
                        histBlock.setLayoutParams(new FrameLayout.LayoutParams(
                                LayoutParams.MATCH_PARENT,
                                getResources().getDimensionPixelSize(
                                        R.dimen.jx_hist_block_h)));
                        historySlot.addView(histBlock);
                    }
                    return new RecyclerView.ViewHolder(historySlot) {
                    };
                case T_HEADER:
                    return new HeaderHolder(
                            inflater.inflate(R.layout.item_jx_section_header, parent, false));
                case T_ROW:
                    return new RowHolder(
                            inflater.inflate(R.layout.item_jx_section_row, parent, false));
                default:
                    return new EmptyHolder(
                            inflater.inflate(R.layout.item_jx_section_empty, parent, false));
            }
        }

        @Override
        public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
            Item item = items.get(position);
            if (holder instanceof BannerHolder) {
                ((BannerHolder) holder).bind();
            } else if (holder instanceof HeaderHolder) {
                ((HeaderHolder) holder).title.setText(item.title);
            } else if (holder instanceof RowHolder) {
                ((RowHolder) holder).bind(item.card);
            } else if (holder instanceof EmptyHolder) {
                ((EmptyHolder) holder).bind(item);
            }
        }
    }

    /** 双图行：双图卡 458x260（官方 llTwoPicture）；无数据 → 占位卡（结构保留，不可聚焦）。 */
    private final class BannerHolder extends RecyclerView.ViewHolder {
        private final FrameLayout card1;
        private final FrameLayout card2;
        private final ImageView cover1;
        private final ImageView cover2;
        private final TextView title1;
        private final TextView title2;
        private final TextView tag1;
        private final TextView tag2;
        private final TextView dur1;
        private final TextView dur2;

        BannerHolder(View v) {
            super(v);
            card1 = v.findViewById(R.id.jx_banner_card1);
            card2 = v.findViewById(R.id.jx_banner_card2);
            cover1 = v.findViewById(R.id.jx_banner_cover1);
            cover2 = v.findViewById(R.id.jx_banner_cover2);
            title1 = v.findViewById(R.id.jx_banner_title1);
            title2 = v.findViewById(R.id.jx_banner_title2);
            tag1 = v.findViewById(R.id.jx_banner_tag1);
            tag2 = v.findViewById(R.id.jx_banner_tag2);
            dur1 = v.findViewById(R.id.jx_banner_dur1);
            dur2 = v.findViewById(R.id.jx_banner_dur2);
        }

        void bind() {
            bindCard(cover1, title1, tag1, dur1, card1, slot(0));
            bindCard(cover2, title2, tag2, dur2, card2, slot(1));
        }

        private Models.VideoCard slot(int i) {
            return i < bannerCards.size() ? bannerCards.get(i) : null;
        }

        private void bindCard(final ImageView cover, final TextView title, final TextView tag,
                              final TextView dur, final FrameLayout card,
                              final Models.VideoCard data) {
            if (data == null) {
                // 占位卡：结构保留（XML 断言），不可聚焦避免死焦点位。
                Glide.with(cover).clear(cover);
                // reviewer-22 N2：本分支绕过 loadCover（直调 Glide.clear），tag 未经入口
                // 清空——旧 1.2s 重试会把旧封面画到占位卡上。补清 tag（loadCover 的
                // 空 URL 分支入口已 setTag(null)，彼处无需补）。
                cover.setTag(R.id.cover_retry_url_tag, null);
                cover.setTag(R.id.cover_loaded_url_tag, null);
                title.setVisibility(View.GONE);
                tag.setVisibility(View.GONE);
                dur.setVisibility(View.GONE);
                card.setFocusable(false);
                card.setClickable(false);
                card.setOnClickListener(null);
                return;
            }
            card.setFocusable(true);
            card.setFocusableInTouchMode(true); // 5557 触摸模式窗口：仅 focusable 拿不到焦
            card.setClickable(true);
            // 封面统一入口（P3-2 同口径）：normalizeCoverUrl 归一 + loadCover（透明
            // 占位露 ImageView 自身 ph_cover 底 + 圆角 + 失败 1.2s 重试）。
            int radius = getResources().getDimensionPixelSize(R.dimen.cover_radius);
            PgcAdapter.loadCover(cover, cover,
                    PgcAdapter.normalizeCoverUrl(data.pic), radius);
            title.setText(data.title);
            title.setVisibility(View.VISIBLE);
            // cmv_tag：VideoCard 无角标字段 → 保持 GONE（结构保留，不造假数据）。
            tag.setVisibility(View.GONE);
            if (data.duration > 0) {
                dur.setText(HomeRowAdapter.formatDuration(data.duration));
                dur.setVisibility(View.VISIBLE);
            } else {
                dur.setVisibility(View.GONE);
            }
            card.setOnFocusChangeListener(new View.OnFocusChangeListener() {
                @Override
                public void onFocusChange(View v, boolean hasFocus) {
                    float scale = hasFocus ? 1.05f : 1.0f;
                    cover.setScaleX(scale);
                    cover.setScaleY(scale);
                }
            });
            card.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    callbacks.onPlayCard(data);
                }
            });
        }
    }

    private final class HeaderHolder extends RecyclerView.ViewHolder {
        final TextView title;

        HeaderHolder(View v) {
            super(v);
            title = v.findViewById(R.id.jx_section_title);
        }
    }

    /** 分区单列行卡（346x91 换算）；绑定/焦点行为同 HomeRowAdapter（全站约定）。 */
    private final class RowHolder extends RecyclerView.ViewHolder {
        private final View root;
        private final ImageView cover;
        private final TextView marker;
        private final TextView title;
        private final View playIcon;
        private final TextView source;

        RowHolder(View v) {
            super(v);
            root = v.findViewById(R.id.jx_section_row_root);
            cover = v.findViewById(R.id.iv_cover);
            marker = v.findViewById(R.id.iv_marker);
            title = v.findViewById(R.id.tv_title);
            playIcon = v.findViewById(R.id.lv_play);
            source = v.findViewById(R.id.tv_source);
        }

        void bind(final Models.VideoCard card) {
            // 5557 触摸模式窗口：item root 仅 focusable 拿不到焦，补 focusableInTouchMode
            // （与 KeyboardView 键/SearchActivity attach 监听同口径）。
            root.setFocusableInTouchMode(true);
            title.setText(card.title);
            source.setText(HomeRowAdapter.formatSource(card, getContext()));
            source.setTag(card);
            if (card.duration > 0) {
                marker.setText(HomeRowAdapter.formatDuration(card.duration));
                marker.setVisibility(View.VISIBLE);
            } else {
                marker.setVisibility(View.GONE);
            }
            // 封面统一入口（P3-2 同口径）：normalizeCoverUrl 归一 + loadCover（透明
            // 占位露容器 jx_section_cover_frame 的 ph_cover 底 + 圆角 + 失败 1.2s 重试）。
            int radius = getResources().getDimensionPixelSize(R.dimen.cover_radius);
            PgcAdapter.loadCover(root, cover,
                    PgcAdapter.normalizeCoverUrl(card.pic), radius);
            // 焦点态：封面瞬时 1.05 + 副标替换提示文案 + lv_play 显示（同 HomeRowAdapter）。
            root.setOnFocusChangeListener(new View.OnFocusChangeListener() {
                @Override
                public void onFocusChange(View v, boolean hasFocus) {
                    float scale = hasFocus ? 1.05f : 1.0f;
                    cover.setScaleX(scale);
                    cover.setScaleY(scale);
                    playIcon.setVisibility(hasFocus ? View.VISIBLE : View.GONE);
                    Models.VideoCard tagged = source.getTag() instanceof Models.VideoCard
                            ? (Models.VideoCard) source.getTag() : card;
                    source.setText(hasFocus
                            ? getContext().getString(R.string.row_focus_hint)
                            : HomeRowAdapter.formatSource(tagged, getContext()));
                }
            });
            root.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    callbacks.onPlayCard(card);
                }
            });
        }
    }

    /** 分区空态/失败重试行：无内容 → 「暂无内容」；失败 → 「按OK键重试」（CENTER 重拉该分区）。 */
    private final class EmptyHolder extends RecyclerView.ViewHolder {
        private final TextView root;

        EmptyHolder(View v) {
            super(v);
            root = (TextView) v;
        }

        void bind(final Item item) {
            // 5557 触摸模式窗口：仅 focusable 拿不到焦，补 focusableInTouchMode（同口径）。
            root.setFocusableInTouchMode(true);
            root.setText(item.failed
                    ? R.string.jx_retry_hint : R.string.empty);
            root.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    if (!item.failed) {
                        return;
                    }
                    if (item.section == SEC_POPULAR) {
                        popularFailed = false;
                        popularLoaded = false;
                        popularPage = 0;
                        popularRows.clear();
                        bannerCards.clear();
                        rebuildItems();
                        loadPopular(1);
                    } else {
                        rcmdFailed = false;
                        rcmdLoaded = false;
                        rcmdRows.clear();
                        rebuildItems();
                        loadRcmd();
                    }
                }
            });
        }
    }

    private static int dp(Context context, float value) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, value, context.getResources().getDisplayMetrics()));
    }
}
