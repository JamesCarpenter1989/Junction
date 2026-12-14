package com.james.junction

import android.graphics.BitmapFactory
import android.text.format.DateUtils
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog

enum class MenuTab(val label: String) { Saves("Saves"), Cheats("Cheats"), Editor("Editor"), Graphics("Graphics"), Disc("Disc") }

/** Everything the menu needs from the running game. */
interface GameMenuActions : EditorHost {
    override val game: Game
    fun resume()
    fun quit()
    fun saveSlot(slot: Int)
    fun loadSlot(slot: Int)
    fun setCheat(id: String, code: String, on: Boolean)
    fun addCustomCheat(name: String, code: String)
    fun removeCustomCheat(cheat: CustomCheat)
    fun settingsChanged()
    fun changeDisc(index: Int)
}

@Composable
fun GameMenu(
    actions: GameMenuActions,
    tab: MenuTab,
    onTab: (MenuTab) -> Unit,
    slotsVersion: Int,
    discs: Int,
    currentDisc: Int,
) {
    Box(
        Modifier.fillMaxSize().background(J.bg.copy(alpha = 0.94f)).padding(horizontal = 24.dp, vertical = 14.dp)
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(Modifier.fillMaxWidth().height(44.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                MenuTab.entries.forEach { t ->
                    if (t != MenuTab.Disc || discs > 1) {
                        Pill(if (t == MenuTab.Disc) "Disc ${currentDisc + 1}/$discs" else t.label, { onTab(t) }, selected = tab == t)
                    }
                }
                Spacer(Modifier.weight(1f))
                Pill("Quit", actions::quit)
                Pill("Resume", actions::resume, filled = true)
            }
            Box(Modifier.fillMaxSize()) {
                when (tab) {
                    MenuTab.Saves -> SavesTab(actions, slotsVersion)
                    MenuTab.Cheats -> CheatsTab(actions)
                    MenuTab.Editor -> EditorTab(actions)
                    MenuTab.Graphics -> Column(Modifier.verticalScroll(rememberScrollState())) {
                        SettingsPanel(inGame = true, game = actions.game, onChanged = actions::settingsChanged)
                        Gap(10.dp)
                        val ctx = androidx.compose.ui.platform.LocalContext.current
                        Pill("Copy log for Claude", {
                            val text = CrashReport.collect(ctx, Store.activeCore(ctx, actions.game), live = true)
                            val cm = ctx.getSystemService(android.content.ClipboardManager::class.java)
                            cm.setPrimaryClip(android.content.ClipData.newPlainText("Junction log", text))
                            android.widget.Toast.makeText(ctx, "Log copied", android.widget.Toast.LENGTH_SHORT).show()
                        }, Modifier.fillMaxWidth())
                        Gap(16.dp)
                    }
                    MenuTab.Disc -> DiscTab(actions, discs, currentDisc)
                }
            }
        }
    }
}

@Composable
private fun SavesTab(actions: GameMenuActions, version: Int) {
    val context = LocalContext.current
    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        val otherCount = remember(version) {
            val swan = Store.activeCore(context, actions.game) == "swan"
            val dir = java.io.File(context.filesDir, if (swan) "states/${actions.game.id}" else "states/${actions.game.id}/swan")
            dir.listFiles { f -> f.name.endsWith(".state") }?.size ?: 0
        }
        if (otherCount > 0) Text(
            "This game also has $otherCount save point" + (if (otherCount == 1) "" else "s") + " made on the " +
                (if (Store.activeCore(context, actions.game) == "swan") "Standard" else "Sharper") +
                " emulator. They're kept safe: switch this game's emulator under Graphics to use them. In-game memory card saves work on both.",
            style = Type.small
        )
        Store.SLOTS.chunked(4).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                row.forEach { slot ->
                    val stateFile = Store.stateFile(context, actions.game, slot)
                    val exists = remember(version) { stateFile.exists() }
                    val thumb = remember(version) {
                        Store.thumbFile(context, actions.game, slot).takeIf { it.exists() }?.let { f ->
                            runCatching { BitmapFactory.decodeFile(f.absolutePath)?.asImageBitmap() }.getOrNull()
                        }
                    }
                    val time = remember(version) { Prefs.slotTime(actions.game, slot) }
                    Column(
                        Modifier.weight(1f).clip(RoundedCornerShape(16.dp)).background(J.card)
                            .then(if (exists) Modifier else Modifier.border(1.dp, J.line, RoundedCornerShape(16.dp))),
                    ) {
                        Box(Modifier.fillMaxWidth().aspectRatio(4f / 3f).background(J.card2), contentAlignment = Alignment.Center) {
                            if (thumb != null) Image(thumb, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                            else Text(if (exists) "Saved" else "Empty", style = Type.small)
                        }
                        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(Store.slotName(slot), style = Type.label)
                            Text(
                                if (exists && time > 0) {
                                    DateUtils.getRelativeTimeSpanString(time, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS).toString() +
                                        " · " + Store.formatPlay(Prefs.slotPlay(actions.game, slot))
                                } else if (slot == Store.SLOT_AUTO) "Saved when you leave" else "Nothing saved yet",
                                style = Type.small, maxLines = 1
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                if (slot != Store.SLOT_AUTO) {
                                    Pill("Save", { actions.saveSlot(slot) }, Modifier.weight(1f), height = 38.dp)
                                }
                                Pill("Load", { actions.loadSlot(slot) }, Modifier.weight(1f), enabled = exists, height = 38.dp, filled = exists)
                            }
                        }
                    }
                }
            }
        }
        Text("Save states capture the exact moment. In-game saves on the memory card are kept automatically too.", style = Type.small)
        Gap(16.dp)
    }
}

@Composable
private fun CheatsTab(actions: GameMenuActions) {
    val defs = remember { Cheats.forGame(actions.game) }
    var states by remember { mutableStateOf(defs.associate { it.id to Prefs.cheatOn(actions.game, it.id) }) }
    var custom by remember { mutableStateOf(Prefs.customCheats(actions.game)) }
    var customStates by remember { mutableStateOf(custom.associate { it.id to Prefs.cheatOn(actions.game, "c_" + it.id) }) }
    var adding by remember { mutableStateOf(false) }

    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        defs.chunked(3).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                row.forEach { d ->
                    val on = states[d.id] == true
                    Tile(d.name, d.desc, Modifier.weight(1f)) {
                        Toggle(on, d.name) { v ->
                            states = states + (d.id to v)
                            actions.setCheat(d.id, d.code, v)
                        }
                    }
                }
                repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }

        SectionLabel("Your own codes")
        custom.forEach { c ->
            val on = customStates[c.id] == true
            Tile(c.name, c.code.replace("+", "  ")) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Pill("Delete", {
                        actions.removeCustomCheat(c)
                        custom = custom - c
                    }, height = 38.dp)
                    Toggle(on, c.name) { v ->
                        customStates = customStates + (c.id to v)
                        actions.setCheat("c_" + c.id, c.code, v)
                    }
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Pill("Add a GameShark code", { adding = true })
            Text("Codes are for US (NTSC-U) discs. Some cheats need a save and reload to show.", style = Type.small)
        }
        Gap(16.dp)
    }

    if (adding) {
        AddCheatDialog(
            onDismiss = { adding = false },
            onAdd = { name, code ->
                adding = false
                actions.addCustomCheat(name, code)
                custom = Prefs.customCheats(actions.game)
                customStates = custom.associate { it.id to Prefs.cheatOn(actions.game, "c_" + it.id) }
            }
        )
    }
}

@Composable
private fun AddCheatDialog(onDismiss: () -> Unit, onAdd: (String, String) -> Unit) {
    var name by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    val accent = currentAccent
    val colors = OutlinedTextFieldDefaults.colors(
        focusedTextColor = J.text, unfocusedTextColor = J.text,
        focusedBorderColor = accent.color, unfocusedBorderColor = J.line,
        focusedLabelColor = J.muted, unfocusedLabelColor = J.muted, cursorColor = accent.color,
    )
    Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier.clip(RoundedCornerShape(18.dp)).background(J.card).padding(20.dp).width(420.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text("Add a cheat code", style = Type.heading)
            OutlinedTextField(name, { name = it }, label = { Text("Name") }, singleLine = true, colors = colors, modifier = Modifier.fillMaxWidth(), textStyle = Type.body)
            OutlinedTextField(
                code, { code = it; error = null },
                label = { Text("Code, e.g. 8009D260 967F") },
                colors = colors, modifier = Modifier.fillMaxWidth().height(120.dp), textStyle = Type.body,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters)
            )
            error?.let { Text(it, style = Type.small.copy(color = accent.color)) }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Pill("Cancel", onDismiss, Modifier.weight(1f))
                Pill("Add", {
                    val clean = Cheats.normalise(code)
                    if (clean == null) error = "That doesn't look like a code. Each line should be 8 characters, a space, then 4."
                    else onAdd(name.ifBlank { "Custom code" }, clean)
                }, Modifier.weight(1f), filled = true)
            }
        }
    }
}

@Composable
private fun DiscTab(actions: GameMenuActions, discs: Int, current: Int) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("When the game asks for the next disc, pick it here and press Resume.", style = Type.body)
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            for (i in 0 until discs) {
                Pill("Disc ${i + 1}", { actions.changeDisc(i) }, filled = i == current, modifier = Modifier.width(120.dp))
            }
        }
    }
}
