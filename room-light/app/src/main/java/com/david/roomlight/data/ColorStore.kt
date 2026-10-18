package com.david.roomlight.data

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject

/**
 * The light's own white settings, as shown in the grid.
 *
 * THE PRESET NUMBERS BELOW ARE A GUESS. The light has white presets 1 to 6 (command
 * 0x0809); which number is warm, neutral or cool has not been checked on the light.
 * iLink names its presets 1 White, 2 Natural light, 3 Sunlight, 4 Sunset, 5 Candlelight.
 * To change the mapping, edit only the `preset` numbers here; the saved list stores the
 * tone name ("warm", "neutral", "cool"), not the number, so saved lists stay valid.
 */
enum class WhiteTone(
    /** Name used in the saved list. Never change these. */
    val key: String,
    val label: String,
    /** White preset number sent to the light (1..6). */
    val preset: Int,
    /** How the swatch looks on screen, 0xRRGGBB. */
    val displayRgb: Int,
) {
    WARM("warm", "Warm white", preset = 1, displayRgb = 0xFFE2B8),
    NEUTRAL("neutral", "Neutral white", preset = 2, displayRgb = 0xFFF3E2),
    COOL("cool", "Cool white", preset = 3, displayRgb = 0xE9F1FF);

    val shortLabel: String get() = label.substringBefore(' ')

    companion object {
        fun fromKey(key: String): WhiteTone? = entries.firstOrNull { it.key == key }
    }
}

/** One entry of the colour grid. */
sealed interface Swatch {
    /** Unique within a list; also the identity used for reordering. */
    val key: String

    /** A colour sent with the RGB command; [rgb] is 0xRRGGBB. */
    data class Rgb(val rgb: Int) : Swatch {
        init { require(rgb in 0..0xFFFFFF) { "rgb must be 0xRRGGBB" } }
        override val key: String get() = "rgb:" + hex(rgb)
    }

    /** One of the light's own white settings. */
    data class White(val tone: WhiteTone) : Swatch {
        override val key: String get() = "white:" + tone.key
    }
}

internal fun hex(rgb: Int): String = "%06X".format(rgb and 0xFFFFFF)

/**
 * The saved list of colours in the grid. One instance per app: [ColorStore.get].
 *
 * Saved format (SharedPreferences file "colors", key "swatches", a JSON string):
 *
 * ```
 * {"version":1,"swatches":[
 *   {"type":"white","tone":"warm"},
 *   {"type":"rgb","rgb":"FF0000"}
 * ]}
 * ```
 *
 * - Order in the array is the order in the grid.
 * - "white" entries have "tone": "warm" | "neutral" | "cool" (see [WhiteTone]).
 * - "rgb" entries have "rgb": six hex digits RRGGBB, upper case.
 * - Entries that can't be understood are skipped; duplicates are dropped.
 * - A missing or unreadable value means the default list ([DEFAULTS]).
 *
 * Other parts of the app (the home screen widget) should read the list through
 * [swatches] rather than parsing the file themselves. [swatches] is a StateFlow that
 * also picks up changes written to the file from elsewhere.
 */
class ColorStore(private val storage: Storage) {

    /** Where the encoded list lives. The app uses SharedPreferences; tests use memory. */
    interface Storage {
        fun read(): String?
        fun write(value: String)
        /** Calls [onChange] when the value is changed by someone else. Optional. */
        fun observe(onChange: () -> Unit) {}
    }

    private val _swatches = MutableStateFlow(load())
    val swatches: StateFlow<List<Swatch>> = _swatches.asStateFlow()

    init {
        // First run: write the defaults so the saved value always exists.
        if (storage.read() == null) storage.write(encode(_swatches.value))
        storage.observe { reload() }
    }

    private fun load(): List<Swatch> = storage.read()?.let { decode(it) } ?: DEFAULTS

    /** Re-reads the saved value (used when it was changed outside this instance). */
    @Synchronized
    fun reload() {
        val fresh = load()
        if (fresh != _swatches.value) _swatches.value = fresh
    }

    /** Adds [swatch] at the end. Returns false (and changes nothing) if it is already in the list. */
    @Synchronized
    fun add(swatch: Swatch): Boolean {
        val list = _swatches.value
        if (list.any { it.key == swatch.key }) return false
        save(list + swatch)
        return true
    }

    @Synchronized
    fun delete(key: String) {
        val list = _swatches.value
        if (list.none { it.key == key }) return
        save(list.filterNot { it.key == key })
    }

    /** Moves the swatch with [key] to position [toIndex] (clamped to the list). */
    @Synchronized
    fun move(key: String, toIndex: Int) {
        val list = _swatches.value.toMutableList()
        val from = list.indexOfFirst { it.key == key }
        if (from < 0) return
        val to = toIndex.coerceIn(0, list.lastIndex)
        if (from == to) return
        list.add(to, list.removeAt(from))
        save(list)
    }

    /** Moves the swatch with [key] by [delta] places (-1 = one to the left). */
    @Synchronized
    fun moveBy(key: String, delta: Int) {
        val from = _swatches.value.indexOfFirst { it.key == key }
        if (from >= 0) move(key, from + delta)
    }

    /** Replaces the whole list (used for undo). Duplicates are dropped. */
    @Synchronized
    fun setAll(list: List<Swatch>) = save(list.distinctBy { it.key })

    @Synchronized
    fun restoreDefaults() = save(DEFAULTS)

    private fun save(list: List<Swatch>) {
        if (list == _swatches.value) return
        _swatches.value = list
        storage.write(encode(list))
    }

    companion object {
        const val PREFS_FILE = "colors"
        const val PREFS_KEY = "swatches"
        const val FORMAT_VERSION = 1

        /** What the grid holds on first run and after "Restore defaults". */
        val DEFAULTS: List<Swatch> = listOf(
            Swatch.White(WhiteTone.WARM),
            Swatch.White(WhiteTone.NEUTRAL),
            Swatch.White(WhiteTone.COOL),
            Swatch.Rgb(0xFF0000), // red
            Swatch.Rgb(0xFFFF00), // yellow
            Swatch.Rgb(0x00FF00), // green
            Swatch.Rgb(0x00FFFF), // light blue
            Swatch.Rgb(0x0000FF), // blue
            Swatch.Rgb(0xFF00FF), // purple
        )

        fun encode(list: List<Swatch>): String = list.joinToString(
            separator = ",",
            prefix = "{\"version\":$FORMAT_VERSION,\"swatches\":[",
            postfix = "]}",
        ) { s ->
            when (s) {
                is Swatch.White -> "{\"type\":\"white\",\"tone\":\"${s.tone.key}\"}"
                is Swatch.Rgb -> "{\"type\":\"rgb\",\"rgb\":\"${hex(s.rgb)}\"}"
            }
        }

        /** Null if [text] is not a saved list at all. Unknown entries are skipped. */
        fun decode(text: String): List<Swatch>? {
            val array = try {
                JSONObject(text).optJSONArray("swatches")
            } catch (e: Exception) {
                null
            } ?: return null
            val out = ArrayList<Swatch>(array.length())
            for (i in 0 until array.length()) {
                val o = array.optJSONObject(i) ?: continue
                val s: Swatch? = when (o.optString("type")) {
                    "white" -> WhiteTone.fromKey(o.optString("tone"))?.let { Swatch.White(it) }
                    "rgb" -> o.optString("rgb").removePrefix("#").let { h ->
                        if (h.length == 6) h.toIntOrNull(16)?.let { Swatch.Rgb(it) } else null
                    }
                    else -> null
                }
                if (s != null && out.none { it.key == s.key }) out.add(s)
            }
            return out
        }

        @Volatile private var instance: ColorStore? = null

        fun get(context: Context): ColorStore =
            instance ?: synchronized(this) {
                instance ?: ColorStore(PrefsStorage(context.applicationContext)).also { instance = it }
            }
    }

    private class PrefsStorage(context: Context) : Storage {
        private val prefs = context.getSharedPreferences(PREFS_FILE, Context.MODE_PRIVATE)
        private var lastWritten: String? = null
        // Kept in a field: SharedPreferences only holds listeners weakly.
        private var listener: SharedPreferences.OnSharedPreferenceChangeListener? = null

        override fun read(): String? = prefs.getString(PREFS_KEY, null)

        override fun write(value: String) {
            lastWritten = value
            prefs.edit().putString(PREFS_KEY, value).apply()
        }

        override fun observe(onChange: () -> Unit) {
            listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
                if (key == PREFS_KEY && read() != lastWritten) onChange()
            }.also { prefs.registerOnSharedPreferenceChangeListener(it) }
        }
    }
}
