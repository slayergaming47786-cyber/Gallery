package com.gallery.one

import android.app.Activity
import android.app.AlertDialog
import android.content.IntentSender
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import java.util.concurrent.Executors

object MediaActionController {

    const val REQ_SYSTEM_TRASH = 4001
    const val REQ_SYSTEM_RESTORE = 4002
    const val REQ_SYSTEM_DELETE = 4003

    private val executor by lazy { Executors.newSingleThreadExecutor() }
    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }

    var pendingItems: List<MediaItem> = emptyList()
        private set

    fun clearPending() {
        pendingItems = emptyList()
    }

    fun requestMoveToBin(
        activity: Activity,
        items: List<MediaItem>,
        onDone: () -> Unit
    ) {
        if (items.isEmpty()) return

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            if (PermissionHelper.hasAllFilesAccess()) {
                confirmMoveToBin(activity, items, onDone)
            } else {
                pendingItems = items
                AlertDialog.Builder(activity)
                    .setTitle(R.string.trash_perm_title)
                    .setMessage(R.string.trash_perm_message)
                    .setPositiveButton(R.string.trash_perm_allow_all) { _, _ ->
                        PermissionHelper.launchAllFilesAccessSettings(activity)
                    }
                    .setNeutralButton(R.string.trash_perm_use_system) { _, _ ->
                        pendingItems = emptyList()
                        launchSystemTrash(activity, items, trash = true)
                    }
                    .setNegativeButton(R.string.action_cancel) { _, _ ->
                        pendingItems = emptyList()
                    }
                    .show()
            }
            return
        }

        if (!PermissionHelper.hasLegacyWritePermission(activity)) {
            pendingItems = items
            PermissionHelper.requestLegacyWrite(activity)
            return
        }

        confirmMoveToBin(activity, items, onDone)
    }

    fun confirmMoveToBin(
        activity: Activity,
        items: List<MediaItem>,
        onDone: () -> Unit
    ) {
        val msg = if (items.size == 1) {
            activity.getString(R.string.confirm_delete_msg_one)
        } else {
            activity.getString(R.string.confirm_delete_msg_many, items.size)
        }
        AlertDialog.Builder(activity)
            .setTitle(R.string.confirm_delete_title)
            .setMessage(msg)
            .setPositiveButton(R.string.action_delete) { _, _ ->
                val appCtx = activity.applicationContext
                executor.execute {
                    val moved = TrashManager.moveToDirectTrash(appCtx, items)
                    mainHandler.post {
                        Toast.makeText(
                            appCtx,
                            if (moved > 0) R.string.toast_moved_bin else R.string.toast_action_failed,
                            Toast.LENGTH_SHORT
                        ).show()
                        if (UiInsets.isActivityAlive(activity)) {
                            onDone()
                        }
                    }
                }
            }
            .setNegativeButton(R.string.action_cancel, null)
            .show()
    }

    fun launchSystemTrash(activity: Activity, items: List<MediaItem>, trash: Boolean) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
        try {
            val sender: IntentSender = TrashManager.createSystemTrashIntent(activity, items, trash)
                ?: return
            val req = if (trash) REQ_SYSTEM_TRASH else REQ_SYSTEM_RESTORE
            activity.startIntentSenderForResult(sender, req, null, 0, 0, 0)
        } catch (_: Exception) {
            Toast.makeText(activity, R.string.toast_action_failed, Toast.LENGTH_SHORT).show()
        }
    }

    fun requestRestore(
        activity: Activity,
        items: List<MediaItem>,
        onDone: () -> Unit
    ) {
        if (items.isEmpty()) return
        val direct = items.filter { !it.isSystemTrashed }
        val system = items.filter { it.isSystemTrashed }

        if (direct.isNotEmpty()) {
            val appCtx = activity.applicationContext
            executor.execute {
                val restored = TrashManager.restoreFromDirectTrash(appCtx, direct)
                mainHandler.post {
                    if (restored > 0) {
                        Toast.makeText(appCtx, R.string.toast_restored, Toast.LENGTH_SHORT).show()
                    }
                    if (!UiInsets.isActivityAlive(activity)) return@post
                    if (system.isNotEmpty()) {
                        launchSystemTrash(activity, system, trash = false)
                    } else {
                        onDone()
                    }
                }
            }
        } else if (system.isNotEmpty() && UiInsets.isActivityAlive(activity)) {
            launchSystemTrash(activity, system, trash = false)
        }
    }

    fun requestDeleteForever(
        activity: Activity,
        items: List<MediaItem>,
        customMessage: String? = null,
        onDone: () -> Unit
    ) {
        if (items.isEmpty()) return
        val msg = customMessage ?: activity.getString(R.string.confirm_perm_delete_msg)
        AlertDialog.Builder(activity)
            .setTitle(R.string.confirm_perm_delete_title)
            .setMessage(msg)
            .setPositiveButton(R.string.action_delete_forever) { _, _ ->
                val direct = items.filter { !it.isSystemTrashed }
                val system = items.filter { it.isSystemTrashed }
                if (direct.isNotEmpty()) {
                    val appCtx = activity.applicationContext
                    executor.execute {
                        TrashManager.deletePermanentlyDirect(appCtx, direct)
                        mainHandler.post {
                            if (system.isEmpty()) {
                                Toast.makeText(appCtx, R.string.toast_deleted, Toast.LENGTH_SHORT)
                                    .show()
                                if (UiInsets.isActivityAlive(activity)) {
                                    onDone()
                                }
                            } else if (UiInsets.isActivityAlive(activity)) {
                                launchSystemDelete(activity, system)
                            }
                        }
                    }
                } else if (system.isNotEmpty() && UiInsets.isActivityAlive(activity)) {
                    launchSystemDelete(activity, system)
                }
            }
            .setNegativeButton(R.string.action_cancel, null)
            .show()
    }

    private fun launchSystemDelete(activity: Activity, items: List<MediaItem>) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
        try {
            val sender = TrashManager.createSystemDeleteIntent(activity, items) ?: return
            activity.startIntentSenderForResult(sender, REQ_SYSTEM_DELETE, null, 0, 0, 0)
        } catch (_: Exception) {
            Toast.makeText(activity, R.string.toast_action_failed, Toast.LENGTH_SHORT).show()
        }
    }
}
