package com.gallery.one

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView

class TimelineAdapter(
    private var cellSizePx: Int,
    private val onTileClick: (TimelineEntry.MediaTile) -> Unit,
    private val onTileLongClick: (TimelineEntry.MediaTile) -> Unit
) : ListAdapter<TimelineEntry, RecyclerView.ViewHolder>(DIFF) {

    private var selectionMode = false
    private val selectedKeys = HashSet<String>()

    init {
        setHasStableIds(true)
    }

    fun updateCellSize(newSizePx: Int) {
        if (newSizePx > 0 && newSizePx != cellSizePx) {
            cellSizePx = newSizePx
            notifyDataSetChanged()
        }
    }

    fun setSelectionState(enabled: Boolean, selected: Set<String>) {
        val modeChanged = selectionMode != enabled
        selectionMode = enabled
        selectedKeys.clear()
        selectedKeys.addAll(selected)
        if (modeChanged) {
            notifyDataSetChanged()
        } else {
            notifyItemRangeChanged(0, itemCount, PAYLOAD_SELECTION)
        }
    }

    override fun getItemId(position: Int): Long {
        return when (val entry = getItem(position)) {
            is TimelineEntry.DateHeader -> entry.dayKey xor 0x4000000000000000L
            is TimelineEntry.MediaTile -> entry.item.id
        }
    }

    override fun getItemViewType(position: Int): Int {
        return when (getItem(position)) {
            is TimelineEntry.DateHeader -> TYPE_HEADER
            is TimelineEntry.MediaTile -> TYPE_TILE
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val inflater = LayoutInflater.from(parent.context)
        return if (viewType == TYPE_HEADER) {
            val view = inflater.inflate(R.layout.item_date_header, parent, false)
            HeaderVH(view)
        } else {
            val view = inflater.inflate(R.layout.item_media_tile, parent, false)
            TileVH(view, cellSizePx)
        }
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        when (val entry = getItem(position)) {
            is TimelineEntry.DateHeader -> (holder as HeaderVH).bind(entry)
            is TimelineEntry.MediaTile -> {
                val vh = holder as TileVH
                vh.bind(
                    entry = entry,
                    cellSizePx = cellSizePx,
                    selectionMode = selectionMode,
                    isSelected = selectedKeys.contains(entry.item.uri.toString()),
                    onClick = onTileClick,
                    onLongClick = onTileLongClick
                )
            }
        }
    }

    override fun onBindViewHolder(
        holder: RecyclerView.ViewHolder,
        position: Int,
        payloads: MutableList<Any>
    ) {
        if (payloads.contains(PAYLOAD_SELECTION) && holder is TileVH) {
            val entry = getItem(position) as? TimelineEntry.MediaTile ?: return
            holder.bindSelection(
                selectionMode = selectionMode,
                isSelected = selectedKeys.contains(entry.item.uri.toString())
            )
            return
        }
        super.onBindViewHolder(holder, position, payloads)
    }

    override fun onViewRecycled(holder: RecyclerView.ViewHolder) {
        if (holder is TileVH) {
            ThumbLoader.cancelPending(holder.ivThumb)
            holder.ivThumb.setImageDrawable(null)
        }
        super.onViewRecycled(holder)
    }

    class HeaderVH(view: View) : RecyclerView.ViewHolder(view) {
        private val tvTitle: TextView = view.findViewById(R.id.tv_date_title)
        private val tvCount: TextView = view.findViewById(R.id.tv_date_count)

        fun bind(entry: TimelineEntry.DateHeader) {
            tvTitle.text = entry.title
            tvCount.text = itemView.resources.getQuantityString(
                R.plurals.items_count,
                entry.count,
                entry.count
            )
        }
    }

    class TileVH(view: View, cellSizePx: Int) : RecyclerView.ViewHolder(view) {
        val ivThumb: ImageView = view.findViewById(R.id.iv_thumb)
        private val viewScrim: View = view.findViewById(R.id.view_selected_scrim)
        private val tvBadge: TextView = view.findViewById(R.id.tv_badge_bottom)
        private val ivCheck: ImageView = view.findViewById(R.id.iv_check)

        init {
            ivThumb.layoutParams = ivThumb.layoutParams.apply {
                height = cellSizePx
            }
            UiInsets.clipRounded(ivThumb, 8f)
        }

        fun bind(
            entry: TimelineEntry.MediaTile,
            cellSizePx: Int,
            selectionMode: Boolean,
            isSelected: Boolean,
            onClick: (TimelineEntry.MediaTile) -> Unit,
            onLongClick: (TimelineEntry.MediaTile) -> Unit
        ) {
            val item = entry.item
            if (ivThumb.layoutParams.height != cellSizePx) {
                ivThumb.layoutParams = ivThumb.layoutParams.apply {
                    height = cellSizePx
                }
            }
            ThumbLoader.bindThumbnail(ivThumb, item, cellSizePx)

            if (item.isTrashed && (item.trashedAtMs > 0L || item.expiresAtMs > 0L)) {
                val days = DateGrouper.daysLeftForItem(item)
                tvBadge.text = itemView.context.getString(R.string.days_left_fmt, days)
                tvBadge.visibility = View.VISIBLE
            } else if (item.isVideo) {
                tvBadge.text = DateGrouper.formatDuration(item.durationMs)
                tvBadge.visibility = View.VISIBLE
            } else {
                tvBadge.visibility = View.GONE
            }

            bindSelection(selectionMode, isSelected)

            itemView.setOnClickListener { onClick(entry) }
            itemView.setOnLongClickListener {
                onLongClick(entry)
                true
            }
        }

        fun bindSelection(selectionMode: Boolean, isSelected: Boolean) {
            if (!selectionMode) {
                ivCheck.visibility = View.GONE
                viewScrim.visibility = View.GONE
                return
            }
            ivCheck.visibility = View.VISIBLE
            if (isSelected) {
                viewScrim.visibility = View.VISIBLE
                ivCheck.setBackgroundResource(R.drawable.bg_check_on)
                ivCheck.setImageResource(R.drawable.ic_check)
            } else {
                viewScrim.visibility = View.GONE
                ivCheck.setBackgroundResource(R.drawable.bg_check_off)
                ivCheck.setImageDrawable(null)
            }
        }
    }

    companion object {
        const val TYPE_HEADER = 0
        const val TYPE_TILE = 1
        private const val PAYLOAD_SELECTION = "payload_selection"

        private val DIFF = object : DiffUtil.ItemCallback<TimelineEntry>() {
            override fun areItemsTheSame(oldItem: TimelineEntry, newItem: TimelineEntry): Boolean {
                return when {
                    oldItem is TimelineEntry.DateHeader && newItem is TimelineEntry.DateHeader ->
                        oldItem.dayKey == newItem.dayKey
                    oldItem is TimelineEntry.MediaTile && newItem is TimelineEntry.MediaTile ->
                        oldItem.item.uri == newItem.item.uri
                    else -> false
                }
            }

            override fun areContentsTheSame(oldItem: TimelineEntry, newItem: TimelineEntry): Boolean {
                return oldItem == newItem
            }
        }
    }
}
