package com.gallery.one

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.BitmapDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import android.widget.VideoView
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.PagerSnapHelper
import androidx.recyclerview.widget.RecyclerView
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

class ViewerActivity : Activity() {

    private val loadExecutor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())

    private lateinit var recyclerViewer: RecyclerView
    private lateinit var topBar: View
    private lateinit var bottomBar: View
    private lateinit var tvDate: TextView
    private lateinit var tvSub: TextView
    private lateinit var ivPrimary: ImageView
    private lateinit var tvPrimary: TextView
    private lateinit var tvDelete: TextView

    private var bucketId: String? = null
    private var mediaList: List<MediaItem> = emptyList()
    private var currentPos = 0
    private var controlsVisible = true
    private var activeVideoView: VideoView? = null

    private lateinit var pagerAdapter: ViewerPagerAdapter

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_viewer)

        bucketId = intent.getStringExtra(EXTRA_BUCKET_ID)
        currentPos = intent.getIntExtra(EXTRA_START_POS, 0)

        recyclerViewer = findViewById(R.id.recycler_viewer)
        topBar = findViewById(R.id.viewer_top_bar)
        bottomBar = findViewById(R.id.viewer_bottom_bar)
        tvDate = findViewById(R.id.tv_viewer_date)
        tvSub = findViewById(R.id.tv_viewer_sub)
        ivPrimary = findViewById(R.id.iv_viewer_primary)
        tvPrimary = findViewById(R.id.tv_viewer_primary)
        tvDelete = findViewById(R.id.tv_viewer_delete)

        UiInsets.applyEdgeToEdge(this, topBar, bottomBar)

        mediaList = MediaRepository.getMediaForBucket(bucketId)
        if (mediaList.isEmpty()) {
            finish()
            return
        }
        currentPos = currentPos.coerceIn(0, mediaList.size - 1)

        setupPager()
        setupActions()
        updateHeaderForPosition(currentPos)
    }

    override fun onPause() {
        super.onPause()
        activeVideoView?.pause()
    }

    override fun onDestroy() {
        activeVideoView?.stopPlayback()
        recyclerViewer.adapter = null
        recyclerViewer.recycledViewPool.clear()
        loadExecutor.shutdown()
        super.onDestroy()
    }

    private fun setupPager() {
        val dm = resources.displayMetrics
        val maxDim = maxOf(dm.widthPixels, dm.heightPixels).coerceAtMost(1440)

        pagerAdapter = ViewerPagerAdapter(
            maxDimPx = maxDim,
            onToggleChrome = { toggleChrome() },
            onVideoActivated = { vv ->
                if (activeVideoView !== vv) {
                    activeVideoView?.stopPlayback()
                    activeVideoView = vv
                }
            }
        )

        val llm = LinearLayoutManager(this, LinearLayoutManager.HORIZONTAL, false)
        recyclerViewer.layoutManager = llm
        recyclerViewer.setItemViewCacheSize(0)
        recyclerViewer.recycledViewPool.setMaxRecycledViews(0, 1)
        recyclerViewer.adapter = pagerAdapter
        val snapHelper = PagerSnapHelper()
        snapHelper.attachToRecyclerView(recyclerViewer)

        recyclerViewer.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrollStateChanged(rv: RecyclerView, newState: Int) {
                if (newState == RecyclerView.SCROLL_STATE_IDLE) {
                    val snapView = snapHelper.findSnapView(llm) ?: return
                    val pos = llm.getPosition(snapView)
                    if (pos != currentPos && pos in mediaList.indices) {
                        activeVideoView?.stopPlayback()
                        activeVideoView = null
                        currentPos = pos
                        updateHeaderForPosition(pos)
                    }
                }
            }
        })

        pagerAdapter.submit(mediaList)
        recyclerViewer.scrollToPosition(currentPos)
    }

    private fun setupActions() {
        findViewById<View>(R.id.btn_viewer_back).setOnClickListener { finish() }

        findViewById<View>(R.id.btn_viewer_primary).setOnClickListener {
            val item = currentItem() ?: return@setOnClickListener
            if (item.isTrashed) {
                MediaActionController.requestRestore(this, listOf(item)) {
                    refreshAfterMutation()
                }
            } else {
                ShareHelper.shareItems(this, listOf(item))
            }
        }

        findViewById<View>(R.id.btn_viewer_info).setOnClickListener {
            val item = currentItem() ?: return@setOnClickListener
            showDetailsDialog(item)
        }

        findViewById<View>(R.id.btn_viewer_delete).setOnClickListener {
            val item = currentItem() ?: return@setOnClickListener
            if (item.isTrashed) {
                MediaActionController.requestDeleteForever(this, listOf(item)) {
                    refreshAfterMutation()
                }
            } else {
                MediaActionController.requestMoveToBin(this, listOf(item)) {
                    refreshAfterMutation()
                }
            }
        }
    }

    private fun currentItem(): MediaItem? =
        if (currentPos in mediaList.indices) mediaList[currentPos] else null

    private fun updateHeaderForPosition(pos: Int) {
        val item = if (pos in mediaList.indices) mediaList[pos] else return
        val fmt = SimpleDateFormat("EEE, d MMM yyyy • h:mm a", Locale.getDefault())
        tvDate.text = fmt.format(Date(item.dateTakenMs))
        tvSub.text = if (item.isTrashed && item.trashedAtMs > 0L) {
            val days = DateGrouper.daysLeft(item.trashedAtMs)
            "${item.displayName} • ${getString(R.string.days_left_fmt, days)}"
        } else {
            item.displayName
        }

        if (item.isTrashed) {
            ivPrimary.setImageResource(R.drawable.ic_restore)
            tvPrimary.setText(R.string.action_restore)
            tvDelete.setText(R.string.action_delete_forever)
        } else {
            ivPrimary.setImageResource(R.drawable.ic_share)
            tvPrimary.setText(R.string.action_share)
            tvDelete.setText(R.string.action_delete)
        }
    }

    private fun toggleChrome() {
        controlsVisible = !controlsVisible
        val vis = if (controlsVisible) View.VISIBLE else View.GONE
        topBar.visibility = vis
        bottomBar.visibility = vis
    }

    private fun showDetailsDialog(item: MediaItem) {
        val fmt = SimpleDateFormat("d MMM yyyy, h:mm:ss a", Locale.getDefault())
        val sb = StringBuilder()
        sb.append("${getString(R.string.details_name)}: ${item.displayName}\n\n")
        sb.append("${getString(R.string.details_date)}: ${fmt.format(Date(item.dateTakenMs))}\n\n")
        sb.append("${getString(R.string.details_size)}: ${DateGrouper.formatBytes(item.sizeBytes)}\n\n")
        if (item.width > 0 && item.height > 0) {
            sb.append("${getString(R.string.details_resolution)}: ${item.width} x ${item.height}\n\n")
        }
        if (item.isVideo && item.durationMs > 0L) {
            sb.append("${getString(R.string.details_duration)}: ${DateGrouper.formatDuration(item.durationMs)}\n\n")
        }
        val path = if (item.originalPath.isNotEmpty()) item.originalPath else item.path
        if (path.isNotEmpty()) {
            sb.append("${getString(R.string.details_path)}: $path")
        }

        AlertDialog.Builder(this)
            .setTitle(R.string.details_title)
            .setMessage(sb.toString().trim())
            .setPositiveButton(android.R.string.ok, null)
            .show()
    }

    private fun refreshAfterMutation() {
        activeVideoView?.stopPlayback()
        activeVideoView = null
        loadExecutor.execute {
            MediaRepository.loadAll(applicationContext)
            val updated = MediaRepository.getMediaForBucket(bucketId)
            mainHandler.post {
                if (updated.isEmpty()) {
                    finish()
                    return@post
                }
                mediaList = updated
                currentPos = currentPos.coerceIn(0, updated.size - 1)
                pagerAdapter.submit(updated)
                recyclerViewer.scrollToPosition(currentPos)
                updateHeaderForPosition(currentPos)
            }
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == PermissionHelper.REQ_WRITE_LEGACY) {
            val pending = MediaActionController.pendingItems
            MediaActionController.clearPending()
            if (grantResults.isNotEmpty() &&
                grantResults[0] == PackageManager.PERMISSION_GRANTED &&
                pending.isNotEmpty()
            ) {
                MediaActionController.confirmMoveToBin(this, pending) { refreshAfterMutation() }
            } else if (pending.isNotEmpty()) {
                Toast.makeText(this, R.string.toast_action_failed, Toast.LENGTH_SHORT).show()
            }
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        when (requestCode) {
            PermissionHelper.REQ_MANAGE_ALL_FILES -> {
                val pending = MediaActionController.pendingItems
                MediaActionController.clearPending()
                if (PermissionHelper.hasAllFilesAccess() && pending.isNotEmpty()) {
                    MediaActionController.confirmMoveToBin(this, pending) { refreshAfterMutation() }
                }
            }
            MediaActionController.REQ_SYSTEM_TRASH,
            MediaActionController.REQ_SYSTEM_RESTORE,
            MediaActionController.REQ_SYSTEM_DELETE -> {
                if (resultCode == RESULT_OK) {
                    refreshAfterMutation()
                }
            }
        }
    }

    private class ViewerPagerAdapter(
        private val maxDimPx: Int,
        private val onToggleChrome: () -> Unit,
        private val onVideoActivated: (VideoView) -> Unit
    ) : RecyclerView.Adapter<ViewerPagerAdapter.PageVH>() {

        private var items: List<MediaItem> = emptyList()

        fun submit(list: List<MediaItem>) {
            items = list
            notifyDataSetChanged()
        }

        override fun getItemCount(): Int = items.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): PageVH {
            val view = LayoutInflater.from(parent.context)
                .inflate(R.layout.item_viewer_page, parent, false)
            return PageVH(view, maxDimPx, onToggleChrome, onVideoActivated)
        }

        override fun onBindViewHolder(holder: PageVH, position: Int) {
            holder.bind(items[position])
        }

        override fun onViewRecycled(holder: PageVH) {
            holder.recycle()
            super.onViewRecycled(holder)
        }

        class PageVH(
            view: View,
            private val maxDimPx: Int,
            private val onToggleChrome: () -> Unit,
            private val onVideoActivated: (VideoView) -> Unit
        ) : RecyclerView.ViewHolder(view) {

            private val zoomImage: ZoomImageView = view.findViewById(R.id.zoom_image)
            private val videoContainer: View = view.findViewById(R.id.video_container)
            private val videoView: VideoView = view.findViewById(R.id.video_view)
            private val ivPoster: ImageView = view.findViewById(R.id.iv_video_poster)
            private val btnPlay: ImageView = view.findViewById(R.id.btn_video_play)

            fun bind(item: MediaItem) {
                recycle()
                if (item.isVideo) {
                    zoomImage.visibility = View.GONE
                    videoContainer.visibility = View.VISIBLE
                    ivPoster.visibility = View.VISIBLE
                    btnPlay.visibility = View.VISIBLE
                    btnPlay.setImageResource(R.drawable.ic_play)
                    ThumbLoader.loadFullImage(ivPoster, item, maxDimPx)

                    val startOrToggle = {
                        if (videoView.isPlaying) {
                            videoView.pause()
                            btnPlay.setImageResource(R.drawable.ic_play)
                            btnPlay.visibility = View.VISIBLE
                        } else {
                            onVideoActivated(videoView)
                            ivPoster.visibility = View.GONE
                            btnPlay.visibility = View.GONE
                            videoView.setVideoURI(item.uri)
                            videoView.setOnPreparedListener { mp ->
                                mp.isLooping = false
                                videoView.start()
                            }
                            videoView.setOnCompletionListener {
                                btnPlay.setImageResource(R.drawable.ic_play)
                                btnPlay.visibility = View.VISIBLE
                                ivPoster.visibility = View.VISIBLE
                            }
                            videoView.setOnErrorListener { _, _, _ ->
                                btnPlay.visibility = View.VISIBLE
                                ivPoster.visibility = View.VISIBLE
                                Toast.makeText(
                                    itemView.context,
                                    R.string.toast_action_failed,
                                    Toast.LENGTH_SHORT
                                ).show()
                                true
                            }
                        }
                    }

                    btnPlay.setOnClickListener { startOrToggle() }
                    videoContainer.setOnClickListener {
                        if (videoView.isPlaying) {
                            videoView.pause()
                            btnPlay.setImageResource(R.drawable.ic_play)
                            btnPlay.visibility = View.VISIBLE
                        } else {
                            onToggleChrome()
                        }
                    }
                } else {
                    videoContainer.visibility = View.GONE
                    zoomImage.visibility = View.VISIBLE
                    zoomImage.resetZoom()
                    zoomImage.onSingleTap = onToggleChrome
                    ThumbLoader.loadFullImage(zoomImage, item, maxDimPx)
                }
            }

            fun recycle() {
                ThumbLoader.cancelPending(zoomImage)
                ThumbLoader.cancelPending(ivPoster)
                recycleImageViewBitmap(zoomImage)
                recycleImageViewBitmap(ivPoster)
                try {
                    videoView.stopPlayback()
                } catch (_: Exception) {
                }
            }

            private fun recycleImageViewBitmap(iv: ImageView) {
                val bmp = (iv.drawable as? BitmapDrawable)?.bitmap
                iv.setImageDrawable(null)
                if (bmp != null && !bmp.isRecycled && !ThumbLoader.isInThumbCache(bmp)) {
                    bmp.recycle()
                }
            }
        }
    }

    companion object {
        private const val EXTRA_BUCKET_ID = "extra_bucket_id"
        private const val EXTRA_START_POS = "extra_start_pos"

        fun launch(context: Context, bucketId: String?, startPos: Int) {
            val intent = Intent(context, ViewerActivity::class.java).apply {
                if (bucketId != null) putExtra(EXTRA_BUCKET_ID, bucketId)
                putExtra(EXTRA_START_POS, startPos)
            }
            context.startActivity(intent)
        }
    }
}
