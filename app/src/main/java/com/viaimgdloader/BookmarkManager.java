package com.viaimgdloader55;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * 书签管理器
 * 使用 SharedPreferences 持久化存储
 */
public class BookmarkManager {

    private static final String PREFS_NAME = "bookmarks";
    private static final String KEY_BOOKMARKS = "bookmarks";

    private final SharedPreferences prefs;

    public BookmarkManager(Context context) {
        this.prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    /** 添加书签 */
    public void addBookmark(String url, String title) {
        if (url == null || url.isEmpty()) return;

        List<BookmarkItem> list = getBookmarks();
        // 去重：相同 URL 覆盖
        list.removeIf(item -> item.url.equals(url));
        // 插入到头部
        list.add(0, new BookmarkItem(url, title != null ? title : url, System.currentTimeMillis()));
        saveBookmarks(list);
    }

    /** 删除书签 */
    public void removeBookmark(String url) {
        List<BookmarkItem> list = getBookmarks();
        list.removeIf(item -> item.url.equals(url));
        saveBookmarks(list);
    }

    /** 判断 URL 是否已收藏 */
    public boolean isBookmarked(String url) {
        if (url == null) return false;
        for (BookmarkItem item : getBookmarks()) {
            if (item.url.equals(url)) return true;
        }
        return false;
    }

    /** 获取所有书签 */
    public List<BookmarkItem> getBookmarks() {
        String json = prefs.getString(KEY_BOOKMARKS, "[]");
        List<BookmarkItem> list = new ArrayList<>();
        try {
            JSONArray arr = new JSONArray(json);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject obj = arr.getJSONObject(i);
                list.add(new BookmarkItem(
                    obj.optString("url", ""),
                    obj.optString("title", ""),
                    obj.optLong("timestamp", 0)
                ));
            }
        } catch (Exception ignored) {}
        return list;
    }

    private void saveBookmarks(List<BookmarkItem> list) {
        try {
            JSONArray arr = new JSONArray();
            for (BookmarkItem item : list) {
                JSONObject obj = new JSONObject();
                obj.put("url", item.url);
                obj.put("title", item.title);
                obj.put("timestamp", item.timestamp);
                arr.put(obj);
            }
            prefs.edit().putString(KEY_BOOKMARKS, arr.toString()).apply();
        } catch (Exception ignored) {}
    }

    /** 书签条目 */
    public static class BookmarkItem {
        public final String url;
        public final String title;
        public final long timestamp;

        public BookmarkItem(String url, String title, long timestamp) {
            this.url = url;
            this.title = title;
            this.timestamp = timestamp;
        }
    }
}
