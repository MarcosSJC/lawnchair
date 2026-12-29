package com.android.launcher3.widget;

import android.app.WallpaperManager;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Rect;
import android.os.ParcelFileDescriptor;
import android.util.Log;
import android.view.View;
import android.view.WindowManager;

import androidx.annotation.Nullable;

import com.android.launcher3.util.Executors;

import java.util.Collections;
import java.util.Set;
import java.util.WeakHashMap;

/**
 * Fork: a small, heavily blurred copy of the home-screen wallpaper, shared by every glass
 * widget so each one can show the wallpaper behind it as frosted glass.
 */
public final class ForkGlassWallpaper {

    private static final String TAG = "ForkGlass";
    /** Width of the blurred copy; it is drawn stretched, so it only needs to be small. */
    private static final int BLUR_WIDTH = 96;
    private static final int BLUR_RADIUS = 4;

    @Nullable private static Bitmap sBlurred;
    private static int sWallpaperId = Integer.MIN_VALUE;
    private static boolean sLoading;
    private static long sLastIdCheck;
    private static final Set<View> sWaiting =
            Collections.newSetFromMap(new WeakHashMap<>());

    private ForkGlassWallpaper() { }

    /**
     * Returns the blurred wallpaper, or null while it is being prepared; {@code requester} is
     * redrawn once it is ready (or when the wallpaper changes).
     */
    @Nullable
    public static Bitmap get(Context context, View requester) {
        // Asking for the wallpaper id is a system call: do it at most every couple of seconds.
        long now = android.os.SystemClock.uptimeMillis();
        int id = sWallpaperId;
        if (sBlurred == null || now - sLastIdCheck > 2000) {
            sLastIdCheck = now;
            try {
                id = WallpaperManager.getInstance(context)
                        .getWallpaperId(WallpaperManager.FLAG_SYSTEM);
            } catch (Exception e) {
                id = sWallpaperId;
            }
        }
        if (id == sWallpaperId && sBlurred != null) {
            return sBlurred;
        }
        sWaiting.add(requester);
        if (!sLoading) {
            sLoading = true;
            final int loadId = id;
            final Context app = context.getApplicationContext();
            Executors.UI_HELPER_EXECUTOR.execute(() -> {
                Bitmap b = load(app);
                Executors.MAIN_EXECUTOR.execute(() -> {
                    sLoading = false;
                    sWallpaperId = loadId;
                    if (b != null) sBlurred = b;
                    for (View v : sWaiting.toArray(new View[0])) {
                        if (v != null) v.invalidate();
                    }
                    sWaiting.clear();
                });
            });
        }
        return sBlurred;
    }

    /** Size of the screen the wallpaper is fitted to. */
    public static Rect screenBounds(Context context) {
        WindowManager wm = context.getSystemService(WindowManager.class);
        return wm.getCurrentWindowMetrics().getBounds();
    }

    @Nullable
    private static Bitmap load(Context context) {
        WallpaperManager wm = WallpaperManager.getInstance(context);
        try (ParcelFileDescriptor pfd = open(wm)) {
            if (pfd == null) return null;
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeFileDescriptor(pfd.getFileDescriptor(), null, bounds);
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null;
            int sample = 1;
            while (bounds.outWidth / (sample * 2) >= BLUR_WIDTH * 2) sample *= 2;
            android.system.Os.lseek(pfd.getFileDescriptor(), 0, android.system.OsConstants.SEEK_SET);
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inSampleSize = sample;
            opts.inPreferredConfig = Bitmap.Config.ARGB_8888;
            Bitmap src = BitmapFactory.decodeFileDescriptor(pfd.getFileDescriptor(), null, opts);
            if (src == null) return null;
            int h = Math.max(1, Math.round(src.getHeight() * (BLUR_WIDTH / (float) src.getWidth())));
            Bitmap small = Bitmap.createScaledBitmap(src, BLUR_WIDTH, h, true);
            if (small != src) src.recycle();
            Bitmap out = small.copy(Bitmap.Config.ARGB_8888, true);
            small.recycle();
            boxBlur(out, BLUR_RADIUS, 3);
            return out;
        } catch (Exception e) {
            Log.w(TAG, "could not blur wallpaper", e);
            return null;
        }
    }

    @Nullable
    private static ParcelFileDescriptor open(WallpaperManager wm) {
        ParcelFileDescriptor pfd = wm.getWallpaperFile(WallpaperManager.FLAG_SYSTEM);
        return pfd != null ? pfd : wm.getWallpaperFile(WallpaperManager.FLAG_LOCK);
    }

    /** Repeated box blur (close to a gaussian), horizontal then vertical, clamped edges. */
    private static void boxBlur(Bitmap bmp, int r, int passes) {
        int w = bmp.getWidth(), h = bmp.getHeight();
        int[] a = new int[w * h];
        int[] b = new int[w * h];
        bmp.getPixels(a, 0, w, 0, 0, w, h);
        for (int p = 0; p < passes; p++) {
            blurLine(a, b, w, h, r, true);
            blurLine(b, a, w, h, r, false);
        }
        bmp.setPixels(a, 0, w, 0, 0, w, h);
    }

    private static void blurLine(int[] in, int[] out, int w, int h, int r, boolean horizontal) {
        int lines = horizontal ? h : w;
        int len = horizontal ? w : h;
        int div = r * 2 + 1;
        for (int l = 0; l < lines; l++) {
            int sr = 0, sg = 0, sb = 0;
            for (int i = -r; i <= r; i++) {
                int c = in[index(l, clamp(i, len), w, horizontal)];
                sr += (c >> 16) & 0xFF; sg += (c >> 8) & 0xFF; sb += c & 0xFF;
            }
            for (int i = 0; i < len; i++) {
                out[index(l, i, w, horizontal)] =
                        0xFF000000 | ((sr / div) << 16) | ((sg / div) << 8) | (sb / div);
                int add = in[index(l, clamp(i + r + 1, len), w, horizontal)];
                int rem = in[index(l, clamp(i - r, len), w, horizontal)];
                sr += ((add >> 16) & 0xFF) - ((rem >> 16) & 0xFF);
                sg += ((add >> 8) & 0xFF) - ((rem >> 8) & 0xFF);
                sb += (add & 0xFF) - (rem & 0xFF);
            }
        }
    }

    private static int clamp(int i, int len) {
        return i < 0 ? 0 : (i >= len ? len - 1 : i);
    }

    private static int index(int line, int i, int w, boolean horizontal) {
        return horizontal ? line * w + i : i * w + line;
    }
}
