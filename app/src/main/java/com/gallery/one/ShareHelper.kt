package com.gallery.one

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.core.content.FileProvider
import java.io.File

object ShareHelper {

    fun shareItems(context: Context, items: List<MediaItem>) {
        if (items.isEmpty()) return
        val sharedItems = ArrayList<MediaItem>(items.size)
        val uris = ArrayList<Uri>(items.size)
        for (item in items) {
            val u = resolveShareableUri(context, item)
            if (u != null) {
                uris.add(u)
                sharedItems.add(item)
            }
        }
        if (uris.isEmpty()) return

        val intent = if (uris.size == 1) {
            Intent(Intent.ACTION_SEND).apply {
                type = sharedItems[0].mimeType
                putExtra(Intent.EXTRA_STREAM, uris[0])
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        } else {
            val hasImage = sharedItems.any { !it.isVideo }
            val hasVideo = sharedItems.any { it.isVideo }
            val mime = when {
                hasImage && hasVideo -> "*/*"
                hasVideo -> "video/*"
                else -> "image/*"
            }
            Intent(Intent.ACTION_SEND_MULTIPLE).apply {
                type = mime
                putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.JELLY_BEAN) {
            val clip = ClipData.newRawUri(sharedItems[0].displayName, uris[0])
            for (i in 1 until uris.size) {
                clip.addItem(ClipData.Item(uris[i]))
            }
            intent.clipData = clip
        }

        val chooser = Intent.createChooser(intent, context.getString(R.string.action_share))
        try {
            context.startActivity(chooser)
        } catch (_: Exception) {
        }
    }

    private fun resolveShareableUri(context: Context, item: MediaItem): Uri? {
        if (item.uri.scheme == "content") return item.uri
        if (item.path.isNotEmpty()) {
            val file = File(item.path)
            if (file.exists()) {
                return try {
                    FileProvider.getUriForFile(
                        context,
                        "${context.packageName}.fileprovider",
                        file
                    )
                } catch (_: Exception) {
                    null
                }
            }
        }
        return null
    }
}
