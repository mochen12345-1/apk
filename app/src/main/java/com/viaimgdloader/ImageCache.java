package com.viaimgdloader55;

import android.content.Context;
import android.graphics.Bitmap;
import android.util.LruCache;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.Comparator;

/**
 * 图片缓存层：内存 LRU + 磁盘 LRU
 *
 * - 内存：android.util.LruCache，容量 = maxMemory()/8，按 bitmap 字节数计量
 * - 磁盘：cacheDir/image_cache/，key = MD5(url)，总大小上限 10MB，超额按最旧文件淘汰
 * - 线程安全：磁盘读写加 synchronized
 *
 * 调用方需保证磁盘操作在子线程执行；本类方法均为同步纯 IO。
 */
public class ImageCache {

    private static final long DISK_LIMIT = 10L * 1024 * 1024;  // 10MB
    private static final String DISK_DIR_NAME = "image_cache";

    private static volatile ImageCache instance;

    private final LruCache<String, Bitmap> memoryCache;
    private final File diskDir;

    /** 应用级单例（用 applicationContext，避免 Activity 泄漏；跨画廊共享内存缓存） */
    public static ImageCache getInstance(Context context) {
        if (instance == null) {
            synchronized (ImageCache.class) {
                if (instance == null) {
                    instance = new ImageCache(context.getApplicationContext());
                }
            }
        }
        return instance;
    }

    private ImageCache(Context context) {
        // 内存缓存：1/8 最大内存（KB 单位）
        final int maxMemory = (int) (Runtime.getRuntime().maxMemory() / 1024);
        final int memSize = Math.max(1, maxMemory / 8);
        memoryCache = new LruCache<String, Bitmap>(memSize) {
            @Override
            protected int sizeOf(String key, Bitmap value) {
                return value.getByteCount() / 1024;
            }
        };

        // 磁盘缓存目录
        diskDir = new File(context.getCacheDir(), DISK_DIR_NAME);
        if (!diskDir.exists()) diskDir.mkdirs();
    }

    // ============ 内存缓存 ============

    public Bitmap getMemory(String url) {
        if (url == null) return null;
        return memoryCache.get(url);
    }

    public void putMemory(String url, Bitmap bm) {
        if (url == null || bm == null || bm.isRecycled()) return;
        memoryCache.put(url, bm);
    }

    // ============ 磁盘缓存 ============

    /** 读取磁盘缓存，未命中返回 null */
    public byte[] getDisk(String url) {
        if (url == null) return null;
        final File f = diskFile(url);
        if (f == null || !f.exists()) return null;
        synchronized (this) {
            FileInputStream in = null;
            try {
                in = new FileInputStream(f);
                byte[] data = new byte[(int) f.length()];
                int read = 0;
                while (read < data.length) {
                    int n = in.read(data, read, data.length - read);
                    if (n < 0) break;
                    read += n;
                }
                if (read != data.length) return null;       // 读取不完整
                f.setLastModified(System.currentTimeMillis());  // 更新访问时间（LRU）
                return data;
            } catch (Exception e) {
                return null;
            } finally {
                if (in != null) try { in.close(); } catch (Exception ignored) {}
            }
        }
    }

    /** 写入磁盘缓存，超额自动淘汰 */
    public void putDisk(String url, byte[] data) {
        if (url == null || data == null || data.length == 0) return;
        final File f = diskFile(url);
        if (f == null) return;
        synchronized (this) {
            FileOutputStream out = null;
            try {
                out = new FileOutputStream(f);
                out.write(data);
                out.flush();
                f.setLastModified(System.currentTimeMillis());
                trimToSize();
            } catch (Exception ignored) {
            } finally {
                if (out != null) try { out.close(); } catch (Exception ignored) {}
            }
        }
    }

    /** 磁盘缓存文件路径 */
    private File diskFile(String url) {
        String key = md5(url);
        if (key == null) return null;
        return new File(diskDir, key + ".bin");
    }

    /** 超额时按最后修改时间删除最旧文件 */
    private void trimToSize() {
        File[] files = diskDir.listFiles();
        if (files == null) return;
        long total = 0;
        for (File f : files) total += f.length();
        if (total <= DISK_LIMIT) return;

        Arrays.sort(files, new Comparator<File>() {
            @Override
            public int compare(File a, File b) {
                return Long.compare(a.lastModified(), b.lastModified());
            }
        });
        for (File f : files) {
            if (total <= DISK_LIMIT) break;
            long len = f.length();
            if (f.delete()) total -= len;
        }
    }

    /** 清空所有缓存（内存 + 磁盘） */
    public void clear() {
        memoryCache.evictAll();
        synchronized (this) {
            File[] files = diskDir.listFiles();
            if (files != null) {
                for (File f : files) f.delete();
            }
        }
    }

    /** MD5 哈希（作为磁盘缓存 key） */
    private static String md5(String s) {
        if (s == null) return null;
        try {
            MessageDigest md = MessageDigest.getInstance("MD5");
            byte[] digest = md.digest(s.getBytes("UTF-8"));
            StringBuilder sb = new StringBuilder();
            for (byte b : digest) {
                sb.append(String.format("%02x", b));
            }
            return sb.toString();
        } catch (Exception e) {
            return null;
        }
    }
}
