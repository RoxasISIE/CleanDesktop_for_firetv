package com.darkhome.launcher;

import android.animation.ValueAnimator;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ImageDecoder;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.media.MediaMetadataRetriever;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.widget.FrameLayout;
import android.widget.GridLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Wallpaper-Auswahl: alle Wallpaper aus dem Ordner, oben Anpassen / Neu laden / Freigabe.
 */
public class WallpaperActivity extends Activity implements WallpaperStore.Listener {

    static final int COLS = 4;
    static final int TW = 188, TH = 106, GAP = 5, RADIUS = 12;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService thumbs = Executors.newSingleThreadExecutor();
    private final Map<String, Bitmap> thumbCache = new HashMap<>();

    private FrameLayout root;
    private WallpaperView preview;
    private Icons.IconButton adjustBtn, refreshBtn, filterBtn, layoutBtn;
    private final List<View> glassRows = new ArrayList<>();
    private boolean listMode() { return false; }   // Listenansicht entfernt (Raster ist fluessiger)
    private Icons.Toggle shareToggle;
    private TextView shareInfo;
    private GridLayout grid;
    private FrameLayout panel;
    private LinearLayout panelRows;
    private final List<View> tiles = new ArrayList<>();
    private List<WallpaperStore.Entry> entries = new ArrayList<>();
    private Slider speedRow, volumeRow, briRow, conRow, satRow;
    /** Wallpaper, das gerade im Anpassen-Panel bearbeitet wird */
    private WallpaperStore.Entry panelEntry;
    private View focusBeforePanel;
    /** Anpassen-Fenster offen (wird beim Schliessen sofort false, nicht erst nach der Animation) */
    private boolean panelOpen;
    /** Titel, Knoepfe oben, Raster: beim Anpassen ausgeblendet, damit nur das Wallpaper zu sehen ist */
    private final List<View> chrome = new ArrayList<>();
    private CheckRow muteRow;

    /** Tempo nur bei GIF/Video; Lautstaerke nur bei Video und nur, wenn nicht stumm. */
    private void updateAudioRows() {
        WallpaperStore.Type t = (panelEntry != null ? panelEntry : WallpaperStore.current(this)).type;
        if (speedRow != null) speedRow.setEnabledLook(t != WallpaperStore.Type.IMAGE);
        if (muteRow != null) muteRow.setEnabledLook(t == WallpaperStore.Type.VIDEO);
        if (volumeRow != null) volumeRow.setEnabledLook(t == WallpaperStore.Type.VIDEO && !muteRow.checked);
    }

    private int dp(float v) { return Math.round(v * getResources().getDisplayMetrics().density); }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
        Blur.init(this);
        WallpaperStore.watch(this);
        ShareServer.ensure(this);
        buildUi();
        rebuild();
        showPreview();
        WallpaperStore.addListener(this);
    }

    @Override protected void onResume() { super.onResume(); preview.onResume(); }
    @Override protected void onPause() { preview.onPause(); super.onPause(); }

    @Override
    protected void onDestroy() {
        WallpaperStore.removeListener(this);
        preview.release();
        thumbs.shutdownNow();
        super.onDestroy();
    }

    /** Neue/geloeschte Dateien im Ordner -> automatisch neu laden. */
    @Override
    public void onWallpapersChanged() {
        View f = getCurrentFocus();
        int idx = tiles.indexOf(f);
        rebuild();
        showPreview();
        if (idx >= 0 && !tiles.isEmpty()) tiles.get(Math.min(idx, tiles.size() - 1)).requestFocus();
    }

    // ---- Aufbau --------------------------------------------------------------------

    private void buildUi() {
        root = new FrameLayout(this);
        root.setClipChildren(false);   // ausgewaehlte Knoepfe oben duerfen ueber ihren Rahmen hinaus wachsen
        root.setBackgroundColor(0xFF0E0E10);
        setContentView(root);

        preview = new WallpaperView(this);
        root.addView(preview, new FrameLayout.LayoutParams(-1, -1));

        TextView title = new TextView(this);
        title.setText("Wallpaper");
        title.setTextColor(Color.WHITE);
        title.setTextSize(24);
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        title.setShadowLayer(dp(4), 0, dp(1), 0x8C000000);   // lesbar auf hellen Wallpapern
        FrameLayout.LayoutParams tl = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.START);
        tl.leftMargin = dp(48); tl.topMargin = dp(34);
        root.addView(title, tl);
        chrome.add(title);

        // Oben links: Layout umschalten (Raster <-> Liste)
        layoutBtn = new Icons.IconButton(this, listMode() ? Icons.LIST : Icons.GRID);
        layoutBtn.setId(View.generateViewId());
        View lbox = withLabel(layoutBtn, "Layout", dp(40), true);
        FrameLayout.LayoutParams lbl = new FrameLayout.LayoutParams(dp(110), -2, Gravity.TOP | Gravity.END);
        lbl.rightMargin = dp(48 - 35); lbl.topMargin = dp(28);
        root.addView(lbox, lbl);
        lbox.setVisibility(View.GONE);   // Layout-Knopf entfernt
        layoutBtn.setOnClickListener(v -> {
            boolean list = !listMode();
            WallpaperStore.prefs(this).edit().putInt("wp_layout", list ? 1 : 0).apply();
            layoutBtn.setType(list ? Icons.LIST : Icons.GRID);
            rebuild();
        });

        // Mitte oben: Anpassen | Neu laden | Freigabe
        LinearLayout cluster = new LinearLayout(this);
        cluster.setOrientation(LinearLayout.HORIZONTAL);
        cluster.setGravity(Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        cluster.setClipChildren(false);
        FrameLayout.LayoutParams cl = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        cl.topMargin = dp(28);
        root.addView(cluster, cl);
        chrome.add(cluster);

        adjustBtn = new Icons.IconButton(this, Icons.GEAR);   // Anpassen: Code bleibt, Knopf vorerst ausgeblendet
        filterBtn = new Icons.IconButton(this, Icons.FILTER);
        filterBtn.setId(View.generateViewId());
        refreshBtn = new Icons.IconButton(this, Icons.REFRESH);
        shareToggle = new Icons.Toggle(this);
        adjustBtn.setId(View.generateViewId());
        refreshBtn.setId(View.generateViewId());
        shareToggle.setId(View.generateViewId());
        filterBtn.keepLabel = true;
        refreshBtn.keepLabel = true;
        filterBtn.softShadow = refreshBtn.softShadow = shareToggle.softShadow = true;
        cluster.addView(withLabel(filterBtn, "Filter", dp(40), false));
        cluster.addView(withLabel(refreshBtn, "Neu laden", dp(40), false));
        cluster.addView(withLabel(shareToggle, "Freigabe", dp(64), false));

        adjustBtn.setOnClickListener(v -> openPanel(WallpaperStore.current(this)));
        shareToggle.setNextFocusRightId(shareToggle.getId());
        layoutBtn.setNextFocusLeftId(shareToggle.getId());
        filterBtn.setOnClickListener(v -> openFilterCard());
        filterBtn.setActive(WallpaperStore.filterMode(this) != WallpaperStore.FILTER_ALL);
        refreshBtn.setOnClickListener(v -> {
            refreshBtn.spin();   // nur die Pfeile drehen sich
            rebuild();
            showPreview();
            Toast.makeText(this, "Wallpaper neu geladen", Toast.LENGTH_SHORT).show();
        });
        shareToggle.setOn(ShareServer.enabled(this), false);
        shareToggle.setOnChange(on -> {
            ShareServer.setEnabled(this, on);
            ui.postDelayed(this::updateShareInfo, 300);
            // Beim Einschalten kurz erklaeren, wie man vom PC/Handy drankommt (abschaltbar)
            if (on && !WallpaperStore.prefs(this).getBoolean("share_tutorial_off", false)) {
                ui.postDelayed(this::showShareTutorial, 450);
            }
        });

        shareInfo = new TextView(this);
        shareInfo.setTextColor(0xE6FFFFFF);
        shareInfo.setShadowLayer(dp(3), 0, dp(1), 0x99000000);
        shareInfo.setTextSize(12);
        shareInfo.setGravity(Gravity.CENTER);
        shareInfo.setLineSpacing(0, 1.25f);
        FrameLayout.LayoutParams sl = new FrameLayout.LayoutParams(-1, -2, Gravity.TOP);
        sl.topMargin = dp(110);
        root.addView(shareInfo, sl);
        chrome.add(shareInfo);
        updateShareInfo();

        ScrollView scroll = new ScrollView(this);
        scroll.setOnScrollChangeListener((v, x, y, ox, oy) -> { for (View r : glassRows) r.invalidate(); });
        scroll.setClipChildren(false);
        scroll.setClipToPadding(false);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setPadding(0, dp(12), 0, dp(40));
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(Gravity.CENTER_HORIZONTAL);
        col.setClipChildren(false);
        grid = new GridLayout(this);
        grid.setColumnCount(COLS);
        grid.setClipChildren(false);
        col.addView(grid, new LinearLayout.LayoutParams(-2, -2));
        scroll.addView(col);
        FrameLayout.LayoutParams gl = new FrameLayout.LayoutParams(-1, -1);
        gl.topMargin = dp(150);
        root.addView(scroll, gl);
        chrome.add(scroll);

        buildPanel();
        // Auswahl im Fenster einsperren: Fokus darf nicht auf Kacheln dahinter springen
        root.getViewTreeObserver().addOnGlobalFocusChangeListener((oldF, newF) -> {
            FrameLayout layer = cardLayer != null ? cardLayer
                    : (panelOpen ? panel : null);
            if (layer == null || newF == null) return;
            View p = newF;
            while (p != null && p != layer) p = p.getParent() instanceof View ? (View) p.getParent() : null;
            if (p == null && oldF != null) oldF.requestFocus();
        });
    }

    private View withLabel(View v, String text, int w, boolean hideUntilFocus) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER_HORIZONTAL);
        box.setClipChildren(false);
        box.addView(v, new LinearLayout.LayoutParams(w, dp(40)));
        TextView l = new TextView(this);
        l.setText(text);
        l.setTextColor(Color.WHITE);
        l.setShadowLayer(dp(3), 0, dp(1), 0x99000000);   // Beschriftung auf hellen Wallpapern lesbar
        l.setTextSize(12);
        l.setGravity(Gravity.CENTER);
        l.setAlpha(hideUntilFocus ? 0f : 0.9f);
        LinearLayout.LayoutParams ll = new LinearLayout.LayoutParams(dp(110), -2);
        ll.topMargin = dp(8);
        box.addView(l, ll);
        if (v instanceof Icons.IconButton) ((Icons.IconButton) v).label = l;
        if (v instanceof Icons.Toggle) ((Icons.Toggle) v).label = l;
        LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(dp(110), -2);
        box.setLayoutParams(bl);
        return box;
    }

    private void updateShareInfo() {
        if (ShareServer.isRunning()) {
            String ip = ShareServer.ip();
            shareInfo.setText("FTP: " + ip + "   ·   Port " + ShareServer.PORT);
            shareInfo.setAlpha(0f);
            shareInfo.animate().alpha(1f).setDuration(300).start();
        } else {
            shareInfo.setText(ShareServer.enabled(this) ? "Freigabe konnte nicht starten (Port " + ShareServer.PORT + " belegt?)" : "");
        }
    }

    // ---- Raster ----------------------------------------------------------------------

    private void rebuild() {
        // Filter anwenden, Favoriten nach vorne
        int fm = WallpaperStore.filterMode(this);
        java.util.Set<String> favs = WallpaperStore.favorites(this);
        List<WallpaperStore.Entry> all = WallpaperStore.list(this), favList = new ArrayList<>(), rest = new ArrayList<>();
        for (WallpaperStore.Entry x : all) {
            if (!WallpaperStore.matchesFilter(x, fm)) continue;
            (favs.contains(x.id) ? favList : rest).add(x);
        }
        favList.addAll(rest);
        entries = favList;
        String cur = WallpaperStore.current(this).id;
        grid.removeAllViews();
        tiles.clear();
        glassRows.clear();
        boolean list = listMode();
        grid.setColumnCount(list ? 1 : COLS);
        for (int i = 0; i < entries.size(); i++) {
            WallpaperStore.Entry e = entries.get(i);
            if (list) {
                View row = makeRow(e, e.id.equals(cur), i);
                GridLayout.LayoutParams rlp = new GridLayout.LayoutParams();
                rlp.setMargins(0, dp(4), 0, dp(4));
                row.setLayoutParams(rlp);
                grid.addView(row);
                tiles.add(row);
                continue;
            }
            View holder = makeTile(e, e.id.equals(cur), i);
            // Kachel + Name darunter (Dateiname ohne Endung)
            LinearLayout cell = new LinearLayout(this);
            cell.setOrientation(LinearLayout.VERTICAL);
            cell.setGravity(Gravity.CENTER_HORIZONTAL);
            cell.setClipChildren(false);
            // feste Groesse = Kachel + Abstand fuer die Fokus-Outline (sonst wird rechts abgeschnitten)
            cell.addView(holder, new LinearLayout.LayoutParams(dp(TW + 2 * GAP), dp(TH + 2 * GAP)));
            TextView name = new TextView(this);
            name.setText(e.name);
            name.setTextColor(0xE6FFFFFF);
            name.setTextSize(13);
            name.setSingleLine(true);
            name.setEllipsize(android.text.TextUtils.TruncateAt.END);
            name.setGravity(Gravity.CENTER);
            name.setShadowLayer(dp(3), 0, 0, 0xCC000000);
            LinearLayout.LayoutParams nl = new LinearLayout.LayoutParams(dp(TW), -2);
            nl.topMargin = dp(6);
            cell.addView(name, nl);
            GridLayout.LayoutParams lp = new GridLayout.LayoutParams();
            lp.setMargins(dp(8), dp(8), dp(8), dp(6));
            cell.setLayoutParams(lp);
            grid.addView(cell);
            tiles.add(holder);
        }
        if (!tiles.isEmpty()) {
            int first = tiles.get(0).getId();
            adjustBtn.setNextFocusDownId(first);
            layoutBtn.setNextFocusDownId(first);
            filterBtn.setNextFocusDownId(first);
            refreshBtn.setNextFocusDownId(first);
            shareToggle.setNextFocusDownId(first);
        }
        if (getCurrentFocus() == null && !tiles.isEmpty()) {
            int sel = 0;
            for (int i = 0; i < entries.size(); i++) if (entries.get(i).id.equals(cur)) sel = i;
            final int s = sel;
            grid.post(() -> tiles.get(s).requestFocus());
        }
    }

    private View makeTile(WallpaperStore.Entry e, boolean selected, int index) {
        int w = dp(TW), h = dp(TH), gap = dp(GAP);
        FrameLayout holder = new FrameLayout(this);
        holder.setId(View.generateViewId());
        holder.setFocusable(true);
        holder.setClickable(true);
        holder.setLongClickable(true);
        holder.setClipChildren(false);
        holder.setPadding(gap, gap, gap, gap);
        GradientDrawable ring = new GradientDrawable();
        ring.setCornerRadius(dp(RADIUS) + gap);
        ring.setStroke(dp(3), Color.WHITE);
        ring.setColor(Color.TRANSPARENT);
        ring.setAlpha(0);
        holder.setBackground(ring);

        FrameLayout tile = new FrameLayout(this);
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(RADIUS));
        bg.setColor(0xFF2C2C30);
        tile.setBackground(bg);
        final int radius = dp(RADIUS);
        tile.setOutlineProvider(new ViewOutlineProvider() {
            @Override public void getOutline(View v, Outline o) { o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), radius); }
        });
        tile.setClipToOutline(true);
        tile.setElevation(0);   // kein Schatten: der wurde an den Ecken eckig gezeichnet

        ImageView iv = new ImageView(this);
        iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
        tile.addView(iv, new FrameLayout.LayoutParams(-1, -1));
        loadThumb(e, iv);

        if (!e.solid) {   // Schild unten links: BILD / GIF / VIDEO (nicht bei Onyx/Dunkel)
            TextView badge = new TextView(this);
            badge.setText(e.type == WallpaperStore.Type.GIF ? "GIF" : e.type == WallpaperStore.Type.VIDEO ? "VIDEO" : "BILD");
            badge.setTextColor(Color.WHITE);
            badge.setTextSize(10);
            badge.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            badge.setPadding(dp(7), dp(2), dp(7), dp(2));
            GradientDrawable bb = new GradientDrawable();
            bb.setCornerRadius(dp(6));
            bb.setColor(0x99000000);
            badge.setBackground(bb);
            FrameLayout.LayoutParams bl = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.START);
            bl.leftMargin = dp(8); bl.bottomMargin = dp(8);
            tile.addView(badge, bl);
        }
        if (WallpaperStore.isFavorite(this, e.id)) {
            HeartBadge hb = new HeartBadge(this);
            FrameLayout.LayoutParams hbl = new FrameLayout.LayoutParams(dp(22), dp(22), Gravity.TOP | Gravity.START);
            hbl.topMargin = dp(8); hbl.leftMargin = dp(8);
            tile.addView(hb, hbl);
        }
        if (selected) {
            CheckBadge cb = new CheckBadge(this);
            FrameLayout.LayoutParams cbl = new FrameLayout.LayoutParams(dp(22), dp(22), Gravity.TOP | Gravity.END);
            cbl.topMargin = dp(8); cbl.rightMargin = dp(8);
            tile.addView(cb, cbl);
        }
        {   // feiner Rand um jede Kachel (Farbflaechen wuerden sonst im Hintergrund verschwinden)
            GradientDrawable edge = new GradientDrawable();
            edge.setCornerRadius(dp(RADIUS));
            edge.setColor(Color.TRANSPARENT);
            edge.setStroke(Math.max(1, dp(1)), 0x40FFFFFF);
            tile.setForeground(edge);
        }
        holder.addView(tile, new FrameLayout.LayoutParams(w, h));
        holder.setContentDescription(e.name);

        holder.setOnFocusChangeListener((v, f) -> {
            v.animate().scaleX(f ? 1.08f : 1f).scaleY(f ? 1.08f : 1f).setDuration(f ? 240 : 200)
                    .setInterpolator(HomeActivity.SMOOTH).start();
            // (kein Schatten-Anheben)
            Object old = v.getTag();
            if (old instanceof ValueAnimator) ((ValueAnimator) old).cancel();
            ValueAnimator a = ValueAnimator.ofInt(ring.getAlpha(), f ? 255 : 0);
            a.setDuration(200);
            a.addUpdateListener(an -> ring.setAlpha((int) an.getAnimatedValue()));
            v.setTag(a);
            a.start();
        });
        holder.setOnClickListener(v -> selectWallpaper(e));
        holder.setOnLongClickListener(v -> { openWallpaperCard(e, index); return true; });
        holder.setOnKeyListener((v, k, ev) -> {
            if (k == KeyEvent.KEYCODE_MENU && ev.getAction() == KeyEvent.ACTION_DOWN) { openWallpaperCard(e, index); return true; }
            if (k == KeyEvent.KEYCODE_DPAD_UP && index < COLS) {
                if (ev.getAction() == KeyEvent.ACTION_DOWN) refreshBtn.requestFocus();
                return true;
            }
            return false;
        });
        return holder;
    }

    // ---- Fenster in der Bildschirmmitte (wie "Ausgeblendete Apps") --------------------

    private FrameLayout cardLayer;

    interface CardAction { void run(); }

    /** Glas-Karte gleitet von unten in die Mitte. Buttons: Text, aktiv?, Aktion. */
    private void showCard(String title, String[] labels, boolean[] enabled, CardAction[] actions, int focusIndex) {
        closeCard(false);
        glassFromVideo();
        cardLayer = new FrameLayout(this);
        cardLayer.setClickable(true);
        cardLayer.setClipChildren(false);

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setGravity(Gravity.CENTER_HORIZONTAL);
        card.setClipChildren(false);
        card.setClipToPadding(false);
        card.setPadding(dp(32), dp(26), dp(32), dp(26));
        card.setBackground(new Icons.Glass.Frosted(card, dp(28)));   // Ordner-Glas
        card.setElevation(dp(20));

        TextView t = new TextView(this);
        t.setText(title);
        t.setTextColor(Color.WHITE);
        t.setTextSize(20);
        t.setGravity(Gravity.CENTER);
        t.setSingleLine(true);
        t.setEllipsize(android.text.TextUtils.TruncateAt.END);
        t.setPadding(0, 0, 0, dp(18));
        card.addView(t, new LinearLayout.LayoutParams(dp(360), -2));

        View first = null;
        final List<TextView> btns = new ArrayList<>();
        for (int i = 0; i < labels.length; i++) {
            final int idx = i;
            final TextView b = new TextView(this);
            b.setText(labels[i]);
            b.setTextSize(16);
            b.setGravity(Gravity.CENTER);
            b.setPadding(0, dp(12), 0, dp(12));
            final Icons.Glass.Bg bg = new Icons.Glass.Bg(b, dp(14));
            bg.onPanel = true;
            b.setBackground(bg);
            boolean on = enabled[i];
            b.setFocusable(on);
            b.setClickable(on);
            final boolean danger = labels[i].startsWith("!");
            if (danger) b.setText(labels[i].substring(1));
            final int idle = danger ? 0xFFFF453A : 0xFFE5E5EA;
            b.setTextColor(on ? idle : 0x66FFFFFF);   // ausgegraut, wenn nicht moeglich
            b.setAlpha(on ? 1f : 0.55f);
            b.setOnFocusChangeListener((v, f) -> {
                bg.focus = f ? 1f : 0f;
                bg.invalidateSelf();
                b.setTextColor(f ? (danger ? 0xFFD70015 : 0xFF1C1C1E) : idle);
                v.animate().scaleX(f ? 1.04f : 1f).scaleY(f ? 1.04f : 1f).setDuration(180)
                        .setInterpolator(HomeActivity.SMOOTH).start();
            });
            b.setOnClickListener(v -> { closeCard(true); actions[idx].run(); });
            b.setId(View.generateViewId());
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(360), -2);
            lp.topMargin = dp(i == 0 ? 0 : 10);
            card.addView(b, lp);
            btns.add(b);
            if (on && (first == null || i == focusIndex)) first = b;
        }

        // Pfeiltasten fest innerhalb des Fensters verdrahten (nur aktive Knoepfe)
        List<TextView> live = new ArrayList<>();
        for (TextView b : btns) if (b.isFocusable()) live.add(b);
        for (int i = 0; i < live.size(); i++) {
            TextView b = live.get(i);
            b.setNextFocusUpId(live.get(Math.max(0, i - 1)).getId());
            b.setNextFocusDownId(live.get(Math.min(live.size() - 1, i + 1)).getId());
            b.setNextFocusLeftId(b.getId());
            b.setNextFocusRightId(b.getId());
        }
        cardLayer.addView(card, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));
        root.addView(cardLayer, new FrameLayout.LayoutParams(-1, -1));
        card.setScaleX(0.85f); card.setScaleY(0.85f); card.setAlpha(0f);
        card.animate().withLayer().scaleX(1f).scaleY(1f).alpha(1f).setDuration(260).setInterpolator(HomeActivity.SMOOTH).start();
        final View f = first;
        if (f != null) card.post(f::requestFocus);
    }

    private View focusBeforeCard;

    /**
     * Bei Video-/GIF-Wallpapern gibt es kein Standbild fuer das Milchglas - dann war das Fenster
     * fast durchsichtig. Jetzt wird das aktuelle Videobild genommen (kleines, wiederverwendetes Bitmap).
     */
    private Bitmap glassFrame;
    private void glassFromVideo() {
        if (preview == null || !preview.isAnimated()) return;
        if (glassFrame == null) glassFrame = Bitmap.createBitmap(480, 270, Bitmap.Config.ARGB_8888);
        if (preview.snapshot(glassFrame)) {
            android.util.DisplayMetrics dm = getResources().getDisplayMetrics();
            Icons.Glass.setBackdrop(glassFrame, dm.widthPixels, dm.heightPixels);
        }
    }

    /** Sehr lange Namen kuerzen, damit Fenster-Titel nicht kaputt gehen. */
    static String shortName(String n) {
        if (n == null) return "";
        return n.length() > 34 ? n.substring(0, 32).trim() + "…" : n;
    }

    private void closeCard(boolean animate) {
        if (cardLayer == null) return;
        final FrameLayout layer = cardLayer;
        cardLayer = null;
        View card = layer.getChildAt(0);
        if (animate) {
            card.animate().withLayer().scaleX(0.9f).scaleY(0.9f).alpha(0f).setDuration(200)
                    .setInterpolator(HomeActivity.SOFT_OUT).withEndAction(() -> root.removeView(layer)).start();
        } else {
            root.removeView(layer);
        }
        if (focusBeforeCard != null && focusBeforeCard.isAttachedToWindow()) focusBeforeCard.requestFocus();
    }

    /** Klick auf ein Wallpaper: Auswählen (grau, wenn schon aktiv) und Favorit. */
    private void openWallpaperCard(WallpaperStore.Entry e, int index) {
        focusBeforeCard = getCurrentFocus();
        boolean isCurrent = e.id.equals(WallpaperStore.current(this).id);
        boolean fav = WallpaperStore.isFavorite(this, e.id);
        showCard(shortName(e.name),
                new String[]{isCurrent ? "Ausgewählt" : "Auswählen", fav ? "Aus Favoriten entfernen" : "Als Favorit markieren", "Anpassen", "!Löschen"},
                new boolean[]{!isCurrent, true, true, !e.solid},   // Farbflaechen bleiben immer
                new CardAction[]{
                        () -> selectWallpaper(e),
                        () -> { WallpaperStore.setFavorite(this, e.id, !fav); rebuildFocusId(e.id); },
                        () -> openPanel(e),
                        () -> confirmDeleteCard(e)
                }, 0);
    }

    /** Filter-Fenster: Kein Filter / Nur Bilder / Nur Videos. */
    private void openFilterCard() {
        focusBeforeCard = filterBtn;
        int m = WallpaperStore.filterMode(this);
        String[] l = {"Kein Filter", "Nur Bilder", "Nur Videos & GIFs"};
        l[m] = "✓  " + l[m];
        showCard("Filter",
                l,
                new boolean[]{true, true, true},
                new CardAction[]{
                        () -> setFilter(WallpaperStore.FILTER_ALL),
                        () -> setFilter(WallpaperStore.FILTER_IMAGES),
                        () -> setFilter(WallpaperStore.FILTER_VIDEOS)
                }, m);
    }

    private void setFilter(int mode) {
        WallpaperStore.setFilterMode(this, mode);
        filterBtn.setActive(mode != WallpaperStore.FILTER_ALL);
        rebuild();
    }

    private void rebuildFocusId(String id) {
        rebuild();
        for (int i = 0; i < entries.size(); i++) {
            if (entries.get(i).id.equals(id)) { final int k = i; grid.post(() -> tiles.get(k).requestFocus()); return; }
        }
    }

    /** Herz fuer Favoriten (oben links auf der Miniatur). */
    static class HeartBadge extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final android.graphics.Path path = new android.graphics.Path();
        HeartBadge(Context c) { super(c); }
        @Override protected void onDraw(Canvas cv) {
            float w = getWidth(), h = getHeight();
            p.setStyle(Paint.Style.FILL);
            p.setColor(Color.WHITE);
            cv.drawCircle(w / 2, h / 2, w / 2, p);
            p.setColor(0xFFFF375F);
            float cx = w / 2, top = h * 0.34f, s = w * 0.24f;
            path.reset();
            path.moveTo(cx, h * 0.74f);
            path.cubicTo(cx - s * 2.1f, h * 0.50f, cx - s * 1.2f, top - s * 0.9f, cx, top + s * 0.25f);
            path.cubicTo(cx + s * 1.2f, top - s * 0.9f, cx + s * 2.1f, h * 0.50f, cx, h * 0.74f);
            path.close();
            cv.drawPath(path, p);
        }
    }

    /** Listen-Zeile: links Vorschau, dann Name, rechts aussen Haken / Herz / Typ. */
    private View makeRow(WallpaperStore.Entry e, boolean selected, int index) {
        int gap = dp(GAP);
        FrameLayout holder = new FrameLayout(this);
        holder.setId(View.generateViewId());
        holder.setFocusable(true);
        holder.setClickable(true);
        holder.setClipChildren(false);
        holder.setPadding(gap, gap, gap, gap);
        GradientDrawable ring = new GradientDrawable();
        ring.setCornerRadius(dp(16) + gap);
        ring.setStroke(dp(3), Color.WHITE);
        ring.setColor(Color.TRANSPARENT);
        ring.setAlpha(0);
        holder.setBackground(ring);

        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(10), dp(8), dp(18), dp(8));
        bar.setBackground(new Icons.Glass.Bg(bar, dp(16)));   // Glas wie das Dock
        glassRows.add(bar);

        FrameLayout thumb = new FrameLayout(this);
        GradientDrawable tbg = new GradientDrawable();
        tbg.setCornerRadius(dp(10));
        tbg.setColor(0xFF2C2C30);
        thumb.setBackground(tbg);
        final int r = dp(10);
        thumb.setOutlineProvider(new ViewOutlineProvider() {
            @Override public void getOutline(View v, Outline o) { o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), r); }
        });
        thumb.setClipToOutline(true);
        ImageView iv = new ImageView(this);
        iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
        thumb.addView(iv, new FrameLayout.LayoutParams(-1, -1));
        loadThumb(e, iv);
        bar.addView(thumb, new LinearLayout.LayoutParams(dp(112), dp(63)));

        TextView name = new TextView(this);
        name.setText(e.name);
        name.setTextColor(Color.WHITE);
        name.setTextSize(16);
        name.setSingleLine(true);
        name.setEllipsize(android.text.TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams nl = new LinearLayout.LayoutParams(0, -2, 1f);
        nl.leftMargin = dp(18);
        bar.addView(name, nl);

        if (selected) {
            CheckBadge cb = new CheckBadge(this);
            LinearLayout.LayoutParams l = new LinearLayout.LayoutParams(dp(22), dp(22));
            l.leftMargin = dp(12);
            bar.addView(cb, l);
        }
        if (WallpaperStore.isFavorite(this, e.id)) {
            HeartBadge hb = new HeartBadge(this);
            LinearLayout.LayoutParams l = new LinearLayout.LayoutParams(dp(22), dp(22));
            l.leftMargin = dp(12);
            bar.addView(hb, l);
        }
        TextView type = new TextView(this);
        type.setText(e.solid ? "FARBE" : e.type == WallpaperStore.Type.GIF ? "GIF"
                : e.type == WallpaperStore.Type.VIDEO ? "VIDEO" : "BILD");
        type.setTextColor(Color.WHITE);
        type.setTextSize(11);
        type.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        type.setGravity(Gravity.CENTER);
        type.setPadding(dp(8), dp(3), dp(8), dp(3));
        GradientDrawable tb = new GradientDrawable();
        tb.setCornerRadius(dp(6));
        tb.setColor(0x33FFFFFF);
        type.setBackground(tb);
        LinearLayout.LayoutParams tl2 = new LinearLayout.LayoutParams(dp(64), -2);
        tl2.leftMargin = dp(12);
        bar.addView(type, tl2);

        holder.addView(bar, new FrameLayout.LayoutParams(dp(860), -2));
        holder.setContentDescription(e.name);
        holder.setOnFocusChangeListener((v, f) -> {
            v.animate().scaleX(f ? 1.03f : 1f).scaleY(f ? 1.03f : 1f).setDuration(f ? 240 : 200)
                    .setInterpolator(HomeActivity.SMOOTH).start();
            ValueAnimator a = ValueAnimator.ofInt(ring.getAlpha(), f ? 255 : 0);
            a.setDuration(200);
            a.addUpdateListener(an -> ring.setAlpha((int) an.getAnimatedValue()));
            a.start();
        });
        holder.setOnClickListener(v -> selectWallpaper(e));
        holder.setOnLongClickListener(v -> { openWallpaperCard(e, index); return true; });
        holder.setOnKeyListener((v, k, ev) -> {
            if (k == KeyEvent.KEYCODE_MENU && ev.getAction() == KeyEvent.ACTION_DOWN) { openWallpaperCard(e, index); return true; }
            if (k == KeyEvent.KEYCODE_DPAD_UP && index == 0) {
                if (ev.getAction() == KeyEvent.ACTION_DOWN) refreshBtn.requestFocus();
                return true;
            }
            if (k == KeyEvent.KEYCODE_DPAD_LEFT || k == KeyEvent.KEYCODE_DPAD_RIGHT) return true;
            return false;
        });
        return holder;
    }

    /** Ein Klick waehlt das Wallpaper direkt aus. */
    private void selectWallpaper(WallpaperStore.Entry e) {
        if (e.id.equals(WallpaperStore.current(this).id)) return;
        WallpaperStore.select(this, e.id);
        showPreview();
        rebuildFocusId(e.id);
    }

    /** Anleitung zur Freigabe: PC (Explorer), Android, iPhone. "Verstanden" schliesst, Haken = nie wieder. */
    private void showShareTutorial() {
        if (cardLayer != null || isFinishing()) return;
        glassFromVideo();
        String ip = ShareServer.isRunning() ? ShareServer.ip() : "<IP des Fire TV>";
        String addr = "ftp://" + ip + ":" + ShareServer.PORT;
        focusBeforeCard = shareToggle;
        cardLayer = new FrameLayout(this);
        cardLayer.setClickable(true);
        cardLayer.setClipChildren(false);

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setClipChildren(false);
        card.setClipToPadding(false);
        card.setPadding(dp(34), dp(26), dp(34), dp(24));
        card.setBackground(new Icons.Glass.Frosted(card, dp(28)));
        card.setElevation(dp(20));

        TextView t = new TextView(this);
        t.setText("Wallpaper vom PC oder Handy senden");
        t.setTextColor(Color.WHITE);
        t.setTextSize(20);
        t.setGravity(Gravity.CENTER);
        t.setPadding(0, 0, 0, dp(14));
        card.addView(t, new LinearLayout.LayoutParams(dp(560), -2));

        String[][] parts = {
            {"Am PC (Windows)",
             "Explorer öffnen, oben in die Adresszeile  " + addr + "  eingeben und Enter drücken. "
             + "Dann Bilder, GIFs oder Videos einfach in das Fenster ziehen."},
            {"Am Android-Handy",
             "Je nach Handy unterschiedlich: Einen Datei-Manager mit FTP öffnen (z. B. CX Datei-Explorer, "
             + "Solid Explorer oder MiXplorer) → Netzwerk / Neuer FTP-Server → Server " + ip
             + ", Port " + ShareServer.PORT + ", Anmeldung anonym."},
            {"Am iPhone",
             "Die App „Dateien“ kann kein FTP. Eine kostenlose App wie „FE File Explorer“ installieren "
             + "und dort einen FTP-Server mit " + ip + " und Port " + ShareServer.PORT + " hinzufügen."},
        };
        for (String[] p : parts) {
            TextView h = new TextView(this);
            h.setText(p[0]);
            h.setTextColor(Color.WHITE);
            h.setTextSize(15);
            h.setTypeface(Typeface.DEFAULT_BOLD);
            LinearLayout.LayoutParams hl = new LinearLayout.LayoutParams(dp(560), -2);
            hl.topMargin = dp(10);
            card.addView(h, hl);
            TextView b = new TextView(this);
            b.setText(p[1]);
            b.setTextColor(0xE6FFFFFF);
            b.setTextSize(13);
            b.setLineSpacing(0, 1.2f);
            LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(dp(560), -2);
            bl.topMargin = dp(3);
            card.addView(b, bl);
        }
        TextView hint = new TextView(this);
        hint.setText("Fire TV und PC/Handy müssen im selben WLAN sein.");
        hint.setTextColor(0xB3FFFFFF);
        hint.setTextSize(12);
        LinearLayout.LayoutParams il = new LinearLayout.LayoutParams(dp(560), -2);
        il.topMargin = dp(12);
        card.addView(hint, il);

        final CheckRow never = new CheckRow(this, "Nicht erneut anzeigen", false);
        never.setId(View.generateViewId());
        LinearLayout.LayoutParams nl = new LinearLayout.LayoutParams(dp(560), dp(46));
        nl.topMargin = dp(12);
        card.addView(never, nl);

        final TextView ok = new TextView(this);
        ok.setText("Verstanden");
        ok.setTextSize(16);
        ok.setGravity(Gravity.CENTER);
        ok.setPadding(0, dp(12), 0, dp(12));
        ok.setFocusable(true);
        ok.setClickable(true);
        ok.setId(View.generateViewId());
        final Icons.Glass.Bg obg = new Icons.Glass.Bg(ok, dp(14));
        obg.onPanel = true;
        ok.setBackground(obg);
        ok.setTextColor(0xFFE5E5EA);
        ok.setOnFocusChangeListener((v, f) -> {
            obg.focus = f ? 1f : 0f;
            obg.invalidateSelf();
            ok.setTextColor(f ? 0xFF1C1C1E : 0xFFE5E5EA);
            v.animate().scaleX(f ? 1.04f : 1f).scaleY(f ? 1.04f : 1f).setDuration(180)
                    .setInterpolator(HomeActivity.SMOOTH).start();
        });
        ok.setOnClickListener(v -> {
            if (never.checked) WallpaperStore.prefs(this).edit().putBoolean("share_tutorial_off", true).apply();
            closeCard(true);
        });
        LinearLayout.LayoutParams ol = new LinearLayout.LayoutParams(dp(560), -2);
        ol.topMargin = dp(8);
        card.addView(ok, ol);

        // Pfeiltasten bleiben im Fenster: Haken <-> Verstanden
        never.setNextFocusDownId(ok.getId()); never.setNextFocusUpId(never.getId());
        ok.setNextFocusUpId(never.getId()); ok.setNextFocusDownId(ok.getId());
        for (View v : new View[]{never, ok}) { v.setNextFocusLeftId(v.getId()); v.setNextFocusRightId(v.getId()); }

        cardLayer.addView(card, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));
        root.addView(cardLayer, new FrameLayout.LayoutParams(-1, -1));
        card.setScaleX(0.85f); card.setScaleY(0.85f); card.setAlpha(0f);
        card.animate().withLayer().scaleX(1f).scaleY(1f).alpha(1f).setDuration(260).setInterpolator(HomeActivity.SMOOTH).start();
        card.post(ok::requestFocus);
    }

    /** Loeschen bestaetigen - im gleichen Fenster-Stil. */
    private void confirmDeleteCard(WallpaperStore.Entry e) {
        focusBeforeCard = getCurrentFocus();
        showCard("„" + shortName(e.name) + "“ löschen?",
                new String[]{"!Löschen", "Abbrechen"},
                new boolean[]{true, true},
                new CardAction[]{
                        () -> {
                            if (e.file != null && e.file.delete()) {
                                thumbCache.remove(e.id);
                                rebuild();
                                showPreview();
                                if (!tiles.isEmpty()) tiles.get(0).requestFocus();
                            }
                        },
                        () -> rebuildFocusId(e.id)
                }, 1);
    }

    private void rebuildKeepFocus(int index) {
        rebuild();
        if (index < tiles.size()) tiles.get(index).requestFocus();
    }

    private void options(WallpaperStore.Entry e) {
        if (e.builtin) {
            Toast.makeText(this, "Eingebaute Wallpaper können nicht gelöscht werden", Toast.LENGTH_SHORT).show();
            return;
        }
        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle(e.name)
                .setItems(new String[]{"Als Wallpaper verwenden", "Löschen"}, (d, w) -> {
                    if (w == 0) { WallpaperStore.select(this, e.id); showPreview(); rebuild(); }
                    else confirmDelete(e);
                }).show();
    }

    private void confirmDelete(WallpaperStore.Entry e) {
        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("„" + shortName(e.name) + "“ löschen?")
                .setMessage("Die Datei wird vom Fire TV Stick entfernt.")
                .setPositiveButton("Löschen", (d, w) -> {
                    if (e.file != null && e.file.delete()) {
                        thumbCache.remove(e.id);
                        rebuild();
                        showPreview();
                    }
                })
                .setNegativeButton("Abbrechen", null)
                .show();
    }

    private void showPreview() {
        WallpaperStore.Entry cur = WallpaperStore.current(this);
        preview.show(cur, still -> {
            Icons.Glass.setBackdrop(still, getResources().getDisplayMetrics().widthPixels, getResources().getDisplayMetrics().heightPixels);
            for (View r : glassRows) r.invalidate();
            root.invalidate(); adjustBtn.invalidate(); filterBtn.invalidate(); layoutBtn.invalidate(); refreshBtn.invalidate(); shareToggle.invalidate();
        });
        Icons.Glass.filter = WallpaperStore.filter(this);
        preview.setAdjust(WallpaperStore.filter(this), WallpaperStore.speed(this));
        preview.setAudio(WallpaperStore.volume(this), WallpaperStore.muted(this));
        updateAudioRows();
    }

    // ---- Vorschaubilder ----------------------------------------------------------------

    private void loadThumb(WallpaperStore.Entry e, ImageView iv) {
        String key = e.id + "@" + e.modified;
        Bitmap cached = thumbCache.get(key);
        if (cached != null) { iv.setImageBitmap(cached); return; }
        thumbs.execute(() -> {
            Bitmap b = null;
            try { b = makeThumb(e); } catch (Throwable ignored) { }
            final Bitmap res = b;
            ui.post(() -> {
                if (res == null) return;
                thumbCache.put(key, res);
                iv.setAlpha(0f);
                iv.setImageBitmap(res);
                iv.animate().alpha(1f).setDuration(250).start();
            });
        });
    }

    private Bitmap makeThumb(WallpaperStore.Entry e) throws Exception {
        int tw = dp(TW) * 2;
        if (e.solid) return WallpaperView.solidBitmap(e.color);
        if (e.builtin) {
            try (InputStream in = getAssets().open("wall_fhd.jpg")) {
                BitmapFactory.Options o = new BitmapFactory.Options();
                o.inSampleSize = 4;
                return BitmapFactory.decodeStream(in, null, o);
            }
        }
        switch (e.type) {
            case VIDEO: {
                MediaMetadataRetriever r = new MediaMetadataRetriever();
                try {
                    r.setDataSource(e.file.getAbsolutePath());
                    Bitmap f = r.getFrameAtTime(1_000_000, MediaMetadataRetriever.OPTION_CLOSEST_SYNC);
                    if (f == null) f = r.getFrameAtTime();
                    return scale(f, tw);
                } finally {
                    r.release();
                }
            }
            case GIF: {
                BitmapFactory.Options o = new BitmapFactory.Options();
                o.inJustDecodeBounds = true;
                BitmapFactory.decodeFile(e.file.getAbsolutePath(), o);
                o.inSampleSize = Math.max(1, o.outWidth / tw);
                o.inJustDecodeBounds = false;
                return BitmapFactory.decodeFile(e.file.getAbsolutePath(), o);
            }
            default:
                return ImageDecoder.decodeBitmap(ImageDecoder.createSource(e.file), (d, info, s) -> {
                    int w = info.getSize().getWidth();
                    if (w > tw) d.setTargetSampleSize(Math.max(1, w / tw));
                    d.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
                });
        }
    }

    private static Bitmap scale(Bitmap b, int w) {
        if (b == null || b.getWidth() <= w) return b;
        int h = Math.round(b.getHeight() * (w / (float) b.getWidth()));
        Bitmap s = Bitmap.createScaledBitmap(b, w, h, true);
        if (s != b) b.recycle();
        return s;
    }

    // ---- Anpassen-Panel ------------------------------------------------------------------

    private void buildPanel() {
        panel = new FrameLayout(this);
        panel.setVisibility(View.GONE);
        Icons.Glass.Frosted pg = new Icons.Glass.Frosted(panel, dp(28));
        pg.clear = true;   // immer durchsichtig (vorher je nach Wallpaper mal verschwommen, mal nicht)
        panel.setBackground(pg);
        panel.setElevation(dp(24));

        panelRows = new LinearLayout(this);
        panelRows.setOrientation(LinearLayout.VERTICAL);
        panelRows.setPadding(dp(24), dp(24), dp(24), dp(22));
        OutlineText t = new OutlineText(this);
        t.setText("Anpassen");
        t.setTextColor(Color.WHITE);
        t.setTextSize(20);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setPadding(dp(14), 0, 0, dp(20));
        panelRows.addView(t);

        Slider bri = briRow = new Slider(this, "Helligkeit", -1f, 1f, 0.05f, 0f, true);
        Slider con = conRow = new Slider(this, "Kontrast", -1f, 1f, 0.05f, 0f, true);
        Slider sat = satRow = new Slider(this, "Sättigung", -1f, 1f, 0.05f, 0f, true);
        speedRow = new Slider(this, "Geschwindigkeit (GIF/Video)", 0.25f, 2f, 0.25f, WallpaperStore.speed(this), false);
        volumeRow = new Slider(this, "Lautstärke (Video)", 0f, 1f, 0.05f, WallpaperStore.volume(this), true);
        muteRow = new CheckRow(this, "Stumm", WallpaperStore.muted(this));
        Slider[] all = {bri, con, sat, speedRow, volumeRow};
        Slider.OnChange apply = () -> {
            if (panelEntry == null) return;
            String id = panelEntry.id;
            WallpaperStore.setAdjust(this, id, bri.value, con.value, sat.value, speedRow.value);
            WallpaperStore.setAudio(this, id, volumeRow.value, muteRow.checked);
            preview.setAdjust(WallpaperStore.filter(this, id), speedRow.value);
            preview.setAudio(volumeRow.value, muteRow.checked);
            updateAudioRows();
            WallpaperStore.notifyChanged();
        };
        for (Slider s : all) {
            s.listener = apply;
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, dp(60));
            lp.bottomMargin = dp(2);
            panelRows.addView(s, lp);
        }
        muteRow.listener = apply;
        panelRows.addView(muteRow, new LinearLayout.LayoutParams(-1, dp(46)));
        updateAudioRows();

        OutlineText reset = new OutlineText(this);
        reset.setText("Zurücksetzen");
        reset.setTypeface(Typeface.DEFAULT_BOLD);
        reset.setTextColor(Color.WHITE);
        reset.setTextSize(16);
        reset.setFocusable(true);
        reset.setClickable(true);
        reset.setGravity(Gravity.CENTER);
        reset.setPadding(0, dp(12), 0, dp(12));
        Icons.Glass.Bg rb = new Icons.Glass.Bg(reset, dp(12));
        rb.onPanel = true;   // dunkles Panel-Glas statt Wallpaper durchscheinen lassen
        reset.setBackground(rb);
        reset.setOnFocusChangeListener((v, f) -> {
            rb.focus = f ? 1f : 0f; rb.invalidateSelf();
            reset.setTextColor(f ? 0xFF1C1C1E : Color.WHITE);
            reset.outline = !f;   // auf weissem Fokus-Hintergrund ohne Umrandung
            v.animate().scaleX(f ? 1.03f : 1f).scaleY(f ? 1.03f : 1f).setDuration(180).start();
        });
        reset.setOnClickListener(v -> {
            bri.set(0f); con.set(0f); sat.set(0f); speedRow.set(1f);
            apply.changed();
        });
        LinearLayout.LayoutParams rl = new LinearLayout.LayoutParams(-1, -2);
        rl.topMargin = dp(8);
        rl.leftMargin = dp(14); rl.rightMargin = dp(14);
        panelRows.addView(reset, rl);

        panelRows.setClipChildren(false);
        panelRows.setClipToPadding(false);
        panel.setClipChildren(false);
        panel.addView(panelRows, new FrameLayout.LayoutParams(-1, -1));
        root.addView(panel, new FrameLayout.LayoutParams(dp(420), -2, Gravity.CENTER));
    }

    /** Anpassen fuer genau dieses Wallpaper; es wird dabei als Vorschau gezeigt. */
    private void openPanel(WallpaperStore.Entry e) {
        panelEntry = e;
        focusBeforePanel = getCurrentFocus();
        String id = e.id;
        briRow.set(WallpaperStore.brightness(this, id));
        conRow.set(WallpaperStore.contrast(this, id));
        satRow.set(WallpaperStore.saturation(this, id));
        speedRow.set(WallpaperStore.speed(this, id));
        volumeRow.set(WallpaperStore.volume(this, id));
        muteRow.setChecked(WallpaperStore.muted(this, id));
        preview.show(e, null);
        preview.setAdjust(WallpaperStore.filter(this, id), WallpaperStore.speed(this, id));
        preview.setAudio(WallpaperStore.volume(this, id), WallpaperStore.muted(this, id));
        updateAudioRows();
        TextView pt = (TextView) panelRows.getChildAt(0);
        pt.setSingleLine(true);
        pt.setEllipsize(android.text.TextUtils.TruncateAt.END);
        pt.setText("Anpassen · " + shortName(e.name));
        panel.setVisibility(View.VISIBLE);
        panelOpen = true;
        for (View c : chrome) {
            c.animate().cancel();
            c.animate().alpha(0f).setDuration(220).setInterpolator(HomeActivity.SMOOTH)
                    .withEndAction(() -> { if (panelOpen) c.setVisibility(View.INVISIBLE); }).start();
        }
        // ploppt in der Mitte auf
        panel.setScaleX(0.85f); panel.setScaleY(0.85f); panel.setAlpha(0f);
        panel.animate().withLayer().scaleX(1f).scaleY(1f).alpha(1f).setDuration(260).setInterpolator(HomeActivity.SMOOTH).start();
        panelRows.getChildAt(1).requestFocus();   // erste Zeile nach der Ueberschrift
    }

    private void closePanel() {
        panelOpen = false;
        for (View c : chrome) {
            c.animate().cancel();
            c.setVisibility(View.VISIBLE);
            c.animate().alpha(1f).setDuration(220).setInterpolator(HomeActivity.SMOOTH).start();
        }
        panel.animate().scaleX(0.9f).scaleY(0.9f).alpha(0f).setDuration(200).setInterpolator(HomeActivity.SOFT_OUT)
                .withEndAction(() -> panel.setVisibility(View.GONE)).start();
        panelEntry = null;
        showPreview();   // wieder das aktive Wallpaper zeigen
        if (focusBeforePanel != null && focusBeforePanel.isAttachedToWindow() && focusBeforePanel.getParent() != null
                && !isInside(focusBeforePanel, panel)) focusBeforePanel.requestFocus();
        else if (!tiles.isEmpty()) tiles.get(0).requestFocus();
    }

    private static boolean isInside(View v, View parent) {
        for (Object p = v; p instanceof View; p = ((View) p).getParent()) if (p == parent) return true;
        return false;
    }

    /** Im Anpassen-Fenster bleiben Hoch/Runter immer innerhalb des Fensters. */
    @Override
    public boolean dispatchKeyEvent(KeyEvent e) {
        if (panelOpen && cardLayer == null) {
            int k = e.getKeyCode();
            if (k == KeyEvent.KEYCODE_DPAD_UP || k == KeyEvent.KEYCODE_DPAD_DOWN) {
                if (e.getAction() == KeyEvent.ACTION_DOWN) {
                    List<View> f = new ArrayList<>();
                    for (int i = 0; i < panelRows.getChildCount(); i++) {
                        View c = panelRows.getChildAt(i);
                        if (c.isFocusable() && c.getVisibility() == View.VISIBLE) f.add(c);
                    }
                    if (!f.isEmpty()) {
                        int idx = f.indexOf(getCurrentFocus());
                        int n = idx < 0 ? 0 : Math.max(0, Math.min(f.size() - 1, idx + (k == KeyEvent.KEYCODE_DPAD_DOWN ? 1 : -1)));
                        f.get(n).requestFocus();
                    }
                }
                return true;
            }
        }
        return super.dispatchKeyEvent(e);
    }

    @Override
    public void finish() {
        super.finish();
        overridePendingTransition(0, 0);
    }

    @Override
    public void onBackPressed() {
        if (cardLayer != null) { closeCard(true); return; }
        if (panelOpen) { closePanel(); return; }
        super.onBackPressed();
    }

    // ---- kleine Bausteine -------------------------------------------------------------------

    /** Regler-Zeile: Name, Wert und Balken; ◀ ▶ veraendert den Wert. */
    static class Slider extends View {
        interface OnChange { void changed(); }
        final String name;
        final float min, max, step;
        final boolean percent;
        float value;
        OnChange listener;
        private boolean enabledLook = true;
        private float focus;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF r = new RectF();

        Slider(Context c, String name, float min, float max, float step, float value, boolean percent) {
            super(c);
            this.name = name; this.min = min; this.max = max; this.step = step; this.value = value; this.percent = percent;
            setFocusable(true);
        }

        void set(float v) { value = Math.max(min, Math.min(max, v)); invalidate(); }

        /** Ausgegraut = nicht anwaehlbar. */
        void setEnabledLook(boolean on) {
            enabledLook = on;
            setFocusable(on);
            animate().alpha(on ? 1f : 0.38f).setDuration(200).start();
        }

        @Override
        public boolean onKeyDown(int k, KeyEvent e) {
            if (k == KeyEvent.KEYCODE_DPAD_LEFT || k == KeyEvent.KEYCODE_DPAD_RIGHT) {
                float nv = Math.round((value + (k == KeyEvent.KEYCODE_DPAD_RIGHT ? step : -step)) / step) * step;
                set(nv);
                if (listener != null) listener.changed();
                return true;
            }
            return super.onKeyDown(k, e);
        }

        @Override
        protected void onFocusChanged(boolean gain, int dir, android.graphics.Rect prev) {
            super.onFocusChanged(gain, dir, prev);
            ValueAnimator a = ValueAnimator.ofFloat(focus, gain ? 1f : 0f);
            a.setDuration(180);
            a.addUpdateListener(an -> { focus = (float) an.getAnimatedValue(); invalidate(); });
            a.start();
        }

        private String valueText() {
            if (!percent) return String.format(Locale.GERMANY, "%.2f×", value).replace(",00×", "×").replace("0×", "×");
            int pct = Math.round(value * 100);
            return (pct > 0 && min < 0 ? "+" : "") + pct + " %";
        }

        @Override
        protected void onDraw(Canvas cv) {
            float d = getResources().getDisplayMetrics().density, w = getWidth(), h = getHeight();
            if (focus > 0) {
                p.setColor(Icons.mix(0x00FFFFFF, 0x1FFFFFFF, focus));
                r.set(0, 0, w, h);
                cv.drawRoundRect(r, 12 * d, 12 * d, p);
            }
            float pad = 14 * d;
            p.setTextSize(15 * d);
            p.setTypeface(Typeface.DEFAULT_BOLD);
            outlined(cv, p, name, pad, 24 * d, Color.WHITE, d);
            String vt = valueText();
            outlined(cv, p, vt, w - pad - p.measureText(vt), 24 * d, Color.WHITE, d);

            float ty = 46 * d, tl = pad, tr = w - pad, th = 4 * d;
            p.setColor(0x73000000);   // dunkler Rand, damit der Balken auf hellen Bildern sichtbar bleibt
            r.set(tl - d, ty - th / 2 - d, tr + d, ty + th / 2 + d);
            cv.drawRoundRect(r, th + d, th + d, p);
            p.setColor(0x59FFFFFF);
            r.set(tl, ty - th / 2, tr, ty + th / 2);
            cv.drawRoundRect(r, th, th, p);
            float frac = (value - min) / (max - min);
            float zero = percent ? (0 - min) / (max - min) : 0f;
            float a = tl + (tr - tl) * Math.min(zero, frac), bx = tl + (tr - tl) * Math.max(zero, frac);
            p.setColor(enabledLook ? 0xFF64D2FF : 0x88FFFFFF);
            r.set(a, ty - th / 2, bx, ty + th / 2);
            cv.drawRoundRect(r, th, th, p);
            float kr = (focus > 0.5f ? 9 : 7) * d;
            p.setColor(0x99000000);
            cv.drawCircle(tl + (tr - tl) * frac, ty, kr + 1.5f * d, p);
            p.setColor(Color.WHITE);
            cv.drawCircle(tl + (tr - tl) * frac, ty, kr, p);
        }
    }

    /** Ankreuz-Zeile ("Stumm"): OK schaltet um. */
    static class CheckRow extends View {
        final String name;
        boolean checked;
        Slider.OnChange listener;
        private float focus, check;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF r = new RectF();
        private final android.graphics.Path path = new android.graphics.Path();

        CheckRow(Context c, String name, boolean checked) {
            super(c);
            this.name = name;
            this.checked = checked;
            check = checked ? 1f : 0f;
            setFocusable(true);
            setClickable(true);
            setOnClickListener(v -> toggle());
        }

        void setChecked(boolean c) { checked = c; check = c ? 1f : 0f; invalidate(); }

        void setEnabledLook(boolean on) {
            setFocusable(on);
            setClickable(on);
            animate().alpha(on ? 1f : 0.38f).setDuration(200).start();
        }

        private void toggle() {
            checked = !checked;
            ValueAnimator a = ValueAnimator.ofFloat(check, checked ? 1f : 0f);
            a.setDuration(180);
            a.setInterpolator(HomeActivity.SMOOTH);
            a.addUpdateListener(an -> { check = (float) an.getAnimatedValue(); invalidate(); });
            a.start();
            if (listener != null) listener.changed();
        }

        @Override
        protected void onFocusChanged(boolean gain, int dir, android.graphics.Rect prev) {
            super.onFocusChanged(gain, dir, prev);
            ValueAnimator a = ValueAnimator.ofFloat(focus, gain ? 1f : 0f);
            a.setDuration(180);
            a.addUpdateListener(an -> { focus = (float) an.getAnimatedValue(); invalidate(); });
            a.start();
        }

        @Override
        protected void onDraw(Canvas cv) {
            float d = getResources().getDisplayMetrics().density, w = getWidth(), h = getHeight();
            if (focus > 0) {
                p.setStyle(Paint.Style.FILL);
                p.setColor(Icons.mix(0x00FFFFFF, 0x1FFFFFFF, focus));
                r.set(0, 0, w, h);
                cv.drawRoundRect(r, 12 * d, 12 * d, p);
            }
            float box = 20 * d, x = 14 * d, y = (h - box) / 2f;
            r.set(x, y, x + box, y + box);
            p.setStyle(Paint.Style.FILL);
            p.setColor(Icons.mix(0x00000000, 0xFF64D2FF, check));
            cv.drawRoundRect(r, 5 * d, 5 * d, p);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(3.4f * d);
            p.setColor(0x80000000);
            cv.drawRoundRect(r, 5 * d, 5 * d, p);
            p.setStrokeWidth(1.8f * d);
            p.setColor(Icons.mix(0xE6FFFFFF, 0xFF64D2FF, check));
            cv.drawRoundRect(r, 5 * d, 5 * d, p);
            if (check > 0.01f) {
                p.setColor(Icons.mix(0x00FFFFFF, 0xFF0E1A22, check));
                p.setStrokeWidth(2.4f * d);
                p.setStrokeCap(Paint.Cap.ROUND);
                p.setStrokeJoin(Paint.Join.ROUND);
                path.reset();
                path.moveTo(x + box * 0.24f, y + box * 0.52f);
                path.lineTo(x + box * 0.43f, y + box * 0.70f);
                path.lineTo(x + box * 0.77f, y + box * 0.32f);
                cv.drawPath(path, p);
            }
            p.setStyle(Paint.Style.FILL);
            p.setTextSize(15 * d);
            p.setTypeface(Typeface.DEFAULT_BOLD);
            Paint.FontMetrics fm = p.getFontMetrics();
            outlined(cv, p, name, x + box + 12 * d, h / 2f - (fm.ascent + fm.descent) / 2f, Color.WHITE, d);
        }
    }

    /** Text mit schwarzer Umrandung - auf jedem Wallpaper lesbar. */
    static void outlined(Canvas cv, Paint p, String text, float x, float y, int color, float d) {
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeJoin(Paint.Join.ROUND);
        p.setStrokeWidth(3f * d);
        p.setColor(0xD9000000);
        cv.drawText(text, x, y, p);
        p.setStyle(Paint.Style.FILL);
        p.setColor(color);
        cv.drawText(text, x, y, p);
    }

    /** TextView mit schwarzer Umrandung (abschaltbar, z.B. auf weissem Fokus-Hintergrund). */
    static class OutlineText extends TextView {
        boolean outline = true;
        OutlineText(Context c) { super(c); }
        @Override protected void onDraw(Canvas cv) {
            if (outline && getLayout() != null) {
                android.text.TextPaint tp = getPaint();
                int keep = tp.getColor();
                tp.setStyle(Paint.Style.STROKE);
                tp.setStrokeJoin(Paint.Join.ROUND);
                tp.setStrokeWidth(3f * getResources().getDisplayMetrics().density);
                tp.setColor(0xD9000000);
                cv.save();
                cv.translate(getTotalPaddingLeft() + getScrollX(), getTotalPaddingTop() + getScrollY());
                getLayout().draw(cv);
                cv.restore();
                tp.setStyle(Paint.Style.FILL);
                tp.setColor(keep);
            }
            super.onDraw(cv);
        }
    }

    /** Kleiner Haken fuer das aktive Wallpaper. */
    static class CheckBadge extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        CheckBadge(Context c) { super(c); }
        @Override protected void onDraw(Canvas cv) {
            float w = getWidth(), h = getHeight();
            p.setStyle(Paint.Style.FILL);
            p.setColor(Color.WHITE);
            cv.drawCircle(w / 2, h / 2, w / 2, p);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(w * 0.11f);
            p.setStrokeCap(Paint.Cap.ROUND);
            p.setStrokeJoin(Paint.Join.ROUND);
            p.setColor(0xFF1C1C1E);
            android.graphics.Path path = new android.graphics.Path();
            path.moveTo(w * 0.28f, h * 0.52f);
            path.lineTo(w * 0.44f, h * 0.68f);
            path.lineTo(w * 0.73f, h * 0.36f);
            cv.drawPath(path, p);
        }
    }
}
