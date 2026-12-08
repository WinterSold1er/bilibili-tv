package com.wintersold1er.bilitv;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

/**
 * 收藏夹列表适配器（FavActivity 第一级）：每行 = 收藏夹标题 + 条目数。
 * 焦点样式与主页一致：bg_card_focus 白描边 + 整行 1.05 缩放。
 * CENTER/点击 → 回调进入该收藏夹内容网格。
 */
public class FavFolderAdapter extends RecyclerView.Adapter<FavFolderAdapter.Holder> {

    public interface FolderCallback {
        void onActivate(Models.FavFolder folder);
    }

    private final java.util.List<Models.FavFolder> folders = new java.util.ArrayList<>();
    private final FolderCallback callback;

    public FavFolderAdapter(FolderCallback callback) {
        this.callback = callback;
    }

    public void setFolders(java.util.List<Models.FavFolder> list) {
        folders.clear();
        if (list != null) {
            folders.addAll(list);
        }
        notifyDataSetChanged();
    }

    static class Holder extends RecyclerView.ViewHolder {
        final View root;
        final TextView title;
        final TextView count;

        Holder(@NonNull View v) {
            super(v);
            root = v;
            title = v.findViewById(R.id.tv_folder_title);
            count = v.findViewById(R.id.tv_folder_count);
        }
    }

    @NonNull
    @Override
    public Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View v = LayoutInflater.from(parent.getContext())
                .inflate(R.layout.item_fav_folder, parent, false);
        return new Holder(v);
    }

    @Override
    public void onBindViewHolder(@NonNull Holder holder, int position) {
        final Models.FavFolder folder = folders.get(position);
        holder.title.setText(folder.title == null ? "" : folder.title);
        holder.count.setText(holder.itemView.getContext()
                .getString(R.string.fav_folder_count_fmt, folder.media_count));
        // 焦点：白描边（bg_card_focus）+ 整行 1.05 缩放
        holder.root.setOnFocusChangeListener(new View.OnFocusChangeListener() {
            @Override
            public void onFocusChange(View v, boolean hasFocus) {
                float scale = hasFocus ? 1.05f : 1.0f;
                v.setScaleX(scale);
                v.setScaleY(scale);
            }
        });
        holder.root.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (callback != null) {
                    callback.onActivate(folder);
                }
            }
        });
    }

    @Override
    public int getItemCount() {
        return folders.size();
    }
}