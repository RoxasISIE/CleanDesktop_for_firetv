package com.darkhome.launcher;

import android.animation.ValueAnimator;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.hardware.display.DisplayManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.view.Display;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.animation.Interpolator;
import android.view.animation.PathInterpolator;
import android.widget.FrameLayout;
import android.widget.GridLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Set;
import java.util.List;
import java.util.Map;

/**
 * Startseite im Apple-TV-Prinzip: eine durchgehende Seite.
 *   Kopfleiste  ->  Glas-Dock (erste App-Reihe)  ->  alle weiteren Apps.
 * Nach unten gleitet die ganze Seite weich nach oben.
 */
public class HomeActivity extends Activity {

    // ---- Aussehen ---------------------------------------------------------
    static final int BG = 0xFF0E0E10;
    static final int TILE_EMPTY = 0xFF2C2C30;
    static final int RING = 0xFFFFFFFF;
    static final int RING_MOVE = 0xFF64D2FF;
    static final int DOCK_SIZE = 6;
    static final int COLS = 6;

    static final Interpolator SMOOTH = new PathInterpolator(0.2f, 0f, 0f, 1f);
    static final Interpolator SOFT_OUT = new PathInterpolator(0.4f, 0f, 1f, 1f);
    /** weiches Auslaufen beim Oeffnen/Schliessen von Ordnern (ohne Nachschwingen) */
    static final Interpolator FOLDER_EASE = new PathInterpolator(0.22f, 1f, 0.36f, 1f);

    // Masse in dp
    static final int TILE_W = 120, TILE_H = 68, RING_GAP = 5, RING_STROKE = 3, RADIUS = 12;
    static final int CELL_GAP = 14;          // Abstand zwischen Kacheln
    static final int GLASS_PAD_X = 20, GLASS_PAD_TOP = 18, GLASS_PAD_BOTTOM = 18;  // oben = unten
    static final int PEEK = 24;              // so viel der ersten App-Reihe schaut unten heraus (wie Apple TV)
    static final int GRID_GAP = 18;          // Abstand Glas-Dock -> erste App-Reihe
    static final int ROW_GAP = 28;


    static class AppEntry {
        String pkg, label;
        ComponentName cn;
        String category;
        Drawable banner, icon;
    }

    static class Tile {
        LinearLayout cell;
        FrameLayout holder;
        GradientDrawable ring;
        TextView label;
        ValueAnimator ringAnim, pulse;
    }

    /** ScrollView, die nicht selbst zum Fokus springt – wir scrollen weich per Animation. */
    static class Page extends ScrollView {
        Runnable onScroll;
        Page(Context c) { super(c); }
        @Override protected int computeScrollDeltaToGetChildRectOnScreen(Rect r) { return 0; }
        @Override public boolean executeKeyEvent(KeyEvent e) { return false; }
        @Override protected void onScrollChanged(int l, int t, int ol, int ot) {
            super.onScrollChanged(l, t, ol, ot);
            if (onScroll != null) onScroll.run();
        }
    }

    private PackageManager pm;
    private SharedPreferences prefs;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final Map<String, AppEntry> apps = new HashMap<>();
    private final List<AppEntry> sorted = new ArrayList<>();
    private final List<AppEntry> gridApps = new ArrayList<>();
    private final String[] dock = new String[DOCK_SIZE];
    private final List<Tile> dockTiles = new ArrayList<>();
    private final List<Tile> gridTiles = new ArrayList<>();

    private FrameLayout root;
    private WallpaperView wallpaper;
    private final WallpaperStore.Listener wallListener = this::loadWallpaper;
    private View dim;
    private String wallpaperAsset;
    private Page page;
    private FrameLayout topBar, dockBlock;
    private Icons.GlassView glass;
    private LinearLayout dockRow;
    private GridLayout grid;
    private TextView hint;
    private Icons.IconButton homeButton, searchButton, editButton, gearButton;
    private ValueAnimator scrollAnim;

    private int screenH, screenW;
    private int dockTop;            // y-Position des Glas-Docks innerhalb der Seite
    private int movingIndex = -1;
    private int lastGridFocus = 0;
    private int lastDockFocus = 0;

    private final BroadcastReceiver pkgReceiver = new BroadcastReceiver() {
        // Fire TV schickt oft viele Meldungen kurz hintereinander -> einmal gesammelt neu laden
        @Override public void onReceive(Context c, Intent i) {
            ui.removeCallbacks(reloadSoon);
            ui.postDelayed(reloadSoon, 1500);
        }
    };
    private final Runnable reloadSoon = this::reloadApps;

    /** Banner/Icons zwischenspeichern, bis die App wirklich aktualisiert wurde (spart viel Arbeit). */
    private final Map<String, Object[]> artCache = new HashMap<>();

    private final DisplayManager.DisplayListener displayListener = new DisplayManager.DisplayListener() {
        @Override public void onDisplayAdded(int id) { }
        @Override public void onDisplayRemoved(int id) { }
        @Override public void onDisplayChanged(int id) { if (id == Display.DEFAULT_DISPLAY) loadWallpaper(); }
    };

    // ======================================================================

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        pm = getPackageManager();
        prefs = getSharedPreferences("darkhome", MODE_PRIVATE);
        getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
        screenW = getResources().getDisplayMetrics().widthPixels;
        screenH = getResources().getDisplayMetrics().heightPixels;
        Blur.init(this);
        buildUi();
        WallpaperStore.watch(this);
        WallpaperStore.addListener(wallListener);
        ShareServer.ensure(this);
        loadWallpaper();
        reloadApps();

        IntentFilter f = new IntentFilter();
        f.addAction(Intent.ACTION_PACKAGE_ADDED);
        f.addAction(Intent.ACTION_PACKAGE_REMOVED);
        f.addAction(Intent.ACTION_PACKAGE_CHANGED);
        f.addAction(Intent.ACTION_PACKAGE_REPLACED);
        f.addDataScheme("package");
        registerReceiver(pkgReceiver, f);
        ((DisplayManager) getSystemService(DISPLAY_SERVICE)).registerDisplayListener(displayListener, ui);
    }

    @Override
    protected void onDestroy() {
        unregisterReceiver(pkgReceiver);
        ((DisplayManager) getSystemService(DISPLAY_SERVICE)).unregisterDisplayListener(displayListener);
        WallpaperStore.removeListener(wallListener);
        wallpaper.release();
        super.onDestroy();
    }

    @Override
    protected void onPause() {
        captureForCover();   // vor dem Anhalten des Videos
        wallpaper.onPause();     // Video/GIF anhalten, solange eine App laeuft
        ui.removeCallbacks(liveGlass);
        ui.removeCallbacks(clockTick);
        super.onPause();
    }

    // ---- Live-Glas: bei Video/GIF bekommt das Glas laufend ein kleines aktuelles Bild ----
    private Bitmap liveSmall;
    private final Runnable liveGlass = new Runnable() {
        @Override public void run() {
            if (wallpaper.isAnimated()) {
                if (liveSmall == null) {
                    liveSmall = Bitmap.createBitmap(Math.max(8, screenW / Blur.SCALE), Math.max(8, screenH / Blur.SCALE), Bitmap.Config.ARGB_8888);
                }
                if (wallpaper.snapshot(liveSmall)) {
                    Blur.apply(liveSmall, Blur.RADIUS);
                    glass.setLive(liveSmall, screenW, screenH);
                    homeButton.invalidate(); searchButton.invalidate(); editButton.invalidate(); gearButton.invalidate();
                    for (View fv : folderTileViews) fv.invalidate();
                }
            }
            // schwache Sticks (Android 9): seltener -> weniger Ruckeln
            ui.postDelayed(this, android.os.Build.VERSION.SDK_INT < 29 ? 220 : 120);
        }
    };

    @Override
    protected void onResume() {
        super.onResume();
        HomeWatcherService.bypass = false;
        ensureWatcherEnabled();
        // Tour beim ersten Start - gilt erst als gesehen, wenn man sie selbst schliesst
        if (!prefs.getBoolean("tutorial_done", false)) {
            ui.removeCallbacks(autoTutorial);
            ui.postDelayed(autoTutorial, 1200);
        }
        HomeWatcherService.homeVisible();   // Android 9: Standbild ausblenden
        // waehrend des Standbilds gedrueckte Tasten jetzt ausfuehren
        if (!HomeWatcherService.pendingKeys.isEmpty()) {
            replayKeys = new ArrayList<>(HomeWatcherService.pendingKeys);
            HomeWatcherService.pendingKeys.clear();
            if (hasWindowFocus()) ui.postDelayed(this::replayPendingKeys, 80);
        }
        // Nach einem App-Update setzt Android den Dienst manchmal erst kurz danach zurueck -> nachpruefen
        ui.postDelayed(this::ensureWatcherEnabled, 4000);
        ui.postDelayed(this::ensureWatcherEnabled, 15000);
        wallpaper.onResume();
        loadWallpaper();
        ui.removeCallbacks(clockTick);
        ui.post(clockTick);
        ui.removeCallbacks(liveGlass);
        ui.postDelayed(liveGlass, 400);
        root.setAlpha(0.6f);
        root.animate().alpha(1f).setDuration(260).setInterpolator(SMOOTH).start();
        // Offenes Fenster (Tour, Optionen, Ordner) behaelt die Auswahl - z.B. nach dem Bildschirmschoner
        if (cardLayer != null) { refocusIn(cardLayer); return; }
        if (hiddenLayer != null) { refocusIn(hiddenLayer); return; }
        if (!gridHasFocus()) focusDock(lastDockFocus);
    }

    /** Auswahl zurueck in das offene Fenster legen (bevorzugt den Knopf, der vorher ausgewaehlt war). */
    private void refocusIn(ViewGroup layer) {
        ui.postDelayed(() -> {
            View f = getCurrentFocus();
            for (View p = f; p != null; p = p.getParent() instanceof View ? (View) p.getParent() : null)
                if (p == layer) return;   // ist schon drin
            if (lastCardFocus != null && lastCardFocus.isAttachedToWindow() && isInside(lastCardFocus, layer)) {
                lastCardFocus.requestFocus();
                return;
            }
            ArrayList<View> fs = new ArrayList<>();
            layer.addFocusables(fs, View.FOCUS_FORWARD);
            if (!fs.isEmpty()) fs.get(fs.size() - 1).requestFocus();
        }, 150);
    }

    private static boolean isInside(View v, View parent) {
        for (Object p = v; p instanceof View; p = ((View) p).getParent()) if (p == parent) return true;
        return false;
    }

    /** zuletzt ausgewaehlter Knopf in einem Fenster */
    private View lastCardFocus;

    /** Android 9: Bildschirmfoto von CleanDesktop fuer das Standbild beim naechsten Home-Druck. */
    private void captureForCover() {
        if (android.os.Build.VERSION.SDK_INT >= 29 || cardLayer != null || hiddenLayer != null) return;
        try {
            Bitmap old = HomeWatcherService.snapshot;
            final Bitmap b = old != null && !HomeWatcherService.coverShowing()
                    && old.getWidth() == root.getWidth() && old.getHeight() == root.getHeight()
                    ? old : Bitmap.createBitmap(root.getWidth(), root.getHeight(), Bitmap.Config.ARGB_8888);
            android.view.PixelCopy.request(getWindow(), b, r -> {
                if (r == android.view.PixelCopy.SUCCESS) HomeWatcherService.snapshot = b;
            }, ui);
        } catch (Throwable ignored) { }
    }

    /** Tasten aus der Standbild-Zeit (Android 9), werden nachgereicht sobald das Fenster Fokus hat. */
    private List<KeyEvent> replayKeys;

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus && replayKeys != null) ui.postDelayed(this::replayPendingKeys, 80);
        if (hasFocus && !prefs.getBoolean("tutorial_done", false)) {
            ui.removeCallbacks(autoTutorial);
            ui.postDelayed(autoTutorial, 900);
        }
    }

    private void replayPendingKeys() {
        List<KeyEvent> keys = replayKeys;
        replayKeys = null;
        if (keys == null) return;
        for (KeyEvent e : keys) {
            if (dispatchKeyEvent(e) || e.getAction() != KeyEvent.ACTION_DOWN) continue;
            // Pfeiltasten: die Navigation macht sonst das System - hier von Hand
            int dir;
            switch (e.getKeyCode()) {
                case KeyEvent.KEYCODE_DPAD_LEFT: dir = View.FOCUS_LEFT; break;
                case KeyEvent.KEYCODE_DPAD_RIGHT: dir = View.FOCUS_RIGHT; break;
                case KeyEvent.KEYCODE_DPAD_UP: dir = View.FOCUS_UP; break;
                case KeyEvent.KEYCODE_DPAD_DOWN: dir = View.FOCUS_DOWN; break;
                default: continue;
            }
            View f = getCurrentFocus();
            View n = f != null ? f.focusSearch(dir) : null;
            if (n != null) n.requestFocus(dir);
        }
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        // Home-Taste: alles schliessen, was offen ist (Optionen-Fenster, Ordner, ausgeblendete Apps)
        closeCard(false);
        if (hiddenLayer != null) closeHiddenPanel(false);
        if (gridMoving >= 0) endGridMove();
        endMove();
        if (page.getScrollY() != 0) scrollPageTo(0);
        focusDock(lastDockFocus);
    }

    private int dp(float v) { return Math.round(v * getResources().getDisplayMetrics().density); }

    private void ensureWatcherEnabled() {
        if (checkSelfPermission("android.permission.WRITE_SECURE_SETTINGS") != PackageManager.PERMISSION_GRANTED) return;
        try {
            String me = new ComponentName(this, HomeWatcherService.class).flattenToString();
            android.content.ContentResolver cr = getContentResolver();
            String cur = android.provider.Settings.Secure.getString(cr, "enabled_accessibility_services");
            if (cur != null && cur.contains(me)) return;
            String next = (cur == null || cur.isEmpty() || "null".equals(cur)) ? me : cur + ":" + me;
            android.provider.Settings.Secure.putString(cr, "enabled_accessibility_services", next);
            android.provider.Settings.Secure.putString(cr, "accessibility_enabled", "1");
        } catch (Exception ignored) { }
    }

    // ---- Wallpaper ---------------------------------------------------------

    /**
     * Aktuelles Wallpaper (Bild, GIF oder Video) mit Reglern anzeigen.
     * Laedt nur neu, wenn sich Auswahl, Datei oder HDMI-Aufloesung geaendert haben.
     */
    private void loadWallpaper() {
        WallpaperStore.Entry e = WallpaperStore.current(this);
        wallpaper.show(e, still -> glass.setBackdrop(still, screenW, screenH));
        android.graphics.ColorFilter f = WallpaperStore.filter(this);
        wallpaper.setAdjust(f, WallpaperStore.speed(this));
        wallpaper.setAudio(WallpaperStore.volume(this), WallpaperStore.muted(this));
        glass.setFilter(f);
    }

    private void openWallpaperEditor() {
        startActivity(new Intent(this, WallpaperActivity.class));
        overridePendingTransition(0, 0);
    }

    // ---- Aufbau ----------------------------------------------------------

    private int cellW() { return dp(TILE_W + 2 * RING_GAP); }
    private int cellH() { return dp(TILE_H + 2 * RING_GAP); }
    private int labelH() { return 0; }   // keine App-Namen unter den Kacheln
    private int dockWidth() { return DOCK_SIZE * (cellW() + dp(CELL_GAP)); }
    private int glassH() { return dp(GLASS_PAD_TOP) + cellH() + labelH() + dp(GLASS_PAD_BOTTOM); }
    private int rowPitch() { return cellH() + labelH() + dp(ROW_GAP); }

    private void buildUi() {
        root = new FrameLayout(this);
        root.setBackgroundColor(BG);
        root.setClipChildren(false);
        setContentView(root);

        wallpaper = new WallpaperView(this);
        root.addView(wallpaper, new FrameLayout.LayoutParams(-1, -1));

        // Abdunkeln beim Herunterscrollen (wie bei Apple TV)
        dim = new View(this);
        dim.setBackgroundColor(0xFF000000);
        dim.setAlpha(0f);
        root.addView(dim, new FrameLayout.LayoutParams(-1, -1));

        page = new Page(this);
        page.setVerticalScrollBarEnabled(false);
        page.setOverScrollMode(View.OVER_SCROLL_NEVER);
        page.setClipChildren(false);
        page.setClipToPadding(false);
        page.setFocusable(false);
        page.setDescendantFocusability(ViewGroup.FOCUS_AFTER_DESCENDANTS);
        page.onScroll = this::onPageScrolled;
        root.addView(page, new FrameLayout.LayoutParams(-1, -1));

        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setClipChildren(false);
        content.setClipToPadding(false);
        page.addView(content, new FrameLayout.LayoutParams(-1, ViewGroup.LayoutParams.WRAP_CONTENT));

        // 1) Kopfleiste – nimmt den Platz oberhalb des Docks ein
        dockTop = screenH - dp(PEEK) - dp(GRID_GAP) - glassH();
        topBar = new FrameLayout(this);
        topBar.setClipChildren(false);
        content.addView(topBar, new LinearLayout.LayoutParams(-1, dockTop));
        buildTopButtons();
        buildClock();

        // 2) Glas-Dock
        dockBlock = new FrameLayout(this);
        dockBlock.setClipChildren(false);
        int glassW = dockWidth() + 2 * dp(GLASS_PAD_X);
        glass = new Icons.GlassView(this, dp(28));
        glass.setElevation(dp(10));
        dockBlock.addView(glass, new FrameLayout.LayoutParams(glassW, glassH(), Gravity.CENTER_HORIZONTAL));

        dockRow = new LinearLayout(this);
        dockRow.setOrientation(LinearLayout.HORIZONTAL);
        dockRow.setGravity(Gravity.CENTER_HORIZONTAL | Gravity.TOP);
        dockRow.setClipChildren(false);
        dockRow.setClipToPadding(false);
        dockRow.setTranslationZ(dp(12));   // ueber dem Glas-Schatten
        FrameLayout.LayoutParams drl = new FrameLayout.LayoutParams(-1, glassH(), Gravity.TOP);
        drl.topMargin = dp(GLASS_PAD_TOP);
        dockBlock.addView(dockRow, drl);
        content.addView(dockBlock, new LinearLayout.LayoutParams(-1, glassH()));

        // 3) Alle weiteren Apps
        grid = new GridLayout(this);
        grid.setColumnCount(COLS);
        grid.setClipChildren(false);
        grid.setUseDefaultMargins(false);
        // Gleiche Breite wie das Dock, damit die Spalten genau untereinander stehen
        LinearLayout.LayoutParams gl = new LinearLayout.LayoutParams(
                dockWidth(), ViewGroup.LayoutParams.WRAP_CONTENT);
        gl.gravity = Gravity.CENTER_HORIZONTAL;
        gl.topMargin = dp(GRID_GAP);
        content.addView(grid, gl);

        // Platz am Ende, damit auch die letzte Reihe nach oben scrollen kann
        content.addView(new View(this), new LinearLayout.LayoutParams(-1, (int) (screenH * 0.6f)));

        hint = new TextView(this);
        hint.setText("");   // kein Pfeil mehr - die erste App-Reihe schaut unten heraus
        hint.setTextColor(0x88FFFFFF);
        hint.setTextSize(12);
        hint.setGravity(Gravity.CENTER);
        FrameLayout.LayoutParams hl = new FrameLayout.LayoutParams(-1, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM);
        hl.bottomMargin = dp(8);
        root.addView(hint, hl);

        // Auswahl im Fenster einsperren: Fokus darf nicht auf Kacheln dahinter springen
        root.getViewTreeObserver().addOnGlobalFocusChangeListener((oldF, newF) -> {
            FrameLayout layer = hiddenLayer;
            if (layer == null || newF == null) return;
            View p = newF;
            while (p != null && p != layer) p = p.getParent() instanceof View ? (View) p.getParent() : null;
            if (p == null && oldF != null) oldF.requestFocus();
        });

    }

    // ---- Uhr ------------------------------------------------------------------
    private TextView clockTime, clockDate;
    private final Runnable clockTick = new Runnable() {
        @Override public void run() {
            updateClock();
            long now = System.currentTimeMillis();
            ui.postDelayed(this, 60_000 - (now % 60_000) + 50);   // genau zur naechsten Minute
        }
    };

    private void buildClock() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER_HORIZONTAL);
        clockTime = new TextView(this);
        clockTime.setTextColor(Color.WHITE);
        clockTime.setTextSize(34);
        clockTime.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
        clockTime.setShadowLayer(dp(6), 0, 0, 0x99000000);
        clockTime.setIncludeFontPadding(false);
        clockTime.setSingleLine(true);
        box.addView(clockTime, new LinearLayout.LayoutParams(-2, -2));
        clockDate = new TextView(this);
        clockDate.setTextColor(0xD9FFFFFF);
        clockDate.setTextSize(11);
        clockDate.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        clockDate.setShadowLayer(dp(4), 0, 0, 0x99000000);
        LinearLayout.LayoutParams dl = new LinearLayout.LayoutParams(-2, -2);
        dl.topMargin = dp(2);
        box.addView(clockDate, dl);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        lp.topMargin = dp(24);
        topBar.addView(box, lp);
        updateClock();
    }

    private void updateClock() {
        if (clockTime == null) return;
        java.util.Date d = new java.util.Date();
        java.util.Locale de = java.util.Locale.GERMANY;
        clockTime.setText(new java.text.SimpleDateFormat("HH:mm", de).format(d));
        clockDate.setText(new java.text.SimpleDateFormat("d MMM yyyy", de).format(d));   // z.B. 26 Nov. 2026
        // optisch zentrieren: nach der sichtbaren Schrift, nicht nach dem Textkasten
        // (die duenne Uhr-Schrift hat ungleiche Raender, z.B. bei der "1")
        centerInk(clockTime);
        centerInk(clockDate);
    }

    private static void centerInk(TextView t) {
        String s = String.valueOf(t.getText());
        if (s.isEmpty()) return;
        Rect b = new Rect();
        t.getPaint().getTextBounds(s, 0, s.length(), b);
        float adv = t.getPaint().measureText(s);
        t.setTranslationX(adv / 2f - (b.left + b.right) / 2f);
    }

    private void buildTopButtons() {
        int btn = dp(40);
        homeButton = new Icons.IconButton(this, Icons.HOME);
        searchButton = new Icons.IconButton(this, Icons.SEARCH);
        editButton = new Icons.IconButton(this, Icons.EDIT);
        gearButton = new Icons.IconButton(this, Icons.GEAR);
        homeButton.setId(View.generateViewId());
        searchButton.setId(View.generateViewId());
        editButton.setId(View.generateViewId());
        gearButton.setId(View.generateViewId());

        // links: Haus, Suche  ·  rechts: Wallpaper, Einstellungen (ganz aussen)
        addTopButton(homeButton, "Amazon", Gravity.START, dp(48));
        addTopButton(searchButton, "Suche", Gravity.START, dp(48) + btn + dp(26));
        addTopButton(editButton, "Wallpaper", Gravity.END, dp(48) + btn + dp(26));
        addTopButton(gearButton, "Einstellungen", Gravity.END, dp(48));

        homeButton.setOnClickListener(v -> press(v, this::openAmazonHome));
        searchButton.setOnClickListener(v -> press(v, this::openAppstore));
        editButton.setOnClickListener(v -> press(v, this::openWallpaperEditor));
        gearButton.setOnClickListener(v -> press(v, this::openSettings));
        homeButton.setNextFocusRightId(searchButton.getId());
        searchButton.setNextFocusLeftId(homeButton.getId());
        searchButton.setNextFocusRightId(editButton.getId());
        editButton.setNextFocusLeftId(searchButton.getId());
        editButton.setNextFocusRightId(gearButton.getId());
        gearButton.setNextFocusLeftId(editButton.getId());
        View.OnKeyListener topKeys = (v, k, e) -> {
            if (k == KeyEvent.KEYCODE_MENU) {
                if (e.getAction() == KeyEvent.ACTION_DOWN) showTutorial(0);
                return true;
            }
            if (k == KeyEvent.KEYCODE_DPAD_DOWN) {
                if (e.getAction() == KeyEvent.ACTION_DOWN) focusDock(lastDockFocus);
                return true;
            }
            if (k == KeyEvent.KEYCODE_DPAD_UP) return true;
            if (k == KeyEvent.KEYCODE_DPAD_LEFT && v == homeButton) return true;
            if (k == KeyEvent.KEYCODE_DPAD_RIGHT && v == gearButton) return true;
            return false;
        };
        View.OnFocusChangeListener toTop = (v, f) -> { if (f) scrollPageTo(0); };
        for (View b : new View[]{homeButton, searchButton, editButton, gearButton}) {
            b.setOnKeyListener(topKeys);
            b.setOnFocusChangeListener(toTop);
        }
    }

    /** Button + Beschriftung darunter (Beschriftung erscheint nur bei Fokus, wie bei Amazon). */
    private void addTopButton(Icons.IconButton b, String text, int side, int margin) {
        int btn = dp(40), lw = dp(120);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(btn, btn, Gravity.TOP | side);
        lp.topMargin = dp(30);
        if (side == Gravity.START) lp.leftMargin = margin; else lp.rightMargin = margin;
        topBar.addView(b, lp);

        TextView l = new TextView(this);
        l.setText(text);
        l.setTextColor(Color.WHITE);
        l.setTextSize(12);
        l.setGravity(Gravity.CENTER_HORIZONTAL);
        l.setShadowLayer(dp(3), 0, 0, 0xCC000000);
        l.setAlpha(0f);
        FrameLayout.LayoutParams ll = new FrameLayout.LayoutParams(lw, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP | side);
        ll.topMargin = dp(30) + btn + dp(8);
        int center = margin + btn / 2 - lw / 2;
        if (side == Gravity.START) ll.leftMargin = center; else ll.rightMargin = center;
        topBar.addView(l, ll);
        b.label = l;
    }

    // ---- Scrollen wie Apple TV -------------------------------------------

    /** Wie weit die Seite gescrollt sein muss, damit das Dock oben steht. */
    private int dockAtTopScroll() { return dockTop - dp(34); }

    private void scrollPageTo(int y) {
        int target = Math.max(0, y);
        if (scrollAnim != null) scrollAnim.cancel();
        int from = page.getScrollY();
        if (from == target) return;
        scrollAnim = ValueAnimator.ofInt(from, target);
        scrollAnim.setDuration(Math.min(560, 340 + Math.abs(target - from) / 6));
        scrollAnim.setInterpolator(SMOOTH);
        scrollAnim.addUpdateListener(a -> page.scrollTo(0, (int) a.getAnimatedValue()));
        scrollAnim.start();
    }

    /** Abdunkeln, Kopfleiste ausblenden, Glas neu zeichnen – je nach Scrollposition. */
    private void onPageScrolled() {
        float p = Math.min(1f, page.getScrollY() / (float) Math.max(1, dockAtTopScroll()));
        // kein Abdunkeln mehr beim Herunterscrollen (Wunsch: Hintergrund bleibt hell)
        topBar.setAlpha(1f - p);
        hint.setAlpha(1f - Math.min(1f, p * 3f));
        glass.invalidate();
        for (View v : folderTileViews) v.invalidate();
    }

    private void scrollForGridRow(int row) {
        scrollPageTo(dockAtTopScroll() + Math.max(0, row - 1) * rowPitch());
    }

    // ---- Apps laden ------------------------------------------------------

    private void reloadApps() {
        apps.clear();
        sorted.clear();
        collect(Intent.CATEGORY_LEANBACK_LAUNCHER, false);
        collect(Intent.CATEGORY_LAUNCHER, true);
        sorted.addAll(apps.values());
        Collections.sort(sorted, (a, b) -> a.label.compareToIgnoreCase(b.label));
        // Fire TV meldet im Hintergrund oft App-Aenderungen -> Dock/Raster werden neu gebaut.
        // Die Auswahl darf dabei nicht "ins Leere" fallen (sonst springt die naechste Taste nach oben links).
        View before = getCurrentFocus();
        boolean inGrid = gridHasFocus();
        loadDock();
        renderDock();
        renderGrid();
        if (before != null && !before.isAttachedToWindow() && cardLayer == null && hiddenLayer == null) {
            if (inGrid && !gridTiles.isEmpty()) focusGrid(Math.min(lastGridFocus, gridTiles.size() - 1));
            else focusDock(lastDockFocus);
        }
    }

    private void collect(String category, boolean onlyUserApps) {
        Intent q = new Intent(Intent.ACTION_MAIN).addCategory(category);
        for (ResolveInfo ri : pm.queryIntentActivities(q, 0)) {
            String pkg = ri.activityInfo.packageName;
            if (pkg.equals(getPackageName()) || apps.containsKey(pkg)) continue;
            if (onlyUserApps && (ri.activityInfo.applicationInfo.flags & ApplicationInfo.FLAG_SYSTEM) != 0) continue;
            AppEntry a = new AppEntry();
            a.pkg = pkg;
            a.cn = new ComponentName(pkg, ri.activityInfo.name);
            a.category = category;
            long ver = 0;
            try { ver = pm.getPackageInfo(pkg, 0).lastUpdateTime; } catch (Exception ignored) { }
            String ck = pkg + "/" + ri.activityInfo.name;
            Object[] hit = artCache.get(ck);
            if (hit != null && (Long) hit[0] == ver) {
                a.label = (String) hit[1]; a.banner = (Drawable) hit[2]; a.icon = (Drawable) hit[3];
            } else {
                a.label = String.valueOf(ri.loadLabel(pm));
                a.banner = ri.activityInfo.loadBanner(pm);
                if (a.banner == null) a.banner = ri.activityInfo.applicationInfo.loadBanner(pm);
                if (a.banner == null) a.icon = ri.loadIcon(pm);
                artCache.put(ck, new Object[]{ver, a.label, a.banner, a.icon});
            }
            apps.put(pkg, a);
        }
    }

    private void loadDock() {
        String saved = prefs.getString("dock", null);
        if (saved != null) {
            String[] s = saved.split(",", -1);
            for (int i = 0; i < DOCK_SIZE; i++) dock[i] = i < s.length ? s[i] : "";
        } else {
            // Frische Installation: die ersten 6 Apps wie in der Fire-TV-Reihe (zuletzt benutzt zuerst)
            Arrays.fill(dock, "");
            List<String> first = firstFireTvApps();
            for (int i = 0; i < DOCK_SIZE && i < first.size(); i++) dock[i] = first.get(i);
            saveDock();
        }
    }

    /**
     * Reihenfolge wie in der App-Reihe des Fire TV: zuletzt benutzte Apps zuerst
     * (Nutzungsverlauf, braucht die einmalig per adb erlaubte Nutzungsstatistik).
     * Ohne Verlauf: alphabetisch.
     */
    /** Reihenfolge fuer das Start-Dock, falls das Geraet keinen Nutzungsverlauf hat. */
    private static final String[] POPULAR = {
            "com.amazon.firetv.youtube", "com.google.android.youtube.tv", "com.netflix.ninja",
            "com.amazon.firebat", "com.amazon.avod", "com.disney.disneyplus", "com.spotify.tv.android",
            "tv.twitch.android.viewer", "tv.twitch.android.app", "com.crunchyroll.crunchyroid",
            "com.dazn", "de.prosiebensat1digital.seventv", "de.cbc.vp2gen.rtlplus", "com.zdf.android.mediathek",
            "de.swr.ard.avp.mobile.android.amazon", "de.sky.online", "com.apple.atve.amazon.appletv"
    };

    private List<String> firstFireTvApps() {
        final Map<String, Long> last = new HashMap<>();
        try {
            android.app.usage.UsageStatsManager usm =
                    (android.app.usage.UsageStatsManager) getSystemService(Context.USAGE_STATS_SERVICE);
            long now = System.currentTimeMillis();
            List<android.app.usage.UsageStats> st = usm.queryUsageStats(
                    android.app.usage.UsageStatsManager.INTERVAL_BEST, now - 180L * 24 * 3600 * 1000, now);
            if (st != null) for (android.app.usage.UsageStats u : st) {
                if (u.getTotalTimeInForeground() <= 0) continue;
                Long old = last.get(u.getPackageName());
                if (old == null || u.getLastTimeUsed() > old) last.put(u.getPackageName(), u.getLastTimeUsed());
            }
        } catch (Exception ignored) { }
        List<AppEntry> list = new ArrayList<>(sorted);   // alphabetisch
        // Ohne Nutzungsverlauf (manche Fire-OS-Versionen fuehren keinen): bekannte Streaming-Apps zuerst
        final List<String> popular = Arrays.asList(POPULAR);
        Collections.sort(list, (a, b) -> {
            long la = last.containsKey(a.pkg) ? last.get(a.pkg) : 0L, lb = last.containsKey(b.pkg) ? last.get(b.pkg) : 0L;
            if (la != lb) return Long.compare(lb, la);
            int pa = popular.indexOf(a.pkg), pb = popular.indexOf(b.pkg);
            if (pa < 0) pa = Integer.MAX_VALUE;
            if (pb < 0) pb = Integer.MAX_VALUE;
            return Integer.compare(pa, pb);   // stabil: sonst alphabetisch
        });
        List<String> out = new ArrayList<>();
        for (AppEntry a : list) out.add(a.pkg);
        return out;
    }

    private void saveDock() { prefs.edit().putString("dock", TextUtils.join(",", dock)).apply(); }

    // ---- Kacheln ---------------------------------------------------------

    private Tile makeTile(AppEntry a) {
        final Tile t = new Tile();
        int w = dp(TILE_W), h = dp(TILE_H), gap = dp(RING_GAP);

        t.cell = new LinearLayout(this);
        t.cell.setOrientation(LinearLayout.VERTICAL);
        t.cell.setGravity(Gravity.CENTER_HORIZONTAL);
        t.cell.setClipChildren(false);

        t.holder = new FrameLayout(this);
        t.holder.setFocusable(true);
        t.holder.setClickable(true);
        t.holder.setLongClickable(true);
        t.holder.setClipChildren(false);
        t.holder.setPadding(gap, gap, gap, gap);
        t.ring = new GradientDrawable();
        t.ring.setCornerRadius(dp(RADIUS) + gap);
        t.ring.setStroke(dp(RING_STROKE), RING);
        t.ring.setColor(Color.TRANSPARENT);
        t.ring.setAlpha(0);
        t.holder.setBackground(t.ring);

        FrameLayout tile = new FrameLayout(this);
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(RADIUS));
        bg.setColor(TILE_EMPTY);
        tile.setBackground(bg);
        final int radius = dp(RADIUS);
        tile.setOutlineProvider(new ViewOutlineProvider() {
            @Override public void getOutline(View v, Outline o) {
                o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), radius);
            }
        });
        tile.setClipToOutline(true);
        tile.setElevation(0);   // kein Schatten: der wurde an den Ecken eckig gezeichnet

        if (a == null) {
            TextView plus = new TextView(this);
            plus.setText("+");
            plus.setTextSize(30);
            plus.setTextColor(0x88FFFFFF);
            plus.setGravity(Gravity.CENTER);
            tile.addView(plus, new FrameLayout.LayoutParams(-1, -1));
        } else if (a.banner != null) {
            ImageView iv = new ImageView(this);
            iv.setImageDrawable(a.banner);
            iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
            tile.addView(iv, new FrameLayout.LayoutParams(-1, -1));
        } else {
            ImageView iv = new ImageView(this);
            iv.setImageDrawable(a.icon);
            iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
            int s = Math.min(w, h) / 2;
            tile.addView(iv, new FrameLayout.LayoutParams(s, s, Gravity.CENTER));
        }
        t.holder.addView(tile, new FrameLayout.LayoutParams(w, h));

        t.holder.setContentDescription(a == null ? "Leer" : a.label);
        t.holder.setOnFocusChangeListener((v, f) -> animateFocus(t, tile, f));
        t.cell.addView(t.holder, new LinearLayout.LayoutParams(cellW(), cellH()));
        return t;
    }

    private void animateFocus(Tile t, View tile, boolean f) {
        long d = f ? 240 : 200;
        t.holder.animate().scaleX(f ? 1.10f : 1f).scaleY(f ? 1.10f : 1f)
                .setDuration(d).setInterpolator(SMOOTH).start();
        // (kein Anheben per Schatten mehr - Vergroesserung + Outline reichen)
        if (t.ringAnim != null) t.ringAnim.cancel();
        if (t.pulse == null) {
            t.ringAnim = ValueAnimator.ofInt(t.ring.getAlpha(), f ? 255 : 0);
            t.ringAnim.setDuration(d);
            t.ringAnim.setInterpolator(SMOOTH);
            t.ringAnim.addUpdateListener(an -> t.ring.setAlpha((int) an.getAnimatedValue()));
            t.ringAnim.start();
        }
    }

    private void press(View v, Runnable action) {
        float s = v.getScaleX();
        v.animate().scaleX(s * 0.94f).scaleY(s * 0.94f).setDuration(70).setInterpolator(SOFT_OUT)
                .withEndAction(() -> v.animate().scaleX(s).scaleY(s).setDuration(120).setInterpolator(SMOOTH).start())
                .start();
        // Aktion sofort, nicht erst nach der Animation
        v.postDelayed(action, 90);
    }

    // ---- Dock --------------------------------------------------------------

    private void renderDock() {
        for (Tile t : dockTiles) { if (t.pulse != null) t.pulse.cancel(); }
        dockRow.removeAllViews();
        dockTiles.clear();
        int gap = dp(CELL_GAP);
        for (int i = 0; i < DOCK_SIZE; i++) {
            final int idx = i;
            final AppEntry a = apps.get(dock[i]);
            Tile t = makeTile(a);
            dockTiles.add(t);
            t.holder.setId(View.generateViewId());
            if (i == movingIndex) startPulse(t);

            t.holder.setOnClickListener(v -> {
                if (movingIndex >= 0) { endMove(); return; }
                press(v, () -> { if (a == null) focusGrid(0); else launch(a); });
            });
            t.holder.setOnLongClickListener(v -> { dockOptions(idx); return true; });
            View.OnFocusChangeListener base = t.holder.getOnFocusChangeListener();
            t.holder.setOnFocusChangeListener((v, f) -> {
                base.onFocusChange(v, f);
                if (f) { lastDockFocus = idx; scrollPageTo(0); }
            });
            t.holder.setOnKeyListener((v, k, e) -> onDockKey(idx, k, e));

            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.leftMargin = gap / 2; lp.rightMargin = gap / 2;
            dockRow.addView(t.cell, lp);
        }
    }

    private boolean onDockKey(int idx, int k, KeyEvent e) {
        boolean down = e.getAction() == KeyEvent.ACTION_DOWN;
        if (movingIndex >= 0) {
            if (!down) return true;
            switch (k) {
                case KeyEvent.KEYCODE_DPAD_LEFT:  if (idx > 0) swapDock(idx, idx - 1); return true;
                case KeyEvent.KEYCODE_DPAD_RIGHT: if (idx < DOCK_SIZE - 1) swapDock(idx, idx + 1); return true;
                case KeyEvent.KEYCODE_DPAD_CENTER:
                case KeyEvent.KEYCODE_ENTER:
                case KeyEvent.KEYCODE_BACK:       endMove(); return true;
                default: return true;
            }
        }
        if (k == KeyEvent.KEYCODE_DPAD_DOWN) {
            if (down && gridTiles.isEmpty() && e.getRepeatCount() == HOLD_REPEATS) openHiddenPanel();
            else if (down && e.getRepeatCount() == 0) focusGrid(Math.min(idx, gridTiles.size() - 1));
            return true;
        }
        if (k == KeyEvent.KEYCODE_DPAD_UP) {
            if (down) (idx == 0 ? homeButton : idx <= 2 ? searchButton : idx <= 4 ? editButton : gearButton).requestFocus();
            return true;
        }
        if (k == KeyEvent.KEYCODE_MENU) { if (down) dockOptions(idx); return true; }
        if (k == KeyEvent.KEYCODE_DPAD_LEFT && idx == 0) return true;
        if (k == KeyEvent.KEYCODE_DPAD_RIGHT && idx == DOCK_SIZE - 1) return true;
        return false;
    }

    private void startPulse(Tile t) {
        t.ring.setStroke(dp(RING_STROKE), RING_MOVE);
        t.ring.setAlpha(255);
        t.pulse = ValueAnimator.ofInt(255, 110);
        t.pulse.setDuration(700);
        t.pulse.setRepeatMode(ValueAnimator.REVERSE);
        t.pulse.setRepeatCount(ValueAnimator.INFINITE);
        t.pulse.setInterpolator(SMOOTH);
        t.pulse.addUpdateListener(an -> t.ring.setAlpha((int) an.getAnimatedValue()));
        t.pulse.start();
    }

    private void swapDock(int a, int b) {
        String s = dock[a]; dock[a] = dock[b]; dock[b] = s;
        movingIndex = b;
        saveDock();
        float pitch = cellW() + dp(CELL_GAP);
        renderDock();
        View moved = dockTiles.get(b).cell, other = dockTiles.get(a).cell;
        moved.setTranslationX((a - b) * pitch);
        other.setTranslationX((b - a) * pitch);
        moved.animate().translationX(0).setDuration(260).setInterpolator(SMOOTH).start();
        other.animate().translationX(0).setDuration(260).setInterpolator(SMOOTH).start();
        focusDock(b);
    }

    private void startMove(int idx) {
        movingIndex = idx;
        renderDock();
        focusDock(idx);
        hint.setText("◀ ▶ verschieben  ·  OK zum Ablegen");
        hint.setTextColor(0xDDFFFFFF);
    }

    private void endMove() {
        if (movingIndex < 0) return;
        int at = movingIndex;
        movingIndex = -1;
        renderDock();
        focusDock(at);
        hint.setText("");   // kein Pfeil mehr - die erste App-Reihe schaut unten heraus
        hint.setTextColor(0x88FFFFFF);
    }

    private void focusDock(int i) {
        dockRow.post(() -> { if (i < dockTiles.size()) dockTiles.get(i).holder.requestFocus(); });
        scrollPageTo(0);
    }

    // ---- Raster mit allen weiteren Apps: eigene Reihenfolge + Ordner -------------------

    /** Ein Eintrag in "Alle Apps": entweder eine App oder ein Ordner (Ordner nie in Ordnern). */
    static class GridItem {
        AppEntry app;
        String folderId;
        String token() { return app != null ? "a:" + app.pkg : "f:" + folderId; }
    }

    static class FolderData {
        String name;
        final List<String> apps = new ArrayList<>();
    }

    /** Gespeicherte Reihenfolge ("a:pkg" / "f:id"); leer = alphabetisch. */
    private final List<String> gOrder = new ArrayList<>();
    private final java.util.LinkedHashMap<String, FolderData> gFolders = new java.util.LinkedHashMap<>();
    private boolean gCustom = false;
    private final List<GridItem> gItems = new ArrayList<>();
    private int gridMoving = -1;

    private void loadGridLayout() {
        gOrder.clear();
        gFolders.clear();
        gCustom = false;
        String raw = prefs.getString("grid_v1", null);
        if (raw == null) return;
        try {
            org.json.JSONObject o = new org.json.JSONObject(raw);
            gCustom = o.optBoolean("custom", false);
            org.json.JSONArray ord = o.optJSONArray("order");
            if (ord != null) for (int i = 0; i < ord.length(); i++) gOrder.add(ord.getString(i));
            org.json.JSONObject fs = o.optJSONObject("folders");
            if (fs != null) {
                java.util.Iterator<String> it = fs.keys();
                while (it.hasNext()) {
                    String id = it.next();
                    org.json.JSONObject f = fs.getJSONObject(id);
                    FolderData d = new FolderData();
                    d.name = f.optString("name", "Ordner");
                    org.json.JSONArray a = f.optJSONArray("apps");
                    if (a != null) for (int i = 0; i < a.length(); i++) d.apps.add(a.getString(i));
                    gFolders.put(id, d);
                }
            }
        } catch (Exception ignored) { }
    }

    private void saveGridLayout() {
        try {
            org.json.JSONObject o = new org.json.JSONObject();
            o.put("custom", gCustom);
            org.json.JSONArray ord = new org.json.JSONArray();
            for (String t : gOrder) ord.put(t);
            o.put("order", ord);
            org.json.JSONObject fs = new org.json.JSONObject();
            for (java.util.Map.Entry<String, FolderData> e : gFolders.entrySet()) {
                org.json.JSONObject f = new org.json.JSONObject();
                f.put("name", e.getValue().name);
                org.json.JSONArray a = new org.json.JSONArray();
                for (String p : e.getValue().apps) a.put(p);
                f.put("apps", a);
                fs.put(e.getKey(), f);
            }
            o.put("folders", fs);
            prefs.edit().putString("grid_v1", o.toString()).apply();
        } catch (Exception ignored) { }
    }

    /** Apps, die in "Alle Apps" auftauchen duerfen (nicht ausgeblendet, nicht im Dock). */
    private boolean visibleInGrid(String pkg, Set<String> hidden, List<String> inDock) {
        return apps.containsKey(pkg) && !hidden.contains(pkg) && !inDock.contains(pkg);
    }

    private String folderOf(String pkg) {
        for (java.util.Map.Entry<String, FolderData> e : gFolders.entrySet())
            if (e.getValue().apps.contains(pkg)) return e.getKey();
        return null;
    }

    /** Baut die sichtbare Liste: gespeicherte Reihenfolge, Ordner, neue Apps alphabetisch hinten an. */
    private void computeItems() {
        gItems.clear();
        List<String> inDock = Arrays.asList(dock);
        Set<String> hidden = hiddenSet();
        Set<String> placed = new HashSet<>();
        if (gCustom) {
            for (String t : gOrder) {
                if (t.startsWith("f:")) {
                    String id = t.substring(2);
                    if (!gFolders.containsKey(id) || placed.contains(t)) continue;
                    GridItem g = new GridItem();
                    g.folderId = id;
                    gItems.add(g);
                    placed.add(t);
                } else if (t.startsWith("a:")) {
                    String pkg = t.substring(2);
                    if (!visibleInGrid(pkg, hidden, inDock) || folderOf(pkg) != null || placed.contains(t)) continue;
                    GridItem g = new GridItem();
                    g.app = apps.get(pkg);
                    gItems.add(g);
                    placed.add(t);
                }
            }
        }
        // Ordner, die (noch) nicht in der Reihenfolge stehen, anhaengen
        for (String id : gFolders.keySet()) {
            if (placed.contains("f:" + id)) continue;
            GridItem g = new GridItem();
            g.folderId = id;
            gItems.add(g);
            placed.add("f:" + id);
        }
        // Rest (alles bzw. neu installierte Apps) alphabetisch anhaengen
        for (AppEntry a : sorted) {
            if (placed.contains("a:" + a.pkg) || !visibleInGrid(a.pkg, hidden, inDock) || folderOf(a.pkg) != null) continue;
            GridItem g = new GridItem();
            g.app = a;
            gItems.add(g);
        }
    }

    /** Sichtbare Apps eines Ordners. */
    private List<AppEntry> folderApps(String id) {
        List<AppEntry> out = new ArrayList<>();
        FolderData d = gFolders.get(id);
        if (d == null) return out;
        List<String> inDock = Arrays.asList(dock);
        Set<String> hidden = hiddenSet();
        for (String p : d.apps) if (visibleInGrid(p, hidden, inDock)) out.add(apps.get(p));
        return out;
    }

    /** Aktuelle Anzeige als eigene Reihenfolge speichern. */
    private void commitOrder() {
        gOrder.clear();
        for (GridItem g : gItems) gOrder.add(g.token());
        gCustom = true;
        saveGridLayout();
    }

    private void renderGrid() {
        if (gOrder.isEmpty() && gFolders.isEmpty() && !gCustom) loadGridLayout();
        computeItems();
        folderTileViews.clear();
        grid.removeAllViews();
        gridTiles.clear();
        gridApps.clear();

        int gap = dp(CELL_GAP);
        for (int i = 0; i < gItems.size(); i++) {
            final GridItem item = gItems.get(i);
            final int pos = i, row = i / COLS;
            final Tile t = item.app != null ? makeTile(item.app) : makeFolderTile(item.folderId);
            if (item.app != null) gridApps.add(item.app);
            gridTiles.add(t);
            t.holder.setOnClickListener(v -> {
                if (gridMoving >= 0) { endGridMove(); return; }
                if (item.app != null) press(v, () -> launch(item.app));
                else press(v, () -> openFolder(item.folderId));
            });
            t.holder.setOnLongClickListener(v -> { itemOptions(pos); return true; });
            View.OnFocusChangeListener base = t.holder.getOnFocusChangeListener();
            t.holder.setOnFocusChangeListener((v, f) -> {
                base.onFocusChange(v, f);
                if (f) { scrollForGridRow(row); lastGridFocus = pos; }
            });
            t.holder.setOnKeyListener((v, k, e) -> {
                boolean down = e.getAction() == KeyEvent.ACTION_DOWN;
                if (gridMoving >= 0) return onGridMoveKey(pos, k, down);
                if (k == KeyEvent.KEYCODE_DPAD_UP && row == 0) {
                    if (down) focusDock(Math.min(pos % COLS, DOCK_SIZE - 1));
                    return true;
                }
                if (k == KeyEvent.KEYCODE_DPAD_UP && down) { focusGrid(pos - COLS); return true; }
                if (k == KeyEvent.KEYCODE_DPAD_DOWN) {
                    boolean lastRow = row == (gridTiles.size() - 1) / COLS;
                    if (lastRow) {
                        // Ganz unten: "runter gedrueckt halten" oeffnet die ausgeblendeten Apps
                        if (down && e.getRepeatCount() == HOLD_REPEATS) openHiddenPanel();
                    } else if (down && e.getRepeatCount() == 0) {
                        if (pos + COLS < gridTiles.size()) focusGrid(pos + COLS);
                        else focusGrid(gridTiles.size() - 1);
                    }
                    return true;
                }
                if (k == KeyEvent.KEYCODE_DPAD_LEFT && pos % COLS == 0) return true;
                if (k == KeyEvent.KEYCODE_DPAD_RIGHT && (pos % COLS == COLS - 1 || pos == gridTiles.size() - 1)) return true;
                if (k == KeyEvent.KEYCODE_MENU) { if (down) itemOptions(pos); return true; }
                if (k == KeyEvent.KEYCODE_BACK) { if (down) focusDock(lastDockFocus); return true; }
                return false;
            });
            GridLayout.LayoutParams lp = new GridLayout.LayoutParams();
            lp.setMargins(gap / 2, 0, gap / 2, dp(ROW_GAP));
            t.cell.setLayoutParams(lp);
            grid.addView(t.cell);
            if (pos == gridMoving) startPulse(t);
        }
    }

    // ---- Verschieben in "Alle Apps" -------------------------------------------------

    private void startGridMove(int pos) {
        gridMoving = pos;
        renderGrid();
        focusGrid(pos);
        hint.setText("◀ ▶ ▲ ▼ verschieben  ·  OK zum Ablegen");
        hint.setTextColor(0xDDFFFFFF);
    }

    private void endGridMove() {
        if (gridMoving < 0) return;
        int at = gridMoving;
        gridMoving = -1;
        renderGrid();
        focusGrid(at);
        hint.setText("");
    }

    private boolean onGridMoveKey(int pos, int k, boolean down) {
        if (!down) return true;
        int target = pos;
        switch (k) {
            case KeyEvent.KEYCODE_DPAD_LEFT: target = pos - 1; break;
            case KeyEvent.KEYCODE_DPAD_RIGHT: target = pos + 1; break;
            case KeyEvent.KEYCODE_DPAD_UP: target = pos - COLS; break;
            case KeyEvent.KEYCODE_DPAD_DOWN: target = pos + COLS; break;
            case KeyEvent.KEYCODE_DPAD_CENTER:
            case KeyEvent.KEYCODE_ENTER:
            case KeyEvent.KEYCODE_BACK:
                endGridMove();
                return true;
            default: return true;
        }
        target = Math.max(0, Math.min(gItems.size() - 1, target));
        if (target == pos) return true;
        GridItem it = gItems.remove(pos);
        gItems.add(target, it);
        commitOrder();
        gridMoving = target;
        renderGrid();
        focusGrid(target);
        return true;
    }

    // ---- Optionen fuer Apps und Ordner ------------------------------------------------

    private void itemOptions(int pos) {
        if (pos < 0 || pos >= gItems.size()) return;
        GridItem it = gItems.get(pos);
        if (it.app != null) gridOptions(it.app, pos);
        else folderOptions(it.folderId, pos);
    }

    private void gridOptions(AppEntry a, int pos) {
        dialog(a.label, new String[]{"Verschieben", "In Ordner legen", "Zum Dock hinzufügen", "Ausblenden", "Alle Apps A–Z sortieren", "!Deinstallieren"},
                new boolean[]{true, true, true, true, true, canUninstall(a)}, w -> {
            if (w == 5) { confirmUninstall(a); return; }
            if (w == 4) {
                gCustom = false;
                gOrder.clear();
                saveGridLayout();
                renderGrid();
                focusGrid(0);
                Toast.makeText(this, "Alphabetisch sortiert", Toast.LENGTH_SHORT).show();
                return;
            }
            if (w == 0) { startGridMove(pos); return; }
            if (w == 1) { pickFolderFor(a, pos); return; }
            if (w == 3) { hideApp(a); return; }
            int free = Arrays.asList(dock).indexOf("");
            if (free >= 0) { placeInDock(free, a); return; }
            String[] slots = new String[DOCK_SIZE];
            for (int i = 0; i < DOCK_SIZE; i++) {
                AppEntry o = apps.get(dock[i]);
                slots[i] = "Platz " + (i + 1) + " ersetzen  (" + (o == null ? "leer" : o.label) + ")";
            }
            dialog("Welchen Platz?", slots, s -> placeInDock(s, a));
        });
    }

    /** App in einen bestehenden oder neuen Ordner legen. */
    private void pickFolderFor(AppEntry a, int pos) {
        List<String> ids = new ArrayList<>(gFolders.keySet());
        String[] names = new String[ids.size() + 1];
        for (int i = 0; i < ids.size(); i++) names[i] = gFolders.get(ids.get(i)).name;
        names[ids.size()] = "+  Neuer Ordner";
        dialog("In Ordner legen", names, w -> {
            if (w == ids.size()) {
                {   String name = nextFolderName();   // "Ordner 1", "Ordner 2", ... (kleinste freie Zahl)
                    String id = String.valueOf(System.currentTimeMillis());
                    FolderData d = new FolderData();
                    d.name = name;
                    d.apps.add(a.pkg);
                    gFolders.put(id, d);
                    // Ordner nimmt den Platz der App ein
                    GridItem f = new GridItem();
                    f.folderId = id;
                    gItems.set(pos, f);
                    commitOrder();
                    renderGrid();
                    focusGrid(pos);
                }
            } else {
                for (FolderData d : gFolders.values()) d.apps.remove(a.pkg);
                gFolders.get(ids.get(w)).apps.add(a.pkg);
                gItems.remove(pos);
                commitOrder();
                renderGrid();
                focusGrid(Math.min(pos, gridTiles.size() - 1));
                Toast.makeText(this, a.label + " → " + gFolders.get(ids.get(w)).name, Toast.LENGTH_SHORT).show();
            }
        });
    }

    private void folderOptions(String id, int pos) {
        FolderData d = gFolders.get(id);
        if (d == null) return;
        dialog(d.name, new String[]{"Öffnen", "Verschieben", "Umbenennen", "Ordner auflösen"}, w -> {
            if (w == 0) openFolder(id);
            else if (w == 1) startGridMove(pos);
            else if (w == 2) askName("Ordner umbenennen", d.name, name -> {
                d.name = name;
                saveGridLayout();
                renderGrid();
                focusGrid(pos);
            });
            else {
                // Apps kommen an die Stelle des Ordners zurueck
                List<GridItem> back = new ArrayList<>();
                for (AppEntry a : folderApps(id)) { GridItem g = new GridItem(); g.app = a; back.add(g); }
                gFolders.remove(id);
                gItems.remove(pos);
                gItems.addAll(Math.min(pos, gItems.size()), back);
                commitOrder();
                renderGrid();
                focusGrid(pos);
            }
        });
    }

    /** Kleinste freie Nummer: Ordner 1, Ordner 2, ... */
    private String nextFolderName() {
        Set<String> used = new HashSet<>();
        for (FolderData d : gFolders.values()) used.add(d.name);
        int n = 1;
        while (used.contains("Ordner " + n)) n++;
        return "Ordner " + n;
    }

    interface NameCallback { void done(String name); }

    /** Namen eingeben (Bildschirmtastatur der Fire-TV-Fernbedienung). */
    private void askName(String title, String preset, NameCallback cb) {
        final android.widget.EditText in = new android.widget.EditText(this);
        in.setText(preset);
        in.setSelectAllOnFocus(true);
        in.setSingleLine(true);
        in.setTextColor(Color.WHITE);
        FrameLayout box = new FrameLayout(this);
        box.setPadding(dp(20), dp(8), dp(20), 0);
        box.addView(in);
        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle(title)
                .setView(box)
                .setPositiveButton("OK", (dlg, w) -> {
                    String n = in.getText().toString().trim();
                    cb.done(n.isEmpty() ? preset : n);
                })
                .setNegativeButton("Abbrechen", null)
                .show();
    }

    /** Ordner-Kachel: Milchglas, kein Name, Mini-Raster mit 3 Apps pro Reihe (geschrumpfter Ordner). */
    private final List<View> folderTileViews = new ArrayList<>();

    private Tile makeFolderTile(String id) {
        Tile t = makeTile(null);
        FrameLayout tile = (FrameLayout) t.holder.getChildAt(0);
        tile.removeAllViews();
        tile.setBackground(new Icons.Glass.Frosted(tile, dp(RADIUS)));
        folderTileViews.add(tile);

        List<AppEntry> list = folderApps(id);
        GridLayout mini = new GridLayout(this);
        mini.setColumnCount(3);
        // Kachel 120 x 68 dp: immer ein 3x3-Feld wie im offenen Ordner, freie Plaetze als leere Glas-Felder
        int mw = dp(34), mh = dp(18), m = dp(1);
        for (int i = 0; i < 9; i++) {
            if (i >= list.size()) {
                View slot = new View(this);   // unsichtbarer Platzhalter
                GridLayout.LayoutParams sl = new GridLayout.LayoutParams();
                sl.width = mw; sl.height = mh;
                sl.setMargins(m, m, m, m);
                mini.addView(slot, sl);
                continue;
            }
            AppEntry a = list.get(i);
            ImageView iv = new ImageView(this);
            iv.setImageDrawable(a.banner != null ? a.banner : a.icon);
            iv.setScaleType(a.banner != null ? ImageView.ScaleType.CENTER_CROP : ImageView.ScaleType.FIT_CENTER);
            iv.setClipToOutline(true);
            final int r = dp(3);
            iv.setOutlineProvider(new ViewOutlineProvider() {
                @Override public void getOutline(View v, Outline o) { o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), r); }
            });
            GridLayout.LayoutParams lp = new GridLayout.LayoutParams();
            lp.width = mw; lp.height = mh;
            lp.setMargins(m, m, m, m);
            mini.addView(iv, lp);
        }
        tile.addView(mini, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));
        FolderData d = gFolders.get(id);
        t.holder.setContentDescription("Ordner " + (d == null ? "" : d.name));
        return t;
    }

    /**
     * Ordner oeffnen: die Kachel waechst aus ihrer Position in die Bildschirmmitte
     * (3 Apps pro Reihe), der Name steht ueber dem Ordner.
     */
    private void openFolder(String id) {
        if (hiddenLayer != null) return;
        FolderData d = gFolders.get(id);
        if (d == null) return;
        List<AppEntry> list = folderApps(id);
        View from = getCurrentFocus();

        restoreFocus = from;
        hiddenLayer = new FrameLayout(this);
        hiddenLayer.setClickable(true);
        hiddenLayer.setClipChildren(false);

        LinearLayout column = new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);
        column.setGravity(Gravity.CENTER_HORIZONTAL);
        column.setClipChildren(false);

        TextView title = new TextView(this);
        title.setText(d.name);
        title.setFocusable(true);
        title.setClickable(true);
        title.setPadding(dp(22), dp(6), dp(22), dp(6));
        final Icons.Glass.Bg tbg = new Icons.Glass.Bg(title, dp(14));
        tbg.onPanel = true;
        tbg.focus = 0f;
        title.setBackground(null);
        title.setOnFocusChangeListener((v, f) -> {
            title.setBackground(f ? tbg : null);
            tbg.focus = f ? 1f : 0f;
            title.setTextColor(f ? 0xFF1C1C1E : Color.WHITE);
            title.setShadowLayer(f ? 0f : dp(6), 0, 0, 0xCC000000);
        });
        title.setOnClickListener(v -> askName("Ordner umbenennen", d.name, n -> {
            d.name = n;
            saveGridLayout();
            title.setText(n);
        }));
        title.setTextColor(Color.WHITE);
        title.setTextSize(26);
        title.setGravity(Gravity.CENTER);
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        title.setShadowLayer(dp(6), 0, 0, 0xCC000000);
        title.setPadding(0, 0, 0, dp(14));
        LinearLayout.LayoutParams ttl = new LinearLayout.LayoutParams(-2, -2);
        ttl.bottomMargin = dp(10);
        column.addView(title, ttl);

        FrameLayout card = new FrameLayout(this);
        card.setClipChildren(false);
        card.setClipToPadding(false);
        card.setPadding(dp(26), dp(22), dp(26), dp(22));
        card.setBackground(new Icons.Glass.Frosted(card, dp(30)));
        column.addView(card, new LinearLayout.LayoutParams(-2, -2));

        GridLayout g = new GridLayout(this);
        g.setColumnCount(3);
        g.setClipChildren(false);
        // immer Platz fuer 3 Apps pro Reihe
        g.setMinimumWidth(3 * (cellW() + dp(20)));
        g.setMinimumHeight(3 * (cellH() + dp(16)));
        card.addView(g, new FrameLayout.LayoutParams(-2, -2));

        if (list.isEmpty()) {
            TextView empty = new TextView(this);
            empty.setText("Dieser Ordner ist leer.");
            empty.setTextColor(0xCCFFFFFF);
            empty.setTextSize(15);
            empty.setFocusable(true);
            empty.setPadding(dp(40), dp(24), dp(40), dp(24));
            g.addView(empty);
        }
        for (AppEntry a : list) {
            Tile t = makeTile(a);
            t.holder.setOnClickListener(v -> { closeHiddenPanel(false); press(v, () -> launch(a)); });
            Runnable opts = () -> dialog(a.label, new String[]{"Aus Ordner entfernen", "!Deinstallieren"},
                    new boolean[]{true, canUninstall(a)}, w -> {
                if (w == 1) { confirmUninstall(a); return; }
                d.apps.remove(a.pkg);
                int at = -1;
                for (int i = 0; i < gItems.size(); i++) if (id.equals(gItems.get(i).folderId)) at = i;
                GridItem gi = new GridItem();
                gi.app = a;
                gItems.add(at < 0 ? gItems.size() : at + 1, gi);
                commitOrder();
                closeHiddenPanel(false);
                renderGrid();
                openFolder(id);
            });
            t.holder.setOnLongClickListener(v -> { opts.run(); return true; });
            t.holder.setOnKeyListener((v, k, e) -> {
                if (k == KeyEvent.KEYCODE_MENU) { if (e.getAction() == KeyEvent.ACTION_DOWN) opts.run(); return true; }
                return false;
            });
            GridLayout.LayoutParams lp = new GridLayout.LayoutParams();
            lp.setMargins(dp(10), dp(8), dp(10), dp(8));
            t.cell.setLayoutParams(lp);
            g.addView(t.cell);
        }

        hiddenLayer.addView(column, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));
        root.addView(hiddenLayer, new FrameLayout.LayoutParams(-1, -1));
        page.setDescendantFocusability(ViewGroup.FOCUS_BLOCK_DESCENDANTS);   // Auswahl bleibt im Fenster
        // leichte Abdunklung dahinter, damit der offene Ordner lesbar ist
        blurBackdrop(hiddenLayer);

        // Zoom: die Ordner-Kachel verwandelt sich in den offenen Ordner (Breite und Hoehe getrennt,
        // damit das Glas genau aus dem Kachel-Rechteck waechst), danach blenden die Apps nacheinander ein.
        column.setAlpha(0f);
        column.post(() -> {
            float sx = 0.3f, sy = 0.3f, tx = 0, ty = 0;
            View tileView = from instanceof ViewGroup && ((ViewGroup) from).getChildCount() > 0 ? ((ViewGroup) from).getChildAt(0) : from;
            if (tileView != null && tileView.isAttachedToWindow()) {
                int[] a = new int[2], b = new int[2];
                tileView.getLocationOnScreen(a);
                card.getLocationOnScreen(b);
                sx = Math.max(0.08f, tileView.getWidth() / (float) Math.max(1, card.getWidth()));
                sy = Math.max(0.08f, tileView.getHeight() / (float) Math.max(1, card.getHeight()));
                float fcx = a[0] + tileView.getWidth() / 2f, fcy = a[1] + tileView.getHeight() / 2f;
                float ccx = b[0] + card.getWidth() / 2f, ccy = b[1] + card.getHeight() / 2f;
                tx = fcx - ccx; ty = fcy - ccy;
            }
            column.setPivotX(card.getLeft() + card.getWidth() / 2f);
            column.setPivotY(card.getTop() + card.getHeight() / 2f);
            column.setScaleX(sx); column.setScaleY(sy);
            column.setTranslationX(tx); column.setTranslationY(ty);
            column.setAlpha(1f);
            title.setAlpha(0f);
            title.setTranslationY(dp(14));
            // die echte Kachel verschwindet, solange der Ordner offen ist (sonst doppelt zu sehen)
            if (tileView != null) { tileView.setAlpha(0f); hiddenFolderTile = tileView; }
            column.animate().scaleX(1f).scaleY(1f).translationX(0).translationY(0)
                    .setDuration(460).setInterpolator(FOLDER_EASE)
                    .setUpdateListener(an -> card.invalidate())
                    .withEndAction(() -> card.invalidate()).start();
            title.animate().alpha(1f).translationY(0).setStartDelay(260).setDuration(260).setInterpolator(SMOOTH).start();
            if (g.getChildCount() > 0) {
                View first = g.getChildAt(0);
                if (first instanceof ViewGroup) ((ViewGroup) first).getChildAt(0).requestFocus();
                else first.requestFocus();
            }
        });
        folderFrom = from;
    }

    private View folderFrom;
    /** Ordner-Kachel, die waehrend des offenen Ordners unsichtbar ist */
    private View hiddenFolderTile;

    private void showFolderTileAgain() {
        if (hiddenFolderTile != null) { hiddenFolderTile.setAlpha(1f); hiddenFolderTile = null; }
    }

    /** Wiederholungen der gehaltenen Taste, bis das Fenster aufgeht (etwa 0,5 s). */
    static final int HOLD_REPEATS = 6;

    // ---- Ausgeblendete Apps -----------------------------------------------------

    private Set<String> hiddenSet() {
        String s = prefs.getString("hidden", "");
        Set<String> out = new HashSet<>();
        for (String p : s.split(",")) if (!p.isEmpty()) out.add(p);
        return out;
    }

    private void setHidden(String pkg, boolean hide) {
        Set<String> h = hiddenSet();
        if (hide) h.add(pkg); else h.remove(pkg);
        prefs.edit().putString("hidden", TextUtils.join(",", h)).apply();
    }

    /** App ausblenden: verschwindet aus Dock und "Alle Apps". */
    private void hideApp(AppEntry a) {
        setHidden(a.pkg, true);
        for (int i = 0; i < DOCK_SIZE; i++) if (a.pkg.equals(dock[i])) dock[i] = "";
        saveDock();
        renderDock();
        renderGrid();
        Toast.makeText(this, a.label + " ist ausgeblendet", Toast.LENGTH_SHORT).show();
        if (gridTiles.isEmpty()) focusDock(lastDockFocus); else focusGrid(0);
    }

    private FrameLayout hiddenLayer;

    /**
     * Versteckte Apps - sieht aus wie ein offener Ordner: Ueberschrift oben ausserhalb,
     * Glas-Feld 3x3 in der Mitte, "Anzeigen" unten ausserhalb. Hintergrund bleibt unveraendert.
     */
    void openHiddenPanel() {
        if (hiddenLayer != null) return;
        List<AppEntry> list = new ArrayList<>();
        Set<String> hidden = hiddenSet();
        for (AppEntry a : sorted) if (hidden.contains(a.pkg)) list.add(a);
        if (list.isEmpty()) {
            Toast.makeText(this, "Keine ausgeblendeten Apps", Toast.LENGTH_SHORT).show();
            return;
        }
        final Set<String> picked = new HashSet<>();
        folderFrom = null;
        restoreFocus = getCurrentFocus();

        hiddenLayer = new FrameLayout(this);
        hiddenLayer.setClickable(true);
        hiddenLayer.setClipChildren(false);

        LinearLayout column = new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);
        column.setGravity(Gravity.CENTER_HORIZONTAL);
        column.setClipChildren(false);

        TextView title = new TextView(this);
        title.setText("Ausgeblendete Apps");
        title.setTextColor(Color.WHITE);
        title.setTextSize(26);
        title.setGravity(Gravity.CENTER);
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        title.setShadowLayer(dp(6), 0, 0, 0xCC000000);
        title.setPadding(0, 0, 0, dp(14));
        LinearLayout.LayoutParams ttl = new LinearLayout.LayoutParams(-2, -2);
        ttl.bottomMargin = dp(10);
        column.addView(title, ttl);

        FrameLayout card = new FrameLayout(this);
        card.setClipChildren(false);
        card.setClipToPadding(false);
        card.setPadding(dp(26), dp(22), dp(26), dp(22));
        card.setBackground(new Icons.Glass.Frosted(card, dp(30)));
        column.addView(card, new LinearLayout.LayoutParams(-2, -2));

        GridLayout g = new GridLayout(this);
        g.setColumnCount(3);
        g.setClipChildren(false);
        g.setMinimumWidth(3 * (cellW() + dp(20)));
        g.setMinimumHeight(3 * (cellH() + dp(16)));
        card.addView(g, new FrameLayout.LayoutParams(-2, -2));

        final TextView show = new TextView(this);
        show.setText("Anzeigen");
        show.setTextSize(16);
        show.setGravity(Gravity.CENTER);
        show.setFocusable(true);
        show.setClickable(true);
        show.setPadding(dp(48), dp(12), dp(48), dp(12));
        final Icons.Glass.Bg sb = new Icons.Glass.Bg(show, dp(14));
        show.setBackground(sb);
        show.setTextColor(0x99FFFFFF);
        show.setShadowLayer(dp(3), 0, 0, 0x99000000);
        show.setOnFocusChangeListener((v, f) -> {
            sb.focus = f ? 1f : 0f;
            sb.invalidateSelf();
            show.setTextColor(f ? 0xFF1C1C1E : picked.isEmpty() ? 0x99FFFFFF : 0xFFFFFFFF);
            v.animate().scaleX(f ? 1.06f : 1f).scaleY(f ? 1.06f : 1f).setDuration(180).setInterpolator(SMOOTH).start();
        });
        show.setOnClickListener(v -> {
            if (picked.isEmpty()) {
                Toast.makeText(this, "Erst Apps auswählen", Toast.LENGTH_SHORT).show();
                return;
            }
            for (String p : picked) setHidden(p, false);
            renderGrid();
            int n = picked.size();
            Toast.makeText(this, n + (n == 1 ? " App ist" : " Apps sind") + " wieder sichtbar", Toast.LENGTH_SHORT).show();
            closeHiddenPanel(true);
        });
        LinearLayout.LayoutParams sl = new LinearLayout.LayoutParams(-2, -2);
        sl.topMargin = dp(18);
        column.addView(show, sl);

        for (AppEntry a : list) {
            Tile t = makeTile(a);
            final FrameLayout tile = (FrameLayout) t.holder.getChildAt(0);
            final WallpaperActivity.CheckBadge check = new WallpaperActivity.CheckBadge(this);
            check.setAlpha(0f);
            FrameLayout.LayoutParams cl = new FrameLayout.LayoutParams(dp(22), dp(22), Gravity.TOP | Gravity.END);
            cl.topMargin = dp(6);
            cl.rightMargin = dp(6);
            tile.addView(check, cl);
            tile.setAlpha(0.55f);   // nicht ausgewaehlt = gedimmt
            t.holder.setOnClickListener(v -> {
                boolean on = !picked.contains(a.pkg);
                if (on) picked.add(a.pkg); else picked.remove(a.pkg);
                check.animate().alpha(on ? 1f : 0f).setDuration(160).start();
                tile.animate().alpha(on ? 1f : 0.55f).setDuration(160).start();
                show.setTextColor(show.isFocused() ? 0xFF1C1C1E : picked.isEmpty() ? 0x99FFFFFF : 0xFFFFFFFF);
            });
            GridLayout.LayoutParams lp = new GridLayout.LayoutParams();
            lp.setMargins(dp(10), dp(8), dp(10), dp(8));
            t.cell.setLayoutParams(lp);
            g.addView(t.cell);
        }

        hiddenLayer.addView(column, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));
        root.addView(hiddenLayer, new FrameLayout.LayoutParams(-1, -1));
        page.setDescendantFocusability(ViewGroup.FOCUS_BLOCK_DESCENDANTS);   // Auswahl bleibt im Fenster
        // ploppt in der Mitte auf
        column.setScaleX(0.85f); column.setScaleY(0.85f); column.setAlpha(0f);
        column.animate().withLayer().scaleX(1f).scaleY(1f).alpha(1f).setDuration(300).setInterpolator(SMOOTH)
                .setUpdateListener(an -> card.invalidate()).start();
        g.post(() -> { if (g.getChildCount() > 0) ((ViewGroup) g.getChildAt(0)).getChildAt(0).requestFocus(); });
    }

    /**
     * Hintergrund hinter einem offenen Ordner: Momentaufnahme des Bildschirms (Wallpaper + Apps),
     * genauso weich verschwommen wie das Ordner-Glas - Helligkeit bleibt unveraendert.
     */
    private void blurBackdrop(FrameLayout layer) {
        try {
            int w = Math.max(8, root.getWidth() / 8), h = Math.max(8, root.getHeight() / 8);
            Bitmap b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            android.graphics.Canvas c = new android.graphics.Canvas(b);
            if (wallpaper.isAnimated()) {
                wallpaper.snapshot(b);
            } else {
                c.save();
                c.scale(w / (float) root.getWidth(), h / (float) root.getHeight());
                wallpaper.draw(c);
                c.restore();
            }
            c.save();
            c.scale(w / (float) root.getWidth(), h / (float) root.getHeight());
            c.translate(0, -page.getScrollY());   // aktuelle Scroll-Position
            page.draw(c);
            c.restore();
            Blur.apply(b, 6f);
            Blur.apply(b, 6f);
            android.graphics.drawable.BitmapDrawable bd = new android.graphics.drawable.BitmapDrawable(getResources(), b);
            bd.setFilterBitmap(true);
            bd.setAlpha(0);
            layer.setBackground(bd);
            ValueAnimator fa = ValueAnimator.ofInt(0, 255);
            fa.setDuration(300);
            fa.addUpdateListener(an -> bd.setAlpha((int) an.getAnimatedValue()));
            fa.start();
        } catch (Throwable ignored) { }
    }

    private void closeHiddenPanel(boolean animate) {
        if (hiddenLayer == null) return;
        final FrameLayout layer = hiddenLayer;
        hiddenLayer = null;
        page.setDescendantFocusability(ViewGroup.FOCUS_AFTER_DESCENDANTS);
        View card = layer.getChildAt(0);
        if (animate && layer.getBackground() instanceof android.graphics.drawable.BitmapDrawable) {
            final android.graphics.drawable.Drawable bg = layer.getBackground();
            ValueAnimator fo = ValueAnimator.ofInt(255, 0);
            fo.setDuration(280);
            fo.addUpdateListener(an -> bg.setAlpha((int) an.getAnimatedValue()));
            fo.start();
        }
        View back = folderFrom;
        folderFrom = null;
        if (animate && back != null && back.isAttachedToWindow() && card instanceof LinearLayout) {
            // Ordner schrumpft zurueck in seine Kachel (Gegenstueck zum Oeffnen)
            View tileView = back instanceof ViewGroup && ((ViewGroup) back).getChildCount() > 0 ? ((ViewGroup) back).getChildAt(0) : back;
            int[] a = new int[2], b = new int[2];
            tileView.getLocationOnScreen(a);
            final View inner = ((LinearLayout) card).getChildAt(1);
            inner.getLocationOnScreen(b);
            float sx = Math.max(0.08f, tileView.getWidth() / (float) Math.max(1, inner.getWidth()));
            float sy = Math.max(0.08f, tileView.getHeight() / (float) Math.max(1, inner.getHeight()));
            float tx = a[0] + tileView.getWidth() / 2f - (b[0] + inner.getWidth() / 2f);
            float ty = a[1] + tileView.getHeight() / 2f - (b[1] + inner.getHeight() / 2f);
            ((LinearLayout) card).getChildAt(0).animate().alpha(0f).setDuration(120).start();
            card.setPivotX(inner.getLeft() + inner.getWidth() / 2f);
            card.setPivotY(inner.getTop() + inner.getHeight() / 2f);
            card.animate().scaleX(sx).scaleY(sy).translationX(tx).translationY(ty)
                    .setDuration(340).setInterpolator(FOLDER_EASE)
                    .setUpdateListener(an -> inner.invalidate())
                    .withEndAction(() -> { showFolderTileAgain(); root.removeView(layer); }).start();
        } else if (animate) {
            showFolderTileAgain();
            card.animate().translationY(screenH).setDuration(320).setInterpolator(SOFT_OUT)
                    .withEndAction(() -> root.removeView(layer)).start();
        } else {
            showFolderTileAgain();
            root.removeView(layer);
        }
        // Auswahl dorthin zurueck, wo sie vor dem Oeffnen war
        final View prev = restoreFocus;
        restoreFocus = null;
        if (prev != null && prev.isAttachedToWindow() && prev.isFocusable()) { prev.requestFocus(); return; }
        if (gridHasFocus()) return;
        if (!gridTiles.isEmpty()) focusGrid(Math.min(lastGridFocus, gridTiles.size() - 1)); else focusDock(lastDockFocus);
    }

    /** Was vor dem Oeffnen eines Fensters (Ordner, ausgeblendete Apps) ausgewaehlt war. */
    private View restoreFocus;

    private void focusGrid(int i) {
        if (gridTiles.isEmpty() || i < 0) return;
        final int idx = Math.min(i, gridTiles.size() - 1);
        grid.post(() -> gridTiles.get(idx).holder.requestFocus());
    }

    private boolean gridHasFocus() {
        View f = getCurrentFocus();
        for (Tile t : gridTiles) if (t.holder == f) return true;
        return false;
    }

    // ---- Menue ---------------------------------------------------------------

    @Override
    public void onBackPressed() {
        if (cardLayer != null) {
            if (tutorialShowing) tutorialDone(); else closeCard(true);   // Zurueck in der Tour = ueberspringen
            return;
        }
        if (hiddenLayer != null) { closeHiddenPanel(true); return; }
        if (gridMoving >= 0) { endGridMove(); return; }
        if (movingIndex >= 0) { endMove(); return; }
        if (page.getScrollY() > 0 || gridHasFocus()) { focusDock(lastDockFocus); }
    }

    // ---- Dialoge -----------------------------------------------------------

    private void dockOptions(int idx) {
        AppEntry a = apps.get(dock[idx]);
        if (a == null) { focusGrid(0); return; }
        String[] items = {"Verschieben", "Aus dem Dock entfernen", "Ausblenden", "!Deinstallieren"};
        dialog(a.label, items, new boolean[]{true, true, true, canUninstall(a)}, w -> {
            if (w == 0) startMove(idx);
            else if (w == 1) { dock[idx] = ""; saveDock(); renderDock(); renderGrid(); focusDock(idx); }
            else if (w == 2) hideApp(a);
            else confirmUninstall(a);
        });
    }

    private void placeInDock(int slot, AppEntry a) {
        dock[slot] = a.pkg;
        saveDock();
        renderDock();
        renderGrid();
        lastDockFocus = slot;
        focusDock(slot);
        Toast.makeText(this, a.label + " ist jetzt im Dock", Toast.LENGTH_SHORT).show();
    }

    interface Choice { void pick(int which); }

    private void dialog(String title, String[] items, Choice c) {
        boolean[] on = new boolean[items.length];
        Arrays.fill(on, true);
        dialog(title, items, on, c);
    }

    // ---- Glas-Fenster (wie beim langen Druecken auf ein Wallpaper) ----------------------
    private FrameLayout cardLayer;
    private View focusBeforeCard;

    /** Fenster in der Bildschirmmitte. "!" vor einem Eintrag = rote Schrift (z.B. Deinstallieren). */
    private void dialog(String title, String[] items, boolean[] enabled, Choice c) {
        LinearLayout card = cardShell(title);
        List<TextView> live = new ArrayList<>();
        for (int i = 0; i < items.length; i++) {
            final int idx = i;
            TextView b = cardButton(items[i], enabled[i]);
            b.setOnClickListener(v -> { closeCard(true); c.pick(idx); });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(360), -2);
            lp.topMargin = dp(i == 0 ? 0 : 10);
            card.addView(b, lp);
            if (b.isFocusable()) live.add(b);
        }
        for (int i = 0; i < live.size(); i++) {
            TextView b = live.get(i);
            b.setNextFocusUpId(live.get(Math.max(0, i - 1)).getId());
            b.setNextFocusDownId(live.get(Math.min(live.size() - 1, i + 1)).getId());
            b.setNextFocusLeftId(b.getId());
            b.setNextFocusRightId(b.getId());
        }
        showCard(card, live.isEmpty() ? null : live.get(0));
    }

    /** Sicherheitsabfrage: links "Ja" (rot), rechts "Nein" (vorausgewaehlt). */
    private void confirm(String question, Runnable yes) {
        LinearLayout card = cardShell(question);
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setClipChildren(false);
        TextView ja = cardButton("!Ja", true), nein = cardButton("Nein", true);
        ja.setOnClickListener(v -> { closeCard(true); yes.run(); });
        nein.setOnClickListener(v -> closeCard(true));
        LinearLayout.LayoutParams l1 = new LinearLayout.LayoutParams(dp(170), -2);
        LinearLayout.LayoutParams l2 = new LinearLayout.LayoutParams(dp(170), -2);
        l2.leftMargin = dp(20);
        row.addView(ja, l1);
        row.addView(nein, l2);
        ja.setNextFocusRightId(nein.getId()); ja.setNextFocusLeftId(ja.getId());
        nein.setNextFocusLeftId(ja.getId()); nein.setNextFocusRightId(nein.getId());
        for (View v : new View[]{ja, nein}) { v.setNextFocusUpId(v.getId()); v.setNextFocusDownId(v.getId()); }
        card.addView(row, new LinearLayout.LayoutParams(-2, -2));
        showCard(card, nein);
    }

    private LinearLayout cardShell(String title) {
        closeCard(false);
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setGravity(Gravity.CENTER_HORIZONTAL);
        card.setClipChildren(false);
        card.setClipToPadding(false);
        card.setPadding(dp(32), dp(26), dp(32), dp(26));
        card.setBackground(new Icons.Glass.Frosted(card, dp(28)));
        TextView t = new TextView(this);
        t.setText(title);
        t.setTextColor(Color.WHITE);
        t.setTextSize(20);
        t.setGravity(Gravity.CENTER);
        t.setMaxLines(3);
        t.setEllipsize(TextUtils.TruncateAt.END);
        t.setPadding(0, 0, 0, dp(18));
        card.addView(t, new LinearLayout.LayoutParams(dp(360), -2));
        return card;
    }

    private TextView cardButton(String label, boolean on) {
        final TextView b = new TextView(this);
        final boolean danger = label.startsWith("!");
        b.setText(danger ? label.substring(1) : label);
        b.setTextSize(16);
        b.setGravity(Gravity.CENTER);
        b.setPadding(dp(12), dp(12), dp(12), dp(12));
        b.setId(View.generateViewId());
        final Icons.Glass.Bg bg = new Icons.Glass.Bg(b, dp(14));
        bg.onPanel = true;
        b.setBackground(bg);
        b.setFocusable(on);
        b.setClickable(on);
        final int idle = danger ? 0xFFFF453A : 0xFFE5E5EA;
        b.setTextColor(on ? idle : 0x66FFFFFF);
        b.setAlpha(on ? 1f : 0.55f);
        b.setOnFocusChangeListener((v, f) -> {
            if (f) lastCardFocus = v;
            bg.focus = f ? 1f : 0f;
            bg.invalidateSelf();
            b.setTextColor(f ? (danger ? 0xFFD70015 : 0xFF1C1C1E) : idle);
            v.animate().scaleX(f ? 1.04f : 1f).scaleY(f ? 1.04f : 1f).setDuration(180).setInterpolator(SMOOTH).start();
        });
        return b;
    }

    private void showCard(LinearLayout card, View first) {
        focusBeforeCard = getCurrentFocus();
        cardLayer = new FrameLayout(this);
        cardLayer.setClickable(true);
        cardLayer.setClipChildren(false);
        cardLayer.addView(card, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));
        root.addView(cardLayer, new FrameLayout.LayoutParams(-1, -1));
        card.setScaleX(0.85f); card.setScaleY(0.85f); card.setAlpha(0f);
        card.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(260).setInterpolator(SMOOTH)
                .setUpdateListener(an -> card.invalidate()).start();
        // etwas verzoegert, damit ein gleichzeitiges focusDock (z.B. nach Home) den Fokus nicht wegnimmt
        if (first != null) card.postDelayed(first::requestFocus, 120);
    }

    private void closeCard(boolean animate) {
        if (cardLayer == null) return;
        tutorialShowing = false;
        final FrameLayout layer = cardLayer;
        cardLayer = null;
        View card = layer.getChildAt(0);
        if (animate) {
            card.animate().scaleX(0.9f).scaleY(0.9f).alpha(0f).setDuration(200).setInterpolator(SOFT_OUT)
                    .withEndAction(() -> root.removeView(layer)).start();
        } else {
            root.removeView(layer);
        }
        if (focusBeforeCard != null && focusBeforeCard.isAttachedToWindow()) focusBeforeCard.requestFocus();
    }


    // ---- Tutorial (beim ersten Start, spaeter: Menue-Taste auf einem Knopf oben) ---------------

    private static final String[][] TUTORIAL = {
        {"Willkommen bei CleanDesktop",
         "Ein aufgeräumter Startbildschirm für deinen Fire TV – ohne Werbung, mit deinen Apps und deinem Wallpaper.\n\n"
         + "Diese kurze Tour zeigt dir alle Funktionen."},
        {"Das Dock",
         "Unten im Glas-Dock liegen deine 6 Lieblings-Apps. OK öffnet die App.\n\n"
         + "Gedrückt halten (oder die Menü-Taste ☰) öffnet die Optionen: Verschieben, Aus dem Dock entfernen, Ausblenden und Deinstallieren."},
        {"Alle Apps",
         "Drück im Dock nach unten – darunter liegen alle deine Apps.\n\n"
         + "Auch hier: gedrückt halten → Verschieben, In Ordner legen, Zum Dock hinzufügen, Ausblenden, Alle Apps A–Z sortieren oder Deinstallieren."},
        {"Ordner",
         "Bei einer App „In Ordner legen“ wählen – so entsteht „Ordner 1“, „Ordner 2“ …\n\n"
         + "OK öffnet den Ordner. Den Namen oben anklicken, um ihn umzubenennen. Zurück oder Home schließt den Ordner wieder."},
        {"Ausgeblendete Apps",
         "Apps, die du ausgeblendet hast, sind nicht weg:\n\n"
         + "Geh in die unterste Reihe von „Alle Apps“ und halte dort die Nach-unten-Taste etwa eine halbe Sekunde gedrückt. "
         + "Es öffnet sich ein Fenster mit allen ausgeblendeten Apps – auswählen und „Anzeigen“ drücken."},
        {"Die Knöpfe oben",
         "Haus: Amazon-Startseite\nLupe: Appstore\nBild mit Stift: Wallpaper\nZahnrad: Fire-TV-Einstellungen\n\n"
         + "Die Uhr in der Mitte zeigt Zeit und Datum."},
        {"Wallpaper",
         "Im Wallpaper-Menü wählst du mit OK ein Bild, GIF oder Video als Hintergrund.\n\n"
         + "Gedrückt halten → Als Favorit markieren, Anpassen (Helligkeit, Kontrast, Sättigung, Tempo, Ton) oder Löschen. "
         + "„Filter“ zeigt nur Bilder oder nur Videos, „Neu laden“ liest den Ordner neu ein."},
        {"Eigene Wallpaper senden",
         "Schalte im Wallpaper-Menü „Freigabe“ ein. Dann kannst du vom PC oder Handy aus Bilder und Videos "
         + "direkt auf den Fire TV ziehen (FTP im selben WLAN). Beim ersten Einschalten erklärt dir ein Fenster, wie das geht."},
        {"Home-Taste",
         ""},   // Text wird beim Anzeigen passend zum Gerät gesetzt
    };

    private boolean tutorialShowing;
    private final Runnable autoTutorial = () -> {
        if (!prefs.getBoolean("tutorial_done", false) && cardLayer == null && hiddenLayer == null
                && hasWindowFocus() && !isFinishing()) showTutorial(0);
    };

    private void tutorialDone() {
        prefs.edit().putBoolean("tutorial_done", true).apply();
        closeCard(true);
    }

    private boolean homeWatcherOn() {
        String cur = android.provider.Settings.Secure.getString(getContentResolver(), "enabled_accessibility_services");
        return cur != null && cur.contains(new ComponentName(this, HomeWatcherService.class).flattenToString());
    }

    // Tour: EIN Fenster mit fester Groesse - beim Blaettern wischt nur der Inhalt, die Knoepfe bleiben.
    private int tourPage;
    private LinearLayout tourContent;
    private TextView tourStep, tourTitle, tourBody, tourBack, tourNext;
    private final List<View> tourDots = new ArrayList<>();

    private String tourBodyText(int page) {
        if (page != TUTORIAL.length - 1) return TUTORIAL[page][1];
        return homeWatcherOn()
                ? "Die Home-Taste der Fernbedienung bringt dich immer hierher zurück – egal in welcher App du bist.\n\n"
                  + "✓ Auf diesem Fire TV ist das eingerichtet.\n\n"
                  + "Diese Tour kannst du jederzeit wieder öffnen: einen Knopf oben auswählen und die Menü-Taste ☰ drücken."
                : "Damit die Home-Taste immer hierher führt, muss CleanDesktop einmalig vom PC aus eingerichtet werden "
                  + "(Fire TV erlaubt das nur so).\n\n"
                  + "Am PC das Installations-Skript „install-cleandesktop“ von der GitHub-Seite starten – es erledigt alles automatisch.\n\n"
                  + "Diese Tour kannst du jederzeit wieder öffnen: einen Knopf oben auswählen und die Menü-Taste ☰ drücken.";
    }

    private void showTutorial(int page) {
        closeCard(false);
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setGravity(Gravity.CENTER_HORIZONTAL);
        card.setClipChildren(false);
        card.setClipToPadding(false);
        card.setPadding(dp(36), dp(28), dp(36), dp(26));
        card.setBackground(new Icons.Glass.Frosted(card, dp(28)));

        // Inhalt in einem festen Rahmen: gleich gross auf jeder Seite, wischender Text wird am Rand abgeschnitten
        FrameLayout clip = new FrameLayout(this);
        clip.setClipChildren(true);
        // hart am Rahmen abschneiden: wischender Text ist ausserhalb nie zu sehen
        clip.setOutlineProvider(ViewOutlineProvider.BOUNDS);
        clip.setClipToOutline(true);
        card.addView(clip, new LinearLayout.LayoutParams(dp(600), dp(250)));
        tourContent = new LinearLayout(this);
        tourContent.setOrientation(LinearLayout.VERTICAL);
        tourContent.setGravity(Gravity.CENTER_HORIZONTAL);
        clip.addView(tourContent, new FrameLayout.LayoutParams(-1, -1));

        tourStep = new TextView(this);
        tourStep.setTextColor(0x99FFFFFF);
        tourStep.setTextSize(12);
        tourContent.addView(tourStep, new LinearLayout.LayoutParams(-1, -2));

        tourTitle = new TextView(this);
        tourTitle.setTextColor(Color.WHITE);
        tourTitle.setTextSize(22);
        tourTitle.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        tourTitle.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams tl = new LinearLayout.LayoutParams(-1, -2);
        tl.topMargin = dp(6);
        tourContent.addView(tourTitle, tl);

        tourBody = new TextView(this);
        tourBody.setTextColor(0xE6FFFFFF);
        tourBody.setTextSize(15);
        tourBody.setLineSpacing(0, 1.25f);
        LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(-1, -2);
        bl.topMargin = dp(16);
        tourContent.addView(tourBody, bl);

        // Punkte als Fortschritt
        LinearLayout dots = new LinearLayout(this);
        dots.setGravity(Gravity.CENTER);
        tourDots.clear();
        for (int i = 0; i < TUTORIAL.length; i++) {
            View d = new View(this);
            GradientDrawable g = new GradientDrawable();
            g.setShape(GradientDrawable.OVAL);
            d.setBackground(g);
            LinearLayout.LayoutParams dl = new LinearLayout.LayoutParams(dp(7), dp(7));
            dl.leftMargin = dl.rightMargin = dp(4);
            dots.addView(d, dl);
            tourDots.add(d);
        }
        LinearLayout.LayoutParams dsl = new LinearLayout.LayoutParams(-2, -2);
        dsl.topMargin = dp(16);
        card.addView(dots, dsl);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setClipChildren(false);
        tourBack = cardButton("Zurück", true);
        tourNext = cardButton("Weiter", true);
        tourBack.setOnClickListener(v -> { if (tourPage == 0) tutorialDone(); else setTourPage(tourPage - 1, -1); });
        tourNext.setOnClickListener(v -> { if (tourPage == TUTORIAL.length - 1) tutorialDone(); else setTourPage(tourPage + 1, 1); });
        LinearLayout.LayoutParams l1 = new LinearLayout.LayoutParams(dp(220), -2);
        LinearLayout.LayoutParams l2 = new LinearLayout.LayoutParams(dp(220), -2);
        l2.leftMargin = dp(20);
        row.addView(tourBack, l1);
        row.addView(tourNext, l2);
        tourBack.setNextFocusRightId(tourNext.getId()); tourBack.setNextFocusLeftId(tourBack.getId());
        tourNext.setNextFocusLeftId(tourBack.getId()); tourNext.setNextFocusRightId(tourNext.getId());
        for (View v : new View[]{tourBack, tourNext}) { v.setNextFocusUpId(v.getId()); v.setNextFocusDownId(v.getId()); }
        LinearLayout.LayoutParams rl = new LinearLayout.LayoutParams(-2, -2);
        rl.topMargin = dp(18);
        card.addView(row, rl);

        setTourPage(page, 0);
        showCard(card, tourNext);
        tutorialShowing = true;
    }

    /** dir: 1 = Weiter (alter Text wischt nach links raus, neuer kommt von rechts), -1 = Zurueck (andersherum), 0 = ohne Animation */
    private void setTourPage(int page, int dir) {
        tourPage = page;
        final int last = TUTORIAL.length - 1;
        Runnable apply = () -> {
            tourStep.setText((page + 1) + " / " + TUTORIAL.length);
            tourTitle.setText(TUTORIAL[page][0]);
            tourBody.setText(tourBodyText(page));
        };
        for (int i = 0; i < tourDots.size(); i++)
            ((GradientDrawable) tourDots.get(i).getBackground()).setColor(i == page ? 0xFFFFFFFF : 0x40FFFFFF);
        tourBack.setText(page == 0 ? "Überspringen" : "Zurück");
        tourNext.setText(page == last ? "Los geht’s" : "Weiter");
        if (dir == 0) { apply.run(); return; }
        float w = dp(600);
        tourContent.animate().cancel();
        tourContent.animate().translationX(-dir * w).alpha(0f).setDuration(170).setInterpolator(SOFT_OUT)
                .withEndAction(() -> {
                    apply.run();
                    tourContent.setTranslationX(dir * w);
                    tourContent.animate().translationX(0).alpha(1f).setDuration(260).setInterpolator(SMOOTH).start();
                }).start();
    }

    // ---- Deinstallieren ----------------------------------------------------------------

    /** Vorinstallierte System-Apps lassen sich nicht deinstallieren. */
    private boolean canUninstall(AppEntry a) {
        try {
            ApplicationInfo ai = pm.getApplicationInfo(a.pkg, 0);
            return (ai.flags & ApplicationInfo.FLAG_SYSTEM) == 0;
        } catch (Exception e) {
            return false;
        }
    }

    private void confirmUninstall(AppEntry a) {
        confirm("Bist du sicher, dass du " + a.label + " löschen willst?", () -> {
            try {
                Intent i = new Intent(Intent.ACTION_UNINSTALL_PACKAGE, android.net.Uri.parse("package:" + a.pkg));
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(i);
            } catch (Exception e) {
                Toast.makeText(this, a.label + " kann nicht deinstalliert werden", Toast.LENGTH_SHORT).show();
            }
        });
    }

    // ---- Aktionen ----------------------------------------------------------

    private void launch(AppEntry a) {
        try {
            Intent i = new Intent(Intent.ACTION_MAIN).addCategory(a.category).setComponent(a.cn)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
            startActivity(i);
        } catch (Exception e) {
            Intent i = pm.getLeanbackLaunchIntentForPackage(a.pkg);
            if (i == null) i = pm.getLaunchIntentForPackage(a.pkg);
            if (i != null) startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            else Toast.makeText(this, "Kann " + a.label + " nicht öffnen", Toast.LENGTH_SHORT).show();
        }
    }

    /** Lupe: oeffnet Amazons Appstore-Seite "Für dich" (Menü -> Appstore) direkt. */
    private void openAppstore() {
        HomeWatcherService.allowAmazonLauncher();
        try {
            startActivity(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
                    .setComponent(new ComponentName("com.amazon.tv.launcher", "com.amazon.tv.launcher.ui.HomeActivity_vNext"))
                    .putExtra("navigate_node", "apps_destination")
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (Exception e) {
            HomeWatcherService.bypass = false;
            Toast.makeText(this, "Appstore nicht verfügbar", Toast.LENGTH_SHORT).show();
        }
    }

    private void openAmazonHome() {
        HomeWatcherService.allowAmazonLauncher();
        try {
            startActivity(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
                    .setPackage("com.amazon.tv.launcher").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (Exception e) {
            HomeWatcherService.bypass = false;
        }
    }

    /**
     * Direkt Amazons Einstellungen oeffnen. Der normale Android-Weg springt auf Fire OS
     * erst ueber den Amazon-Startbildschirm, was die Home-Umleitung ausgeloest hat.
     */
    private void openSettings() {
        try {
            startActivity(new Intent("amazon.intent.action.MAINSETTINGS")
                    .addCategory("android.intent.category.MAINSETTINGS")
                    .setComponent(new ComponentName("com.amazon.tv.launcher", "com.amazon.tv.launcher.ui.MainSettingsActivity"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            return;
        } catch (Exception ignored) { }
        try {
            HomeWatcherService.quiet(2500);
            startActivity(new Intent(android.provider.Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (Exception e) {
            Toast.makeText(this, "Einstellungen nicht gefunden", Toast.LENGTH_SHORT).show();
        }
    }

    private void startScreensaver() {
        try {
            startActivity(new Intent(Intent.ACTION_MAIN).setClassName(
                    "com.android.systemui", "com.android.systemui.Somnambulator")
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (Exception e) {
            Toast.makeText(this, "Bildschirmschoner nicht verfügbar", Toast.LENGTH_SHORT).show();
        }
    }
}
