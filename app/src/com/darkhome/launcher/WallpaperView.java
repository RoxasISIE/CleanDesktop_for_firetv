package com.darkhome.launcher;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.ImageDecoder;
import android.graphics.Matrix;
import android.graphics.Movie;
import android.graphics.Paint;
import android.graphics.SurfaceTexture;
import android.media.MediaPlayer;
import android.media.PlaybackParams;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.Surface;
import android.view.TextureView;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;

import java.io.File;
import java.io.InputStream;
import java.nio.file.Files;

/** Zeigt das aktuelle Wallpaper: Bild, GIF oder Video – mit Farbreglern und Tempo. */
class WallpaperView extends FrameLayout {

    interface StillListener { void onStill(Bitmap still); }

    private final Handler ui = new Handler(Looper.getMainLooper());
    private View content;
    private MediaPlayer player;
    private GifView gif;
    private TextureView video;
    private String key;
    private ColorFilter filter;
    private float speed = 1f;
    private float volume = 0.5f;
    private boolean muted = true;
    private boolean resumed = true;
    private int generation = 0;

    WallpaperView(Context c) {
        super(c);
        setBackgroundColor(0xFF0E0E10);
    }

    /** Zuletzt dekodiertes Bild - so zeigt das Wallpaper-Menue es sofort (kein Schwarzbild). */
    private static String cacheKey;
    private static Bitmap cacheBmp;

    /** Laedt den Eintrag nur neu, wenn er sich wirklich geaendert hat. */
    void show(WallpaperStore.Entry e, StillListener still) {
        String k = e.solid ? "solid:" + e.id : e.id + "@" + e.modified;
        if (k.equals(key)) return;
        key = k;
        final int gen = ++generation;

        if (e.type == WallpaperStore.Type.VIDEO) {
            showVideo(e.file);
            if (still != null) still.onStill(null);
            return;
        }
        if (e.solid) {
            // Echte Farbflaeche statt hochskaliertem Mini-Bild (das gab auf dem Grafikchip ein Gittermuster)
            View v = new View(getContext());
            v.setBackgroundColor(e.color);
            swap(v);
            if (still != null) still.onStill(solidBitmap(e.color));   // nur fuers Glas
            return;
        }
        if (e.type == WallpaperStore.Type.IMAGE && k.equals(cacheKey) && cacheBmp != null) {
            showImage(cacheBmp, false);
            if (still != null) still.onStill(cacheBmp);
            return;
        }
        new Thread(() -> {
            try {
                if (e.type == WallpaperStore.Type.GIF) {
                    byte[] bytes = Files.readAllBytes(e.file.toPath());
                    Movie m = Movie.decodeByteArray(bytes, 0, bytes.length);
                    Bitmap first = BitmapFactory.decodeByteArray(bytes, 0, bytes.length);
                    ui.post(() -> {
                        if (gen != generation) return;
                        if (m != null && m.duration() > 0) showGif(m); else showImage(first);
                        if (still != null) still.onStill(first);
                    });
                } else {
                    Bitmap b = e.solid ? solidBitmap(e.color) : decodeFile(e.file);
                    ui.post(() -> {
                        if (gen != generation) return;
                        cacheKey = k; cacheBmp = b;
                        showImage(b);
                        if (still != null) still.onStill(b);
                    });
                }
            } catch (Throwable t) {
                ui.post(() -> { if (gen == generation) { key = null; showImage(null); if (still != null) still.onStill(null); } });
            }
        }, "wallpaper-load").start();
    }

    void setAdjust(ColorFilter f, float spd) {
        filter = f;
        speed = spd;
        if (content instanceof ImageView) ((ImageView) content).setColorFilter(f);
        if (gif != null) gif.setAdjust(f, spd);
        if (video != null) {
            Paint p = new Paint();
            p.setColorFilter(f);
            video.setLayerPaint(p);
        }
        applySpeed();
    }

    /** true, wenn sich das Bild bewegt (Video/GIF) - dann braucht das Glas Live-Bilder. */
    boolean isAnimated() { return video != null || gif != null; }

    /**
     * Aktuelles Bild verkleinert in dst kopieren (fuer das Live-Glas).
     * Kein neues Bitmap pro Aufruf - dst wird wiederverwendet.
     */
    boolean snapshot(Bitmap dst) {
        try {
            if (video != null && video.isAvailable() && player != null) {
                video.getBitmap(dst);
                return true;
            }
            if (gif != null) {
                gif.drawInto(dst);
                return true;
            }
        } catch (Exception ignored) { }
        return false;
    }

    /** Ton fuer Video-Wallpaper: stumm oder Lautstaerke 0 … 1. */
    void setAudio(float vol, boolean mute) {
        volume = vol;
        muted = mute;
        applyVolume();
    }

    private void applyVolume() {
        if (player == null) return;
        float v = muted ? 0f : volume;
        try { player.setVolume(v, v); } catch (Exception ignored) { }
    }

    void onResume() {
        resumed = true;
        if (player != null) try { player.start(); applySpeed(); } catch (Exception ignored) { }
        if (gif != null) gif.setRunning(true);
    }

    void onPause() {
        resumed = false;
        if (player != null) try { player.pause(); } catch (Exception ignored) { }
        if (gif != null) gif.setRunning(false);
    }

    void release() {
        releasePlayer();
        key = null;
    }

    // ---- Darstellung --------------------------------------------------------------

    private void swap(View v) { swap(v, true); }

    private void swap(View v, boolean fade) {
        releasePlayer();
        gif = null;
        video = null;
        View old = content;
        content = v;
        addView(v, new LayoutParams(-1, -1));
        if (!fade) { if (old != null) removeView(old); return; }
        v.setAlpha(0f);
        v.animate().alpha(1f).setDuration(450).setInterpolator(HomeActivity.SMOOTH)
                .withEndAction(() -> { if (old != null) removeView(old); }).start();
    }

    private void showImage(Bitmap b) { showImage(b, true); }

    private void showImage(Bitmap b, boolean fade) {
        ImageView iv = new ImageView(getContext());
        iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
        iv.setImageBitmap(b);
        iv.setColorFilter(filter);
        swap(iv, fade);
    }

    private void showGif(Movie m) {
        GifView g = new GifView(getContext(), m);
        g.setAdjust(filter, speed);
        g.setRunning(resumed);
        swap(g);
        gif = g;
    }

    private void showVideo(File f) {
        TextureView tv = new TextureView(getContext());
        Paint p = new Paint();
        p.setColorFilter(filter);
        tv.setLayerPaint(p);
        tv.setSurfaceTextureListener(new TextureView.SurfaceTextureListener() {
            @Override public void onSurfaceTextureAvailable(SurfaceTexture st, int w, int h) {
                try {
                    MediaPlayer mp = new MediaPlayer();
                    mp.setDataSource(f.getAbsolutePath());
                    mp.setSurface(new Surface(st));
                    mp.setLooping(true);
                    mp.setVolume(0f, 0f);
                    mp.setOnPreparedListener(x -> {
                        centerCrop(tv, x.getVideoWidth(), x.getVideoHeight());
                        applyVolume();
                        if (resumed) x.start();
                        applySpeed();
                    });
                    mp.setOnErrorListener((x, what, extra) -> true);
                    mp.prepareAsync();
                    player = mp;
                } catch (Exception ignored) { }
            }
            @Override public void onSurfaceTextureSizeChanged(SurfaceTexture st, int w, int h) {
                if (player != null) centerCrop(tv, player.getVideoWidth(), player.getVideoHeight());
            }
            @Override public boolean onSurfaceTextureDestroyed(SurfaceTexture st) { releasePlayer(); return true; }
            @Override public void onSurfaceTextureUpdated(SurfaceTexture st) { }
        });
        swap(tv);
        video = tv;
    }

    private void applySpeed() {
        if (player == null) return;
        try {
            if (player.isPlaying()) player.setPlaybackParams(new PlaybackParams().setSpeed(speed));
        } catch (Exception ignored) { }
    }

    private static void centerCrop(TextureView tv, int vw, int vh) {
        if (vw <= 0 || vh <= 0 || tv.getWidth() == 0) return;
        float w = tv.getWidth(), h = tv.getHeight();
        float scale = Math.max(w / vw, h / vh);
        Matrix m = new Matrix();
        m.setScale(vw * scale / w, vh * scale / h, w / 2f, h / 2f);
        tv.setTransform(m);
    }

    private void releasePlayer() {
        MediaPlayer p = player;
        player = null;
        if (p != null) try { p.release(); } catch (Exception ignored) { }
    }

    // ---- Dekodieren in Bildschirmgroesse --------------------------------------------

    /** Reine Farbflaeche (Schwarz/Weiss) - klein, wird beim Anzeigen hochskaliert. */
    static Bitmap solidBitmap(int color) {
        Bitmap b = Bitmap.createBitmap(64, 36, Bitmap.Config.ARGB_8888);
        b.eraseColor(color);
        return b;
    }

    private Bitmap decodeFile(File f) throws Exception {
        int[] screen = WallpaperStore.physicalSize(getContext());
        ImageDecoder.Source src = ImageDecoder.createSource(f);
        return ImageDecoder.decodeBitmap(src, (dec, info, s) -> {
            int w = info.getSize().getWidth(), h = info.getSize().getHeight();
            float scale = Math.max(screen[0] / (float) w, screen[1] / (float) h);
            if (scale < 1f) dec.setTargetSize(Math.max(1, Math.round(w * scale)), Math.max(1, Math.round(h * scale)));
            dec.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
        });
    }

    // ---- GIF mit einstellbarem Tempo ----------------------------------------------

    /** Spielt ein GIF Bild fuer Bild ab; die Zeit laeuft mit "Tempo" schneller/langsamer. */
    static class GifView extends View {
        private final Movie movie;
        private final Bitmap frame;
        private final Canvas frameCanvas;
        private final Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
        private final Matrix matrix = new Matrix();
        private float speed = 1f;
        private boolean running = true;
        private double pos = 0;
        private long last = 0;

        GifView(Context c, Movie m) {
            super(c);
            movie = m;
            frame = Bitmap.createBitmap(Math.max(1, m.width()), Math.max(1, m.height()), Bitmap.Config.ARGB_8888);
            frameCanvas = new Canvas(frame);
        }

        void setAdjust(ColorFilter f, float spd) { paint.setColorFilter(f); speed = spd; invalidate(); }

        void setRunning(boolean r) { running = r; last = 0; invalidate(); }

        private Canvas snapCanvas;
        private Bitmap snapTarget;
        private final Matrix snapMatrix = new Matrix();
        private final Paint snapPaint = new Paint(Paint.FILTER_BITMAP_FLAG);

        /** Aktuelles GIF-Bild bildschirmfuellend (wie angezeigt) verkleinert in dst zeichnen. */
        void drawInto(Bitmap dst) {
            if (snapTarget != dst) { snapTarget = dst; snapCanvas = new Canvas(dst); }
            float s = Math.max(dst.getWidth() / (float) frame.getWidth(), dst.getHeight() / (float) frame.getHeight());
            snapMatrix.setScale(s, s);
            snapMatrix.postTranslate((dst.getWidth() - frame.getWidth() * s) / 2f, (dst.getHeight() - frame.getHeight() * s) / 2f);
            dst.eraseColor(0xFF000000);
            snapCanvas.drawBitmap(frame, snapMatrix, snapPaint);
        }

        @Override
        protected void onDraw(Canvas cv) {
            long now = SystemClock.uptimeMillis();
            if (running && last != 0) pos += (now - last) * speed;
            last = running ? now : 0;
            int dur = Math.max(1, movie.duration());
            movie.setTime((int) (pos % dur));
            frame.eraseColor(0);
            movie.draw(frameCanvas, 0, 0);

            float w = getWidth(), h = getHeight();
            float s = Math.max(w / frame.getWidth(), h / frame.getHeight());
            matrix.setScale(s, s);
            matrix.postTranslate((w - frame.getWidth() * s) / 2f, (h - frame.getHeight() * s) / 2f);
            cv.drawBitmap(frame, matrix, paint);
            if (running) postInvalidateOnAnimation();
        }
    }
}
