package com.james.junction

/**
 * Live editors for each game's party, items and money. They read and write the
 * PS1's main RAM while the game is paused in Junction's menu.
 *
 * Addresses are for the US (NTSC-U) discs and were cross-checked against
 * working GameShark codes and the open-source save editors ff7tk, Hyne and Memoria.
 */

/** Reads and writes PS1 RAM. Addresses are PS1 addresses such as 0x8009D260. */
interface Mem {
    suspend fun read(addr: Int, len: Int): ByteArray
    suspend fun write(addr: Int, data: ByteArray): Boolean
}

suspend fun Mem.u8(a: Int): Int = read(a, 1).getOrElse(0) { 0 }.toInt() and 0xFF
suspend fun Mem.u16(a: Int): Int {
    val b = read(a, 2); if (b.size < 2) return 0
    return (b[0].toInt() and 0xFF) or ((b[1].toInt() and 0xFF) shl 8)
}
suspend fun Mem.u32(a: Int): Long {
    val b = read(a, 4); if (b.size < 4) return 0
    return ((b[0].toLong() and 0xFF) or ((b[1].toLong() and 0xFF) shl 8) or
        ((b[2].toLong() and 0xFF) shl 16) or ((b[3].toLong() and 0xFF) shl 24))
}
suspend fun Mem.w8(a: Int, v: Int) = write(a, byteArrayOf(v.toByte()))
suspend fun Mem.w16(a: Int, v: Int) = write(a, byteArrayOf(v.toByte(), (v shr 8).toByte()))
suspend fun Mem.w32(a: Int, v: Long) =
    write(a, byteArrayOf(v.toByte(), (v shr 8).toByte(), (v shr 16).toByte(), (v shr 24).toByte()))

data class StatField(val key: String, val label: String, val value: Int, val max: Int)
data class EquipField(val key: String, val label: String, val itemId: Int, val itemName: String)
data class CharInfo(
    val index: Int,
    val name: String,
    val nameEditable: Boolean,
    val nameMax: Int,
    val level: Int,
    val maxHp: Int,
    val maxMp: Int,
    val hpLimit: Int,
    val mpLimit: Int,
    val stats: List<StatField>,
    val equipment: List<EquipField>,
)
data class ItemDef(val id: Int, val name: String, val type: String)
data class InvEntry(val item: ItemDef, val qty: Int)
data class MateriaEntry(val slot: Int, val id: Int, val name: String, val ap: Int, val maxAp: Int)

enum class LevelMode { Now, AfterBattle }

interface GameEditor {
    val maxQty: Int
    val levelModes: List<LevelMode>
    val extrasLabel: String
    val notes: String
    suspend fun party(m: Mem): List<CharInfo>
    suspend fun rename(m: Mem, ch: Int, name: String): Boolean
    suspend fun setLevel(m: Mem, ch: Int, level: Int, mode: LevelMode)
    suspend fun setStat(m: Mem, ch: Int, key: String, value: Int)
    suspend fun setMax(m: Mem, ch: Int, hp: Int, mp: Int)
    fun equipChoices(ch: Int, slotKey: String): List<ItemDef>
    suspend fun equip(m: Mem, ch: Int, slotKey: String, itemId: Int)
    fun allItems(): List<ItemDef>
    suspend fun inventory(m: Mem): List<InvEntry>
    suspend fun setQty(m: Mem, itemId: Int, qty: Int): Boolean
    suspend fun gil(m: Mem): Long
    suspend fun setGil(m: Mem, gil: Long)
    // Optional extras
    suspend fun materia(m: Mem): List<MateriaEntry> = emptyList()
    fun materiaDefs(): List<ItemDef> = emptyList()
    suspend fun setMateriaAp(m: Mem, slot: Int, ap: Int) {}
    suspend fun addMateria(m: Mem, id: Int): Boolean = false
    suspend fun masterEquippedMateria(m: Mem) {}
    suspend fun fillMagic(m: Mem) {}

    companion object {
        fun forGame(g: Game): GameEditor = when (g) {
            Game.FF7 -> FF7Editor
            Game.FF8 -> FF8Editor
            Game.FF9 -> FF9Editor
        }
    }
}

// ---------------------------------------------------------------------------
// Final Fantasy VII
// ---------------------------------------------------------------------------

object FF7Editor : GameEditor {
    private const val SAVE = 0x8009C6E4.toInt()           // savemap in RAM (gil cheat 8009D260 = SAVE+0xB7C)
    private const val CHARS = SAVE + 0x54                 // 9 records of 0x84 bytes
    private const val ITEMS = SAVE + 0x4FC                // 320 x u16 (qty<<9 | id)
    private const val MATERIA = SAVE + 0x77C              // 200 x 4 bytes (id, 24-bit AP)
    private const val GIL = SAVE + 0xB7C
    private val names = listOf("Cloud", "Barret", "Tifa", "Aerith", "Red XIII", "Yuffie", "Cait Sith", "Vincent", "Cid")
    private val weaponType = intArrayOf(4, 5, 6, 8, 7, 10, 11, 12, 9) // ff7tk item type per character
    private fun rec(ch: Int) = CHARS + ch * 0x84

    override val maxQty = 99
    override val levelModes = listOf(LevelMode.AfterBattle, LevelMode.Now)
    override val extrasLabel = "Materia & gil"
    override val notes = "Edit outside battles. Changes show in the game's own menu straight away."

    private fun typeName(t: Int) = when (t) { 1 -> "Item"; 2 -> "Armour"; 3 -> "Accessory"; 0 -> "Other"; else -> "Weapon" }
    private val items: List<ItemDef> by lazy {
        GameData.ff7ItemNames.indices.filter { GameData.ff7ItemNames[it].isNotBlank() }
            .map { ItemDef(it, GameData.ff7ItemNames[it], typeName(GameData.ff7ItemTypes[it])) }
    }
    private fun itemName(id: Int) = GameData.ff7ItemNames.getOrNull(id)?.ifBlank { null } ?: "Item $id"

    fun decode(b: ByteArray): String = buildString {
        for (x in b) { val v = x.toInt() and 0xFF; if (v == 0xFF) break; append((v + 0x20).toChar()) }
    }

    override suspend fun party(m: Mem): List<CharInfo> = (0 until 9).map { i ->
        val r = m.read(rec(i), 0x84)
        fun u8(o: Int) = r[o].toInt() and 0xFF
        fun u16(o: Int) = u8(o) or (u8(o + 1) shl 8)
        val weapon = u8(0x1C); val armour = u8(0x1D); val acc = u8(0x1E)
        CharInfo(
            index = i,
            name = decode(r.copyOfRange(0x10, 0x1C)).ifBlank { names[i] },
            nameEditable = true, nameMax = 9,
            level = u8(0x01),
            maxHp = u16(0x38), maxMp = u16(0x3A), hpLimit = 9999, mpLimit = 999,
            stats = listOf(
                StatField("str", "Str", u8(0x02), 255), StatField("vit", "Vit", u8(0x03), 255),
                StatField("mag", "Mag", u8(0x04), 255), StatField("spr", "Spr", u8(0x05), 255),
                StatField("dex", "Dex", u8(0x06), 255), StatField("lck", "Lck", u8(0x07), 255),
            ),
            equipment = listOf(
                EquipField("weapon", "Weapon", weapon + 128, itemName(weapon + 128)),
                EquipField("armour", "Armour", armour + 256, itemName(armour + 256)),
                EquipField("accessory", "Accessory", if (acc == 0xFF) -1 else acc + 288, if (acc == 0xFF) "None" else itemName(acc + 288)),
            ),
        )
    }

    override suspend fun rename(m: Mem, ch: Int, name: String): Boolean {
        val bytes = ByteArray(12) { 0xFF.toByte() }
        name.take(9).forEachIndexed { i, c -> bytes[i] = ((c.code.coerceIn(0x20, 0x7E)) - 0x20).toByte() }
        return m.write(rec(ch) + 0x10, bytes)
    }

    override suspend fun setLevel(m: Mem, ch: Int, level: Int, mode: LevelMode) {
        val lv = level.coerceIn(1, 99)
        val table = GameData.ff7Exp[ch]
        m.w32(rec(ch) + 0x3C, table[lv - 1].toLong())
        if (mode == LevelMode.Now) {
            m.w8(rec(ch) + 0x01, lv)
            m.w32(rec(ch) + 0x80, if (lv < 99) table[lv].toLong() else 0L)
        }
        // AfterBattle: the EXP is set, and the game levels up properly (with stat
        // growth) at the end of the next battle won.
    }

    override suspend fun setStat(m: Mem, ch: Int, key: String, value: Int) {
        val o = when (key) { "str" -> 2; "vit" -> 3; "mag" -> 4; "spr" -> 5; "dex" -> 6; "lck" -> 7; else -> return }
        m.w8(rec(ch) + o, value.coerceIn(0, 255))
    }

    override suspend fun setMax(m: Mem, ch: Int, hp: Int, mp: Int) {
        val h = hp.coerceIn(1, 9999); val p = mp.coerceIn(0, 999)
        m.w16(rec(ch) + 0x2E, h); m.w16(rec(ch) + 0x38, h); m.w16(rec(ch) + 0x2C, h)
        m.w16(rec(ch) + 0x32, p); m.w16(rec(ch) + 0x3A, p); m.w16(rec(ch) + 0x30, p)
    }

    override fun equipChoices(ch: Int, slotKey: String): List<ItemDef> = when (slotKey) {
        "weapon" -> items.filter { it.id in 128..255 && GameData.ff7ItemTypes[it.id] == weaponType[ch] }
        "armour" -> items.filter { it.id in 256..287 }
        "accessory" -> listOf(ItemDef(-1, "None", "Accessory")) + items.filter { it.id in 288..319 }
        else -> emptyList()
    }

    override suspend fun equip(m: Mem, ch: Int, slotKey: String, itemId: Int) {
        when (slotKey) {
            "weapon" -> if (itemId in 128..255) m.w8(rec(ch) + 0x1C, itemId - 128)
            "armour" -> if (itemId in 256..287) m.w8(rec(ch) + 0x1D, itemId - 256)
            "accessory" -> m.w8(rec(ch) + 0x1E, if (itemId in 288..319) itemId - 288 else 0xFF)
        }
    }

    override fun allItems() = items

    override suspend fun inventory(m: Mem): List<InvEntry> {
        val b = m.read(ITEMS, 640)
        return (0 until 320).mapNotNull { s ->
            val w = (b[s * 2].toInt() and 0xFF) or ((b[s * 2 + 1].toInt() and 0xFF) shl 8)
            if (w == 0xFFFF) null else {
                val id = w and 0x1FF; val q = w shr 9
                if (id >= 320) null else InvEntry(ItemDef(id, itemName(id), typeName(GameData.ff7ItemTypes[id])), q)
            }
        }
    }

    override suspend fun setQty(m: Mem, itemId: Int, qty: Int): Boolean {
        val b = m.read(ITEMS, 640)
        var slot = -1; var empty = -1
        for (s in 0 until 320) {
            val w = (b[s * 2].toInt() and 0xFF) or ((b[s * 2 + 1].toInt() and 0xFF) shl 8)
            if (w == 0xFFFF) { if (empty < 0) empty = s } else if ((w and 0x1FF) == itemId) { slot = s; break }
        }
        val q = qty.coerceIn(0, 99)
        val target = if (slot >= 0) slot else if (q > 0) empty else return true
        if (target < 0) return false
        return m.w16(ITEMS + target * 2, if (q == 0) 0xFFFF else (q shl 9) or itemId)
    }

    override suspend fun gil(m: Mem) = m.u32(GIL)
    override suspend fun setGil(m: Mem, gil: Long) { m.w32(GIL, gil.coerceIn(0, 9_999_999)) }

    override fun materiaDefs(): List<ItemDef> = GameData.ff7MateriaNames.indices
        .filter { GameData.ff7MateriaNames[it].isNotBlank() && !GameData.ff7MateriaNames[it].startsWith("DON'T USE", true) }
        .map { ItemDef(it, GameData.ff7MateriaNames[it], "Materia") }

    private fun materiaMax(id: Int) = GameData.ff7MateriaMaxAp.getOrElse(id) { 0 }.let { if (it <= 0) 0xFFFFFF else it }

    override suspend fun materia(m: Mem): List<MateriaEntry> {
        val b = m.read(MATERIA, 800)
        return (0 until 200).mapNotNull { s ->
            val id = b[s * 4].toInt() and 0xFF
            if (id == 0xFF || id >= GameData.ff7MateriaNames.size) null else {
                val ap = (b[s * 4 + 1].toInt() and 0xFF) or ((b[s * 4 + 2].toInt() and 0xFF) shl 8) or ((b[s * 4 + 3].toInt() and 0xFF) shl 16)
                MateriaEntry(s, id, GameData.ff7MateriaNames[id], ap, materiaMax(id))
            }
        }
    }

    override suspend fun setMateriaAp(m: Mem, slot: Int, ap: Int) {
        val a = ap.coerceIn(0, 0xFFFFFF)
        m.write(MATERIA + slot * 4 + 1, byteArrayOf(a.toByte(), (a shr 8).toByte(), (a shr 16).toByte()))
    }

    override suspend fun addMateria(m: Mem, id: Int): Boolean {
        val b = m.read(MATERIA, 800)
        val s = (0 until 200).firstOrNull { (b[it * 4].toInt() and 0xFF) == 0xFF } ?: return false
        return m.write(MATERIA + s * 4, byteArrayOf(id.toByte(), 0, 0, 0))
    }

    override suspend fun masterEquippedMateria(m: Mem) {
        for (ch in 0 until 9) {
            val base = rec(ch) + 0x40
            val b = m.read(base, 64)
            for (s in 0 until 16) {
                if ((b[s * 4].toInt() and 0xFF) != 0xFF) {
                    m.write(base + s * 4 + 1, byteArrayOf(0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte()))
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------
// Final Fantasy VIII
// ---------------------------------------------------------------------------

object FF8Editor : GameEditor {
    private const val MAIN = 0x800773C8.toInt()           // save "MAIN" block; gil cheat 80077E84 = MAIN+0xABC
    private const val CHARS = MAIN + 0x440                 // 8 records of 152 bytes (EXP cheat 8007780C = CHARS+4)
    private const val GIL = MAIN + 0xABC
    private const val ITEMS = MAIN + 0xAF4                 // 198 x (id, qty); items cheat 80077EBC
    private const val HEADER_NAMES = MAIN - 76 + 0x14      // Squall then Rinoa (12 bytes each), only used if verified
    private val names = listOf("Squall", "Zell", "Irvine", "Quistis", "Rinoa", "Selphie", "Seifer", "Edea")
    private val weaponIds = listOf(0..6, 7..10, 11..14, 15..18, 19..23, 24..27, 28..28, 29..29)
    private fun rec(ch: Int) = CHARS + ch * 152

    override val maxQty = 100
    override val levelModes = listOf(LevelMode.Now)
    override val extrasLabel = "Magic & gil"
    override val notes = "In VIII your level comes from EXP, so changing it sets EXP to match. Edit outside battles."

    private val charset: List<String> = listOf(
        " ", "0", "1", "2", "3", "4", "5", "6", "7", "8", "9", "%", "/", ":", "!", "?",
        "…", "+", "-", "=", "*", "&", "「", "」", "(", ")", "·", ".", ",", "~", "“", "”",
        "‘", "#", "$", "'", "_", "A", "B", "C", "D", "E", "F", "G", "H", "I", "J", "K",
        "L", "M", "N", "O", "P", "Q", "R", "S", "T", "U", "V", "W", "X", "Y", "Z", "a",
        "b", "c", "d", "e", "f", "g", "h", "i", "j", "k", "l", "m", "n", "o", "p", "q",
        "r", "s", "t", "u", "v", "w", "x", "y", "z",
    )
    private fun decode(b: ByteArray): String? = buildString {
        for (x in b) {
            val v = x.toInt() and 0xFF
            if (v == 0) break
            val c = charset.getOrNull(v - 0x20) ?: return null
            append(c)
        }
    }
    private fun encode(s: String): ByteArray {
        val out = ByteArray(12)
        var i = 0
        for (ch in s) {
            if (i >= 11) break
            val idx = charset.indexOf(ch.toString())
            if (idx >= 0) out[i++] = (idx + 0x20).toByte()
        }
        return out
    }
    /** Squall's and Rinoa's names are only editable if the game's copy is where we expect it. */
    private suspend fun nameAddr(m: Mem, ch: Int): Int? {
        val a = when (ch) { 0 -> HEADER_NAMES; 4 -> HEADER_NAMES + 12; else -> return null }
        val text = decode(m.read(a, 12)) ?: return null
        return if (text.length in 1..11 && text.all { it.isLetterOrDigit() || it == ' ' || it == '\'' || it == '-' }) a else null
    }

    private fun itemName(id: Int) = GameData.ff8ItemNames.getOrNull(id)?.ifBlank { null } ?: "Item $id"
    private val items: List<ItemDef> by lazy {
        (1 until GameData.ff8ItemNames.size).map { ItemDef(it, GameData.ff8ItemNames[it], "Item") }
    }

    override suspend fun party(m: Mem): List<CharInfo> = (0 until 8).map { i ->
        val r = m.read(rec(i), 152)
        fun u8(o: Int) = r[o].toInt() and 0xFF
        fun u16(o: Int) = u8(o) or (u8(o + 1) shl 8)
        val exp = u16(4).toLong() or (u16(6).toLong() shl 16)
        val nameAt = nameAddr(m, i)
        val shownName = nameAt?.let { decode(m.read(it, 12)) } ?: names[i]
        val w = u8(0x09)
        CharInfo(
            index = i, name = shownName, nameEditable = nameAt != null, nameMax = 11,
            level = (exp / 1000 + 1).toInt().coerceIn(1, 100),
            maxHp = u16(2), maxMp = 0, hpLimit = 9999, mpLimit = 0,
            stats = listOf(
                StatField("str", "Str", u8(0x0A), 255), StatField("vit", "Vit", u8(0x0B), 255),
                StatField("mag", "Mag", u8(0x0C), 255), StatField("spr", "Spr", u8(0x0D), 255),
                StatField("spd", "Spd", u8(0x0E), 255), StatField("lck", "Lck", u8(0x0F), 255),
            ),
            equipment = listOf(EquipField("weapon", "Weapon", w, GameData.ff8WeaponNames.getOrElse(w) { "Weapon $w" })),
        )
    }

    override suspend fun rename(m: Mem, ch: Int, name: String): Boolean {
        val a = nameAddr(m, ch) ?: return false
        return m.write(a, encode(name))
    }

    override suspend fun setLevel(m: Mem, ch: Int, level: Int, mode: LevelMode) {
        m.w32(rec(ch) + 4, (level.coerceIn(1, 100) - 1) * 1000L)
    }

    override suspend fun setStat(m: Mem, ch: Int, key: String, value: Int) {
        val o = when (key) { "str" -> 0x0A; "vit" -> 0x0B; "mag" -> 0x0C; "spr" -> 0x0D; "spd" -> 0x0E; "lck" -> 0x0F; else -> return }
        m.w8(rec(ch) + o, value.coerceIn(0, 255))
    }

    override suspend fun setMax(m: Mem, ch: Int, hp: Int, mp: Int) {
        val h = hp.coerceIn(1, 9999)
        m.w16(rec(ch) + 2, h); m.w16(rec(ch), h)
    }

    override fun equipChoices(ch: Int, slotKey: String): List<ItemDef> =
        if (slotKey != "weapon") emptyList()
        else weaponIds.getOrElse(ch) { 0..0 }.map { ItemDef(it, GameData.ff8WeaponNames[it], "Weapon") }

    override suspend fun equip(m: Mem, ch: Int, slotKey: String, itemId: Int) {
        if (slotKey == "weapon" && itemId in weaponIds.getOrElse(ch) { IntRange.EMPTY }) m.w8(rec(ch) + 0x09, itemId)
    }

    override fun allItems() = items

    override suspend fun inventory(m: Mem): List<InvEntry> {
        val b = m.read(ITEMS, 396)
        return (0 until 198).mapNotNull { s ->
            val id = b[s * 2].toInt() and 0xFF; val q = b[s * 2 + 1].toInt() and 0xFF
            if (id == 0 || q == 0) null else InvEntry(ItemDef(id, itemName(id), "Item"), q)
        }
    }

    override suspend fun setQty(m: Mem, itemId: Int, qty: Int): Boolean {
        val b = m.read(ITEMS, 396)
        var slot = -1; var empty = -1
        for (s in 0 until 198) {
            val id = b[s * 2].toInt() and 0xFF; val q = b[s * 2 + 1].toInt() and 0xFF
            if (id == 0 || q == 0) { if (empty < 0) empty = s } else if (id == itemId) { slot = s; break }
        }
        val q = qty.coerceIn(0, 100)
        val target = if (slot >= 0) slot else if (q > 0) empty else return true
        if (target < 0) return false
        return m.write(ITEMS + target * 2, if (q == 0) byteArrayOf(0, 0) else byteArrayOf(itemId.toByte(), q.toByte()))
    }

    override suspend fun gil(m: Mem) = m.u32(GIL)
    override suspend fun setGil(m: Mem, gil: Long) { m.w32(GIL, gil.coerceIn(0, 99_999_999)) }

    /** Tops every stocked spell up to 100 for every character. */
    override suspend fun fillMagic(m: Mem) {
        for (ch in 0 until 8) {
            val base = rec(ch) + 0x10
            val b = m.read(base, 64)
            for (s in 0 until 32) {
                if ((b[s * 2].toInt() and 0xFF) != 0) m.w8(base + s * 2 + 1, 100)
            }
        }
    }
}

// ---------------------------------------------------------------------------
// Final Fantasy IX
// ---------------------------------------------------------------------------

object FF9Editor : GameEditor {
    private const val CHARS = 0x8008B28C.toInt()          // 9 records of 0x90 bytes (names table, level cheat 8008B297)
    private const val GIL = 0x8008B7B0.toInt()
    private const val ITEMS = 0x8008B7C4.toInt()           // 256 x (id, qty)
    private val names = listOf("Zidane", "Vivi", "Garnet", "Steiner", "Freya", "Quina", "Eiko", "Amarant", "Beatrix")
    private val charBit = intArrayOf(0, 1, 2, 3, 4, 5, 6, 7, 11)
    private fun rec(ch: Int) = CHARS + ch * 0x90

    override val maxQty = 99
    override val levelModes = listOf(LevelMode.Now)
    override val extrasLabel = "Gil"
    override val notes = "Edit outside battles. After changing a level, check max HP and MP below."

    // FF9 PSX text table (from Hades Workshop): 0-9, then symbols, A-Z at 0x10, a-z at 0x30.
    private const val TABLE = "0123456789+-=*% ABCDEFGHIJKLMNOPQRSTUVWXYZ(!?“:.abcdefghijklmnopqrstuvwxyz),/+~&"
    private fun decode(b: ByteArray): String? = buildString {
        for (x in b) {
            val v = x.toInt() and 0xFF
            if (v == 0xFF) break
            val c = TABLE.getOrNull(v) ?: return null
            append(c)
        }
    }
    private fun encode(s: String): ByteArray {
        val out = ByteArray(10) { 0xFF.toByte() }
        var i = 0
        for (ch in s) {
            if (i >= 8) break
            val idx = TABLE.indexOf(ch)
            if (idx >= 0) out[i++] = idx.toByte()
        }
        return out
    }

    private fun typeOf(id: Int): String {
        val t = GameData.ff9ItemTypes.getOrElse(id) { 0 }
        return when {
            t and 1 != 0 -> "Weapon"; t and 2 != 0 -> "Wrist"; t and 4 != 0 -> "Head"
            t and 8 != 0 -> "Armour"; t and 16 != 0 -> "Accessory"; t and 64 != 0 -> "Gem"; else -> "Item"
        }
    }
    private fun itemName(id: Int) = if (id == 0xFF) "None" else GameData.ff9ItemNames.getOrElse(id) { "Item $id" }
    private val items: List<ItemDef> by lazy { (0 until 255).map { ItemDef(it, GameData.ff9ItemNames[it], typeOf(it)) } }
    private val slots = listOf("weapon" to "Weapon", "head" to "Head", "wrist" to "Wrist", "armour" to "Armour", "accessory" to "Accessory")
    private fun slotOffset(key: String) = when (key) { "weapon" -> 0x39; "head" -> 0x3A; "wrist" -> 0x3B; "armour" -> 0x3C; "accessory" -> 0x3D; else -> -1 }
    private fun slotBit(key: String) = when (key) { "weapon" -> 1; "wrist" -> 2; "head" -> 4; "armour" -> 8; "accessory" -> 16; else -> 0 }

    override suspend fun party(m: Mem): List<CharInfo> = (0 until 9).map { i ->
        val r = m.read(rec(i), 0x90)
        fun u8(o: Int) = r[o].toInt() and 0xFF
        fun u16(o: Int) = u8(o) or (u8(o + 1) shl 8)
        val decoded = decode(r.copyOfRange(0, 10))
        val ok = decoded != null && Regex("[A-Za-z][A-Za-z0-9 '.!?-]{0,7}").matches(decoded)
        CharInfo(
            index = i, name = if (ok) decoded!! else names[i], nameEditable = ok, nameMax = 8,
            level = u8(0x0B),
            maxHp = u16(0x18), maxMp = u16(0x1A), hpLimit = 9999, mpLimit = 999,
            stats = listOf(
                StatField("spd", "Spd", u8(0x24), 99), StatField("str", "Str", u8(0x25), 99),
                StatField("mag", "Mag", u8(0x26), 99), StatField("spr", "Spr", u8(0x27), 99),
                StatField("def", "Def", u8(0x28), 255), StatField("eva", "Eva", u8(0x29), 255),
                StatField("mdef", "MDef", u8(0x2A), 255), StatField("meva", "MEva", u8(0x2B), 255),
            ),
            equipment = slots.map { (k, label) ->
                val id = u8(slotOffset(k)); EquipField(k, label, id, itemName(id))
            },
        )
    }

    override suspend fun rename(m: Mem, ch: Int, name: String): Boolean = m.write(rec(ch), encode(name))

    override suspend fun setLevel(m: Mem, ch: Int, level: Int, mode: LevelMode) {
        m.w8(rec(ch) + 0x0B, level.coerceIn(1, 99))
    }

    override suspend fun setStat(m: Mem, ch: Int, key: String, value: Int) {
        val o = when (key) { "spd" -> 0x24; "str" -> 0x25; "mag" -> 0x26; "spr" -> 0x27; "def" -> 0x28; "eva" -> 0x29; "mdef" -> 0x2A; "meva" -> 0x2B; else -> return }
        m.w8(rec(ch) + o, value.coerceIn(0, 255))
    }

    override suspend fun setMax(m: Mem, ch: Int, hp: Int, mp: Int) {
        val h = hp.coerceIn(1, 9999); val p = mp.coerceIn(0, 999)
        m.w16(rec(ch) + 0x18, h); m.w16(rec(ch) + 0x10, h)
        m.w16(rec(ch) + 0x1A, p); m.w16(rec(ch) + 0x12, p)
    }

    override fun equipChoices(ch: Int, slotKey: String): List<ItemDef> {
        val bit = slotBit(slotKey); val who = 1 shl charBit[ch]
        val list = items.filter { (GameData.ff9ItemTypes[it.id] and bit) != 0 && (GameData.ff9ItemChars[it.id] and who) != 0 }
        return if (slotKey == "weapon") list else listOf(ItemDef(0xFF, "None", "")) + list
    }

    override suspend fun equip(m: Mem, ch: Int, slotKey: String, itemId: Int) {
        val o = slotOffset(slotKey); if (o < 0) return
        m.w8(rec(ch) + o, itemId and 0xFF)
    }

    override fun allItems() = items

    override suspend fun inventory(m: Mem): List<InvEntry> {
        val b = m.read(ITEMS, 512)
        return (0 until 256).mapNotNull { s ->
            val id = b[s * 2].toInt() and 0xFF; val q = b[s * 2 + 1].toInt() and 0xFF
            if (id == 0xFF || q == 0) null else InvEntry(ItemDef(id, itemName(id), typeOf(id)), q)
        }
    }

    override suspend fun setQty(m: Mem, itemId: Int, qty: Int): Boolean {
        val b = m.read(ITEMS, 512)
        var slot = -1; var empty = -1
        for (s in 0 until 256) {
            val id = b[s * 2].toInt() and 0xFF; val q = b[s * 2 + 1].toInt() and 0xFF
            if (id == 0xFF || q == 0) { if (empty < 0) empty = s } else if (id == itemId) { slot = s; break }
        }
        val q = qty.coerceIn(0, 99)
        val target = if (slot >= 0) slot else if (q > 0) empty else return true
        if (target < 0) return false
        return m.write(ITEMS + target * 2, if (q == 0) byteArrayOf(0xFF.toByte(), 0) else byteArrayOf(itemId.toByte(), q.toByte()))
    }

    override suspend fun gil(m: Mem) = m.u32(GIL)
    override suspend fun setGil(m: Mem, gil: Long) { m.w32(GIL, gil.coerceIn(0, 9_999_999)) }
}
