@file:OptIn(ExperimentalFoundationApi::class, ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package ch.rm.photomaster.app

import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.zIndex
import android.content.Intent
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ch.rm.photomaster.core.Concepts
import ch.rm.photomaster.core.Gazetteer
import ch.rm.photomaster.core.Geo
import ch.rm.photomaster.core.Terms

private val CARD = Color(0xFF0D0F14)
private val MUTED = Color(0xFF8A92A3)
private val ACCENT = Color(0xFF34D399)
private val DANGER = Color(0xFFEF4444)

private val FOLDER_COLORS = listOf(
    Color(0xFF34D399), Color(0xFF60A5FA), Color(0xFFF59E0B), Color(0xFFF472B6), Color(0xFFA78BFA),
    Color(0xFF2DD4BF), Color(0xFFFB7185), Color(0xFFA3E635), Color(0xFF38BDF8), Color(0xFFFB923C),
)

/** Jeder Ordner hat seine feste Farbe (aus dem Namen), überall in der App gleich. */
fun folderColor(name: String): Color = FOLDER_COLORS[(name.hashCode() and 0x7FFFFFFF) % FOLDER_COLORS.size]

@Composable
fun SectionTitle(t: String) = Text(t, color = MUTED, fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp, modifier = Modifier.padding(top = 14.dp, bottom = 6.dp))

// =================================================================================================================
// Sortieren: Kugel -> eigene Ordner -> automatisch sortieren
// =================================================================================================================
@Composable
fun HomeTab(vm: MainVM, photos: List<Photo>, folders: List<ch.rm.photomaster.core.FolderDef>, onImport: () -> Unit, onPick: () -> Unit, onOpenFolder: (String) -> Unit) {
    val busy by vm.progress.collectAsState()
    var newDlg by remember { mutableStateOf(false) }
    var delDlg by remember { mutableStateOf(false) }
    var splitDlg by remember { mutableStateOf(false) }
    val pile = photos.filter { it.category == null && it.error == null }
    val counts = photos.groupingBy { it.category }.eachCount()

    var dropRect by remember { mutableStateOf(androidx.compose.ui.geometry.Rect.Zero) }
    var hoverDrop by remember { mutableStateOf(false) }
    val waCount = photos.count { vm.repo.isWhatsApp(it) }
    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(0.dp)) {
        item {
            if (photos.isEmpty()) {
                Card(colors = CardDefaults.cardColors(containerColor = CARD), modifier = Modifier.fillMaxWidth().padding(top = 12.dp)) {
                    Column(Modifier.padding(16.dp)) {
                        Text("So funktioniert PhotoChaos", fontWeight = FontWeight.Bold, fontSize = 18.sp)
                        Spacer(8)
                        Text("1. Fotos importieren – sie liegen als Kugel in der Mitte.", color = MUTED)
                        Text("2. Eigene Ordner anlegen. Der Ordnername ist das Suchwort der KI (z. B. „Fuß OP“, „Familie“, „Garten“).", color = MUTED)
                        Text("3. „Automatisch analysieren & sortieren“ – die KI sortiert die Fotos exakt in deine Ordner.", color = MUTED)
                        Spacer(12)
                        Button(onImport, Modifier.fillMaxWidth()) { Text("Aus Galerie importieren") }
                        OutlinedButton(onPick, Modifier.fillMaxWidth()) { Text("Einzelne Fotos auswählen") }
                    }
                }
            } else {
                Column(Modifier.fillMaxWidth().padding(top = 8.dp)
                    .onGloballyPositioned { dropRect = it.boundsInRoot() }
                    .then(if (hoverDrop) Modifier.border(2.dp, ACCENT, RoundedCornerShape(16.dp)) else Modifier), horizontalAlignment = Alignment.CenterHorizontally) {
                    if (hoverDrop) Text("Hier loslassen: WhatsApp wird verteilt", color = ACCENT, fontWeight = FontWeight.Bold)
                    if (pile.isNotEmpty()) {
                        Pile(vm, pile.map { it.id })
                        Text("Dein Fotostapel – wartet auf Sortierung", color = MUTED, fontSize = 13.sp)
                    } else {
                        Text("✓ Alle ${photos.size} Fotos sind sortiert", fontWeight = FontWeight.Bold, fontSize = 18.sp, modifier = Modifier.padding(vertical = 16.dp))
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 8.dp)) {
                        OutlinedButton(onImport) { Text("＋ Mehr importieren") }
                        OutlinedButton(onPick) { Text("Fotos wählen") }
                    }
                }
            }
        }
        item {
            SectionTitle("KI-BILDERKENNUNG – DEINE ORDNER")
        }
        if (folders.isEmpty()) item {
            Text("Noch keine Ordner. Tippe auf „＋ Neuer Ordner“. Der Name ist zugleich das Suchwort für die KI.", color = MUTED, fontSize = 14.sp)
        }
        items(folders.size) { i ->
            val f = folders[i]
            FolderRow(vm, f.name, f.keywords, counts[f.name] ?: 0, photos.firstOrNull { it.category == f.name }?.id) { onOpenFolder(f.name) }
        }
        if ((counts[UNASSIGNED] ?: 0) > 0) item {
            FolderRow(vm, UNASSIGNED, "", counts[UNASSIGNED] ?: 0, photos.firstOrNull { it.category == UNASSIGNED }?.id, plain = true) { onOpenFolder(UNASSIGNED) }
        }
        item {
            Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton({ newDlg = true }, Modifier.weight(1f)) { Text("＋ Neuer Ordner") }
                OutlinedButton({ delDlg = true }, Modifier.weight(1f), enabled = folders.isNotEmpty()) { Text("－ Ordner löschen") }
            }
        }
        item {
            val plan by vm.plan.collectAsState()
            var sel by remember { mutableStateOf(setOf<String>()) }
            val shown = plan.filter { it.total > 0 }
            val b = busy
            if (shown.isNotEmpty()) Column {
                SectionTitle("IN DEINE GALERIE ÜBERTRAGEN")
                Text("Markiere die Ordner, die als Alben in die Galerie deines Handys kommen sollen. Es werden Kopien angelegt, die Originale bleiben.", color = MUTED, fontSize = 12.sp)
                for (x in shown) {
                    val on = x.name in sel
                    val col = if (x.name == DUP_ALBUM || x.name == BLUR_ALBUM) MUTED else folderColor(x.name)
                    Row(Modifier.fillMaxWidth().clickable { sel = if (on) sel - x.name else sel + x.name }, verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(on, { sel = if (it) sel + x.name else sel - x.name })
                        Column(Modifier.weight(1f)) {
                            Text(x.name.split("/").last(), fontWeight = FontWeight.Bold, color = col)
                            Text(if (x.count > 0) "${x.count} neu · ${x.total} gesamt" else "${x.total} schon in der Galerie", color = MUTED, fontSize = 12.sp)
                        }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton({ sel = shown.filter { it.count > 0 }.map { it.name }.toSet() }) { Text("Alle neuen") }
                    TextButton({ sel = emptySet() }) { Text("Keine") }
                }
                Button({ vm.saveSorted(sel); sel = emptySet() }, Modifier.fillMaxWidth().height(50.dp), enabled = sel.isNotEmpty() && b == null) {
                    Text(if (sel.isEmpty()) "Ordner markieren" else "${sel.size} markierte Ordner in die Galerie übertragen", fontWeight = FontWeight.Bold)
                }
                Spacer(10)
            }
        }
        item {
            Column {
                val places by vm.places.collectAsState()
                val have = folders.map { it.name.lowercase() }.toSet()
                val offer = places.filter { it.first.lowercase() !in have }.take(12)
                if (waCount > 0) {
                    SectionTitle("QUELLEN")
                    Text("Zieh „WhatsApp-Bilder“ nach oben auf den Stapel (oder tippe darauf). Die KI verteilt sie auf deine Ordner, sortiert Duplikate und unscharfe Bilder aus.", color = MUTED, fontSize = 12.sp)
                    Spacer(6)
                    WhatsAppChip(waCount, { r -> val hit = dropRect.contains(r); if (hit != hoverDrop) hoverDrop = hit }, { r -> hoverDrop = false; if (dropRect.contains(r)) vm.sortWhatsApp() }, { vm.sortWhatsApp() })
                    Spacer(10)
                }
                if (offer.isNotEmpty()) {
                    SectionTitle("ORTE AUS DEINEN FOTOS")
                    Text("Aus den GPS-Daten deiner Fotos erkannt. Tippe auf einen Ort, dann legt PhotoChaos dafür einen Ordner an.", color = MUTED, fontSize = 12.sp)
                    Spacer(6)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        for (pl in offer) FilterChip(false, { vm.addFolder(pl.first, "") }, label = { Text("📍 ${pl.first} · ${pl.second}") })
                    }
                }

            }
        }
        item {
            val b = busy
            Spacer(14)
            if (b != null) {
                Card(colors = CardDefaults.cardColors(containerColor = CARD)) {
                    Column(Modifier.padding(14.dp)) {
                        Text(b.stage, fontWeight = FontWeight.Bold)
                        Spacer(6)
                        if (b.total > 1) LinearProgressIndicator(progress = { (b.done.toFloat() / b.total).coerceIn(0f, 1f) }, Modifier.fillMaxWidth())
                        else LinearProgressIndicator(Modifier.fillMaxWidth())
                        Text("${b.done} / ${b.total}", color = MUTED, fontSize = 12.sp)
                        TextButton({ vm.cancelWork() }) { Text("Abbrechen") }
                    }
                }
            } else {
                OutlinedButton({ vm.suggestIdeas() }, Modifier.fillMaxWidth().height(50.dp).padding(bottom = 8.dp)) { Text("✨ KI schlägt Ordner vor", fontWeight = FontWeight.Bold) }
                if (folders.any { vm.repo.isSourceName(it.name) } && folders.size >= 2)
                    OutlinedButton({ splitDlg = true }, Modifier.fillMaxWidth().height(50.dp).padding(bottom = 8.dp)) { Text("📂 Ordner aufteilen (WhatsApp, Duplikate …)", fontWeight = FontWeight.Bold) }
                Button({ vm.analyzeAndSort() }, Modifier.fillMaxWidth().height(54.dp), colors = ButtonDefaults.buttonColors(containerColor = ACCENT)) {
                    Text("Automatisch analysieren & sortieren", fontWeight = FontWeight.Bold)
                }
                if (photos.any { it.category != null && it.category != UNASSIGNED }) {
                    OutlinedButton({ vm.openExport() }, Modifier.fillMaxWidth().height(50.dp).padding(top = 8.dp)) { Text("In Galerie-Ordner exportieren", fontWeight = FontWeight.Bold) }
                }
                Text("Läuft komplett auf dem Handy, ohne Internet. Deine Fotos verlassen das Gerät nie.", color = MUTED, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp, bottom = 24.dp))
            }
        }
    }
    if (newDlg) NewFolderDialog(gaz = vm.repo.gazetteerIfLoaded(), onDismiss = { newDlg = false }, onCreate = { n, k -> if (vm.addFolder(n, k)) newDlg = false })
    if (splitDlg) SplitDialog(vm, folders.map { it.name }, counts) { splitDlg = false }
    if (delDlg) DeleteFolderDialog(folders.map { it.name }, onDismiss = { delDlg = false }, onDelete = { vm.deleteFolder(it); delDlg = false })
}

/** Chip, den man auf den Stapel ziehen kann (Drag and Drop) oder antippen. */
@Composable
fun WhatsAppChip(count: Int, onMove: (androidx.compose.ui.geometry.Offset) -> Unit, onDrop: (androidx.compose.ui.geometry.Offset) -> Unit, onTap: () -> Unit) {
    var origin by remember { mutableStateOf(androidx.compose.ui.geometry.Offset.Zero) }
    var drag by remember { mutableStateOf(androidx.compose.ui.geometry.Offset.Zero) }
    var dragging by remember { mutableStateOf(false) }
    Box(
        Modifier
            .onGloballyPositioned { origin = it.positionInRoot() + androidx.compose.ui.geometry.Offset(it.size.width / 2f, it.size.height / 2f) }
            .offset { androidx.compose.ui.unit.IntOffset(drag.x.toInt(), drag.y.toInt()) }
            .zIndex(if (dragging) 10f else 0f)
            .clip(RoundedCornerShape(24.dp))
            .background(if (dragging) ACCENT else CARD)
            .clickable(onClick = onTap)
            .pointerInput(Unit) {
                detectDragGestures(
                    onDragStart = { dragging = true },
                    onDrag = { c, d -> c.consume(); drag += d; onMove(origin + drag) },
                    onDragEnd = { val p = origin + drag; dragging = false; drag = androidx.compose.ui.geometry.Offset.Zero; onDrop(p) },
                    onDragCancel = { dragging = false; drag = androidx.compose.ui.geometry.Offset.Zero },
                )
            }
            .padding(horizontal = 16.dp, vertical = 12.dp),
    ) { Text("💬 WhatsApp-Bilder · $count", fontWeight = FontWeight.Bold) }
}

/** Quell-Ordner und Ziel-Ordner wählen. Vorauswahl: WhatsApp/Duplikate als Quelle, alle anderen Ordner als Ziel. */
@Composable
fun SplitDialog(vm: MainVM, names: List<String>, counts: Map<String?, Int>, onDismiss: () -> Unit) {
    val src = remember { mutableStateListOf<String>().apply { addAll(names.filter { vm.repo.isSourceName(it) }) } }
    val dst = remember { mutableStateListOf<String>().apply { addAll(names.filter { !vm.repo.isSourceName(it) }) } }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Ordner aufteilen") },
        text = {
            Column {
                Text("Quelle: Die KI analysiert diese Ordner. Doppelte bleiben in „Duplikate“, alle anderen Fotos kommen in die Ziel-Ordner, zu denen sie passen. Die Originale bleiben unberührt.", color = MUTED, fontSize = 12.sp)
                Row(Modifier.fillMaxWidth().padding(top = 6.dp)) {
                    Text("Ordner", Modifier.weight(1f), fontWeight = FontWeight.Bold, fontSize = 12.sp)
                    Text("Quelle", Modifier.width(62.dp), fontWeight = FontWeight.Bold, fontSize = 12.sp)
                    Text("Ziel", Modifier.width(62.dp), fontWeight = FontWeight.Bold, fontSize = 12.sp)
                }
                LazyColumn(Modifier.height(300.dp)) {
                    items(names) { n ->
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text("${n.split("/").last()} (${counts[n] ?: 0})", Modifier.weight(1f), fontSize = 14.sp)
                            Checkbox(n in src, { if (it) { src.add(n); dst.remove(n) } else src.remove(n) }, Modifier.width(62.dp))
                            Checkbox(n in dst, { if (it) { dst.add(n); src.remove(n) } else dst.remove(n) }, Modifier.width(62.dp))
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton({ vm.sortFolders(src.toSet(), dst.toSet()); onDismiss() }, enabled = src.isNotEmpty() && dst.isNotEmpty()) { Text("Analysieren & aufteilen") } },
        dismissButton = { TextButton(onDismiss) { Text("Abbrechen") } },
    )
}

@Composable
fun Spacer(h: Int) = androidx.compose.foundation.layout.Spacer(Modifier.height(h.dp))

@Composable
private fun FolderRow(vm: MainVM, name: String, keywords: String, count: Int, thumbId: Long?, plain: Boolean = false, onClick: () -> Unit) {
    val leaf = if (plain) "Unsicher" else name.split("/").last()
    val col = if (plain) MUTED else folderColor(name)
    val explain = if (plain) "Die KI ist sich nicht sicher. Tippe drauf und verschiebe die Fotos selbst in den richtigen Ordner." else describeFolder(leaf, keywords, vm.repo.gazetteerIfLoaded())
    Card(colors = CardDefaults.cardColors(containerColor = CARD), modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp).clickable(onClick = onClick)) {
        Row(Modifier.padding(end = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.width(5.dp).height(72.dp).background(col))
            androidx.compose.foundation.layout.Spacer(Modifier.width(10.dp))
            if (thumbId != null) Thumb(vm, thumbId, Modifier.size(52.dp).clip(RoundedCornerShape(8.dp)))
            else Box(Modifier.size(52.dp).clip(RoundedCornerShape(8.dp)).background(Color(0xFF2A3242)), contentAlignment = Alignment.Center) { Text(if (plain) "?" else "📁", fontSize = 22.sp) }
            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                Text(leaf, fontWeight = FontWeight.Bold, fontSize = 16.sp, color = col)
                Text(explain, color = MUTED, fontSize = 12.sp, maxLines = 2)
            }
            Text("$count", fontWeight = FontWeight.Bold, fontSize = 18.sp, color = if (count > 0) col else MUTED)
        }
    }
}

fun describeFolder(name: String, keywords: String, gaz: Gazetteer? = null): String {
    val pl = Geo.splitPlace(name, gaz)
    if (pl.name != null) {
        val rest = if (pl.rest.isNotBlank() || keywords.isNotBlank()) describeFolder(pl.rest, keywords, null).removePrefix("KI sucht: ") else ""
        return "KI sucht: " + (Geo.explain(pl, if (rest == "(kein Suchbegriff erkannt)") "" else rest) ?: "")
    }
    val con = Concepts.forFolder(name)
    val q = Terms.build(name, keywords, includeName = con == null)
    val parts = ArrayList<String>()
    if (con != null) parts.add("Thema „$con“ (${Concepts.BY_NAME.getValue(con).info})")
    if (q.explain.isNotEmpty()) parts.add(q.explain)
    return "KI sucht: " + (if (parts.isEmpty()) "(kein Suchbegriff erkannt)" else parts.joinToString("   oder   "))
}

@Composable
fun NewFolderDialog(gaz: Gazetteer?, onDismiss: () -> Unit, onCreate: (String, String) -> Unit) {
    var name by remember { mutableStateOf("") }
    var kw by remember { mutableStateOf("") }
    val clean = MainVM.sanitize(name)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Neuer Ordner") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(name, { name = it }, label = { Text("Ordnername = Suchwort der KI") }, singleLine = true, keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next))
                OutlinedTextField(kw, { kw = it }, label = { Text("Weitere Suchwörter (optional, mit Komma)") }, singleLine = true)
                Text(if (clean.isEmpty()) "Beispiele: Fuß OP · Familie · Garten · Urlaub · Hunde" else describeFolder(clean, kw, gaz), color = MUTED, fontSize = 12.sp)
            }
        },
        confirmButton = { TextButton({ if (clean.isNotEmpty()) onCreate(clean, kw.trim()) }, enabled = clean.isNotEmpty()) { Text("Ordner anlegen") } },
        dismissButton = { TextButton(onDismiss) { Text("Abbrechen") } },
    )
}

@Composable
fun DeleteFolderDialog(names: List<String>, onDismiss: () -> Unit, onDelete: (String) -> Unit) {
    var sure by remember { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (sure == null) "Welchen Ordner löschen?" else "„${sure!!.split("/").last()}“ löschen?") },
        text = {
            if (sure == null) Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                for (n in names) OutlinedButton({ sure = n }, Modifier.fillMaxWidth()) { Text(n.split("/").last()) }
            } else Text("Die Fotos im Ordner gehen zurück auf den Stapel. Deine Originalfotos bleiben unverändert.")
        },
        confirmButton = { if (sure != null) TextButton({ onDelete(sure!!) }) { Text("Ordner löschen", color = Color(0xFFF87171)) } },
        dismissButton = { TextButton(onDismiss) { Text("Abbrechen") } },
    )
}

// =================================================================================================================
// Ordner-Ansicht (Fotos eines Ordners)
// =================================================================================================================
@Composable
fun FolderScreen(vm: MainVM, name: String, photos: List<Photo>, folderNames: List<String>, onBack: () -> Unit) {
    val list = photos.filter { it.category == name }
    PhotoBrowser(vm, list, folderNames, header = {
        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onBack) { Text("← Zurück") }
            Column(Modifier.weight(1f)) {
                Text(name.split("/").last(), fontWeight = FontWeight.Bold, fontSize = 18.sp)
                Text("${list.size} Foto(s)", color = MUTED, fontSize = 12.sp)
            }
            if (vm.repo.isSourceName(name) && list.isNotEmpty()) {
                val busy by vm.progress.collectAsState()
                Button({ vm.sortOutFolder(name) }, enabled = busy == null, colors = ButtonDefaults.buttonColors(containerColor = ACCENT)) { Text("Sortieren", fontWeight = FontWeight.Bold) }
            }
        }
    }, emptyText = "In diesem Ordner liegen noch keine Fotos.")
}

// =================================================================================================================
// Alle Fotos mit Filtern
// =================================================================================================================
@Composable
fun PhotosTab(vm: MainVM, photos: List<Photo>, folderNames: List<String>) {
    var filter by rememberSaveable { mutableStateOf("all") }
    val pending by vm.pendingFilter.collectAsState()
    LaunchedEffect(pending) { pending?.let { filter = it; vm.pendingFilter.value = null } }
    val list = when {
        filter == "blurry" -> photos.filter { it.sharpLabel == "stark_unscharf" || it.sharpLabel == "leicht_unscharf" }
        filter == "sharp" -> photos.filter { it.sharpLabel == "scharf" }
        filter == "dups" -> photos.filter { it.dupGroup > 0 }
        filter == "errors" -> photos.filter { it.error != null }
        filter == "nodate" -> photos.filter { it.date == null }
        filter.startsWith("year:") -> photos.filter { it.date?.startsWith(filter.removePrefix("year:")) == true }
        else -> photos
    }
    PhotoBrowser(vm, list, folderNames, header = {
        LazyRow(Modifier.padding(horizontal = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            val chips = listOf("all" to "Alle ${photos.size}", "blurry" to "Unscharf", "dups" to "Duplikate", "nodate" to "Ohne Datum", "sharp" to "Scharf") + (if (photos.any { it.error != null }) listOf("errors" to "Fehler ${photos.count { it.error != null }}") else emptyList())
            items(chips.size) { i -> FilterChip(filter == chips[i].first, { filter = chips[i].first }, label = { Text(chips[i].second) }) }
        }
    }, emptyText = "Keine Fotos in dieser Ansicht.")
}

// =================================================================================================================
// Zeitstrahl: Jahr + Monatsbalken Januar–Dezember
// =================================================================================================================
@Composable
fun TimelineTab(vm: MainVM, photos: List<Photo>, folderNames: List<String>) {
    val years = photos.mapNotNull { it.date?.take(4) }.distinct().sortedDescending()
    var year by rememberSaveable { mutableStateOf<String?>(null) }
    var month by rememberSaveable { mutableStateOf<Int?>(null) }
    val cur = year ?: years.firstOrNull() ?: "none"
    val inYear = if (cur == "none") photos.filter { it.date == null } else photos.filter { it.date?.startsWith(cur) == true }
    val perMonth = IntArray(12)
    if (cur != "none") for (p in inYear) p.date?.substring(5, 7)?.toIntOrNull()?.let { if (it in 1..12) perMonth[it - 1]++ }
    val list = if (cur != "none" && month != null) inYear.filter { it.date?.substring(5, 7)?.toIntOrNull() == month } else inYear
    val names = listOf("Jan", "Feb", "Mär", "Apr", "Mai", "Jun", "Jul", "Aug", "Sep", "Okt", "Nov", "Dez")
    PhotoBrowser(vm, list, folderNames, header = {
        Column {
            LazyRow(Modifier.padding(horizontal = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                items(years) { y -> FilterChip(cur == y, { year = y; month = null }, label = { Text(y) }) }
                if (photos.any { it.date == null }) item { FilterChip(cur == "none", { year = "none"; month = null }, label = { Text("Ohne Datum") }) }
            }
            if (cur != "none") {
                val mx = (perMonth.maxOrNull() ?: 1).coerceAtLeast(1)
                Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    for (m in 0 until 12) {
                        val on = month == m + 1
                        Column(
                            Modifier.weight(1f).clip(RoundedCornerShape(6.dp)).background(if (on) Color(0xFF1E3A8A) else CARD)
                                .clickable { month = if (on) null else m + 1 }.padding(vertical = 4.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Box(Modifier.height(34.dp), contentAlignment = Alignment.BottomCenter) {
                                Box(Modifier.fillMaxWidth(0.5f).height((4 + 30 * perMonth[m] / mx).dp).clip(RoundedCornerShape(2.dp)).background(if (perMonth[m] > 0) ACCENT else Color(0xFF2A3242)))
                            }
                            Text(names[m], fontSize = 10.sp, color = if (on) Color.White else MUTED)
                            Text("${perMonth[m]}", fontSize = 9.sp, color = MUTED)
                        }
                    }
                }
            }
        }
    }, emptyText = "Noch keine Fotos mit Datum. Importiere Fotos aus deiner Galerie.")
}

// =================================================================================================================
// KI-Agent
// =================================================================================================================
@Composable
fun AgentTab(vm: MainVM) {
    val chat by vm.chat.collectAsState()
    val photos by vm.photos.collectAsState()
    val folders by vm.folders.collectAsState()
    var text by remember { mutableStateOf("") }
    val state = rememberLazyListState()
    LaunchedEffect(chat.size) { if (chat.isNotEmpty()) state.animateScrollToItem(chat.size - 1) }
    val sugg = remember(photos, folders) { vm.suggestions() }
    Column(Modifier.fillMaxSize()) {
        LazyRow(Modifier.padding(8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(sugg) { s ->
                Card(colors = CardDefaults.cardColors(containerColor = CARD), modifier = Modifier.height(150.dp).androidWidth()) {
                    Column(Modifier.padding(12.dp)) {
                        Text(s.title, fontWeight = FontWeight.Bold, fontSize = 14.sp, maxLines = 2)
                        Text(s.detail, color = MUTED, fontSize = 12.sp, maxLines = 4, modifier = Modifier.weight(1f))
                        if (s.button.isNotEmpty()) TextButton({ vm.runSuggestion(s) }) { Text(s.button) }
                    }
                }
            }
        }
        HorizontalDivider()
        LazyColumn(Modifier.weight(1f).padding(horizontal = 12.dp), state = state, verticalArrangement = Arrangement.spacedBy(6.dp)) {
            items(chat.size) { i ->
                val m = chat[i]
                Row(Modifier.fillMaxWidth(), horizontalArrangement = if (m.fromUser) Arrangement.End else Arrangement.Start) {
                    Box(Modifier.clip(RoundedCornerShape(14.dp)).background(if (m.fromUser) ACCENT else CARD).padding(horizontal = 12.dp, vertical = 8.dp)) {
                        Text(m.text, color = Color.White, fontSize = 14.sp)
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                text, { text = it }, Modifier.weight(1f), placeholder = { Text("z. B. sortieren, neuer Ordner Garten, 2024") }, singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send), keyboardActions = KeyboardActions(onSend = { if (text.isNotBlank()) { vm.agentSay(text); text = "" } }),
            )
            TextButton({ if (text.isNotBlank()) { vm.agentSay(text); text = "" } }) { Text("Senden") }
        }
    }
}

private fun Modifier.androidWidth(): Modifier = this.then(Modifier.size(width = 260.dp, height = 150.dp))

// =================================================================================================================
// Mehr: Speichern, Alles löschen, Diagnose
// =================================================================================================================
@Composable
fun MoreTab(vm: MainVM, photos: List<Photo>) {
    val ctx = LocalContext.current
    val diag by vm.diagnoseText.collectAsState()
    var resetDlg by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Speichern", fontWeight = FontWeight.Bold, fontSize = 18.sp)
        Text("Kopiert deine sortierten Fotos zurück in die Galerie, in ganz normale Ordner (Bilder/<Ordnername>) mit den Original-Dateinamen. Sichtbar in der Galerie, im Datei-Explorer und per USB am Computer. Die Originale bleiben unverändert.", color = MUTED, fontSize = 13.sp)
        Button({ vm.openExport() }, Modifier.fillMaxWidth(), enabled = photos.any { it.category != null }) { Text("Ordner wählen und in Galerie exportieren") }
        HorizontalDivider(Modifier.padding(vertical = 6.dp))
        Text("Zurücksetzen", fontWeight = FontWeight.Bold, fontSize = 18.sp)
        Text("Entfernt alle Fotos und alle Ordner aus PhotoChaos, damit alles wieder leer ist. Deine Originalfotos in der Galerie werden dabei NICHT gelöscht.", color = MUTED, fontSize = 13.sp)
        Button({ resetDlg = true }, Modifier.fillMaxWidth(), colors = ButtonDefaults.buttonColors(containerColor = DANGER)) { Text("ALLES LÖSCHEN", fontWeight = FontWeight.Bold) }
        HorizontalDivider(Modifier.padding(vertical = 6.dp))
        Text("Diagnose", fontWeight = FontWeight.Bold, fontSize = 18.sp)
        Text("Prüft KI-Modelle, Tokenizer, Motiverkennung, Ordner-Sortierung und Schärfe-Messung auf diesem Handy.", color = MUTED, fontSize = 13.sp)
        OutlinedButton({ vm.runDiagnose() }, Modifier.fillMaxWidth()) { Text("Diagnose starten") }
        if (diag != null) {
            Card(colors = CardDefaults.cardColors(containerColor = CARD)) { Text(diag!!, Modifier.padding(12.dp), fontSize = 12.sp, fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace) }
            if (!diag!!.startsWith("Diagnose läuft")) OutlinedButton({
                val i = Intent(Intent.ACTION_SEND).apply { type = "text/plain"; putExtra(Intent.EXTRA_TEXT, diag) }
                ctx.startActivity(Intent.createChooser(i, "Diagnose teilen"))
            }, Modifier.fillMaxWidth()) { Text("Bericht teilen / kopieren") }
        }
        HorizontalDivider(Modifier.padding(vertical = 6.dp))
        Text("PhotoChaos © RM", fontWeight = FontWeight.Bold)
        Text("Android-Testversion 1.0 · KI: OpenCLIP ViT-B/32 (ONNX Runtime), komplett offline · ${photos.size} Fotos im Index", color = MUTED, fontSize = 12.sp)
    }
    if (resetDlg) AlertDialog(
        onDismissRequest = { resetDlg = false },
        title = { Text("Wirklich alles löschen?") },
        text = { Text("Alle Fotos und Ordner werden aus PhotoChaos entfernt. Deine Originalfotos in der Galerie bleiben erhalten.") },
        confirmButton = { TextButton({ vm.resetAll(); resetDlg = false }) { Text("Ja, alles löschen", color = Color(0xFFF87171)) } },
        dismissButton = { TextButton({ resetDlg = false }) { Text("Abbrechen") } },
    )
}

// =================================================================================================================
// Import-Dialog (Alben) und Modell-Installation
// =================================================================================================================
@Composable
fun AlbumDialog(vm: MainVM, onDismiss: () -> Unit, onWhatsApp: () -> Unit) {
    var albums by remember { mutableStateOf<List<Album>?>(null) }
    val asFolder = remember { mutableStateListOf<String>() }
    val sortFrom = remember { mutableStateListOf<String>() }
    LaunchedEffect(Unit) {
        vm.listAlbums { list ->
            albums = list
            // Vorauswahl: Kamera, Screenshots, Messenger = lose Fotos (sortieren). Alle anderen Alben = deine Ordner.
            val loose = setOf("kamera", "camera", "screenshots", "bildschirmfotos", "download", "downloads", "whatsapp images", "whatsapp", "telegram", "instagram", "facebook", "snapchat", "unbenannt")
            for (al in list) {
                val relL = al.rel.lowercase()
                val messenger = listOf("whatsapp", "telegram", "signal", "messenger", "instagram", "snapchat").any { relL.contains(it) }
                val isLoose = al.name.lowercase() in loose || messenger || al.rel.startsWith("DCIM/")
                if (isLoose) sortFrom.add(al.name) else asFolder.add(al.name)
            }
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Deine Galerie-Alben") },
        text = {
            val a = albums
            if (a == null) Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            else if (a.isEmpty()) Text("Keine Fotos gefunden. Prüfe, ob PhotoChaos Zugriff auf deine Fotos hat (Android-Einstellungen → Apps → PhotoChaos → Berechtigungen).")
            else Column {
                Text("Voreingestellt: Deine Alben werden zu Ordnern, lose Fotos (Kamera, Screenshots, WhatsApp) werden automatisch auf sie verteilt. Du kannst alles ändern.\n„Ordner“: Dieses Album ist schon sortiert. Es wird als Ordner übernommen (Name = Suchwort) und bleibt unberührt.\n„Sortieren“: Diese Fotos liegen lose herum (z. B. Kamera). Die KI verteilt sie auf deine Ordner.", color = MUTED, fontSize = 12.sp)
                OutlinedButton(onWhatsApp, Modifier.fillMaxWidth().padding(top = 6.dp)) { Text("WhatsApp-Ordner direkt einlesen (inkl. Sent/Private)") }
                Row(Modifier.fillMaxWidth().padding(top = 6.dp)) {
                    Text("Album", Modifier.weight(1f), fontWeight = FontWeight.Bold, fontSize = 12.sp)
                    Text("Ordner", Modifier.width(62.dp), fontWeight = FontWeight.Bold, fontSize = 12.sp)
                    Text("Sortieren", Modifier.width(72.dp), fontWeight = FontWeight.Bold, fontSize = 12.sp)
                }
                LazyColumn(Modifier.height(300.dp)) {
                    items(a) { al ->
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text(if (al.rel.lowercase().contains("whatsapp") && !al.name.lowercase().contains("whatsapp")) "WhatsApp ${al.name} (${al.count})" else "${al.name} (${al.count})", Modifier.weight(1f), fontSize = 14.sp)
                            Checkbox(al.name in asFolder, { if (it) asFolder.add(al.name) else asFolder.remove(al.name) }, Modifier.width(62.dp))
                            Checkbox(al.name in sortFrom, { if (it) sortFrom.add(al.name) else sortFrom.remove(al.name) }, Modifier.width(72.dp))
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton({ val a = albums ?: emptyList(); vm.setupImport(a.filter { it.name in asFolder }, sortFrom.toSet()); onDismiss() }, enabled = asFolder.isNotEmpty() || sortFrom.isNotEmpty()) { Text("Alben übernehmen") }
        },
        dismissButton = { TextButton(onDismiss) { Text("Abbrechen") } },
    )
}

@Composable
fun ModelInstallScreen(vm: MainVM) {
    val p by vm.modelProgress.collectAsState()
    val err by vm.modelError.collectAsState()
    Column(Modifier.fillMaxSize().padding(28.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
        Text("PhotoChaos © RM", fontSize = 26.sp, fontWeight = FontWeight.Bold)
        Spacer(16)
        Text("Die KI-Modelle werden einmalig eingerichtet (ca. 300 MB). Danach läuft alles offline.", color = MUTED)
        Spacer(16)
        val pp = p
        if (pp != null) LinearProgressIndicator(progress = { pp }, Modifier.fillMaxWidth())
        if (err != null) {
            Text(err!!, color = Color(0xFFF87171))
            Button({ vm.installModels() }) { Text("Erneut versuchen") }
        }
    }
}


/** Export: alle Ordner zum Ankreuzen. Gewählte Ordner werden als ganz normale Galerie-Alben auf dem Handy angelegt. */
@Composable
fun ExportDialog(vm: MainVM, list: List<ExportItem>) {
    val chosen = remember { mutableStateListOf<String>().apply { addAll(list.filter { it.count > 0 }.map { it.name }) } }
    val total = list.filter { it.name in chosen }.sumOf { it.count }
    AlertDialog(
        onDismissRequest = { vm.closeExport() },
        title = { Text("Ordnerstruktur in die Galerie") },
        text = {
            Column {
                val ps = vm.photos.collectAsState().value
                val nd = ps.count { it.dupGroup > 0 && !it.dupBest }; val nu = ps.count { it.category == UNASSIGNED }; val nb = ps.count { it.sharpLabel == "stark_unscharf" && !it.manualQ }
                Text("Vorschau: ${ps.size} Fotos · $nd Duplikate · $nb stark unscharf · $nu unsicher (bleiben auf dem Stapel). Es wird erst kopiert, wenn du unten bestätigst.", fontWeight = FontWeight.Bold, fontSize = 12.sp)
                Spacer(6)
                Text("Kreuze die Ordner an, die als Album in deine Galerie sollen. Es werden Kopien angelegt (Pictures/<Ordnername>), mit den Original-Dateinamen. Deine Originale bleiben unverändert, schon vorhandene Fotos werden nicht doppelt kopiert.\n„neu“ = wird jetzt kopiert. „schon da“ = diese Fotos liegen schon im gleichnamigen Galerie-Album.", color = MUTED, fontSize = 12.sp)
                Row(Modifier.fillMaxWidth().padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    TextButton({ chosen.clear(); chosen.addAll(list.filter { it.count > 0 }.map { it.name }) }) { Text("Alle neuen") }
                    TextButton({ chosen.clear() }) { Text("Keine") }
                }
                LazyColumn(Modifier.height(320.dp)) {
                    items(list) { it0 ->
                        val on = it0.name in chosen
                        Row(Modifier.fillMaxWidth().clickable(enabled = it0.total > 0) { if (on) chosen.remove(it0.name) else chosen.add(it0.name) }, verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(on, { if (it) chosen.add(it0.name) else chosen.remove(it0.name) }, enabled = it0.total > 0)
                            Column(Modifier.weight(1f)) {
                                Text(it0.name, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                                if (it0.name == DUP_ALBUM) Text("Doppelte Fotos (das beste bleibt im Ordner)", color = MUTED, fontSize = 11.sp)
                                if (it0.name == BLUR_ALBUM) Text("Stark unscharfe Fotos", color = MUTED, fontSize = 11.sp)
                            }
                            Text(if (it0.count > 0) "${it0.count} neu" else if (it0.total > 0) "${it0.total} schon da" else "leer", color = if (it0.count > 0) ACCENT else MUTED, fontSize = 13.sp)
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton({ vm.saveSorted(chosen.toSet()) }, enabled = chosen.isNotEmpty()) { Text(if (total > 0) "Exportieren ($total)" else "Exportieren") } },
        dismissButton = { TextButton({ vm.closeExport() }) { Text("Abbrechen") } },
    )
}


/** Die KI schlägt Ordner vor (Themen und Orte aus deinen Fotos). Gewählte werden angelegt und sofort sortiert. */
@Composable
fun IdeasDialog(vm: MainVM, list: List<FolderIdea>) {
    val chosen = remember { mutableStateListOf<String>().apply { addAll(list.map { it.name }) } }
    AlertDialog(
        onDismissRequest = { vm.closeIdeas() },
        title = { Text("Ordner-Vorschläge der KI") },
        text = {
            Column {
                Text("Die KI hat in deinen Fotos diese Themen und Orte gefunden. Kreuze an, was als Ordner angelegt werden soll. Danach werden die Fotos sortiert, und du kannst die Ordner in die Galerie exportieren. Die Zahl ist die erste Schätzung; wie viele Fotos wirklich in den Ordner kommen, entscheidet der feste KI-Filter.", color = MUTED, fontSize = 12.sp)
                Row(Modifier.fillMaxWidth().padding(top = 6.dp)) {
                    TextButton({ chosen.clear(); chosen.addAll(list.map { it.name }) }) { Text("Alle") }
                    TextButton({ chosen.clear() }) { Text("Keine") }
                }
                LazyColumn(Modifier.height(320.dp)) {
                    items(list) { idea ->
                        val on = idea.name in chosen
                        Row(Modifier.fillMaxWidth().clickable { if (on) chosen.remove(idea.name) else chosen.add(idea.name) }, verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(on, { if (it) chosen.add(idea.name) else chosen.remove(idea.name) })
                            Column(Modifier.weight(1f)) {
                                Text(idea.name, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                                Text(idea.kind, color = MUTED, fontSize = 11.sp)
                            }
                            Text("ca. ${idea.count}", color = ACCENT, fontSize = 13.sp)
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton({ vm.createIdeas(chosen.toSet()) }, enabled = chosen.isNotEmpty()) { Text("Anlegen & sortieren (${chosen.size})") } },
        dismissButton = { TextButton({ vm.closeIdeas() }) { Text("Abbrechen") } },
    )
}
