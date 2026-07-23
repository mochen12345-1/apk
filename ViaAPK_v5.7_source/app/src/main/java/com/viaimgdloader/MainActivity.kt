package com.viaimgdloader55

import android.Manifest
import android.app.DownloadManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.text.TextUtils
import android.util.Log
import android.view.GestureDetector
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.webkit.*
import android.widget.*
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.result.ActivityResultLauncher
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.UUID

class MainActivity : AppCompatActivity() {

    companion object {
        private const val TAG = "ImgDownloader"
        private const val STORAGE_PERMISSION_CODE = 100
        private const val PREF_BG_URI = "bgUri"
        private const val PREF_BG_OPACITY = "bgOpacity"
        private const val PREF_READING_MODE = "readingMode"
        lateinit var tabManager: TabManager

        private var defaultCrashHandler: Thread.UncaughtExceptionHandler? = null

        fun setupCrashLogging(context: Context) {
            val dir = java.io.File(context.cacheDir, "crash_logs")
            if (!dir.exists()) dir.mkdirs()
            defaultCrashHandler = Thread.getDefaultUncaughtExceptionHandler()
            Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
                try {
                    val sw = java.io.StringWriter()
                    val pw = java.io.PrintWriter(sw)
                    throwable.printStackTrace(pw)
                    pw.flush()
                    val trace = sw.toString()
                    val fileName = "crash_${java.text.SimpleDateFormat("yyyyMMdd_HHmmss", java.util.Locale.US).format(java.util.Date())}.txt"
                    java.io.File(dir, fileName).writeText(trace)
                    Log.e(TAG, "CRASH: $fileName\n$trace")
                } catch (_: Exception) {}
                defaultCrashHandler?.uncaughtException(thread, throwable)
            }
        }

        private var cachedGalleryJs: String? = null
    }

    private lateinit var webView: WebView
    private lateinit var urlInput: EditText
    private lateinit var homeUrlInput: EditText
    private lateinit var homePage: FrameLayout
    private lateinit var btnGo: ImageButton
    private lateinit var tvTitle: TextView
    private lateinit var btnRefresh: ImageButton
    private lateinit var pageProgress: ProgressBar
    private lateinit var progressLayout: LinearLayout
    private lateinit var downloadProgress: ProgressBar
    private lateinit var tvProgress: TextView
    private lateinit var mFullscreenContainer: FrameLayout
    private lateinit var fullscreenVideoLayout: FrameLayout
    private lateinit var btnVideoDownload: Button
    private lateinit var btnHome: ImageButton
    private lateinit var btnDownloadMgr: ImageButton
    private lateinit var btnTab: ImageButton
    private lateinit var btnBookmark: Button
    private lateinit var btnBottomSettings: Button
    private lateinit var btnGallery: ImageButton
    private lateinit var tvBadge: TextView
    private lateinit var videoProgressOverlay: LinearLayout
    private lateinit var videoProgress: ProgressBar
    private lateinit var tvVideoProgress: TextView
    private var videoDlListener: VideoDownloadManager.DownloadListener? = null
    private lateinit var btnSaveImage: Button

    private var lastLongPressedUrl: String? = null

    private lateinit var prefs: SharedPreferences
    private lateinit var downloadBridge: ImageDownloadBridge
    private lateinit var passwordManager: PasswordManager
    private lateinit var historyManager: HistoryManager
    private lateinit var bookmarkManager: BookmarkManager

    private var mCustomView: View? = null
    private var mCustomViewCallback: WebChromeClient.CustomViewCallback? = null
    private var currentVideoUrl: String? = null
    private var isImageViewingMode = false
    private var lastPageUrl: String = ""
    private var currentTabId: String = ""
    private var downloadIdPending: Long = -1L
    private val interceptedVideoUrls = java.util.Collections.synchronizedSet(LinkedHashSet<String>())

    private lateinit var imageViewer: FrameLayout
    private lateinit var ivFullImage: ImageView
    private lateinit var btnSaveViewedImage: Button
    private lateinit var btnCloseViewer: Button
    private lateinit var viewerProgress: ProgressBar

    private var edgeTouchX = 0f
    private var edgeTouchY = 0f
    private var edgeTouchTime = 0L

    private var bgPickerLauncher: ActivityResultLauncher<Intent>? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        setupCrashLogging(this)

        prefs = getSharedPreferences("settings", MODE_PRIVATE)
        initViews()
        setupDownloadBridge()
        setupWebView()
        setupEventHandlers()
        tabManager = TabManager()
        setupBottomNav()
        setupVideoDownloadListener()
        checkStoragePermission()
        passwordManager = PasswordManager(this)
        historyManager = HistoryManager(this)
        bookmarkManager = BookmarkManager(this)

        bgPickerLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            Log.d(TAG, "bgPicker resultCode=${result.resultCode} data=${result.data}")
            if (result.resultCode == RESULT_OK) {
                result.data?.data?.let { uri ->
                    Log.d(TAG, "bgPicker picked uri=$uri")
                    try {
                        contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        prefs.edit().putString(PREF_BG_URI, uri.toString()).apply()
                    } catch (e: Exception) {
                        Log.w(TAG, "takePersistableUriPermission failed, not saving URI", e)
                        Toast.makeText(this, "无法获取持久化读取权限，请重新选择", Toast.LENGTH_SHORT).show()
                    }
                    applyBackground()
                }
            }
        }
    }

    private fun initViews() {
        webView = findViewById(R.id.webView)
        urlInput = findViewById(R.id.urlInput)
        homeUrlInput = findViewById(R.id.homeUrlInput)
        homePage = findViewById(R.id.homePage)
        btnGo = findViewById(R.id.btnGo)
        tvTitle = findViewById(R.id.tvTitle)
        btnRefresh = findViewById(R.id.btnRefresh)
        pageProgress = findViewById(R.id.pageProgress)
        progressLayout = findViewById(R.id.progressLayout)
        downloadProgress = findViewById(R.id.downloadProgress)
        tvProgress = findViewById(R.id.tvProgress)
        mFullscreenContainer = findViewById(R.id.fullscreenContainer)
        btnVideoDownload = findViewById(R.id.btnVideoDownload)
        imageViewer = findViewById(R.id.imageViewer)
        ivFullImage = findViewById(R.id.ivFullImage)
        btnSaveViewedImage = findViewById(R.id.btnSaveViewedImage)
        btnCloseViewer = findViewById(R.id.btnCloseViewer)
        viewerProgress = findViewById(R.id.viewerProgress)
        btnHome = findViewById(R.id.btnHome)
        btnDownloadMgr = findViewById(R.id.btnDownloadMgr)
        btnTab = findViewById(R.id.btnTab)
        btnBookmark = findViewById(R.id.btnBookmark)
        btnBottomSettings = findViewById(R.id.btnBottomSettings)
        btnGallery = findViewById(R.id.btnGallery)
        tvBadge = findViewById(R.id.tvBadge)
        videoProgressOverlay = findViewById(R.id.videoProgressOverlay)
        videoProgress = findViewById(R.id.videoProgress)
        tvVideoProgress = findViewById(R.id.tvVideoProgress)

        fullscreenVideoLayout = FrameLayout(this).apply {
            id = View.generateViewId()
            visibility = View.GONE
        }
        mFullscreenContainer.addView(fullscreenVideoLayout, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        val density = resources.displayMetrics.density
        btnSaveImage = Button(this).apply {
            text = "下载图片"
            visibility = View.GONE
            textSize = 14f
            setTextColor(0xFFFFFFFF.toInt())
            setBackgroundResource(R.drawable.btn_accent)
            val pad = (16 * density).toInt()
            setPadding(pad, 0, pad, 0)
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                (44 * density).toInt()
            ).apply {
                gravity = android.view.Gravity.BOTTOM or android.view.Gravity.CENTER_HORIZONTAL
                bottomMargin = (60 * density).toInt()
            }
            setOnClickListener {
                val url = lastLongPressedUrl
                if (url != null) {
                    downloadSingleImage(url)
                    visibility = View.GONE
                    lastLongPressedUrl = null
                }
            }
        }
        findViewById<FrameLayout>(R.id.webViewContainer).addView(btnSaveImage)

        btnCloseViewer.setOnClickListener { closeImageViewer() }
        btnSaveViewedImage.setOnClickListener {
            val url = lastLongPressedUrl
            if (url != null) {
                downloadSingleImage(url)
                btnSaveViewedImage.text = "已下载"
                btnSaveViewedImage.postDelayed({ btnSaveViewedImage.text = "保存图片" }, 2000)
            }
        }
    }

    private fun setupDownloadBridge() {
        downloadBridge = ImageDownloadBridge(this, object : ImageDownloadBridge.Callback {
            override fun onImageCountChanged(total: Int, selected: Int) {}

            override fun onProgressChanged(current: Int, total: Int) {
                runOnUiThread {
                    if (total > 0) {
                        progressLayout.visibility = View.VISIBLE
                        downloadProgress.max = total
                        downloadProgress.progress = current
                        tvProgress.text = "$current/$total"
                        if (current >= total) {
                            progressLayout.visibility = View.GONE
                        }
                    }
                    // 推送进度到 JS 画廊（实时进度条）
                    try {
                        webView.evaluateJavascript(
                            "if(window.__viaGallery&&window.__viaGallery.updateProgress)" +
                            "window.__viaGallery.updateProgress($current,$total)", null)
                    } catch (_: Exception) {}
                }
            }

            override fun onToast(msg: String) {
                runOnUiThread {
                    Toast.makeText(this@MainActivity, msg, Toast.LENGTH_SHORT).show()
                }
            }

            override fun onImageClick(url: String) {
                Log.d(TAG, "onImageClick callback: $url")
                runOnUiThread {
                    Log.d(TAG, "onImageClick UI: loading $url")
                    lastLongPressedUrl = url
                    webView.loadUrl(url)
                }
            }
        })
        webView.addJavascriptInterface(downloadBridge, "Android")
    }

    private fun setupVideoDownloadListener() {
        videoDlListener = object : VideoDownloadManager.DownloadListener {
            override fun onProgressChanged(record: DownloadRecord) {
                Log.d(TAG, "video progress: ${record.progress}% id=${record.id}")
                runOnUiThread {
                    if (::videoProgressOverlay.isInitialized) {
                        videoProgressOverlay.visibility = View.VISIBLE
                        videoProgress.progress = record.progress
                        tvVideoProgress.text = "${record.progress}%"
                    }
                }
            }
            override fun onStatusChanged(record: DownloadRecord) {
                Log.d(TAG, "video status: ${record.status} id=${record.id}")
                runOnUiThread {
                    if (!::videoProgressOverlay.isInitialized) return@runOnUiThread
                    when (record.status) {
                        DownloadStatus.COMPLETED -> {
                            videoProgressOverlay.visibility = View.GONE
                            Toast.makeText(this@MainActivity, "视频下载完成: ${record.fileName}", Toast.LENGTH_SHORT).show()
                        }
                        DownloadStatus.FAILED -> {
                            videoProgressOverlay.visibility = View.GONE
                            Toast.makeText(this@MainActivity, "视频下载失败", Toast.LENGTH_SHORT).show()
                        }
                        else -> {}
                    }
                }
            }
        }
        VideoDownloadManager.getInstance(this).addListener(videoDlListener!!)
        Log.d(TAG, "setupVideoDownloadListener: listener added")
    }

    @Suppress("DEPRECATION")
    private fun setupWebView() {
        val s = webView.settings
        s.javaScriptEnabled = true
        s.domStorageEnabled = true
        s.loadWithOverviewMode = true
        s.useWideViewPort = true
        s.builtInZoomControls = true
        s.displayZoomControls = false
        s.allowFileAccess = true
        s.cacheMode = WebSettings.LOAD_DEFAULT
        s.mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
        s.offscreenPreRaster = true
        s.javaScriptCanOpenWindowsAutomatically = false
        s.mediaPlaybackRequiresUserGesture = false
        s.allowFileAccessFromFileURLs = true
        s.allowUniversalAccessFromFileURLs = true

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.KITKAT) {
            WebView.setWebContentsDebuggingEnabled(false)
        }

        webView.setWebChromeClient(createWebChromeClient(webView))
        webView.setWebViewClient(createWebViewClient(webView))
        setupLongPressListener(webView)
    }

    private fun createWebChromeClient(target: WebView): WebChromeClient {
        return object : WebChromeClient() {
            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                if (view != webView) return
                pageProgress.progress = newProgress
                if (newProgress < 100) {
                    pageProgress.visibility = View.VISIBLE
                    pageProgress.alpha = 1f
                }
            }

            override fun onConsoleMessage(msg: String, line: Int, source: String) {
                Log.d(TAG, "console[$source:$line] $msg")
            }

            override fun onShowCustomView(view: View, callback: CustomViewCallback) {
                if (mCustomView != null) {
                    callback.onCustomViewHidden()
                    return
                }
                mCustomView = view
                mCustomViewCallback = callback
                fullscreenVideoLayout.addView(view, FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    gravity = android.view.Gravity.CENTER
                })
                fullscreenVideoLayout.visibility = View.VISIBLE
                mFullscreenContainer.visibility = View.VISIBLE
                mFullscreenContainer.bringToFront()
                mFullscreenContainer.requestLayout()
                btnVideoDownload.visibility = View.VISIBLE
                findViewById<LinearLayout>(R.id.topBar)?.visibility = View.GONE
                findViewById<LinearLayout>(R.id.bottomBar)?.visibility = View.GONE
                mFullscreenContainer.setBackgroundColor(0xFF000000.toInt())
                webView.evaluateJavascript(
                    "(function(){" +
                    "var v=document.querySelector('video');" +
                    "if(!v)return'';" +
                    "var s=v.currentSrc||v.src||(v.querySelector('source')?v.querySelector('source').src:'')||'';" +
                    "if(s.indexOf('http')===0){var r=window.__viaVideos||[];" +
                    "if(r.indexOf(s)<0)r.push(s);window.__viaVideos=r;}return s;" +
                    "})()"
                ) { result ->
                    var videoUrl = result?.replace("\"", "") ?: ""
                    if (videoUrl.startsWith("blob:") || videoUrl.isEmpty()) {
                        val m3u8Url = interceptedVideoUrls.firstOrNull { it.contains(".m3u8", ignoreCase = true) }
                        if (m3u8Url != null) videoUrl = m3u8Url
                    }
                    if (videoUrl.isNotEmpty() && videoUrl.startsWith("http")) {
                        currentVideoUrl = videoUrl
                        Log.d(TAG, "Video URL captured: $videoUrl")
                    }
                }
                webView.evaluateJavascript(
                    "(function(){" +
                    "var v=document.querySelector('video');if(!v)return'';" +
                    "if(v.videoWidth>0&&v.videoHeight>0)" +
                    "return v.videoWidth+','+v.videoHeight;" +
                    "return'pending';" +
                    "})()"
                ) { result ->
                    val r = result?.replace("\"", "") ?: ""
                    if (r.contains(",")) {
                        val parts = r.split(",")
                        if (parts.size == 2) {
                            setVideoOrientation(parts[0].toIntOrNull() ?: 0, parts[1].toIntOrNull() ?: 0)
                        }
                    } else if (r == "pending") {
                        webView.postDelayed({
                            webView.evaluateJavascript(
                                "(function(){var v=document.querySelector('video');" +
                                "if(v&&v.videoWidth>0)return v.videoWidth+','+v.videoHeight;return'';})()"
                            ) { r2 ->
                                val r2s = r2?.replace("\"", "") ?: ""
                                if (r2s.contains(",")) {
                                    val parts = r2s.split(",")
                                    setVideoOrientation(parts[0].toIntOrNull() ?: 0, parts[1].toIntOrNull() ?: 0)
                                }
                            }
                        }, 1000)
                    }
                }
            }

            override fun onHideCustomView() {
                mCustomView?.let { fullscreenVideoLayout.removeView(it) }
                mCustomView = null
                mCustomViewCallback?.onCustomViewHidden()
                mCustomViewCallback = null
                fullscreenVideoLayout.visibility = View.GONE
                mFullscreenContainer.setBackgroundColor(Color.TRANSPARENT)
                btnVideoDownload.visibility = View.GONE
                btnSaveImage.visibility = View.GONE
                webView.visibility = View.VISIBLE
                findViewById<LinearLayout>(R.id.topBar)?.visibility = View.VISIBLE
                findViewById<LinearLayout>(R.id.bottomBar)?.visibility = View.VISIBLE
                requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            }
        }
    }

    private fun createWebViewClient(target: WebView): WebViewClient {
        return object : WebViewClient() {
            override fun onPageStarted(v: WebView, url: String, fav: Bitmap?) {
                super.onPageStarted(v, url, fav)
                v.settings.blockNetworkImage = false
                urlInput.setText(url)
                downloadBridge.setCurrentUrl(url)
                pageProgress.visibility = View.VISIBLE
                pageProgress.progress = 0
                updateNavButtons()
                btnSaveImage.visibility = View.GONE
                lastLongPressedUrl = null
                interceptedVideoUrls.clear()
            }

            override fun onPageFinished(v: WebView, url: String) {
                super.onPageFinished(v, url)
                v.settings.blockNetworkImage = false
                downloadBridge.setCurrentUrl(url)
                Log.d(TAG, "onPageFinished: $url")

                injectEarlyInterceptor(v)
                injectImageClickHandler(v)
                setupImageCollector(v)
                injectPasswordSaveScript(v, url)
                autoFillPassword(v, url)
                if (prefs.getBoolean(PREF_READING_MODE, false)) injectReadingModeCss(v)

                val title = v.title ?: url
                historyManager.addHistory(url, title)
                runOnUiThread {
                    updateBookmarkIcon()
                    updateNavButtons()
                    pageProgress.animate().alpha(0f).setDuration(200).withEndAction {
                        pageProgress.visibility = View.GONE
                        pageProgress.alpha = 1f
                    }.start()
                    // show save button for direct image URLs
                    val cleanUrl = url.split("?").first().split("#").first().lowercase()
                    val isImageUrl = cleanUrl.endsWith(".jpg") || cleanUrl.endsWith(".jpeg") ||
                        cleanUrl.endsWith(".png") || cleanUrl.endsWith(".gif") ||
                        cleanUrl.endsWith(".webp") || cleanUrl.endsWith(".bmp") ||
                        cleanUrl.endsWith(".avif")
                    if (isImageUrl) {
                        lastLongPressedUrl = url
                        btnSaveImage.visibility = View.VISIBLE
                    }
                    if (isImageViewingMode) {
                        isImageViewingMode = false
                        btnSaveImage.visibility = View.VISIBLE
                    }
                }
            }

            override fun shouldOverrideUrlLoading(v: WebView, r: WebResourceRequest): Boolean {
                return false
            }

            @Suppress("DEPRECATION")
            override fun shouldInterceptRequest(view: WebView, url: String): WebResourceResponse? {
                checkInterceptVideo(url)
                return super.shouldInterceptRequest(view, url)
            }

            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                checkInterceptVideo(request.url.toString())
                return super.shouldInterceptRequest(view, request)
            }
        }
    }

    private fun injectImageClickHandler(v: WebView) {
        Log.d(TAG, "injectImageClickHandler called")
        val js = "(function(){if(window.__viaImageClick)return;" +
            "window.__viaImageClick=true;" +
            "var o=document.createElement('div');" +
            "o.innerHTML='<div style=\"position:fixed;top:0;left:0;right:0;bottom:0;background:rgba(0,0,0,0.95);z-index:999999999;display:flex;align-items:center;justify-content:center;cursor:pointer;\" id=\"__via_ov\"><img id=\"__via_ov_img\" style=\"max-width:100%;max-height:100%;object-fit:contain;width:auto;height:auto;\" alt=\"\"></div>';" +
            "o=o.firstElementChild;o.style.display='none';document.body.appendChild(o);" +
            "var O=document.getElementById('__via_ov'),I=document.getElementById('__via_ov_img'),S=false;" +
            "function C(){if(S){S=false;O.style.display='none';}}" +
            "function A(s){I.src=s;O.style.display='flex';S=true;history.pushState({v:1},'');}" +
            "O.addEventListener('click',function(){C();history.back();});" +
            "window.addEventListener('popstate',function(){C();});" +
            "var ti=null,ts=null,t0=0,tx=0,ty=0;" +
            "document.addEventListener('pointerdown',function(e){" +
            "var i=e.target.closest('img');if(!i)return;" +
            "if(i.naturalWidth&&i.naturalWidth<60)return;" +
            "if(i.naturalHeight&&i.naturalHeight<60)return;" +
            "var s=i.getAttribute('src')||i.getAttribute('data-src')||'';" +
            "if(!s||s.indexOf('data:')===0)return;" +
            "if(s.indexOf('imgbg')>=0){var p=i.parentElement;while(p&&p.tagName!=='A')p=p.parentElement;if(p){var h=p.getAttribute('href');if(h&&h.indexOf('#')!==0&&h.indexOf('data:')!==0)s=h;}}" +
            "if(!s||s.indexOf('data:')===0)return;" +
            "if(s.indexOf('//')===0)s=window.location.protocol+s;" +
            "else if(s.indexOf('/')===0)s=window.location.origin+s;" +
            "else if(s.indexOf('http')!==0)s=window.location.origin+'/'+s;" +
            "ti=i;ts=s;t0=Date.now();tx=e.clientX;ty=e.clientY;" +
            "e.preventDefault();e.stopPropagation();" +
            "},{capture:true,passive:false});" +
            "document.addEventListener('pointerup',function(e){" +
            "if(!ti)return;" +
            "var dt=Date.now()-t0,dx=e.clientX-tx,dy=e.clientY-ty;" +
            "if(dt<300&&Math.abs(dx)<20&&Math.abs(dy)<20)A(ts);" +
            "ti=null;ts=null;" +
            "},{capture:true,passive:true})})();"
        Log.d(TAG, "injectImageClickHandler JS prepared, len=${js.length}")
        v.evaluateJavascript(js) { result ->
            Log.d(TAG, "injectImageClickHandler result: $result")
        }
    }

    private fun injectEarlyInterceptor(v: WebView) {
        v.evaluateJavascript(
            "(function(){if(window.__viaEarly){return;}window.__viaEarly={xhr:[],fetch:[]};" +
            "var XHR=XMLHttpRequest.prototype.open;XMLHttpRequest.prototype.open=function(m,u){" +
            "this._vu=u;var s=this;var ol=s.onload;s.addEventListener('load',function(){" +
            "if(s.status==200&&s.responseText&&s.responseText.length>50&&s.responseText.length<5000000)" +
            "window.__viaEarly.xhr.push({text:s.responseText,url:s._vu});" +
            "if(typeof ol=='function')ol.call(s,arguments);});return XHR.apply(this,arguments);};" +
            "var F=window.fetch;if(typeof F=='function'){window.fetch=function(i,n){" +
            "var ru=typeof i=='string'?i:(i&&i.url?i.url:'');" +
            "if(ru.match(/\\.(jpg|jpeg|png|gif|webp|bmp|avif|ico|svg|woff2?|ttf|eot|pdf)(\\?|#|$)/i)){return F.apply(this,arguments);}" +
            "return F.apply(this,arguments).then(function(r){" +
            "if(r.ok&&r.status==200){var c=r.clone();c.text().then(function(t){" +
            "if(t&&t.length>50&&t.length<5000000)window.__viaEarly.fetch.push({text:t,url:ru});" +
            "}).catch(function(){});}return r;});};}" +
            "})()", null)
    }

    private fun setupImageCollector(v: WebView) {
        try {
            val bt = prefs.getInt("bigThreshold", 400)
            val bo = prefs.getBoolean("bigOnly", false)
            val gc = prefs.getInt("gridColumns", 3)
            val gs = prefs.getInt("groupSize", 9)
            val ad = prefs.getBoolean("autoDownload", false)
            v.evaluateJavascript(
                "(function(){window.__viaConfig={bigThreshold:$bt,bigOnly:$bo,gridColumns:$gc,groupSize:$gs,autoDownload:$ad};})()", null)

            // 缓存 gallery.js 避免每次页面加载时读 UI 线程 IO
            var js = cachedGalleryJs
            if (js == null) {
                val inputStream = assets.open("gallery.js")
                val baos = ByteArrayOutputStream()
                val buf = ByteArray(4096)
                var n: Int
                while (inputStream.read(buf).also { n = it } != -1) baos.write(buf, 0, n)
                inputStream.close()
                js = baos.toString("UTF-8")
                cachedGalleryJs = js
            }
            // 重置画廊状态（页面初次加载或 Tab 切换时都能重新初始化）
            v.evaluateJavascript(
                "(function(){window.__viaGalleryLoaded=true;$js})()", null)
            v.evaluateJavascript(
                "(function(){" +
                "function scanVideos(){" +
                "var r=window.__viaVideos||[];" +
                "var attach=function(v){" +
                "if(v.__viaPlayListened)return;v.__viaPlayListened=true;" +
                "var c=function(){var s=v.currentSrc||v.src||'';" +
                "if(s.indexOf('http')===0&&window.__viaVideos.indexOf(s)<0)window.__viaVideos.push(s);" +
                "if(v.dataset&&v.dataset.src&&window.__viaVideos.indexOf(v.dataset.src)<0)window.__viaVideos.push(v.dataset.src);};" +
                "v.addEventListener('play',c);" +
                "if(v.readyState>=2)setTimeout(c,100);};" +
                "if(!window.__viaVideoObs){window.__viaVideoObs=true;" +
                "new MutationObserver(function(ms){ms.forEach(function(m){m.addedNodes.forEach(function(n){" +
                "if(n.tagName==='VIDEO')attach(n);" +
                "if(n.querySelectorAll)n.querySelectorAll('video').forEach(attach);});});}).observe(document.body,{childList:true,subtree:true});}" +
                "var vs=document.querySelectorAll('video');" +
                "for(var i=0;i<vs.length;i++){attach(vs[i]);" +
                "if(vs[i].dataset&&vs[i].dataset.src&&r.indexOf(vs[i].dataset.src)<0)r.push(vs[i].dataset.src);" +
                "var ss=vs[i].querySelectorAll('source');" +
                "for(var j=0;j<ss.length;j++){" +
                "var ss_s=ss[j].src||(ss[j].dataset&&ss[j].dataset.src)||'';" +
                "if(ss_s.indexOf('http')===0&&r.indexOf(ss_s)<0)r.push(ss_s);}}" +
                "var al=document.querySelectorAll('a[href],a[data-href],a[data-url]');" +
                "for(var k=0;k<al.length;k++){" +
                "var h=al[k].href||(al[k].dataset&&(al[k].dataset.href||al[k].dataset.url))||'';" +
                "if((h.indexOf('.mp4')>0||h.indexOf('.m3u8')>0||h.indexOf('.webm')>0||h.indexOf('.ts')>0||h.indexOf('.flv')>0||h.indexOf('.avi')>0||h.indexOf('.mov')>0)&&r.indexOf(h)<0)r.push(h);}" +
                "var eds=document.querySelectorAll('[data-video],[data-url*=\".mp4\"],[data-url*=\".m3u8\"]');" +
                "for(var m=0;m<eds.length;m++){" +
                "var dv=eds[m].dataset&&(eds[m].dataset.video||eds[m].dataset.url)||'';" +
                "if(dv.indexOf('http')===0&&r.indexOf(dv)<0)r.push(dv);}" +
                "var ifs=document.querySelectorAll('iframe');" +
                "for(var n=0;n<ifs.length;n++){" +
                "var is=ifs[n].src||'';" +
                "if(is.indexOf('http')===0&&r.indexOf(is)<0)r.push(is);}" +
                "window.__viaVideos=r;" +
                "}" +
                "scanVideos();" +
                "setInterval(scanVideos,4000);" +
                "})()", null)
        } catch (e: Exception) {
            android.util.Log.e("ImgDownloader", "Failed to inject gallery.js", e)
        }
    }

    private fun detectImagesAndShow() {
        val bt = prefs.getInt("bigThreshold", 400)
        val bo = prefs.getBoolean("bigOnly", false)
        val gc = prefs.getInt("gridColumns", 3)
        val gs = prefs.getInt("groupSize", 9)
        val ad = prefs.getBoolean("autoDownload", false)
        webView.evaluateJavascript(
            "(function(){window.__viaConfig={bigThreshold:$bt,bigOnly:$bo,gridColumns:$gc,groupSize:$gs,autoDownload:$ad};})()", null)
        webView.evaluateJavascript(
            "(function(){" +
            "  if(window.__viaGallery){" +
            "    window.__viaGallery.scanImages();" +
            "    window.__viaGallery.openPanel();" +
            "  } else {" +
            "    Android.onToast('Script loading, please wait...');" +
            "  }" +
            "})()", null)
    }

    fun onShowNativeGallery(json: String, filter: String, threshold: Int) {
        runOnUiThread {
            try {
                ImageModeActivity.pendingImages = json
                ImageModeActivity.pendingFilter = filter
                ImageModeActivity.pendingThreshold = threshold
                ImageModeActivity.pendingBigOnly = prefs.getBoolean("bigOnly", false)
                val intent = Intent(this, ImageModeActivity::class.java)
                intent.putExtra("currentTabId", currentTabId)
                startActivity(intent)
            } catch (e: Exception) {
                android.util.Log.e("ImgDownloader", "start ImageModeActivity failed", e)
                Toast.makeText(this, "看图模式启动失败: " + e.message, Toast.LENGTH_LONG).show()
            }
        }
    }

    fun onNativeGalleryClosed() {}

    private fun injectPasswordSaveScript(v: WebView, url: String) {
        try {
            val domain = URL(url).host
            v.evaluateJavascript(
                "(function(){" +
                "  if(window.__pwdSaveLoaded) return; window.__pwdSaveLoaded=true;" +
                "  function findAndCapture(f){" +
                "    var un='',pv='',unf='',pwf='';" +
                "    var inputs=f.querySelectorAll('input,textarea');" +
                "    for(var j=0;j<inputs.length;j++){" +
                "      var inp=inputs[j];var t=inp.type||'';var v=inp.value;" +
                "      if(t==='password'&&v){pv=v;pwf=inp.name||inp.id||'password';}" +
                "      else if((t==='text'||t==='email'||t==='tel')&&v&&!un){un=v;unf=inp.name||inp.id||'username';}" +
                "    }" +
                "    if(pv){" +
                "      Android.savePassword('$domain',unf,un,pwf,pv);" +
                "      Android.onToast('\\u767B\\u5F55\\u4FE1\\u606F\\u5DF2\\u4FDD\\u5B58');" +
                "    }" +
                "  }" +
                "  var forms=document.querySelectorAll('form');" +
                "  for(var i=0;i<forms.length;i++){" +
                "    var f=forms[i];var pwd=f.querySelector('input[type=password]');" +
                "    if(!pwd) continue;" +
                "    f.addEventListener('submit',function(){var t=this;setTimeout(function(){findAndCapture(t);},300);});" +
                "    var btns=f.querySelectorAll('button[type=submit],input[type=submit]');" +
                "    for(var k=0;k<btns.length;k++){" +
                "      btns[k].addEventListener('click',function(){var t=this.closest('form');setTimeout(function(){if(t)findAndCapture(t);},500);});" +
                "    }" +
                "  }" +
                "  var doc=document;" +
                "  var XHR=XMLHttpRequest.prototype.open;" +
                "  XMLHttpRequest.prototype.open=function(m,u){var x=this;" +
                "    x.addEventListener('loadend',function(){" +
                "      if(x.responseText&&x.responseText.length<50000&&(x.responseURL.indexOf('login')>=0||x.responseURL.indexOf('signin')>=0||x.responseURL.indexOf('auth')>=0)){" +
                "        setTimeout(function(){var f2=doc.querySelector('form');if(f2)findAndCapture(f2);},300);" +
                "      }" +
                "    });" +
                "    return XHR.apply(x,arguments);" +
                "  };" +
                "  var F=window.fetch;if(typeof F==='function'){window.fetch=function(i,n){" +
                "    return F.apply(this,arguments).then(function(r){" +
                "      if(r.ok&&r.url&&(r.url.indexOf('login')>=0||r.url.indexOf('signin')>=0||r.url.indexOf('auth')>=0)){" +
                "        setTimeout(function(){var f3=doc.querySelector('form');if(f3)findAndCapture(f3);},300);" +
                "      }" +
                "      return r;" +
                "    });" +
                "  };}" +
                "})()", null)
        } catch (_: Exception) {}
    }

    private fun setupLongPressListener(v: WebView) {
        v.setOnLongClickListener {
            val hr = v.hitTestResult
            if (hr != null && (hr.type == WebView.HitTestResult.IMAGE_TYPE ||
                        hr.type == WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE)) {
                val imgUrl = hr.extra
                if (imgUrl != null && imgUrl.isNotEmpty()) {
                    onImageLongPressed(imgUrl)
                    return@setOnLongClickListener true
                }
            }
            false
        }
    }

    private fun autoFillPassword(v: WebView, url: String) {
        try {
            val domain = URL(url).host
            val creds = passwordManager.getCredentials(domain) ?: return
            val safeUVal = escapeJs(creds.usernameValue)
            val safePVal = escapeJs(creds.passwordValue)
            val safeUField = escapeJs(creds.usernameField)
            val safePField = escapeJs(creds.passwordField)
            val uSel = if (safeUField.isNotEmpty()) "'[name=\"$safeUField\"],[id=\"$safeUField\"],[autocomplete=username],[autocomplete=email],input:not([type=password])[name*=\"user\"],[name*=\"email\"],[name*=\"login\"]'" else "'[autocomplete=username],[autocomplete=email],input:not([type=password])[name*=\"user\"],[name*=\"email\"],[name*=\"login\"]'"
            val pSel = if (safePField.isNotEmpty()) "'[name=\"$safePField\"],[id=\"$safePField\"],[autocomplete=current-password],input[type=password]'" else "'[autocomplete=current-password],input[type=password]'"
            v.postDelayed({
                v.evaluateJavascript(
                    "(function(){" +
                    "  var uf=null,pf=null;" +
                    "  uf=document.querySelector($uSel);" +
                    "  pf=document.querySelector($pSel);" +
                    "  if(pf&&!pf.value){" +
                    "    if(uf&&!uf.value)uf.value=\"$safeUVal\";" +
                    "    pf.value=\"$safePVal\";" +
                    "    Android.onToast('\\u5DF2\\u81EA\\u52A8\\u586B\\u5145\\u767B\\u5F55\\u4FE1\\u606F');" +
                    "  }" +
                    "})()", null)
            }, 800)
        } catch (_: Exception) {}
    }

    private fun escapeJs(s: String): String {
        return s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n")
    }

    fun onSavePassword(domain: String, uField: String, uValue: String, pField: String, pValue: String) {
        runOnUiThread {
            AlertDialog.Builder(this)
                .setTitle("保存登录信息")
                .setMessage("是否保存「$domain」的登录信息？")
                .setPositiveButton("保存") { _, _ ->
                    passwordManager.saveCredentials(domain, uField, uValue, pField, pValue)
                    Toast.makeText(this, "登录信息已保存", Toast.LENGTH_SHORT).show()
                }
                .setNegativeButton("不保存", null)
                .show()
        }
    }

    fun onShowGallery(json: String) {
        val bt = prefs.getInt("bigThreshold", 400)
        val bo = prefs.getBoolean("bigOnly", false)
        val filter = if (bo) "big" else "all"
        onShowNativeGallery(json, filter, bt)
    }

    private fun setupEventHandlers() {
        btnGo.setOnClickListener {
            if (homePage.visibility == View.VISIBLE) {
                val topInput = urlInput.text.toString().trim()
                val homeInput = homeUrlInput.text.toString().trim()
                val input = if (topInput.isNotEmpty()) topInput else homeInput
                if (input.isNotEmpty()) {
                    urlInput.setText(input)
                    homeUrlInput.setText(input)
                    navigateFromHome(input)
                }
            } else {
                loadCurrentUrl()
            }
        }
        btnRefresh.setOnClickListener {
            if (::webView.isInitialized && !currentTabId.isEmpty()) {
                webView.reload()
                Toast.makeText(this, "刷新中...", Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(this, "没有可刷新的页面", Toast.LENGTH_SHORT).show()
            }
        }
        urlInput.setOnEditorActionListener { _, action, _ ->
            if (action == EditorInfo.IME_ACTION_GO) { loadCurrentUrl(); true } else false
        }
        homeUrlInput.setOnEditorActionListener { _, action, _ ->
            if (action == EditorInfo.IME_ACTION_GO) {
                val input = homeUrlInput.text.toString().trim()
                if (input.isNotEmpty()) {
                    urlInput.setText(input)
                    navigateFromHome(input)
                }
                true
            } else false
        }
        btnHome.setOnClickListener {
            showHomePage()
            Toast.makeText(this, "已返回主页", Toast.LENGTH_SHORT).show()
        }
        btnDownloadMgr.setOnClickListener {
            startActivity(Intent(this, DownloadActivity::class.java))
        }
        btnTab.setOnClickListener { showTabDialog() }
        btnBookmark.setOnClickListener { toggleBookmark() }
        btnBottomSettings.setOnClickListener { showSettingsDialog() }
        btnGallery.setOnClickListener { detectImagesAndShow() }
        btnVideoDownload.setOnClickListener {
            if (currentVideoUrl != null && currentVideoUrl!!.startsWith("http")) {
                downloadVideo(currentVideoUrl!!)
            } else {
                detectAndDownloadVideo()
            }
        }
    }

    private fun showImageViewer(imgUrl: String) {
        lastLongPressedUrl = imgUrl
        isImageViewingMode = true
        urlInput.setText(imgUrl)
        webView.loadUrl(imgUrl)
        btnSaveImage.visibility = View.VISIBLE
        btnSaveImage.elevation = 50f
        btnSaveImage.bringToFront()
        webView.postDelayed({
            btnSaveImage.visibility = View.VISIBLE
            btnSaveImage.translationZ = 100f
            btnSaveImage.bringToFront()
        }, 500)
    }

    private fun closeImageViewer() {
        isImageViewingMode = false
        btnSaveImage.visibility = View.GONE
        lastLongPressedUrl = null
    }

    fun onImageLongPressed(imgUrl: String) {
        runOnUiThread {
            lastLongPressedUrl = imgUrl
            val options = arrayOf("保存图片", "看图模式")
            AlertDialog.Builder(this)
                .setTitle("图片操作")
                .setItems(options) { _, which ->
                    when (which) {
                        0 -> saveLongPressImage(imgUrl)
                        1 -> detectImagesAndShow()
                    }
                }
                .show()
        }
    }

    private fun setupBottomNav() {
        updateNavButtons()
        updateBadge()
    }

    private fun updateNavButtons() {
    }

    private fun updateBadge() {
        val count = tabManager.getDownloadedCount(currentTabId)
        if (count > 0) {
            tvBadge.visibility = View.VISIBLE
            tvBadge.text = if (count > 99) "99+" else count.toString()
        } else {
            tvBadge.visibility = View.GONE
        }
    }

    private fun showTabDialog() {
        val tabs = tabManager.allTabs.toList()
        if (tabs.isEmpty()) {
            Toast.makeText(this, "没有打开的标签页", Toast.LENGTH_SHORT).show()
            return
        }

        val density = resources.displayMetrics.density
        val thumbW = (160 * density).toInt()
        val thumbH = (100 * density).toInt()
        val cols = if (tabs.size < 3) tabs.size else 3

        val scrollView = ScrollView(this)
        val gridLayout = GridLayout(this).apply {
            columnCount = cols
            setPadding((6 * density).toInt(), (6 * density).toInt(),
                (6 * density).toInt(), (6 * density).toInt())
        }

        tabs.forEach { tab ->
            val cell = FrameLayout(this)
            val lp = GridLayout.LayoutParams().apply {
                width = thumbW
                height = thumbH + (36 * density).toInt()
                setMargins((4 * density).toInt(), (4 * density).toInt(),
                    (4 * density).toInt(), (4 * density).toInt())
            }
            cell.layoutParams = lp

            // Thumbnail
            val iv = ImageView(this).apply {
                layoutParams = FrameLayout.LayoutParams(thumbW, thumbH)
                scaleType = ImageView.ScaleType.CENTER_CROP
                try {
                    // 回收旧 Bitmap 防止泄漏
                    val oldBmp = drawable?.let { if (it is android.graphics.drawable.BitmapDrawable) it.bitmap else null }
                    if (oldBmp != null && !oldBmp.isRecycled) oldBmp.recycle()
                    val bmp = Bitmap.createBitmap(thumbW, thumbH, Bitmap.Config.ARGB_8888)
                    val c = Canvas(bmp)
                    tab.webView.draw(c)
                    setImageBitmap(bmp)
                } catch (_: Exception) {
                    setBackgroundColor(0xFF333333.toInt())
                }
            }
            cell.addView(iv)

            // Close button
            val closeBtn = TextView(this).apply {
                text = "×"
                textSize = 16f
                gravity = Gravity.CENTER
                setTextColor(0xFFFF4444.toInt())
                background = null
                layoutParams = FrameLayout.LayoutParams(
                    (28 * density).toInt(), (28 * density).toInt()
                ).apply { gravity = Gravity.TOP or Gravity.END }
                setOnClickListener {
                    tabManager.closeTab(tab.id)
                    showTabDialog()
                }
            }
            cell.addView(closeBtn)

            // Title
            val title = TextView(this).apply {
                text = tab.title.ifEmpty { tab.url }
                textSize = 10f
                setTextColor(0xFFAAAAAA.toInt())
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                layoutParams = FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.WRAP_CONTENT
                ).apply { gravity = Gravity.BOTTOM }
            }
            cell.addView(title)

            // Current tab highlight
            if (tab.id == currentTabId) {
                cell.setBackgroundColor(0x22FFFFFF.toInt())
            }

            cell.setOnClickListener { switchToTab(tab.id) }
            gridLayout.addView(cell)
        }

        scrollView.addView(gridLayout)

        AlertDialog.Builder(this)
            .setTitle("标签页")
            .setView(scrollView)
            .setNeutralButton("关闭当前") { _, _ -> closeCurrentTab() }
            .setPositiveButton("关闭全部") { _, _ ->
                tabManager.clearAll()
                recreate()
            }
            .show()
    }

    private fun switchToTab(tabId: String) {
        val tab = tabManager.getTab(tabId) ?: return
        if (tabId == currentTabId) return

        tabManager.switchTo(tabId)
        currentTabId = tabId

        val container = findViewById<FrameLayout>(R.id.webViewContainer)
        // keep videoProgressOverlay, remove everything else
        videoProgressOverlay.visibility = View.GONE
        for (i in container.childCount - 1 downTo 0) {
            val child = container.getChildAt(i)
            if (child !== videoProgressOverlay) {
                container.removeViewAt(i)
            }
        }
        container.addView(tab.webView, 0, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        container.addView(mFullscreenContainer)

        webView = tab.webView
        urlInput.setText(tab.url)
        updateNavButtons()
        updateBadge()
        // 切换 Tab 后重新注入画廊脚本，确保新 WebView 有 gallery.js
        setupImageCollector(webView)
    }

    private fun closeCurrentTab() {
        if (currentTabId.isEmpty()) return
        val oldId = currentTabId
        tabManager.closeTab(oldId)

        val remaining = tabManager.allTabs.toList()
        if (remaining.isEmpty()) {
            showHomePage()
        } else {
            switchToTab(remaining.first().id)
        }
    }

    private fun showHomePage() {
        homePage.visibility = View.VISIBLE
        homeUrlInput.text.clear()
        webView.visibility = View.GONE
        urlInput.text.clear()
        val container = findViewById<FrameLayout>(R.id.webViewContainer)
        for (i in container.childCount - 1 downTo 0) {
            val child = container.getChildAt(i)
            if (child is WebView) {
                // 只销毁不被 TabManager 追踪的 WebView
                val isTracked = tabManager.allTabs.any { it.webView === child }
                if (!isTracked) {
                    container.removeView(child)
                    child.destroy()
                }
            }
        }
    }

    private fun navigateFromHome(input: String) {
        var url = input
        if (url.startsWith("http://") || url.startsWith("https://")) {
            // ok
        } else if (url.contains(".") && !url.contains(" ")) {
            if (!url.startsWith("http://") && !url.startsWith("https://")) url = "https://$url"
        } else {
            val encoded = URLEncoder.encode(url, "UTF-8")
            url = "https://www.baidu.com/s?wd=$encoded"
        }
        loadUrl(url)
    }

    private fun loadCurrentUrl() {
        var input = urlInput.text.toString().trim()
        if (TextUtils.isEmpty(input)) return
        if (input.startsWith("http://") || input.startsWith("https://")) {
            loadUrl(input)
        } else if (input.contains(".") && !input.contains(" ")) {
            if (!input.startsWith("http://") && !input.startsWith("https://")) input = "https://$input"
            loadUrl(input)
        } else {
            val encoded = URLEncoder.encode(input, "UTF-8")
            loadUrl("https://www.baidu.com/s?wd=$encoded")
        }
    }

    @Suppress("DEPRECATION")
    private fun loadUrl(url: String) {
        homePage.visibility = View.GONE
        downloadBridge.setCurrentUrl(url)
        urlInput.setText(url)

        val newWebView = WebView(this)
        newWebView.layoutParams = ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)

        val s = newWebView.settings
        s.javaScriptEnabled = true
        s.domStorageEnabled = true
        s.loadWithOverviewMode = true
        s.useWideViewPort = true
        s.builtInZoomControls = true
        s.displayZoomControls = false
        s.allowFileAccess = true
        s.cacheMode = WebSettings.LOAD_DEFAULT
        s.mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
        s.offscreenPreRaster = true
        s.javaScriptCanOpenWindowsAutomatically = false
        s.mediaPlaybackRequiresUserGesture = false
        s.allowFileAccessFromFileURLs = true
        s.allowUniversalAccessFromFileURLs = true

        newWebView.webChromeClient = createWebChromeClient(newWebView)
        newWebView.webViewClient = createWebViewClient(newWebView)
        newWebView.addJavascriptInterface(downloadBridge, "Android")
        setupLongPressListener(newWebView)

        // 关闭旧 Tab 防止 WebView 泄漏（每次导航创建新 WebView 时）
        val oldTabId = currentTabId
        if (oldTabId.isNotEmpty()) {
            tabManager.closeTab(oldTabId)
        }

        val container = findViewById<FrameLayout>(R.id.webViewContainer)
        videoProgressOverlay.visibility = View.GONE
        for (i in container.childCount - 1 downTo 0) {
            val child = container.getChildAt(i)
            if (child !== videoProgressOverlay && child !== homePage) {
                container.removeViewAt(i)
            }
        }
        container.addView(newWebView, 0)
        container.addView(mFullscreenContainer)

        val previousWebView = webView
        webView = newWebView

        currentTabId = tabManager.newTab(url, newWebView)

        if (previousWebView.parent != null) {
            (previousWebView.parent as? ViewGroup)?.removeView(previousWebView)
        }

        newWebView.loadUrl(url)
        updateBadge()
    }

    private fun downloadSingleImage(imgUrl: String) {
        try {
            if (currentTabId.isNotEmpty() && tabManager.isDownloaded(currentTabId, imgUrl)) {
                Toast.makeText(this, "该图片已下载过", Toast.LENGTH_SHORT).show()
                return
            }
            val arr = JSONArray()
            val obj = JSONObject()
            obj.put("url", imgUrl)
            var name = "长按图片"
            val cleanUrl = imgUrl.split("?").first().split("#").first()
            val lastSlash = cleanUrl.lastIndexOf('/')
            if (lastSlash >= 0 && lastSlash < cleanUrl.length - 1) {
                val fileName = cleanUrl.substring(lastSlash + 1)
                if (fileName.isNotEmpty()) name = fileName
            }
            obj.put("name", name)
            arr.put(obj)
            tabManager.markDownloaded(currentTabId, imgUrl)
            downloadBridge.startBatchDownload(arr.toString())
            updateBadge()
        } catch (e: Exception) {
            Toast.makeText(this, "下载失败: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun saveLongPressImage(imgUrl: String) {
        if (currentTabId.isNotEmpty() && tabManager.isDownloaded(currentTabId, imgUrl)) {
            Toast.makeText(this, "已下载过", Toast.LENGTH_SHORT).show()
            return
        }
        Toast.makeText(this, "开始下载...", Toast.LENGTH_SHORT).show()
        lifecycleScope.launch(Dispatchers.IO) {
            try {
                val bytes = downloadBytesWithHeaders(imgUrl)
                if (bytes == null) {
                    withContext(Dispatchers.Main) {
                        Toast.makeText(this@MainActivity, "下载失败", Toast.LENGTH_SHORT).show()
                    }
                    return@launch
                }
                val result = FileSaveHelper.saveImage(this@MainActivity, bytes, false)
                withContext(Dispatchers.Main) {
                    when (result) {
                        is SaveResult.Success -> {
                            if (currentTabId.isNotEmpty()) {
                                tabManager.markDownloaded(currentTabId, imgUrl)
                                updateBadge()
                            }
                            Toast.makeText(this@MainActivity, "已保存到相册", Toast.LENGTH_SHORT).show()
                        }
                        is SaveResult.Skipped -> {
                            Toast.makeText(this@MainActivity, "跳过: ${result.reason}", Toast.LENGTH_SHORT).show()
                        }
                        is SaveResult.Failed -> {
                            Toast.makeText(this@MainActivity, "保存失败: ${result.error}", Toast.LENGTH_SHORT).show()
                        }
                    }
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    Toast.makeText(this@MainActivity, "失败: ${e.message}", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    private fun downloadBytesWithHeaders(urlStr: String): ByteArray? {
        if (urlStr.startsWith("data:")) {
            return try {
                val comma = urlStr.indexOf(',')
                if (comma < 0) return null
                val header = urlStr.substring(0, comma)
                val data = urlStr.substring(comma + 1)
                if (!header.contains(";base64")) return null
                android.util.Base64.decode(data, android.util.Base64.DEFAULT)
            } catch (_: Exception) { null }
        }
        return try {
            val url = java.net.URL(urlStr)
            val conn = url.openConnection() as java.net.HttpURLConnection
            conn.requestMethod = "GET"
            conn.connectTimeout = 30000
            conn.readTimeout = 60000
            conn.instanceFollowRedirects = true
            val ua = "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.6099.144 Mobile Safari/537.36"
            conn.setRequestProperty("User-Agent", ua)
            conn.setRequestProperty("Accept", "image/avif,image/webp,image/apng,image/png,image/jpeg,*/*")
            conn.setRequestProperty("Accept-Language", "zh-CN,zh;q=0.9,en;q=0.8")
            conn.setRequestProperty("Referer", webView.url ?: urlStr)
            try {
                val cookie = CookieManager.getInstance().getCookie(urlStr)
                if (!cookie.isNullOrEmpty()) conn.setRequestProperty("Cookie", cookie)
            } catch (_: Exception) {}
            conn.connect()
            if (conn.responseCode != 200) return null
            conn.inputStream.use { it.readBytes() }
        } catch (_: Exception) { null }
    }

    private fun checkInterceptVideo(url: String) {
        if (url.startsWith("http") && !interceptedVideoUrls.contains(url)) {
            interceptedVideoUrls.add(url)
            // 限制上限 200 条，防止无限增长
            if (interceptedVideoUrls.size > 200) {
                val iter = interceptedVideoUrls.iterator()
                if (iter.hasNext()) { iter.next(); iter.remove() }
            }
            Log.d(TAG, "Intercepted URL: $url")
        }
    }

    private fun detectAndDownloadVideo() {
        Log.d(TAG, "detectAndDownloadVideo called, interceptedUrls=${interceptedVideoUrls.size}")
        webView.evaluateJavascript(
            "(function(){" +
            "var r=window.__viaVideos||[];" +
            "var checkout=function(u){if(u&&u.indexOf('http')===0&&u.indexOf('data:')!==0&&r.indexOf(u)<0)r.push(u);};" +
            "var vs=document.querySelectorAll('video');" +
            "for(var i=0;i<vs.length;i++){" +
            "var s=vs[i].currentSrc||vs[i].src||'';checkout(s);" +
            "if(vs[i].dataset&&vs[i].dataset.src)checkout(vs[i].dataset.src);" +
            "var ss=vs[i].querySelectorAll('source');" +
            "for(var j=0;j<ss.length;j++){" +
            "var ss_s=ss[j].src||(ss[j].dataset&&ss[j].dataset.src)||'';checkout(ss_s);}}" +
            "if(window.hls&&window.hls.url)checkout(window.hls.url);" +
            "if(window.hlsInstance&&window.hlsInstance.url)checkout(window.hlsInstance.url);" +
            "if(window.__viaEarly){" +
            "var x=window.__viaEarly.xhr||[];for(var p=0;p<x.length;p++){var xu=x[p].url||'';" +
            "if(xu.indexOf('http')===0)checkout(xu);}" +
            "var f=window.__viaEarly.fetch||[];for(var q=0;q<f.length;q++){var fu=f[q].url||'';" +
            "if(fu.indexOf('http')===0)checkout(fu);}}" +
            "window.__viaVideos=r;" +
            "return JSON.stringify(r);" +
            "})()"
        ) { result ->
            val allUrls = mutableListOf<String>()
            if (result != null && result.length > 5) {
                try {
                    val arr = org.json.JSONArray(result)
                    for (i in 0 until arr.length()) {
                        val u = arr.optString(i, "")
                        if (u.isNotEmpty()) allUrls.add(u)
                    }
                } catch (_: Exception) {}
            }

            val combined = synchronized(interceptedVideoUrls) {
                (allUrls + interceptedVideoUrls.toList()).distinct()
            }
            if (combined.isEmpty()) {
                if (currentVideoUrl != null) {
                    downloadVideo(currentVideoUrl!!)
                } else {
                    Toast.makeText(this, "未检测到页面视频", Toast.LENGTH_SHORT).show()
                }
                return@evaluateJavascript
            }

            // 优先使用 m3u8，过滤掉 ts 分片
            val m3u8Urls = combined.filter { it.contains(".m3u8", ignoreCase = true) ||
                it.matches(Regex(".*(m3u8|playlist|manifest)/?[^.]*$", RegexOption.IGNORE_CASE)) }
            val nonTsVideo = combined.filter { it.matches(Regex(".*\\.(m3u8|mp4|webm|flv|avi|mov)(\\?|#|$)", RegexOption.IGNORE_CASE)) }
            val tsUrls = combined.filter { it.contains(".ts", ignoreCase = true) }

            val finalUrls = if (m3u8Urls.isNotEmpty()) {
                m3u8Urls
            } else if (nonTsVideo.isNotEmpty()) {
                nonTsVideo
            } else if (tsUrls.isNotEmpty()) {
                tsUrls
            } else {
                combined
            }
            Log.d(TAG, "detectAndDownloadVideo: combined=${combined.size} m3u8=${m3u8Urls.size} nonTs=${nonTsVideo.size} ts=${tsUrls.size} final=${finalUrls.size}")
            finalUrls.forEachIndexed { i, u -> Log.d(TAG, "  URL[$i]: ${u.take(120)}") }

            if (finalUrls.size == 1) {
                downloadVideo(finalUrls[0])
            } else {
                val items = finalUrls.map { it.take(60) }.toTypedArray()
                AlertDialog.Builder(this)
                    .setTitle("选择要下载的视频")
                    .setItems(items) { _, which ->
                        downloadVideo(finalUrls[which])
                    }
                    .setNegativeButton("取消", null).show()
            }
        }
    }

    private fun downloadVideo(videoUrl: String) {
        Log.d(TAG, "downloadVideo: url=$videoUrl")

        val ext = when {
            videoUrl.contains(".m3u8", true) -> ".m3u8"
            videoUrl.contains(".mp4", true) -> ".mp4"
            videoUrl.contains(".webm", true) -> ".webm"
            videoUrl.contains(".ts", true) -> ".ts"
            videoUrl.contains(".flv", true) -> ".flv"
            videoUrl.contains(".avi", true) -> ".avi"
            videoUrl.contains(".mov", true) -> ".mov"
            videoUrl.contains(".mkv", true) -> ".mkv"
            videoUrl.contains(".3gp", true) -> ".3gp"
            else -> ".mp4"
        }
        val fileName = "视频_${System.currentTimeMillis()}$ext"
        Log.d(TAG, "downloadVideo: fileName=$fileName")

        val referer = if (::webView.isInitialized) webView.url ?: "" else ""
        VideoDownloadManager.getInstance(this).startDownload(videoUrl, fileName, referer)
        tabManager.markDownloaded(currentTabId, videoUrl)

        Toast.makeText(this, "开始下载: $fileName", Toast.LENGTH_SHORT).show()
        updateBadge()
    }

    private fun toggleBookmark() {
        val url = urlInput.text.toString().trim()
        if (url.isEmpty() || url == "输入网址...") {
            Toast.makeText(this, "请先打开一个网页", Toast.LENGTH_SHORT).show()
            return
        }
        if (bookmarkManager.isBookmarked(url)) {
            bookmarkManager.removeBookmark(url)
            btnBookmark.text = "☆"
            Toast.makeText(this, "已取消书签", Toast.LENGTH_SHORT).show()
        } else {
            val title = if (::webView.isInitialized) (webView.title ?: url) else url
            bookmarkManager.addBookmark(url, title)
            btnBookmark.text = "★"
            Toast.makeText(this, "已添加书签", Toast.LENGTH_SHORT).show()
        }
    }

    private fun updateBookmarkIcon() {
        val url = urlInput.text.toString().trim()
        if (::btnBookmark.isInitialized) {
            btnBookmark.text = if (bookmarkManager.isBookmarked(url)) "★" else "☆"
        }
    }

    private fun showSettingsDialog() {
        val items = arrayOf("下载目录", "浏览历史", "书签", "密码管理", "画廊设置", "背景设置", "下载管理", "关于")
        AlertDialog.Builder(this)
            .setTitle("设置")
            .setItems(items) { _, which ->
                when (which) {
                    0 -> openDownloadFolder()
                    1 -> showHistoryDialog()
                    2 -> showBookmarkDialog()
                    3 -> PasswordManageDialog(this, passwordManager).show()
                    4 -> showGallerySettingsDialog()
                    5 -> showBgSettingsDialog()
                    6 -> startActivity(Intent(this, DownloadActivity::class.java))
                    7 -> showAboutDialog()
                }
            }
            .show()
    }

    private fun openDownloadFolder() {
        Toast.makeText(this, "图片保存在: Download/K40Browser/", Toast.LENGTH_LONG).show()
        try {
            val intent = Intent(DownloadManager.ACTION_VIEW_DOWNLOADS)
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            startActivity(intent)
        } catch (_: Exception) {}
    }

    private fun showHistoryDialog() {
        lifecycleScope.launch(Dispatchers.IO) {
            val allHistory = historyManager.history
            withContext(Dispatchers.Main) {
                if (allHistory.isEmpty()) {
                    AlertDialog.Builder(this@MainActivity)
                        .setTitle("浏览历史")
                        .setMessage("暂无浏览记录")
                        .setPositiveButton("好的", null).show()
                    return@withContext
                }
                val displayList = if (allHistory.size > 100) allHistory.subList(0, 100) else allHistory
                val titles = displayList.map { it.title.ifEmpty { it.url } }.toTypedArray()
                val urls = displayList.map { it.url }.toTypedArray()
                AlertDialog.Builder(this@MainActivity)
                    .setTitle("浏览历史（最近 ${allHistory.size} 条）")
                    .setItems(titles) { _, which ->
                        loadUrl(urls[which])
                    }
                    .setNeutralButton("清除历史") { _, _ ->
                        historyManager.clearHistory()
                        Toast.makeText(this@MainActivity, "历史已清除", Toast.LENGTH_SHORT).show()
                    }
                    .setNegativeButton("关闭", null).show()
            }
        }
    }

    private fun showBookmarkDialog() {
        val bookmarks = bookmarkManager.bookmarks
        if (bookmarks.isEmpty()) {
            AlertDialog.Builder(this)
                .setTitle("书签")
                .setMessage("暂无书签\n\n浏览网页时点击底部☆按钮添加")
                .setPositiveButton("好的", null).show()
            return
        }
        val items = bookmarks.map { "${it.title}\n${it.url}" }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("书签（${bookmarks.size}）")
            .setItems(items) { _, which ->
                val item = bookmarks[which]
                loadUrl(item.url)
            }
            .setNeutralButton("管理") { _, _ -> showBookmarkManageDialog(bookmarks) }
            .setNegativeButton("关闭", null).show()
    }

    private fun showBookmarkManageDialog(bookmarks: List<BookmarkManager.BookmarkItem>) {
        val titles = bookmarks.map { it.title }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("管理书签")
            .setItems(titles) { _, which ->
                val item = bookmarks[which]
                AlertDialog.Builder(this)
                    .setTitle("删除书签")
                    .setMessage("确定删除「${item.title}」？")
                    .setPositiveButton("删除") { _, _ ->
                        bookmarkManager.removeBookmark(item.url)
                        Toast.makeText(this, "已删除", Toast.LENGTH_SHORT).show()
                        updateBookmarkIcon()
                    }
                    .setNegativeButton("取消", null).show()
            }
            .setPositiveButton("关闭", null).show()
    }

    private fun showGallerySettingsDialog() {
        val currentBo = prefs.getBoolean("bigOnly", false)
        val currentBt = prefs.getInt("bigThreshold", 400)
        val currentGc = prefs.getInt("gridColumns", 3)
        val currentGs = prefs.getInt("groupSize", 9)
        val currentAd = prefs.getBoolean("autoDownload", false)
        val thValues = intArrayOf(200, 400, 600, 800, 1000)
        val gcValues = intArrayOf(2, 3, 4)
        val gsValues = intArrayOf(6, 9, 12)
        var thIdx = thValues.indexOf(currentBt).coerceAtLeast(0)
        val selectedThreshold = intArrayOf(thIdx)
        val selectedBigOnly = booleanArrayOf(currentBo)
        val selectedGcIdx = intArrayOf(gcValues.indexOf(currentGc).coerceAtLeast(1))
        val selectedGsIdx = intArrayOf(gsValues.indexOf(currentGs).coerceAtLeast(1))
        val selectedAutoDl = booleanArrayOf(currentAd)

        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(60, 20, 60, 20)
        }

        // ── 显示模式 ──
        layout.addView(TextView(this).apply {
            text = "显示模式"
            textSize = 16f
            setTypeface(null, android.graphics.Typeface.BOLD)
            setTextColor(0xFFE6E6E6.toInt())
        })
        val modeGroup = RadioGroup(this)
        val modes = arrayOf("分类浏览（全部/大图/小图）", "只看大图（无 Tab）")
        modes.forEachIndexed { i, mode ->
            modeGroup.addView(RadioButton(this).apply {
                text = mode
                id = 1000 + i
                setTextColor(0xFFE6E6E6.toInt())
            })
        }
        modeGroup.check(if (currentBo) 1001 else 1000)
        modeGroup.setOnCheckedChangeListener { _, id -> selectedBigOnly[0] = id == 1001 }
        layout.addView(modeGroup)
        layout.addView(Space(this), LinearLayout.LayoutParams(1, 20))

        // ── 大图界限 ──
        layout.addView(TextView(this).apply {
            text = "大图界限"
            textSize = 16f
            setTypeface(null, android.graphics.Typeface.BOLD)
            setTextColor(0xFFE6E6E6.toInt())
        })
        val thGroup = RadioGroup(this)
        val thItems = arrayOf("200pt", "400pt", "600pt", "800pt", "1000pt")
        thItems.forEachIndexed { i, item ->
            thGroup.addView(RadioButton(this).apply {
                text = item
                id = 2000 + i
                setTextColor(0xFFE6E6E6.toInt())
            })
        }
        thGroup.check(thIdx + 2000)
        thGroup.setOnCheckedChangeListener { _, id -> selectedThreshold[0] = id - 2000 }
        layout.addView(thGroup)
        layout.addView(Space(this), LinearLayout.LayoutParams(1, 20))

        // ── 网格列数 ──
        layout.addView(TextView(this).apply {
            text = "网格列数"
            textSize = 16f
            setTypeface(null, android.graphics.Typeface.BOLD)
            setTextColor(0xFFE6E6E6.toInt())
        })
        val gcGroup = RadioGroup(this)
        gcValues.forEachIndexed { i, v ->
            gcGroup.addView(RadioButton(this).apply {
                text = "${v}列"
                id = 3000 + i
                setTextColor(0xFFE6E6E6.toInt())
            })
        }
        gcGroup.check(3000 + selectedGcIdx[0])
        gcGroup.setOnCheckedChangeListener { _, id -> selectedGcIdx[0] = id - 3000 }
        layout.addView(gcGroup)
        layout.addView(Space(this), LinearLayout.LayoutParams(1, 20))

        // ── 每组数量 ──
        layout.addView(TextView(this).apply {
            text = "每组数量"
            textSize = 16f
            setTypeface(null, android.graphics.Typeface.BOLD)
            setTextColor(0xFFE6E6E6.toInt())
        })
        val gsGroup = RadioGroup(this)
        gsValues.forEachIndexed { i, v ->
            gsGroup.addView(RadioButton(this).apply {
                text = "${v}张"
                id = 4000 + i
                setTextColor(0xFFE6E6E6.toInt())
            })
        }
        gsGroup.check(4000 + selectedGsIdx[0])
        gsGroup.setOnCheckedChangeListener { _, id -> selectedGsIdx[0] = id - 4000 }
        layout.addView(gsGroup)
        layout.addView(Space(this), LinearLayout.LayoutParams(1, 20))

        // ── 自动下载 ──
        layout.addView(androidx.appcompat.widget.SwitchCompat(this).apply {
            text = "打开画廊时自动下载当前组"
            textSize = 14f
            setTextColor(0xFFCCCCCC.toInt())
            isChecked = currentAd
            setOnCheckedChangeListener { _, isChecked -> selectedAutoDl[0] = isChecked }
        })

        AlertDialog.Builder(this)
            .setTitle("画廊设置")
            .setView(layout)
            .setPositiveButton("保存") { _, _ ->
                prefs.edit()
                    .putBoolean("bigOnly", selectedBigOnly[0])
                    .putInt("bigThreshold", thValues[selectedThreshold[0]])
                    .putInt("gridColumns", gcValues[selectedGcIdx[0]])
                    .putInt("groupSize", gsValues[selectedGsIdx[0]])
                    .putBoolean("autoDownload", selectedAutoDl[0])
                    .apply()
                Toast.makeText(this, "设置已保存，下次打开画廊生效", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("取消", null).show()
    }

    private fun showAboutDialog() {
        AlertDialog.Builder(this)
            .setTitle("关于")
            .setMessage("VIA 风格极速浏览器 v5.7\n\n" +
                "基于 WebView 的极简浏览器\n" +
                "支持批量图片下载/看图模式\n\n" +
                "图片保存位置:\nDownload/K40Browser/")
            .setPositiveButton("好的", null).show()
    }

    private fun checkStoragePermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.READ_MEDIA_IMAGES)
                != PackageManager.PERMISSION_GRANTED) {
                ActivityCompat.requestPermissions(this,
                    arrayOf(Manifest.permission.READ_MEDIA_IMAGES), STORAGE_PERMISSION_CODE)
            }
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.WRITE_EXTERNAL_STORAGE)
                != PackageManager.PERMISSION_GRANTED) {
                ActivityCompat.requestPermissions(this,
                    arrayOf(Manifest.permission.WRITE_EXTERNAL_STORAGE), STORAGE_PERMISSION_CODE)
            }
        }
    }

    override fun onRequestPermissionsResult(
        req: Int, perms: Array<out String>, grants: IntArray
    ) {
        super.onRequestPermissionsResult(req, perms, grants)
        if (req == STORAGE_PERMISSION_CODE) {
            val granted = grants.isNotEmpty() && grants[0] == PackageManager.PERMISSION_GRANTED
            if (granted) {
                Toast.makeText(this, "权限已获取", Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(this, "图片仍可下载保存", Toast.LENGTH_SHORT).show()
            }
        }
    }

    override fun onDestroy() {
        tabManager.clearAll()
        downloadBridge.onDestroy()
        videoDlListener?.let { VideoDownloadManager.getInstance(this).removeListener(it) }
        super.onDestroy()
    }

    private var pageBackupUrl = ""

    override fun onBackPressed() {
        if (isImageViewingMode) {
            closeImageViewer()
            return
        }

        if (mCustomView != null) {
            fullscreenVideoLayout.removeView(mCustomView)
            mCustomView = null
            mCustomViewCallback?.onCustomViewHidden()
            mCustomViewCallback = null
            fullscreenVideoLayout.visibility = View.GONE
            btnVideoDownload.visibility = View.GONE
            webView.visibility = View.VISIBLE
            findViewById<LinearLayout>(R.id.topBar)?.visibility = View.VISIBLE
            findViewById<LinearLayout>(R.id.bottomBar)?.visibility = View.VISIBLE
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            return
        }

        val backResult = booleanArrayOf(false)
        webView.evaluateJavascript(
            "(function(){if(window.__viaTransitioning)return'busy';" +
            "var g=window.__viaGalleryOpen;if(g)window.__viaGallery.closePanel();" +
            "window.__viaGalleryOpen=false;return g?'yes':'no';})()",
            ValueCallback { value ->
                backResult[0] = true
                if (value == "\"busy\"") return@ValueCallback
                if (value != "\"yes\"") {
                    if (webView.canGoBack()) {
                        webView.goBack()
                    } else {
                        onBackPressedDispatcher.onBackPressed()
                    }
                }
            })
        // 超时保护：如果 300ms 后 JS 未回调，使用默认行为
        webView.postDelayed({
            if (!backResult[0]) {
                if (webView.canGoBack()) webView.goBack()
                else onBackPressedDispatcher.onBackPressed()
            }
        }, 300)
    }

    override fun onResume() {
        super.onResume()
        applyBackground()
    }

    private fun setVideoOrientation(w: Int, h: Int) {
        Log.d(TAG, "setVideoOrientation: ${w}x${h}")
        if (w > h && w > 0) {
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        } else if (h > w && h > 0) {
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
        } else {
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR
        }
    }

    private fun applyBackground() {
        val uriStr = prefs.getString(PREF_BG_URI, "") ?: ""
        val opacity = prefs.getInt(PREF_BG_OPACITY, 70)
        val readingMode = prefs.getBoolean(PREF_READING_MODE, false)
        val root = findViewById<LinearLayout>(R.id.rootLayout)
        val topBar = findViewById<LinearLayout>(R.id.topBar)
        val bottomBar = findViewById<LinearLayout>(R.id.bottomBar)
        Log.d(TAG, "applyBackground: uri=$uriStr opacity=$opacity reading=$readingMode root=$root")

        // 顶栏/底栏始终半透明（固定 30% 暗色遮罩）
        // 浏览器顶栏/底栏完全不透明
        val barBg = android.graphics.drawable.ColorDrawable(android.graphics.Color.argb(255, 26, 26, 46))
        topBar?.background = barBg
        bottomBar?.background = barBg

        if (uriStr.isNotEmpty() && root != null) {
            try {
                val uri = Uri.parse(uriStr)
                val input = contentResolver.openInputStream(uri)
                if (input == null) { Log.e(TAG, "applyBackground: input null"); return }
                val opts = BitmapFactory.Options().apply { inSampleSize = 2 }
                val bmp = BitmapFactory.decodeStream(input, null, opts)
                input.close()
                if (bmp != null) {
                    val drawable = android.graphics.drawable.BitmapDrawable(resources, bmp)
                    drawable.mutate()
                    drawable.gravity = android.view.Gravity.FILL
                    drawable.alpha = (opacity * 2.55).toInt().coerceIn(0, 255)
                    // 回收旧背景 Bitmap 防止泄漏
                    val oldBg = root.background
                    if (oldBg is android.graphics.drawable.BitmapDrawable) {
                        val oldBmp = oldBg.bitmap
                        if (oldBmp != null && !oldBmp.isRecycled) oldBmp.recycle()
                    }
                    root.background = drawable

                    if (readingMode && ::webView.isInitialized) {
                        injectReadingModeCss(webView)
                        // 使用接近透明的颜色而非完全透明，避免禁用 WebView GPU 硬件渲染加速
                        webView.setBackgroundColor(Color.argb(1, 0, 0, 0))
                    } else if (::webView.isInitialized) {
                        webView.setBackgroundColor(Color.WHITE)
                        webView.alpha = 1f
                    }
                    Log.d(TAG, "applyBackground: success imageAlpha=${drawable.alpha}")
                }
            } catch (e: Exception) {
                Log.e(TAG, "applyBackground: ${e.message}", e)
            }
        } else {
            root?.setBackgroundColor(0xFF121212.toInt())
            if (::webView.isInitialized) webView.setBackgroundColor(Color.WHITE)
        }
    }

    private fun injectReadingModeCss(v: WebView) {
        v.evaluateJavascript(
            "(function(){if(window.__viaReadingMode)return;window.__viaReadingMode=true;" +
            "var s=document.createElement('style');" +
            "s.textContent='" +
            "html,body,div,section,article,main,aside,span,p,li,ul,ol,td,th,blockquote,form{" +
            "background:transparent!important}" +
            "img,canvas,svg,iframe,picture,object{" +
            "background:transparent!important}" +
            "*{color:#000!important;text-shadow:0 0 4px rgba(255,255,255,0.6),0 0 8px rgba(255,255,255,0.4)!important}" +
            "video,audio{" +
            "background:#000!important;color:#fff!important;text-shadow:none!important}" +
            "a{color:#7C8DFF!important}" +
            "[data-via-bg]{background:#1A1A2E!important}" +
            "[data-via-bg] *{background:#1A1A2E!important;color:#ccc!important;text-shadow:none!important}" +
            "';" +
            "document.head.appendChild(s);" +
            // 恢复视频及相关容器的背景/颜色，避免视频控制条透明
            "var vs=document.querySelectorAll('video');" +
            "for(var i=0;i<vs.length;i++){" +
            "var v=vs[i];" +
            "v.style.setProperty('color','#fff','important');" +
            "v.style.setProperty('background','#000','important');" +
            "v.style.setProperty('text-shadow','none','important');" +
            "var p=v.parentElement;" +
            "for(var d=0;p&&d<5;d++){" +
            "p.style.setProperty('background','#000','important');" +
            "p.style.setProperty('color','#fff','important');" +
            "p.style.setProperty('text-shadow','none','important');" +
            "p=p.parentElement;" +
            "}" +
            "}" +
            "var al=document.querySelectorAll('*');" +
            "for(var i=0;i<al.length;i++){" +
            "var p=window.getComputedStyle(al[i]).position;" +
            "if(p==='fixed'||p==='sticky')al[i].setAttribute('data-via-bg','1');}" +
            "var posTags={DIV:1,HEADER:1,FOOTER:1,NAV:1,ASIDE:1,SECTION:1,FORM:1,BODY:1};" +
            "new MutationObserver(function(ms){ms.forEach(function(m){" +
            "m.addedNodes.forEach(function(n){if(n.nodeType!==1)return;" +
            "var tag=n.tagName||'';" +
            "if(posTags[tag]){var p2=n.style?window.getComputedStyle(n).position:'';" +
            "if(p2==='fixed'||p2==='sticky')n.setAttribute('data-via-bg','1');}" +
            "var es=n.querySelectorAll?n.querySelectorAll('div,header,footer,nav,aside,section'):[];" +
            "for(var j=0;j<es.length;j++){" +
            "var p3=window.getComputedStyle(es[j]).position;" +
            "if(p3==='fixed'||p3==='sticky')es[j].setAttribute('data-via-bg','1');}" +
            "});});}).observe(document.body,{childList:true,subtree:true});})()", null)
    }

    private fun showBgSettingsDialog() {
        val currentUri = prefs.getString(PREF_BG_URI, "") ?: ""
        val currentOp = prefs.getInt(PREF_BG_OPACITY, 70)
        val density = resources.displayMetrics.density
        val op = intArrayOf(currentOp)

        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(40, 20, 40, 20)
        }

        val preview = ImageView(this).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, (180 * density).toInt())
            scaleType = ImageView.ScaleType.CENTER_CROP
            if (currentUri.isNotEmpty()) {
                try {
                    val uri = Uri.parse(currentUri)
                    val input = contentResolver.openInputStream(uri)
                    val opts = BitmapFactory.Options().apply { inSampleSize = 4 }
                    setImageBitmap(BitmapFactory.decodeStream(input, null, opts))
                    input?.close()
                } catch (_: Exception) {
                    setImageResource(android.R.drawable.ic_menu_gallery)
                }
            } else {
                setImageResource(android.R.drawable.ic_menu_gallery)
            }
        }
        layout.addView(preview)

        val pickBtn = Button(this).apply {
            text = "选择图片"
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, (44 * density).toInt()).apply {
                topMargin = (12 * density).toInt()
            }
            setOnClickListener {
                val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "image/*"
                }
                bgPickerLauncher?.launch(intent)
            }
        }
        layout.addView(pickBtn)

        val opacityText = TextView(this).apply {
            text = "透明度: $currentOp%"
            setTextColor(0xFFAAAAAA.toInt())
            textSize = 14f
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = (16 * density).toInt()
            }
        }
        layout.addView(opacityText)

        val seekBar = SeekBar(this).apply {
            max = 100
            progress = currentOp
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                    opacityText.text = "透明度: $p%"
                    op[0] = p
                    prefs.edit().putInt(PREF_BG_OPACITY, p).apply()
                    val rootBg = this@MainActivity.findViewById<LinearLayout>(R.id.rootLayout)?.background
                    if (rootBg != null) {
                        rootBg.alpha = (p * 2.55).toInt().coerceIn(0, 255)
                        rootBg.invalidateSelf()
                    }
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        }
        layout.addView(seekBar)

        val readingMode = prefs.getBoolean(PREF_READING_MODE, false)
        val readingSwitch = androidx.appcompat.widget.SwitchCompat(this).apply {
            text = "阅读模式（网页白色变透明）"
            textSize = 14f
            setTextColor(0xFFCCCCCC.toInt())
            isChecked = readingMode
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = (16 * density).toInt()
            }
        }
        layout.addView(readingSwitch)

        val clearBtn = Button(this).apply {
            text = "清除背景"
            setTextColor(0xFFFF4444.toInt())
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, (44 * density).toInt()).apply {
                topMargin = (12 * density).toInt()
            }
            setOnClickListener {
                prefs.edit().remove(PREF_BG_URI).remove(PREF_BG_OPACITY).apply()
                applyBackground()
                Toast.makeText(this@MainActivity, "背景已清除", Toast.LENGTH_SHORT).show()
            }
        }
        layout.addView(clearBtn)

        AlertDialog.Builder(this)
            .setTitle("背景设置")
            .setView(layout)
            .setPositiveButton("保存") { _, _ ->
                prefs.edit()
                    .putBoolean(PREF_READING_MODE, readingSwitch.isChecked)
                    .apply()
                applyBackground()
                Toast.makeText(this@MainActivity, "背景已保存", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("取消", null)
            .show()
    }
}
