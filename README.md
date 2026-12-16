# OakTales

Hörbuch-Player für Android, der Hörbücher direkt aus der eigenen Nextcloud (oder einem anderen WebDAV-Server) abspielt – ohne zusätzlichen Server-Dienst.

## Funktionen

- Anmeldung bei Nextcloud über den Browser (Login Flow v2, eigenes App-Passwort, auch mit Zwei-Faktor); alternativ WebDAV-Zugang von Hand
- Ein oder mehrere Hörbuch-Ordner frei wählbar; jede Audiodatei bzw. jeder Ordner mit Audiodateien wird ein Buch (Unterordner wie „CD 1“ gehören dazu, Sammelordner je Autor werden erkannt)
- Titel, Autor, Cover und Kapitel aus den ID3-Tags bzw. M4B/M4A-Angaben (Nero- und QuickTime-Kapitel) – gelesen wird nur der Dateianfang, auch bei Dateien mit mehreren GB
- Streaming per HTTP-Range: Sprünge mitten in große Einzel-MP3s ohne Herunterladen der ganzen Datei
- Kapitel, Lesezeichen mit Notiz, Tempo, Schlaftimer (blendet aus), Sprünge ±30 s (einstellbar), auch über Kopfhörer- und Autotasten
- Hörposition und Lesezeichen werden als kleine Datei im Hörbuch-Ordner (`.oaktales/progress-<Benutzer>.json`) zwischen Geräten abgeglichen
- Bücher zum Offline-Hören herunterladen; abgebrochene Downloads werden fortgesetzt
- Offline-Vorrat: aktuelles Buch und nächsten Band selbst laden (wahlweise nur im WLAN), Gehörtes nach 7 oder 30 Tagen wieder entfernen
- Reihen: Band-Nummern, Reihen-Übersicht je Autor, am Buchende „Weiter mit Band …“ (startet auf Wunsch von selbst)
- Neu hinzugekommene Bücher werden markiert und auf Wunsch gemeldet
- Teilen → „In OakTales ablegen“: Hörbücher aus anderen Apps direkt in den Hörbuch-Ordner hochladen
- Beim Fortsetzen springt die Wiedergabe je nach Pausenlänge ein Stück zurück
- Tablet quer: Bibliothek und Player nebeneinander
- Regal-Ansicht (Buchrücken nach Autor), Player in den Farben des Covers, Kapitel-Striche auf der Gesamt-Buch-Leiste
- Auto und Android Auto: Bücher direkt am Display bzw. per Sprache auswählen; nach einem Neustart über die Medien-Steuerung weiterhören
- Deutsch, Englisch, Dänisch

## Kapitel für große Einzeldateien

`tools/oaktales-kapitel` sucht mit ffmpeg nach längeren Pausen und schreibt daraus `Buch.chapters.txt` neben die MP3 (die MP3 bleibt unverändert). Auf dem Server direkt im Nextcloud-Datenverzeichnis ausführen; danach liest Nextcloud die neuen Dateien automatisch ein. Format je Zeile: `HH:MM:SS.mmm Titel`. CUE-Dateien (`Buch.cue`) werden ebenfalls gelesen.

## Bauen

Jeder Push auf `main` baut die APK über GitHub Actions. Ein Release entsteht, wenn `versionName` in `app/build.gradle.kts` neu ist und das Secret `SIGNING_PASSWORD` gesetzt ist (der Schlüssel liegt verschlüsselt als `app/release.jks.enc` im Repo). Updates lassen sich mit Obtainium beziehen.

## Lizenz

GPL-3.0. Schriften: Fraunces und Manrope (SIL Open Font License, siehe `licenses/`).
