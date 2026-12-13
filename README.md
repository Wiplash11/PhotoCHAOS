# PhotoChaos © RM

Offline-KI-Fotosortierer für Android. Deine Galerie-Alben werden zu deinen Ordnern (Albumname = Suchwort der KI), lose Fotos verteilt die KI automatisch darauf. Duplikate und unscharfe Fotos findet sie ebenfalls. Der Export legt normale Ordner `Bilder/<Ordnername>` an. Alles läuft auf dem Handy, ohne Internet.

## APK über GitHub bauen (ohne Android Studio)

1. **Repository anlegen:** Auf github.com „New repository“ → Name z. B. `PhotoChaos` → anlegen.
2. **Alles hochladen (einmalig, ein einziger Vorgang):** ZIP entpacken, den entpackten Ordner öffnen, alles darin markieren (Strg+A; auf dem Mac zuerst Cmd+Shift+Punkt, damit `.github` sichtbar ist) und per Drag and Drop auf die Seite „Add file → Upload files“ ziehen. Den INHALT ziehen, nicht den Ordner selbst. Warten, bis alle Dateien oben aufgelistet sind (das dauert wegen der KI-Modelle im Ordner `modelle` einige Minuten), dann unten „Commit changes“.
3. **Falls `.github` fehlt:** „Add file → Create new file“, als Namen `.github/workflows/build-apk.yml` eintippen und den Inhalt der Datei `build-apk.yml` hineinkopieren.
4. **Einstellungen (einmalig):** Settings → Actions → General → „Allow all actions“ und „Read and write permissions“, jeweils speichern.
5. **Bauen:** Reiter „Actions“ → „PhotoChaos APK bauen“ → „Run workflow“. Dauer etwa 10 bis 20 Minuten. Ein Release mit KI-Modellen ist nicht mehr nötig, die Modelle liegen im Ordner `modelle` und werden beim Bauen automatisch zusammengesetzt und geprüft.
6. **APK holen:** Unter „Releases“ das Release `apk-latest` öffnen, `PhotoChaos.apk` auf das Handy laden und installieren (Installation aus dieser Quelle erlauben).

## Wenn der Build rot wird

Im Lauf auf „Fehlerprotokoll“ (unter Artifacts) klicken und `build.log` herunterladen, oder die rote Fehlerzeile aus „APK bauen“ kopieren. Diese Meldung genügt, um die Stelle zu beheben.

## Wichtige Dateien

* `.github/workflows/build-apk.yml` – der Bau-Ablauf
* `modelle/` – die KI-Modelle in Teilen (zu groß für eine einzelne Datei im Browser-Upload)
* `app/` – die Android-App (Kotlin, Jetpack Compose, ONNX Runtime)
* `README_ANDROID.md` – Funktionen im Detail (Alben als Ordner, Export, Orte)
* `tools/` – Hilfsskripte für die Kern-Tests am Computer

Der KI-Ordnerfilter ist fest eingestellt und nicht einstellbar. Deine Originalfotos bleiben unberührt, exportiert wird nur kopiert.
