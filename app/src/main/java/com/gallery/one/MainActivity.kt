package com.gallery.one

import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.database.ContentObserver
import android.graphics.PorterDuff
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import java.util.concurrent.Executors

class MainActivity : Activity() {

    private val loadExecutor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())

    private lateinit var headerBar: View
    private lateinit var tvHeaderTitle: TextView
    private lateinit var tvHeaderSubtitle: TextView
    private lateinit var btnHeaderSelectAll: TextView
    private lateinit var btnHeaderAction: TextView
    private lateinit var bannerLimited: View
    private lateinit var btnManageAccess: TextView
    private lateinit var tvBinBanner: TextView
    private lateinit var recyclerMain: RecyclerView
    private lateinit var layoutEmpty: View
    private lateinit var tvEmptyTitle: TextView
    private lateinit var tvEmptyDesc: TextView
    private lateinit var btnGrantPerm: TextView

    private lateinit var bottomContainer: View
    private lateinit var bottomTabs: View
    private lateinit var bottomSelection: View
    private lateinit var ivTabPictures: ImageView
    private lateinit var tvTabPictures: TextView
    private lateinit var ivTabAlbums: ImageView
    private lateinit var tvTabAlbums: TextView
    private lateinit var tabBin: View
    private lateinit var ivTabBin: ImageView
    private lateinit var tvTabBin: TextView
    private lateinit var ivSelPrimary: ImageView
    private lateinit var tvSelPrimary: TextView
    private lateinit var ivSelDelete: ImageView
    private lateinit var tvSelDelete: TextView

    private lateinit var timelineAdapter: TimelineAdapter
    private lateinit var albumAdapter: AlbumAdapter

    private var activeTab = TAB_PICTURES
    private var isPickMode = false
    private var pickMimePrefix: String? = null
    private var selectionMode = false
    private val selectedItems = LinkedHashMap<String, MediaItem>()
    private var currentTimeline: List<TimelineEntry> = emptyList()
    private var currentBinTimeline: List<TimelineEntry> = emptyList()
    private var currentMediaList: List<MediaItem> = emptyList()
    private var currentAlbums: List<AlbumItem> = emptyList()
    private var currentBin: List<MediaItem> = emptyList()

    private var askedInitialPermission = false
    private var manualPermClickPending = false
    private var mediaObserver: ContentObserver? = null
    private var backCallback: Any? = null

    private val reloadRunnable = Runnable { reloadMedia() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        MediaRepository.retainUiSession()

        activeTab = savedInstanceState?.getInt(STATE_ACTIVE_TAB, TAB_PICTURES) ?: TAB_PICTURES
        val act = intent?.action
        isPickMode = act == Intent.ACTION_GET_CONTENT || act == Intent.ACTION_PICK
        pickMimePrefix = resolvePickMimePrefix(intent?.type)
        if (isPickMode && activeTab == TAB_BIN) {
            activeTab = TAB_PICTURES
        }

        bindViews()
        if (isPickMode) {
            tabBin.visibility = View.GONE
        }
        UiInsets.applyEdgeToEdge(this, headerBar, bottomContainer, recyclerMain)
        setupRecyclerAndAdapters()
        setupClickListeners()
        registerBackDispatcher()
        updateTabUi()

        if (!PermissionHelper.hasAnyMediaAccess(this)) {
            askedInitialPermission = true
            PermissionHelper.requestMediaRead(this)
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt(STATE_ACTIVE_TAB, activeTab)
    }

    override fun onStart() {
        super.onStart()
        registerMediaObserver()
    }

    override fun onResume() {
        super.onResume()
        reloadMedia()
    }

    override fun onStop() {
        super.onStop()
        unregisterMediaObserver()
        mainHandler.removeCallbacks(reloadRunnable)
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= TRIM_MEMORY_UI_HIDDEN) {
            ThumbLoader.clearCache()
            recyclerMain.recycledViewPool.clear()
        }
    }

    override fun onDestroy() {
        unregisterBackDispatcher()
        loadExecutor.shutdown()
        val lastSession = MediaRepository.releaseUiSessionAndCheckClear()
        if (isFinishing) {
            recyclerMain.adapter = null
            recyclerMain.recycledViewPool.clear()
            if (lastSession) {
                ThumbLoader.clearCache()
                MediaRepository.clearMemoryCache()
            }
        }
        super.onDestroy()
    }

    private fun bindViews() {
        headerBar = findViewById(R.id.header_bar)
        tvHeaderTitle = findViewById(R.id.tv_header_title)
        tvHeaderSubtitle = findViewById(R.id.tv_header_subtitle)
        btnHeaderSelectAll = findViewById(R.id.btn_header_select_all)
        btnHeaderAction = findViewById(R.id.btn_header_action)
        bannerLimited = findViewById(R.id.banner_limited)
        btnManageAccess = findViewById(R.id.btn_manage_access)
        tvBinBanner = findViewById(R.id.tv_bin_banner)
        recyclerMain = findViewById(R.id.recycler_main)
        layoutEmpty = findViewById(R.id.layout_empty)
        tvEmptyTitle = findViewById(R.id.tv_empty_title)
        tvEmptyDesc = findViewById(R.id.tv_empty_desc)
        btnGrantPerm = findViewById(R.id.btn_grant_perm)

        bottomContainer = findViewById(R.id.bottom_container)
        bottomTabs = findViewById(R.id.bottom_tabs)
        bottomSelection = findViewById(R.id.bottom_selection_actions)
        ivTabPictures = findViewById(R.id.iv_tab_pictures)
        tvTabPictures = findViewById(R.id.tv_tab_pictures)
        ivTabAlbums = findViewById(R.id.iv_tab_albums)
        tvTabAlbums = findViewById(R.id.tv_tab_albums)
        tabBin = findViewById(R.id.tab_bin)
        ivTabBin = findViewById(R.id.iv_tab_bin)
        tvTabBin = findViewById(R.id.tv_tab_bin)
        ivSelPrimary = findViewById(R.id.iv_sel_primary)
        tvSelPrimary = findViewById(R.id.tv_sel_primary)
        ivSelDelete = findViewById(R.id.iv_sel_delete)
        tvSelDelete = findViewById(R.id.tv_sel_delete)
    }

    private fun setupRecyclerAndAdapters() {
        val cellSize = computeCellSizePx(gridColumns())
        val albumCoverSize = computeAlbumCoverSizePx(albumColumns())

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
                    toggleSelectItem(tile.item)
                } else {
                    val bucket = if (activeTab == TAB_BIN) MediaRepository.BUCKET_RECYCLE_BIN else null
                    ViewerActivity.launch(this, bucket, tile.indexInMediaList)
                }
            },
            onTileLongClick = { tile ->
                if (isPickMode) return@TimelineAdapter
                if (!selectionMode) {
                    enterSelectionMode(tile.item)
                } else {
                    toggleSelectItem(tile.item)
                }
            }
        )

        albumAdapter = AlbumAdapter(
            coverSizePx = albumCoverSize,
            onAlbumClick = { album ->
                if (isPickMode) {
                    AlbumDetailActivity.launchForPick(
                        this,
                        album.bucketId,
                        album.name,
                        pickMimePrefix,
                        REQ_PICK_ALBUM
                    )
                } else {
                    AlbumDetailActivity.launch(this, album.bucketId, album.name)
                }
            }
        )

        recyclerMain.setHasFixedSize(true)
        recyclerMain.setItemViewCacheSize(24)
        recyclerMain.itemAnimator = null
        applyLayoutManagerForTab()
    }

    private fun computeCellSizePx(cols: Int): Int =
        (resources.displayMetrics.widthPixels / cols).coerceAtLeast(100)

    private fun computeAlbumCoverSizePx(cols: Int): Int {
        val dm = resources.displayMetrics
        return ((dm.widthPixels - (32 * dm.density).toInt()) / cols).coerceAtLeast(140)
    }

    private fun gridColumns(): Int =
        if (resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE) 5 else 3

    private fun albumColumns(): Int =
        if (resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE) 3 else 2

    private fun applyLayoutManagerForTab() {
        if (activeTab == TAB_ALBUMS) {
            val cols = albumColumns()
            albumAdapter.updateCoverSize(computeAlbumCoverSizePx(cols))
            recyclerMain.layoutManager = GridLayoutManager(this, cols)
            if (recyclerMain.adapter !== albumAdapter) {
                recyclerMain.adapter = albumAdapter
            }
        } else {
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
            recyclerMain.layoutManager = glm
            if (recyclerMain.adapter !== timelineAdapter) {
                recyclerMain.adapter = timelineAdapter
            }
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        applyLayoutManagerForTab()
    }

    private fun setupClickListeners() {
        findViewById<LinearLayout>(R.id.tab_pictures).setOnClickListener { switchTab(TAB_PICTURES) }
        findViewById<LinearLayout>(R.id.tab_albums).setOnClickListener { switchTab(TAB_ALBUMS) }
        findViewById<LinearLayout>(R.id.tab_bin).setOnClickListener { switchTab(TAB_BIN) }

        btnHeaderSelectAll.setOnClickListener {
            val pool = if (activeTab == TAB_BIN) currentBin else currentMediaList
            if (selectedItems.size == pool.size && pool.isNotEmpty()) {
                selectedItems.clear()
            } else {
                selectedItems.clear()
                for (m in pool) {
                    selectedItems[m.uri.toString()] = m
                }
            }
            syncSelectionUi()
        }

        btnHeaderAction.setOnClickListener {
            if (selectionMode) {
                exitSelectionMode()
            } else if (activeTab == TAB_BIN && currentBin.isNotEmpty()) {
                MediaActionController.requestDeleteForever(
                    activity = this,
                    items = currentBin,
                    customMessage = resources.getQuantityString(
                        R.plurals.confirm_empty_bin_msg,
                        currentBin.size,
                        currentBin.size
                    ),
                    onDone = { reloadMedia() }
                )
            } else if (activeTab != TAB_ALBUMS) {
                val list = if (activeTab == TAB_BIN) currentBin else currentMediaList
                if (list.isNotEmpty()) {
                    enterSelectionMode(null)
                }
            }
        }

        findViewById<View>(R.id.btn_sel_share_or_restore).setOnClickListener {
            val chosen = selectedItems.values.toList()
            if (chosen.isEmpty()) return@setOnClickListener
            if (activeTab == TAB_BIN) {
                MediaActionController.requestRestore(this, chosen) {
                    exitSelectionMode()
                    reloadMedia()
                }
            } else {
                ShareHelper.shareItems(this, chosen)
                exitSelectionMode()
            }
        }

        findViewById<View>(R.id.btn_sel_delete).setOnClickListener {
            val chosen = selectedItems.values.toList()
            if (chosen.isEmpty()) return@setOnClickListener
            if (activeTab == TAB_BIN) {
                MediaActionController.requestDeleteForever(this, chosen) {
                    exitSelectionMode()
                    reloadMedia()
                }
            } else {
                MediaActionController.requestMoveToBin(this, chosen) {
                    exitSelectionMode()
                    reloadMedia()
                }
            }
        }

        btnGrantPerm.setOnClickListener {
            manualPermClickPending = true
            PermissionHelper.requestMediaRead(this)
        }
        btnManageAccess.setOnClickListener { PermissionHelper.requestMediaRead(this) }
    }

    private fun switchTab(tab: Int) {
        if (activeTab == tab) return
        if (selectionMode) exitSelectionMode()
        activeTab = tab
        applyLayoutManagerForTab()
        updateTabUi()
        renderActiveTab()
    }

    private fun enterSelectionMode(initialItem: MediaItem?) {
        selectionMode = true
        selectedItems.clear()
        if (initialItem != null) {
            selectedItems[initialItem.uri.toString()] = initialItem
        }
        syncSelectionUi()
    }

    private fun exitSelectionMode() {
        selectionMode = false
        selectedItems.clear()
        syncSelectionUi()
    }

    private fun toggleSelectItem(item: MediaItem) {
        val key = item.uri.toString()
        if (selectedItems.containsKey(key)) {
            selectedItems.remove(key)
        } else {
            selectedItems[key] = item
        }
        syncSelectionUi()
    }

    private fun syncSelectionUi() {
        if (selectionMode) {
            bottomTabs.visibility = View.GONE
            bottomSelection.visibility = View.VISIBLE
            btnHeaderSelectAll.visibility = View.VISIBLE
            btnHeaderAction.visibility = View.VISIBLE
            btnHeaderAction.setText(R.string.action_cancel)
            tvHeaderTitle.text = getString(R.string.selected_count_fmt, selectedItems.size)
            tvHeaderSubtitle.visibility = View.GONE

            val textColor = ContextCompat.getColor(this, R.color.oneui_text)
            val accentColor = ContextCompat.getColor(this, R.color.oneui_accent)
            if (activeTab == TAB_BIN) {
                ivSelPrimary.setImageResource(R.drawable.ic_restore)
                tvSelPrimary.setText(R.string.action_restore)
                tvSelDelete.setText(R.string.action_delete_forever)
            } else {
                ivSelPrimary.setImageResource(R.drawable.ic_share)
                tvSelPrimary.setText(R.string.action_share)
                tvSelDelete.setText(R.string.action_delete)
            }
            ivSelPrimary.setColorFilter(textColor, PorterDuff.Mode.SRC_IN)
            ivSelDelete.setColorFilter(accentColor, PorterDuff.Mode.SRC_IN)
        } else {
            bottomTabs.visibility = View.VISIBLE
            bottomSelection.visibility = View.GONE
            btnHeaderSelectAll.visibility = View.GONE
            updateTabUi()
        }

        timelineAdapter.setSelectionState(selectionMode, selectedItems.keys)
    }

    private fun updateTabUi() {
        val accent = ContextCompat.getColor(this, R.color.oneui_accent)
        val inactive = ContextCompat.getColor(this, R.color.oneui_nav_inactive)

        ivTabPictures.setColorFilter(if (activeTab == TAB_PICTURES) accent else inactive, PorterDuff.Mode.SRC_IN)
        tvTabPictures.setTextColor(if (activeTab == TAB_PICTURES) accent else inactive)

        ivTabAlbums.setColorFilter(if (activeTab == TAB_ALBUMS) accent else inactive, PorterDuff.Mode.SRC_IN)
        tvTabAlbums.setTextColor(if (activeTab == TAB_ALBUMS) accent else inactive)

        ivTabBin.setColorFilter(if (activeTab == TAB_BIN) accent else inactive, PorterDuff.Mode.SRC_IN)
        tvTabBin.setTextColor(if (activeTab == TAB_BIN) accent else inactive)

        tvTabBin.text = if (currentBin.isNotEmpty()) {
            "${getString(R.string.tab_bin)} (${currentBin.size})"
        } else {
            getString(R.string.tab_bin)
        }

        if (!selectionMode) {
            when (activeTab) {
                TAB_PICTURES -> {
                    tvHeaderTitle.setText(R.string.tab_pictures)
                    btnHeaderAction.visibility =
                        if (!isPickMode && currentMediaList.isNotEmpty()) View.VISIBLE else View.GONE
                    btnHeaderAction.setText(R.string.action_select)
                }
                TAB_ALBUMS -> {
                    tvHeaderTitle.setText(R.string.tab_albums)
                    btnHeaderAction.visibility = View.GONE
                }
                TAB_BIN -> {
                    tvHeaderTitle.setText(R.string.tab_bin)
                    btnHeaderAction.visibility =
                        if (currentBin.isNotEmpty()) View.VISIBLE else View.GONE
                    btnHeaderAction.setText(R.string.bin_empty_btn)
                }
            }
        }

        tvBinBanner.visibility =
            if (activeTab == TAB_BIN && currentBin.isNotEmpty()) View.VISIBLE else View.GONE
        bannerLimited.visibility =
            if (activeTab != TAB_BIN && PermissionHelper.hasPartialVisualAccessOnly(this)) {
                View.VISIBLE
            } else {
                View.GONE
            }
    }

    private fun reloadMedia() {
        val today = getString(R.string.date_today)
        val yesterday = getString(R.string.date_yesterday)
        loadExecutor.execute {
            val (rawMedia, rawAlbums, bin) = MediaRepository.loadAll(applicationContext)
            val media = when (pickMimePrefix) {
                "image/" -> rawMedia.filter { !it.isVideo }
                "video/" -> rawMedia.filter { it.isVideo }
                else -> rawMedia
            }
            val albums = if (pickMimePrefix != null) {
                MediaRepository.buildAlbums(media)
            } else {
                rawAlbums
            }
            val timeline = DateGrouper.buildTimeline(media, today, yesterday)
            val binTimeline = DateGrouper.buildTimeline(bin, today, yesterday)
            mainHandler.post {
                if (!UiInsets.isActivityAlive(this@MainActivity)) return@post
                currentMediaList = media
                currentAlbums = albums
                currentBin = bin
                currentTimeline = timeline
                currentBinTimeline = binTimeline
                pruneSelectionForActiveTab()
                renderActiveTab()
                if (selectionMode) {
                    syncSelectionUi()
                }
            }
        }
    }

    private fun pruneSelectionForActiveTab() {
        if (!selectionMode) return
        val pool = if (activeTab == TAB_BIN) currentBin else currentMediaList
        if (pool.isEmpty()) {
            selectionMode = false
            selectedItems.clear()
            return
        }
        val validKeys = pool.mapTo(HashSet(pool.size)) { it.uri.toString() }
        selectedItems.keys.retainAll(validKeys)
    }

    private fun renderActiveTab() {
        updateTabUi()
        val hasPerm = PermissionHelper.hasAnyMediaAccess(this)
        if (!hasPerm && activeTab != TAB_BIN) {
            recyclerMain.visibility = View.GONE
            layoutEmpty.visibility = View.VISIBLE
            tvEmptyTitle.setText(R.string.perm_title)
            tvEmptyDesc.visibility = View.VISIBLE
            btnGrantPerm.visibility = View.VISIBLE
            tvHeaderSubtitle.visibility = View.GONE
            return
        }

        tvEmptyDesc.visibility = View.GONE
        btnGrantPerm.visibility = View.GONE

        when (activeTab) {
            TAB_PICTURES -> {
                if (currentTimeline.isEmpty()) {
                    recyclerMain.visibility = View.GONE
                    layoutEmpty.visibility = View.VISIBLE
                    tvEmptyTitle.setText(R.string.empty_pictures)
                    tvHeaderSubtitle.visibility = View.GONE
                } else {
                    layoutEmpty.visibility = View.GONE
                    recyclerMain.visibility = View.VISIBLE
                    timelineAdapter.submitList(currentTimeline)
                    if (!selectionMode) {
                        tvHeaderSubtitle.text = resources.getQuantityString(
                            R.plurals.items_count,
                            currentMediaList.size,
                            currentMediaList.size
                        )
                        tvHeaderSubtitle.visibility = View.VISIBLE
                    }
                }
            }
            TAB_ALBUMS -> {
                if (currentAlbums.isEmpty()) {
                    recyclerMain.visibility = View.GONE
                    layoutEmpty.visibility = View.VISIBLE
                    tvEmptyTitle.setText(R.string.empty_pictures)
                    tvHeaderSubtitle.visibility = View.GONE
                } else {
                    layoutEmpty.visibility = View.GONE
                    recyclerMain.visibility = View.VISIBLE
                    albumAdapter.submitList(currentAlbums)
                    tvHeaderSubtitle.text = resources.getQuantityString(
                        R.plurals.albums_count,
                        currentAlbums.size,
                        currentAlbums.size
                    )
                    tvHeaderSubtitle.visibility = View.VISIBLE
                }
            }
            TAB_BIN -> {
                if (currentBin.isEmpty()) {
                    recyclerMain.visibility = View.GONE
                    layoutEmpty.visibility = View.VISIBLE
                    tvEmptyTitle.setText(R.string.empty_bin)
                    tvHeaderSubtitle.visibility = View.GONE
                } else {
                    layoutEmpty.visibility = View.GONE
                    recyclerMain.visibility = View.VISIBLE
                    timelineAdapter.submitList(currentBinTimeline)
                    if (!selectionMode) {
                        tvHeaderSubtitle.text = resources.getQuantityString(
                            R.plurals.items_count,
                            currentBin.size,
                            currentBin.size
                        )
                        tvHeaderSubtitle.visibility = View.VISIBLE
                    }
                }
            }
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == PermissionHelper.REQ_MEDIA_READ) {
            val wasManual = manualPermClickPending
            manualPermClickPending = false
            if (!PermissionHelper.hasAnyMediaAccess(this) &&
                wasManual &&
                !PermissionHelper.shouldShowMediaRationale(this)
            ) {
                PermissionHelper.openAppSettings(this)
            }
            reloadMedia()
        } else if (requestCode == PermissionHelper.REQ_WRITE_LEGACY) {
            val pending = MediaActionController.pendingItems
            MediaActionController.clearPending()
            if (grantResults.isNotEmpty() &&
                grantResults[0] == PackageManager.PERMISSION_GRANTED &&
                pending.isNotEmpty()
            ) {
                MediaActionController.confirmMoveToBin(this, pending) {
                    exitSelectionMode()
                    reloadMedia()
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
            REQ_PICK_ALBUM -> {
                if (resultCode == RESULT_OK && data != null) {
                    setResult(RESULT_OK, data)
                    finish()
                }
            }
            PermissionHelper.REQ_MANAGE_ALL_FILES -> {
                val pending = MediaActionController.pendingItems
                MediaActionController.clearPending()
                if (PermissionHelper.hasAllFilesAccess() && pending.isNotEmpty()) {
                    MediaActionController.confirmMoveToBin(this, pending) {
                        exitSelectionMode()
                        reloadMedia()
                    }
                }
            }
            MediaActionController.REQ_SYSTEM_TRASH,
            MediaActionController.REQ_SYSTEM_RESTORE,
            MediaActionController.REQ_SYSTEM_DELETE -> {
                if (resultCode == RESULT_OK) {
                    exitSelectionMode()
                    reloadMedia()
                }
            }
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (!handleBackNavigation()) {
            @Suppress("DEPRECATION")
            super.onBackPressed()
        }
    }

    private fun handleBackNavigation(): Boolean {
        if (selectionMode) {
            exitSelectionMode()
            return true
        }
        if (activeTab != TAB_PICTURES) {
            switchTab(TAB_PICTURES)
            return true
        }
        return false
    }

    private fun registerBackDispatcher() {
        backCallback = UiInsets.registerBackCallback(this) {
            if (!handleBackNavigation()) {
                finish()
            }
        }
    }

    private fun unregisterBackDispatcher() {
        UiInsets.unregisterBackCallback(this, backCallback)
        backCallback = null
    }

    private fun registerMediaObserver() {
        if (mediaObserver != null) return
        val obs = object : ContentObserver(mainHandler) {
            override fun onChange(selfChange: Boolean) {
                mainHandler.removeCallbacks(reloadRunnable)
                mainHandler.postDelayed(reloadRunnable, 350L)
            }
        }
        mediaObserver = obs
        try {
            contentResolver.registerContentObserver(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                true,
                obs
            )
            contentResolver.registerContentObserver(
                MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
                true,
                obs
            )
        } catch (_: Exception) {
        }
    }

    private fun unregisterMediaObserver() {
        val obs = mediaObserver ?: return
        try {
            contentResolver.unregisterContentObserver(obs)
        } catch (_: Exception) {
        }
        mediaObserver = null
    }

    private fun resolvePickMimePrefix(mime: String?): String? {
        if (mime.isNullOrBlank()) return null
        return when {
            mime == "vnd.android.cursor.dir/image" || mime.startsWith("image/", ignoreCase = true) -> "image/"
            mime == "vnd.android.cursor.dir/video" || mime.startsWith("video/", ignoreCase = true) -> "video/"
            else -> null
        }
    }

    companion object {
        private const val TAB_PICTURES = 0
        private const val TAB_ALBUMS = 1
        private const val TAB_BIN = 2
        private const val REQ_PICK_ALBUM = 4101
        private const val STATE_ACTIVE_TAB = "state_active_tab"
    }
}
