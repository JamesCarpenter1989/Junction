package com.james.junction

import android.content.Context
import android.net.Uri
import java.io.File

/**
 * Reads PS1 save files in the common formats and copies chosen saves onto a game's
 * 128 KB memory card (the .srm both emulators use), leaving the saves already there alone.
 */
object SaveImport {
    const val CARD_SIZE = 131072
    private const val BLOCK = 8192
    private const val FRAME = 128

    /** Product codes of the US discs; saves start with "BA" + the code. */
    private val usCodes = mapOf(
        Game.FF7 to listOf("SCUS-94163", "SCUS-94164", "SCUS-94165"),
        Game.FF8 to listOf("SLUS-00892", "SLUS-00908", "SLUS-00909", "SLUS-00910"),
        Game.FF9 to listOf("SLUS-01251", "SLUS-01295", "SLUS-01296", "SLUS-01297"),
    )

    /** One save found in a file. [data] is all of its blocks, back to back. */
    data class Found(
        val fileName: String,
        val data: ByteArray,
        val title: String,
        val detail: String,
        val region: String,     // "US", "Europe", "Japan", or "?"
        val forThisGame: Boolean,
    ) {
        val blocks get() = data.size / BLOCK
        val usable get() = forThisGame && region == "US"
    }

    /** Read every save in a picked file, whatever the format. */
    fun read(c: Context, uri: Uri, game: Game): List<Found> {
        val bytes = c.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: return emptyList()
        return parse(bytes, game)
    }

    fun parse(bytes: ByteArray, game: Game): List<Found> {
        // Whole cards: raw .mcr/.mcd/.srm, or with a header (.gme DexDrive, .vgs, .vmp)
        cardOffset(bytes)?.let { off -> return savesOnCard(bytes.copyOfRange(off, off + CARD_SIZE), game) }
        // Single saves: .mcs/.ps1/.psx (one directory frame then the blocks)
        if (bytes.size > FRAME && (bytes.size - FRAME) % BLOCK == 0 && (bytes[0].toInt() and 0xFF) == 0x51) {
            val name = ascii(bytes, 10, 20)
            return listOfNotNull(describe(name, bytes.copyOfRange(FRAME, bytes.size), game))
        }
        // .psv (PS3 export of a PS1 save): data at 0x84, name at 0x64
        if (bytes.size > 0x84 && bytes[1] == 'V'.code.toByte() && bytes[2] == 'S'.code.toByte() && bytes[3] == 'P'.code.toByte()) {
            val name = ascii(bytes, 0x64, 20)
            val data = bytes.copyOfRange(0x84, bytes.size)
            val whole = data.size - data.size % BLOCK
            if (whole > 0) return listOfNotNull(describe(name, data.copyOf(whole), game))
        }
        // A bare save block with no name: .psx files from some tools
        if (bytes.size % BLOCK == 0 && bytes.size in BLOCK..BLOCK * 15 && bytes[0] == 'S'.code.toByte() && bytes[1] == 'C'.code.toByte()) {
            return listOfNotNull(describe("", bytes, game))
        }
        return emptyList()
    }

    /** Where a 128 KB card image starts inside the file, if it holds one. */
    private fun cardOffset(b: ByteArray): Int? {
        for (off in listOf(0, 3904, 64, 128, 0x80)) {
            if (b.size >= off + CARD_SIZE && b[off] == 'M'.code.toByte() && b[off + 1] == 'C'.code.toByte()) return off
        }
        return null
    }

    private fun savesOnCard(card: ByteArray, game: Game): List<Found> {
        val out = mutableListOf<Found>()
        for (i in 1..15) {
            val e = i * FRAME
            if ((card[e].toInt() and 0xFF) != 0x51) continue
            val name = ascii(card, e + 10, 20)
            val parts = mutableListOf<Int>()
            var b = i
            while (b in 1..15 && parts.size < 15) {
                parts += b
                val next = u16(card, b * FRAME + 8)
                if (next == 0xFFFF) break
                b = next + 1
            }
            val data = ByteArray(parts.size * BLOCK)
            parts.forEachIndexed { k, blk -> System.arraycopy(card, blk * BLOCK, data, k * BLOCK, BLOCK) }
            describe(name, data, game)?.let { out += it }
        }
        return out
    }

    private fun describe(name: String, data: ByteArray, game: Game): Found? {
        if (data.size < BLOCK) return null
        val region = when {
            name.startsWith("BA") -> "US"
            name.startsWith("BE") -> "Europe"
            name.startsWith("BI") -> "Japan"
            else -> "?"
        }
        val code = if (name.length >= 12) name.substring(2, 12) else ""
        val ours = usCodes[game]!!.any { it == code } ||
            // European and Japanese codes of the same game, so we can say why they won't work
            (game == Game.FF7 && name.contains("FF7")) || (game == Game.FF8 && name.contains("FF8")) ||
            (game == Game.FF9 && name.contains("FF9"))
        var title = sjisTitle(data)
        var detail = "${data.size / BLOCK} block" + if (data.size / BLOCK == 1) "" else "s"
        if (game == Game.FF7 && ours) ff7Summary(data)?.let { (t, d) -> title = t; detail = d }
        if (title.isBlank()) title = name.ifBlank { "Save" }
        return Found(name, data, title, detail, region, ours)
    }

    /** FF7 keeps a summary at the start of its save map, 0x200 into the block. */
    private fun ff7Summary(data: ByteArray): Pair<String, String>? {
        val m = 0x200
        if (data.size < m + 0x48) return null
        val level = data[m + 0x04].toInt() and 0xFF
        val leader = ff7Text(data, m + 0x08, 16)
        val gil = u32(data, m + 0x20)
        val secs = u32(data, m + 0x24)
        val place = ff7Text(data, m + 0x28, 32)
        if (place.isBlank() || level !in 1..99) return null
        val time = "%d:%02d".format(secs / 3600, (secs / 60) % 60)
        return place to "$leader Lv $level · $time · ${"%,d".format(gil)} gil"
    }

    private fun ff7Text(b: ByteArray, off: Int, len: Int): String {
        val sb = StringBuilder()
        for (i in 0 until len) {
            val v = b[off + i].toInt() and 0xFF
            if (v == 0xFF) break
            sb.append(if (v < 0x5F) (v + 0x20).toChar() else ' ')
        }
        return sb.toString().trim()
    }

    /** The title in a save's header frame, stored as Shift-JIS (often full-width letters). */
    private fun sjisTitle(data: ByteArray): String {
        if (data[0] != 'S'.code.toByte() || data[1] != 'C'.code.toByte()) return ""
        val raw = runCatching { String(data, 4, 64, charset("Shift_JIS")) }.getOrDefault("")
        val sb = StringBuilder()
        for (ch in raw) {
            if (ch == '\u0000') break
            sb.append(
                when (ch) {
                    in '！'..'～' -> (ch.code - 0xFEE0).toChar()
                    '　' -> ' '
                    else -> ch
                }
            )
        }
        return sb.toString().replace(Regex("\\s+"), " ").trim()
    }

    /** Free blocks on the card. */
    fun freeBlocks(card: ByteArray): Int = (1..15).count { isFree(card, it) }

    private fun isFree(card: ByteArray, i: Int): Boolean {
        val s = card[i * FRAME].toInt() and 0xFF
        return s == 0xA0 || s == 0xA1 || s == 0xA2 || s == 0xA3 || s == 0x00
    }

    /** The game's card, or a freshly formatted one. */
    fun loadCard(c: Context, game: Game): ByteArray {
        val f = Store.sramFile(c, game)
        val existing = if (f.exists()) f.readBytes() else null
        if (existing != null && existing.size >= CARD_SIZE && existing[0] == 'M'.code.toByte() && existing[1] == 'C'.code.toByte()) {
            return existing.copyOf(CARD_SIZE)
        }
        return formatted()
    }

    private fun formatted(): ByteArray {
        val card = ByteArray(CARD_SIZE)
        card[0] = 'M'.code.toByte(); card[1] = 'C'.code.toByte()
        card[127] = xor(card, 0)
        for (i in 1..15) {
            val e = i * FRAME
            card[e] = 0xA0.toByte()
            card[e + 8] = 0xFF.toByte(); card[e + 9] = 0xFF.toByte()
            card[e + 127] = xor(card, e)
        }
        for (i in 16..35) { // unused broken-sector list
            val e = i * FRAME
            card[e] = 0xFF.toByte(); card[e + 1] = 0xFF.toByte(); card[e + 2] = 0xFF.toByte(); card[e + 3] = 0xFF.toByte()
            card[e + 8] = 0xFF.toByte(); card[e + 9] = 0xFF.toByte()
            card[e + 127] = xor(card, e)
        }
        card[63 * FRAME] = 'M'.code.toByte(); card[63 * FRAME + 1] = 'C'.code.toByte()
        card[63 * FRAME + 127] = xor(card, 63 * FRAME)
        return card
    }

    /**
     * Copy saves onto the card. Returns how many were added. A save whose name is already on the
     * card gets a free number at the end of its name, as games number their own saves.
     */
    fun addToCard(c: Context, game: Game, saves: List<Found>): Int {
        runCatching { Store.backupCard(c, game) }
        val card = loadCard(c, game)
        var added = 0
        for (s in saves) {
            val free = (1..15).filter { isFree(card, it) }
            if (free.size < s.blocks) break
            val name = uniqueName(card, s.fileName)
            val use = free.take(s.blocks)
            use.forEachIndexed { k, blk ->
                val e = blk * FRAME
                java.util.Arrays.fill(card, e, e + FRAME, 0)
                card[e] = (if (s.blocks == 1) 0x51 else if (k == 0) 0x51 else if (k == use.lastIndex) 0x53 else 0x52).toByte()
                if (k == 0) {
                    val size = s.blocks * BLOCK
                    card[e + 4] = (size and 0xFF).toByte(); card[e + 5] = ((size shr 8) and 0xFF).toByte()
                    card[e + 6] = ((size shr 16) and 0xFF).toByte(); card[e + 7] = ((size shr 24) and 0xFF).toByte()
                    name.toByteArray(Charsets.US_ASCII).copyInto(card, e + 10, 0, minOf(20, name.length))
                }
                val next = if (k < use.lastIndex) use[k + 1] - 1 else 0xFFFF
                card[e + 8] = (next and 0xFF).toByte(); card[e + 9] = ((next shr 8) and 0xFF).toByte()
                card[e + 127] = xor(card, e)
                System.arraycopy(s.data, k * BLOCK, card, blk * BLOCK, BLOCK)
            }
            added++
        }
        Store.writeSafely(Store.sramFile(c, game), card)
        return added
    }

    private fun uniqueName(card: ByteArray, wanted: String): String {
        val taken = (1..15).filter { (card[it * FRAME].toInt() and 0xFF) == 0x51 }.map { ascii(card, it * FRAME + 10, 20) }.toSet()
        if (wanted.isNotBlank() && wanted !in taken) return wanted
        val base = wanted.ifBlank { "BASCUS-00000SAVE00" }
        val m = Regex("(\\d{2})$").find(base)
        val stem = if (m != null) base.dropLast(2) else base.take(18)
        for (n in 0..99) {
            val candidate = stem + "%02d".format(n)
            if (candidate !in taken) return candidate
        }
        return base
    }

    private fun xor(b: ByteArray, off: Int): Byte {
        var x = 0
        for (i in 0 until 127) x = x xor (b[off + i].toInt() and 0xFF)
        return x.toByte()
    }

    private fun ascii(b: ByteArray, off: Int, len: Int): String {
        val sb = StringBuilder()
        for (i in 0 until len) {
            if (off + i >= b.size) break
            val v = b[off + i].toInt() and 0xFF
            if (v == 0) break
            sb.append(v.toChar())
        }
        return sb.toString()
    }

    private fun u16(b: ByteArray, off: Int) = (b[off].toInt() and 0xFF) or ((b[off + 1].toInt() and 0xFF) shl 8)
    private fun u32(b: ByteArray, off: Int): Long =
        (b[off].toLong() and 0xFF) or ((b[off + 1].toLong() and 0xFF) shl 8) or
            ((b[off + 2].toLong() and 0xFF) shl 16) or ((b[off + 3].toLong() and 0xFF) shl 24)

    @Suppress("unused")
    private fun File.isCard() = length() == CARD_SIZE.toLong()
}
