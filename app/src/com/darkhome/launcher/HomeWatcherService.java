package com.darkhome.launcher;

import android.accessibilityservice.AccessibilityService;
import android.content.Intent;
import android.graphics.Bitmap;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.accessibility.AccessibilityEvent;

import java.io.BufferedReader;
import java.io.InputStreamReader;

/**
 * Fire OS laesst keinen anderen Standard-Launcher zu und reicht die Home-Taste
 * nicht an Apps weiter. Dieser Dienst sorgt trotzdem dafuer, dass Home immer
 * zu Dark Home fuehrt:
 *
 *  1. Home-Taste: Jeder Druck erzeugt im System eine Startmeldung fuer den
 *     Amazon-Startbildschirm ("cat=[HOME] flg=0x10000100 ... from uid 0").
 *     Mit READ_LOGS (einmalig per adb gewaehrt) lesen wir genau diese Zeile mit.
 *     Das klappt ueberall: in Apps, in den Einstellungen und im Amazon-Startbildschirm.
 *  2. Fallback: Der Amazon-Startbildschirm taucht als Fenster auf (Neustart, App-Ende).
 *
 * Durchlass: Oeffnet Dark Home selbst den Amazon-Launcher (Haus-Button, Appstore),
 * bleibt der stehen, bis Home gedrueckt wird oder eine andere App erscheint.
 */
public class HomeWatcherService extends AccessibilityService {

    static final String TAG = "DarkHome";
    static final String AMAZON = "com.amazon.tv.launcher";

    /** true, solange der Amazon-Launcher bewusst angezeigt werden soll. */
    static volatile boolean bypass = false;
    static void allowAmazonLauncher() { bypass = true; }


    /** Kurze Ruhepause fuer den Fenster-Fallback. */
    static volatile long quietUntil = 0;
    static void quiet(long ms) { quietUntil = System.currentTimeMillis() + ms; }

    private final Handler handler = new Handler(Looper.getMainLooper());
    private volatile long lastHomeKey = 0;
    private volatile boolean running = false;
    private volatile Process logcat;

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        running = true;
        // Freigabe + Ordnerueberwachung auch nach einem Neustart wieder aktivieren
        try { WallpaperStore.watch(this); ShareServer.ensure(this); } catch (Exception ignored) { }
        Thread t = new Thread(this::watchHomeKey, "home-key");
        t.setDaemon(true);
        t.start();
    }

    @Override
    public void onDestroy() {
        running = false;
        Process p = logcat;
        if (p != null) p.destroy();
        super.onDestroy();
    }

    /** Liest nur die Startmeldungen des Systems mit und erkennt daran die Home-Taste. */
    private void watchHomeKey() {
        if (checkSelfPermission("android.permission.READ_LOGS") != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            if (BuildFlags.DEBUG) Log.i(TAG, "READ_LOGS fehlt - Home-Taste nur per Fenster-Fallback");
            return;
        }
        while (running) {
            try {
                logcat = Runtime.getRuntime().exec(new String[]{
                        // Android 10+: ActivityTaskManager, Android 9 (aeltere Sticks): ActivityManager
                        "logcat", "-v", "brief", "-T", "1", "ActivityTaskManager:I", "ActivityManager:I", "*:S"});
                BufferedReader r = new BufferedReader(new InputStreamReader(logcat.getInputStream()));
                String line;
                while (running && (line = r.readLine()) != null) {
                    if (isHomeKeyLine(line)) onHomeKey();
                }
            } catch (Exception e) {
                if (BuildFlags.DEBUG) Log.i(TAG, "logcat: " + e);
            } finally {
                Process p = logcat;
                if (p != null) p.destroy();
            }
            try { Thread.sleep(1000); } catch (InterruptedException ignored) { }
        }
    }

    static boolean isHomeKeyLine(String l) {
        if (!l.contains("START u0") || !l.contains("cat=[android.intent.category.HOME]")) return false;
        // Android 10+ (Fire TV 4K Max): Home-Taste kommt mit diesen Flags von uid 0
        if (l.contains("flg=0x10000100") && l.contains("from uid 0")) return true;
        // Android 9 (aeltere Sticks): Amazon-Startseite, vom System gestartet (nicht von einer App, z.B. unserem Amazon-Knopf)
        // Allgemein (Fire OS 7 und neuer, auch andere Modelle): die Amazon-Startseite wird vom System
        // gestartet (uid 0 oder 1000) - nicht von einer App wie unserem Amazon-Knopf.
        // Zeile z.B.: "I/ActivityManager(  535): START u0 {... cmp=com.amazon.tv.launcher/... (has extras)} from uid 1000"
        String t = l.trim();
        return l.contains("cmp=com.amazon.tv.launcher")
                && (t.endsWith("from uid 1000") || t.endsWith("from uid 0"));
    }

    private void onHomeKey() {
        if (BuildFlags.DEBUG) Log.i(TAG, "home key -> Dark Home");
        if (android.os.Build.VERSION.SDK_INT < 29) handler.post(this::showCover);
        bypass = false;
        lastHomeKey = System.currentTimeMillis();
        handler.post(this::goHome);
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent e) {
        if (e.getEventType() != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return;
        CharSequence p = e.getPackageName();
        CharSequence c = e.getClassName();
        if (p == null || c == null) return;
        String pkg = p.toString(), cls = c.toString();
        if (BuildFlags.DEBUG) Log.i(TAG, "window " + pkg + " / " + cls + " bypass=" + bypass);

        if (AMAZON.equals(pkg)) {
            if (!cls.contains("HomeActivity")) return;           // z.B. Einstellungen
            if (bypass) return;
            long now = System.currentTimeMillis();
            if (now < quietUntil) return;
            if (now - lastHomeKey < 800) return;                  // schon unterwegs
            goHome();
            return;
        }
        if (isRealApp(pkg, cls)) bypass = false;
    }

    private boolean isRealApp(String pkg, String cls) {
        if (pkg.equals("com.android.systemui") || pkg.equals("android")) return false;
        if (pkg.equals("com.amazon.venezia")) return false;
        if (pkg.startsWith("com.amazon.tv.quicksettings")) return false;
        if (cls.startsWith("android.widget.") || cls.startsWith("android.app.Dialog")) return false;
        return true;
    }

    private void goHome() {
        Intent i = new Intent(this, HomeActivity.class);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED
                | Intent.FLAG_ACTIVITY_NO_ANIMATION);
        startActivity(i);
    }

    // ---- Android 9: Standbild statt Amazon-Startseite ---------------------------------
    /*
     * Android 9 sperrt nach einem Home-Druck App-Wechsel, bis die Amazon-Startseite fertig ist
     * (1-2 s auf schwachen Sticks). Damit man die nicht sieht, legen wir sofort ein Standbild
     * von CleanDesktop darueber (Barrierefreiheits-Overlay, darf jeder Dienst). Sobald
     * CleanDesktop wirklich da ist, blendet es weich aus.
     */
    static volatile Bitmap snapshot;
    /** Tasten, die waehrend des Standbilds gedrueckt wurden (werden danach nachgereicht). */
    static final java.util.List<android.view.KeyEvent> pendingKeys = new java.util.ArrayList<>();
    private static volatile HomeWatcherService instance;
    private android.widget.ImageView cover;
    private final Runnable coverTimeout = this::hideCover;

    @Override
    public void onCreate() { super.onCreate(); instance = this; }

    private void showCover() {
        Bitmap b = snapshot;
        if (b == null || cover != null) return;
        try {
            android.view.WindowManager wm = (android.view.WindowManager) getSystemService(WINDOW_SERVICE);
            cover = new android.widget.ImageView(this);
            cover.setScaleType(android.widget.ImageView.ScaleType.FIT_XY);
            cover.setImageBitmap(b);
            // Tasten schlucken, solange das Standbild liegt - sonst landen sie unsichtbar auf der Amazon-Startseite
            cover.setFocusable(true);
            cover.setFocusableInTouchMode(true);
            pendingKeys.clear();
            cover.setOnKeyListener((v, k, ev) -> {
                // merken und an CleanDesktop weitergeben, sobald es wirklich da ist
                if (pendingKeys.size() < 40) pendingKeys.add(new android.view.KeyEvent(ev));
                return true;
            });
            android.view.WindowManager.LayoutParams lp = new android.view.WindowManager.LayoutParams(
                    android.view.WindowManager.LayoutParams.MATCH_PARENT, android.view.WindowManager.LayoutParams.MATCH_PARENT,
                    android.view.WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                    android.view.WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                            | android.view.WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                            | android.view.WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
                            | android.view.WindowManager.LayoutParams.FLAG_FULLSCREEN,
                    android.graphics.PixelFormat.OPAQUE);
            lp.windowAnimations = 0;
            wm.addView(cover, lp);
            handler.removeCallbacks(coverTimeout);
            cover.requestFocus();
            handler.postDelayed(coverTimeout, 7000);   // Notbremse (Android haelt maximal 5 s)
        } catch (Exception e) {
            cover = null;
        }
    }

    private void hideCover() {
        final android.widget.ImageView v = cover;
        if (v == null) return;
        cover = null;
        handler.removeCallbacks(coverTimeout);
        v.animate().alpha(0f).setDuration(160).withEndAction(() -> {
            try { ((android.view.WindowManager) getSystemService(WINDOW_SERVICE)).removeView(v); } catch (Exception ignored) { }
        }).start();
    }

    static boolean coverShowing() { HomeWatcherService s = instance; return s != null && s.cover != null; }

    /** CleanDesktop ist wirklich sichtbar -> Standbild weg. */
    static void homeVisible() {
        HomeWatcherService s = instance;
        if (s != null) s.handler.postDelayed(s::hideCover, 150);
    }

    @Override
    public void onInterrupt() { }
}
