package com.david.radioonline.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateCheckTest {

    private val url = "https://github.com/TotalDelay/radio-releases/releases/download/v1.2/radio-online-1.2.apk"

    @Test fun parsesNormalFile() {
        val info = UpdateCheck.parse(
            """{"versionCode": 12, "versionName": "1.2", "apkUrl": "$url"}"""
        )
        assertEquals(UpdateInfo(12, "1.2", url), info)
    }

    @Test fun parsesPrettyPrintedOtherOrderAndEscapedSlashes() {
        val json = """
            {
              "apkUrl" : "https:\/\/example.com\/a.apk",
              "versionName" : "2.0 \"beta\"",
              "versionCode" : 2000000
            }
        """.trimIndent()
        val info = UpdateCheck.parse(json)!!
        assertEquals(2_000_000L, info.versionCode)
        assertEquals("2.0 \"beta\"", info.versionName)
        assertEquals("https://example.com/a.apk", info.apkUrl)
    }

    @Test fun rejectsBrokenFiles() {
        assertNull(UpdateCheck.parse(""))
        assertNull(UpdateCheck.parse("<html>Not Found</html>"))
        assertNull(UpdateCheck.parse("""{"versionName": "1", "apkUrl": "$url"}"""))
        assertNull(UpdateCheck.parse("""{"versionCode": 3, "apkUrl": "$url"}"""))
        assertNull(UpdateCheck.parse("""{"versionCode": 3, "versionName": "1"}"""))
        assertNull(UpdateCheck.parse("""{"versionCode": "3", "versionName": "1", "apkUrl": "$url"}"""))
        assertNull(UpdateCheck.parse("""{"versionCode": 0, "versionName": "1", "apkUrl": "$url"}"""))
        assertNull(UpdateCheck.parse("""{"versionCode": 3, "versionName": "1", "apkUrl": "http://x/a.apk"}"""))
    }

    @Test fun onlyNewerVersionCodeCounts() {
        val info = UpdateInfo(5, "1.5", url)
        assertTrue(UpdateCheck.isNewer(info, 4))
        assertFalse(UpdateCheck.isNewer(info, 5))
        assertFalse(UpdateCheck.isNewer(info, 6))
        assertFalse(UpdateCheck.isNewer(null, 1))
    }

    @Test fun checksAtMostOnceADay() {
        val day = UpdateCheck.DAY_MILLIS
        val t = 1_800_000_000_000L
        assertTrue(UpdateCheck.isCheckDue(0, t))
        assertFalse(UpdateCheck.isCheckDue(t, t + 1000))
        assertFalse(UpdateCheck.isCheckDue(t, t + day - 1))
        assertTrue(UpdateCheck.isCheckDue(t, t + day))
        assertTrue(UpdateCheck.isCheckDue(t, t - 1000)) // clock moved back
    }
}
