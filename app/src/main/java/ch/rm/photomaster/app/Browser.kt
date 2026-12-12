@file:OptIn(ExperimentalFoundationApi::class, ExperimentalMaterial3Api::class)

package ch.rm.photomaster.app

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.foundation.layout.offset
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

@Composable
fun Thumb(vm: MainVM, id: Long, modifier: Modifier = Modifier, crop: Boolean = true) {
    val bmp by produceState<ImageBitmap?>(null, id) { value = vm.thumb(id) }
    val b = bmp
    if (b != null) Image(b, null, modifier, contentScale = if (crop) ContentScale.Crop else ContentScale.Fit)
    else Box(modifier.background(Color(0xFF222936)))
}

/** Die „Kugel“: importierte Fotos liegen als Stapel in der Mitte, bis sie in deine Ordner sortiert werden. */
@Composable
fun Pile(vm: MainVM, ids: List<Long>, modifier: Modifier = Modifier) {
    val shown = ids.take(40)
    Box(modifier.size(280.dp), contentAlignment = Alignment.Center) {
        Box(
            Modifier.size(270.dp).clip(CircleShape).background(Brush.radialGradient(listOf(Color(0xFF2B3446), Color(0xFF111620))))
                .border(1.dp, Color(0xFF3B4659), CircleShape)
        )
        val n = shown.size
        val radius = 105f
        val spin by rememberInfiniteTransition(label = "strudel").animateFloat(
            initialValue = 0f, targetValue = 360f,
            animationSpec = infiniteRepeatable(tween(durationMillis = 80000, easing = LinearEasing), RepeatMode.Restart), label = "winkel",
        )
        Box(Modifier.size(280.dp).graphicsLayer { rotationZ = spin }, contentAlignment = Alignment.Center) {
            for ((i, id) in shown.withIndex()) {
                val r = radius * sqrt((i + 0.5f) / n)
                val a = i * 2.39996f
                Thumb(
                    vm, id,
                    Modifier.offset(x = (r * cos(a)).dp, y = (r * sin(a)).dp).size(58.dp).rotate(((i * 37) % 36 - 18).toFloat())
                        .clip(RoundedCornerShape(6.dp)).border(1.5.dp, Color.White.copy(alpha = 0.85f), RoundedCornerShape(6.dp)),
                )
            }
        }
        Box(Modifier.size(270.dp).clip(CircleShape).background(Brush.radialGradient(listOf(Color.Transparent, Color(0x66000000)))))
        Surface(shape = RoundedCornerShape(50), color = Color(0xCC0F1218), modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 6.dp)) {
            Text("${ids.size} Fotos", Modifier.padding(horizontal = 14.dp, vertical = 5.dp), color = Color.White, fontWeight = FontWeight.Bold, fontSize = 14.sp)
        }
    }
}

/** Fotogitter mit Auswahl (lange drücken), Verschieben, Löschen und Großansicht. Wird von allen Reitern benutzt. */
@Composable
fun PhotoBrowser(vm: MainVM, list: List<Photo>, folderNames: List<String>, modifier: Modifier = Modifier, header: @Composable () -> Unit = {}, emptyText: String = "Keine Fotos.") {
    var selected by remember { mutableStateOf(setOf<Long>()) }
    var viewIndex by remember { mutableStateOf<Int?>(null) }
    var moveFor by remember { mutableStateOf<Set<Long>?>(null) }
    var deleteFor by remember { mutableStateOf<Set<Long>?>(null) }
    val alive = list.map { it.id }.toSet()
    val sel = selected.filter { it in alive }.toSet()

    Column(modifier.fillMaxSize()) {
        header()
        if (sel.isNotEmpty()) {
            Surface(color = Color(0xFF1E2A44), modifier = Modifier.fillMaxWidth()) {
                Row(Modifier.padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("${sel.size} gewählt", Modifier.padding(start = 6.dp), color = Color.White, fontWeight = FontWeight.Bold)
                    Box(Modifier.weight(1f))
                    TextButton({ selected = alive }) { Text("Alle") }
                    TextButton({ moveFor = sel }) { Text("Verschieben") }
                    TextButton({ deleteFor = sel }) { Text("Löschen", color = Color(0xFFF87171)) }
                    TextButton({ selected = emptySet() }) { Text("✕") }
                }
            }
        }
        if (list.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text(emptyText, color = Color(0xFF9CA3AF), modifier = Modifier.padding(24.dp)) }
        } else {
            LazyVerticalGrid(GridCells.Adaptive(94.dp), Modifier.fillMaxSize().padding(horizontal = 2.dp), horizontalArrangement = Arrangement.spacedBy(2.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                items(list.size, key = { list[it].id }) { i ->
                    val p = list[i]
                    val isSel = p.id in sel
                    Box(
                        Modifier.aspectRatio(1f).combinedClickable(
                            onClick = { if (sel.isNotEmpty()) selected = if (isSel) sel - p.id else sel + p.id else viewIndex = i },
                            onLongClick = { selected = if (isSel) sel - p.id else sel + p.id },
                        )
                    ) {
                        Thumb(vm, p.id, Modifier.fillMaxSize().alpha(if (isSel) 0.55f else 1f))
                        Row(Modifier.align(Alignment.BottomStart).padding(2.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                            if (p.dupGroup > 0 && !p.dupBest) Badge("DUP", Color(0xFFF59E0B))
                            if (p.sharpLabel == "stark_unscharf") Badge("UNSCHARF", Color(0xFFEF4444))
                        }
                        if (isSel) Box(Modifier.align(Alignment.TopEnd).padding(4.dp).size(22.dp).clip(CircleShape).background(Color(0xFF3B82F6)), contentAlignment = Alignment.Center) { Text("✓", color = Color.White, fontSize = 13.sp) }
                    }
                }
            }
        }
    }

    moveFor?.let { ids ->
        AlertDialog(
            onDismissRequest = { moveFor = null },
            title = { Text("Verschieben nach …") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (folderNames.isEmpty()) Text("Lege zuerst einen Ordner an (Reiter „Sortieren“).")
                    for (f in folderNames) OutlinedButton({ vm.assign(ids, f); moveFor = null; selected = emptySet() }, Modifier.fillMaxWidth()) { Text(f.split("/").last()) }
                    OutlinedButton({ vm.assign(ids, null); moveFor = null; selected = emptySet() }, Modifier.fillMaxWidth()) { Text(UNASSIGNED) }
                }
            },
            confirmButton = {}, dismissButton = { TextButton({ moveFor = null }) { Text("Abbrechen") } },
        )
    }
    deleteFor?.let { ids ->
        AlertDialog(
            onDismissRequest = { deleteFor = null },
            title = { Text("${ids.size} Foto(s) löschen?") },
            text = { Text("„Vom Handy löschen“ entfernt die Originale aus deiner Galerie (Android fragt noch einmal nach). „Nur aus PhotoChaos“ nimmt sie aus dieser App, die Originale bleiben erhalten.") },
            confirmButton = {
                Column(horizontalAlignment = Alignment.End) {
                    TextButton({ vm.requestDeviceDelete(ids); deleteFor = null; selected = emptySet() }) { Text("Vom Handy löschen", color = Color(0xFFF87171)) }
                    TextButton({ vm.removeFromApp(ids); deleteFor = null; selected = emptySet() }) { Text("Nur aus PhotoChaos entfernen") }
                }
            },
            dismissButton = { TextButton({ deleteFor = null }) { Text("Abbrechen") } },
        )
    }
    viewIndex?.let { start -> if (start in list.indices) Viewer(vm, list, start, folderNames, onClose = { viewIndex = null }, onMove = { moveFor = setOf(it) }, onDelete = { deleteFor = setOf(it) }) }
}

@Composable
private fun Badge(t: String, c: Color) {
    Box(Modifier.clip(RoundedCornerShape(3.dp)).background(c.copy(alpha = 0.92f)).padding(horizontal = 3.dp, vertical = 1.dp)) { Text(t, fontSize = 8.sp, color = Color.White, fontWeight = FontWeight.Bold) }
}

@Composable
fun Viewer(vm: MainVM, list: List<Photo>, start: Int, folderNames: List<String>, onClose: () -> Unit, onMove: (Long) -> Unit, onDelete: (Long) -> Unit) {
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        val pager = rememberPagerState(initialPage = start) { list.size }
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            HorizontalPager(pager, Modifier.fillMaxSize()) { page ->
                val p = list[page]
                val bmp by produceState<ImageBitmap?>(null, p.id) { value = vm.full(p) }
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    val b = bmp
                    if (b != null) Image(b, null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
                    else { Thumb(vm, p.id, Modifier.fillMaxSize(), crop = false); CircularProgressIndicator() }
                }
            }
            val cur = list[pager.currentPage.coerceIn(0, list.size - 1)]
            Column(Modifier.align(Alignment.TopStart).fillMaxWidth().background(Brush.verticalGradient(listOf(Color(0xCC000000), Color.Transparent))).padding(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(cur.name, color = Color.White, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f), maxLines = 1)
                    TextButton(onClose) { Text("Schließen", color = Color.White) }
                }
            }
            Column(Modifier.align(Alignment.BottomStart).fillMaxWidth().background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xDD000000)))).padding(12.dp)) {
                val tags = MainVM.tagNames(cur).joinToString(", ")
                Text("Ordner: ${cur.category?.split("/")?.last() ?: "noch auf dem Stapel"}", color = Color.White)
                if (tags.isNotEmpty()) Text("KI erkennt: $tags", color = Color(0xFFCBD5E1), fontSize = 13.sp)
                Text(
                    listOfNotNull(cur.date ?: "Datum unbekannt", cur.sharpLabel?.replace("_", " "), if (cur.dupGroup > 0) (if (cur.dupBest) "beste Version" else "Duplikat") else null).joinToString(" · "),
                    color = Color(0xFF94A3B8), fontSize = 12.sp,
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton({ onMove(cur.id) }) { Text("Verschieben") }
                    TextButton({ onDelete(cur.id) }) { Text("Löschen", color = Color(0xFFF87171)) }
                }
            }
        }
    }
}
