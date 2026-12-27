// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.hands

import android.Manifest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** When Android won't show the permission box again, and only then, the person is sent to settings. */
class PermissionBlockTest {

    @Test
    fun `refused with no box shown is blocked, whatever Saidia remembers`() {
        assertTrue(PermissionBlock.blocked(granted = false, rationale = false, deniedBefore = true, boxShown = false))
        assertTrue(PermissionBlock.blocked(granted = false, rationale = false, deniedBefore = false, boxShown = false))
    }

    @Test
    fun `a Deny the person tapped in the box is theirs, even the second one`() {
        assertFalse(PermissionBlock.blocked(granted = false, rationale = true, deniedBefore = false, boxShown = true)) // first Deny
        assertFalse(PermissionBlock.blocked(granted = false, rationale = false, deniedBefore = true, boxShown = true)) // second Deny
    }

    @Test
    fun `Android's rationale or a grant is never blocked`() {
        assertFalse(PermissionBlock.blocked(granted = false, rationale = true, deniedBefore = true, boxShown = false))
        assertFalse(PermissionBlock.blocked(granted = true, rationale = false, deniedBefore = true, boxShown = false))
    }

    @Test
    fun `when the box couldn't be seen, an earlier Deny decides`() {
        assertTrue(PermissionBlock.blocked(granted = false, rationale = false, deniedBefore = true, boxShown = null))
        assertFalse(PermissionBlock.blocked(granted = false, rationale = false, deniedBefore = false, boxShown = null)) // first ask
    }

    @Test
    fun `the line names the setting`() {
        assertEquals("Android won't show the permission box again. Turn on Contacts in Saidia's settings.",
            PermissionBlock.line(arrayOf(Manifest.permission.READ_CONTACTS)))
        assertEquals("Phone", PermissionBlock.settingName(CallPermission.PERMISSIONS))
    }

    @Test
    fun `open settings or cancel, by voice`() {
        for (s in listOf("open settings", "Settings", "yes open it", "okay")) assertEquals(s, true, PermissionBlock.spoken(s))
        for (s in listOf("cancel", "no", "never mind", "don't")) assertEquals(s, false, PermissionBlock.spoken(s))
        assertNull(PermissionBlock.spoken("what"))
        assertNull(PermissionBlock.spoken(null))
    }
}
