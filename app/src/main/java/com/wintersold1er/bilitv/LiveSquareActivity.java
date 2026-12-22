package com.wintersold1er.bilitv;

import android.content.Intent;
import android.os.Bundle;
import android.util.Log;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.widget.FrameLayout;
import android.widget.Toast;

import androidx.annotation.Nullable;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.List;

/**
 * 直播广场页（G5-02 修复：官方 LiveSquareActivity / blrouter /livesquare 对应；
 * fix-live-follow-hist L-2/L-3/L-5/X-1 修复）。
 *
 * <p>入口：「我的」页（个人中心）VIP 卡「直播广场」按钮（官方 MainMyFragment
 * → LiveJumpHelper.jumpLiveSquareCompat 的代码级证据，见 replica-audit5
 * REMAINING-GAPS4.md G5-02）。</p>
 *
 * <p>L-2 结构对齐官方 0x7f0c00ea.xml：左侧 mGroupRv 分区组 rail
 * （{@link LiveAreaClient} 公开分区 API + {@link LiveGroupAdapter}，首项
 * 「全部推荐」parent_area_id=0）+ 右侧 mCardListRv 卡片列表。切换左侧分组 →
 * {@link FeedPage#reload()} 以对应 parent_area_id 重载（FeedPage 代际守卫防旧回调串页）。</p>
 *
 * <p>P1-1（audit-visual-gaps2）：mCardListRv 官方为单列纵排行卡（LinearLayoutManager
 * 1 列 + item 345x91.2px 横排卡），我方 FeedPage 默认 6 列竖向网格——经
 * {@link FeedPage#getGrid()} 换 {@link GridLayoutManager}(spanCount=1) 为单列纵排。
 * 不直接用 {@link LinearLayoutManager} 的原因：FeedPage.maybeLoadMore() 仅认
 * GridLayoutManager 才触底翻页（FeedPage.java 在本批禁改清单内、无公开 loadMore
 * API），纯 LMM 会静默丢分页；GridLayoutManager(1) 即 LinearLayoutManager
 * （垂直单列，D-pad 上下/焦点搜索/requestChildFocus 自动滚动行为相同），
 * 单列形态与分页同时成立。列表左右 padding 同步官方 mCardListRv 16px→10.67dp。</p>
 *
 * <p>数据：{@link BiliClient#fetchLiveRooms}（匿名 area/getRoomList，按在线人气
 * 排序，每页 20 条）。风控约束：最多拉取 {@value #MAX_LIVE_PAGES} 页——
 * {@link FeedPage} 滚到底自动翻页时，第 {@value #MAX_LIVE_PAGES} 页起 hasNext
 * 恒为 false，不再发起新请求。</p>
 *
 * <p>L-1/X-1 焦点：开页数据加载后可靠落焦——分区组加载成功即落焦 rail 首项
 * （requestFocus/requestFocusFromTouch + 重试）；直播首页落地后
 * {@link FeedPage#focusFirstItem()}（FeedPage 内已补触摸模式兜底）；
 * 另设 1.8s 总兜底，杜绝开页 FOCUSED: NONE。遥控器 BACK 退出（L-3：
 * 官方无人造返回按钮）。</p>
 *
 * <p>卡片 CENTER → {@link PlayerActivity} live_room_id（现有直播播放分支，
 * 与 {@code MainActivity.playLive} 同契约）。空态/失败态由 FeedPage 内建
 * state 覆盖层处理（含可聚焦重试按钮）。</p>
 *
 * <p>fix-live-group-cascade（verify-v32）：①分组选中级联由
 * {@link LiveGroupAdapter} 内部打断（精确重绑+程序化选中守卫，一次操作一次
 * fetch）；②本页 {@link #dispatchKeyEvent(KeyEvent)} 做末卡 DOWN 钳制——焦点
 * 在最后一张卡时消费 DOWN，不逃入左侧 rail（逃逸曾被级联 select 放大成
 * reload+列表重置，page=2 走不到）。</p>
 */
public class LiveSquareActivity extends ScaledActivityBase {

    private static final String TAG = "BiliTV.LiveSquare";

    /** 风控：房间列表最多拉取 2 页（每页 20 条）。 */
    private static final int MAX_LIVE_PAGES = 2;

    private FrameLayout body;
    private RecyclerView groupRv;
    private LiveGroupAdapter groupAdapter;
    private FeedPage<LiveRoom> liveFeed;

    /** 当前选中分区（parent_area_id；0=全部推荐）。 */
    private int currentAreaId;

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentViewScaled(R.layout.activity_live_square);

        body = findViewById(R.id.live_square_body);
        groupRv = findViewById(R.id.live_group_rv);
        groupRv.setLayoutManager(new LinearLayoutManager(this));
        groupAdapter = new LiveGroupAdapter(this, new LiveGroupAdapter.OnGroupSelect() {
            @Override
            public void onGroupSelect(LiveAreaClient.Group group, int index) {
                onGroupSelected(group);
            }
        });
        groupRv.setAdapter(groupAdapter);

        liveFeed = new FeedPage<LiveRoom>(this,
                new FeedPage.Loader<LiveRoom>() {
                    @Override
                    public void fetch(final int page, final FeedPage.PageCallback<LiveRoom> cb) {
                        BiliClient.fetchLiveRooms(currentAreaId, page, new BiliClient.Callback<List<LiveRoom>>() {
                            @Override
                            public void onSuccess(List<LiveRoom> rooms) {
                                // 风控：仅前 MAX_LIVE_PAGES 页声明 hasNext，之后停止翻页。
                                cb.onResult(rooms, page < MAX_LIVE_PAGES);
                                if (page == 1) {
                                    // L-1：首页数据落地后把焦点放到第一张卡（遥控可操作）。
                                    // 延迟一帧+：onResult 时 RecyclerView 尚未完成布局，
                                    // 立即 focusFirstItem 会 findViewByPosition(0)==null；
                                    // focusFirstItem 内部已带布局重试 + 触摸模式兜底。
                                    body.postDelayed(new Runnable() {
                                        @Override
                                        public void run() {
                                            liveFeed.focusFirstItem();
                                        }
                                    }, 500);
                                }
                            }

                            @Override
                            public void onError(String reason) {
                                cb.onError(reason);
                            }
                        });
                    }
                },
                new FeedPage.AdapterFactory<LiveRoom>() {
                    @Override
                    public FeedAdapter<LiveRoom> create(FeedPage.ItemCallback<LiveRoom> callback) {
                        // L-5：LiveSquareAdapter 带 LIVE/分区角标（LiveAdapter 保持不动）。
                        return new LiveSquareAdapter(callback);
                    }
                },
                new FeedPage.ItemCallback<LiveRoom>() {
                    @Override
                    public void onActivate(LiveRoom room) {
                        playLive(room);
                    }
                });
        liveFeed.setEmptyText(getString(R.string.live_square_empty));
        // P1-1：官方 mCardListRv 单列纵排行卡——FeedPage 默认 GridLayoutManager(6)
        // 经 getGrid() 换 span=1（LinearLayoutManager 子类，垂直单列行为相同；
        // 保 FeedPage.maybeLoadMore 触底翻页，见类 javadoc）。左右 padding 同步
        // 官方 mCardListRv 16px→10.67dp（上下 padding 沿用 FeedPage 构造值）。
        RecyclerView grid = liveFeed.getGrid();
        grid.setLayoutManager(new GridLayoutManager(this, 1));
        int listPadH = getResources().getDimensionPixelSize(R.dimen.live_list_pad_h);
        grid.setPadding(listPadH, grid.getPaddingTop(), listPadH, grid.getPaddingBottom());
        grid.setClipToPadding(false);
        body.addView(liveFeed, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));
        liveFeed.start();

        // L-2：加载真实分区组（失败自动降级内置兜底组），前置「全部推荐」后
        // 落焦 rail 首项（官方 mGroupRv 为入场焦点组）。
        LiveAreaClient.fetchGroups(new LiveAreaClient.GroupsCallback() {
            @Override
            public void onResult(List<LiveAreaClient.Group> groups, boolean fromFallback) {
                if (fromFallback) {
                    Log.w(TAG, "area list degraded to built-in fallback groups");
                }
                List<LiveAreaClient.Group> all = new ArrayList<>();
                all.add(new LiveAreaClient.Group(0, getString(R.string.live_group_all)));
                all.addAll(groups);
                groupAdapter.setGroups(all);
                focusFirstGroupItem(0);
            }
        });

        // L-1/X-1 总兜底：1.8s 后仍无焦点 → rail 首项，再不行 → 首张直播卡。
        body.postDelayed(new Runnable() {
            @Override
            public void run() {
                ensureEntryFocus();
            }
        }, 1800);
    }

    // ---------------------------------------------------------------- 分区组切换

    private void onGroupSelected(LiveAreaClient.Group group) {
        if (group == null || (int) group.id == currentAreaId) {
            return;
        }
        currentAreaId = (int) group.id;
        // reload：代际守卫丢弃在途旧分区回调，立即按新 parent_area_id 拉第 1 页；
        // 首页落地后 loader onSuccess 已负责 focusFirstItem。
        //
        // fix-live-group-cascade：post 延迟一帧执行——本回调可能源自卡片列表
        // 布局中途的焦点恢复（持焦卡被数据重绑 scrap → 框架 rootViewRequestFocus
        // 把焦点交给 rail item → onFocusChange → select）。同步 reload 会在
        // RecyclerView 布局/滚动中途对 grid notifyDataSetChanged →
        // IllegalStateException 崩溃（emulator-5558 实测）。post 使 reload 落在
        // 当前帧遍历完成之后，消除 reentrant notify 窗口；currentAreaId 已同步
        // 更新，延迟读取无竞态。
        body.post(new Runnable() {
            @Override
            public void run() {
                liveFeed.reload();
            }
        });
    }

    // ---------------------------------------------------------------- 焦点兜底

    /** rail 首项落焦（requestFocus 失败 → requestFocusFromTouch；带重试上限）。 */
    private void focusFirstGroupItem(final int attempt) {
        groupRv.postDelayed(new Runnable() {
            @Override
            public void run() {
                // 已有焦点（如直播首卡先落地）不打断——rail 焦点仅作入场兜底。
                if (getCurrentFocus() != null) {
                    return;
                }
                if (groupAdapter.getItemCount() == 0) {
                    return;
                }
                View first = groupRv.getChildAt(0);
                if (first == null) {
                    if (attempt < 5) {
                        focusFirstGroupItem(attempt + 1);
                    }
                    return;
                }
                first.setFocusableInTouchMode(true);
                if (!first.requestFocus()) {
                    first.requestFocusFromTouch();
                }
            }
        }, 100);
    }

    /** 总兜底：窗口仍无焦点时依次尝试 rail 首项 → 首张直播卡。 */
    private void ensureEntryFocus() {
        if (getCurrentFocus() != null) {
            return;
        }
        View firstGroup = groupRv.getChildAt(0);
        if (firstGroup != null) {
            firstGroup.setFocusableInTouchMode(true);
            if (firstGroup.requestFocus() || firstGroup.requestFocusFromTouch()) {
                return;
            }
        }
        liveFeed.focusFirstItem();
    }

    // ---------------------------------------------------------------- 末卡 DOWN 钳制

    /**
     * fix-live-group-cascade（verify-v32 测2-F/测5 根因）：卡片列表末端 DOWN 钳制。
     *
     * <p>焦点在列表最后一张卡时按 DOWN，FocusFinder 会找到左下方 rail 的 item
     * （rail 底部 item 的顶边低于末卡底边，构成合法 DOWN 候选）→ 焦点逃出卡列表
     * 落到 rail → LiveGroupAdapter 级联 select → {@link FeedPage#reload()} 把
     * 列表冲回顶部（page=2 追加被冲掉，用户走不到第 2 页）。Activity#dispatchKeyEvent
     * 位于按键派发链顶端（早于 ViewGroup 树派发与焦点搜索），在此消费该按键可
     * 确定性阻止逃逸：焦点保持末卡。</p>
     *
     * <p>不阻断翻页：{@code FeedPage.maybeLoadMore()} 由「末卡滚入视口」的滚动
     * 事件触发（焦点移到末卡时 GridLayoutManager 滚动即触发），不依赖末卡上的
     * 后续 DOWN；第 2 页到达后 itemCount 增大，末卡判定自然解除，DOWN 恢复通行。
     * {@value #MAX_LIVE_PAGES} 页封顶后（done=true）末卡 DOWN 持续消费——列表
     * 尽头焦点驻留，符合风控上限语义。</p>
     */
    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        if (event.getKeyCode() == KeyEvent.KEYCODE_DPAD_DOWN
                && event.getAction() != KeyEvent.ACTION_UP
                && isFocusOnLastLiveCard()) {
            // 消费 DOWN（含自动重复）：焦点留在末卡，不逃入 rail。
            // ACTION_UP 放行（无焦点副作用）。
            return true;
        }
        return super.dispatchKeyEvent(event);
    }

    /**
     * 焦点是否落在卡片列表的最后一张卡（position == itemCount-1）。
     * 仅用 public API（{@link FeedPage#getGrid()} → {@code RecyclerView#getAdapter()}
     * /{@code getLayoutManager()}），无需改 FeedPage。
     */
    private boolean isFocusOnLastLiveCard() {
        if (liveFeed == null) {
            return false;
        }
        View focused = getCurrentFocus();
        if (focused == null) {
            return false;
        }
        RecyclerView grid = liveFeed.getGrid();
        if (!isViewUnder(focused, grid)) {
            return false;
        }
        RecyclerView.Adapter<?> adapter = grid.getAdapter();
        RecyclerView.LayoutManager lm = grid.getLayoutManager();
        if (adapter == null || !(lm instanceof LinearLayoutManager)) {
            return false;
        }
        int pos = ((LinearLayoutManager) lm).getPosition(focused);
        return pos != RecyclerView.NO_POSITION && pos >= adapter.getItemCount() - 1;
    }

    /** view 是否位于 ancestor 子树内（向上遍历父链）。 */
    private static boolean isViewUnder(View v, ViewGroup ancestor) {
        ViewParent p = v.getParent();
        while (p instanceof View) {
            if (p == ancestor) {
                return true;
            }
            p = p.getParent();
        }
        return false;
    }

    /** 与 MainActivity.playLive 同契约：live_room_id > 0 → PlayerActivity 直播分支。 */
    private void playLive(@Nullable LiveRoom room) {
        if (room == null || room.roomid <= 0) {
            Toast.makeText(this, "房间信息不完整，无法播放", Toast.LENGTH_SHORT).show();
            return;
        }
        // area/getRoomList 无聊天标题/人气文案字段（仅属搜索结果
        // AutoPlayCard 卡片数据，SearchActivity 透传）→ 本入口缺省，
        // PlayerActivity 走本地保底；Room/get_info 同样无此二字段。
        Intent intent = new Intent(this, PlayerActivity.class);
        intent.putExtra(PlayerActivity.EXTRA_LIVE_ROOM_ID, room.roomid);
        intent.putExtra(PlayerActivity.EXTRA_TITLE, room.title);
        startActivity(intent);
    }

    // ---------------------------------------------------------------- 沉浸式

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) {
            enterImmersive();
        }
    }

    /** 与 HistFavBase.enterImmersive 同款：隐藏系统栏（IMMERSIVE_STICKY）。 */
    private void enterImmersive() {
        getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                        | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
    }
}