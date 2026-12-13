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
    fun statesDir(c: Context, g: Game) = File(c.filesDir, "states/${g.id}").apply { mkdirs() }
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

    fun hasBios(c: Context): Boolean =
        systemDir(c).listFiles()?.any { it.extension.equals("bin", true) && it.length() in 400_000..600_000 } == true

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

    suspend fun importBios(c: Context, uri: Uri) = withContext(Dispatchers.IO) {
        val (name, _) = queryNameAndSize(c, uri)
        val target = File(systemDir(c), name)
        c.contentResolver.openInputStream(uri)?.use { input -> target.outputStream().use { input.copyTo(it) } }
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
