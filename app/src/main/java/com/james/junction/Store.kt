package com.james.junction

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.provider.OpenableColumns
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** Where everything lives inside the app's private storage. */
object Store {
    private val discExts = setOf("chd", "pbp", "cue", "iso", "img")

    const val SLOT_AUTO = 0
    const val SLOT_QUICK = 7
    val SLOTS = listOf(SLOT_AUTO, SLOT_QUICK, 1, 2, 3, 4, 5, 6)

    fun gameDir(c: Context, g: Game) = File(c.filesDir, "games/${g.id}").apply { mkdirs() }
    fun systemDir(c: Context) = File(c.filesDir, "system").apply { mkdirs() }
    fun savesDir(c: Context) = File(c.filesDir, "saves").apply { mkdirs() }
    /** Save states only work with the core that made them, so each core has its own folder. */
    fun statesDir(c: Context, g: Game) =
        (if (activeCore(c, g) == "swan") File(c.filesDir, "states/${g.id}/swan") else File(c.filesDir, "states/${g.id}")).apply { mkdirs() }

    /** Write to a temporary file then swap it in, so a save cut short never leaves a broken file. */
    fun writeSafely(f: File, bytes: ByteArray) {
        val tmp = File(f.parentFile, f.name + ".tmp")
        tmp.writeBytes(bytes)
        if (!tmp.renameTo(f)) { f.delete(); tmp.renameTo(f) }
    }

    /** Put a game's Sharper autosave aside after it crashed the emulator while resuming. */
    fun quarantineAutosave(c: Context, g: Game): Boolean {
        val f = File(c.filesDir, "states/${g.id}/swan/slot$SLOT_AUTO.state")
        return f.exists() && f.renameTo(File(f.parentFile, "slot$SLOT_AUTO.state.bad"))
    }

    const val REARMED_LIB = "libpcsx_rearmed.so"
    const val SWAN_LIB = "libswanstation.so"

    fun swanInstalled(c: Context) = File(c.applicationInfo.nativeLibraryDir, SWAN_LIB).exists()

    /** The core that will actually run: Sharper only when chosen, installed and a BIOS is present. */
    fun activeCore(c: Context, g: Game): String =
        if (Prefs.coreFor(g) == "swan" && swanInstalled(c) && hasBios(c)) "swan" else "rearmed"

    fun coreLibrary(c: Context, g: Game): File =
        File(c.applicationInfo.nativeLibraryDir, if (activeCore(c, g) == "swan") SWAN_LIB else REARMED_LIB)

    /** Copy a game's memory card into saves/backup when it has changed; keeps the newest 10. */
    fun backupCard(c: Context, g: Game) {
        val card = sramFile(c, g)
        if (!card.exists() || card.length() == 0L) return
        val dir = File(savesDir(c), "backup").apply { mkdirs() }
        val old = dir.listFiles { f -> f.name.startsWith("${g.id}-") }?.sortedBy { it.name } ?: emptyList()
        val bytes = card.readBytes()
        if (old.lastOrNull()?.readBytes()?.contentEquals(bytes) == true) return
        val stamp = java.text.SimpleDateFormat("yyyyMMdd-HHmmss", java.util.Locale.UK).format(java.util.Date())
        File(dir, "${g.id}-$stamp.srm").writeBytes(bytes)
        (old + File(dir, "${g.id}-$stamp.srm")).sortedBy { it.name }.dropLast(10).forEach { it.delete() }
    }
    fun coverFile(c: Context, g: Game) = File(File(c.filesDir, "covers").apply { mkdirs() }, "${g.id}.img")
    fun sramFile(c: Context, g: Game) = File(savesDir(c), "${g.id}.srm")
    fun stateFile(c: Context, g: Game, slot: Int) = File(statesDir(c, g), "slot$slot.state")
    fun thumbFile(c: Context, g: Game, slot: Int) = File(statesDir(c, g), "slot$slot.png")

    fun slotName(slot: Int) = when (slot) {
        SLOT_AUTO -> "Autosave"
        SLOT_QUICK -> "Quick save"
        else -> "Slot $slot"
    }

    /** The file handed to the emulator: our playlist for multi-disc games, otherwise the single disc. */
    fun launchFile(c: Context, g: Game): File? {
        val dir = gameDir(c, g)
        File(dir, "game.m3u").takeIf { it.exists() }?.let { return it }
        return discEntries(dir).firstOrNull()
    }

    fun isInstalled(c: Context, g: Game) = launchFile(c, g) != null

    fun discCount(c: Context, g: Game): Int = discEntries(gameDir(c, g)).size.coerceAtLeast(1)

    private val biosNames = listOf("scph5501.bin", "scph5502.bin", "scph5500.bin")

    fun hasBios(c: Context): Boolean = biosNames.any { File(systemDir(c), it).exists() }

    fun biosLabel(c: Context): String? = when {
        File(systemDir(c), "scph5501.bin").exists() -> "US"
        File(systemDir(c), "scph5502.bin").exists() -> "European"
        File(systemDir(c), "scph5500.bin").exists() -> "Japanese"
        else -> null
    }

    private fun discEntries(dir: File): List<File> {
        val files = dir.listFiles()?.filter { it.isFile } ?: return emptyList()
        val discs = files.filter { it.extension.lowercase() in discExts }
        val chosen = discs.ifEmpty { files.filter { it.extension.equals("bin", true) } }
        return chosen.sortedWith(compareBy(NaturalOrder) { it.name })
    }

    /** Write game.m3u so the emulator can swap discs. */
    fun rebuildPlaylist(c: Context, g: Game) {
        val dir = gameDir(c, g)
        val m3u = File(dir, "game.m3u")
        m3u.delete()
        val userPlaylist = dir.listFiles()?.firstOrNull { it.extension.equals("m3u", true) }
        if (userPlaylist != null) {
            userPlaylist.copyTo(m3u, overwrite = true)
            return
        }
        val discs = discEntries(dir)
        if (discs.size > 1) m3u.writeText(discs.joinToString("\n") { it.name } + "\n")
    }

    /** Copy the chosen disc files into the app, reporting progress from 0 to 1. */
    suspend fun importDiscs(c: Context, g: Game, uris: List<Uri>, onProgress: (Float, String) -> Unit) =
        withContext(Dispatchers.IO) {
            val dir = gameDir(c, g)
            val items = uris.map { uri -> uri to queryNameAndSize(c, uri) }
            val total = items.sumOf { it.second.second.coerceAtLeast(1L) }.toFloat()
            var done = 0L
            val buffer = ByteArray(1 shl 20)
            for ((uri, info) in items) {
                val (name, _) = info
                val target = File(dir, name)
                val temp = File(dir, "$name.part")
                c.contentResolver.openInputStream(uri)?.use { input ->
                    temp.outputStream().use { out ->
                        while (true) {
                            val n = input.read(buffer)
                            if (n < 0) break
                            out.write(buffer, 0, n)
                            done += n
                            onProgress((done / total).coerceIn(0f, 1f), name)
                        }
                    }
                } ?: error("Couldn't open $name")
                target.delete()
                temp.renameTo(target)
            }
            rebuildPlaylist(c, g)
        }

    /**
     * Accepts a PS1 BIOS (512 KB) or a full PS2 BIOS dump (4 MB): the PS2 firmware contains the
     * PS1 boot ROM, and both emulator cores can use the whole PS2 file. Returns a message for the user.
     */
    suspend fun importBios(c: Context, uri: Uri): String = withContext(Dispatchers.IO) {
        val bytes = c.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: return@withContext "Couldn't open that file"
        val ps1 = bytes.size == 512 * 1024
        val ps2 = bytes.size == 4 * 1024 * 1024
        if (!ps1 && !ps2) return@withContext "That isn't a PS1 or PS2 BIOS (wrong size)"
        val header = String(bytes, 0x108, 0x40, Charsets.ISO_8859_1)
        if (!header.contains("Sony Computer Entertainment")) return@withContext "That file doesn't look like a PlayStation BIOS"
        // Region: PS1 version string ends in " A/E/J" at 0x7FF51; PS2 dumps also carry a ROMVER like 0160AC20020207.
        var region = if (bytes.size > 0x7FF52 && bytes[0x7FF51] == ' '.code.toByte()) bytes[0x7FF52].toInt().toChar() else '?'
        if (region !in "AEJ" && ps2) {
            Regex("\\d{4}([AEJCHTU])[CD]\\d{8}").find(String(bytes, Charsets.ISO_8859_1))?.let { region = it.groupValues[1][0] }
        }
        val name = when (region) { 'E' -> "scph5502.bin"; 'J' -> "scph5500.bin"; else -> "scph5501.bin" }
        biosNames.forEach { File(systemDir(c), it).delete() }
        File(systemDir(c), name).writeBytes(bytes)
        val kind = if (ps2) "PS2" else "PS1"
        val where = when (name) { "scph5502.bin" -> "European"; "scph5500.bin" -> "Japanese"; else -> "US" }
        "$where $kind BIOS added"
    }

    suspend fun importCover(c: Context, g: Game, uri: Uri) = withContext(Dispatchers.IO) {
        val target = coverFile(c, g)
        c.contentResolver.openInputStream(uri)?.use { input -> target.outputStream().use { input.copyTo(it) } }
    }

    fun removeGame(c: Context, g: Game) {
        gameDir(c, g).deleteRecursively()
    }

    fun saveThumb(c: Context, g: Game, slot: Int, bmp: Bitmap) {
        thumbFile(c, g, slot).outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 90, it) }
    }

    private fun queryNameAndSize(c: Context, uri: Uri): Pair<String, Long> {
        var name = uri.lastPathSegment?.substringAfterLast('/') ?: "disc.bin"
        var size = 0L
        c.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { cur ->
            if (cur.moveToFirst()) {
                val ni = cur.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val si = cur.getColumnIndex(OpenableColumns.SIZE)
                if (ni >= 0) cur.getString(ni)?.let { name = it }
                if (si >= 0 && !cur.isNull(si)) size = cur.getLong(si)
            }
        }
        return name.replace("/", "_") to size
    }

    fun formatPlay(ms: Long): String {
        val mins = ms / 60000
        return if (mins < 60) "${mins}m" else "${mins / 60}h ${mins % 60}m"
    }
}

/** Sorts "Disc 2" before "Disc 10". */
object NaturalOrder : Comparator<String> {
    private val chunk = Regex("(\\d+|\\D+)")
    override fun compare(a: String, b: String): Int {
        val pa = chunk.findAll(a.lowercase()).map { it.value }.toList()
        val pb = chunk.findAll(b.lowercase()).map { it.value }.toList()
        for (i in 0 until minOf(pa.size, pb.size)) {
            val x = pa[i]; val y = pb[i]
            val r = if (x[0].isDigit() && y[0].isDigit()) {
                (x.toBigIntegerOrNull() ?: 0.toBigInteger()).compareTo(y.toBigIntegerOrNull() ?: 0.toBigInteger())
            } else x.compareTo(y)
            if (r != 0) return r
        }
        return pa.size - pb.size
    }
}
