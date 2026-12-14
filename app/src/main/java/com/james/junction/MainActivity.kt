package com.james.junction

import kotlinx.coroutines.withContext

import kotlinx.coroutines.Dispatchers

import androidx.compose.ui.graphics.Color

import androidx.compose.ui.text.style.TextOverflow

import androidx.compose.runtime.mutableStateListOf

import androidx.compose.foundation.layout.heightIn

import androidx.compose.foundation.lazy.grid.GridCells

import androidx.compose.foundation.lazy.grid.LazyVerticalGrid

import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import android.text.format.DateUtils
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import kotlinx.coroutines.launch

private data class CrashNotice(val switchedBack: Boolean, val report: String, val badResume: Boolean = false)

private var crashNotice by mutableStateOf<CrashNotice?>(null)

class MainActivity : ComponentActivity() {
    private var refresh by mutableIntStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Prefs.init(this)
        val stopped = Prefs.running
        if (stopped.isNotEmpty() && !CrashReport.wasCrash(this)) {
            Prefs.running = ""
        } else if (stopped.isNotEmpty()) {
            Prefs.running = ""
            val badResume = Prefs.resuming.let { id -> Game.fromId(id)?.let { Store.quarantineAutosave(this, it) } } == true
            Prefs.resuming = ""
            val stoppedCore = stopped.substringBefore(':')
            val stoppedGame = Game.fromId(stopped.substringAfter(':', ""))
            val switched = stoppedCore == "swan" && !badResume
            if (switched) { if (stoppedGame != null) Prefs.setCoreFor(stoppedGame, "rearmed") else Prefs.core = "rearmed" }
            crashNotice = CrashNotice(switched, CrashReport.collect(this, stoppedCore), badResume)
        }
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
        setContent { LibraryScreen(refresh) { refresh++ } }
    }

    override fun onResume() {
        super.onResume()
        refresh++
    }
}

private data class ImportJob(val game: Game, val progress: Float, val file: String)

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun LibraryScreen(refresh: Int, bump: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var pickingFor by remember { mutableStateOf<Game?>(null) }
    var optionsFor by remember { mutableStateOf<Game?>(null) }
    var saveImport by remember { mutableStateOf<SaveImportState?>(null) }
    val importScope = rememberCoroutineScope()
    val savePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        val g = pickingFor
        if (uri != null && g != null) importScope.launch {
            val found = withContext(Dispatchers.IO) { runCatching { SaveImport.read(context, uri, g) }.getOrDefault(emptyList()) }
            val name = runCatching {
                context.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)
                    ?.use { if (it.moveToFirst()) it.getString(0) else null }
            }.getOrNull() ?: "Save file"
            if (found.isEmpty()) Toast.makeText(context, "No PS1 saves found in $name", Toast.LENGTH_LONG).show()
            else saveImport = SaveImportState(g, name, found)
        }
    }
    var importJob by remember { mutableStateOf<ImportJob?>(null) }
    var showSettings by remember { mutableStateOf(false) }

    val discPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        val g = pickingFor ?: return@rememberLauncherForActivityResult
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        scope.launch {
            importJob = ImportJob(g, 0f, "")
            try {
                Store.importDiscs(context, g, uris) { p, name -> importJob = ImportJob(g, p, name) }
                Toast.makeText(context, "${g.title} is ready", Toast.LENGTH_SHORT).show()
            } catch (e: Exception) {
                Toast.makeText(context, "Couldn't copy the files: ${e.message}", Toast.LENGTH_LONG).show()
            }
            importJob = null
            bump()
        }
    }
    val coverPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        val g = pickingFor ?: return@rememberLauncherForActivityResult
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch { Store.importCover(context, g, uri); bump() }
    }

    fun play(g: Game, resume: Boolean) {
        context.startActivity(
            Intent(context, PlayerActivity::class.java)
                .putExtra(PlayerActivity.EXTRA_GAME, g.id)
                .putExtra(PlayerActivity.EXTRA_RESUME, resume)
        )
    }

    val mostRecent = Game.entries.filter { Store.isInstalled(context, it) }.maxByOrNull { Prefs.lastPlayed(it) }

    Box(Modifier.fillMaxSize().background(J.bg).padding(horizontal = 24.dp, vertical = 14.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(Modifier.fillMaxWidth().height(44.dp), verticalAlignment = Alignment.CenterVertically) {
                JunctionLogo()
                Spacer(Modifier.weight(1f))
                Box(
                    Modifier.size(44.dp).clip(CircleShape).border(1.dp, J.line, CircleShape)
                        .combinedClickable(role = Role.Button, onClick = { showSettings = true }),
                    contentAlignment = Alignment.Center
                ) { Icon(Icons.Filled.Settings, contentDescription = "Settings", tint = J.text) }
                Spacer(Modifier.width(8.dp))
                Row(
                    Modifier.height(44.dp).clip(RoundedCornerShape(22.dp)).border(1.dp, J.line, RoundedCornerShape(22.dp))
                        .combinedClickable(role = Role.Button, onClick = { (context as? android.app.Activity)?.finishAndRemoveTask() })
                        .padding(start = 12.dp, end = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(Icons.Filled.Close, contentDescription = null, tint = J.text, modifier = Modifier.size(18.dp))
                    Text("Close", style = Type.button.copy(fontSize = Type.body.fontSize, color = J.text))
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Game.entries.forEach { g ->
                    // refresh is read so cards update after imports and play sessions
                    val installed = remember(refresh) { Store.isInstalled(context, g) }
                    GameCard(
                        game = g,
                        refresh = refresh,
                        installed = installed,
                        highlight = g == mostRecent,
                        modifier = Modifier.weight(1f),
                        onPlay = {
                            if (installed) {
                                play(g, Store.stateFile(context, g, Store.SLOT_AUTO).exists())
                            } else {
                                pickingFor = g
                                discPicker.launch(arrayOf("*/*"))
                            }
                        },
                        onLongPress = { optionsFor = g }
                    )
                }
            }
        }
    }

    optionsFor?.let { g ->
        OptionsDialog(
            game = g,
            installed = Store.isInstalled(context, g),
            onDismiss = { optionsFor = null },
            onCover = { optionsFor = null; pickingFor = g; coverPicker.launch("image/*") },
            onAddDiscs = { optionsFor = null; pickingFor = g; discPicker.launch(arrayOf("*/*")) },
            onFresh = { optionsFor = null; play(g, false) },
            onImportSaves = { optionsFor = null; pickingFor = g; savePicker.launch(arrayOf("*/*")) },
            onRemove = { optionsFor = null; Store.removeGame(context, g); bump() },
        )
    }

    saveImport?.let { st ->
        SaveImportDialog(st, onClose = { saveImport = null }, onDone = { n ->
            saveImport = null
            Toast.makeText(context, if (n == 0) "No saves added: the memory card is full" else "Added $n save" + (if (n == 1) "" else "s") + ". Load from the game's Continue screen", Toast.LENGTH_LONG).show()
        })
    }

    importJob?.let { job ->
        Dialog(onDismissRequest = {}) {
            Column(
                Modifier.clip(RoundedCornerShape(18.dp)).background(J.card).padding(20.dp).width(360.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text("Copying ${job.game.title}", style = Type.heading)
                Text(job.file.ifEmpty { "Starting…" }, style = Type.small)
                LinearProgressIndicator(
                    progress = { job.progress },
                    modifier = Modifier.fillMaxWidth(),
                    color = currentAccent.color,
                    trackColor = J.line
                )
                Text("${(job.progress * 100).toInt()}% · keep Junction open until this finishes", style = Type.small)
            }
        }
    }

    if (showSettings) SettingsScreen(onClose = { showSettings = false })

    crashNotice?.let { n ->
        Dialog(onDismissRequest = { crashNotice = null }) {
            Column(
                Modifier.clip(RoundedCornerShape(18.dp)).background(J.card).padding(20.dp).width(400.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text("The emulator stopped", style = Type.heading)
                Text(
                    if (n.badResume) "The emulator stopped while loading the Sharper autosave, so that autosave has been put aside. Your other saves and memory card are safe. Copy the report and send it to Claude."
                    else if (n.switchedBack) "The Sharper emulator closed unexpectedly, so Junction has switched this game back to Standard. Your saves are safe. Copy the report and send it to Claude to get it fixed."
                    else "The game closed unexpectedly. Your saves are safe. Copy the report and send it to Claude if it keeps happening.",
                    style = Type.small
                )
                Pill("Copy crash report", {
                    val cm = context.getSystemService(android.content.ClipboardManager::class.java)
                    cm.setPrimaryClip(android.content.ClipData.newPlainText("Junction crash report", n.report))
                    Toast.makeText(context, "Report copied", Toast.LENGTH_SHORT).show()
                }, Modifier.fillMaxWidth(), filled = true)
                Pill("Close", { crashNotice = null }, Modifier.fillMaxWidth())
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun GameCard(
    game: Game,
    refresh: Int,
    installed: Boolean,
    highlight: Boolean,
    modifier: Modifier,
    onPlay: () -> Unit,
    onLongPress: () -> Unit,
) {
    val context = LocalContext.current
    val accent = currentAccent
    val cover = remember(refresh) {
        Store.coverFile(context, game).takeIf { it.exists() }?.let { f ->
            runCatching { BitmapFactory.decodeFile(f.absolutePath)?.asImageBitmap() }.getOrNull()
        }
    }
    val hasAutosave = remember(refresh) { Store.stateFile(context, game, Store.SLOT_AUTO).exists() }
    val subtitle = remember(refresh) {
        if (!installed) "Tap below to add your disc files"
        else {
            val parts = mutableListOf<String>()
            val discs = Store.discCount(context, game)
            parts += if (discs > 1) "Disc ${Prefs.lastDisc(game) + 1} of $discs" else "Ready"
            val play = Prefs.playMs(game)
            if (play > 60_000) parts += Store.formatPlay(play)
            val last = Prefs.lastPlayed(game)
            if (last > 0) parts += DateUtils.getRelativeTimeSpanString(last, System.currentTimeMillis(), DateUtils.DAY_IN_MILLIS).toString().lowercase()
            parts.joinToString(" · ")
        }
    }

    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(172.dp)
                .then(if (highlight) Modifier.border(2.dp, accent.color, RoundedCornerShape(20.dp)).padding(4.dp) else Modifier)
                .clip(RoundedCornerShape(18.dp))
                .background(J.card)
                .combinedClickable(onClick = onPlay, onLongClick = onLongPress),
            contentAlignment = Alignment.Center
        ) {
            if (cover != null) {
                Image(cover, contentDescription = "${game.title} cover", contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            } else {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(game.numeral, style = Type.heading.copy(fontSize = 44.sp, color = J.muted))
                    Text("Hold to set cover art", style = Type.small, textAlign = TextAlign.Center)
                }
            }
        }
        Column(Modifier.padding(horizontal = 4.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(game.title, style = Type.title, maxLines = 1)
            Text(subtitle, style = Type.small, maxLines = 1)
        }
        Pill(
            text = when {
                !installed -> "Add disc files"
                hasAutosave -> "Continue"
                else -> "Start"
            },
            onClick = onPlay,
            filled = highlight || !installed && Game.entries.none { Store.isInstalled(context, it) } && game == Game.FF7,
            modifier = Modifier.fillMaxWidth()
        )
    }
}

@Composable
private fun OptionsDialog(
    game: Game,
    installed: Boolean,
    onDismiss: () -> Unit,
    onCover: () -> Unit,
    onAddDiscs: () -> Unit,
    onFresh: () -> Unit,
    onImportSaves: () -> Unit,
    onRemove: () -> Unit,
) {
    var confirmRemove by remember { mutableStateOf(false) }
    Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier.clip(RoundedCornerShape(18.dp)).background(J.card).padding(20.dp).width(380.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(game.title, style = Type.heading)
            Pill("Set cover art from a photo", onCover, Modifier.fillMaxWidth())
            Pill(if (installed) "Add or replace disc files" else "Add disc files", onAddDiscs, Modifier.fillMaxWidth())
            Pill("Import saves from a file", onImportSaves, Modifier.fillMaxWidth())
            if (installed) {
                Pill("Start from title screen (skip autosave)", onFresh, Modifier.fillMaxWidth())
                if (!confirmRemove) {
                    Pill("Remove disc files", { confirmRemove = true }, Modifier.fillMaxWidth())
                } else {
                    Text("This deletes the copied disc files from Junction. Your saves and save states are kept.", style = Type.small)
                    Pill("Yes, remove disc files", onRemove, Modifier.fillMaxWidth(), filled = true)
                }
            }
            Pill("Close", onDismiss, Modifier.fillMaxWidth())
        }
    }
}

@Composable
private fun SettingsScreen(onClose: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var hasBios by remember { mutableStateOf(Store.hasBios(context)) }
    val biosPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            val msg = try { Store.importBios(context, uri) } catch (e: Throwable) { "Couldn't add the BIOS: ${e.message ?: e.javaClass.simpleName}" }
            hasBios = Store.hasBios(context)
            Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
        }
    }
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize().background(J.bg).padding(horizontal = 24.dp, vertical = 14.dp)) {
            Column {
                Row(Modifier.fillMaxWidth().height(44.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Settings", style = Type.heading.copy(fontSize = 22.sp))
                    Spacer(Modifier.weight(1f))
                    Box(
                        Modifier.size(44.dp).clip(CircleShape).border(1.dp, J.line, CircleShape)
                            .combinedClickableCompat(onClose),
                        contentAlignment = Alignment.Center
                    ) { Icon(Icons.Filled.Close, contentDescription = "Close settings", tint = J.text) }
                }
                Gap(12.dp)
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    key(hasBios) { SettingsPanel() }
                    Tile(
                        "PS1 BIOS (optional)",
                        if (hasBios) "${Store.biosLabel(context)} BIOS added. Better compatibility, and the Sharper emulator is unlocked" else "Optional. A PS1 or PS2 BIOS from your own console improves compatibility and unlocks the Sharper emulator"
                    ) { Pill(if (hasBios) "Replace" else "Add BIOS file", { biosPicker.launch(arrayOf("*/*")) }) }
                    Tile("About", "Junction ${context.packageManager.getPackageInfo(context.packageName, 0).versionName} · PS1 emulation by PCSX ReARMed · Cheat codes are for US (NTSC-U) discs") {}
                    Gap(20.dp)
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
private fun Modifier.combinedClickableCompat(onClick: () -> Unit): Modifier =
    this.combinedClickable(role = Role.Button, onClick = onClick)


data class SaveImportState(val game: Game, val fileName: String, val found: List<SaveImport.Found>)

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SaveImportDialog(st: SaveImportState, onClose: () -> Unit, onDone: (Int) -> Unit) {
    val context = LocalContext.current
    val card = remember { SaveImport.loadCard(context, st.game) }
    val free = remember { SaveImport.freeBlocks(card) }
    val picked = remember { mutableStateListOf<Int>().apply { st.found.forEachIndexed { i, f -> if (f.usable) add(i) } } }
    val needed = picked.sumOf { st.found[it].blocks }
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(
            Modifier.padding(vertical = 12.dp).width(640.dp).clip(RoundedCornerShape(18.dp)).background(J.card).padding(horizontal = 18.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text("Import saves · ${st.game.title}", style = Type.heading)
            val usable = st.found.count { it.usable }
            Text("${st.fileName} · ${st.found.size} save" + (if (st.found.size == 1) "" else "s") + " found" +
                (if (usable < st.found.size) " · ${st.found.size - usable} can't be used (other game or region)" else ""), style = Type.small)
            LazyVerticalGrid(
                columns = GridCells.Fixed(2),
                modifier = Modifier.heightIn(max = 210.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                items(st.found.size) { i ->
                    val f = st.found[i]
                    val on = i in picked
                    Row(
                        Modifier.fillMaxWidth().height(52.dp).clip(RoundedCornerShape(12.dp))
                            .background(if (on) Color(0xFF1E1B18) else Color(0xFF141210))
                            .then(if (f.usable) Modifier.combinedClickable(role = Role.Checkbox, onClick = { if (on) picked.remove(i) else picked.add(i) }) else Modifier)
                            .padding(horizontal = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Box(
                            Modifier.size(22.dp).clip(RoundedCornerShape(6.dp))
                                .background(if (on) currentAccent.color else Color.Transparent)
                                .border(1.5.dp, if (on) currentAccent.color else J.line, RoundedCornerShape(6.dp)),
                            contentAlignment = Alignment.Center
                        ) { if (on) Text("✓", style = Type.small.copy(color = currentAccent.onColor)) }
                        Column(Modifier.weight(1f)) {
                            Text(f.title, style = Type.button.copy(fontSize = Type.body.fontSize, color = if (f.usable) J.text else J.muted), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                if (!f.forThisGame) "Not a ${st.game.title} save"
                                else if (f.region != "US") "${f.region} disc save: won't load on US discs"
                                else f.detail,
                                style = Type.small, maxLines = 1, overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
            Text("Your memory card has $free of 15 blocks free. These saves need $needed." +
                (if (needed > free) " Untick some, or delete old saves in the game first." else " Your own saves stay."), style = Type.small)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Pill("Cancel", onClose, Modifier.weight(1f))
                Pill(
                    if (picked.isEmpty()) "Pick saves to add" else "Add ${picked.size} save" + (if (picked.size == 1) "" else "s") + " to card",
                    {
                        if (picked.isNotEmpty() && needed <= free) {
                            val n = SaveImport.addToCard(context, st.game, picked.sorted().map { st.found[it] })
                            onDone(n)
                        }
                    },
                    Modifier.weight(1f), filled = true
                )
            }
        }
    }
}
