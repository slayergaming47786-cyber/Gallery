package com.gallery.one

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.drawable.BitmapDrawable
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import android.widget.VideoView
import androidx.annotation.RequiresApi
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.PagerSnapHelper
import androidx.recyclerview.widget.RecyclerView
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

class ViewerActivity : Activity() {

    private interface VideoPageController {
        fun togglePlayPause()
        fun pauseForLifecycle()
        fun stopForLifecycle()
        fun seekToMs(ms: Int)
        fun setMuted(muted: Boolean)
        fun syncControlsVisibility(chromeVisible: Boolean)
        fun currentPositionMs(): Int
        fun durationMs(): Int
        fun isPlaying(): Boolean
    }

    private val loadExecutor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())

    private lateinit var recyclerViewer: RecyclerView
    private lateinit var topBar: View
    private lateinit var bottomWrapper: View
    private lateinit var videoControlsBar: View
    private lateinit var btnVideoMute: ImageView
    private lateinit var tvVideoCurrent: TextView
    private lateinit var seekVideo: SeekBar
    private lateinit var tvVideoTotal: TextView
    private lateinit var btnDelete: View
    private lateinit var tvDate: TextView
    private lateinit var tvSub: TextView
    private lateinit var ivPrimary: ImageView
    private lateinit var tvPrimary: TextView
    private lateinit var tvDelete: TextView

    private var bucketId: String? = null
    private var externalUri: Uri? = null
    private var externalMime: String? = null
    private var mediaList: List<MediaItem> = emptyList()
    private var currentPos = 0
    private var controlsVisible = true
    private var isMuted = false
    private var isUserScrubbing = false
    private var activeVideoController: VideoPageController? = null

    private lateinit var pagerAdapter: ViewerPagerAdapter
    private lateinit var snapHelper: PagerSnapHelper
    private lateinit var viewerLayoutManager: LinearLayoutManager
    private lateinit var audioManager: AudioManager
    private var audioFocusToken: Any? = null

    private val audioFocusListener = AudioManager.OnAudioFocusChangeListener { change ->
        if (change == AudioManager.AUDIOFOCUS_LOSS ||
            change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT
        ) {
            mainHandler.post {
                if (activeVideoController?.isPlaying() == true) {
                    activeVideoController?.pauseForLifecycle()
                    setChromeVisible(true)
                }
            }
        }
    }

    private val progressRunnable = object : Runnable {
        override fun run() {
            val ctrl = activeVideoController ?: return
            if (!ctrl.isPlaying()) return
            if (!isUserScrubbing) {
                updateSeekUi(ctrl.currentPositionMs(), ctrl.durationMs())
            }
            mainHandler.postDelayed(this, PROGRESS_POLL_MS)
        }
    }

    private val autoHideRunnable = Runnable {
        if (activeVideoController?.isPlaying() == true && !isUserScrubbing) {
            setChromeVisible(false)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_viewer)

        audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        bindViews()
        UiInsets.applyEdgeToEdge(this, topBar, bottomWrapper)
        setupPager()
        setupActions()
        setupVideoControlBar()

        handleLaunchIntent(intent, savedInstanceState)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        stopVideoAndTimers()
        handleLaunchIntent(intent, null)
    }

    private fun bindViews() {
        recyclerViewer = findViewById(R.id.recycler_viewer)
        topBar = findViewById(R.id.viewer_top_bar)
        bottomWrapper = findViewById(R.id.viewer_bottom_wrapper)
        videoControlsBar = findViewById(R.id.video_controls_bar)
        btnVideoMute = findViewById(R.id.btn_video_mute)
        tvVideoCurrent = findViewById(R.id.tv_video_current)
        seekVideo = findViewById(R.id.seek_video)
        tvVideoTotal = findViewById(R.id.tv_video_total)
        btnDelete = findViewById(R.id.btn_viewer_delete)
        tvDate = findViewById(R.id.tv_viewer_date)
        tvSub = findViewById(R.id.tv_viewer_sub)
        ivPrimary = findViewById(R.id.iv_viewer_primary)
        tvPrimary = findViewById(R.id.tv_viewer_primary)
        tvDelete = findViewById(R.id.tv_viewer_delete)
    }

    private fun handleLaunchIntent(launchIntent: Intent?, savedInstanceState: Bundle?) {
        val dataUri = launchIntent?.data
        val isExternal = dataUri != null || isExternalViewAction(launchIntent?.action)
        if (isExternal && dataUri != null) {
            externalUri = dataUri
            externalMime = launchIntent.type
            bucketId = null
            loadExternalUriAsync(savedInstanceState?.getInt(STATE_POS))
            return
        }

        externalUri = null
        externalMime = null
        bucketId = launchIntent?.getStringExtra(EXTRA_BUCKET_ID)
        currentPos = savedInstanceState?.getInt(STATE_POS)
            ?: (launchIntent?.getIntExtra(EXTRA_START_POS, 0) ?: 0)

        val initialList = MediaRepository.getMediaForBucket(bucketId)
        if (initialList.isNotEmpty()) {
            bindViewerList(initialList)
        } else {
            loadExecutor.execute {
                MediaRepository.loadAll(applicationContext)
                val reloaded = MediaRepository.getMediaForBucket(bucketId)
                mainHandler.post {
                    if (!UiInsets.isActivityAlive(this@ViewerActivity)) return@post
                    if (reloaded.isEmpty()) {
                        finish()
                    } else {
                        bindViewerList(reloaded)
                    }
                }
            }
        }
    }

    private fun isExternalViewAction(action: String?): Boolean {
        return action == Intent.ACTION_VIEW ||
            action == ACTION_CAMERA_REVIEW ||
            action == ACTION_MEDIA_REVIEW
    }

    private fun loadExternalUriAsync(savedPos: Int?) {
        val uri = externalUri ?: run {
            finish()
            return
        }
        val mime = externalMime
        loadExecutor.execute {
            val res = ExternalMediaResolver.resolve(applicationContext, uri, mime)
            mainHandler.post {
                if (!UiInsets.isActivityAlive(this@ViewerActivity)) return@post
                if (res.needsReadPermission) {
                    PermissionHelper.requestMediaRead(this@ViewerActivity)
                    return@post
                }
                if (res.items.isEmpty()) {
                    Toast.makeText(applicationContext, R.string.toast_action_failed, Toast.LENGTH_SHORT)
                        .show()
                    finish()
                    return@post
                }
                currentPos = savedPos ?: res.startPos
                bindViewerList(res.items)
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt(STATE_POS, currentPos)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        recyclerViewer.post {
            if (currentPos in mediaList.indices) {
                recyclerViewer.scrollToPosition(currentPos)
            }
        }
    }

    override fun onPause() {
        super.onPause()
        mainHandler.removeCallbacks(progressRunnable)
        mainHandler.removeCallbacks(autoHideRunnable)
        activeVideoController?.pauseForLifecycle()
        abandonAudioFocus()
        setChromeVisible(true)
    }

    override fun onStop() {
        super.onStop()
        stopVideoAndTimers()
    }

    override fun onDestroy() {
        stopVideoAndTimers()
        recyclerViewer.adapter = null
        recyclerViewer.recycledViewPool.clear()
        loadExecutor.shutdown()
        super.onDestroy()
    }

    private fun stopVideoAndTimers() {
        mainHandler.removeCallbacks(progressRunnable)
        mainHandler.removeCallbacks(autoHideRunnable)
        activeVideoController?.stopForLifecycle()
        activeVideoController = null
        abandonAudioFocus()
    }

    private fun bindViewerList(list: List<MediaItem>) {
        mediaList = list
        currentPos = currentPos.coerceIn(0, list.size - 1)
        pagerAdapter.submit(list)
        recyclerViewer.scrollToPosition(currentPos)
        updateHeaderForPosition(currentPos)
    }

    private fun setupPager() {
        val dm = resources.displayMetrics
        val maxDim = maxOf(dm.widthPixels, dm.heightPixels).coerceAtMost(1440)

        pagerAdapter = ViewerPagerAdapter(
            maxDimPx = maxDim,
            onToggleChrome = { setChromeVisible(!controlsVisible) },
            onVideoActivated = { controller ->
                if (activeVideoController !== controller) {
                    activeVideoController?.stopForLifecycle()
                    activeVideoController = controller
                }
                controller.setMuted(isMuted)
            },
            onPlaybackStateChanged = { controller, playing, posMs, durMs ->
                if (activeVideoController !== controller && playing) {
                    activeVideoController?.stopForLifecycle()
                    activeVideoController = controller
                }
                updateSeekUi(posMs, durMs)
                mainHandler.removeCallbacks(progressRunnable)
                mainHandler.removeCallbacks(autoHideRunnable)
                if (playing) {
                    if (!isMuted) requestAudioFocus() else abandonAudioFocus()
                    mainHandler.postDelayed(progressRunnable, PROGRESS_POLL_MS)
                    scheduleAutoHide()
                } else {
                    abandonAudioFocus()
                    setChromeVisible(true)
                }
            }
        )

        viewerLayoutManager = LinearLayoutManager(this, LinearLayoutManager.HORIZONTAL, false)
        recyclerViewer.layoutManager = viewerLayoutManager
        recyclerViewer.setItemViewCacheSize(0)
        recyclerViewer.recycledViewPool.setMaxRecycledViews(0, 1)
        recyclerViewer.adapter = pagerAdapter
        snapHelper = PagerSnapHelper()
        snapHelper.attachToRecyclerView(recyclerViewer)

        recyclerViewer.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrollStateChanged(rv: RecyclerView, newState: Int) {
                if (newState == RecyclerView.SCROLL_STATE_IDLE) {
                    syncCurrentSnapPosition()
                }
            }
        })
    }

    private fun currentPageController(): VideoPageController? {
        activeVideoController?.let { return it }
        val vh = recyclerViewer.findViewHolderForAdapterPosition(currentPos)
            as? ViewerPagerAdapter.PageVH
        return vh?.pageController()
    }

    private fun syncCurrentSnapPosition() {
        if (!::snapHelper.isInitialized || !::viewerLayoutManager.isInitialized) return
        val snapView = snapHelper.findSnapView(viewerLayoutManager) ?: return
        val pos = viewerLayoutManager.getPosition(snapView)
        if (pos != currentPos && pos in mediaList.indices) {
            stopVideoAndTimers()
            currentPos = pos
            setChromeVisible(true)
            updateHeaderForPosition(pos)
        }
    }

    private fun setupVideoControlBar() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            seekVideo.splitTrack = false
        }
        btnVideoMute.setOnClickListener {
            isMuted = !isMuted
            btnVideoMute.setImageResource(
                if (isMuted) R.drawable.ic_volume_off else R.drawable.ic_volume_on
            )
            currentPageController()?.setMuted(isMuted)
            if (currentPageController()?.isPlaying() == true) {
                if (isMuted) abandonAudioFocus() else requestAudioFocus()
                scheduleAutoHide()
            }
        }

        seekVideo.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onStartTrackingTouch(sb: SeekBar?) {
                isUserScrubbing = true
                mainHandler.removeCallbacks(autoHideRunnable)
                mainHandler.removeCallbacks(progressRunnable)
            }

            override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                if (!fromUser) return
                val ctrl = currentPageController()
                val itemDur = currentItem()?.durationMs?.toInt() ?: 0
                val totalMs = maxOf(ctrl?.durationMs() ?: 0, itemDur)
                if (totalMs <= 0) return
                val targetMs = ((progress.toLong() * totalMs.toLong()) / 1000L).toInt()
                tvVideoCurrent.text = DateGrouper.formatDuration(targetMs.toLong())
                tvVideoTotal.text = DateGrouper.formatDuration(totalMs.toLong())
                ctrl?.seekToMs(targetMs)
            }

            override fun onStopTrackingTouch(sb: SeekBar?) {
                isUserScrubbing = false
                val ctrl = currentPageController() ?: return
                if (ctrl.isPlaying()) {
                    mainHandler.postDelayed(progressRunnable, PROGRESS_POLL_MS)
                    scheduleAutoHide()
                }
            }
        })
    }

    private fun updateSeekUi(posMs: Int, durMs: Int) {
        val total = maxOf(durMs, currentItem()?.durationMs?.toInt() ?: 0).coerceAtLeast(0)
        val clampedPos = posMs.coerceIn(0, total.coerceAtLeast(0))
        tvVideoCurrent.text = DateGrouper.formatDuration(clampedPos.toLong())
        tvVideoTotal.text = DateGrouper.formatDuration(total.toLong())
        seekVideo.progress = if (total > 0) {
            ((clampedPos.toLong() * 1000L) / total.toLong()).toInt().coerceIn(0, 1000)
        } else {
            0
        }
    }

    private fun scheduleAutoHide() {
        mainHandler.removeCallbacks(autoHideRunnable)
        if (currentPageController()?.isPlaying() == true && !isUserScrubbing) {
            mainHandler.postDelayed(autoHideRunnable, AUTO_HIDE_MS)
        }
    }

    private fun setupActions() {
        findViewById<View>(R.id.btn_viewer_back).setOnClickListener { finish() }

        findViewById<View>(R.id.btn_viewer_primary).setOnClickListener {
            syncCurrentSnapPosition()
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
            syncCurrentSnapPosition()
            val item = currentItem() ?: return@setOnClickListener
            showDetailsDialog(item)
        }

        btnDelete.setOnClickListener {
            syncCurrentSnapPosition()
            val item = currentItem() ?: return@setOnClickListener
            if (item.isExternalReadOnly) return@setOnClickListener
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
        tvSub.text = if (item.isTrashed && (item.trashedAtMs > 0L || item.expiresAtMs > 0L)) {
            val days = DateGrouper.daysLeftForItem(item)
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
        btnDelete.visibility = if (item.isExternalReadOnly) View.GONE else View.VISIBLE

        btnVideoMute.setImageResource(
            if (isMuted) R.drawable.ic_volume_off else R.drawable.ic_volume_on
        )
        if (item.isVideo) {
            updateSeekUi(0, item.durationMs.toInt())
            videoControlsBar.visibility = if (controlsVisible) View.VISIBLE else View.GONE
        } else {
            videoControlsBar.visibility = View.GONE
        }
    }

    private fun setChromeVisible(visible: Boolean) {
        controlsVisible = visible
        val vis = if (visible) View.VISIBLE else View.GONE
        topBar.visibility = vis
        bottomWrapper.visibility = vis
        val item = currentItem()
        videoControlsBar.visibility = if (visible && item?.isVideo == true) View.VISIBLE else View.GONE
        val ctrl = currentPageController()
        ctrl?.syncControlsVisibility(visible)
        if (visible && ctrl?.isPlaying() == true) {
            scheduleAutoHide()
        } else {
            mainHandler.removeCallbacks(autoHideRunnable)
        }
    }

    private fun showDetailsDialog(item: MediaItem) {
        val fmt = SimpleDateFormat("d MMM yyyy, h:mm:ss a", Locale.getDefault())
        val sb = StringBuilder()
        sb.append("${getString(R.string.details_name)}: ${item.displayName}\n\n")
        sb.append("${getString(R.string.details_date)}: ${fmt.format(Date(item.dateTakenMs))}\n\n")
        if (item.sizeBytes > 0L) {
            sb.append("${getString(R.string.details_size)}: ${DateGrouper.formatBytes(item.sizeBytes)}\n\n")
        }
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
        stopVideoAndTimers()
        loadExecutor.execute {
            MediaRepository.loadAll(applicationContext)
            val updated = MediaRepository.getMediaForBucket(bucketId)
            mainHandler.post {
                if (!UiInsets.isActivityAlive(this@ViewerActivity)) return@post
                if (updated.isEmpty()) {
                    finish()
                    return@post
                }
                bindViewerList(updated)
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun requestAudioFocus() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            audioFocusToken = Api26VideoHelper.requestFocus(audioManager, audioFocusListener)
        } else {
            audioManager.requestAudioFocus(
                audioFocusListener,
                AudioManager.STREAM_MUSIC,
                AudioManager.AUDIOFOCUS_GAIN_TRANSIENT
            )
        }
    }

    @Suppress("DEPRECATION")
    private fun abandonAudioFocus() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Api26VideoHelper.abandonFocus(audioManager, audioFocusToken)
            audioFocusToken = null
        } else {
            audioManager.abandonAudioFocus(audioFocusListener)
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        when (requestCode) {
            PermissionHelper.REQ_MEDIA_READ -> {
                if (externalUri != null && PermissionHelper.hasAnyMediaAccess(this)) {
                    loadExternalUriAsync(null)
                } else if (externalUri != null) {
                    Toast.makeText(applicationContext, R.string.toast_action_failed, Toast.LENGTH_SHORT)
                        .show()
                    finish()
                }
            }
            PermissionHelper.REQ_WRITE_LEGACY -> {
                val pending = MediaActionController.pendingItems
                MediaActionController.clearPending()
                if (grantResults.isNotEmpty() &&
                    grantResults[0] == PackageManager.PERMISSION_GRANTED &&
                    pending.isNotEmpty()
                ) {
                    MediaActionController.confirmMoveToBin(this, pending) { refreshAfterMutation() }
                } else if (pending.isNotEmpty()) {
                    Toast.makeText(applicationContext, R.string.toast_action_failed, Toast.LENGTH_SHORT)
                        .show()
                }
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

    @RequiresApi(Build.VERSION_CODES.O)
    private object Api26VideoHelper {
        fun seekClosest(mp: MediaPlayer, msec: Int) {
            try {
                mp.seekTo(msec.toLong(), MediaPlayer.SEEK_CLOSEST)
            } catch (_: Exception) {
                mp.seekTo(msec)
            }
        }

        fun requestFocus(
            am: AudioManager,
            listener: AudioManager.OnAudioFocusChangeListener
        ): Any {
            val attrs = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
                .build()
            val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
                .setAudioAttributes(attrs)
                .setOnAudioFocusChangeListener(listener)
                .build()
            am.requestAudioFocus(req)
            return req
        }

        fun abandonFocus(am: AudioManager, token: Any?) {
            val req = token as? AudioFocusRequest ?: return
            am.abandonAudioFocusRequest(req)
        }
    }

    private class ViewerPagerAdapter(
        private val maxDimPx: Int,
        private val onToggleChrome: () -> Unit,
        private val onVideoActivated: (VideoPageController) -> Unit,
        private val onPlaybackStateChanged: (VideoPageController, Boolean, Int, Int) -> Unit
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
            return PageVH(view, maxDimPx, onToggleChrome, onVideoActivated, onPlaybackStateChanged)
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
            private val onVideoActivated: (VideoPageController) -> Unit,
            private val onPlaybackStateChanged: (VideoPageController, Boolean, Int, Int) -> Unit
        ) : RecyclerView.ViewHolder(view) {

            private val zoomImage: ZoomImageView = view.findViewById(R.id.zoom_image)
            private val videoContainer: View = view.findViewById(R.id.video_container)
            private val videoView: VideoView = view.findViewById(R.id.video_view)
            private val ivPoster: ImageView = view.findViewById(R.id.iv_video_poster)
            private val btnPlay: ImageView = view.findViewById(R.id.btn_video_play)

            private var boundItem: MediaItem? = null
            private var isPrepared = false
            private var isPreparing = false
            private var pausePositionMs = 0
            private var totalDurationMs = 0
            private var muted = false
            private var mediaPlayer: MediaPlayer? = null

            private val controller = object : VideoPageController {
                override fun togglePlayPause() {
                    val item = boundItem ?: return
                    if (!item.isVideo) return
                    if (videoView.isPlaying) {
                        pauseForLifecycle()
                    } else if (isPrepared) {
                        onVideoActivated(this)
                        ivPoster.visibility = View.GONE
                        videoView.visibility = View.VISIBLE
                        btnPlay.setImageResource(R.drawable.ic_pause)
                        btnPlay.visibility = View.VISIBLE
                        videoView.keepScreenOn = true
                        videoView.start()
                        onPlaybackStateChanged(
                            this,
                            true,
                            currentPositionMs(),
                            durationMs()
                        )
                    } else if (!isPreparing) {
                        startPrepareAndPlay(item)
                    }
                }

                override fun pauseForLifecycle() {
                    if (videoView.isPlaying) {
                        pausePositionMs = currentPositionMs()
                        videoView.pause()
                    }
                    videoView.keepScreenOn = false
                    btnPlay.setImageResource(R.drawable.ic_play)
                    btnPlay.visibility = View.VISIBLE
                    onPlaybackStateChanged(this, false, pausePositionMs, durationMs())
                }

                override fun stopForLifecycle() {
                    if (isPrepared) {
                        pausePositionMs = currentPositionMs()
                    }
                    isPrepared = false
                    isPreparing = false
                    mediaPlayer = null
                    videoView.keepScreenOn = false
                    try {
                        videoView.stopPlayback()
                    } catch (_: Exception) {
                    }
                    videoView.visibility = View.GONE
                    ivPoster.visibility = View.VISIBLE
                    btnPlay.setImageResource(R.drawable.ic_play)
                    btnPlay.visibility = View.VISIBLE
                    onPlaybackStateChanged(this, false, pausePositionMs, durationMs())
                }

                override fun seekToMs(ms: Int) {
                    val maxDur = durationMs()
                    val clamped = if (maxDur > 0) ms.coerceIn(0, maxDur) else ms.coerceAtLeast(0)
                    pausePositionMs = clamped
                    if (isPrepared) {
                        val mp = mediaPlayer
                        if (mp != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                            Api26VideoHelper.seekClosest(mp, clamped)
                        } else {
                            videoView.seekTo(clamped)
                        }
                    }
                }

                override fun setMuted(muted: Boolean) {
                    this@PageVH.muted = muted
                    val vol = if (muted) 0f else 1f
                    try {
                        mediaPlayer?.setVolume(vol, vol)
                    } catch (_: Exception) {
                    }
                }

                override fun syncControlsVisibility(chromeVisible: Boolean) {
                    if (boundItem?.isVideo != true) return
                    if (videoView.isPlaying) {
                        btnPlay.setImageResource(R.drawable.ic_pause)
                        btnPlay.visibility = if (chromeVisible) View.VISIBLE else View.GONE
                    } else {
                        btnPlay.setImageResource(R.drawable.ic_play)
                        btnPlay.visibility = View.VISIBLE
                    }
                }

                override fun currentPositionMs(): Int {
                    return if (isPrepared) {
                        try {
                            videoView.currentPosition.coerceAtLeast(0)
                        } catch (_: Exception) {
                            pausePositionMs
                        }
                    } else {
                        pausePositionMs
                    }
                }

                override fun durationMs(): Int {
                    val preparedDur = if (isPrepared) {
                        try {
                            videoView.duration.coerceAtLeast(0)
                        } catch (_: Exception) {
                            totalDurationMs
                        }
                    } else {
                        totalDurationMs
                    }
                    return maxOf(preparedDur, (boundItem?.durationMs ?: 0L).toInt()).coerceAtLeast(0)
                }

                override fun isPlaying(): Boolean = try {
                    videoView.isPlaying
                } catch (_: Exception) {
                    false
                }
            }

            fun pageController(): VideoPageController? =
                if (boundItem?.isVideo == true) controller else null

            fun bind(item: MediaItem) {
                recycle()
                boundItem = item
                totalDurationMs = item.durationMs.toInt().coerceAtLeast(0)

                if (item.isVideo) {
                    zoomImage.visibility = View.GONE
                    videoContainer.visibility = View.VISIBLE
                    videoView.visibility = View.GONE
                    ivPoster.visibility = View.VISIBLE
                    btnPlay.visibility = View.VISIBLE
                    btnPlay.setImageResource(R.drawable.ic_play)
                    ThumbLoader.loadFullImage(ivPoster, item, maxDimPx)

                    btnPlay.setOnClickListener { controller.togglePlayPause() }
                    videoContainer.setOnClickListener { onToggleChrome() }
                } else {
                    videoContainer.visibility = View.GONE
                    videoView.visibility = View.GONE
                    zoomImage.visibility = View.VISIBLE
                    zoomImage.resetZoom()
                    zoomImage.onSingleTap = onToggleChrome
                    ThumbLoader.loadFullImage(zoomImage, item, maxDimPx)
                }
            }

            private fun startPrepareAndPlay(item: MediaItem) {
                isPreparing = true
                onVideoActivated(controller)
                ivPoster.visibility = View.GONE
                videoView.visibility = View.VISIBLE
                btnPlay.setImageResource(R.drawable.ic_pause)
                btnPlay.visibility = View.VISIBLE
                videoView.keepScreenOn = true
                videoView.setVideoURI(item.uri)
                videoView.setOnPreparedListener { mp ->
                    isPreparing = false
                    isPrepared = true
                    mediaPlayer = mp
                    mp.isLooping = false
                    val vol = if (muted) 0f else 1f
                    try {
                        mp.setVolume(vol, vol)
                    } catch (_: Exception) {
                    }
                    totalDurationMs = maxOf(mp.duration, totalDurationMs).coerceAtLeast(0)
                    if (pausePositionMs > 0) {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                            Api26VideoHelper.seekClosest(mp, pausePositionMs)
                        } else {
                            videoView.seekTo(pausePositionMs)
                        }
                    }
                    videoView.start()
                    onPlaybackStateChanged(controller, true, pausePositionMs, controller.durationMs())
                }
                videoView.setOnCompletionListener {
                    isPrepared = false
                    isPreparing = false
                    mediaPlayer = null
                    pausePositionMs = 0
                    videoView.keepScreenOn = false
                    videoView.visibility = View.GONE
                    btnPlay.setImageResource(R.drawable.ic_play)
                    btnPlay.visibility = View.VISIBLE
                    ivPoster.visibility = View.VISIBLE
                    onPlaybackStateChanged(controller, false, 0, controller.durationMs())
                }
                videoView.setOnErrorListener { _, _, _ ->
                    isPrepared = false
                    isPreparing = false
                    mediaPlayer = null
                    pausePositionMs = 0
                    videoView.keepScreenOn = false
                    videoView.visibility = View.GONE
                    btnPlay.setImageResource(R.drawable.ic_play)
                    btnPlay.visibility = View.VISIBLE
                    ivPoster.visibility = View.VISIBLE
                    onPlaybackStateChanged(controller, false, 0, controller.durationMs())
                    Toast.makeText(
                        itemView.context.applicationContext,
                        R.string.toast_action_failed,
                        Toast.LENGTH_SHORT
                    ).show()
                    true
                }
            }

            fun recycle() {
                boundItem = null
                isPrepared = false
                isPreparing = false
                pausePositionMs = 0
                totalDurationMs = 0
                mediaPlayer = null
                videoView.keepScreenOn = false
                ThumbLoader.cancelPending(zoomImage)
                ThumbLoader.cancelPending(ivPoster)
                recycleImageViewBitmap(zoomImage)
                recycleImageViewBitmap(ivPoster)
                try {
                    videoView.stopPlayback()
                } catch (_: Exception) {
                }
                videoView.visibility = View.GONE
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
        private const val STATE_POS = "state_pos"
        private const val ACTION_CAMERA_REVIEW = "com.android.camera.action.REVIEW"
        private const val ACTION_MEDIA_REVIEW = "android.provider.action.REVIEW"
        private const val PROGRESS_POLL_MS = 250L
        private const val AUTO_HIDE_MS = 3500L

        fun launch(context: Context, bucketId: String?, startPos: Int) {
            val intent = Intent(context, ViewerActivity::class.java).apply {
                if (bucketId != null) putExtra(EXTRA_BUCKET_ID, bucketId)
                putExtra(EXTRA_START_POS, startPos)
            }
            context.startActivity(intent)
        }
    }
}
