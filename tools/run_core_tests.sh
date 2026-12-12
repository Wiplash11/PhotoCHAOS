#!/bin/bash
# Prueft den Kotlin-Kern gegen die Python-Windows-Version (braucht kotlinc, tools/golden.json, bpe_simple_vocab_16e6.txt.gz).
set -e
KOTLINC=${KOTLINC:-kotlinc}
cd "$(dirname "$0")/.."
$KOTLINC app/src/main/java/ch/rm/photomaster/core/*.kt app/src/test/kotlin/GoldenTest.kt -include-runtime -d /tmp/golden.jar
java -jar /tmp/golden.jar tools/golden.json "${1:-bpe_simple_vocab_16e6.txt.gz}"
# Orts-Funktion (GPS, Ortsverzeichnis)
$KOTLINC app/src/main/java/ch/rm/photomaster/core/*.kt app/src/test/kotlin/GeoTest.kt -include-runtime -d /tmp/geo.jar
java -jar /tmp/geo.jar app/src/main/assets/places.tsv.gz
