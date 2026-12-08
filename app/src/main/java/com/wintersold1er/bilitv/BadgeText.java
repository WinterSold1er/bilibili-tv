package com.wintersold1er.bilitv;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

/**
 * PGC 角标文案提取：兼容两种实测形状——
 * 列表项 badge 为字符串（"大会员"/"限定"），剧集 badge 为对象（{"label":"会员"}）或空串。
 */
final class BadgeText {

    private BadgeText() {
    }

    static String of(JsonElement badge) {
        if (badge == null || badge.isJsonNull()) {
            return "";
        }
        try {
            if (badge.isJsonPrimitive()) {
                return badge.getAsString();
            }
            if (badge.isJsonObject()) {
                JsonObject obj = badge.getAsJsonObject();
                String[] keys = {"label", "text"};
                for (String key : keys) {
                    JsonElement v = obj.get(key);
                    if (v != null && v.isJsonPrimitive()) {
                        return v.getAsString();
                    }
                }
            }
        } catch (RuntimeException e) {
            // 形状不符预期：按无角标处理，不让解析崩溃
        }
        return "";
    }
}