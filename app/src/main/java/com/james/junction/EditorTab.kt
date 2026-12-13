package com.james.junction

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import kotlinx.coroutines.launch
import java.text.NumberFormat

/** What the Editor tab needs from the running game. */
interface EditorHost {
    val game: Game
    val mem: Mem
    /** Time of the newest backup, or null. */
    val lastBackupText: String?
    val canUndo: Boolean
    /** Makes a backup save state if the newest one is more than a few seconds old. */
    suspend fun backupBeforeEdit()
    fun undoEdit()
    fun toast(text: String)
}

private enum class EditorSub { Party, Inventory, Extras }

@Composable
fun EditorTab(host: EditorHost) {
    val editor = remember(host.game) { GameEditor.forGame(host.game) }
    var sub by remember { mutableStateOf(EditorSub.Party) }
    var version by remember { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()

    fun edit(done: String? = null, block: suspend (Mem) -> Unit) {
        scope.launch {
            host.backupBeforeEdit()
            val ok = runCatching { block(host.mem) }.isSuccess
            version++
            if (!ok) host.toast("That edit didn't work") else if (done != null) host.toast(done)
        }
    }

    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Chip("Party", sub == EditorSub.Party) { sub = EditorSub.Party }
            Chip("Inventory", sub == EditorSub.Inventory) { sub = EditorSub.Inventory }
            Chip(editor.extrasLabel, sub == EditorSub.Extras) { sub = EditorSub.Extras }
            Spacer(Modifier.weight(1f))
            host.lastBackupText?.let { Text("Backup saved $it", style = Type.small) }
            Pill("Undo last edit", { host.undoEdit(); version++ }, enabled = host.canUndo, height = 38.dp)
        }
        Box(Modifier.fillMaxSize()) {
            when (sub) {
                EditorSub.Party -> PartyPanel(editor, host, version, ::edit)
                EditorSub.Inventory -> InventoryPanel(editor, host, version, ::edit)
                EditorSub.Extras -> ExtrasPanel(editor, host, version, ::edit)
            }
        }
    }
}

private typealias EditFn = (String?, suspend (Mem) -> Unit) -> Unit

// ---- Party -----------------------------------------------------------------

@Composable
private fun PartyPanel(editor: GameEditor, host: EditorHost, version: Int, edit: EditFn) {
    var party by remember { mutableStateOf<List<CharInfo>?>(null) }
    var failed by remember { mutableStateOf(false) }
    var selected by remember { mutableIntStateOf(0) }
    var picking by remember { mutableStateOf<EquipField?>(null) }
    LaunchedEffect(version) {
        val p = runCatching { editor.party(host.mem) }.getOrNull()
        failed = p == null; party = p
    }
    val list = party
    if (list == null) {
        Text(if (failed) "Couldn't read the party. Load into the game (not the title screen) and try again." else "Reading party…", style = Type.body)
        return
    }
    val c = list.getOrNull(selected) ?: return
    val accent = currentAccent

    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.width(180.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            list.forEach { ch ->
                val on = ch.index == selected
                Row(
                    Modifier.fillMaxWidth().height(44.dp).clip(RoundedCornerShape(14.dp))
                        .background(if (on) accent.color else J.card)
                        .clickable(role = Role.Tab) { selected = ch.index }
                        .padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(ch.name, style = Type.label.copy(color = if (on) accent.onColor else J.text), modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("Lv ${ch.level}", style = Type.small.copy(color = if (on) accent.onColor else J.muted))
                }
            }
        }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            // Name
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.Bottom) {
                Column(Modifier.weight(1f)) {
                    SectionLabel("Name")
                    if (c.nameEditable) {
                        TextEntry(c.name, key = "name${c.index}$version", maxLen = c.nameMax) { v ->
                            if (v.isNotBlank() && v != c.name) edit("Renamed to $v") { editor.rename(it, c.index, v) }
                        }
                    } else {
                        Text(c.name, style = Type.title)
                        Text("This name can't be changed in this game", style = Type.small)
                    }
                }
                Column(Modifier.weight(1f)) {
                    SectionLabel("Level")
                    LevelControl(editor, c) { lv, mode ->
                        edit(if (mode == LevelMode.AfterBattle) "EXP set: ${c.name} reaches level $lv after the next battle" else "${c.name} is now level $lv") {
                            editor.setLevel(it, c.index, lv, mode)
                        }
                    }
                }
            }
            // HP / MP
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                NumberEntry("Max HP", c.maxHp, c.hpLimit, "hp${c.index}$version", Modifier.weight(1f)) { v -> edit("Max HP set") { editor.setMax(it, c.index, v, c.maxMp) } }
                if (c.mpLimit > 0) NumberEntry("Max MP", c.maxMp, c.mpLimit, "mp${c.index}$version", Modifier.weight(1f)) { v -> edit("Max MP set") { editor.setMax(it, c.index, c.maxHp, v) } }
                else Spacer(Modifier.weight(1f))
            }
            // Stats
            SectionLabel("Stats")
            c.stats.chunked(4).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    row.forEach { s ->
                        NumberEntry(s.label, s.value, s.max, "${s.key}${c.index}$version", Modifier.weight(1f)) { v -> edit(null) { editor.setStat(it, c.index, s.key, v) } }
                    }
                    repeat(4 - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
            // Equipment
            SectionLabel("Equipment")
            c.equipment.forEach { e ->
                Row(
                    Modifier.fillMaxWidth().height(44.dp).clip(RoundedCornerShape(14.dp)).background(J.card)
                        .clickable(role = Role.Button) { picking = e }.padding(horizontal = 14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(e.label, style = Type.small, modifier = Modifier.width(90.dp))
                    Text(e.itemName, style = Type.label, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("Change ›", style = Type.small)
                }
            }
            Text(editor.notes, style = Type.small)
            Gap(12.dp)
        }
    }

    picking?.let { slot ->
        ItemPicker(
            title = "${slot.label} for ${c.name}",
            choices = editor.equipChoices(c.index, slot.key),
            current = slot.itemId,
            onDismiss = { picking = null },
            onPick = { id -> picking = null; edit("Equipped") { editor.equip(it, c.index, slot.key, id) } }
        )
    }
}

@Composable
private fun LevelControl(editor: GameEditor, c: CharInfo, onSet: (Int, LevelMode) -> Unit) {
    var level by remember(c.index, c.level) { mutableIntStateOf(c.level) }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            RoundButton("−", "Lower level") { level = (level - 1).coerceAtLeast(1) }
            Text("$level", style = Type.heading, modifier = Modifier.width(40.dp), textAlign = TextAlign.Center)
            RoundButton("+", "Raise level") { level = (level + 1).coerceAtMost(99) }
            Chip("99", false) { level = 99 }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            editor.levelModes.forEach { mode ->
                Pill(
                    if (mode == LevelMode.AfterBattle) "Level up after next battle" else if (editor.levelModes.size > 1) "Set now" else "Set level",
                    { onSet(level, mode) },
                    filled = mode == editor.levelModes.first(),
                    height = 38.dp
                )
            }
        }
        if (editor.levelModes.contains(LevelMode.AfterBattle)) {
            Text("Level up after next battle also grows stats properly. Set now only changes the number.", style = Type.small)
        }
    }
}

// ---- Inventory ---------------------------------------------------------------

@Composable
private fun InventoryPanel(editor: GameEditor, host: EditorHost, version: Int, edit: EditFn) {
    var inv by remember { mutableStateOf<List<InvEntry>?>(null) }
    var query by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf("All") }
    var adding by remember { mutableStateOf(false) }
    LaunchedEffect(version) { inv = runCatching { editor.inventory(host.mem) }.getOrNull() ?: emptyList() }
    val types = remember(editor) { listOf("All") + editor.allItems().map { it.type }.distinct().filter { it.isNotBlank() } }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            SearchBox(query, "Search what you have", Modifier.weight(1f)) { query = it }
            types.take(5).forEach { t -> Chip(t, filter == t) { filter = t } }
            Pill("+ Add item", { adding = true }, filled = true)
        }
        val shown = (inv ?: emptyList()).filter {
            (filter == "All" || it.item.type == filter) && (query.isBlank() || it.item.name.contains(query, true))
        }
        if (inv == null) Text("Reading inventory…", style = Type.body)
        else if (shown.isEmpty()) Text(if (query.isBlank()) "Nothing here. Use Add item." else "No matches.", style = Type.body)
        LazyColumn(verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.fillMaxWidth().heightIn(max = 600.dp)) {
            items(shown) { e ->
                Row(
                    Modifier.fillMaxWidth().height(48.dp).clip(RoundedCornerShape(14.dp)).background(J.card).padding(horizontal = 14.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(e.item.name, style = Type.label, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(e.item.type, style = Type.small, modifier = Modifier.width(80.dp))
                    RoundButton("−", "Fewer ${e.item.name}") { edit(null) { editor.setQty(it, e.item.id, e.qty - 1) } }
                    Text("${e.qty}", style = Type.label, modifier = Modifier.width(34.dp), textAlign = TextAlign.Center)
                    RoundButton("+", "More ${e.item.name}") { edit(null) { editor.setQty(it, e.item.id, e.qty + 1) } }
                    Chip("Max", false) { edit(null) { editor.setQty(it, e.item.id, editor.maxQty) } }
                    Chip("Remove", false) { edit("Removed ${e.item.name}") { editor.setQty(it, e.item.id, 0) } }
                }
            }
        }
    }

    if (adding) {
        ItemPicker(
            title = "Add an item",
            choices = editor.allItems(),
            current = null,
            actionLabel = "Add ${editor.maxQty}",
            onDismiss = { adding = false },
            onPick = { id ->
                adding = false
                val name = editor.allItems().firstOrNull { it.id == id }?.name ?: "item"
                edit("Added ${editor.maxQty} × $name") { m ->
                    if (!editor.setQty(m, id, editor.maxQty)) host.toast("Inventory is full")
                }
            }
        )
    }
}

// ---- Extras (gil, materia, magic) ------------------------------------------------

@Composable
private fun ExtrasPanel(editor: GameEditor, host: EditorHost, version: Int, edit: EditFn) {
    var gil by remember { mutableStateOf<Long?>(null) }
    var materia by remember { mutableStateOf<List<MateriaEntry>>(emptyList()) }
    var addingMateria by remember { mutableStateOf(false) }
    LaunchedEffect(version) {
        gil = runCatching { editor.gil(host.mem) }.getOrNull()
        materia = runCatching { editor.materia(host.mem) }.getOrDefault(emptyList())
    }
    val maxGil = if (editor === FF8Editor) 99_999_999L else 9_999_999L

    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.width(260.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Column(Modifier.clip(RoundedCornerShape(18.dp)).background(J.card).padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                NumberEntry("Gil", (gil ?: 0L).coerceAtMost(Int.MAX_VALUE.toLong()).toInt(), maxGil.toInt(), "gil$version", Modifier.fillMaxWidth()) { v ->
                    edit("Gil set") { editor.setGil(it, v.toLong()) }
                }
                Pill("Set to ${NumberFormat.getIntegerInstance().format(maxGil)}", { edit("Gil maxed") { editor.setGil(it, maxGil) } }, filled = true, modifier = Modifier.fillMaxWidth())
            }
            if (editor === FF7Editor) {
                Pill("+ Add materia", { addingMateria = true }, modifier = Modifier.fillMaxWidth())
                Pill("Master all equipped materia", { edit("Equipped materia mastered") { editor.masterEquippedMateria(it) } }, modifier = Modifier.fillMaxWidth())
            }
            if (editor === FF8Editor) {
                Pill("Fill every stocked spell to 100", { edit("Magic topped up to 100") { editor.fillMagic(it) } }, filled = false, modifier = Modifier.fillMaxWidth())
                Text("Tops up spells each character already has. Draw a spell once to stock it.", style = Type.small)
            }
        }
        if (editor === FF7Editor) {
            Column(Modifier.weight(1f)) {
                SectionLabel("Spare materia (${materia.size})")
                LazyColumn(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    items(materia, key = { it.slot }) { mt ->
                        val mastered = mt.ap >= mt.maxAp || mt.ap == 0xFFFFFF
                        Row(
                            Modifier.fillMaxWidth().height(48.dp).clip(RoundedCornerShape(14.dp)).background(J.card).padding(horizontal = 14.dp),
                            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(mt.name, style = Type.label, modifier = Modifier.weight(1f), maxLines = 1)
                            Text(if (mastered) "Mastered" else "${NumberFormat.getIntegerInstance().format(mt.ap)} AP", style = Type.small.copy(color = if (mastered) J.good else J.muted))
                            if (!mastered) Chip("Master", false) { edit("${mt.name} mastered") { editor.setMateriaAp(it, mt.slot, 0xFFFFFF) } }
                        }
                    }
                }
            }
        } else Spacer(Modifier.weight(1f))
    }

    if (addingMateria) {
        ItemPicker(
            title = "Add materia",
            choices = editor.materiaDefs(),
            current = null,
            actionLabel = "Add",
            onDismiss = { addingMateria = false },
            onPick = { id ->
                addingMateria = false
                edit("Materia added") { m -> if (!editor.addMateria(m, id)) host.toast("Materia list is full") }
            }
        )
    }
}

// ---- Small building blocks ---------------------------------------------------------

@Composable
private fun RoundButton(text: String, description: String, onClick: () -> Unit) {
    Box(
        Modifier.size(38.dp).clip(CircleShape).border(1.dp, J.line, CircleShape)
            .clickable(role = Role.Button, onClickLabel = description, onClick = onClick),
        contentAlignment = Alignment.Center
    ) { Text(text, style = Type.heading) }
}

@Composable
private fun fieldBox(modifier: Modifier = Modifier) =
    modifier.height(44.dp).clip(RoundedCornerShape(12.dp)).background(J.bg).border(1.dp, J.line, RoundedCornerShape(12.dp)).padding(horizontal = 12.dp)

/** A text box that commits when you press Done or tap away. */
@Composable
private fun TextEntry(initial: String, key: String, maxLen: Int, onCommit: (String) -> Unit) {
    var text by remember(key) { mutableStateOf(initial) }
    var focused by remember { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(fieldBox(Modifier.weight(1f)), contentAlignment = Alignment.CenterStart) {
            BasicTextField(
                value = text,
                onValueChange = { text = it.take(maxLen) },
                singleLine = true,
                textStyle = Type.body.copy(fontSize = Type.title.fontSize),
                cursorBrush = SolidColor(currentAccent.color),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { onCommit(text.trim()) }),
                modifier = Modifier.fillMaxWidth().onFocusChanged {
                    if (focused && !it.isFocused && text.trim() != initial) onCommit(text.trim())
                    focused = it.isFocused
                }
            )
        }
        Pill("Rename", { onCommit(text.trim()) }, height = 44.dp)
    }
}

/** A number box that commits when you press Done or tap away. */
@Composable
private fun NumberEntry(label: String, initial: Int, max: Int, key: String, modifier: Modifier, onCommit: (Int) -> Unit) {
    var text by remember(key) { mutableStateOf(initial.toString()) }
    var focused by remember { mutableStateOf(false) }
    fun commit() {
        val v = text.filter { it.isDigit() }.toLongOrNull()?.coerceIn(0, max.toLong())?.toInt() ?: return
        text = v.toString()
        if (v != initial) onCommit(v)
    }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(label, style = Type.small)
        Box(fieldBox(Modifier.fillMaxWidth()), contentAlignment = Alignment.CenterStart) {
            BasicTextField(
                value = text,
                onValueChange = { text = it.filter { ch -> ch.isDigit() }.take(9) },
                singleLine = true,
                textStyle = Type.label,
                cursorBrush = SolidColor(currentAccent.color),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { commit() }),
                modifier = Modifier.fillMaxWidth().onFocusChanged {
                    if (focused && !it.isFocused) commit()
                    focused = it.isFocused
                }
            )
        }
    }
}

@Composable
private fun SearchBox(value: String, placeholder: String, modifier: Modifier, onChange: (String) -> Unit) {
    Box(fieldBox(modifier), contentAlignment = Alignment.CenterStart) {
        if (value.isEmpty()) Text(placeholder, style = Type.small)
        BasicTextField(
            value = value, onValueChange = onChange, singleLine = true,
            textStyle = Type.body, cursorBrush = SolidColor(currentAccent.color),
            modifier = Modifier.fillMaxWidth()
        )
    }
}

/** A searchable list for choosing equipment, items or materia. */
@Composable
private fun ItemPicker(
    title: String,
    choices: List<ItemDef>,
    current: Int?,
    actionLabel: String? = null,
    onDismiss: () -> Unit,
    onPick: (Int) -> Unit,
) {
    var query by remember { mutableStateOf("") }
    val accent = currentAccent
    Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier.clip(RoundedCornerShape(18.dp)).background(J.card).padding(18.dp).width(480.dp).heightIn(max = 360.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(title, style = Type.heading, modifier = Modifier.weight(1f))
                Pill("Cancel", onDismiss, height = 38.dp)
            }
            SearchBox(query, "Search…", Modifier.fillMaxWidth()) { query = it }
            val shown = choices.filter { query.isBlank() || it.name.contains(query, true) }
            LazyColumn(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                items(shown) { item ->
                    val on = item.id == current
                    Row(
                        Modifier.fillMaxWidth().height(44.dp).clip(RoundedCornerShape(12.dp))
                            .background(if (on) accent.color else J.card2)
                            .clickable(role = Role.Button) { onPick(item.id) }.padding(horizontal = 14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(item.name, style = Type.label.copy(color = if (on) accent.onColor else J.text), modifier = Modifier.weight(1f), maxLines = 1)
                        Text(
                            when { on -> "Equipped"; actionLabel != null -> actionLabel; else -> item.type },
                            style = Type.small.copy(color = if (on) accent.onColor else J.muted)
                        )
                    }
                }
            }
        }
    }
}
