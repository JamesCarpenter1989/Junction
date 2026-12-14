package com.james.junction

import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.SurfaceView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import com.swordfish.libretrodroid.ShaderConfig
import com.swordfish.libretrodroid.Variable
import com.swordfish.libretrodroid.session.InitialState
import com.swordfish.libretrodroid.session.LibretroDroidSession
import com.swordfish.libretrodroid.session.SessionConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import kotlin.math.abs

class PlayerActivity : ComponentActivity(), GameMenuActions {

    companion object {
        const val EXTRA_GAME = "game"
        const val EXTRA_RESUME = "resume"
    }

    private val session = LibretroDroidSession
    override lateinit var game: Game

    private var menuOpen by mutableStateOf(false)
    private var menuTab by mutableStateOf(MenuTab.Saves)
    private var fastForward by mutableStateOf(false)
    private var toast by mutableStateOf<String?>(null)
    private var errorText by mutableStateOf<String?>(null)
    private var slotsVersion by mutableIntStateOf(0)
    private var discs by mutableIntStateOf(1)
    private var backupText by mutableStateOf<String?>(null)
    private var undoAvailable by mutableStateOf(false)
    private val undoStack = ArrayDeque<ByteArray>()
    private var lastBackupAt = 0L
    private var coreName = "rearmed"
    private var currentDisc by mutableIntStateOf(0)

    private var created = false
    private var running = false
    private var runStartedAt = 0L
    private var toastJob: Job? = null
    private val saveLock = Mutex()

    /** Cheat id -> index registered with the emulator core. */
    private val cheatIndex = mutableMapOf<String, Int>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Prefs.init(this)
        // Never rebuild the player after Android restarted the app (for example after a crash):
        // go back to the library instead, so a bad emulator setting can't trap the app.
        if (savedInstanceState != null) { finish(); return }
        game = Game.fromId(intent.getStringExtra(EXTRA_GAME)) ?: run { finish(); return }
        val launch = Store.launchFile(this, game) ?: run {
            Toast.makeText(this, "Add the disc files for ${game.title} first", Toast.LENGTH_LONG).show()
            finish(); return
        }

        goFullScreen()
        val refreshRate = preferSixtyHertz()

        runCatching { Store.backupCard(this, game) }
        val sram = Store.sramFile(this, game).takeIf { it.exists() }?.readBytes()
        val resume = intent.getBooleanExtra(EXTRA_RESUME, false)
        val autosave = Store.stateFile(this, game, Store.SLOT_AUTO)
        coreName = Store.activeCore(this, game)
        // SwanStation's hardware renderer isn't ready for a state at start-up, so Sharper loads the
        // autosave a moment after the game is running instead.
        val deferResume = coreName == "swan"
        val initial = if (resume && autosave.exists() && !deferResume) {
            InitialState(autosave.readBytes(), Prefs.slotDisc(game, Store.SLOT_AUTO))
        } else null
        val config = SessionConfig(
            coreFilePath = Store.coreLibrary(this, game).absolutePath,
            game = SessionConfig.GameSource.Path(launch.absolutePath),
            systemDirectory = Store.systemDir(this).absolutePath,
            savesDirectory = Store.savesDir(this).absolutePath,
            variables = coreVariables(),
            shader = shaderFor(Prefs.filter),
            glesVersion = SessionConfig.GlesVersion.GLES_3,
            refreshRate = refreshRate,
        )
        Prefs.running = "$coreName:${game.id}"
        session.create(config, sram, initial)
        created = true
        Prefs.setLastPlayed(game)

        lifecycleScope.launch {
            session.errors.collect { e ->
                errorText = "The game couldn't run (${e.message ?: e.javaClass.simpleName}). " +
                    "Check the disc files are complete, then try again."
            }
        }

        if (resume && deferResume && autosave.exists()) {
            lifecycleScope.launch {
                delay(1200)
                Prefs.resuming = game.id
                runCatching {
                    val disc = Prefs.slotDisc(game, Store.SLOT_AUTO)
                    if (session.getAvailableDisks() > 1 && session.getCurrentDisk() != disc) session.changeDisk(disc)
                    if (!loadKeepingCard(autosave.readBytes())) showToast("Couldn't resume, starting fresh")
                }
                delay(4000)
                Prefs.resuming = ""
            }
        }

        // Once the core has loaded: register cheats and read the disc count.
        lifecycleScope.launch {
            delay(1500)
            runCatching { registerCheats() }
            runCatching {
                discs = session.getAvailableDisks().coerceAtLeast(1)
                currentDisc = session.getCurrentDisk()
            }
        }

        // Autosave every five minutes of play.
        lifecycleScope.launch {
            while (isActive) {
                delay(5 * 60_000L)
                if (running && !menuOpen) saveSlotInternal(Store.SLOT_AUTO, quiet = true)
            }
        }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (menuOpen) resume() else openMenu()
            }
        })

        setContent {
            Box(Modifier.fillMaxSize().background(J.bg)) {
                AndroidView(
                    factory = { ctx -> SurfaceView(ctx).also { it.keepScreenOn = true; session.attach(it) } },
                    modifier = Modifier.fillMaxSize()
                )
                if (!menuOpen) {
                    ControlsOverlay(
                        send = ::sendKey,
                        fastForward = fastForward,
                        escapeKeys = if (game == Game.FF9) listOf(KeyEvent.KEYCODE_BUTTON_L2, KeyEvent.KEYCODE_BUTTON_R2)
                            else listOf(KeyEvent.KEYCODE_BUTTON_L1, KeyEvent.KEYCODE_BUTTON_R1),
                        onMenu = ::openMenu,
                        onFastForward = ::toggleFastForward,
                        onQuickSave = { saveSlot(Store.SLOT_QUICK) },
                        onQuickLoad = { loadSlot(Store.SLOT_QUICK) },
                    )
                }
                toast?.let { msg ->
                    Box(
                        Modifier.align(Alignment.TopCenter).padding(top = 12.dp)
                            .clip(RoundedCornerShape(10.dp)).background(J.card).padding(horizontal = 14.dp, vertical = 8.dp)
                    ) { Text(msg, style = Type.label) }
                }
                if (menuOpen) {
                    GameMenu(
                        actions = this@PlayerActivity,
                        tab = menuTab,
                        onTab = { menuTab = it },
                        slotsVersion = slotsVersion,
                        discs = discs,
                        currentDisc = currentDisc,
                    )
                }
                errorText?.let { msg ->
                    Dialog(onDismissRequest = { finish() }) {
                        Column(
                            Modifier.clip(RoundedCornerShape(18.dp)).background(J.card).padding(20.dp).width(420.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Text("Something went wrong", style = Type.heading)
                            Text(msg, style = Type.body)
                            Row { Pill("Back to library", { finish() }, filled = true) }
                        }
                    }
                }
            }
        }
    }

    // ---- Lifecycle -------------------------------------------------------

    override fun onStart() {
        super.onStart()
        if (created) Prefs.running = "$coreName:${game.id}"
        if (created && !menuOpen) startRunning()
    }

    override fun onStop() {
        if (created) {
            persistNow()
            stopRunning()
        }
        Prefs.running = ""
        super.onStop()
    }

    override fun onDestroy() {
        if (created) {
            session.detach()
            session.destroy()
            created = false
        }
        super.onDestroy()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) goFullScreen()
    }

    private fun startRunning() {
        if (running) return
        session.start()
        running = true
        runStartedAt = SystemClock.elapsedRealtime()
    }

    private fun stopRunning() {
        if (!running) return
        session.stop()
        running = false
        Prefs.addPlayMs(game, SystemClock.elapsedRealtime() - runStartedAt)
    }

    private fun totalPlayMs(): Long =
        Prefs.playMs(game) + if (running) SystemClock.elapsedRealtime() - runStartedAt else 0L

    /** Autosave and keep the memory card, blocking briefly so nothing is lost when you leave. */
    private fun persistNow() {
        runBlocking {
            withTimeoutOrNull(4000) {
                runCatching { saveSlotInternal(Store.SLOT_AUTO, quiet = true) }
            }
        }
    }

    // ---- Menu ------------------------------------------------------------

    private fun openMenu() {
        if (menuOpen) return
        fastForward = false
        session.frameSpeed = 1
        releaseAllKeys()
        stopRunning()
        menuOpen = true
        slotsVersion++
    }

    override fun resume() {
        menuOpen = false
        startRunning()
    }

    override fun quit() {
        lifecycleScope.launch {
            saveSlotInternal(Store.SLOT_AUTO, quiet = true)
            finish()
        }
    }

    private fun toggleFastForward() {
        fastForward = !fastForward
        session.frameSpeed = if (fastForward) Prefs.ffSpeed else 1
    }

    override fun settingsChanged() {
        session.shader = shaderFor(Prefs.filter)
        if (fastForward) session.frameSpeed = Prefs.ffSpeed
        if (coreName == "rearmed") lifecycleScope.launch {
            runCatching {
                session.updateVariables(
                    Variable("pcsx_rearmed_neon_enhancement_enable", if (Prefs.hdResolution) "enabled" else "disabled")
                )
            }
        }
        if (coreName == "swan") lifecycleScope.launch {
            runCatching { session.updateVariables(Variable("swanstation_GPU_TextureFilter", Prefs.texFilter)) }
        }
    }

    override fun changeDisc(index: Int) {
        lifecycleScope.launch {
            runCatching {
                session.changeDisk(index)
                currentDisc = session.getCurrentDisk()
                Prefs.setLastDisc(game, currentDisc)
                showToast("Disc ${currentDisc + 1} inserted")
            }
        }
    }

    // ---- Save states -----------------------------------------------------

    /**
     * Load a save point without touching the memory card. Sharper stores the card inside its save
     * points, so loading an older one used to wipe in-game saves made since.
     */
    private suspend fun loadKeepingCard(state: ByteArray): Boolean {
        val card = runCatching { session.serializeSRAM() }.getOrNull()
        val ok = session.unserializeState(state)
        if (ok && card != null && card.isNotEmpty()) runCatching { session.unserializeSRAM(card) }
        return ok
    }

    override fun saveSlot(slot: Int) {
        lifecycleScope.launch { saveSlotInternal(slot, quiet = false) }
    }

    override fun loadSlot(slot: Int) {
        lifecycleScope.launch {
            val file = Store.stateFile(this@PlayerActivity, game, slot)
            if (!file.exists()) { showToast("${Store.slotName(slot)} is empty"); return@launch }
            val ok = runCatching {
                val bytes = withContext(Dispatchers.IO) { file.readBytes() }
                val wantedDisc = Prefs.slotDisc(game, slot)
                if (discs > 1 && session.getCurrentDisk() != wantedDisc) session.changeDisk(wantedDisc)
                loadKeepingCard(bytes)
            }.getOrDefault(false)
            if (ok) {
                currentDisc = runCatching { session.getCurrentDisk() }.getOrDefault(currentDisc)
                showToast("Loaded ${Store.slotName(slot).lowercase()}")
                if (menuOpen) resume()
            } else showToast("Couldn't load that save")
        }
    }

    private suspend fun saveSlotInternal(slot: Int, quiet: Boolean) = saveLock.withLock {
        val ok = runCatching {
            val state = session.serializeState()
            val sram = session.serializeSRAM()
            val disc = runCatching { session.getCurrentDisk() }.getOrDefault(0)
            val shot = runCatching { withTimeoutOrNull(1500) { session.takeScreenshot(320, 240) } }.getOrNull()
            withContext(Dispatchers.IO) {
                Store.writeSafely(Store.stateFile(this@PlayerActivity, game, slot), state)
                if (sram.isNotEmpty()) Store.writeSafely(Store.sramFile(this@PlayerActivity, game), sram)
                shot?.let { Store.saveThumb(this@PlayerActivity, game, slot, it) }
            }
            Prefs.setSlotMeta(game, slot, totalPlayMs(), disc)
            Prefs.setLastDisc(game, disc)
            true
        }.getOrDefault(false)
        slotsVersion++
        if (!quiet) showToast(if (ok) "Saved to ${Store.slotName(slot).lowercase()}" else "Couldn't save")
        Unit
    }

    // ---- Cheats ----------------------------------------------------------

    private suspend fun registerCheats() {
        val all = Cheats.forGame(game).map { it.id to it.code } +
            Prefs.customCheats(game).map { "c_" + it.id to it.code }
        all.forEach { (id, code) -> registerCheat(id, code) }
    }

    private suspend fun registerCheat(id: String, code: String) {
        val index = cheatIndex.size
        cheatIndex[id] = index
        // The core adds a new cheat switched off, then we set its real state.
        session.setCheat(index, false, code)
        session.setCheat(index, Prefs.cheatOn(game, id), code)
    }

    override fun setCheat(id: String, code: String, on: Boolean) {
        Prefs.setCheatOn(game, id, on)
        lifecycleScope.launch {
            runCatching {
                val index = cheatIndex[id]
                if (index == null) registerCheat(id, code) else session.setCheat(index, on, code)
            }
        }
    }

    override fun addCustomCheat(name: String, code: String) {
        val cheat = CustomCheat(System.currentTimeMillis().toString(36), name, code)
        Prefs.setCustomCheats(game, Prefs.customCheats(game) + cheat)
        setCheat("c_" + cheat.id, code, true)
    }

    override fun removeCustomCheat(cheat: CustomCheat) {
        setCheat("c_" + cheat.id, cheat.code, false)
        Prefs.setCustomCheats(game, Prefs.customCheats(game).filterNot { it.id == cheat.id })
    }

    // ---- Editor ----------------------------------------------------------

    override val mem: Mem = object : Mem {
        override suspend fun read(addr: Int, len: Int): ByteArray = session.readMemory(addr and 0x1FFFFF, len)
        override suspend fun write(addr: Int, data: ByteArray): Boolean = session.writeMemory(addr and 0x1FFFFF, data)
    }

    override val lastBackupText: String? get() = backupText
    override val canUndo: Boolean get() = undoAvailable

    override suspend fun backupBeforeEdit() {
        val now = SystemClock.elapsedRealtime()
        if (undoStack.isNotEmpty() && now - lastBackupAt < 15_000) return
        val state = runCatching { session.serializeState() }.getOrNull() ?: return
        undoStack.addLast(state)
        while (undoStack.size > 5) undoStack.removeFirst()
        lastBackupAt = now
        backupText = java.text.SimpleDateFormat("HH:mm", java.util.Locale.UK).format(java.util.Date())
        undoAvailable = true
    }

    override fun undoEdit() {
        val state = undoStack.removeLastOrNull() ?: return
        lifecycleScope.launch {
            val ok = runCatching { session.unserializeState(state) }.getOrDefault(false)
            undoAvailable = undoStack.isNotEmpty()
            lastBackupAt = 0L
            if (undoStack.isEmpty()) backupText = null
            showToast(if (ok) "Edit undone" else "Couldn't undo")
        }
    }

    override fun toast(text: String) = showToast(text)

    // ---- Input -----------------------------------------------------------

    private val heldKeys = mutableSetOf<Int>()

    private fun sendKey(keyCode: Int, down: Boolean) {
        if (down) heldKeys += keyCode else heldKeys -= keyCode
        session.sendKeyEvent(if (down) KeyEvent.ACTION_DOWN else KeyEvent.ACTION_UP, keyCode)
    }

    private fun releaseAllKeys() {
        heldKeys.toList().forEach { sendKey(it, false) }
    }

    private fun isGamepad(event: KeyEvent): Boolean {
        val s = event.source
        return (s and InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD ||
            (s and InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK ||
            (s and InputDevice.SOURCE_DPAD) == InputDevice.SOURCE_DPAD && event.keyCode != KeyEvent.KEYCODE_BACK
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        // A Bluetooth controller works too; its Select+Start opens the menu.
        if (!menuOpen && isGamepad(event) && event.keyCode != KeyEvent.KEYCODE_BACK) {
            if (event.keyCode == KeyEvent.KEYCODE_BUTTON_MODE && event.action == KeyEvent.ACTION_DOWN) { openMenu(); return true }
            sendKey(event.keyCode, event.action == KeyEvent.ACTION_DOWN)
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    override fun dispatchGenericMotionEvent(event: MotionEvent): Boolean {
        if (!menuOpen && (event.source and InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK) {
            session.sendMotionEvent(LibretroDroidSession.MOTION_SOURCE_DPAD, event.getAxisValue(MotionEvent.AXIS_HAT_X), event.getAxisValue(MotionEvent.AXIS_HAT_Y))
            session.sendMotionEvent(LibretroDroidSession.MOTION_SOURCE_ANALOG_LEFT, event.getAxisValue(MotionEvent.AXIS_X), event.getAxisValue(MotionEvent.AXIS_Y))
            session.sendMotionEvent(LibretroDroidSession.MOTION_SOURCE_ANALOG_RIGHT, event.getAxisValue(MotionEvent.AXIS_Z), event.getAxisValue(MotionEvent.AXIS_RZ))
            return true
        }
        return super.dispatchGenericMotionEvent(event)
    }

    // ---- Helpers ---------------------------------------------------------

    private fun showToast(text: String) {
        toastJob?.cancel()
        toast = text
        toastJob = lifecycleScope.launch { delay(1800); toast = null }
    }

    private fun goFullScreen() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
    }

    /** PS1 games run at 60 frames a second, so ask the screen for its 60 Hz mode for smooth motion. */
    @Suppress("DEPRECATION")
    private fun preferSixtyHertz(): Float {
        val disp = (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) this.display else windowManager.defaultDisplay)
            ?: return 60f
        val current = disp.mode
        val best = disp.supportedModes
            .filter { it.physicalWidth == current.physicalWidth && it.physicalHeight == current.physicalHeight }
            .minByOrNull { abs(it.refreshRate - 60f) }
        if (best != null) {
            window.attributes = window.attributes.also { it.preferredDisplayModeId = best.modeId }
            return best.refreshRate
        }
        return disp.refreshRate
    }

    private fun coreVariables(): Array<Variable> = if (coreName == "swan") swanVariables() else rearmedVariables()

    private fun swanVariables(): Array<Variable> {
        val pgxp = if (Prefs.pgxp) "true" else "false"
        return arrayOf(
            // The recompiler marks a fixed 4 KB-aligned buffer executable, which fails on phones
            // with 16 KB memory pages (crash at start). The cached interpreter needs no such buffer.
            Variable("swanstation_CPU_ExecutionMode", "CachedInterpreter"),
            Variable("swanstation_CPU_FastmemMode", "Disabled"),
            Variable("swanstation_GPU_Renderer", if (Prefs.swanSoftware) "Software" else "OpenGL"),
            Variable("swanstation_GPU_ResolutionScale", Prefs.swanScale.toString()),
            Variable("swanstation_GPU_TrueColor", "true"),
            Variable("swanstation_GPU_TextureFilter", Prefs.texFilter),
            Variable("swanstation_GPU_PGXPEnable", pgxp),
            Variable("swanstation_GPU_PGXPCulling", pgxp),
            Variable("swanstation_GPU_PGXPTextureCorrection", pgxp),
            Variable("swanstation_GPU_WidescreenHack", "false"),
            Variable("swanstation_Display_AspectRatio", "4:3"),
            Variable("swanstation_BIOS_PathNTSCU", "scph5501.bin"),
            Variable("swanstation_BIOS_PathPAL", "scph5502.bin"),
            Variable("swanstation_BIOS_PathNTSCJ", "scph5500.bin"),
            Variable("swanstation_BIOS_PatchFastBoot", "true"),
            Variable("swanstation_MemoryCards_Card1Type", "Libretro"),
        )
    }

    private fun rearmedVariables(): Array<Variable> = arrayOf(
        Variable("pcsx_rearmed_neon_enhancement_enable", if (Prefs.hdResolution) "enabled" else "disabled"),
        Variable("pcsx_rearmed_neon_enhancement_no_main", "disabled"),
        Variable("pcsx_rearmed_bios", "auto"),
        Variable("pcsx_rearmed_show_bios_bootlogo", "disabled"),
        Variable("pcsx_rearmed_drc", "enabled"),
        Variable("pcsx_rearmed_frameskip_type", "disabled"),
        Variable("pcsx_rearmed_dithering", "enabled"),
        Variable("pcsx_rearmed_region", "auto"),
    )

    private fun shaderFor(filter: String): ShaderConfig = when (filter) {
        "Sharp" -> ShaderConfig.Sharp
        "CRT" -> ShaderConfig.CRT
        "LCD" -> ShaderConfig.LCD
        "Enhanced" -> ShaderConfig.CUT3(
            staticSharpness = 1.0f,
            blendMaxSharpness = 1.0f,
            softEdgesSharpeningAmount = 1.5f,
        )
        else -> ShaderConfig.CUT2()
    }
}
