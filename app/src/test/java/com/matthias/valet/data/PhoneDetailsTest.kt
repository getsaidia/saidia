// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.data

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PhoneDetailsTest {

    private fun props(vararg p: Pair<String, String>): (String) -> String? = p.toMap()::get

    @Test fun `the maker's skin is read from its own property`() {
        // A Xiaomi tablet: both Xiaomi properties are set; HyperOS wins.
        assertEquals("HyperOS" to "3", PhoneDetails.skin(props("ro.mi.os.version.name" to "OS3.0", "ro.miui.ui.version.name" to "V816"), null))
        assertEquals("HyperOS" to "1.0.5", PhoneDetails.skin(props("ro.mi.os.version.name" to "OS1.0.5.0"), null))
        assertEquals("MIUI" to "14", PhoneDetails.skin(props("ro.miui.ui.version.name" to "V140"), null))
        assertEquals("MIUI" to "12.5", PhoneDetails.skin(props("ro.miui.ui.version.name" to "V125"), null))
        assertEquals("One UI" to "3.1", PhoneDetails.skin(props(), 120100))
        assertEquals("One UI" to "6.1", PhoneDetails.skin(props(), 150100))
        assertEquals("ColorOS" to "14.0", PhoneDetails.skin(props("ro.build.version.oplusrom" to "V14.0"), null))
        assertEquals("HiOS" to "14.0.0", PhoneDetails.skin(props("ro.tranos.type" to "HiOS", "ro.tranos.version" to "14.0.0"), null))
        assertNull(PhoneDetails.skin(props(), null))
        assertNull(PhoneDetails.skin(props("ro.miui.ui.version.name" to "  "), 0))
    }

    @Test fun `the phone's one line names the model, Android and skin, and the language`() {
        val tablet = JSONObject().put("manufacturer", "Xiaomi").put("model", "2509BRP2DG").put("android", "16")
            .put("skin", "HyperOS").put("skin_version", "3").put("language", "English")
        assertEquals("Xiaomi 2509BRP2DG \u00b7 Android 16 (HyperOS 3) \u00b7 English", PhoneDetails.line(tablet))
        val samsung = JSONObject().put("manufacturer", "samsung").put("model", "SM-A107F").put("android", "11")
            .put("skin", "One UI").put("skin_version", "3.1").put("language", "French")
        assertEquals("Samsung SM-A107F \u00b7 Android 11 (One UI 3.1) \u00b7 French", PhoneDetails.line(samsung))
        val pixel = JSONObject().put("manufacturer", "Google").put("model", "Pixel 7").put("android", "15")
            .put("skin", JSONObject.NULL).put("skin_version", JSONObject.NULL).put("language", "English")
        assertEquals("Google Pixel 7 \u00b7 Android 15 \u00b7 English", PhoneDetails.line(pixel))
        assertNull(PhoneDetails.line(null))
    }

    @Test fun `a run's log gives its phone line, and an older log none`() {
        val phone = JSONObject().put("manufacturer", "Xiaomi").put("model", "2509BRP2DG").put("android", "16").put("language", "English")
        val start = JSONObject().put("type", "start").put("goal", "Set an alarm").put("phone", phone).toString()
        val end = """{"type":"end","status":"done","ended_by":"goal_met","steps":1}"""
        assertEquals("Xiaomi 2509BRP2DG \u00b7 Android 16 \u00b7 English", RunLogs.parse("r", listOf(start, end))!!.phone)
        assertNull(RunLogs.parse("r", listOf("""{"type":"start","goal":"Set an alarm"}""", end))!!.phone)
    }
}
