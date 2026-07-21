package com.viaimgdloader55;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * 浏览历史记录管理器
 * 使用 SharedPreferences 持久化存储，最多保存 200 条
 */
public class HistoryManager {

    private static final String PREFS_NAME = "browsing_history";
    private static final String KEY_HISTORY = "history";
    private static final int MAX_HISTORY = 200;

    private final SharedPreferences prefs;

    public HistoryManager(Context context) {
        this.prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    /** 添加一条历史记录 */
    public void addHistory(String url, String title) {
        if (url == null || url.isEmpty()) return;

        List<HistoryItem> list = getHistory();
        // 去重：移除相同 URL 的旧记录
        list.removeIf(item -> item.url.equals(url));
        // 插入到头部
        list.add(0, new HistoryItem(url, title != null ? title : url, System.currentTimeMillis()));
        // 限制数量
        if (list.size() > MAX_HISTORY) {
            list = list.subList(0, MAX_HISTORY);
        }
        saveHistory(list);
    }

    /** 获取所有历史记录（按时间倒序） */
    public List<HistoryItem> getHistory() {
        String json = prefs.getString(KEY_HISTORY, "[]");
        List<HistoryItem> list = new ArrayList<>();
        try {
            JSONArray arr = new JSONArray(json);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject obj = arr.getJSONObject(i);
                list.add(new HistoryItem(
                    obj.optString("url", ""),
                    obj.optString("title", ""),
                    obj.optLong("timestamp", 0)
                ));
            }
        } catch (Exception e) {
            // JSON 解析失败，返回空列表
        }
        return list;
    }

    /** 清除所有历史记录 */
    public void clearHistory() {
        prefs.edit().remove(KEY_HISTORY).apply();
    }

    private void saveHistory(List<HistoryItem> list) {
        try {
            JSONArray arr = new JSONArray();
            for (HistoryItem item : list) {
                JSONObject obj = new JSONObject();
                obj.put("url", item.url);
                obj.put("title", item.title);
                obj.put("timestamp", item.timestamp);
                arr.put(obj);
            }
            prefs.edit().putString(KEY_HISTORY, arr.toString()).apply();
        } catch (Exception e) {
            // 保存失败，忽略
        }
    }

    /** 历史记录条目 */
    public static class HistoryItem {
        public final String url;
        public final String title;
        public final long timestamp;

        public HistoryItem(String url, String title, long timestamp) {
            this.url = url;
            this.title = title;
            this.timestamp = timestamp;
        }
    }
}
