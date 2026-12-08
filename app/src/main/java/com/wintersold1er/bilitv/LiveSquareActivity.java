package com.wintersold1er.bilitv;

import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.Toast;

import androidx.annotation.Nullable;

import java.util.List;

/**
 * 直播广场页（G5-02 修复：官方 LiveSquareActivity / blrouter /livesquare 对应）。
 *
 * <p>入口：「我的」页（个人中心）VIP 卡「直播广场」按钮（官方 MainMyFragment
 * → LiveJumpHelper.jumpLiveSquareCompat 的代码级证据，见 replica-audit5
 * REMAINING-GAPS4.md G5-02）。</p>
 *
 * <p>数据：{@link BiliClient#fetchLiveRooms}（匿名 area/getRoomList，按在线人气
 * 排序，每页 20 条）。风控约束：最多拉取 {@value #MAX_LIVE_PAGES} 页——
 * {@link FeedPage} 滚到底自动翻页时，第 {@value #MAX_LIVE_PAGES} 页起 hasNext
 * 恒为 false，不再发起新请求。</p>
 *
 * <p>卡片 CENTER → {@link PlayerActivity} live_room_id（现有直播播放分支，
 * 与 {@code MainActivity.playLive} 同契约）。空态/失败态由 FeedPage 内建
 * state 覆盖层处理（含可聚焦重试按钮）。</p>
 */
public class LiveSquareActivity extends ScaledActivityBase {

    /** 风控：房间列表最多拉取 2 页（每页 20 条）。 */
    private static final int MAX_LIVE_PAGES = 2;

    private FeedPage<LiveRoom> liveFeed;

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentViewScaled(R.layout.activity_live_square);

        findViewById(R.id.btn_live_back).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                finish();
            }
        });

        FrameLayout body = findViewById(R.id.live_square_body);
        liveFeed = new FeedPage<LiveRoom>(this,
                new FeedPage.Loader<LiveRoom>() {
                    @Override
                    public void fetch(final int page, FeedPage.PageCallback<LiveRoom> cb) {
                        BiliClient.fetchLiveRooms(0, page, new BiliClient.Callback<List<LiveRoom>>() {
                            @Override
                            public void onSuccess(List<LiveRoom> rooms) {
                                // 风控：仅前 MAX_LIVE_PAGES 页声明 hasNext，之后停止翻页。
                                cb.onResult(rooms, page < MAX_LIVE_PAGES);
                                if (page == 1) {
                                    // 首页数据落地后把焦点放到第一张卡（遥控可操作）。
                                    // 延迟一帧+：onResult 时 RecyclerView 尚未完成布局，
                                    // 立即 focusFirstItem 会 findViewByPosition(0)==null，
                                    // 焦点滞留顶栏返回按钮；postDelayed 保证布局已完成。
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
                        return new LiveAdapter(callback);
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