package com.darkhome.launcher;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.view.View;
import android.view.ViewOutlineProvider;

/** Selbst gezeichnete Symbole und die Glasflaeche fuers Dock. */
final class Icons {
    private Icons() { }

    static final int MENU = 0, SEARCH = 1, GEAR = 2, HOME = 3, EDIT = 4, REFRESH = 5, FILTER = 6, GRID = 7, LIST = 8;

    static int mix(int a, int b, float p) {
        int aa = a >>> 24, ar = (a >> 16) & 0xFF, ag = (a >> 8) & 0xFF, ab = a & 0xFF;
        int ba = b >>> 24, br = (b >> 16) & 0xFF, bg = (b >> 8) & 0xFF, bb = b & 0xFF;
        return ((int) (aa + (ba - aa) * p) << 24) | ((int) (ar + (br - ar) * p) << 16)
                | ((int) (ag + (bg - ag) * p) << 8) | (int) (ab + (bb - ab) * p);
    }

    /**
     * Gemeinsames Glas fuer alle Knoepfe: dieselbe leichte Unschaerfe des Wallpapers wie
     * beim Dock (wird von der GlassView gesetzt), kaum Toenung, Schimmer oben, feine Kante.
     */
    static final class Glass {
        private Glass() { }
        static Bitmap blurred;

        // Verlaeufe zwischenspeichern (vorher: neue Objekte bei jedem Zeichnen = Ruckeln beim Scrollen)
        private static final android.util.LongSparseArray<LinearGradient> GRADS = new android.util.LongSparseArray<>();
        private static final Matrix GM = new Matrix();
        static LinearGradient grad(int id, int c0, int c1, int c2, float p1, float h, float top) {
            long key = ((long) id << 32) | (Math.round(h) & 0xffffffffL);
            LinearGradient g = GRADS.get(key);
            if (g == null) {
                g = c2 == 0 && p1 < 0
                        ? new LinearGradient(0, 0, 0, Math.max(1f, h), c0, c1, Shader.TileMode.CLAMP)
                        : new LinearGradient(0, 0, 0, Math.max(1f, h), new int[]{c0, c1, c2}, new float[]{0f, p1, 1f}, Shader.TileMode.CLAMP);
                GRADS.put(key, g);
            }
            GM.setTranslate(0, top);
            g.setLocalMatrix(GM);
            return g;
        }
        /** zaehlt hoch, wenn sich der Hintergrund aendert (auch bei Live-Video) */
        static int version;
        /** true = heller Hintergrund (z.B. Weiss) -> Symbole dunkel statt weiss */
        static boolean light;

        /** Mittlere Helligkeit aus 24 Stichproben; ab ~62 % gilt der Hintergrund als hell. */
        static void updateLight(Bitmap b) {
            if (b == null) { light = false; return; }
            float sum = 0; int n = 0;
            for (int y = 1; y <= 4; y++) for (int x = 1; x <= 6; x++) {
                int c = b.getPixel(Math.min(b.getWidth() - 1, b.getWidth() * x / 7), Math.min(b.getHeight() - 1, b.getHeight() * y / 5));
                sum += (0.299f * ((c >> 16) & 0xFF) + 0.587f * ((c >> 8) & 0xFF) + 0.114f * (c & 0xFF)) / 255f; n++;
            }
            light = sum / n > 0.62f;
        }
        static float screenW, screenH;
        static android.graphics.ColorFilter filter;
        private static final Paint img = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        private static final Paint tint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private static final Paint sheen = new Paint(Paint.ANTI_ALIAS_FLAG);
        private static final Paint edge = new Paint(Paint.ANTI_ALIAS_FLAG);
        private static final Matrix m = new Matrix();
        private static final int[] loc = new int[2];
        private static final RectF r = new RectF();
        private static BitmapShader shader;
        private static Bitmap shaderFor;

        /** Leichte Unschaerfe des Wallpapers berechnen (wie beim Dock). null = nur Toenung. */
        static void setBackdrop(Bitmap wallpaper, float sw, float sh) {
            screenW = sw; screenH = sh;
            if (wallpaper == null) { blurred = null; light = false; return; }
            blurred = Blur.fromWallpaper(wallpaper, sw, sh);   // weicher Gauss, schwach
            Glass.updateLight(blurred);
            version++;
        }

        /** Hintergrund-Drawable fuer beliebige Views (z.B. Textknoepfe). */
        static final class Bg extends android.graphics.drawable.Drawable {
            private final View host;
            private final float radius;
            private final RectF b = new RectF();
            private final Paint white = new Paint(Paint.ANTI_ALIAS_FLAG);
            float focus;
            /** true = liegt auf einem dunklen Panel: Glas zeigt das Panel, nicht das Wallpaper. */
            boolean onPanel;
            private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
            private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
            private final RectF r2 = new RectF();
            Bg(View host, float radius) { this.host = host; this.radius = radius; white.setColor(0xFFF2F2F7); }
            @Override public void draw(Canvas c) {
                b.set(getBounds());
                if (focus < 1f && onPanel) {
                    int a = Math.round(255 * (1f - focus));
                    fill.setShader(grad(3, 0x24FFFFFF, 0x12FFFFFF, 0, -1f, b.height(), b.top));
                    fill.setAlpha(a);
                    c.drawRoundRect(b, radius, radius, fill);
                    float sw = Math.max(1f, host.getResources().getDisplayMetrics().density);
                    stroke.setStyle(Paint.Style.STROKE);
                    stroke.setStrokeWidth(sw);
                    stroke.setShader(grad(4, 0x4DFFFFFF, 0x14FFFFFF, 0, -1f, b.height(), b.top));
                    stroke.setAlpha(a);
                    r2.set(b); r2.inset(sw / 2f, sw / 2f);
                    c.drawRoundRect(r2, radius, radius, stroke);
                } else if (focus < 1f) Glass.draw(host, c, b, radius, 1f - focus);
                if (focus > 0f) { white.setAlpha(Math.round(255 * focus)); c.drawRoundRect(b, radius, radius, white); }
            }
            @Override public void setAlpha(int a) { }
            @Override public void setColorFilter(android.graphics.ColorFilter f) { }
            @Override public int getOpacity() { return android.graphics.PixelFormat.TRANSLUCENT; }
        }

        /**
         * Milchglas fuer Ordner: deutlich staerker und weicher verschwommen als das Dock,
         * dazu eine hellere Toenung, Schimmer oben und feine Kante.
         */
        static final class Frosted extends android.graphics.drawable.Drawable {
            private static Bitmap strong;
            private static int strongVersion = -1;
            private static BitmapShader strongShader;
            private final View host;
            private final float radius;
            private final RectF b = new RectF();
            private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
            private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
            private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
            private final Matrix mm = new Matrix();
            private final int[] lc = new int[2];
            private final RectF r2 = new RectF();
            /** true = klares Glas: nichts verschwommen, nur leichte Toenung und Rand (immer gleich, egal welches Wallpaper) */
            boolean clear;
            Frosted(View host, float radius) { this.host = host; this.radius = radius; }

            private static void ensureStrong() {
                if (blurred == null) { strong = null; strongShader = null; return; }
                if (strongVersion == version && strong != null) return;
                int w = Math.max(4, blurred.getWidth() / 3), h = Math.max(4, blurred.getHeight() / 3);
                Bitmap s = Bitmap.createScaledBitmap(blurred, w, h, true);
                if (!s.isMutable() || s == blurred) s = s.copy(Bitmap.Config.ARGB_8888, true);
                Blur.apply(s, 6f);
                strong = s;
                strongShader = new BitmapShader(strong, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
                strongVersion = version;
            }

            @Override public void draw(Canvas c) {
                b.set(getBounds());
                if (!clear) ensureStrong();
                if (!clear && strong != null && screenW > 0) {
                    host.getLocationOnScreen(lc);
                    // Gesamt-Skalierung inkl. Eltern (z.B. waehrend der Ordner-Animation)
                    float sx = 1f, sy = 1f;
                    for (Object o = host; o instanceof View; o = ((View) o).getParent()) {
                        sx *= ((View) o).getScaleX(); sy *= ((View) o).getScaleY();
                    }
                    sx = Math.max(0.01f, sx); sy = Math.max(0.01f, sy);
                    mm.setScale(screenW / strong.getWidth() / sx, screenH / strong.getHeight() / sy);
                    mm.postTranslate(-lc[0] / sx, -lc[1] / sy);
                    strongShader.setLocalMatrix(mm);
                    p.setShader(strongShader);
                    p.setColorFilter(filter);
                    c.drawRoundRect(b, radius, radius, p);
                }
                // hellere Toenung + Schimmer
                fill.setShader(clear ? grad(7, 0x1AFFFFFF, 0x0DFFFFFF, 0, -1f, b.height(), b.top)
                        : grad(5, 0x2EFFFFFF, 0x17FFFFFF, 0, -1f, b.height(), b.top));   // weniger hell
                c.drawRoundRect(b, radius, radius, fill);
                float sw = Math.max(1f, host.getResources().getDisplayMetrics().density);
                stroke.setStyle(Paint.Style.STROKE);
                stroke.setStrokeWidth(sw);
                stroke.setShader(grad(6, 0x80FFFFFF, 0x26FFFFFF, 0, -1f, b.height(), b.top));
                r2.set(b); r2.inset(sw / 2f, sw / 2f);
                c.drawRoundRect(r2, radius, radius, stroke);
            }
            @Override public void setAlpha(int a) { }
            @Override public void setColorFilter(android.graphics.ColorFilter f) { }
            @Override public int getOpacity() { return android.graphics.PixelFormat.TRANSLUCENT; }
        }

        static void draw(View v, Canvas cv, RectF box, float radius, float alpha) {
            int a = Math.round(255 * Math.max(0f, Math.min(1f, alpha)));
            if (blurred != null && screenW > 0) {
                if (shaderFor != blurred) {
                    shader = new BitmapShader(blurred, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
                    shaderFor = blurred;
                }
                v.getLocationOnScreen(loc);
                m.setScale(screenW / blurred.getWidth(), screenH / blurred.getHeight());
                m.postTranslate(-loc[0], -loc[1]);
                shader.setLocalMatrix(m);
                img.setShader(shader);
                img.setColorFilter(filter);
                img.setAlpha(a);
                cv.drawRoundRect(box, radius, radius, img);
            }
            tint.setColor(0x08FFFFFF);
            tint.setAlpha(Math.round(0x08 * alpha));
            cv.drawRoundRect(box, radius, radius, tint);
            float h = box.height();
            sheen.setShader(grad(1, 0x0AFFFFFF, 0x02FFFFFF, 0x00FFFFFF, 0.45f, h, box.top));
            sheen.setAlpha(a);
            cv.drawRoundRect(box, radius, radius, sheen);
            float sw = Math.max(1f, v.getResources().getDisplayMetrics().density);
            edge.setStyle(Paint.Style.STROKE);
            edge.setStrokeWidth(sw);
            edge.setShader(grad(2, 0x38FFFFFF, 0x10FFFFFF, 0, -1f, h, box.top));
            edge.setAlpha(a);
            r.set(box);
            r.inset(sw / 2f, sw / 2f);
            cv.drawRoundRect(r, radius - sw / 2f, radius - sw / 2f, edge);
        }
    }

    /**
     * Button im Stil der Fire-TV-Kopfleiste: im Ruhezustand nur ein feines weisses
     * Liniensymbol, bei Fokus ein weisses abgerundetes Quadrat mit dunklem Symbol.
     */
    static class IconButton extends View {
        private int type;
        void setType(int t) { type = t; invalidate(); }
        private final Paint bg = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint fg = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();
        private final RectF box = new RectF();
        private float focus = 0f;
        /** Aktiv (z.B. Filter an): weiss wie ausgewaehlt, aber ohne Vergroesserung. */
        private boolean active = false;
        void setActive(boolean a) { active = a; invalidate(); }
        private ValueAnimator anim;
        private float glyphRotation = 0f;
        private ValueAnimator spinAnim;

        /** Dreht nur das Symbol einmal im Kreis (z.B. die zwei Pfeile bei "Neu laden"). */
        void spin() {
            if (spinAnim != null) spinAnim.cancel();
            spinAnim = ValueAnimator.ofFloat(0f, 360f);
            spinAnim.setDuration(700);
            spinAnim.setInterpolator(HomeActivity.SMOOTH);
            spinAnim.addUpdateListener(a -> { glyphRotation = (float) a.getAnimatedValue(); invalidate(); });
            spinAnim.start();
        }
        View label;   // Beschriftung darunter, wird mit eingeblendet
        /** true = Beschriftung immer sichtbar (wie bei Freigabe) */
        boolean keepLabel;
        /** leichter Schatten, damit der Knopf auch auf hellen Wallpapern erkennbar bleibt */
        boolean softShadow;
        private final Paint shade = new Paint(Paint.ANTI_ALIAS_FLAG);

        IconButton(Context c, int type) {
            super(c);
            this.type = type;
            setFocusable(true);
            setClickable(true);
            fg.setStrokeCap(Paint.Cap.ROUND);
            fg.setStrokeJoin(Paint.Join.ROUND);
            fg.setStyle(Paint.Style.STROKE);
        }

        @Override
        protected void onDraw(Canvas cv) {
            float w = getWidth(), h = getHeight(), cx = w / 2f, cy = h / 2f, r = Math.min(w, h) / 2f;
            float boxRad = r * 0.42f;
            box.set(0, 0, w, h);
            // Ruhezustand: Glas wie das Dock, blendet bei Fokus in Weiss ueber
            float lit = active ? 1f : focus;
            if (softShadow) {
                float d = getResources().getDisplayMetrics().density;
                shade.setColor(0x08000000);
                shade.setShadowLayer(5f * d, 0, 1.5f * d, 0x55000000);
                cv.drawRoundRect(box, boxRad, boxRad, shade);
            }
            if (lit < 1f) Glass.draw(this, cv, box, boxRad, 1f - lit);
            if (lit > 0f) {
                bg.setColor(mix(0x00F2F2F7, 0xFFF2F2F7, lit));
                cv.drawRoundRect(box, boxRad, boxRad, bg);
            }
            fg.setColor(mix(Glass.light ? 0xFF1C1C1E : 0xF2FFFFFF, 0xFF141416, active ? 1f : focus));   // dunkel auf hellem Hintergrund
            fg.setStrokeWidth(Math.max(1.5f, r * 0.075f));
            if (softShadow && lit < 0.5f && !Glass.light) fg.setShadowLayer(r * 0.08f, 0, r * 0.03f, 0x73000000);
            else fg.clearShadowLayer();
            float s = r * 0.62f;   // halbe Symbolgroesse

            cv.save();
            cv.rotate(glyphRotation, cx, cy);   // nur das Symbol dreht sich, nicht der Knopf
            switch (type) {
                case MENU: {
                    float x0 = cx - s * 0.78f, x1 = cx + s * 0.78f, d = s * 0.5f;
                    cv.drawLine(x0, cy - d, x1, cy - d, fg);
                    cv.drawLine(x0, cy, x1, cy, fg);
                    cv.drawLine(x0, cy + d, x1, cy + d, fg);
                    break;
                }
                case GRID: {
                    // vier Vierecke
                    float g = s * 0.16f, q = s * 0.62f, rr = s * 0.12f;
                    float[][] o = {{-1, -1}, {1, -1}, {-1, 1}, {1, 1}};
                    for (float[] d : o) {
                        float x0 = d[0] < 0 ? cx - g / 2 - q : cx + g / 2;
                        float y0 = d[1] < 0 ? cy - g / 2 - q : cy + g / 2;
                        box.set(x0, y0, x0 + q, y0 + q);
                        cv.drawRoundRect(box, rr, rr, fg);
                    }
                    box.set(0, 0, getWidth(), getHeight());
                    break;
                }
                case LIST: {
                    // fuenf uebereinander liegende Striche
                    float x0 = cx - s * 0.78f, x1 = cx + s * 0.78f, d = s * 0.36f;
                    for (int i = -2; i <= 2; i++) cv.drawLine(x0, cy + i * d, x1, cy + i * d, fg);
                    break;
                }
                case FILTER: {
                    // Trichter: breiter Rand oben, schmaler Hals unten
                    path.reset();
                    path.moveTo(cx - s * 0.80f, cy - s * 0.62f);
                    path.lineTo(cx + s * 0.80f, cy - s * 0.62f);
                    path.lineTo(cx + s * 0.18f, cy + s * 0.10f);
                    path.lineTo(cx + s * 0.18f, cy + s * 0.58f);
                    path.lineTo(cx - s * 0.18f, cy + s * 0.78f);
                    path.lineTo(cx - s * 0.18f, cy + s * 0.10f);
                    path.close();
                    cv.drawPath(path, fg);
                    break;
                }
                case HOME: {
                    // Haus: Dach + Waende, innen ein kleiner Laechel-Bogen mit Haken
                    path.reset();
                    float l = cx - s * 0.74f, rr = cx + s * 0.74f, top = cy - s * 0.86f;
                    float eave = cy - s * 0.12f, floor = cy + s * 0.80f, wl = cx - s * 0.58f, wr = cx + s * 0.58f;
                    path.moveTo(l, eave);
                    path.lineTo(cx, top);
                    path.lineTo(rr, eave);
                    path.moveTo(wl, eave - s * 0.12f);
                    path.lineTo(wl, floor);
                    path.lineTo(wr, floor);
                    path.lineTo(wr, eave - s * 0.12f);
                    cv.drawPath(path, fg);

                    path.reset();
                    float sy = cy + s * 0.28f;
                    path.moveTo(cx - s * 0.34f, sy - s * 0.04f);
                    path.quadTo(cx, sy + s * 0.26f, cx + s * 0.34f, sy - s * 0.04f);
                    path.moveTo(cx + s * 0.20f, sy - s * 0.08f);
                    path.lineTo(cx + s * 0.36f, sy - s * 0.06f);
                    path.lineTo(cx + s * 0.33f, sy + s * 0.10f);
                    cv.drawPath(path, fg);
                    break;
                }
                case EDIT: {
                    // Bilderrahmen mit Berg + Sonne, darueber ein Stift, der aufs Bild malt
                    float l = cx - s * 0.86f, t = cy - s * 0.62f, rr = cx + s * 0.50f, b = cy + s * 0.70f;
                    float rad = s * 0.14f;
                    box.set(l, t, rr, b);
                    cv.drawRoundRect(box, rad, rad, fg);
                    path.reset();
                    path.moveTo(l + s * 0.08f, b - s * 0.12f);
                    path.lineTo(cx - s * 0.40f, cy + s * 0.08f);
                    path.lineTo(cx - s * 0.12f, cy + s * 0.38f);
                    path.lineTo(cx + s * 0.02f, cy + s * 0.24f);
                    cv.drawPath(path, fg);
                    cv.drawCircle(cx - s * 0.46f, cy - s * 0.26f, s * 0.11f, fg);
                    // Stift: Schaft diagonal, Spitze unten links auf dem Bild
                    float px = cx + s * 0.10f, py = cy + s * 0.30f;          // Spitze
                    float qx = cx + s * 0.88f, qy = cy - s * 0.48f;          // Ende
                    float nx = s * 0.13f, ny = s * 0.13f;                    // halbe Breite (senkrecht)
                    float bx = px + (qx - px) * 0.22f, by = py + (qy - py) * 0.22f;
                    path.reset();
                    path.moveTo(px, py);
                    path.lineTo(bx - nx, by - ny);
                    path.lineTo(qx - nx, qy - ny);
                    path.lineTo(qx + nx, qy + ny);
                    path.lineTo(bx + nx, by + ny);
                    path.close();
                    // Rahmenlinie unter dem Stift aussparen
                    int keep = fg.getColor();
                    Paint.Style st = fg.getStyle();
                    fg.setStyle(Paint.Style.FILL);
                    fg.setColor(focus > 0.5f ? 0xFFF2F2F7 : 0x00000000);
                    if (focus > 0.5f) cv.drawPath(path, fg);
                    fg.setStyle(st);
                    fg.setColor(keep);
                    cv.drawPath(path, fg);
                    cv.drawLine(bx - nx, by - ny, bx + nx, by + ny, fg);
                    break;
                }
                case REFRESH: {
                    // Zwei gebogene Pfeile, die sich im Kreis jagen
                    float rr = s * 0.64f, head = s * 0.26f;
                    box.set(cx - rr, cy - rr, cx + rr, cy + rr);
                    for (int i = 0; i < 2; i++) {
                        float start = 200 + i * 180, sweep = 125;
                        cv.drawArc(box, start, sweep, false, fg);
                        double a = Math.toRadians(start + sweep);
                        float ex = cx + (float) Math.cos(a) * rr, ey = cy + (float) Math.sin(a) * rr;
                        // Tangente in Laufrichtung (im Uhrzeigersinn)
                        float tx = (float) -Math.sin(a), ty = (float) Math.cos(a);
                        float nx = (float) Math.cos(a), ny = (float) Math.sin(a);
                        path.reset();
                        path.moveTo(ex - tx * head + nx * head * 0.75f, ey - ty * head + ny * head * 0.75f);
                        path.lineTo(ex, ey);
                        path.lineTo(ex - tx * head - nx * head * 0.75f, ey - ty * head - ny * head * 0.75f);
                        cv.drawPath(path, fg);
                    }
                    break;
                }
                case SEARCH: {
                    float lr = s * 0.55f, ox = cx - s * 0.16f, oy = cy - s * 0.16f;
                    cv.drawCircle(ox, oy, lr, fg);
                    float k = (float) Math.cos(Math.PI / 4);
                    cv.drawLine(ox + lr * k, oy + lr * k, cx + s * 0.72f, cy + s * 0.72f, fg);
                    break;
                }
                case GEAR: {
                    path.reset();
                    int teeth = 8;
                    float ro = s * 0.86f, ri = s * 0.66f;
                    for (int i = 0; i < teeth; i++) {
                        double a = i * 2 * Math.PI / teeth;
                        double g = Math.PI / teeth, t = g * 0.42;
                        double[] ang = {a - g, a - t * 1.15, a - t * 0.7, a + t * 0.7, a + t * 1.15};
                        float[] rad = {ri, ri, ro, ro, ri};
                        for (int j = 0; j < ang.length; j++) {
                            float x = cx + (float) Math.cos(ang[j]) * rad[j];
                            float y = cy + (float) Math.sin(ang[j]) * rad[j];
                            if (i == 0 && j == 0) path.moveTo(x, y); else path.lineTo(x, y);
                        }
                    }
                    path.close();
                    cv.drawPath(path, fg);
                    cv.drawCircle(cx, cy, s * 0.28f, fg);
                    break;
                }
            }
            cv.restore();
        }

        @Override
        protected void onFocusChanged(boolean gain, int dir, android.graphics.Rect prev) {
            super.onFocusChanged(gain, dir, prev);
            animate().scaleX(gain ? 1.08f : 1f).scaleY(gain ? 1.08f : 1f)
                    .setDuration(gain ? 240 : 200).setInterpolator(HomeActivity.SMOOTH).start();
            if (label instanceof android.widget.TextView) {
                // Beschriftung auf hellem Hintergrund dunkel, sonst weiss
                android.widget.TextView t = (android.widget.TextView) label;
                t.setTextColor(Glass.light ? 0xFF1C1C1E : 0xFFFFFFFF);
                t.setShadowLayer(Glass.light ? 0f : 3f * getResources().getDisplayMetrics().density, 0, 0, 0xCC000000);
            }
            if (label != null) {
                label.animate().alpha(gain ? 1f : (keepLabel ? 0.9f : 0f)).translationY(gain || keepLabel ? 0 : -6f * getResources().getDisplayMetrics().density)
                        .setDuration(gain ? 240 : 180).setInterpolator(HomeActivity.SMOOTH).start();
            }
            if (anim != null) anim.cancel();
            anim = ValueAnimator.ofFloat(focus, gain ? 1f : 0f);
            anim.setDuration(gain ? 220 : 180);
            anim.setInterpolator(HomeActivity.SMOOTH);
            anim.addUpdateListener(a -> { focus = (float) a.getAnimatedValue(); invalidate(); });
            anim.start();
        }
    }

    /** Schalter im iOS-Stil, per Fernbedienung bedienbar (OK schaltet um). */
    static class Toggle extends View {
        interface OnChange { void changed(boolean on); }
        private boolean on;
        private float pos;          // 0 = aus, 1 = an (animiert)
        private float focus;
        private OnChange listener;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF r = new RectF();
        View label;
        boolean softShadow;

        Toggle(Context c) {
            super(c);
            setFocusable(true);
            setClickable(true);
            setOnClickListener(v -> setOn(!on, true));
        }

        void setOnChange(OnChange l) { listener = l; }
        boolean isOn() { return on; }

        void setOn(boolean value, boolean user) {
            on = value;
            ValueAnimator a = ValueAnimator.ofFloat(pos, on ? 1f : 0f);
            a.setDuration(user ? 260 : 0);
            a.setInterpolator(HomeActivity.SMOOTH);
            a.addUpdateListener(an -> { pos = (float) an.getAnimatedValue(); invalidate(); });
            a.start();
            if (user && listener != null) listener.changed(on);
        }

        @Override
        protected void onFocusChanged(boolean gain, int dir, android.graphics.Rect prev) {
            super.onFocusChanged(gain, dir, prev);
            animate().scaleX(gain ? 1.08f : 1f).scaleY(gain ? 1.08f : 1f)
                    .setDuration(220).setInterpolator(HomeActivity.SMOOTH).start();
            if (label != null) label.animate().alpha(gain ? 1f : 0.9f).setDuration(200).start();
            ValueAnimator a = ValueAnimator.ofFloat(focus, gain ? 1f : 0f);
            a.setDuration(200);
            a.addUpdateListener(an -> { focus = (float) an.getAnimatedValue(); invalidate(); });
            a.start();
        }

        @Override
        protected void onDraw(Canvas cv) {
            float w = getWidth(), h = getHeight(), d = getResources().getDisplayMetrics().density;
            float th = h * 0.62f, tw = Math.min(w, th * 1.72f);
            float left = (w - tw) / 2f, top = (h - th) / 2f;
            // Fokus-Outline wie bei den Kacheln
            if (focus > 0f) {
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeWidth(2.5f * d);
                p.setColor(mix(0x00FFFFFF, 0xFFFFFFFF, focus));
                float g = 4f * d;
                r.set(left - g, top - g, left + tw + g, top + th + g);
                cv.drawRoundRect(r, (th + 2 * g) / 2f, (th + 2 * g) / 2f, p);
            }
            // Schiene: aus = Glas, an = gruen (blendet weich ueber)
            r.set(left, top, left + tw, top + th);
            if (softShadow) {
                p.setStyle(Paint.Style.FILL);
                p.setColor(0x08000000);
                p.setShadowLayer(5f * d, 0, 1.5f * d, 0x55000000);
                cv.drawRoundRect(r, th / 2f, th / 2f, p);
                p.clearShadowLayer();
            }
            if (pos < 1f) Glass.draw(this, cv, r, th / 2f, 1f - pos);
            p.setStyle(Paint.Style.FILL);
            p.setColor(mix(0x0034C759, 0xFF34C759, pos));
            cv.drawRoundRect(r, th / 2f, th / 2f, p);
            float knob = th / 2f - 2.5f * d;
            float kx = left + th / 2f + (tw - th) * pos;
            p.setColor(0xFFFFFFFF);
            p.setShadowLayer(3f * d, 0, d, 0x55000000);
            cv.drawCircle(kx, top + th / 2f, knob, p);
            p.clearShadowLayer();
        }
    }

    /**
     * Glasflaeche wie das iPhone-Dock: zeigt eine unscharfe Kopie des Wallpapers
     * genau an der Stelle, an der sie liegt, plus heller Schimmer und feine Kante.
     */
    static class GlassView extends View {
        private Bitmap blurred;
        private float screenW, screenH;
        private final Paint glass = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        private final Paint tint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint sheen = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint edge = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Matrix m = new Matrix();
        private final RectF rect = new RectF();
        private final int[] loc = new int[2];
        private final float radius;

        GlassView(Context c, float radius) {
            super(c);
            this.radius = radius;
            tint.setColor(0x05FFFFFF);   // kaum getoent = durchsichtig
            edge.setStyle(Paint.Style.STROKE);
            edge.setStrokeWidth(Math.max(1f, c.getResources().getDisplayMetrics().density));
            setOutlineProvider(new ViewOutlineProvider() {
                @Override public void getOutline(View v, Outline o) {
                    o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), GlassView.this.radius);
                    o.setAlpha(0.25f);
                }
            });
        }

        /** Bekommt das Wallpaper (Bildschirmgroesse) und rechnet einmal die Unschaerfe. */
        void setBackdrop(Bitmap wallpaper, int sw, int sh) {
            screenW = sw; screenH = sh;
            if (wallpaper == null) { blurred = null; glass.setShader(null); Glass.blurred = null; Glass.light = false; Glass.screenW = sw; Glass.screenH = sh; invalidate(); return; }
            blurred = Blur.fromWallpaper(wallpaper, screenW, screenH);   // weicher Gauss, schwach
            Glass.updateLight(blurred);
            glass.setShader(new BitmapShader(blurred, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP));
            // dieselbe Unschaerfe fuer alle Glas-Knoepfe
            Glass.blurred = blurred; Glass.screenW = sw; Glass.screenH = sh; Glass.version++;
            invalidate();
        }

        /**
         * Live-Hintergrund fuer Video/GIF: ein kleines Bild (1/10 Bildschirmgroesse), das
         * laufend neu befuellt wird. Beim Zeichnen bilinear vergroessert = leichte Unschaerfe.
         */
        void setLive(Bitmap small, int sw, int sh) {
            screenW = sw; screenH = sh;
            if (blurred != small) {
                blurred = small;
                glass.setShader(new BitmapShader(small, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP));
            }
            Glass.blurred = small; Glass.screenW = sw; Glass.screenH = sh; Glass.version++;
            Glass.updateLight(small);
            invalidate();
        }

        /** Gleiche Farbregler wie das Wallpaper, damit das Glas dazu passt. */
        void setFilter(android.graphics.ColorFilter f) { glass.setColorFilter(f); Glass.filter = f; invalidate(); }

        @Override
        protected void onSizeChanged(int w, int h, int ow, int oh) {
            sheen.setShader(new LinearGradient(0, 0, 0, h,
                    new int[]{0x08FFFFFF, 0x02FFFFFF, 0x00FFFFFF}, new float[]{0f, 0.4f, 1f}, Shader.TileMode.CLAMP));
            edge.setShader(new LinearGradient(0, 0, 0, h,
                    new int[]{0x33FFFFFF, 0x0DFFFFFF}, null, Shader.TileMode.CLAMP));
        }

        @Override
        protected void onDraw(Canvas cv) {
            rect.set(0, 0, getWidth(), getHeight());
            if (blurred != null && screenW > 0) {
                getLocationOnScreen(loc);
                float sx = screenW / blurred.getWidth(), sy = screenH / blurred.getHeight();
                m.setScale(sx, sy);
                m.postTranslate(-loc[0], -loc[1]);
                glass.getShader().setLocalMatrix(m);
                cv.drawRoundRect(rect, radius, radius, glass);
            }
            cv.drawRoundRect(rect, radius, radius, tint);
            cv.drawRoundRect(rect, radius, radius, sheen);
            float e = edge.getStrokeWidth() / 2f;
            rect.inset(e, e);
            cv.drawRoundRect(rect, radius - e, radius - e, edge);
        }
    }
}
