// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.hands

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneSetupTest {

    @Test
    fun `each maker is recognised, brands included`() {
        assertEquals("xiaomi", PhoneSetup.maker("Xiaomi", "Redmi"))
        assertEquals("xiaomi", PhoneSetup.maker("Xiaomi", "POCO"))
        assertEquals("samsung", PhoneSetup.maker("samsung", "samsung"))
        assertEquals("huawei", PhoneSetup.maker("HONOR", "HONOR"))
        assertEquals("oppo", PhoneSetup.maker("OnePlus", "OnePlus"))
        assertEquals("vivo", PhoneSetup.maker("vivo", "iQOO"))
        assertEquals("other", PhoneSetup.maker("Google", "google"))
    }

    @Test
    fun `a Xiaomi gets Autostart, battery saver and the lock in recents`() {
        val steps = PhoneSetup.steps("Xiaomi", "Redmi", 35, accessibilityOn = true)
        assertEquals(listOf("autostart", "battery_saver", "lock_recents"), steps.map { it.id })
        assertNull(steps.last().targets) // done by hand: no screen to open
        val saver = steps[1].targets!!.single() as PhoneSetup.Target.Screen
        assertEquals("{pkg}", saver.extras["package_name"])
    }

    @Test
    fun `restricted settings only when the service is off on Android 13 and later`() {
        assertEquals("restricted", PhoneSetup.steps("Google", "google", 33, accessibilityOn = false).single().id)
        assertTrue(PhoneSetup.steps("Google", "google", 33, accessibilityOn = true).isEmpty())
        assertTrue(PhoneSetup.steps("Google", "google", 32, accessibilityOn = false).isEmpty())
        assertEquals(listOf("restricted", "never_sleeping"), PhoneSetup.steps("samsung", "samsung", 34, false).map { it.id })
    }

    @Test
    fun `a Samsung opens Device care's Battery page, else Android's battery page`() {
        // Android's battery intent lands on Samsung's usage graphs, which have no Background usage limits.
        val step = PhoneSetup.steps("samsung", "samsung", 30, accessibilityOn = true).single()
        assertEquals(listOf(PhoneSetup.Target.Screen("com.samsung.android.lool", "com.samsung.android.sm.battery.ui.BatteryActivity"),
            PhoneSetup.Target.Battery), step.targets)
    }

    @Test
    fun `where Valet is in Accessibility, by maker and Android version`() {
        assertEquals("In Accessibility, open Installed services, then Saidia, and switch it on.",
            PhoneSetup.accessibilityWhere("samsung", "samsung", 30)) // A10s, Android 11
        assertTrue("Installed apps" in PhoneSetup.accessibilityWhere("samsung", "samsung", 34))
        assertTrue("Downloaded apps" in PhoneSetup.accessibilityWhere("Google", "google", 36)) // Pixel
        assertTrue("Downloaded services" in PhoneSetup.accessibilityWhere("Google", "google", 30))
        // Unchecked makers get both usual names.
        assertTrue("Downloaded apps or Installed apps" in PhoneSetup.accessibilityWhere("Xiaomi", "Redmi", 35))
    }
}
