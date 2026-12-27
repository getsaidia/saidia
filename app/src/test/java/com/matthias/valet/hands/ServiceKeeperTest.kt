// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.hands

import com.matthias.valet.hands.ServiceKeeper.Plan
import org.junit.Assert.assertEquals
import org.junit.Test

class ServiceKeeperTest {

    private fun plan(connected: Boolean = false, listed: Boolean = true, bound: Boolean = false, onlyIfMissing: Boolean = false) =
        ServiceKeeper.plan(connected, listed, bound, onlyIfMissing)

    @Test
    fun `a connected service is left alone`() {
        assertEquals(Plan.NOTHING, plan(connected = true, bound = true))
        assertEquals(Plan.NOTHING, plan(connected = true, listed = false))
    }

    @Test
    fun `a service dropped from the setting is put back`() {
        assertEquals(Plan.ON, plan(listed = false))
        assertEquals(Plan.ON, plan(listed = false, onlyIfMissing = true)) // after a reboot too
    }

    @Test
    fun `a service Android has bound but that hasn't connected yet is connecting, not stuck`() {
        // A fresh process: Android binds the service, and the app's resume can come before onServiceConnected.
        assertEquals(Plan.WAIT, plan(bound = true))
    }

    @Test
    fun `a listed service Android doesn't have bound is switched off and on`() {
        // A Xiaomi tablet: swiped from recents, still listed, never bound again.
        assertEquals(Plan.OFF_ON, plan(bound = false))
    }

    @Test
    fun `after a reboot a listed service is left for Android to bind`() {
        assertEquals(Plan.NOTHING, plan(bound = false, onlyIfMissing = true))
    }
}
