# ==========================================
# ViaAPK 极速浏览器 ProGuard/R8 混淆规则
# ==========================================

# --- @JavascriptInterface 方法不能被混淆（否则 JS 调用会静默失败）---
-keepclassmembers class com.viaimgdloader55.ImageDownloadBridge {
    @android.webkit.JavascriptInterface <methods>;
}

# --- Glide 4.x 必须保留 ---
-keep class com.bumptech.glide.** { *; }
-keep public class * implements com.bumptech.glide.module.GlideModule
-keep class * extends com.bumptech.glide.module.AppGlideModule { <init>(...); }
-keep class * implements com.bumptech.glide.module.GlideModule { <init>(...); }

# --- Gson/JSON 序列化 ---
-keep class org.json.** { *; }

# --- Kotlin Coroutines ---
-keepnames class kotlinx.coroutines.internal.MainDispatcherFactory {}
-keepnames class kotlinx.coroutines.CoroutineExceptionHandler {}

# --- 保留所有 Activity 和 Fragment（可能通过反射启动）---
-keep class * extends android.app.Activity { *; }
-keep class * extends androidx.fragment.app.Fragment { *; }

# --- 默认 Android 优化规则 ---
-keep class * extends android.app.Application { *; }
-keep class * extends android.app.Service { *; }
-keep class * extends android.content.BroadcastReceiver { *; }
-keep class * extends android.content.ContentProvider { *; }
