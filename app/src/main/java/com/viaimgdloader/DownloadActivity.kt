package com.viaimgdloader55

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.DocumentsContract
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import java.io.File
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView

class DownloadActivity : AppCompatActivity() {

    private lateinit var recyclerView: RecyclerView
    private lateinit var tvEmpty: TextView
    private lateinit var btnBack: Button
    private lateinit var btnClearAll: Button
    private lateinit var adapter: DownloadAdapter
    private lateinit var manager: VideoDownloadManager

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_download)

        manager = VideoDownloadManager.getInstance(this)

        recyclerView = findViewById(R.id.recyclerView)
        tvEmpty = findViewById(R.id.tvEmpty)
        btnBack = findViewById(R.id.btnBack)
        btnClearAll = findViewById(R.id.btnClearAll)

        recyclerView.layoutManager = LinearLayoutManager(this)
        adapter = DownloadAdapter(manager.getAllRecords()) { record, action ->
            when (action) {
                DownloadAction.PLAY -> playVideo(record)
                DownloadAction.RETRY -> manager.retryDownload(record.id)
                DownloadAction.DELETE -> confirmDelete(record)
                DownloadAction.CANCEL -> manager.cancelDownload(record.id)
            }
        }
        recyclerView.adapter = adapter

        btnBack.setOnClickListener { finish() }

        btnClearAll.setOnClickListener {
            if (manager.getAllRecords().isEmpty()) {
                Toast.makeText(this, "暂无记录", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            AlertDialog.Builder(this)
                .setTitle("清空所有记录")
                .setMessage("确定删除所有下载记录和文件？")
                .setPositiveButton("清空") { _, _ ->
                    manager.getAllRecords().forEach { manager.deleteCompletedFile(it) }
                    manager.getAllRecords().toList().forEach { manager.deleteRecord(it.id) }
                    refreshList()
                    Toast.makeText(this, "已清空", Toast.LENGTH_SHORT).show()
                }
                .setNegativeButton("取消", null).show()
        }

        manager.addListener(object : VideoDownloadManager.DownloadListener {
            override fun onProgressChanged(record: DownloadRecord) {
                runOnUiThread { adapter.updateRecord(record) }
            }

            override fun onStatusChanged(record: DownloadRecord) {
                runOnUiThread {
                    adapter.updateRecord(record)
                    if (record.status == DownloadStatus.COMPLETED) {
                        Toast.makeText(this@DownloadActivity, "下载完成: ${record.fileName}", Toast.LENGTH_SHORT).show()
                    }
                }
            }
        })

        updateEmptyState()
    }

    override fun onDestroy() {
        super.onDestroy()
    }

    private fun refreshList() {
        adapter.updateAll(manager.getAllRecords())
        updateEmptyState()
    }

    private fun updateEmptyState() {
        val hasRecords = manager.getAllRecords().isNotEmpty()
        recyclerView.visibility = if (hasRecords) View.VISIBLE else View.GONE
        tvEmpty.visibility = if (hasRecords) View.GONE else View.VISIBLE
    }

    private fun playVideo(record: DownloadRecord) {
        if (record.filePath.isEmpty()) {
            Toast.makeText(this, "文件路径无效", Toast.LENGTH_SHORT).show()
            return
        }
        val intent = Intent(this, VideoPlayerActivity::class.java).apply {
            putExtra("filePath", record.filePath)
            putExtra("fileName", record.fileName)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        startActivity(intent)
    }

    private fun confirmDelete(record: DownloadRecord) {
        AlertDialog.Builder(this)
            .setTitle("删除下载")
            .setMessage("确定删除「${record.fileName}」？")
            .setPositiveButton("删除") { _, _ ->
                manager.deleteCompletedFile(record)
                manager.deleteRecord(record.id)
                refreshList()
            }
            .setNegativeButton("取消", null).show()
    }

}

enum class DownloadAction { PLAY, RETRY, DELETE, CANCEL }

class DownloadAdapter(
    private var records: List<DownloadRecord>,
    private val onAction: (DownloadRecord, DownloadAction) -> Unit
) : RecyclerView.Adapter<DownloadAdapter.ViewHolder>() {

    class ViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        val tvFileName: TextView = view.findViewById(R.id.tvFileName)
        val progressBar: ProgressBar = view.findViewById(R.id.progressBar)
        val tvStatus: TextView = view.findViewById(R.id.tvStatus)
        val btnAction: Button = view.findViewById(R.id.btnAction)
        val itemRoot: View = view.findViewById(R.id.itemRoot)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_download, parent, false)
        return ViewHolder(view)
    }

    override fun getItemCount() = records.size

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        val record = records[position]
        holder.tvFileName.text = record.fileName

        val context = holder.itemView.context

        holder.itemRoot.setOnLongClickListener {
            showItemMenu(context, record)
            true
        }

        when (record.status) {
            DownloadStatus.DOWNLOADING -> {
                holder.progressBar.visibility = View.VISIBLE
                holder.progressBar.progress = record.progress
                val downloadedMb = record.downloadedBytes / (1024 * 1024)
                val totalMb = record.totalBytes / (1024 * 1024)
                val sizeText = if (totalMb > 0) "${downloadedMb}MB/${totalMb}MB" else "${downloadedMb}MB"
                holder.tvStatus.text = "下载中 ${record.progress}% ($sizeText)"
                holder.btnAction.text = "✕"
                holder.btnAction.setOnClickListener { onAction(record, DownloadAction.CANCEL) }
            }
            DownloadStatus.COMPLETED -> {
                holder.progressBar.visibility = View.GONE
                holder.tvStatus.text = "已完成"
                holder.tvStatus.setTextColor(0xFF4CAF50.toInt())
                holder.btnAction.text = "▶"
                holder.btnAction.setOnClickListener { onAction(record, DownloadAction.PLAY) }
                holder.itemRoot.setOnClickListener { onAction(record, DownloadAction.PLAY) }
            }
            DownloadStatus.FAILED -> {
                holder.progressBar.visibility = View.GONE
                holder.tvStatus.text = "下载失败"
                holder.tvStatus.setTextColor(0xFFFF6B6B.toInt())
                holder.btnAction.text = "↻"
                holder.btnAction.setOnClickListener { onAction(record, DownloadAction.RETRY) }
                holder.itemRoot.setOnClickListener { onAction(record, DownloadAction.DELETE) }
            }
        }
    }

    private fun showItemMenu(context: Context, record: DownloadRecord) {
        val options = mutableListOf<String>()
        val actions = mutableListOf<() -> Unit>()

        if (record.status == DownloadStatus.COMPLETED) {
            options.add("打开文件位置")
            actions.add {
                try {
                    val path = record.filePath
                    var treePath = "primary:Download/ImageDownloader"
                    if (path.endsWith("playlist.m3u8", ignoreCase = true)) {
                        val parent = File(path).parentFile?.absolutePath ?: ""
                        if (parent.startsWith("/storage/emulated/0/"))
                            treePath = "primary:" + parent.removePrefix("/storage/emulated/0/")
                    }
                    val treeUri = android.provider.DocumentsContract.buildTreeDocumentUri(
                        "com.android.externalstorage.documents", treePath)
                    val intent = Intent(Intent.ACTION_VIEW).apply {
                        data = treeUri
                        flags = Intent.FLAG_GRANT_READ_URI_PERMISSION
                    }
                    context.startActivity(intent)
                } catch (e1: Exception) {
                    try {
                        val parentPath = record.filePath.let { fp ->
                            if (fp.endsWith("playlist.m3u8", ignoreCase = true)) {
                                val parent = File(fp).parentFile?.absolutePath ?: ""
                                if (parent.startsWith("/storage/emulated/0/"))
                                    parent.removePrefix("/storage/emulated/0/")
                                else "Download/ImageDownloader"
                            } else "Download/ImageDownloader"
                        }
                        val initialUri = android.provider.DocumentsContract.buildTreeDocumentUri(
                            "com.android.externalstorage.documents", "primary:$parentPath")
                        val pickerIntent = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).apply {
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or
                                    Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                                    Intent.FLAG_ACTIVITY_NEW_TASK)
                            putExtra(android.provider.DocumentsContract.EXTRA_INITIAL_URI, initialUri)
                        }
                        context.startActivity(pickerIntent)
                    } catch (e2: Exception) {
                        Toast.makeText(context, "无法打开文件位置", Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }
        options.add("删除文件")
        actions.add {
            onAction(record, DownloadAction.DELETE)
        }

        if (options.isEmpty()) return

        AlertDialog.Builder(context)
            .setTitle(record.fileName)
            .setItems(options.toTypedArray()) { _, which ->
                actions[which]()
            }
            .setNegativeButton("取消", null)
            .show()
    }

    fun updateRecord(record: DownloadRecord) {
        val idx = records.indexOfFirst { it.id == record.id }
        if (idx >= 0) {
            records = records.toMutableList().apply { set(idx, record) }
            notifyItemChanged(idx)
        } else {
            records = listOf(record) + records
            notifyItemInserted(0)
        }
    }

    fun updateAll(newRecords: List<DownloadRecord>) {
        records = newRecords
        notifyDataSetChanged()
    }
}
