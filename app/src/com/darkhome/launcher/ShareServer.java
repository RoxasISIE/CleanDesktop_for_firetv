package com.darkhome.launcher;

import android.content.Context;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.NetworkInterface;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Collections;
import java.util.Date;
import java.util.Locale;
import java.util.TimeZone;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Ordner-Freigabe per FTP im Heimnetz (nur solange der Schalter an ist).
 *   Server: <IP-des-Sticks>   Port: 2121   Anmeldung: anonym (Benutzer/Passwort egal)
 * Ein Ordner, keine Unterordner. Nur Bilder, GIFs und Videos.
 * Port 21 geht nicht: Android-Apps duerfen keine Ports unter 1024 belegen.
 */
final class ShareServer {
    private ShareServer() { }

    static final int PORT = 2121;
    private static ServerSocket server;
    private static ExecutorService pool;
    private static File root;
    private static volatile boolean running;

    static boolean isRunning() { return running; }

    static boolean enabled(Context c) { return WallpaperStore.prefs(c).getBoolean("share_on", false); }

    static void setEnabled(Context c, boolean on) {
        WallpaperStore.prefs(c).edit().putBoolean("share_on", on).apply();
        if (on) start(c); else stop();
    }

    static void ensure(Context c) { if (enabled(c)) start(c); }

    static synchronized void start(Context c) {
        if (running) return;
        root = WallpaperStore.dir(c);
        try {
            server = new ServerSocket(PORT);
        } catch (IOException e) {
            return;
        }
        running = true;
        pool = Executors.newCachedThreadPool();
        Thread t = new Thread(() -> {
            while (running) {
                try {
                    Socket s = server.accept();
                    pool.execute(() -> new Session(s).run());
                } catch (IOException e) {
                    if (!running) break;
                }
            }
        }, "ftp-accept");
        t.setDaemon(true);
        t.start();
    }

    static synchronized void stop() {
        running = false;
        try { if (server != null) server.close(); } catch (IOException ignored) { }
        server = null;
        if (pool != null) pool.shutdownNow();
        pool = null;
    }

    static String ip() {
        try {
            for (NetworkInterface ni : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!ni.isUp() || ni.isLoopback()) continue;
                for (InetAddress a : Collections.list(ni.getInetAddresses())) {
                    if (a instanceof Inet4Address && a.isSiteLocalAddress()) return a.getHostAddress();
                }
            }
        } catch (Exception ignored) { }
        return "?";
    }

    // ---- eine FTP-Sitzung ------------------------------------------------------------

    private static final class Session {
        private final Socket ctrl;
        private Writer out;
        private boolean loggedIn;
        private ServerSocket passive;
        private InetSocketAddress active;
        private String renameFrom;

        Session(Socket s) { ctrl = s; }

        void run() {
            try (Socket s = ctrl) {
                s.setSoTimeout(300_000);
                BufferedReader in = new BufferedReader(new InputStreamReader(s.getInputStream(), StandardCharsets.UTF_8));
                out = new OutputStreamWriter(s.getOutputStream(), StandardCharsets.UTF_8);
                reply(220, "CleanDesktop Wallpaper-FTP bereit");
                String line;
                while (running && (line = in.readLine()) != null) {
                    int sp = line.indexOf(' ');
                    String cmd = (sp < 0 ? line : line.substring(0, sp)).toUpperCase(Locale.ROOT);
                    String arg = sp < 0 ? "" : line.substring(sp + 1).trim();
                    if (!handle(cmd, arg)) break;
                }
            } catch (Exception ignored) {
            } finally {
                closePassive();
            }
        }

        private void reply(int code, String msg) throws IOException {
            out.write(code + " " + msg + "\r\n");
            out.flush();
        }

        /** @return false = Sitzung beenden */
        private boolean handle(String cmd, String arg) throws IOException {
            switch (cmd) {
                case "USER": reply(331, "Passwort beliebig"); return true;
                case "PASS": loggedIn = true; reply(230, "Angemeldet"); return true;
                case "QUIT": reply(221, "Tschuess"); return false;
                case "NOOP": reply(200, "OK"); return true;
                case "SYST": reply(215, "UNIX Type: L8"); return true;
                case "FEAT":
                    out.write("211-Features:\r\n UTF8\r\n PASV\r\n EPSV\r\n SIZE\r\n MDTM\r\n MLSD\r\n211 Ende\r\n");
                    out.flush();
                    return true;
                case "OPTS": reply(200, "OK"); return true;
                case "TYPE": case "MODE": case "STRU": case "ALLO": reply(200, "OK"); return true;
            }
            if (!loggedIn) { reply(530, "Bitte anmelden"); return true; }

            switch (cmd) {
                case "PWD": case "XPWD": reply(257, "\"/\" ist das Verzeichnis"); return true;
                case "CWD": case "XCWD":
                    if (arg.isEmpty() || arg.equals("/") || arg.equals(".")) reply(250, "OK");
                    else reply(550, "Keine Unterordner");
                    return true;
                case "CDUP": reply(250, "OK"); return true;

                case "PASV": {
                    closePassive();
                    passive = new ServerSocket(0);
                    passive.setSoTimeout(30_000);
                    String ip = ctrl.getLocalAddress().getHostAddress().replace('.', ',');
                    int p = passive.getLocalPort();
                    reply(227, "Passiv (" + ip + "," + (p >> 8) + "," + (p & 0xFF) + ")");
                    return true;
                }
                case "EPSV": {
                    closePassive();
                    passive = new ServerSocket(0);
                    passive.setSoTimeout(30_000);
                    reply(229, "Passiv (|||" + passive.getLocalPort() + "|)");
                    return true;
                }
                case "PORT": {
                    String[] n = arg.split(",");
                    if (n.length != 6) { reply(501, "Falsches Format"); return true; }
                    String host = n[0] + "." + n[1] + "." + n[2] + "." + n[3];
                    int port = Integer.parseInt(n[4].trim()) * 256 + Integer.parseInt(n[5].trim());
                    // Nur zurueck zum eigenen Client verbinden
                    if (!host.equals(ctrl.getInetAddress().getHostAddress())) { reply(501, "Nur eigene Adresse"); return true; }
                    closePassive();
                    active = new InetSocketAddress(host, port);
                    reply(200, "OK");
                    return true;
                }

                case "LIST": case "NLST": case "MLSD": {
                    StringBuilder sb = new StringBuilder();
                    File[] files = root.listFiles();
                    if (files != null) for (File f : files) {
                        if (!f.isFile() || !WallpaperStore.safeName(f.getName())) continue;
                        if (cmd.equals("NLST")) sb.append(f.getName());
                        else if (cmd.equals("MLSD")) sb.append("type=file;size=").append(f.length())
                                .append(";modify=").append(mdtm(f.lastModified())).append("; ").append(f.getName());
                        else sb.append(listLine(f));
                        sb.append("\r\n");
                    }
                    sendData(sb.toString().getBytes(StandardCharsets.UTF_8));
                    return true;
                }

                case "SIZE": {
                    File f = file(arg);
                    if (f == null || !f.isFile()) reply(550, "Nicht gefunden"); else reply(213, String.valueOf(f.length()));
                    return true;
                }
                case "MDTM": {
                    File f = file(arg);
                    if (f == null || !f.isFile()) reply(550, "Nicht gefunden"); else reply(213, mdtm(f.lastModified()));
                    return true;
                }

                case "RETR": {
                    File f = file(arg);
                    if (f == null || !f.isFile()) { reply(550, "Nicht gefunden"); return true; }
                    Socket d = openData();
                    if (d == null) return true;
                    try (Socket ds = d; InputStream fi = new FileInputStream(f); OutputStream os = ds.getOutputStream()) {
                        copy(fi, os);
                    }
                    reply(226, "Fertig");
                    return true;
                }

                case "STOR": {
                    File f = file(arg);
                    if (f == null) { reply(553, "Nur Bilder, GIFs und Videos erlaubt"); return true; }
                    Socket d = openData();
                    if (d == null) return true;
                    File tmp = new File(root, ".upload-" + UUID.randomUUID());
                    try (Socket ds = d; InputStream is = ds.getInputStream(); OutputStream fo = new FileOutputStream(tmp)) {
                        copy(is, fo);
                    } catch (IOException e) {
                        tmp.delete();
                        reply(426, "Abgebrochen");
                        return true;
                    }
                    if (f.exists()) f.delete();
                    if (tmp.renameTo(f)) { WallpaperStore.notifyChanged(); reply(226, "Gespeichert"); }
                    else { tmp.delete(); reply(451, "Speichern fehlgeschlagen"); }
                    return true;
                }

                case "DELE": {
                    File f = file(arg);
                    if (f != null && f.isFile() && f.delete()) { WallpaperStore.notifyChanged(); reply(250, "Geloescht"); }
                    else reply(550, "Nicht gefunden");
                    return true;
                }

                case "RNFR": {
                    File f = file(arg);
                    if (f == null || !f.isFile()) { reply(550, "Nicht gefunden"); return true; }
                    renameFrom = f.getName();
                    reply(350, "Neuer Name?");
                    return true;
                }
                case "RNTO": {
                    File to = file(arg);
                    if (renameFrom == null) { reply(503, "Erst RNFR"); return true; }
                    if (to == null) { reply(553, "Name nicht erlaubt"); renameFrom = null; return true; }
                    boolean ok = new File(root, renameFrom).renameTo(to);
                    renameFrom = null;
                    if (ok) { WallpaperStore.notifyChanged(); reply(250, "Umbenannt"); } else reply(550, "Fehlgeschlagen");
                    return true;
                }

                case "MKD": case "XMKD": case "RMD": case "XRMD": reply(550, "Keine Unterordner"); return true;
                case "ABOR": closePassive(); reply(226, "Abgebrochen"); return true;
                case "REST": reply(350, "OK"); return true;
                default: reply(502, "Nicht unterstuetzt"); return true;
            }
        }

        /** Dateiname -> Datei im Wallpaper-Ordner, oder null wenn nicht erlaubt. */
        private File file(String arg) {
            String n = arg;
            while (n.startsWith("/")) n = n.substring(1);
            return WallpaperStore.safeName(n) ? new File(root, n) : null;
        }

        private Socket openData() throws IOException {
            try {
                Socket d;
                if (passive != null) {
                    reply(150, "Datenverbindung oeffnen");
                    d = passive.accept();
                    closePassive();
                } else if (active != null) {
                    reply(150, "Datenverbindung oeffnen");
                    d = new Socket();
                    d.connect(active, 10_000);
                    active = null;
                } else {
                    reply(425, "Erst PASV oder PORT");
                    return null;
                }
                d.setSoTimeout(60_000);
                return d;
            } catch (IOException e) {
                closePassive();
                reply(425, "Datenverbindung fehlgeschlagen");
                return null;
            }
        }

        private void sendData(byte[] data) throws IOException {
            Socket d = openData();
            if (d == null) return;
            try (Socket ds = d; OutputStream os = ds.getOutputStream()) {
                os.write(data);
            }
            reply(226, "Fertig");
        }

        private void closePassive() {
            try { if (passive != null) passive.close(); } catch (IOException ignored) { }
            passive = null;
        }
    }

    private static void copy(InputStream in, OutputStream out) throws IOException {
        byte[] buf = new byte[64 * 1024];
        int n;
        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
    }

    private static String listLine(File f) {
        SimpleDateFormat df = new SimpleDateFormat("MMM dd HH:mm", Locale.US);
        return String.format(Locale.US, "-rw-r--r-- 1 tv tv %d %s %s", f.length(), df.format(new Date(f.lastModified())), f.getName());
    }

    private static String mdtm(long t) {
        SimpleDateFormat f = new SimpleDateFormat("yyyyMMddHHmmss", Locale.US);
        f.setTimeZone(TimeZone.getTimeZone("UTC"));
        return f.format(new Date(t));
    }
}
