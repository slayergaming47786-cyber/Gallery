package com.gallery.one

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.PorterDuff
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import java.util.concurrent.Executors

class AlbumDetailActivity : Activity() {

    private val loadExecutor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())

    private lateinit var albumHeader: View
    private lateinit var btnBack: ImageView
    private lateinit var tvTitle: TextView
    private lateinit var tvCount: TextView
    private lateinit var btnSelectAll: TextView
    private lateinit var btnSelect: TextView
    private lateinit var recyclerAlbum: RecyclerView
    private lateinit var selectionBar: View
    private lateinit var ivShare: ImageView
    private lateinit var ivDelete: ImageView

    private lateinit var timelineAdapter: TimelineAdapter
    private var bucketId: String = ""
    private var albumName: String = ""
    private var isPickMode = false
    private var pickMimePrefix: String? = null
    private var albumMedia: List<MediaItem> = emptyList()
    private var hadMediaLoaded = false
    private var selectionMode = false
    private val selectedItems = LinkedHashMap<String, MediaItem>()
    private var backToken: Any? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_album_detail)

        bucketId = intent.getStringExtra(EXTRA_BUCKET_ID) ?: ""
        albumName = intent.getStringExtra(EXTRA_ALBUM_NAME) ?: ""
        isPickMode = intent.getBooleanExtra(EXTRA_PICK_MODE, false)
        pickMimePrefix = intent.getStringExtra(EXTRA_PICK_MIME_PREFIX)
        hadMediaLoaded = savedInstanceState?.getBoolean(STATE_HAD_LOADED, false) ?: false

        albumHeader = findViewById(R.id.album_header)
        btnBack = findViewById(R.id.btn_album_back)
        tvTitle = findViewById(R.id.tv_album_title)
        tvCount = findViewById(R.id.tv_album_count)
        btnSelectAll = findViewById(R.id.btn_album_select_all)
        btnSelect = findViewById(R.id.btn_album_select)
        recyclerAlbum = findViewById(R.id.recycler_album)
        selectionBar = findViewById(R.id.album_selection_bar)
        ivShare = findViewById(R.id.iv_album_share)
        ivDelete = findViewById(R.id.iv_album_delete)

        UiInsets.applyEdgeToEdge(
            activity = this,
            topView = albumHeader,
            bottomView = selectionBar,
            contentView = recyclerAlbum,
            bottomInsetsOnContentWhenFooterHidden = true
        )
        tvTitle.text = albumName

        val textColor = ContextCompat.getColor(this, R.color.oneui_text)
        val accentColor = ContextCompat.getColor(this, R.color.oneui_accent)
        btnBack.setColorFilter(textColor, PorterDuff.Mode.SRC_IN)
        ivShare.setColorFilter(textColor, PorterDuff.Mode.SRC_IN)
        ivDelete.setColorFilter(accentColor, PorterDuff.Mode.SRC_IN)

        setupRecycler()
        setupListeners()
        if (isPickMode) {
            btnSelect.visibility = View.GONE
        }
        backToken = UiInsets.registerBackCallback(this) {
            if (selectionMode) {
                exitSelectionMode()
            } else {
                finish()
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(STATE_HAD_LOADED, hadMediaLoaded)
    }

    override fun onResume() {
        super.onResume()
        loadAlbumDataAsync(forceRepoReload = MediaRepository.cachedMedia.isEmpty())
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= TRIM_MEMORY_UI_HIDDEN) {
            ThumbLoader.clearCache()
            recyclerAlbum.recycledViewPool.clear()
        }
    }

    override fun onDestroy() {
        UiInsets.unregisterBackCallback(this, backToken)
        backToken = null
        recyclerAlbum.adapter = null
        recyclerAlbum.recycledViewPool.clear()
        loadExecutor.shutdown()
        super.onDestroy()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (selectionMode) {
            exitSelectionMode()
            return
        }
        @Suppress("DEPRECATION")
        super.onBackPressed()
    }

    private fun setupRecycler() {
        val cols = gridColumns()
        val cellSize = computeCellSizePx(cols)
        timelineAdapter = TimelineAdapter(
            cellSizePx = cellSize,
            onTileClick = { tile ->
                if (isPickMode) {
                    val data = Intent().apply {
                        data = tile.item.uri
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    setResult(RESULT_OK, data)
                    finish()
                } else if (selectionMode) {
                    toggleSelect(tile.item)
                } else {
                    ViewerActivity.launch(this, bucketId, tile.indexInMediaList)
                }
            },
            onTileLongClick = { tile ->
                if (isPickMode) return@TimelineAdapter
                if (!selectionMode) {
                    selectionMode = true
                    selectedItems.clear()
                }
                toggleSelect(tile.item)
            }
        )

        recyclerAlbum.setHasFixedSize(true)
        recyclerAlbum.setItemViewCacheSize(24)
        recyclerAlbum.itemAnimator = null
        applyGridLayout()
    }

    private fun computeCellSizePx(cols: Int): Int =
        (resources.displayMetrics.widthPixels / cols).coerceAtLeast(100)

    private fun gridColumns(): Int =
        if (resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE) 5 else 3

    private fun applyGridLayout() {
        val cols = gridColumns()
        timelineAdapter.updateCellSize(computeCellSizePx(cols))
        val glm = GridLayoutManager(this, cols)
        glm.spanSizeLookup = object : GridLayoutManager.SpanSizeLookup() {
            override fun getSpanSize(position: Int): Int {
                return if (timelineAdapter.getItemViewType(position) == TimelineAdapter.TYPE_HEADER) {
                    cols
                } else {
                    1
                }
            }
        }
        recyclerAlbum.layoutManager = glm
        if (recyclerAlbum.adapter !== timelineAdapter) {
            recyclerAlbum.adapter = timelineAdapter
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        applyGridLayout()
    }

    private fun setupListeners() {
        btnBack.setOnClickListener { finish() }

        btnSelectAll.setOnClickListener {
            if (selectedItems.size == albumMedia.size && albumMedia.isNotEmpty()) {
                selectedItems.clear()
            } else {
                selectedItems.clear()
                for (m in albumMedia) {
                    selectedItems[m.uri.toString()] = m
                }
            }
            syncSelectionUi()
        }

        btnSelect.setOnClickListener {
            if (selectionMode) {
                exitSelectionMode()
            } else if (albumMedia.isNotEmpty()) {
                selectionMode = true
                selectedItems.clear()
                syncSelectionUi()
            }
        }

        findViewById<View>(R.id.btn_album_share).setOnClickListener {
            val chosen = selectedItems.values.toList()
            if (chosen.isNotEmpty()) {
                ShareHelper.shareItems(this, chosen)
                exitSelectionMode()
            }
        }

        findViewById<View>(R.id.btn_album_delete).setOnClickListener {
            val chosen = selectedItems.values.toList()
            if (chosen.isNotEmpty()) {
                MediaActionController.requestMoveToBin(this, chosen) {
                    exitSelectionMode()
                    reloadAndRefresh()
                }
            }
        }
    }

    private fun toggleSelect(item: MediaItem) {
        val key = item.uri.toString()
        if (selectedItems.containsKey(key)) selectedItems.remove(key) else selectedItems[key] = item
        syncSelectionUi()
    }

    private fun exitSelectionMode() {
        selectionMode = false
        selectedItems.clear()
        syncSelectionUi()
    }

    private fun syncSelectionUi() {
        if (selectionMode) {
            selectionBar.visibility = View.VISIBLE
            btnSelectAll.visibility = View.VISIBLE
            btnSelect.setText(R.string.action_cancel)
            tvTitle.text = getString(R.string.selected_count_fmt, selectedItems.size)
        } else {
            selectionBar.visibility = View.GONE
            btnSelectAll.visibility = View.GONE
            btnSelect.setText(R.string.action_select)
            tvTitle.text = albumName
        }
        timelineAdapter.setSelectionState(selectionMode, selectedItems.keys)
        ViewCompat.requestApplyInsets(recyclerAlbum)
    }

    private fun loadAlbumDataAsync(forceRepoReload: Boolean) {
        val today = getString(R.string.date_today)
        val yesterday = getString(R.string.date_yesterday)
        loadExecutor.execute {
            if (forceRepoReload) {
                MediaRepository.loadAll(applicationContext)
            }
            val rawItems = MediaRepository.getMediaForBucket(bucketId)
            val items = when (pickMimePrefix) {
                "image/" -> rawItems.filter { !it.isVideo }
                "video/" -> rawItems.filter { it.isVideo }
                else -> rawItems
            }
            val timeline = DateGrouper.buildTimeline(items, today, yesterday)
            mainHandler.post {
                if (!UiInsets.isActivityAlive(this@AlbumDetailActivity)) return@post
                applyLoadedAlbumData(items, timeline)
                val shouldClose = items.isEmpty() &&
                    (forceRepoReload || hadMediaLoaded || MediaRepository.cachedMedia.isNotEmpty())
                if (shouldClose) {
                    finish()
                }
            }
        }
    }

    private fun applyLoadedAlbumData(items: List<MediaItem>, timeline: List<TimelineEntry>) {
        albumMedia = items
        if (items.isNotEmpty()) hadMediaLoaded = true
        if (selectionMode) {
            if (items.isEmpty()) {
                selectionMode = false
                selectedItems.clear()
            } else {
                val valid = items.mapTo(HashSet(items.size)) { it.uri.toString() }
                selectedItems.keys.retainAll(valid)
            }
            syncSelectionUi()
        }
        tvCount.text = resources.getQuantityString(R.plurals.items_count, items.size, items.size)
        timelineAdapter.submitList(timeline)
    }

    private fun reloadAndRefresh() {
        loadAlbumDataAsync(forceRepoReload = true)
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
                MediaActionController.confirmMoveToBin(this, pending) {
                    exitSelectionMode()
                    reloadAndRefresh()
                }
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
                    MediaActionController.confirmMoveToBin(this, pending) {
                        exitSelectionMode()
                        reloadAndRefresh()
                    }
                }
            }
            MediaActionController.REQ_SYSTEM_TRASH,
            MediaActionController.REQ_SYSTEM_RESTORE,
            MediaActionController.REQ_SYSTEM_DELETE -> {
                if (resultCode == RESULT_OK) {
                    exitSelectionMode()
                    reloadAndRefresh()
                }
            }
        }
    }

    companion object {
        private const val EXTRA_BUCKET_ID = "extra_bucket_id"
        private const val EXTRA_ALBUM_NAME = "extra_album_name"
        private const val EXTRA_PICK_MODE = "extra_pick_mode"
        private const val EXTRA_PICK_MIME_PREFIX = "extra_pick_mime_prefix"
        private const val STATE_HAD_LOADED = "state_had_loaded"

        fun launch(context: Context, bucketId: String, albumName: String) {
            val intent = Intent(context, AlbumDetailActivity::class.java).apply {
                putExtra(EXTRA_BUCKET_ID, bucketId)
                putExtra(EXTRA_ALBUM_NAME, albumName)
            }
            context.startActivity(intent)
        }

        fun launchForPick(
            activity: Activity,
            bucketId: String,
            albumName: String,
            mimePrefix: String?,
            reqCode: Int
        ) {
            val intent = Intent(activity, AlbumDetailActivity::class.java).apply {
                putExtra(EXTRA_BUCKET_ID, bucketId)
                putExtra(EXTRA_ALBUM_NAME, albumName)
                putExtra(EXTRA_PICK_MODE, true)
                if (mimePrefix != null) putExtra(EXTRA_PICK_MIME_PREFIX, mimePrefix)
            }
            @Suppress("DEPRECATION")
            activity.startActivityForResult(intent, reqCode)
        }
    }
}
