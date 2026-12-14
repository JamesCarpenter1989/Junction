package com.james.junction

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject

data class CustomCheat(val id: String, val name: String, val code: String)

object Prefs {
    private lateinit var sp: SharedPreferences

    fun init(context: Context) {
        if (!::sp.isInitialized) {
            sp = context.applicationContext.getSharedPreferences("junction", Context.MODE_PRIVATE)
            UiState.accentName.value = accent
        }
    }

    var accent: String
        get() = sp.getString("accent", "Ember") ?: "Ember"
        set(v) { sp.edit().putString("accent", v).apply(); UiState.accentName.value = v }

    /** Render 3D at twice the PS1's resolution. */
    var hdResolution: Boolean
        get() = sp.getBoolean("hd2", false)
        set(v) = sp.edit().putBoolean("hd2", v).apply()

    /** Screen filter: Smooth, Sharp, CRT or LCD. */
    var filter: String
        get() = sp.getString("filter", "Smooth") ?: "Smooth"
        set(v) = sp.edit().putString("filter", v).apply()

    var ffSpeed: Int
        get() = sp.getInt("ff", 3)
        set(v) = sp.edit().putInt("ff", v).apply()

    /** Emulator core: "rearmed" (standard, no BIOS needed) or "swan" (sharper, needs a BIOS). */
    var core: String
        get() = sp.getString("core", "rearmed") ?: "rearmed"
        set(v) = sp.edit().putString("core", v).apply()

    /** Emulator chosen for one game ("rearmed" or "swan"); starts from the old app-wide choice. */
    fun coreFor(g: Game): String = sp.getString("core_${g.id}", null) ?: core
    fun setCoreFor(g: Game, v: String) = sp.edit().putString("core_${g.id}", v).apply()

    /** SwanStation internal resolution multiplier. */
    var swanScale: Int
        get() = sp.getInt("swan_scale", 3)
        set(v) = sp.edit().putInt("swan_scale", v).apply()

    /** SwanStation software renderer: no HD or wobble fix, but works when the hardware renderer won't. */
    var swanSoftware: Boolean
        get() = sp.getBoolean("swan_sw", false)
        set(v) = sp.edit().putBoolean("swan_sw", v).apply()

    /** Core that is running right now; still set on next launch means the emulator stopped unexpectedly. */
    var running: String
        get() = sp.getString("running", "") ?: ""
        set(v) { sp.edit().putString("running", v).commit() }

    /** Game id while Sharper is loading its autosave; still set after a crash means the autosave caused it. */
    var resuming: String
        get() = sp.getString("resuming", "") ?: ""
        set(v) { sp.edit().putString("resuming", v).commit() }

    /** SwanStation texture filter for 3D models: Nearest (original), Bilinear or xBR. */
    var texFilter: String
        get() = sp.getString("tex_filter", "Nearest") ?: "Nearest"
        set(v) = sp.edit().putString("tex_filter", v).apply()

    /** SwanStation PGXP: fixes wobbly polygons and warping textures. */
    var pgxp: Boolean
        get() = sp.getBoolean("pgxp", true)
        set(v) = sp.edit().putBoolean("pgxp", v).apply()

    var haptics: Boolean
        get() = sp.getBoolean("haptics", true)
        set(v) = sp.edit().putBoolean("haptics", v).apply()

    var controlOpacity: Float
        get() = sp.getFloat("opacity", 0.7f)
        set(v) = sp.edit().putFloat("opacity", v).apply()

    fun playMs(g: Game): Long = sp.getLong("play_${g.id}", 0L)
    fun addPlayMs(g: Game, ms: Long) { if (ms > 0) sp.edit().putLong("play_${g.id}", playMs(g) + ms).apply() }

    fun lastPlayed(g: Game): Long = sp.getLong("last_${g.id}", 0L)
    fun setLastPlayed(g: Game) = sp.edit().putLong("last_${g.id}", System.currentTimeMillis()).apply()

    fun lastDisc(g: Game): Int = sp.getInt("disc_${g.id}", 0)
    fun setLastDisc(g: Game, d: Int) = sp.edit().putInt("disc_${g.id}", d).apply()

    fun slotTime(g: Game, slot: Int): Long = sp.getLong("slot_time_${g.id}_$slot", 0L)
    fun slotPlay(g: Game, slot: Int): Long = sp.getLong("slot_play_${g.id}_$slot", 0L)
    fun slotDisc(g: Game, slot: Int): Int = sp.getInt("slot_disc_${g.id}_$slot", 0)
    fun setSlotMeta(g: Game, slot: Int, playMs: Long, disc: Int) {
        sp.edit()
            .putLong("slot_time_${g.id}_$slot", System.currentTimeMillis())
            .putLong("slot_play_${g.id}_$slot", playMs)
            .putInt("slot_disc_${g.id}_$slot", disc)
            .apply()
    }

    fun cheatOn(g: Game, id: String): Boolean = sp.getBoolean("cheat_${g.id}_$id", false)
    fun setCheatOn(g: Game, id: String, on: Boolean) = sp.edit().putBoolean("cheat_${g.id}_$id", on).apply()

    fun customCheats(g: Game): List<CustomCheat> {
        val raw = sp.getString("custom_${g.id}", null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                CustomCheat(o.getString("id"), o.getString("name"), o.getString("code"))
            }
        }.getOrDefault(emptyList())
    }

    fun setCustomCheats(g: Game, list: List<CustomCheat>) {
        val arr = JSONArray()
        list.forEach { arr.put(JSONObject().put("id", it.id).put("name", it.name).put("code", it.code)) }
        sp.edit().putString("custom_${g.id}", arr.toString()).apply()
    }
}
