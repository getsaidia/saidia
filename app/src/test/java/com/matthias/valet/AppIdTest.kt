// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet

import org.junit.Assert.assertEquals
import org.junit.Test

/** The installed app's ID: app.saidia; the code keeps its package. */
class AppIdTest {

    @Test
    fun `the app installs as app_saidia, with the code still in com_matthias_valet`() {
        assertEquals("app.saidia", BuildConfig.APPLICATION_ID)
        assertEquals("com.matthias.valet", AppIdTest::class.java.packageName)
    }
}
