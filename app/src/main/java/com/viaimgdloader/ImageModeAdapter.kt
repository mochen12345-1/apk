package com.viaimgdloader55

import android.graphics.Bitmap
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.CheckBox
import android.widget.ImageView
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.bumptech.glide.Glide
import com.bumptech.glide.load.DataSource
import com.bumptech.glide.load.engine.GlideException
import com.bumptech.glide.load.resource.drawable.DrawableTransitionOptions
import com.bumptech.glide.request.RequestListener
import com.bumptech.glide.request.target.Target

data class ImageItem(
    val id: String,
    val url: String,
    val w: Int = 0,
    val h: Int = 0,
    val isBig: Boolean = false,
    val ext: String = "jpg"
)

interface OnPageLoadedCallback {
    fun onItemReady(position: Int)
    fun onItemFailed(position: Int)
}

class ImageModeAdapter(
    private val onPageLoadedCallback: OnPageLoadedCallback? = null,
    private val itemHeight: Int = 0
) : ListAdapter<ImageItem, ImageModeAdapter.ImageViewHolder>(DiffCallback()) {

    private val selectedSet = mutableSetOf<Int>()
    private val downloadedUrls = mutableSetOf<String>()
    private var onSelectionChanged: (() -> Unit)? = null

    fun setOnSelectionChangedListener(listener: () -> Unit) {
        onSelectionChanged = listener
    }

    fun markDownloaded(url: String) {
        downloadedUrls.add(url)
    }

    fun setDownloadedUrls(urls: Set<String>) {
        downloadedUrls.clear()
        downloadedUrls.addAll(urls)
    }

    fun getSelectedPositions(): Set<Int> = selectedSet.toSet()

    fun toggleSelected(position: Int) {
        if (selectedSet.contains(position)) {
            selectedSet.remove(position)
        } else {
            selectedSet.add(position)
        }
        notifyItemChanged(position, "select")
        onSelectionChanged?.invoke()
    }

    fun selectAll() {
        selectedSet.clear()
        for (i in 0 until currentList.size) {
            selectedSet.add(i)
        }
        notifyItemRangeChanged(0, currentList.size, "select")
    }

    fun selectNone() {
        selectedSet.clear()
        notifyItemRangeChanged(0, currentList.size, "select")
    }

    fun invertSelection() {
        val newSet = mutableSetOf<Int>()
        for (i in 0 until currentList.size) {
            if (!selectedSet.contains(i)) newSet.add(i)
        }
        selectedSet.clear()
        selectedSet.addAll(newSet)
        notifyItemRangeChanged(0, currentList.size, "select")
    }

    fun isSelected(position: Int): Boolean = selectedSet.contains(position)

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ImageViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_image_grid, parent, false)
        if (itemHeight > 0) {
            val width = parent.measuredWidth / 3
            view.layoutParams = ViewGroup.MarginLayoutParams(width, itemHeight)
        }
        return ImageViewHolder(view)
    }

    override fun onBindViewHolder(holder: ImageViewHolder, position: Int) {
        holder.bind(getItem(position), position, selectedSet.contains(position))
    }

    override fun onBindViewHolder(
        holder: ImageViewHolder,
        position: Int,
        payloads: MutableList<Any>
    ) {
        if (payloads.isEmpty() || payloads[0] != "select") {
            super.onBindViewHolder(holder, position, payloads)
        } else {
            holder.bindSelection(currentList[position], selectedSet.contains(position))
        }
    }

    inner class ImageViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        private val imageView: ImageView = itemView.findViewById(R.id.ivThumb)
        private val checkBox: CheckBox = itemView.findViewById(R.id.cbSelect)
        private val tvBadge: TextView = itemView.findViewById(R.id.tvBadge)
        private val tvSize: TextView = itemView.findViewById(R.id.tvSize)
        private val overlay: View = itemView.findViewById(R.id.overlay)

        fun bind(item: ImageItem, position: Int, selected: Boolean) {
            checkBox.isChecked = selected
            overlay.visibility = if (selected) View.VISIBLE else View.GONE
            val isDownloaded = downloadedUrls.contains(item.url)
            tvBadge.text = if (isDownloaded) "✓" else if (item.isBig) "大" else "小"
            tvBadge.setBackgroundColor(
                if (isDownloaded) 0xFF2E7D32.toInt()
                else if (item.isBig) ContextCompat.getColor(itemView.context, R.color.badge_big)
                else ContextCompat.getColor(itemView.context, R.color.badge_small)
            )
            val dim = if (item.w > 0 && item.h > 0) "${item.w}x${item.h}" else "?x?"
            tvSize.text = dim

            checkBox.setOnClickListener { toggleSelected(position) }
            itemView.setOnClickListener { toggleSelected(position) }

            Glide.with(imageView.context)
                .asBitmap()
                .load(item.url)
                .override(600, 400)
                .thumbnail(0.1f)
                .diskCacheStrategy(com.bumptech.glide.load.engine.DiskCacheStrategy.ALL)
                .listener(object : RequestListener<Bitmap> {
                    override fun onResourceReady(
                        resource: Bitmap,
                        model: Any,
                        target: Target<Bitmap>?,
                        dataSource: DataSource,
                        isFirstResource: Boolean
                    ): Boolean {
                        if (absoluteAdapterPosition != RecyclerView.NO_POSITION) {
                            onPageLoadedCallback?.onItemReady(absoluteAdapterPosition)
                        }
                        return false
                    }

                    override fun onLoadFailed(
                        e: GlideException?,
                        model: Any?,
                        target: Target<Bitmap>,
                        isFirstResource: Boolean
                    ): Boolean {
                        if (absoluteAdapterPosition != RecyclerView.NO_POSITION) {
                            onPageLoadedCallback?.onItemFailed(absoluteAdapterPosition)
                        }
                        return false
                    }
                })
                .into(imageView)
        }

        @Suppress("UNUSED_PARAMETER")
        fun bindSelection(item: ImageItem, selected: Boolean) {
            checkBox.isChecked = selected
            overlay.visibility = if (selected) View.VISIBLE else View.GONE
        }
    }

    class DiffCallback : DiffUtil.ItemCallback<ImageItem>() {
        override fun areItemsTheSame(oldItem: ImageItem, newItem: ImageItem): Boolean {
            return oldItem.id == newItem.id
        }
        override fun areContentsTheSame(oldItem: ImageItem, newItem: ImageItem): Boolean {
            return oldItem == newItem
        }
    }
}