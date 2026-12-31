package app.lawnchair.wallpaper

import android.annotation.TargetApi
import android.app.WallpaperColors
import android.app.WallpaperManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.BitmapFactory
import android.graphics.Color
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.core.content.ContextCompat
import com.android.launcher3.util.Executors
import app.lawnchair.wallpaper.WallpaperColorsCompat.Companion.HINT_SUPPORTS_DARK_TEXT
import app.lawnchair.wallpaper.WallpaperColorsCompat.Companion.HINT_SUPPORTS_DARK_THEME

@TargetApi(Build.VERSION_CODES.S)
internal class WallpaperManagerCompatVS(context: Context) : WallpaperManagerCompat(context) {

    override var wallpaperColors: WallpaperColorsCompat? = null
        private set

    /** Last brightness hints measured from the wallpaper image (0 until the first measure). */
    @Volatile
    private var lastMeasuredHints = 0

    init {
        wallpaperManager.addOnColorsChangedListener(
            { colors, which ->
                if ((which and WallpaperManager.FLAG_SYSTEM) != 0) {
                    update(colors)
                    notifyChange()
                    if (colors == null) measureInBackground()
                }
            },
            Handler(Looper.getMainLooper()),
        )
        val initialColors = wallpaperManager.getWallpaperColors(WallpaperManager.FLAG_SYSTEM)
        update(initialColors)
        if (initialColors == null) measureInBackground()

        // Fork: One UI may not report color changes to third-party apps. The wallpaper-changed
        // broadcast still arrives, so measure the new wallpaper then.
        ContextCompat.registerReceiver(
            context,
            object : BroadcastReceiver() {
                override fun onReceive(c: Context, intent: Intent) {
                    Executors.UI_HELPER_EXECUTOR.execute {
                        val colors = wallpaperManager.getWallpaperColors(WallpaperManager.FLAG_SYSTEM)
                        if (colors != null) return@execute // the colors callback handles it
                        measureInBackground()
                    }
                }
            },
            IntentFilter(Intent.ACTION_WALLPAPER_CHANGED),
            ContextCompat.RECEIVER_EXPORTED,
        )
    }

    /**
     * Fork: decodes and measures the wallpaper off the main thread, then applies the result on
     * the main thread and tells listeners if it changed.
     */
    private fun measureInBackground() {
        Executors.UI_HELPER_EXECUTOR.execute {
            val hints = measureBrightnessHints()
            lastMeasuredHints = hints
            Executors.MAIN_EXECUTOR.execute {
                // The platform started reporting colors meanwhile: those win.
                if (wallpaperManager.getWallpaperColors(WallpaperManager.FLAG_SYSTEM) != null) {
                    return@execute
                }
                val old = wallpaperColors
                update(null, hints)
                if (old?.colorHints != wallpaperColors?.colorHints ||
                    old?.primaryColor != wallpaperColors?.primaryColor
                ) {
                    notifyChange()
                }
            }
        }
    }

    /**
     * Updates [wallpaperColors] from the platform colors of the system wallpaper.
     *
     * When the platform reports no colors (as on Samsung One UI), falls back to the seed color
     * One UI extracted for the wallpaper; if that is unavailable too, the colors are cleared.
     */
    private fun update(wallpaperColors: WallpaperColors?, measuredHints: Int? = null) {
        if (wallpaperColors == null) {
            // One UI returns no WallpaperColors to third-party apps, which made every
            // wallpaper-based color setting silently fall back to the default blue.
            // Samsung still exposes the seed it computed for the current wallpaper.
            // Fork: One UI hides the brightness hints too, so the "automatic" text color was always
            // white. Measure the wallpaper image ourselves (needs all-files access on Android 13+).
            // Never decode the image here (main thread): use the last measure, refreshed by
            // measureInBackground().
            val hints = measuredHints ?: lastMeasuredHints
            this.wallpaperColors = getSamsungSeedColor()?.let { WallpaperColorsCompat(it, hints) }
                ?: if (hints != 0) WallpaperColorsCompat(Color.GRAY, hints) else null
            return
        }
        val platformHints = wallpaperManager
            .getWallpaperColors(WallpaperManager.FLAG_SYSTEM)
            ?.colorHints ?: 0
        var hints = 0
        if ((platformHints and WallpaperColors.HINT_SUPPORTS_DARK_TEXT) != 0) {
            hints = hints or HINT_SUPPORTS_DARK_TEXT
        }
        if ((platformHints and WallpaperColors.HINT_SUPPORTS_DARK_THEME) != 0) {
            hints = hints or HINT_SUPPORTS_DARK_THEME
        }
        this.wallpaperColors = WallpaperColorsCompat(wallpaperColors.primaryColor.toArgb(), hints)
    }

    /**
     * One UI's hidden `WallpaperManager.getSeedColors(int which)`, which returns the seed
     * colors Samsung extracted from the wallpaper. Returns null on other builds.
     */
    private fun getSamsungSeedColor(): Int? = try {
        val seeds = WallpaperManager::class.java
            .getMethod("getSeedColors", Int::class.javaPrimitiveType)
            .invoke(wallpaperManager, WallpaperManager.FLAG_SYSTEM) as? IntArray
        seeds?.firstOrNull { it != 0 }
    } catch (_: Exception) {
        null
    }

    /**
     * Fork: works out the dark-text and dark-theme hints from the wallpaper image itself, the
     * way Android does for its own WallpaperColors. Returns 0 when the image cannot be read.
     */
    private fun measureBrightnessHints(): Int = try {
        val pfd = wallpaperManager.getWallpaperFile(WallpaperManager.FLAG_SYSTEM)
            ?: wallpaperManager.getWallpaperFile(WallpaperManager.FLAG_LOCK)
        pfd?.use { file ->
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFileDescriptor(file.fileDescriptor, null, bounds)
            var sample = 1
            while (bounds.outWidth / (sample * 2) >= 64 && bounds.outHeight / (sample * 2) >= 64) {
                sample *= 2
            }
            android.system.Os.lseek(file.fileDescriptor, 0, android.system.OsConstants.SEEK_SET)
            val bitmap = BitmapFactory.decodeFileDescriptor(
                file.fileDescriptor,
                null,
                BitmapFactory.Options().apply { inSampleSize = sample },
            ) ?: return@use 0
            val w = bitmap.width
            val h = bitmap.height
            val pixels = IntArray(w * h)
            bitmap.getPixels(pixels, 0, w, 0, 0, w, h)
            bitmap.recycle()
            var sum = 0.0
            var dark = 0
            for (p in pixels) {
                val l = Color.luminance(p).toDouble()
                sum += l
                // Black text on this pixel would have a contrast below 5.5:1.
                if (l < 0.225) dark++
            }
            val mean = sum / pixels.size
            var hints = 0
            if (mean > 0.45 && dark < pixels.size * 0.10) hints = hints or HINT_SUPPORTS_DARK_TEXT
            if (mean < 0.25) hints = hints or HINT_SUPPORTS_DARK_THEME
            hints
        } ?: 0
    } catch (e: Exception) {
        Log.w("ForkWallpaper", "cannot read wallpaper: $e")
        0
    }
}
