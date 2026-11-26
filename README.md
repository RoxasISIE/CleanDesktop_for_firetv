<div align="center">

# CleanDesktop

**Ein aufgeräumter Startbildschirm für den Amazon Fire TV – ohne Werbung, mit deinen Apps und deinem eigenen Wallpaper.**

Glas-Dock wie beim Apple TV · Bild-, GIF- und Video-Wallpaper · Ordner · Wallpaper per WLAN vom PC oder Handy senden

<img src="docs/screenshots/home-epona.jpg" width="900" alt="CleanDesktop Startbildschirm">

</div>

---

## Inhalt

- [Funktionen](#funktionen)
- [Screenshots](#screenshots)
- [Voraussetzungen](#voraussetzungen)
- [Installation](#installation)
- [Bedienung](#bedienung)
- [Eigene Wallpaper senden](#eigene-wallpaper-senden)
- [Häufige Fragen](#häufige-fragen)
- [Deinstallieren](#deinstallieren)
- [Selbst bauen](#selbst-bauen)
- [Datenschutz](#datenschutz)

---

## Funktionen

- **Glas-Dock** mit deinen 6 Lieblings-Apps – beim ersten Start automatisch die Apps, die du zuletzt benutzt hast
- **Alle Apps** darunter, frei sortierbar oder alphabetisch
- **Ordner** (3×3, mit Vorschau), umbenennbar
- **Apps ausblenden** – und jederzeit wieder einblenden
- **Apps deinstallieren** direkt vom Startbildschirm (mit Sicherheitsabfrage)
- **Wallpaper**: Bilder, GIFs und Videos – mit Favoriten, Filter und Anpassen (Helligkeit, Kontrast, Sättigung, Tempo, Ton)
- **Freigabe**: Wallpaper vom PC oder Handy per WLAN auf den Fire TV ziehen
- **Home-Taste** führt immer zu CleanDesktop statt zur Amazon-Startseite
- **Uhr und Datum** oben in der Mitte
- **Tour beim ersten Start**, die alle Funktionen Schritt für Schritt erklärt
- Winzig: die App ist nur ~100 KB groß

## Screenshots

| Startbildschirm | Alle Apps |
|---|---|
| <img src="docs/screenshots/home-epona.jpg" width="440"> | <img src="docs/screenshots/alle-apps.jpg" width="440"> |
| **Video-Wallpaper** | **Anderes Wallpaper** |
| <img src="docs/screenshots/home-video.jpg" width="440"> | <img src="docs/screenshots/home-triforce.jpg" width="440"> |
| **Ordner** | **App-Optionen (gedrückt halten)** |
| <img src="docs/screenshots/ordner.jpg" width="440"> | <img src="docs/screenshots/app-optionen.jpg" width="440"> |
| **Deinstallieren mit Sicherheitsabfrage** | **Tour beim ersten Start** |
| <img src="docs/screenshots/deinstallieren.jpg" width="440"> | <img src="docs/screenshots/tour-1.jpg" width="440"> |

### Tour beim ersten Start

| Willkommen | Ausgeblendete Apps | Home-Taste |
|---|---|---|
| <img src="docs/screenshots/tour-1.jpg" width="290"> | <img src="docs/screenshots/tour-5.jpg" width="290"> | <img src="docs/screenshots/tour-9.jpg" width="290"> |

### Wallpaper-Menü

| Übersicht | Optionen | Anpassen |
|---|---|---|
| <img src="docs/screenshots/wallpaper-menue.jpg" width="290"> | <img src="docs/screenshots/wallpaper-optionen.jpg" width="290"> | <img src="docs/screenshots/wallpaper-anpassen.jpg" width="290"> |

## Voraussetzungen

- Ein **Amazon Fire TV** (Stick, Stick 4K, 4K Max, Cube …) mit **Fire OS 7 oder neuer** (Android 9+)
- Für die Einrichtung der Home-Taste: ein **Windows-PC im selben WLAN** (nur einmalig)

Getestet auf einem Fire TV Stick 4K Max (Fire OS 8) und einem älteren Fire TV Stick (Fire OS 7).

## Installation

### Weg 1: Mit dem PC (empfohlen – alles funktioniert, auch die Home-Taste)

1. **Am Fire TV die Entwickleroptionen einschalten**
   `Einstellungen → Mein Fire TV → Info` → **7× auf den Gerätenamen** drücken, bis „Du bist jetzt Entwickler“ erscheint.
2. **ADB-Debugging einschalten**
   `Einstellungen → Mein Fire TV → Entwickleroptionen → ADB-Debugging: AN`
3. **IP-Adresse nachschauen**
   `Einstellungen → Mein Fire TV → Info → Netzwerk` (z. B. `192.168.178.50`)
4. **Dieses Projekt herunterladen** (oben grüner Knopf **Code → Download ZIP**) und entpacken.
5. Im Ordner `install` doppelt auf **`install.bat`** klicken und die IP eingeben.
6. Am Fernseher erscheint **„USB-Debugging zulassen?“** → *Immer von diesem Computer zulassen* anhaken → **OK**.

Fertig! Das Skript installiert CleanDesktop, richtet die Home-Taste ein und startet die App. Fehlt auf dem PC das Android-Werkzeug `adb`, lädt das Skript Googles offizielle *platform-tools* automatisch herunter.

> **Update auf eine neue Version:** einfach `install.bat` noch einmal ausführen – deine Einstellungen bleiben erhalten.

### Weg 2: Ohne PC (eingeschränkt)

Direkt am Fire TV mit der kostenlosen App **Downloader**:

1. Im Amazon Appstore **Downloader** (von AFTVnews) installieren.
2. `Einstellungen → Mein Fire TV → Entwickleroptionen → Apps unbekannter Herkunft installieren` → **Downloader: AN**
   (Entwickleroptionen fehlen? `Einstellungen → Mein Fire TV → Info` → 7× auf den Gerätenamen drücken.)
3. Downloader öffnen und diese Adresse eingeben:

   ```
   https://github.com/RoxasISIE/CleanDesktop_for_firetv/releases/latest/download/CleanDesktop.apk
   ```

4. **Installieren** drücken, danach **Öffnen**.

CleanDesktop läuft dann ganz normal – aber **die Home-Taste führt weiter zur Amazon-Startseite**, weil Fire TV die dafür nötige Erlaubnis nur über einen PC vergibt. Du startest CleanDesktop dann über *Apps → CleanDesktop*. Die Home-Taste kannst du später jederzeit mit Weg 1 nachrüsten – deine Einstellungen bleiben dabei erhalten.

> Die Adresse oben zeigt immer auf die **neueste Version**. Zum Aktualisieren einfach dieselbe Adresse noch einmal in Downloader öffnen.

## Bedienung

Beim ersten Start erklärt eine kurze **Tour** alle Funktionen. Du kannst sie jederzeit wieder öffnen: einen **Knopf oben** auswählen und die **Menü-Taste ☰** drücken.

| Was | So geht's |
|---|---|
| App öffnen | App auswählen → **OK** |
| Optionen einer App | **OK gedrückt halten** oder **Menü-Taste ☰** |
| Alle Apps | im Dock **nach unten** |
| App ins Dock | Optionen → *Zum Dock hinzufügen* |
| Reihenfolge ändern | Optionen → *Verschieben*, dann mit ◀ ▶ ▲ ▼ und **OK** |
| Ordner anlegen | Optionen → *In Ordner legen* → *Neuer Ordner* |
| Ordner umbenennen | Ordner öffnen → den **Namen oben** anklicken |
| App ausblenden | Optionen → *Ausblenden* |
| **Ausgeblendete Apps anzeigen** | in der **untersten Reihe** von „Alle Apps“ die **Nach-unten-Taste ca. ½ Sekunde gedrückt halten** → Apps auswählen → *Anzeigen* |
| App deinstallieren | Optionen → *Deinstallieren* → *Ja* |
| Fenster/Ordner schließen | **Zurück** oder **Home** |
| Wallpaper wechseln | oben **Bild mit Stift** → Wallpaper auswählen → **OK** |
| Wallpaper-Optionen | im Wallpaper-Menü **gedrückt halten**: Favorit, Anpassen, Löschen |
| Amazon-Startseite / Appstore / Einstellungen | die Knöpfe **Haus**, **Lupe**, **Zahnrad** oben |

## Eigene Wallpaper senden

1. Im Wallpaper-Menü **Freigabe** einschalten. Beim ersten Mal erklärt ein Fenster alles – oben steht dann z. B. `FTP: 192.168.178.50 · Port 2121`.
2. **Am PC (Windows):** Explorer öffnen und oben in die Adresszeile `ftp://IP:2121` eingeben (z. B. `ftp://192.168.178.50:2121`). Dann Bilder, GIFs oder Videos einfach hineinziehen.

   <img src="docs/screenshots/ftp-pc.jpg" width="700">

3. **Am Handy:** je nach Handy unterschiedlich. Bei Samsung geht es direkt in *Eigene Dateien → Netzwerkspeicher → Netzwerkspeicher hinzufügen → FTP*, sonst mit einer Datei-App wie *CX Datei-Explorer*, *Solid Explorer* oder *MiXplorer*. Server: die IP, Port `2121`, Anmeldung **anonym**. Am iPhone kann die „Dateien“-App kein FTP – dort z. B. *FE File Explorer* verwenden.

   <img src="docs/screenshots/ftp-handy.jpg" width="260">

4. Die Bilder erscheinen sofort im Wallpaper-Menü. **Freigabe danach wieder ausschalten** (siehe [Datenschutz](#datenschutz)).

Unterstützt: `jpg`, `png`, `webp`, `bmp`, `heic`, `gif`, `mp4`, `webm`, `mkv`, `mov` …

## Häufige Fragen

**Die Home-Taste führt noch zur Amazon-Startseite.**
Den Fire TV einmal neu starten (`Einstellungen → Mein Fire TV → Neu starten`). Hilft das nicht, das Installations-Skript noch einmal ausführen.

**Auf meinem älteren Fire TV dauert es nach der Home-Taste 1–3 Sekunden.**
Ältere Fire TVs (Fire OS 7) blockieren nach dem Home-Druck kurz jeden App-Wechsel – das lässt sich von keiner App umgehen. CleanDesktop zeigt in der Zeit ein Standbild von sich selbst, und Tasten, die du in der Zeit drückst, werden danach ausgeführt. Auf neueren Geräten (Fire OS 8) geht es sofort.

**Kann ich CleanDesktop als „echten“ Standard-Startbildschirm festlegen?**
Nein, das erlaubt Amazon nicht. Deshalb nutzt CleanDesktop eine Bedienungshilfe, die die Home-Taste erkennt und zu CleanDesktop umleitet.

**Wo landen meine Wallpaper?**
Im App-Ordner `Android/data/com.cleandesktop.launcher/files/Wallpapers/` auf dem Fire TV.

## Deinstallieren

`Einstellungen → Apps → Installierte Apps verwalten → CleanDesktop → Deinstallieren`.
Danach führt die Home-Taste wieder ganz normal zur Amazon-Startseite.

## Selbst bauen

Kein Gradle nötig – nur **Android SDK** (Build-Tools 35, Plattform 34) und **JDK 17+**:

```bash
cd app
bash build.sh          # unter Windows z. B. in Git Bash
```

Die fertige APK liegt dann in `app/CleanDesktop.apk`. Zum Signieren wird `../../CleanDesktop-keystore/darkhome.keystore` benutzt, ein eigener Schlüssel geht mit `KEYSTORE=… KS_PASS=… bash build.sh`. Gibt es keinen, wird einer erzeugt.

### Automatischer Build (GitHub Actions)

Jeder Push baut die APK automatisch (`.github/workflows/build.yml`, Ergebnis unter *Actions → Artifacts*).
Ein Versions-Tag veröffentlicht sie als Release – genau diese Datei laden Downloader und das Installations-Skript:

```bash
git tag v1.1
git push origin v1.1
```

Für Releases braucht das Repository zwei Secrets (*Settings → Secrets and variables → Actions*):
`KEYSTORE_BASE64` (der Signatur-Schlüssel als Base64) und `KEYSTORE_PASSWORD`.

### Aufbau

```
app/
  AndroidManifest.xml
  src/com/darkhome/launcher/
    HomeActivity.java        Startbildschirm: Dock, Apps, Ordner, Fenster, Tour
    WallpaperActivity.java   Wallpaper-Menü, Anpassen, Freigabe-Anleitung
    WallpaperView.java       zeigt Bild / GIF / Video
    WallpaperStore.java      Wallpaper-Liste, Einstellungen pro Wallpaper
    HomeWatcherService.java  erkennt die Home-Taste und leitet zu CleanDesktop um
    ShareServer.java         kleiner FTP-Server für die Freigabe
    Icons.java, Blur.java    Glas-Effekte und Symbole
install/                     Installations-Skript für Windows
release/                     fertige APK (neueste Version auch unter "Releases")
.github/workflows/            automatischer Build
docs/screenshots/
```

## Datenschutz

- CleanDesktop sammelt **keine Daten** und verbindet sich mit **keinem Server**.
- Die Internet-Berechtigung wird nur für die **Freigabe** gebraucht (FTP-Server im eigenen WLAN).
- Die Freigabe hat **kein Passwort** – solange sie an ist, kann jedes Gerät im selben WLAN Wallpaper hochladen oder löschen. Deshalb nach dem Hochladen wieder ausschalten.

## Lizenz

[MIT](LICENSE) – frei verwendbar, auch zum Weiterentwickeln.

Fire TV, Fire OS und Amazon sind Marken von Amazon.com, Inc. Dieses Projekt steht in keiner Verbindung zu Amazon. Die Wallpaper in den Screenshots sind Fan-Wallpaper und gehören ihren jeweiligen Rechteinhabern – sie sind nicht Teil der App.
