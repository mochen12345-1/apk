package com.viaimgdloader55

import android.content.Intent
import android.os.Bundle
import android.view.VelocityTracker
import android.view.View
import android.view.ViewTreeObserver
import android.webkit.CookieManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray

class ImageModeActivity : AppCompatActivity() {

    companion object {
        var pendingImages: String = ""
        var pendingFilter: String = "all"
        var pendingThreshold: Int = 400
        var pendingBigOnly: Boolean = false
    }

    private lateinit var rootLayout: ConstraintLayout
    private lateinit var tabLayout: LinearLayout
    private lateinit var tabAll: TextView
    private lateinit var tabBig: TextView
    private lateinit var tabSmall: TextView
    private lateinit var recyclerView: RecyclerView
    private lateinit var btnPrevGroup: Button
    private lateinit var btnDownload: Button
    private lateinit var btnNextGroup: Button
    private lateinit var tvSelected: TextView
    private lateinit var tvSwitching: TextView
    private lateinit var tvGroupInfo: TextView

    @Volatile
    private var jsonArray: JSONArray? = null
    private var filteredIndices = intArrayOf()
    @Volatile
    private var currentFilter = "all"
    private var bigThreshold = 400
    private var currentGroup = 0
    private val groupSize = 9

    private lateinit var adapter: ImageModeAdapter

    private var loadedInCurrentGroup = 0
    private var currentPageItemCount = 0
    private var drawListener: ViewTreeObserver.OnDrawListener? = null

    private var velocityTracker: VelocityTracker? = null
    private var touchStartX = 0f
    private var touchStartY = 0f
    private var isSwiping = false

    private var downloadTotal = 0
    private var downloadSuccess = 0
    private var downloadSkip = 0
    private var downloadCurrent = 0

    private var currentTabId: String = ""
    private var refererUrl: String = ""
    private var isLoadingGroup = false

    override fun onCreate(savedInstanceState: Bundle?) {
        try {
            super.onCreate(savedInstanceState)
            setContentView(R.layout.activity_image_mode)
            MainActivity.setupCrashLogging(this)

            rootLayout = findViewById(R.id.rootLayout)
            tabLayout = findViewById(R.id.tabLayout)
            tabAll = findViewById(R.id.tabAll)
            tabBig = findViewById(R.id.tabBig)
            tabSmall = findViewById(R.id.tabSmall)
            recyclerView = findViewById(R.id.recyclerView)
            btnPrevGroup = findViewById(R.id.btnPrevGroup)
            btnDownload = findViewById(R.id.btnDownload)
            btnNextGroup = findViewById(R.id.btnNextGroup)
            tvSelected = findViewById(R.id.tvSelected)
            tvSwitching = findViewById(R.id.tvSwitching)
            tvGroupInfo = findViewById(R.id.tvGroupInfo)

            currentTabId = intent.getStringExtra("currentTabId") ?: ""
            refererUrl = try {
                MainActivity.tabManager.getTab(currentTabId)?.url ?: ""
            } catch (_: Exception) { "" }

            val imagesJson = pendingImages.ifEmpty { intent.getStringExtra("images") ?: "[]" }
            val filter = pendingFilter.ifEmpty { intent.getStringExtra("filter") ?: "all" }
            val threshold = pendingThreshold
            val bigOnly = pendingBigOnly
            pendingImages = ""
            pendingFilter = "all"
            pendingThreshold = 400
            pendingBigOnly = false

            tvSwitching.visibility = View.VISIBLE
            tvSwitching.text = "正在解析图片数据..."

            val arr = try { JSONArray(imagesJson) } catch (_: Exception) { null }
            if (arr == null || arr.length() == 0) {
                tvSwitching.text = "没有找到图片数据"
                finish()
                return
            }

            jsonArray = arr
            currentFilter = filter
            bigThreshold = threshold
            if (bigOnly) {
                currentFilter = "big"
                tabLayout.visibility = View.GONE
            }

            buildFilteredIndices()
            setupRecyclerView()
            setupTabLayout()
            setupButtons()

            val total = totalGroups()
            if (total == 0) {
                tvSwitching.text = "没有符合筛选条件的图片"
                tvGroupInfo.text = "共 0 张"
                btnPrevGroup.isEnabled = false
                btnPrevGroup.alpha = 0.3f
                btnNextGroup.isEnabled = false
                btnNextGroup.alpha = 0.3f
                tvSelected.text = "已选 0 张"
            } else {
                loadGroup(0)
            }
        } catch (e: Exception) {
            android.util.Log.e("ImgDownloader", "ImageModeActivity init failed", e)
            Toast.makeText(this, "看图模式初始化失败: " + e.message, Toast.LENGTH_LONG).show()
            finish()
        }
    }

    private fun buildFilteredIndices() {
        val arr = jsonArray ?: return
        val total = arr.length()
        val indices = IntArray(total)
        var count = 0
        for (i in 0 until total) {
            val obj = arr.optJSONObject(i) ?: continue
            val isBig = obj.optBoolean("isBig", false)
            when (currentFilter) {
                "big" -> if (isBig) indices[count++] = i
                "small" -> if (!isBig) indices[count++] = i
                else -> indices[count++] = i
            }
        }
        filteredIndices = if (count < total) indices.copyOf(count) else indices
    }

    private fun totalCount(): Int = filteredIndices.size

    private fun totalGroups(): Int = (totalCount() + groupSize - 1) / groupSize

    private fun parseGroupItems(startIdx: Int, endIdx: Int): List<ImageItem> {
        val arr = jsonArray ?: return emptyList()
        val items = mutableListOf<ImageItem>()
        for (pos in startIdx until endIdx) {
            if (pos >= filteredIndices.size) break
            val idx = filteredIndices[pos]
            val obj = arr.optJSONObject(idx) ?: continue
            items.add(
                ImageItem(
                    id = obj.optString("id", "img_$idx"),
                    url = obj.optString("url", ""),
                    w = obj.optInt("w", 0),
                    h = obj.optInt("h", 0),
                    isBig = obj.optBoolean("isBig", false),
                    ext = obj.optString("ext", "jpg")
                )
            )
        }
        return items
    }

    private fun setupTabLayout() {
        val tabs = listOf(tabAll, tabBig, tabSmall)
        val filters = listOf("all", "big", "small")
        val activeColor = 0xFF7C8DFF.toInt()
        val inactiveColor = 0xFFB0B0B0.toInt()

        val initialIndex = filters.indexOf(currentFilter).coerceAtLeast(0)
        tabs.forEachIndexed { i, tv ->
            tv.setTextColor(if (i == initialIndex) activeColor else inactiveColor)
        }

        tabs.forEachIndexed { index, tv ->
            tv.setOnClickListener {
                tabs.forEachIndexed { i, t -> t.setTextColor(if (i == index) activeColor else inactiveColor) }
                currentFilter = filters[index]
                currentGroup = 0
                isLoadingGroup = true
                tvSwitching.text = "正在过滤图片..."
                tvSwitching.visibility = View.VISIBLE
                lifecycleScope.launch(Dispatchers.IO) {
                    buildFilteredIndices()
                    withContext(Dispatchers.Main) { loadGroup(0) }
                }
            }
        }
    }

    private fun setupRecyclerView() {
        val itemH = (resources.displayMetrics.heightPixels -
            resources.displayMetrics.density * (44 + 28 + 48 + 8)).toInt() / 3
        adapter = ImageModeAdapter(
            onPageLoadedCallback = object : OnPageLoadedCallback {
                override fun onItemReady(position: Int) {
                    loadedInCurrentGroup++
                    checkGroupLoaded()
                }
                override fun onItemFailed(position: Int) {
                    loadedInCurrentGroup++
                    checkGroupLoaded()
                }
            },
            itemHeight = itemH
        )
        adapter.setOnSelectionChangedListener { updateSelectedCount() }
        recyclerView.layoutManager = GridLayoutManager(this, 3)
        recyclerView.adapter = adapter
        recyclerView.isNestedScrollingEnabled = false
        recyclerView.itemAnimator = null
    }

    private fun checkGroupLoaded() {
        if (loadedInCurrentGroup >= currentPageItemCount && drawListener == null) {
            drawListener = object : ViewTreeObserver.OnDrawListener {
                override fun onDraw() {
                    try {
                        tvSwitching.visibility = View.GONE
                        recyclerView.viewTreeObserver.removeOnDrawListener(this)
                    } catch (_: Exception) {
                    }
                    drawListener = null
                }
            }
            try {
                recyclerView.viewTreeObserver.addOnDrawListener(drawListener!!)
            } catch (_: Exception) {
                drawListener = null
            }
        }
    }

    private fun loadGroup(group: Int) {
        if (isLoadingGroup) return
        val total = totalGroups()
        if (total == 0) {
            tvSwitching.text = "没有符合筛选条件的图片"
            tvGroupInfo.text = "共 0 张"
            btnPrevGroup.isEnabled = false
            btnPrevGroup.alpha = 0.3f
            btnNextGroup.isEnabled = false
            btnNextGroup.alpha = 0.3f
            tvSelected.text = "已选 0 张"
            return
        }

        isLoadingGroup = true
        currentGroup = group.coerceIn(0, total - 1)
        val start = currentGroup * groupSize
        val end = minOf(start + groupSize, totalCount())

        tvGroupInfo.text = "共 ${totalCount()} 张  第 ${currentGroup + 1}/$total 组"
        tvSwitching.visibility = View.VISIBLE
        tvSwitching.text = "正在加载，请稍等..."

        lifecycleScope.launch(Dispatchers.IO) {
            try {
                val items = parseGroupItems(start, end)

                withContext(Dispatchers.Main) {
                    loadedInCurrentGroup = 0
                    currentPageItemCount = items.size

                    adapter.submitList(items) {
                        val tm = MainActivity.tabManager
                        adapter.setDownloadedUrls(tm.getDownloadedUrls(currentTabId))
                        adapter.selectAll()
                        updateSelectedCount()
                        isLoadingGroup = false
                    }
                    updateNavButtons()
                }
            } catch (_: Exception) {
                withContext(Dispatchers.Main) { isLoadingGroup = false }
            }
        }
    }

    private fun setupButtons() {
        btnPrevGroup.setOnClickListener {
            if (currentGroup > 0) {
                loadGroup(currentGroup - 1)
            } else {
                Toast.makeText(this, "没有上一页", Toast.LENGTH_SHORT).show()
            }
        }
        btnNextGroup.setOnClickListener {
            if (currentGroup < totalGroups() - 1) {
                loadGroup(currentGroup + 1)
            } else {
                Toast.makeText(this, "已经没有下一页了", Toast.LENGTH_SHORT).show()
            }
        }
        btnDownload.setOnClickListener { startDownload() }
    }

    private fun updateNavButtons() {
        val total = totalGroups()
        btnPrevGroup.isEnabled = currentGroup > 0
        btnPrevGroup.alpha = if (currentGroup > 0) 1f else 0.3f
        btnNextGroup.isEnabled = currentGroup < total - 1
        btnNextGroup.alpha = if (currentGroup < total - 1) 1f else 0.3f
    }

    private fun updateSelectedCount() {
        val count = adapter.getSelectedPositions().size
        tvSelected.text = "已选 $count 张"
    }

    private fun startDownload() {
        val selectedIndices = adapter.getSelectedPositions()
        if (selectedIndices.isEmpty()) {
            Toast.makeText(this, "请先选择图片", Toast.LENGTH_SHORT).show()
            return
        }

        val tm = MainActivity.tabManager
        val items = selectedIndices.map { adapter.currentList[it] }
        val pending = items.filter { !tm.isDownloaded(currentTabId, it.url) }
        val skipCount = items.size - pending.size

        downloadTotal = pending.size
        downloadSuccess = 0
        downloadSkip = skipCount
        downloadCurrent = 0

        if (pending.isEmpty()) {
            Toast.makeText(this, "所有图片已下载过，跳过 $skipCount 张", Toast.LENGTH_SHORT).show()
            return
        }

        btnDownload.isEnabled = false
        btnDownload.text = "下载中 0/$downloadTotal"

        lifecycleScope.launch(Dispatchers.IO) {
            if (skipCount > 0) {
                withContext(Dispatchers.Main) {
                    Toast.makeText(this@ImageModeActivity, "跳过已下载 $skipCount 张", Toast.LENGTH_SHORT).show()
                }
            }
            pending.forEach { item ->
                downloadCurrent++
                val bytes = downloadBytes(item.url)
                if (bytes == null) {
                    downloadSkip++
                    withContext(Dispatchers.Main) {
                        Toast.makeText(this@ImageModeActivity, "下载失败: 无法获取图片", Toast.LENGTH_SHORT).show()
                    }
                } else {
                    val result = FileSaveHelper.saveImage(this@ImageModeActivity, bytes, item.isBig)
                    when (result) {
                        is SaveResult.Success -> {
                            downloadSuccess++
                            tm.markDownloaded(currentTabId, item.url)
                            adapter.markDownloaded(item.url)
                        }
                        is SaveResult.Skipped -> downloadSkip++
                        is SaveResult.Failed -> {
                            downloadSkip++
                            withContext(Dispatchers.Main) {
                                Toast.makeText(this@ImageModeActivity, "保存失败: ${result.error}", Toast.LENGTH_SHORT).show()
                            }
                        }
                    }
                }
                withContext(Dispatchers.Main) {
                    btnDownload.text = "下载中 $downloadCurrent/$downloadTotal"
                }
            }
            withContext(Dispatchers.Main) {
                adapter.notifyDataSetChanged()
                btnDownload.isEnabled = true
                btnDownload.text = "下载完成"
                val totalSkip = downloadSkip + skipCount
                val msg = "完成: 成功 $downloadSuccess 张"
                val finalMsg = if (totalSkip > 0) "完成: 成功 $downloadSuccess 张，跳过 $totalSkip 张" else msg
                Toast.makeText(this@ImageModeActivity, finalMsg, Toast.LENGTH_SHORT).show()

                if (currentGroup < totalGroups() - 1) {
                    tvSwitching.text = "正在跳转下一页，请稍等..."
                    tvSwitching.visibility = View.VISIBLE
                    loadGroup(currentGroup + 1)
                } else {
                    Toast.makeText(this@ImageModeActivity, "已经没有下一页了", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    private fun downloadBytes(urlStr: String): ByteArray? {
        if (urlStr.startsWith("data:")) {
            return try {
                val comma = urlStr.indexOf(',')
                if (comma < 0) return null
                val header = urlStr.substring(0, comma)
                val data = urlStr.substring(comma + 1)
                if (!header.contains(";base64")) return null
                android.util.Base64.decode(data, android.util.Base64.DEFAULT)
            } catch (e: Exception) {
                android.util.Log.e("ImageMode", "data: decode error", e)
                null
            }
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
            conn.setRequestProperty("Referer", refererUrl)
            conn.setRequestProperty("Origin", getOrigin(refererUrl))
            try {
                val cookie = CookieManager.getInstance().getCookie(urlStr)
                if (!cookie.isNullOrEmpty()) conn.setRequestProperty("Cookie", cookie)
            } catch (_: Exception) {}
            conn.connect()
            if (conn.responseCode != 200) {
                android.util.Log.w("ImageMode", "downloadBytes HTTP ${conn.responseCode} for $urlStr")
                return null
            }
            val contentLen = conn.contentLength
            if (contentLen > 20 * 1024 * 1024) {
                android.util.Log.w("ImageMode", "downloadBytes too large: ${contentLen / 1024 / 1024}MB for $urlStr")
                return null
            }
            val data = conn.inputStream.use {
                val buf = java.io.ByteArrayOutputStream()
                val tmp = ByteArray(8192)
                var total = 0
                var n: Int
                while (it.read(tmp).also { n = it } != -1) {
                    if (total > 20 * 1024 * 1024) {
                        android.util.Log.w("ImageMode", "downloadBytes exceeded 20MB limit")
                        return@use null
                    }
                    buf.write(tmp, 0, n)
                    total += n
                }
                buf.toByteArray()
            }
            if (data == null) return null
            data
        } catch (e: Exception) {
            android.util.Log.e("ImageMode", "downloadBytes error: ${e.message}", e)
            null
        }
    }

    private fun getOrigin(urlStr: String): String {
        return try {
            val u = java.net.URL(urlStr)
            "${u.protocol}://${u.host}"
        } catch (_: Exception) { "" }
    }

    @Suppress("DEPRECATION")
    override fun onTouchEvent(event: android.view.MotionEvent): Boolean {
        when (event.action) {
            android.view.MotionEvent.ACTION_DOWN -> {
                touchStartX = event.x
                touchStartY = event.y
                isSwiping = false
                velocityTracker = VelocityTracker.obtain()
                velocityTracker?.addMovement(event)
                return true
            }
            android.view.MotionEvent.ACTION_MOVE -> {
                velocityTracker?.addMovement(event)
                velocityTracker?.computeCurrentVelocity(1000)
                val dx = event.x - touchStartX
                val dy = event.y - touchStartY
                if (!isSwiping && Math.abs(dx) > 30 && Math.abs(dx) > Math.abs(dy) * 1.5f) {
                    isSwiping = true
                }
                if (isSwiping && dx > 0) {
                    rootLayout.translationX = dx * 0.5f
                }
                if (isSwiping) {
                    val vx = velocityTracker?.xVelocity ?: 0f
                    if (dx > 100 || vx > 500) {
                        tvSwitching.visibility = View.VISIBLE
                        tvSwitching.text = "正在退出看图，请稍等。"
                        finish()
                        overridePendingTransition(0, android.R.anim.fade_out)
                        velocityTracker?.recycle()
                        velocityTracker = null
                        return true
                    }
                }
                return true
            }
            android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> {
                velocityTracker?.let {
                    it.computeCurrentVelocity(1000)
                    val dx = event.x - touchStartX
                    if (isSwiping && dx < 100) {
                        rootLayout.animate().translationX(0f).setDuration(200).start()
                    }
                    it.recycle()
                }
                velocityTracker = null
                isSwiping = false
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    override fun onDestroy() {
        super.onDestroy()
    }
}
