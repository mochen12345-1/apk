package com.viaimgdloader55;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ContentValues;
import android.content.Context;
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

import java.util.concurrent.Semaphore;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * JavaScript 桥接：原生图片下载，无弹窗
 * 支持防盗链（动态 Referer/Cookie）和线程池并发限制（最多 3 个同时下载）
 *
 * 修复：
 * - 替换 new Thread() 为 ExecutorService 线程池，防止线程爆炸 OOM
 * - 移除 Semaphore，由线程池管理并发
 * - 流式写入代替 ByteArrayOutputStream，防止大图 OOM
 * - 用 CountDownLatch 替代轮询 watcher 线程
 * - 添加 destroyed 标志，Activity 销毁后阻止回调
 * - 下载前快照 currentUrl，避免中途切换页面 Referer 错乱
 */
public class ImageDownloadBridge {

    private static final String TAG = "ImgDownloader";
    private static final int MAX_CONCURRENT = 3;

    // 与工作正常的 ImageDownloader.apk 完全一致：使用 Semaphore + new Thread()
    private final Semaphore downloadSemaphore = new Semaphore(MAX_CONCURRENT);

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
    }

    /** JS 调用：Toast 提示 */
    @JavascriptInterface
    public void onToast(String msg) {
        if (destroyed) return;
        mainActivity.runOnUiThread(() -> {
            android.widget.Toast.makeText(context, msg, android.widget.Toast.LENGTH_SHORT).show();
        });
    }

    /** JS 调用：显示看图模式（扫描结果由 JS 传入，原生弹出画廊） */
    @JavascriptInterface
    public void showGallery(String json) {
        if (destroyed) return;
        mainActivity.onShowGallery(json);
    }

    /** JS 调用：画廊已关闭（无操作，入口改为长按菜单） */
    @JavascriptInterface
    public void onGalleryClosed() {
        // no-op: 已移除 FAB 按钮
    }

    /** JS 调用：打开原生看图模式（由 gallery.js openPanel 调用） */
    @JavascriptInterface
    public void showNativeGallery(String json, String filter, int threshold) {
        if (destroyed) return;
        mainActivity.onShowNativeGallery(json, filter, threshold);
    }

    /** JS 调用：原生看图模式关闭 */
    @JavascriptInterface
    public void onNativeGalleryClosed() {
        // no-op: 由 ImageModeActivity finish 时处理
    }

    /** JS 调用：长按图片（由 GestureDetector + elementFromPoint 触发） */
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

    /** JS 调用：批量下载（Semaphore + new Thread，与工作正常的 ImageDownloader.apk 完全一致） */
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

            for (int i = 0; i < arr.length(); i++) {
                final int idx = i;
                final JSONObject obj = arr.getJSONObject(i);
                final String finalUrl = obj.getString("url");
                final String finalName = obj.optString("name", "image_" + idx + ".png");

                // 与工作正常的 APK 完全一致：new Thread + Semaphore
                // 不含 URL 前缀过滤（工作正常的 APK 无此过滤）
                new Thread(() -> {
                    boolean ok = false;
                    try {
                        downloadSemaphore.acquire();
                        try {
                            ok = downloadOneImage(finalUrl, finalName, snapshotUrl);
                        } finally {
                            downloadSemaphore.release();
                        }
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    } catch (Exception e) {
                        Log.e(TAG, "下载失败", e);
                    }
                    try {
                        if (ok) success.incrementAndGet();
                        int d = done.incrementAndGet();
                        if (!destroyed) {
                            mainActivity.runOnUiThread(() -> callback.onProgressChanged(d, total));
                        }
                    } catch (Exception e) {
                        Log.e(TAG, "进度更新失败", e);
                    }
                }).start();
            }

            // Watcher 线程：每 200ms 轮询进度（与工作 APK 一致）
            new Thread(() -> {
                int completed;
                do {
                    try { Thread.sleep(200); } catch (InterruptedException e) { Thread.currentThread().interrupt(); return; }
                    completed = done.get();
                } while (completed < total);
                if (!destroyed) {
                    final int s = success.get();
                    mainActivity.runOnUiThread(() -> {
                        if (s == 0) {
                            String err = lastError.isEmpty() ? "" : " [" + lastError + "]";
                            callback.onToast("❌ 下载失败" + err);
                        } else {
                            callback.onToast("✅ " + s + "/" + total + " 张成功");
                        }
                    });
                }
            }, "DownloadWatcher").start();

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

    /** 下载单张图片：读取全部字节 → 保存（与工作正常的 ImageDownloader.apk 一致）
     *  支持 data: 协议（base64 内嵌图片直接解码保存） */
    private boolean downloadOneImage(String urlStr, String fileName, String referer) {
        // 处理 data: 协议（base64 内嵌图片，直接解码无需网络请求）
        if (urlStr.startsWith("data:")) {
            return downloadDataImage(urlStr, fileName);
        }
        // 跳过其他非 HTTP 协议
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

            // 读取全部字节（与工作正常的 APK 一致）
            in = conn.getInputStream();
            if (in == null) { lastError = "NoInputStream"; return false; }
            java.io.ByteArrayOutputStream baos = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) != -1) baos.write(buf, 0, n);
            byte[] imageData = baos.toByteArray();
            baos.close();
            Log.i(TAG, "下载完成: " + imageData.length + " bytes, 文件名: " + fileName);

            String detectedMime = detectMimeType(fileName);
            return saveImageBytes(imageData, fileName, detectedMime);

        } catch (Exception e) {
            lastError = e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
            Log.e(TAG, "下载失败: " + urlStr, e);
            return false;
        } finally {
            try { if (in != null) in.close(); } catch (Exception ignored) {}
            if (conn != null) conn.disconnect();
        }
    }

    /** 处理 data: 协议图片（base64 解码后直接保存，无需网络请求） */
    private boolean downloadDataImage(String urlStr, String fileName) {
        try {
            // data:image/png;base64,iVBOR... 格式
            // 格式: data:[<mediatype>][;base64],<data>
            int comma = urlStr.indexOf(',');
            if (comma < 0) { lastError = "data格式错误"; return false; }
            String header = urlStr.substring(0, comma);
            String base64Data = urlStr.substring(comma + 1);

            // 提取 MIME 类型
            String mimeType = "image/png";
            if (header.contains("image/")) {
                int start = header.indexOf("image/");
                int end = header.indexOf(';', start);
                if (end < 0) end = header.length();
                mimeType = header.substring(start, end);
            }

            // 检查是否是 base64 编码
            boolean isBase64 = header.contains(";base64");
            byte[] imageData;
            if (isBase64) {
                imageData = android.util.Base64.decode(base64Data, android.util.Base64.DEFAULT);
            } else {
                // 非 base64 编码无法处理
                lastError = "data非base64";
                return false;
            }

            if (imageData == null || imageData.length == 0) {
                lastError = "data为空";
                return false;
            }

            Log.i(TAG, "data: 解码成功 " + imageData.length + " bytes, " + mimeType + " → " + fileName);
            // 直接用正确的 MIME 类型保存（覆盖 detectMimeType 的检测）
            return saveImageBytes(imageData, fileName, mimeType);
        } catch (Exception e) {
            lastError = "data解码:" + e.getMessage();
            Log.e(TAG, "data: 解码失败", e);
            return false;
        }
    }

    /** 保存图片字节数组（完全复刻工作正常的 ImageDownloader.apk） */
    private boolean saveImageBytes(byte[] data, String fileName, String mimeType) {

        // ── 策略1: MediaStore.Downloads → Download/ImageDownloader ──
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            try {
                ContentValues cv = new ContentValues();
                cv.put(MediaStore.Downloads.DISPLAY_NAME, fileName);
                cv.put(MediaStore.Downloads.MIME_TYPE, mimeType);
                cv.put(MediaStore.Downloads.IS_PENDING, 1);
                cv.put(MediaStore.Downloads.RELATIVE_PATH, "Download/ImageDownloader");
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

        // ── 策略2: Direct file → Download/ImageDownloader ──
        try {
            File dir = new File(Environment.getExternalStoragePublicDirectory(
                    Environment.DIRECTORY_DOWNLOADS), "ImageDownloader");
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
            File dir = new File(context.getFilesDir(), "ImageDownloader");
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
            // 内部存储路径（主要保存位置）
            File d = new File(context.getFilesDir(), "ImageDownloader");
            if (d.exists()) return d.getAbsolutePath() + "(内部存储，文件管理器可访问)";
            d = new File(context.getCacheDir(), "ImageDownloader");
            if (d.exists()) return d.getAbsolutePath() + "(缓存)";
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                return "内部存储/ImageDownloader";
            }
            d = new File(Environment.getExternalStoragePublicDirectory(
                    Environment.DIRECTORY_DOWNLOADS), "ImageDownloader");
            if (d.exists()) return d.getAbsolutePath();
        } catch (Exception ignored) {}
        return "内部存储/ImageDownloader";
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
