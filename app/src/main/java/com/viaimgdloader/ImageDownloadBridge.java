package com.viaimgdloader55;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;
import android.util.Log;
import android.webkit.JavascriptInterface;
import android.webkit.MimeTypeMap;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * JavaScript 桥接：原生图片下载
 * 支持防盗链（动态 Referer/Cookie）
 *
 * v5.6 变更：
 * - 串行下载（单线程 ExecutorService 替代 Semaphore + new Thread），防 OOM
 * - 移除 Watcher 轮询线程（Thread.sleep 替代）
 * - 进度通过 onProgressChanged 回调实时推送
 * - 保存路径改为 Download/K40Browser/
 */
public class ImageDownloadBridge {

    private static final String TAG = "ImgDownloader";

    // 单线程串行下载，每次只下载一张，防止大图 OOM
    private final ExecutorService downloadExecutor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "ImageDownloadSerial");
        t.setDaemon(true);
        return t;
    });

    private final Context context;
    private final MainActivity mainActivity;
    private final Callback callback;
    private volatile String currentUrl = "";
    private volatile boolean destroyed = false;
    private volatile String lastError = "";

    public interface Callback {
        void onImageCountChanged(int total, int selected);
        void onProgressChanged(int current, int total);
        void onToast(String message);
        void onImageClick(String url);
    }

    public ImageDownloadBridge(MainActivity activity, Callback cb) {
        this.context = activity;
        this.mainActivity = activity;
        this.callback = cb;
    }

    /** 更新当前页面 URL（由 MainActivity 在页面加载时调用） */
    public void setCurrentUrl(String url) {
        this.currentUrl = url;
    }

    /** 获取当前页面 URL */
    public String getCurrentUrl() {
        return currentUrl;
    }

    @JavascriptInterface
    public void onImageClick(String url) {
        if (url == null || url.isEmpty() || destroyed) return;
        mainActivity.runOnUiThread(() -> callback.onImageClick(url));
    }

    /** 在 Activity 销毁时调用，停止所有下载并阻止回调 */
    public void onDestroy() {
        destroyed = true;
        downloadExecutor.shutdownNow();
    }

    /** JS 调用：Toast 提示 */
    @JavascriptInterface
    public void onToast(String msg) {
        if (destroyed) return;
        mainActivity.runOnUiThread(() -> {
            android.widget.Toast.makeText(context, msg, android.widget.Toast.LENGTH_SHORT).show();
        });
    }

    /** JS 调用：显示看图模式 */
    @JavascriptInterface
    public void showGallery(String json) {
        if (destroyed) return;
        mainActivity.onShowGallery(json);
    }

    /** JS 调用：画廊已关闭 */
    @JavascriptInterface
    public void onGalleryClosed() {
        // no-op
    }

    /** JS 调用：打开原生看图模式 */
    @JavascriptInterface
    public void showNativeGallery(String json, String filter, int threshold) {
        if (destroyed) return;
        mainActivity.onShowNativeGallery(json, filter, threshold);
    }

    /** JS 调用：原生看图模式关闭 */
    @JavascriptInterface
    public void onNativeGalleryClosed() {
        // no-op
    }

    /** JS 调用：长按图片 */
    @JavascriptInterface
    public void onLongPressImage(String url) {
        if (destroyed) return;
        mainActivity.onImageLongPressed(url);
    }

    /** JS 调用：保存密码 */
    @JavascriptInterface
    public void savePassword(String domain, String uField, String uValue, String pField, String pValue) {
        mainActivity.onSavePassword(domain, uField, uValue, pField, pValue);
    }

    /** JS 调用：复制文本 */
    @JavascriptInterface
    public void copyUrls(String text) {
        ClipboardManager cm = (ClipboardManager) context.getSystemService(Context.CLIPBOARD_SERVICE);
        cm.setPrimaryClip(ClipData.newPlainText("urls", text));
        callback.onToast("已复制 " + text.split("\n").length + " 个链接");
    }

    /** JS 调用：分享图片（JSON 数组 URL 列表 → Intent.ACTION_SEND_MULTIPLE） */
    @JavascriptInterface
    public void shareImage(String jsonUrls) {
        if (destroyed) return;
        try {
            JSONArray arr = new JSONArray(jsonUrls);
            if (arr.length() == 0) return;
            Intent shareIntent = new Intent(Intent.ACTION_SEND);
            shareIntent.setType("text/plain");
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < arr.length(); i++) {
                if (i > 0) sb.append("\n");
                sb.append(arr.optString(i, ""));
            }
            shareIntent.putExtra(Intent.EXTRA_TEXT, sb.toString());
            shareIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            context.startActivity(Intent.createChooser(shareIntent, "分享图片"));
        } catch (Exception e) {
            Log.e(TAG, "shareImage failed", e);
        }
    }

    /** JS 调用：批量下载（串行逐张，防 OOM） */
    @JavascriptInterface
    public void startBatchDownload(String jsonStr) {
        if (destroyed) return;
        try {
            JSONArray arr = new JSONArray(jsonStr);
            int total = arr.length();
            if (total == 0) { callback.onToast("没有可下载的图片"); return; }
            final int finalTotal = total;
            mainActivity.runOnUiThread(() -> callback.onProgressChanged(0, finalTotal));

            final AtomicInteger done = new AtomicInteger(0);
            final AtomicInteger success = new AtomicInteger(0);
            final String snapshotUrl = currentUrl;

            // 串行提交到单线程执行器
            for (int i = 0; i < arr.length(); i++) {
                final int idx = i;
                final JSONObject obj = arr.getJSONObject(i);
                final String finalUrl = obj.getString("url");
                final String finalName = obj.optString("name", "image_" + idx + ".png");

                downloadExecutor.submit(() -> {
                    if (destroyed) return;
                    boolean ok = false;
                    try {
                        ok = downloadOneImage(finalUrl, finalName, snapshotUrl);
                    } catch (Exception e) {
                        Log.e(TAG, "下载失败", e);
                    }
                    if (ok) success.incrementAndGet();
                    int d = done.incrementAndGet();
                    if (!destroyed) {
                        mainActivity.runOnUiThread(() -> callback.onProgressChanged(d, finalTotal));
                    }
                });
            }

            // 串行提交一个汇总任务在所有下载之后执行
            downloadExecutor.submit(() -> {
                if (!destroyed) {
                    final int s = success.get();
                    mainActivity.runOnUiThread(() -> {
                        if (s == 0) {
                            String err = lastError.isEmpty() ? "" : " [" + lastError + "]";
                            callback.onToast("❌ 下载失败" + err);
                        } else {
                            callback.onToast("✅ " + s + "/" + finalTotal + " 张成功");
                        }
                    });
                }
            });

        } catch (Exception e) {
            Log.e(TAG, "批量下载失败", e);
            if (!destroyed) callback.onToast("下载失败: " + e.getMessage());
        }
    }

    /** 检测 MIME 类型 */
    private String detectMimeType(String fileName) {
        String ext = "";
        int dot = fileName.lastIndexOf('.');
        if (dot >= 0 && dot < fileName.length() - 1) {
            ext = fileName.substring(dot + 1).toLowerCase();
        }
        switch (ext) {
            case "jpg": case "jpeg": return "image/jpeg";
            case "png": return "image/png";
            case "gif": return "image/gif";
            case "webp": return "image/webp";
            case "bmp": return "image/bmp";
            case "avif": return "image/avif";
            case "svg": case "svgz": return "image/svg+xml";
            case "ico": return "image/x-icon";
            case "heif": case "heic": return "image/heif";
            default:
                String mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext);
                return mime != null ? mime : "image/png";
        }
    }

    /** 下载单张图片：原始字节流式读取 → 保存 */
    private boolean downloadOneImage(String urlStr, String fileName, String referer) {
        if (urlStr.startsWith("data:")) {
            return downloadDataImage(urlStr, fileName);
        }
        if (!urlStr.startsWith("http://") && !urlStr.startsWith("https://")) {
            lastError = "跳过:" + urlStr.substring(0, Math.min(10, urlStr.length())) + "...";
            return false;
        }
        HttpURLConnection conn = null;
        InputStream in = null;
        try {
            URL url = new URL(urlStr);
            conn = (HttpURLConnection) url.openConnection();
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(30000);
            conn.setReadTimeout(60000);
            conn.setInstanceFollowRedirects(true);
            String ref = (referer != null && !referer.isEmpty()) ? referer : urlStr;
            conn.setRequestProperty("Referer", ref);
            conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.6099.144 Mobile Safari/537.36");
            conn.setRequestProperty("Accept", "image/avif,image/webp,image/apng,image/png,image/jpeg,*/*");
            conn.setRequestProperty("Accept-Language", "zh-CN,zh;q=0.9,en;q=0.8");
            conn.setRequestProperty("Origin", getOrigin(ref));
            try {
                String cookie = android.webkit.CookieManager.getInstance().getCookie(urlStr);
                if (cookie != null && !cookie.isEmpty()) conn.setRequestProperty("Cookie", cookie);
            } catch (Exception ignored) {}
            conn.connect();

            int code = conn.getResponseCode();
            if (code != 200) {
                lastError = "HTTP " + code;
                Log.w(TAG, "HTTP " + code + " for " + urlStr);
                return false;
            }

            in = conn.getInputStream();
            if (in == null) { lastError = "NoInputStream"; return false; }
            java.io.ByteArrayOutputStream baos = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) != -1) {
                baos.write(buf, 0, n);
                // 20MB 上限，防止大文件 OOM
                if (baos.size() > 20 * 1024 * 1024) {
                    lastError = "文件超过20MB上限";
                    Log.w(TAG, "文件超过20MB上限");
                    baos.close(); in.close(); return false;
                }
            }
            byte[] imageData = baos.toByteArray();
            baos.close();
            baos = null; // 允许 GC 回收内部缓冲区
            Log.i(TAG, "下载完成: " + imageData.length + " bytes, 文件名: " + fileName);

            String detectedMime = detectMimeType(fileName);
            boolean saved = saveImageBytes(imageData, fileName, detectedMime);
            imageData = null; // 允许 GC 回收
            return saved;

        } catch (Exception e) {
            lastError = e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
            Log.e(TAG, "下载失败: " + urlStr, e);
            return false;
        } finally {
            try { if (in != null) in.close(); } catch (Exception ignored) {}
            if (conn != null) conn.disconnect();
        }
    }

    /** 处理 data: 协议图片（base64 解码后直接保存） */
    private boolean downloadDataImage(String urlStr, String fileName) {
        try {
            int comma = urlStr.indexOf(',');
            if (comma < 0) { lastError = "data格式错误"; return false; }
            String header = urlStr.substring(0, comma);
            String base64Data = urlStr.substring(comma + 1);

            String mimeType = "image/png";
            if (header.contains("image/")) {
                int start = header.indexOf("image/");
                int end = header.indexOf(';', start);
                if (end < 0) end = header.length();
                mimeType = header.substring(start, end);
            }

            boolean isBase64 = header.contains(";base64");
            byte[] imageData;
            if (isBase64) {
                imageData = android.util.Base64.decode(base64Data, android.util.Base64.DEFAULT);
            } else {
                lastError = "data非base64";
                return false;
            }

            if (imageData == null || imageData.length == 0) {
                lastError = "data为空";
                return false;
            }

            Log.i(TAG, "data: 解码成功 " + imageData.length + " bytes, " + mimeType + " → " + fileName);
            return saveImageBytes(imageData, fileName, mimeType);
        } catch (Exception e) {
            lastError = "data解码:" + e.getMessage();
            Log.e(TAG, "data: 解码失败", e);
            return false;
        }
    }

    /** 保存图片字节数组 — 路径 Download/K40Browser/ */
    private boolean saveImageBytes(byte[] data, String fileName, String mimeType) {

        // ── 策略1: MediaStore.Downloads → Download/K40Browser ──
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            try {
                ContentValues cv = new ContentValues();
                cv.put(MediaStore.Downloads.DISPLAY_NAME, fileName);
                cv.put(MediaStore.Downloads.MIME_TYPE, mimeType);
                cv.put(MediaStore.Downloads.IS_PENDING, 1);
                cv.put(MediaStore.Downloads.RELATIVE_PATH, "Download/K40Browser");
                Uri uri = context.getContentResolver().insert(
                    MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv);
                if (uri != null) {
                    OutputStream out = context.getContentResolver().openOutputStream(uri);
                    if (out != null) {
                        out.write(data);
                        out.close();
                        ContentValues done = new ContentValues();
                        done.put(MediaStore.Downloads.IS_PENDING, 0);
                        context.getContentResolver().update(uri, done, null, null);
                        Log.i(TAG, "MediaStore 保存成功: " + fileName);
                        return true;
                    }
                }
            } catch (Exception e) {
                lastError = "MediaStore:" + e.getMessage();
                Log.w(TAG, "MediaStore save failed, fallback to file", e);
            }
        }

        // ── 策略2: Direct file → Download/K40Browser ──
        try {
            File dir = new File(Environment.getExternalStoragePublicDirectory(
                    Environment.DIRECTORY_DOWNLOADS), "K40Browser");
            if (!dir.exists()) dir.mkdirs();
            File file = new File(dir, fileName);
            FileOutputStream fos = new FileOutputStream(file);
            fos.write(data);
            fos.close();
            android.media.MediaScannerConnection.scanFile(context,
                new String[]{file.getAbsolutePath()}, new String[]{mimeType}, null);
            Log.i(TAG, "文件保存成功: " + file.getAbsolutePath());
            return true;
        } catch (Exception e) {
            lastError = "File:" + e.getMessage();
            Log.e(TAG, "File save failed", e);
        }

        // ── 策略3: 内部存储（绝保底） ──
        try {
            File dir = new File(context.getFilesDir(), "K40Browser");
            if (!dir.exists()) dir.mkdirs();
            File file = new File(dir, fileName);
            FileOutputStream fos = new FileOutputStream(file);
            fos.write(data);
            fos.close();
            Log.i(TAG, "内部存储保存成功: " + file.getAbsolutePath());
            return true;
        } catch (Exception e) {
            lastError = e.getMessage();
            Log.e(TAG, "所有保存策略均失败", e);
        }

        return false;
    }

    /** 获取图片保存路径描述 */
    public String getSaveLocationDescription() {
        try {
            File d = new File(context.getFilesDir(), "K40Browser");
            if (d.exists()) return d.getAbsolutePath() + "(内部存储，文件管理器可访问)";
            d = new File(context.getCacheDir(), "K40Browser");
            if (d.exists()) return d.getAbsolutePath() + "(缓存)";
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                return "内部存储/K40Browser";
            }
            d = new File(Environment.getExternalStoragePublicDirectory(
                    Environment.DIRECTORY_DOWNLOADS), "K40Browser");
            if (d.exists()) return d.getAbsolutePath();
        } catch (Exception ignored) {}
        return "内部存储/K40Browser";
    }

    /** 从 URL 提取 Origin */
    private String getOrigin(String urlStr) {
        if (urlStr == null || urlStr.isEmpty()) return "";
        try {
            java.net.URL url = new java.net.URL(urlStr);
            return url.getProtocol() + "://" + url.getHost();
        } catch (Exception e) {
            return "";
        }
    }
}
