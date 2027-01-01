package ch.rm.photomaster.core

/** KI-Agent: versteht kurze Befehle (lokal, keine Cloud). Er ändert nie selbst etwas; die App führt die Aktion nach Bestätigung aus. */
object Agent {
    data class Reply(val text: String, val kind: String = "text", val payload: String? = null)

    private val newFolder = Regex("(?:neuer?\\s+ordner|ordner\\s+anlegen|lege\\s+(?:einen\\s+)?ordner(?:\\s+an)?|ordner)\\s*[:\\-]?\\s*(.+)$", RegexOption.IGNORE_CASE)

    fun interpret(text: String, folders: List<String>, gaz: Gazetteer? = null): Reply {
        val t = text.trim()
        val low = t.lowercase()
        if (t.isEmpty()) return Reply("Alles läuft 100 % offline auf diesem Handy (die App hat keine Internet-Berechtigung). Sag mir zum Beispiel: WhatsApp-Bilder analysieren, sortieren, scharf, unscharf, Duplikate, ohne Datum, 2024, neuer Ordner Fuß OP oder den Namen eines Ordners.")
        if (low.contains("whatsapp") && !Regex("neuer?\\s+ordner|ordner\\s+anlegen|lege\\s|zeige|öffne|oeffne").containsMatchIn(low))
            return Reply("Ich lese die neuen WhatsApp-Bilder ein, analysiere sie und verteile sie auf deine vorhandenen Ordner. Doppelte kommen nach „Duplikate“.", "whatsapp")
        if (low in setOf("sortieren", "analysieren", "alles sortieren", "starten")) return Reply("Ich starte die automatische Analyse.", "sort")
        if (low in setOf("scharf", "schärfe", "scharfe")) return Reply("Zeige scharfe Fotos.", "filter", "sharp")
        if (low in setOf("unscharf", "verwackelt", "unscharfe", "stark unscharf", "schlecht")) return Reply("Zeige unscharfe Fotos.", "filter", "blurry")
        if (low in setOf("duplikate", "doppelt", "doppelte", "dubletten")) return Reply("Zeige alle Fotos mit Duplikaten.", "filter", "dups")
        if (low in setOf("ohne datum", "datum unbekannt", "unbekannt")) return Reply("Zeige Fotos ohne Datum.", "filter", "nodate")
        if (low in setOf("vorschläge", "vorschlaege", "hilfe", "was nun", "was jetzt")) return Reply("Das fällt mir auf:", "suggestions")
        if (low in setOf("alles löschen", "alles loeschen", "zurücksetzen", "zuruecksetzen")) return Reply("Ich setze alles zurück (Fotoliste und Ordner). Deine Originalfotos bleiben unberührt.", "reset")
        val m = newFolder.find(t)
        if (m != null && m.groupValues[1].isNotBlank()) {
            val nm = m.groupValues[1].trim()
            val pl = Geo.splitPlace(nm, gaz)
            val q = Terms.build(if (pl.name != null) pl.rest else nm)
            val what = Geo.explain(pl, q.explain) ?: q.explain.ifEmpty { nm }
            return Reply("Ich lege „$nm“ an. Die KI sucht Fotos mit: $what. Passende Fotos sortiere ich danach automatisch ein.", "new_folder", nm)
        }
        if (Regex("(19|20)\\d{2}").matches(t)) return Reply("Zeige Fotos aus $t.", "year", t)
        for (f in folders) {
            val leaf = f.split("/").last().lowercase()
            if (low == leaf || low == "zeige $leaf" || low == "öffne $leaf" || low == "oeffne $leaf") return Reply("Öffne den Ordner „$f“.", "open_folder", f)
        }
        return Reply("Das habe ich nicht verstanden. Tipp: „neuer Ordner Garten“ legt einen Ordner an, dessen Name zugleich das Suchwort der KI ist.")
    }
}
