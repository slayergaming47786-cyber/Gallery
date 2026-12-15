# Gallery (One UI Style)

Ultra-lightweight, bloat-free **Samsung One UI-inspired Gallery** for **Android 4.0 (API 14)** through **Android 17+**.

## Key Features

- **Date-Wise Timeline First:** Opens straight to **Pictures** grouped by date (`Today`, `Yesterday`, `Day, Date`) showing photos, videos (with duration pill), and screenshots together.
- **One UI Experience:** Clean light & AMOLED dark themes, rounded media cards, 3-tab bottom bar (**Pictures**, **Albums**, **Recycle Bin**), full-screen swipe viewer with pinch/double-tap zoom, inline video playback, and detailed EXIF/file info dialog.
- **Recycle Bin with 7-Day Auto-Delete:**
  - Delete photos/videos to Recycle Bin, **Restore** back to original location, or **Delete permanently** / **Empty Bin**.
  - Items older than **7 days** are automatically purged when Gallery opens — using **0% background CPU and 0 MB background RAM**.
- **Lazy, Minimal Permissions:**
  - Requests only media read access at launch (`READ_MEDIA_IMAGES` / `READ_MEDIA_VIDEO` on Android 13+, `READ_EXTERNAL_STORAGE` on Android 4–12).
  - Requests write / `All files access` (`MANAGE_EXTERNAL_STORAGE`) **only when deleting**, with automatic `MediaStore` system Trash fallback on Android 11+ if declined.
- **Near-Zero RAM & 0% Idle Load:**
  - No background services, no `WorkManager`, no Glide/Coil/AppCompat/Material bloat, and single-dex friendly for Android 4.0 devices.
  - `LruCache` thumbnails evict immediately on `TRIM_MEMORY_UI_HIDDEN` / close, and background worker threads auto-terminate after 5s idle.

## Release Signing & Updates

Release APKs are built with **R8 minification and resource shrinking** (`isMinifyEnabled = true`, `isShrinkResources = true`) and signed using a persistent keystore stored in GitHub Actions Secrets so future versions update cleanly over previous installs.

## Build Locally

```bash
gradle testDebugUnitTest lintDebug assembleRelease
```
