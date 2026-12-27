// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.ui.screens

import org.junit.Assert.assertTrue
import org.junit.Test

class TeamRunsWordsTest {
    @Test fun `the opt-in explanation says a run deleted here is deleted from the team`() {
        val approved = "If you delete a run yourself, the copy you sent to the team is deleted too. " +
            "Runs your phone clears automatically keep their sent copy for up to 90 days."
        assertTrue(TeamRunsWords.EXPLAIN, TeamRunsWords.EXPLAIN.endsWith("Runs are kept for 90 days at most. $approved"))
    }
}
