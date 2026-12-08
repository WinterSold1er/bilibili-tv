package com.wintersold1er.bilitv;

import android.content.Intent;
import android.os.Bundle;
import android.util.Log;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.Toast;

import androidx.annotation.Nullable;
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
 * 「全部推荐」parent_area_id=0）+ 右侧 mCardListRv 卡片网格（{@link FeedPage}
 * 6 列，marginLeft 14.93dp）。切换左侧分组 → {@link FeedPage#reload()} 以对应
 * parent_area_id 重载（FeedPage 代际守卫防旧回调串页）。</p>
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
        liveFeed.reload();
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

    /** 与 MainActivity.playLive 同契约：live_room_id > 0 → PlayerActivity 直播分支。 */
    private void playLive(@Nullable LiveRoom room) {
        if (room == null || room.roomid <= 0) {
            Toast.makeText(this, "房间信息不完整，无法播放", Toast.LENGTH_SHORT).show();
            return;
        }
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