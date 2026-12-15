# OakTales

Hörbuch-Player für Android, der Hörbücher direkt aus der eigenen Nextcloud (oder einem anderen WebDAV-Server) abspielt – ohne zusätzlichen Server-Dienst.

## Funktionen

- Anmeldung bei Nextcloud über den Browser (Login Flow v2, eigenes App-Passwort, auch mit Zwei-Faktor); alternativ WebDAV-Zugang von Hand
- Hörbuch-Ordner frei wählbar; jede Audiodatei bzw. jeder Ordner mit Audiodateien wird ein Buch (Unterordner wie „CD 1“ gehören dazu, Sammelordner je Autor werden erkannt)
- Titel, Autor, Cover und Kapitel aus den ID3-Tags – gelesen wird nur der Dateianfang, auch bei Dateien mit mehreren GB
- Streaming per HTTP-Range: Sprünge mitten in große Einzel-MP3s ohne Herunterladen der ganzen Datei
- Kapitel, Lesezeichen mit Notiz, Tempo, Schlaftimer (blendet aus), Sprünge ±30 s (einstellbar), auch über Kopfhörer- und Autotasten
- Hörposition und Lesezeichen werden als kleine Datei im Hörbuch-Ordner (`.oaktales/progress-<Benutzer>.json`) zwischen Geräten abgeglichen
- Bücher zum Offline-Hören herunterladen; abgebrochene Downloads werden fortgesetzt
- Deutsch, Englisch, Dänisch

## Kapitel für große Einzeldateien

`tools/oaktales-kapitel` sucht mit ffmpeg nach längeren Pausen und schreibt daraus `Buch.chapters.txt` neben die MP3 (die MP3 bleibt unverändert). Auf dem Server direkt im Nextcloud-Datenverzeichnis ausführen; danach liest Nextcloud die neuen Dateien automatisch ein. Format je Zeile: `HH:MM:SS.mmm Titel`. CUE-Dateien (`Buch.cue`) werden ebenfalls gelesen.

## Bauen

Jeder Push auf `main` baut die APK über GitHub Actions. Ein Release entsteht, wenn `versionName` in `app/build.gradle.kts` neu ist und das Secret `SIGNING_PASSWORD` gesetzt ist (der Schlüssel liegt verschlüsselt als `app/release.jks.enc` im Repo). Updates lassen sich mit Obtainium beziehen.

## Lizenz

GPL-3.0. Schriften: Fraunces und Manrope (SIL Open Font License, siehe `licenses/`).
