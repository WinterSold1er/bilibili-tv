package com.wintersold1er.bilitv;

import android.content.Context;
import android.graphics.Typeface;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.List;

/**
 * fix-live-follow-hist L-2：直播广场左侧分区组 rail 适配器（官方 mGroupRv）。
 *
 * <p>焦点语义与在追页左竖 tab 一致（官方 rv_left 独立焦点组）：焦点即选中，
 * D-pad 移动落焦触发 {@link OnFocusChangeListener}；触摸模式点击不获焦不切换
 * （B-2 同类根因）→ 同时挂 {@link View.OnClickListener}：点击 requestFocus()
 * + 切换（X-1/B-2 统一修复）。</p>
 *
 * <p>fix-live-group-cascade（verify-v32 测3/测5 根因）：{@link #select(int)}
 * 原整体 {@code notifyDataSetChanged()} 会重绑全部 rail item——持焦子 View
 * （tv_group_name）被回收后 RecyclerView 焦点恢复把焦点交给另一 rail item，
 * 其 {@code onFocusChange(hasFocus=true)} 再次触发 {@code select()} →
 * 二次 {@code onGroupSelect} → {@code FeedPage.reload()}（一次用户操作双 fetch，
 * rail 选中态与列表数据不一致）。现改为「程序化选中守卫 + 只重绑新旧两项」：
 * ① {@code notifyItemChanged(old)+notifyItemChanged(new)} 就地重绑，持焦 View
 * 实例不变、不丢焦，焦点链天然打断；② {@code settingSelection} 守卫在重绑窗口
 * 内忽略焦点回调的二次 select。目标：一次用户操作只产生一次 onGroupSelect。</p>
 */
public class LiveGroupAdapter extends RecyclerView.Adapter<RecyclerView.ViewHolder> {

    /** 分区组选中回调（主线程）。 */
    public interface OnGroupSelect {
        void onGroupSelect(LiveAreaClient.Group group, int index);
    }

    private final List<LiveAreaClient.Group> groups = new ArrayList<>();
    private final OnGroupSelect listener;
    private final int itemGap;
    private int selected = 0;

    /**
     * fix-live-group-cascade：程序化选中守卫。select() 重绑窗口内置 true——
     * 该窗口内由重绑/焦点恢复引发的 onFocusChange 不再触发二次 select
     * （级联打断守卫之一；另一道是 select() 只重绑新旧两项、不动持焦 View）。
     */
    private boolean settingSelection = false;

    public LiveGroupAdapter(Context context, OnGroupSelect listener) {
        this.listener = listener;
        this.itemGap = context.getResources()
                .getDimensionPixelSize(R.dimen.follow_tab_gap);
    }

    /** 整体替换分区组列表（调用方已前置「全部推荐」）。 */
    public void setGroups(List<LiveAreaClient.Group> list) {
        groups.clear();
        if (list != null) {
            groups.addAll(list);
        }
        selected = 0;
        notifyDataSetChanged();
    }

    @Override
    public int getItemCount() {
        return groups.size();
    }

    static class Holder extends RecyclerView.ViewHolder {
        final View root;
        final TextView name;
        final View indicator;

        Holder(@NonNull View v) {
            super(v);
            root = v;
            name = v.findViewById(R.id.tv_group_name);
            indicator = v.findViewById(R.id.tv_group_indicator);
        }
    }

    @NonNull
    @Override
    public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View v = LayoutInflater.from(parent.getContext())
                .inflate(R.layout.item_live_group, parent, false);
        return new Holder(v);
    }

    @Override
    public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
        final LiveAreaClient.Group group = groups.get(position);
        final int index = position;
        Holder h = (Holder) holder;
        h.name.setText(group.name == null ? "" : group.name);
        boolean isSel = index == selected;
        h.root.setSelected(isSel);
        // P1-4 官方 bl/bp1.smali bind 同款选中视觉：选中 = 文字 black+bold +
        // 指示条 VISIBLE（选中底由 root 的 bg_group_selected selector 呈现）；
        // 非选中 = grey_70 normal + 指示条 INVISIBLE。官方 item 无焦点描边。
        h.name.setTextColor(androidx.core.content.ContextCompat.getColor(
                h.name.getContext(), isSel ? android.R.color.black : R.color.grey_70));
        h.name.setTypeface(Typeface.DEFAULT, isSel ? Typeface.BOLD : Typeface.NORMAL);
        h.indicator.setVisibility(isSel ? View.VISIBLE : View.INVISIBLE);

        // item 间距：首项无 topMargin，其余 itemGap（与在追页 tab pitch 同款）。
        ViewGroup.LayoutParams lp = h.root.getLayoutParams();
        if (lp instanceof RecyclerView.LayoutParams) {
            ((RecyclerView.LayoutParams) lp).topMargin = index > 0 ? itemGap : 0;
            h.root.setLayoutParams(lp);
        }

        // 焦点即选中（D-pad 语义）：P1-4 焦点移挂 tv_group_name——marquee 仅在
        // TextView 自身获焦时原生触发（官方靠 MarqueeTextView.isFocused() override
        // 模拟父组焦点；我方不新增自定义 View 类）；root 改不可聚焦容器。
        h.name.setOnFocusChangeListener(new View.OnFocusChangeListener() {
            @Override
            public void onFocusChange(View v, boolean hasFocus) {
                // fix-live-group-cascade：焦点即选中仅在「非程序化选中窗口」生效。
                // settingSelection=true 期间的焦点事件来自 select() 自身的重绑/
                // 焦点恢复（或同帧级联），忽略之——否则一次用户操作触发二次
                // onGroupSelect → FeedPage.reload()（双 fetch、状态不一致）。
                if (hasFocus && !settingSelection) {
                    select(index);
                }
            }
        });
        // X-1/B-2：触摸模式点击死区（指示条/gap）不获焦 → 显式落焦文字 + 切换。
        h.root.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (!h.name.hasFocus()) {
                    h.name.requestFocus();
                }
                select(index);
            }
        });
    }

    /**
     * fix-live-group-cascade：选中切换。原 {@code notifyDataSetChanged()} 整体
     * 重绑会回收持焦子 View（tv_group_name），RecyclerView 焦点恢复把焦点交给
     * 另一 rail item → 其 onFocusChange 再次 select() → 二次 onGroupSelect →
     * FeedPage.reload()（一次操作双 fetch）。现只重绑新旧两个 item：持焦 View
     * 实例不变、不丢焦（就地重绑不清焦点），焦点链天然打断；settingSelection
     * 守卫覆盖重绑窗口内的同步焦点回调（双重保险）。
     */
    private void select(int index) {
        if (index == selected || index < 0 || index >= groups.size()) {
            return;
        }
        final int old = selected;
        selected = index;
        settingSelection = true;
        try {
            if (old >= 0 && old < groups.size() && old != index) {
                notifyItemChanged(old);
            }
            notifyItemChanged(index);
        } finally {
            settingSelection = false;
        }
        if (listener != null) {
            listener.onGroupSelect(groups.get(index), index);
        }
    }
}