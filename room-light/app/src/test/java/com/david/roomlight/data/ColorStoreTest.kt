package com.david.roomlight.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ColorStoreTest {

    /** Stands in for the phone's saved settings; survives "restarts" (new ColorStore). */
    private class MemoryStorage(var value: String? = null) : ColorStore.Storage {
        var writes = 0
        var onChange: (() -> Unit)? = null
        override fun read() = value
        override fun write(value: String) {
            this.value = value
            writes++
        }
        override fun observe(onChange: () -> Unit) {
            this.onChange = onChange
        }
    }

    private fun keys(store: ColorStore) = store.swatches.value.map { it.key }

    @Test fun firstRunHasDefaultsAndSavesThem() {
        val storage = MemoryStorage()
        val store = ColorStore(storage)
        assertEquals(ColorStore.DEFAULTS, store.swatches.value)
        assertEquals(ColorStore.encode(ColorStore.DEFAULTS), storage.value)
    }

    @Test fun defaultsAreThreeWhitesThenSixColours() {
        val d = ColorStore.DEFAULTS
        assertEquals(listOf(WhiteTone.WARM, WhiteTone.NEUTRAL, WhiteTone.COOL), d.take(3).map { (it as Swatch.White).tone })
        assertEquals(
            listOf(0xFF0000, 0xFFFF00, 0x00FF00, 0x00FFFF, 0x0000FF, 0xFF00FF),
            d.drop(3).map { (it as Swatch.Rgb).rgb },
        )
    }

    @Test fun whitePresetTableIsOneToThree() {
        assertEquals(1, WhiteTone.WARM.preset)
        assertEquals(2, WhiteTone.NEUTRAL.preset)
        assertEquals(3, WhiteTone.COOL.preset)
        WhiteTone.entries.forEach { assertTrue(it.preset in 1..6) }
    }

    @Test fun addAppendsAtTheEnd() {
        val store = ColorStore(MemoryStorage())
        assertTrue(store.add(Swatch.Rgb(0xFF6951)))
        assertEquals(Swatch.Rgb(0xFF6951), store.swatches.value.last())
        assertEquals(ColorStore.DEFAULTS.size + 1, store.swatches.value.size)
    }

    @Test fun addingADuplicateDoesNothing() {
        val storage = MemoryStorage()
        val store = ColorStore(storage)
        val writes = storage.writes
        assertFalse(store.add(Swatch.Rgb(0xFF0000)))
        assertFalse(store.add(Swatch.White(WhiteTone.COOL)))
        assertEquals(ColorStore.DEFAULTS, store.swatches.value)
        assertEquals(writes, storage.writes)
    }

    @Test fun deleteRemovesOnlyThatSwatch() {
        val store = ColorStore(MemoryStorage())
        store.delete("white:warm")
        store.delete("rgb:0000FF")
        assertEquals(
            listOf("white:neutral", "white:cool", "rgb:FF0000", "rgb:FFFF00", "rgb:00FF00", "rgb:00FFFF", "rgb:FF00FF"),
            keys(store),
        )
        store.delete("rgb:123456") // not there: no change
        assertEquals(7, store.swatches.value.size)
    }

    @Test fun moveToIndex() {
        val store = ColorStore(MemoryStorage())
        store.move("rgb:FF00FF", 0)
        assertEquals("rgb:FF00FF", keys(store).first())
        store.move("rgb:FF00FF", 99) // clamped to the end
        assertEquals("rgb:FF00FF", keys(store).last())
        store.move("white:warm", 2)
        assertEquals(listOf("white:neutral", "white:cool", "white:warm"), keys(store).take(3))
    }

    @Test fun moveByOneLeftAndRight() {
        val store = ColorStore(MemoryStorage())
        store.moveBy("rgb:FF0000", -1)
        assertEquals(listOf("white:warm", "white:neutral", "rgb:FF0000", "white:cool"), keys(store).take(4))
        store.moveBy("rgb:FF0000", +1)
        assertEquals(ColorStore.DEFAULTS, store.swatches.value)
        store.moveBy("white:warm", -1) // already first
        assertEquals(ColorStore.DEFAULTS, store.swatches.value)
    }

    @Test fun restoreDefaultsBringsBackDeletedWhitesAndDropsExtras() {
        val store = ColorStore(MemoryStorage())
        store.delete("white:warm")
        store.delete("white:cool")
        store.add(Swatch.Rgb(0x92FF54))
        store.move("rgb:FF0000", 5)
        store.restoreDefaults()
        assertEquals(ColorStore.DEFAULTS, store.swatches.value)
    }

    @Test fun changesSurviveARestart() {
        val storage = MemoryStorage()
        ColorStore(storage).apply {
            add(Swatch.Rgb(0xB38AFF))
            delete("white:neutral")
            move("rgb:B38AFF", 0)
        }
        val after = ColorStore(storage)
        assertEquals("rgb:B38AFF", keys(after).first())
        assertFalse(keys(after).contains("white:neutral"))
        assertEquals(ColorStore.DEFAULTS.size, after.swatches.value.size)
    }

    @Test fun emptiedListStaysEmptyAfterRestart() {
        val storage = MemoryStorage()
        val store = ColorStore(storage)
        ColorStore.DEFAULTS.forEach { store.delete(it.key) }
        assertTrue(ColorStore(storage).swatches.value.isEmpty())
    }

    @Test fun savedFormatIsExactlyAsDocumented() {
        val text = ColorStore.encode(listOf(Swatch.White(WhiteTone.WARM), Swatch.Rgb(0x00FF7F), Swatch.Rgb(0x0000AB)))
        assertEquals(
            "{\"version\":1,\"swatches\":[" +
                "{\"type\":\"white\",\"tone\":\"warm\"}," +
                "{\"type\":\"rgb\",\"rgb\":\"00FF7F\"}," +
                "{\"type\":\"rgb\",\"rgb\":\"0000AB\"}]}",
            text,
        )
    }

    @Test fun encodeDecodeRoundTrip() {
        val list = ColorStore.DEFAULTS + Swatch.Rgb(0x010203)
        assertEquals(list, ColorStore.decode(ColorStore.encode(list)))
        assertEquals(emptyList<Swatch>(), ColorStore.decode(ColorStore.encode(emptyList())))
    }

    @Test fun decodeIsForgiving() {
        val text = """
            {"version":2,"swatches":[
              {"type":"rgb","rgb":"#ff6951"},
              {"type":"rgb","rgb":"FF6951"},
              {"type":"rgb","rgb":"nothex"},
              {"type":"rgb","rgb":"FFF"},
              {"type":"white","tone":"candle"},
              {"type":"scene","number":9},
              {"type":"white","tone":"cool","extra":true},
              "junk"
            ]}
        """.trimIndent()
        assertEquals(listOf(Swatch.Rgb(0xFF6951), Swatch.White(WhiteTone.COOL)), ColorStore.decode(text))
    }

    @Test fun unreadableSavedValueFallsBackToDefaults() {
        assertNull(ColorStore.decode("not json"))
        assertNull(ColorStore.decode("{\"something\":1}"))
        assertEquals(ColorStore.DEFAULTS, ColorStore(MemoryStorage("garbage")).swatches.value)
    }

    @Test fun picksUpChangesWrittenElsewhere() {
        val storage = MemoryStorage()
        val store = ColorStore(storage)
        storage.value = ColorStore.encode(listOf(Swatch.Rgb(0x123456)))
        storage.onChange!!.invoke()
        assertEquals(listOf(Swatch.Rgb(0x123456)), store.swatches.value)
    }

    @Test fun setAllKeepsOrderAndDropsDuplicates() {
        val store = ColorStore(MemoryStorage())
        store.setAll(listOf(Swatch.Rgb(1), Swatch.White(WhiteTone.COOL), Swatch.Rgb(1)))
        assertEquals(listOf("rgb:000001", "white:cool"), keys(store))
    }
}
