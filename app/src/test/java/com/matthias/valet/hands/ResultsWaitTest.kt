// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.hands

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ResultsWaitTest {

    private val box = Box(0, 0, 100, 100)

    private fun window(vararg nodes: ScreenNode, kind: WindowKind = WindowKind.App) =
        CapturedWindow("Settings", kind, "com.android.settings", box, true, ScreenNode(className = "FrameLayout", box = box, children = nodes.toList()))

    @Test
    fun `a spinner keeps it waiting, up to the cap`() {
        // Galaxy A10s: the search still spinning when the settle wait ended.
        assertTrue(ResultsWait.keepWaiting(2000, changed = false, busy = true, text = "[1] text field \"screen timeout\""))
        assertFalse(ResultsWait.keepWaiting(ResultsWait.MAX_MS, changed = true, busy = true, text = ""))
    }

    @Test
    fun `a changing screen keeps it waiting, a still one stops after a moment`() {
        assertTrue(ResultsWait.keepWaiting(0, changed = true, busy = false, text = ""))
        assertTrue(ResultsWait.keepWaiting(300, changed = false, busy = false, text = ""))
        assertTrue(ResultsWait.keepWaiting(1500, changed = false, busy = false, text = "")) // Samsung's hit came at 3 s
        assertTrue(ResultsWait.keepWaiting(3000, changed = true, busy = false, text = ""))
        val rows = "[1] text field \"screen off\" (focused)\n[2] button \"Clear\"\n[3] item \"Secure lock settings, Auto lock when screen turns off\""
        assertFalse(ResultsWait.keepWaiting(3000, changed = false, busy = false, text = rows))
    }

    @Test
    fun `a search box with nothing under it yet is waited for longer`() {
        // Samsung A10s, the first search after opening Settings: nothing at 4.9 s, the hit at 6.3 s.
        val blank = "[1] text field \"screen timeout\" (focused)\n[2] button \"Clear\""
        assertTrue(ResultsWait.keepWaiting(5000, changed = false, busy = false, text = blank))
        assertFalse(ResultsWait.keepWaiting(ResultsWait.BLANK_MS, changed = false, busy = false, text = blank))
        assertFalse(ResultsWait.keepWaiting(1000, changed = false, busy = false, text = blank + "\n[3] text \"No results found\""))
    }

    @Test
    fun `a page that says it found nothing ends the wait`() {
        assertFalse(ResultsWait.keepWaiting(0, changed = true, busy = false, text = "[2] text \"No results\""))
        assertFalse(ResultsWait.keepWaiting(300, changed = false, busy = false, text = "[2] text \"No search results\""))
        // Unless it is still searching.
        assertTrue(ResultsWait.keepWaiting(300, changed = false, busy = true, text = "[2] text \"No results\""))
    }

    @Test
    fun `only a progress bar without a value in an app's window counts as a spinner`() {
        val spinner = ScreenNode(className = "ProgressBar", box = Box(40, 40, 60, 60))
        assertTrue(ResultsWait.busy(listOf(window(ScreenNode(className = "LinearLayout", box = box, children = listOf(spinner))))))
        val download = spinner.copy(range = Range(40f, 0f, 100f))
        assertFalse(ResultsWait.busy(listOf(window(download))))
        assertFalse(ResultsWait.busy(listOf(window(spinner.copy(visible = false)))))
        assertFalse(ResultsWait.busy(listOf(window(spinner.copy(box = Box(0, 0, 0, 0))))))
        assertFalse(ResultsWait.busy(listOf(window(spinner, kind = WindowKind.System))))
        assertFalse(ResultsWait.busy(listOf(window(ScreenNode(className = "TextView", text = "Wi-Fi", box = box)))))
    }

    @Test
    fun `a skill step's page is waited for a moment, then the skill hands over`() {
        assertTrue(ResultsWait.stepKeepWaiting(0))
        assertTrue(ResultsWait.stepKeepWaiting(2700))
        assertFalse(ResultsWait.stepKeepWaiting(ResultsWait.STEP_MS))
    }
}
