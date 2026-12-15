package com.gallery.one

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView

class AlbumAdapter(
    private var coverSizePx: Int,
    private val onAlbumClick: (AlbumItem) -> Unit
) : ListAdapter<AlbumItem, AlbumAdapter.AlbumVH>(DIFF) {

    init {
        setHasStableIds(true)
    }

    fun updateCoverSize(newSizePx: Int) {
        if (newSizePx > 0 && newSizePx != coverSizePx) {
            coverSizePx = newSizePx
            notifyDataSetChanged()
        }
    }

    override fun getItemId(position: Int): Long {
        val bid = getItem(position).bucketId
        return bid.toLongOrNull() ?: bid.hashCode().toLong()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): AlbumVH {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_album_card, parent, false)
        return AlbumVH(view, coverSizePx)
    }

    override fun onBindViewHolder(holder: AlbumVH, position: Int) {
        holder.bind(getItem(position), coverSizePx, onAlbumClick)
    }

    override fun onViewRecycled(holder: AlbumVH) {
        ThumbLoader.cancelPending(holder.ivCover)
        holder.ivCover.setImageDrawable(null)
        super.onViewRecycled(holder)
    }

    class AlbumVH(view: View, coverSizePx: Int) : RecyclerView.ViewHolder(view) {
        val ivCover: ImageView = view.findViewById(R.id.iv_album_cover)
        private val tvName: TextView = view.findViewById(R.id.tv_album_name)
        private val tvCount: TextView = view.findViewById(R.id.tv_album_items)

        init {
            ivCover.layoutParams = ivCover.layoutParams.apply {
                height = coverSizePx
            }
            UiInsets.clipRounded(ivCover, 16f)
        }

        fun bind(album: AlbumItem, coverSizePx: Int, onClick: (AlbumItem) -> Unit) {
            if (ivCover.layoutParams.height != coverSizePx) {
                ivCover.layoutParams = ivCover.layoutParams.apply {
                    height = coverSizePx
                }
            }
            tvName.text = album.name
            tvCount.text = itemView.resources.getQuantityString(
                R.plurals.items_count,
                album.count,
                album.count
            )
            ThumbLoader.bindThumbnail(ivCover, album.coverItem, coverSizePx)
            itemView.setOnClickListener { onClick(album) }
        }
    }

    companion object {
        private val DIFF = object : DiffUtil.ItemCallback<AlbumItem>() {
            override fun areItemsTheSame(oldItem: AlbumItem, newItem: AlbumItem): Boolean =
                oldItem.bucketId == newItem.bucketId

            override fun areContentsTheSame(oldItem: AlbumItem, newItem: AlbumItem): Boolean =
                oldItem == newItem
        }
    }
}
