package com.darkhome.launcher;

import android.content.Context;
import android.graphics.Bitmap;
import android.renderscript.Allocation;
import android.renderscript.Element;
import android.renderscript.RenderScript;
import android.renderscript.ScriptIntrinsicBlur;

/**
 * Echter, weicher Gauss-Weichzeichner fuer das Glas (laeuft auf der Grafikeinheit).
 * Das Bild wird vorher auf 1/4 verkleinert; RADIUS bestimmt, wie stark es verschwimmt.
 */
@SuppressWarnings("deprecation")
final class Blur {
    private Blur() { }

    /** 1/3-Aufloesung + Radius 1,5 = leichte, weiche Unschaerfe - Details bleiben erkennbar. */
    static final int SCALE = 3;
    static final float RADIUS = 1.5f;

    private static RenderScript rs;
    private static ScriptIntrinsicBlur script;
    private static Bitmap lastBitmap;
    private static Allocation in, out;

    static synchronized void init(Context c) {
        if (rs != null) return;
        try {
            rs = RenderScript.create(c.getApplicationContext());
            script = ScriptIntrinsicBlur.create(rs, Element.U8_4(rs));
        } catch (Throwable t) {
            rs = null;   // ohne RenderScript bleibt es beim einfachen Verkleinern
        }
    }

    /** Zeichnet b an Ort und Stelle weich (b muss ARGB_8888 und veraenderbar sein). */
    static synchronized void apply(Bitmap b, float radius) {
        if (rs == null || b == null || !b.isMutable()) return;
        try {
            if (b != lastBitmap) {
                in = Allocation.createFromBitmap(rs, b);
                out = Allocation.createTyped(rs, in.getType());
                lastBitmap = b;
            } else {
                in.copyFrom(b);
            }
            script.setRadius(Math.max(0.5f, Math.min(25f, radius)));
            script.setInput(in);
            script.forEach(out);
            out.copyTo(b);
        } catch (Throwable ignored) { }
    }

    /** Verkleinert ein Wallpaper auf 1/SCALE und zeichnet es weich. */
    static Bitmap fromWallpaper(Bitmap wallpaper, float screenW, float screenH) {
        int w = Math.max(8, Math.round(screenW / SCALE)), h = Math.max(8, Math.round(screenH / SCALE));
        Bitmap half = Bitmap.createScaledBitmap(wallpaper, w * 2, h * 2, true);    // zweistufig verkleinern
        Bitmap small = Bitmap.createScaledBitmap(half, w, h, true);
        if (half != small && half != wallpaper) half.recycle();
        Bitmap mutable = small.isMutable() && small.getConfig() == Bitmap.Config.ARGB_8888
                ? small : small.copy(Bitmap.Config.ARGB_8888, true);
        if (mutable != small && small != wallpaper) small.recycle();
        apply(mutable, RADIUS);
        return mutable;
    }
}
