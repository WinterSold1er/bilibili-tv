package com.wintersold1er.bilitv;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * regionpage-p1：分区管理列表适配器（官方 rvCategoryManage 垂直分区列表复刻，
 * HomeCategorySettingsFragment/CategoryManagementAdapter 对应物）。
 *
 * <p>行 = 序号 + tab 名 + 启停状态；调整态下 Activity 经本适配器执行移动
 * （{@link #move}）/启停（{@link #toggle}）/置顶（{@link #pinToTop}），每次
 * 变更后由 Activity 调 {@link RegionStore#save} 即时持久化。焦点行位置经
 * {@link OnRowFocusListener} 回传 Activity 作遥控按键派发依据。</p>
 */
public class RegionManageAdapter extends RecyclerView.Adapter<RegionManageAdapter.Holder> {

    /** 焦点行变化回调（Activity 据此派发调整态按键）。 */
    public interface OnRowFocusListener {
        /** 行获得焦点；position 为当前列表位置。 */
        void onRowFocused(int position);

        /** 行失去焦点（焦点移向底部按钮等）。 */
        void onRowLostFocus();
    }

    private final List<CategoryMeta> items;
    private final Set<String> disabled;
    private final OnRowFocusListener focusListener;
    private int focusedPosition = RecyclerView.NO_POSITION;

    public RegionManageAdapter(List<CategoryMeta> items, Set<String> disabled,
                               OnRowFocusListener focusListener) {
        this.items = items != null ? items : new ArrayList<CategoryMeta>();
        this.disabled = disabled != null ? disabled : new LinkedHashSet<String>();
        this.focusListener = focusListener;
    }

    public static class Holder extends RecyclerView.ViewHolder {
        final TextView order;
        final TextView name;
        final TextView state;

        Holder(@NonNull View itemView) {
            super(itemView);
            order = itemView.findViewById(R.id.tv_region_order);
            name = itemView.findViewById(R.id.tv_region_name);
            state = itemView.findViewById(R.id.tv_region_state);
        }
    }

    @NonNull
    @Override
    public Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View view = LayoutInflater.from(parent.getContext())
                .inflate(R.layout.item_region_manage, parent, false);
        return new Holder(view);
    }

    @Override
    public void onBindViewHolder(@NonNull Holder holder, int position) {
        CategoryMeta item = items.get(position);
        holder.order.setText(String.valueOf(position + 1));
        holder.name.setText(item.name);
        boolean off = disabled.contains(item.name);
        holder.state.setText(off ? R.string.region_state_disabled : R.string.region_state_enabled);
        holder.state.setTextColor(androidx.core.content.ContextCompat.getColor(
                holder.itemView.getContext(),
                off ? R.color.histfav_tab_default : R.color.histfav_tab_active));
        holder.itemView.setFocusable(true);
        holder.itemView.setOnFocusChangeListener(new View.OnFocusChangeListener() {
            @Override
            public void onFocusChange(View v, boolean hasFocus) {
                if (hasFocus) {
                    focusedPosition = holder.getAdapterPosition();
                    if (focusListener != null && focusedPosition >= 0) {
                        focusListener.onRowFocused(focusedPosition);
                    }
                } else if (focusListener != null) {
                    focusListener.onRowLostFocus();
                }
            }
        });
    }

    @Override
    public int getItemCount() {
        return items.size();
    }

    // ---------------------------------------------------------------- 调整态操作

    /** 当前焦点行位置（NO_POSITION=无行焦点）。 */
    public int getFocusedPosition() {
        return focusedPosition;
    }

    /** 移动 from→to（调整态 UP/DOWN 重排）；越界忽略。
     *  全量 rebind（notifyItemMoved+rangeChanged 混用会让 RecyclerView 错位漏行）。 */
    public void move(int from, int to) {
        if (from < 0 || to < 0 || from >= items.size() || to >= items.size() || from == to) {
            return;
        }
        Collections.swap(items, from, to);
        notifyDataSetChanged();
    }

    /** 启停切换 position（调整态 OK）；返回切换后是否停用。 */
    public boolean toggle(int position) {
        if (position < 0 || position >= items.size()) {
            return false;
        }
        String name = items.get(position).name;
        boolean nowOff;
        if (disabled.contains(name)) {
            disabled.remove(name);
            nowOff = false;
        } else {
            disabled.add(name);
            nowOff = true;
        }
        notifyDataSetChanged();
        return nowOff;
    }

    /** 置顶 position（调整态 RIGHT）：移到列表首位；全量 rebind 同 move。 */
    public void pinToTop(int position) {
        if (position <= 0 || position >= items.size()) {
            return;
        }
        CategoryMeta item = items.remove(position);
        items.add(0, item);
        notifyDataSetChanged();
    }

    /** 恢复默认配置：清空停用集（顺序由调用方以默认骨架重置）。 */
    public void clearDisabled() {
        disabled.clear();
    }

    /** 当前顺序的 tab 名（持久化用）。 */
    public List<String> orderNames() {
        List<String> names = new ArrayList<>(items.size());
        for (CategoryMeta item : items) {
            names.add(item.name);
        }
        return names;
    }

    /** 当前停用集（持久化用）。 */
    public Set<String> disabledNames() {
        return new LinkedHashSet<>(disabled);
    }

    /** 替换列表内容（恢复默认配置后重载）。 */
    public void setItems(List<CategoryMeta> newItems) {
        items.clear();
        if (newItems != null) {
            items.addAll(newItems);
        }
        focusedPosition = RecyclerView.NO_POSITION;
        notifyDataSetChanged();
    }
}