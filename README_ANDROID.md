# PhotoChaos © RM – Android (Testversion 1.0)

Gleiches System wie die Windows-Version, direkt auf dem Handy, komplett offline:

1. Fotos importieren → sie liegen als **Kugel** in der Mitte.
2. **Eigene Ordner** anlegen. Der **Ordnername ist das Suchwort der KI** („Fuß OP“ = Fuß UND Operation im Krankenhaus, „Familie“, „Garten“ …).
3. **Automatisch analysieren & sortieren** → die KI sortiert die Fotos exakt in deine Ordner. Der Filter ist fest (Schwelle 0,45) und nicht einstellbar.
4. **Sortierte Fotos auf Handy speichern** kopiert sie zurück in die Galerie nach `Bilder/<Ordner>` (normale Ordner, Original-Dateinamen).
5. **Schon vorhandene Galerie-Alben** bleiben unberührt: Beim Import markierst du sie als „Ordner“ (Albumname = Suchwort der KI) und die losen Fotos (z. B. Kamera) als „Sortieren“. Die KI verteilt die losen Fotos automatisch auf deine vorhandenen Alben; beim Speichern werden sie dorthin kopiert.
6. **ALLES LÖSCHEN** setzt PhotoChaos zurück (Originale in der Galerie bleiben).

Weitere Funktionen: Zeitstrahl mit Monatsbalken Jan–Dez, Duplikate- und Unschärfe-Erkennung, KI-Agent (Kurzbefehle und Vorschläge), Auswahl per langem Drücken mit Verschieben/Löschen, Diagnose („Mehr“ → Diagnose starten).

## Technik
* Kotlin, Jetpack Compose, ONNX Runtime Android (CPU), OpenCLIP ViT-B/32 (dieselben fp16-Modelle wie unter Windows).
* `app/src/main/java/ch/rm/photomaster/core`: reiner Kotlin-Kern (Ordnername → Suchbegriffe, Tokenizer, Sortierregeln, Schärfe, pHash, Duplikate, Agent). Er ist 1:1 aus der Windows-Version portiert und wird gegen deren Ergebnisse geprüft (`tools/run_core_tests.sh`, Referenzdaten `tools/golden.json`): Tokenizer, 804 Begriffs-Fälle, 274 Sortier-Ergebnisse, Bild-Vorverarbeitung (bitgenau wie Pillow) und Schärfemessung stimmen überein.
* `…/app`: Android-Teil (Datenbank, ONNX-Anbindung, Import aus der Galerie, Oberfläche).

## APK bauen (GitHub Actions, kein Android Studio nötig)
1. Auf github.com ein **privates** Repository anlegen und den Inhalt dieses Ordners hochladen.
2. Im Repository **Releases → Create a new release**: Tag `models`, die drei Dateien `vision.onnx`, `text.onnx`, `bpe_simple_vocab_16e6.txt.gz` als Anhang hochladen (je Datei bis 2 GB erlaubt), veröffentlichen.
3. **Actions → „APK bauen“ → Run workflow.** Nach ca. 10–15 Minuten liegt die APK im Release `apk-latest` (und als Artifact).
4. APK auf dem Handy herunterladen, installieren („Installation aus unbekannter Quelle“ erlauben). Beim ersten Start werden die KI-Modelle einmalig eingerichtet (ca. 300 MB, braucht ~700 MB freien Speicher).

Mindestens Android 11 (API 30), 64-Bit-Handy (arm64).

## Bekannte Grenzen der Testversion
* Der Android-Teil wurde noch nie auf einem echten Handy gestartet; der Kotlin-Kern ist gegen Python geprüft, die Oberfläche nicht.
* Bilder werden beim Analysieren auf ≥ 448 px Kantenlänge dekodiert (JPEG-Skalierung) statt vom Volloriginal – die KI-Werte können dadurch minimal von der Windows-Version abweichen.
* Löschen vom Handy geht nur für Fotos, die über „Aus Galerie importieren“ geladen wurden (Android fragt per Systemdialog nach).
* Ordner sind flach (keine Unterordner wie in der Windows-Version).

## Orte (GPS)

- Steht im Ordnernamen ein Ort, z. B. „Gartenverein Wetzikon“, kommen nur Fotos hinein, die Garten zeigen UND deren GPS-Daten höchstens 6 km vom Ortszentrum liegen. Ein Ordner nur mit „Wetzikon“ nimmt alle Fotos von dort. Fotos ohne GPS kommen nie in einen Ortsordner.
- Das Ortsverzeichnis (ca. 170 000 Orte weltweit) liegt in `app/src/main/assets/places.tsv.gz`. Alles läuft offline. Der Radius ist fest und nicht einstellbar (wie der Motivfilter).
- Jedes Foto mit GPS bekommt zusätzlich das Schlagwort „Ort …“.
- Android blendet GPS-Daten standardmäßig aus. Deshalb fragt die App die Berechtigung „Standort in Fotos“ (ACCESS_MEDIA_LOCATION) ab und liest die Originaldaten (`MediaStore.setRequireOriginal`). Ohne diese Berechtigung funktionieren Ortsordner nicht.
- Test: `tools/run_core_tests.sh` (prüft zusätzlich die Orts-Funktion), In der App: Mehr → Diagnose.

## Galerie-Alben = deine Ordner (Hauptfunktion)

Beim ersten Start fragt die App nach der Freigabe und zeigt deine Galerie-Alben mit einer Vorauswahl:
* **Ordner:** alle normalen Alben (z. B. Garten, Hunde, Urlaub). Sie werden zu deinen Ordnern, der Albumname ist das Suchwort der KI. Ihre Fotos bleiben dort und zählen in der App im Ordner mit.
* **Sortieren:** lose Fotos (Kamera, Screenshots, WhatsApp, Download). Die KI verteilt sie mit dem festen Filter auf deine Ordner. Was zu keinem Ordner passt, bleibt „Nicht zugeordnet“.
* Beim Speichern werden nur die neu zugeordneten Fotos in das Album kopiert. Fotos, die schon im Album liegen, werden nicht doppelt kopiert.

## Export zurück in die Galerie / auf den Computer

* Reiter „Sortieren“ → **Sortierte Fotos in Galerie-Ordner exportieren**. Jeder Ordner wird ein normaler Ordner `Bilder/<Ordnername>` (oder das schon vorhandene Album mit diesem Namen).
* Keine Spezialnamen: Dateinamen und Aufnahmedatum (und GPS im Foto) bleiben wie im Original. Fotos, die schon im Ordner liegen, werden übersprungen.
* Am Computer: Handy per USB anschließen, im Datei-Explorer unter „Dieser PC → Handy → Interner Speicher → Pictures → <Ordnername>“ den Ordner direkt öffnen und Dateien hin- und herziehen. Es sind einfache Ordner, keine App-Datenbank.

## Oberfläche (neu in dieser Version)
* **Strudel:** Ungeordnete Fotos drehen sich als Wirrwarr-Kugel in der Mitte.
* **Ordnerfarben:** Jeder Ordner hat seine feste Farbe (Streifen, Name und Zähler).
* **Orte:** Aus den GPS-Daten deiner Fotos schlägt die App Orte vor. Ein Tipp legt den Ordner an.
* **Unsicher:** Fotos, bei denen sich die KI nicht sicher ist, liegen in „Unsicher“ und warten auf dich.
* **Rückgängig:** Nach jedem Verschieben bietet die Meldung unten „Rückgängig“ an.
