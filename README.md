# PhotoChaos © RM

Offline-KI-Fotosortierer für Android. Deine Galerie-Alben werden zu deinen Ordnern (Albumname = Suchwort der KI), lose Fotos verteilt die KI automatisch darauf. Duplikate und unscharfe Fotos findet sie ebenfalls. Der Export legt normale Ordner `Bilder/<Ordnername>` an. Alles läuft auf dem Handy, ohne Internet.

## APK über GitHub bauen (ohne Android Studio)

1. Code hochladen (einmalig, klein: ca. 6 MB): Zip entpacken, den Inhalt des Ordners markieren (Strg+A, `.github`, `app`, `tools` müssen dabei sein) und auf „Add file → Upload files“ ziehen. Unten „Commit changes“.
2. KI-Modelle als Release (einmalig): Releases → „Create a new release“ → Tag `models` → die drei Dateien `vision.onnx`, `text.onnx`, `bpe_simple_vocab_16e6.txt.gz` anhängen → „Publish release“. Dieses Release nie löschen.
3. Einstellungen (einmalig): Settings → Actions → General → „Read and write permissions“ speichern.
4. Bauen: Reiter „Actions“ → „PhotoChaos APK bauen“ → „Run workflow“ (jeder Commit startet den Bau ebenfalls). Dauer etwa 10 bis 20 Minuten. Der Workflow prüft die Modelle per Prüfsumme und die fertige APK (Zip, Signatur, Modelle, ONNX-Bibliothek).
5. APK holen: Unter „Releases“ das Release `apk-latest` öffnen, `PhotoChaos.apk` herunterladen (WLAN, 345 MB) und installieren.

Voraussetzungen am Handy: Android 11 oder neuer, 64-Bit (arm64), mindestens 1,5 GB freier Speicher (die App kopiert die Modelle beim ersten Start in ihren eigenen Speicher), mindestens 4 GB Arbeitsspeicher empfohlen.

Wenn der Build rot wird

Im Lauf auf „Fehlerprotokoll“ (unter Artifacts) klicken und `build.log` herunterladen, oder die rote Fehlerzeile aus „APK bauen“ kopieren. Diese Meldung genügt, um die Stelle zu beheben.

## Wichtige Dateien

* `.github/workflows/build-apk.yml` – der Bau-Ablauf
* Release `models` – die KI-Modelle (liegen nicht im Code)
* `app/` – die Android-App (Kotlin, Jetpack Compose, ONNX Runtime)
* `README_ANDROID.md` – Funktionen im Detail (Alben als Ordner, Export, Orte)
* `tools/` – Hilfsskripte für die Kern-Tests am Computer

Der KI-Ordnerfilter ist fest eingestellt und nicht einstellbar. Deine Originalfotos bleiben unberührt, exportiert wird nur kopiert.
