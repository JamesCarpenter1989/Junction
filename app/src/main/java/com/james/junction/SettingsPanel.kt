package com.james.junction

import androidx.compose.foundation.horizontalScroll

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.ui.Alignment
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

/**
 * Display and control settings. Used in the library's Settings screen and the in-game
 * Graphics tab. [onChanged] lets a running game apply changes straight away.
 */
@Composable
fun SettingsPanel(inGame: Boolean = false, game: Game? = null, onChanged: () -> Unit = {}) {
    val context = LocalContext.current
    val games = if (game != null) listOf(game) else Game.entries
    val cores = remember { mutableStateMapOf<Game, String>().apply { games.forEach { put(it, Prefs.coreFor(it)) } } }
    var swanScale by remember { mutableIntStateOf(Prefs.swanScale) }
    var swSoft by remember { mutableStateOf(Prefs.swanSoftware) }
    var pgxp by remember { mutableStateOf(Prefs.pgxp) }
    var texFilter by remember { mutableStateOf(Prefs.texFilter) }
    val swanReady = Store.swanInstalled(context) && Store.hasBios(context)
    val usingSwan = swanReady && games.any { cores[it] == "swan" }
    val usingStandard = games.any { cores[it] != "swan" || !swanReady }
    var hd by remember { mutableStateOf(Prefs.hdResolution) }
    var filter by remember { mutableStateOf(Prefs.filter) }
    var ff by remember { mutableIntStateOf(Prefs.ffSpeed) }
    var haptics by remember { mutableStateOf(Prefs.haptics) }
    var opacity by remember { mutableFloatStateOf(Prefs.controlOpacity) }

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Tile("Accent colour", "Changes the whole app") { AccentPicker() }

        Tile(
            if (game != null) "Emulator for this game" else "Emulator per game",
            when {
                !Store.swanInstalled(context) -> "Standard. The sharper emulator isn't included in this build"
                !Store.hasBios(context) -> "Standard. Add a BIOS in Settings to unlock Sharper"
                else -> "Standard keeps backgrounds and FMVs smooth. Sharper makes 3D sharper and steadier" +
                    if (inGame) ". Restart the game to switch" else ""
            }
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                games.forEach { g ->
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (game == null) Text(g.numeral, style = Type.button.copy(color = J.text), modifier = Modifier.width(44.dp))
                        Chip("Standard", cores[g] != "swan" || !swanReady) { cores[g] = "rearmed"; Prefs.setCoreFor(g, "rearmed"); onChanged() }
                        if (swanReady) Chip("Sharper", cores[g] == "swan") { cores[g] = "swan"; Prefs.setCoreFor(g, "swan"); onChanged() }
                    }
                }
            }
        }

        if (usingSwan) {
            Tile(if (usingStandard) "Sharper: 3D resolution" else "3D resolution", "${swanScale}× the PS1's resolution" + if (inGame) " (applies on restart)" else "") {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(2, 3, 4, 5).forEach { n ->
                        Chip("$n×", swanScale == n) { swanScale = n; Prefs.swanScale = n; onChanged() }
                    }
                }
            }
            Tile("Fix wobbly 3D", "Steadies polygons and stops textures warping") {
                Toggle(pgxp, "Fix wobbly 3D") { pgxp = it; Prefs.pgxp = it; onChanged() }
            }
            Tile("3D textures", when (texFilter) {
                "Bilinear" -> "Smooth: softens blocky textures on characters, monsters and the world map"
                "xBR" -> "xBR: smooths and keeps edges crisp, the strongest effect"
                else -> "Original: textures exactly as on the PS1"
            }) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("Nearest" to "Original", "Bilinear" to "Smooth", "xBR" to "xBR").forEach { (v, label) ->
                        Chip(label, texFilter == v) { texFilter = v; Prefs.texFilter = v; onChanged() }
                    }
                }
            }
            Tile("Renderer", if (swSoft) "Software: original look, try this if Sharper won't start" else "Hardware: uses the phone's graphics chip for HD and the wobble fix") {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Chip("Hardware", !swSoft) { swSoft = false; Prefs.swanSoftware = false; onChanged() }
                    Chip("Software", swSoft) { swSoft = true; Prefs.swanSoftware = true; onChanged() }
                }
            }
        }
        if (usingStandard) {
            Tile(if (usingSwan) "Standard: resolution" else "3D resolution", if (hd) "2×: sharper 3D models, but can look patchy over pre-rendered backgrounds" else "Original: best match for these games' pre-rendered backgrounds") {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Chip("1×", !hd) { hd = false; Prefs.hdResolution = false; onChanged() }
                    Chip("2×", hd) { hd = true; Prefs.hdResolution = true; onChanged() }
                }
            }
        }

        Tile("Screen filter", when (filter) {
            "Sharp" -> "Crisp pixels"
            "CRT" -> "Old TV scanlines"
            "LCD" -> "Handheld screen grid"
            "Enhanced" -> "Upscales the whole picture, backgrounds and FMVs too: cleaner edges, a slightly painted look"
            else -> "Smoothed edges, best with HD"
        }) {
            Row(Modifier.horizontalScroll(androidx.compose.foundation.rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf("Smooth", "Enhanced", "Sharp", "CRT", "LCD").forEach { f ->
                    Chip(f, filter == f) { filter = f; Prefs.filter = f; onChanged() }
                }
            }
        }

        Tile("Fast-forward speed", "Tap the fast-forward button in game") {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(2, 3, 4).forEach { s ->
                    Chip("$s×", ff == s) { ff = s; Prefs.ffSpeed = s; onChanged() }
                }
            }
        }

        Tile("Touch controls visibility", "${(opacity * 100).toInt()}%") {
            OpacitySlider(opacity) { opacity = it; Prefs.controlOpacity = it; onChanged() }
        }

        Tile("Vibrate on button press", null) {
            Toggle(haptics, "Vibrate on button press") { haptics = it; Prefs.haptics = it; onChanged() }
        }
    }
}
