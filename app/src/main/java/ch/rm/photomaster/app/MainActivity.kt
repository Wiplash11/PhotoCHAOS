@file:OptIn(ExperimentalMaterial3Api::class)

package ch.rm.photomaster.app

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.viewmodel.compose.viewModel

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    primary = Color(0xFF34D399), onPrimary = Color(0xFF04120C), background = Color(0xFF06070A), surface = Color(0xFF080A0E), surfaceVariant = Color(0xFF141821),
                    onBackground = Color(0xFFE9ECF2), onSurface = Color(0xFFE9ECF2), secondaryContainer = Color(0xFF12261F),
                ),
            ) { Root(viewModel()) }
        }
    }
}

private fun hasPhotoAccess(a: android.content.Context): Boolean {
    fun g(p: String) = ContextCompat.checkSelfPermission(a, p) == PackageManager.PERMISSION_GRANTED
    return if (Build.VERSION.SDK_INT >= 33) g(Manifest.permission.READ_MEDIA_IMAGES) || (Build.VERSION.SDK_INT >= 34 && g("android.permission.READ_MEDIA_VISUAL_USER_SELECTED"))
    else g(Manifest.permission.READ_EXTERNAL_STORAGE)
}

@Composable
fun Root(vm: MainVM) {
    val ctx = LocalContext.current
    val photos by vm.photos.collectAsState()
    val folders by vm.folders.collectAsState()
    val ready by vm.modelsReady.collectAsState()
    val progress by vm.progress.collectAsState()
    val message by vm.message.collectAsState()
    val pendingTab by vm.pendingTab.collectAsState()
    val pendingFolder by vm.pendingOpenFolder.collectAsState()
    val delReq by vm.deleteReq.collectAsState()
    val exportItems by vm.exportItems.collectAsState()
    val ideaList by vm.ideas.collectAsState()
    val snack = remember { SnackbarHostState() }
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var openFolder by remember { mutableStateOf<String?>(null) }
    var albums by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    val folderNames = folders.map { it.name }

    LaunchedEffect(message) { message?.let { m -> val withUndo = vm.offerUndo; val r = snack.showSnackbar(m, actionLabel = if (withUndo) "Rückgängig" else null); vm.message.value = null; if (r == SnackbarResult.ActionPerformed && withUndo) vm.undo() } }
    LaunchedEffect(pendingTab) { pendingTab?.let { tab = it; openFolder = null; vm.pendingTab.value = null } }
    LaunchedEffect(pendingFolder) { pendingFolder?.let { openFolder = it; vm.pendingOpenFolder.value = null } }
    BackHandler(enabled = openFolder != null) { openFolder = null }

    val busy = progress != null
    DisposableEffect(busy) {
        val w = (ctx as? Activity)?.window
        if (busy) w?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onDispose { w?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
    }

    val deleteLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { r -> vm.onDeleteResult(r.resultCode == Activity.RESULT_OK) }
    LaunchedEffect(delReq) { delReq?.let { deleteLauncher.launch(IntentSenderRequest.Builder(it.sender).build()) } }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia()) { uris -> if (uris.isNotEmpty()) vm.importUris(uris) }
    val treePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            try { ctx.contentResolver.takePersistableUriPermission(uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (e: Exception) { }
            vm.importTree(uri)
        }
    }
    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { _ ->
        if (hasPhotoAccess(ctx)) albums = true else vm.toast("Ohne Zugriff auf deine Fotos kann ich nichts importieren. Du kannst stattdessen „Fotos wählen“ benutzen.")
    }
    fun startImport() {
        if (!ready) { vm.toast("Die KI-Modelle werden noch eingerichtet."); return }
        if (hasPhotoAccess(ctx)) albums = true
        else permLauncher.launch(
            if (Build.VERSION.SDK_INT >= 34) arrayOf(Manifest.permission.READ_MEDIA_IMAGES, "android.permission.READ_MEDIA_VISUAL_USER_SELECTED", Manifest.permission.ACCESS_MEDIA_LOCATION, Manifest.permission.POST_NOTIFICATIONS)
            else if (Build.VERSION.SDK_INT >= 33) arrayOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.ACCESS_MEDIA_LOCATION, Manifest.permission.POST_NOTIFICATIONS)
            else if (Build.VERSION.SDK_INT >= 29) arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.ACCESS_MEDIA_LOCATION)
            else arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
        )
    }
    fun startPick() { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(snack) },
        topBar = {
            TopAppBar(
                title = { Text("PhotoChaos © RM", fontWeight = FontWeight.Bold, fontSize = 20.sp) },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface),
                actions = {
                    TextButton({ menu = true }) { Text("⋮", fontSize = 22.sp, color = Color.White) }
                    DropdownMenu(menu, { menu = false }) {
                        DropdownMenuItem({ Text("Aus Galerie importieren") }, { menu = false; startImport() })
                        DropdownMenuItem({ Text("Einzelne Fotos wählen") }, { menu = false; startPick() })
                        DropdownMenuItem({ Text("Diagnose") }, { menu = false; tab = 4; vm.runDiagnose() })
                    }
                },
            )
        },
        bottomBar = {
            NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
                val items = listOf("🌀" to "Strudel", "🖼" to "Fotos", "📅" to "Zeitstrahl", "🤖" to "Agent", "⚙" to "Mehr")
                items.forEachIndexed { i, (ic, label) ->
                    NavigationBarItem(selected = tab == i, onClick = { tab = i; openFolder = null }, icon = { Text(ic, fontSize = 20.sp) }, label = { Text(label, fontSize = 11.sp) })
                }
            }
        },
    ) { pad ->
        Box(Modifier.fillMaxSize().padding(pad)) {
            if (!ready) ModelInstallScreen(vm)
            else {
                val of = openFolder
                if (of != null) FolderScreen(vm, of, photos, folderNames) { openFolder = null }
                else when (tab) {
                    0 -> HomeTab(vm, photos, folders, { startImport() }, { startPick() }) { openFolder = it }
                    1 -> PhotosTab(vm, photos, folderNames)
                    2 -> TimelineTab(vm, photos, folderNames)
                    3 -> AgentTab(vm)
                    else -> MoreTab(vm, photos)
                }
            }
        }
    }
    if (albums) AlbumDialog(vm, { albums = false }, { albums = false; treePicker.launch(null) })
    val wa by vm.waOffer.collectAsState()
    wa?.let { o ->
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { vm.keepWhatsApp() },
            title = { androidx.compose.material3.Text("WhatsApp-Ordner leeren?") },
            text = { androidx.compose.material3.Text("${o.copied.size} Bild(er) liegen jetzt sicher kopiert in deinen Ordnern. Soll ich die Originale aus dem WhatsApp-Ordner entfernen, damit er leer ist? Android fragt dafür noch einmal nach. Wenn du „Behalten“ wählst, bleibt alles unverändert.") },
            confirmButton = { androidx.compose.material3.TextButton({ vm.confirmEmptyWhatsApp() }) { androidx.compose.material3.Text("Originale entfernen") } },
            dismissButton = { androidx.compose.material3.TextButton({ vm.keepWhatsApp() }) { androidx.compose.material3.Text("Behalten") } },
        )
    }
    exportItems?.let { ExportDialog(vm, it) }
    ideaList?.let { IdeasDialog(vm, it) }
}
