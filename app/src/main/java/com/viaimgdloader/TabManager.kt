package com.viaimgdloader55

import android.util.Log
import android.webkit.WebView
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

data class TabState(
    val id: String,
    var url: String,
    var title: String = "",
    val webView: WebView,
    val downloadedUrls: MutableSet<String> = mutableSetOf()
) {
    fun clearDownloaded() {
        downloadedUrls.clear()
    }
}

class TabManager {

    private val tabs = ConcurrentHashMap<String, TabState>()
    private var activeTabId: String? = null
    private var currentTabIdCounter = 0

    val allTabs: Collection<TabState>
        get() = synchronized(tabs) { tabs.values.toList() }

    val activeTab: TabState?
        get() = activeTabId?.let { tabs[it] }

    val activeTabIdValue: String?
        get() = activeTabId

    fun newTab(url: String, webView: WebView): String {
        val id = "tab_" + (++currentTabIdCounter) + "_" + UUID.randomUUID().toString().take(8)
        val tab = TabState(id = id, url = url, webView = webView)
        tabs[id] = tab
        activeTabId = id
        Log.d("TabManager", "New tab: $id, url=$url, total tabs=${tabs.size}")
        return id
    }

    fun closeTab(id: String) {
        val tab = tabs.remove(id)
        if (tab != null) {
            tab.clearDownloaded()
            tab.webView.stopLoading()
            tab.webView.removeJavascriptInterface("Android")
            tab.webView.destroy()
            Log.d("TabManager", "Closed tab: $id, remaining tabs=${tabs.size}")
        }
        if (activeTabId == id) {
            activeTabId = null
        }
    }

    fun switchTo(id: String): Boolean {
        if (!tabs.containsKey(id)) return false
        activeTabId = id
        return true
    }

    fun markDownloaded(tabId: String, url: String) {
        if (tabId.isNotEmpty()) {
            tabs[tabId]?.downloadedUrls?.add(url)
            // 限制下载记录上限，防止无限增长
            val urls = tabs[tabId]?.downloadedUrls
            if (urls != null && urls.size > 500) {
                val iter = urls.iterator()
                repeat(100) { if (iter.hasNext()) { iter.next(); iter.remove() } }
            }
        }
    }

    fun isDownloaded(tabId: String, url: String): Boolean {
        return tabs[tabId]?.downloadedUrls?.contains(url) == true
    }

    fun getDownloadedUrls(tabId: String): Set<String> {
        return tabs[tabId]?.downloadedUrls?.toSet() ?: emptySet()
    }

    fun getDownloadedCount(tabId: String): Int {
        return tabs[tabId]?.downloadedUrls?.size ?: 0
    }

    fun clearAll() {
        for ((_, tab) in tabs) {
            tab.clearDownloaded()
            tab.webView.stopLoading()
            tab.webView.removeJavascriptInterface("Android")
            tab.webView.destroy()
        }
        tabs.clear()
        activeTabId = null
        Log.d("TabManager", "All tabs cleared")
    }

    fun getTab(id: String): TabState? = tabs[id]
}
