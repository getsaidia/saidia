// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.hands

import org.junit.Assert.assertEquals
import org.junit.Test

class SettingNamesTest {

    @Test
    fun `screen timeout has Xiaomi's name first`() {
        val others = SettingNames.alternatives("Find the screen timeout setting")
        assertEquals("sleep", others.first().name)
        assertEquals("Find the sleep setting", others.first().goal)
    }

    @Test
    fun `any name in a group finds the others, keeping the rest of the goal`() {
        val others = SettingNames.alternatives("find the Sleep settings")
        assertEquals("find the screen timeout settings", others.first().goal)
        assertEquals(true, others.none { it.name == "sleep" })
    }

    @Test
    fun `the longest name wins, and whole words only`() {
        assertEquals("screen lock", SettingNames.alternatives("find screen lock type setting").let { o ->
            assertEquals(true, o.none { it.name == "screen lock type" }); o.first().name })
        assertEquals(emptyList<SettingNames.Other>(), SettingNames.alternatives("find the sleepy cat setting"))
        assertEquals(emptyList<SettingNames.Other>(), SettingNames.alternatives("find the wallpaper setting"))
    }
}
