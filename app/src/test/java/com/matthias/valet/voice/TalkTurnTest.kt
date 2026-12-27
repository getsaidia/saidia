// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.voice

import com.matthias.valet.voice.TalkTurn.Meant
import org.junit.Assert.assertEquals
import org.junit.Test

class TalkTurnTest {

    @Test fun `while paused, carry on hands back, stop stops, anything else is a new task`() {
        assertEquals(Meant.Resume, TalkTurn.meaning("Carry on.", paused = true))
        assertEquals(Meant.Resume, TalkTurn.meaning("okay, continue", paused = true))
        assertEquals(Meant.Resume, TalkTurn.meaning("never mind", paused = true))
        assertEquals(Meant.StopTask, TalkTurn.meaning("Stop", paused = true))
        assertEquals(Meant.StopTask, TalkTurn.meaning("cancel it", paused = true))
        assertEquals(Meant.Goal("Call Mum instead"), TalkTurn.meaning("Call Mum instead", paused = true))
        // "Stop the music" is a task, not a stop.
        assertEquals(Meant.Goal("stop the music"), TalkTurn.meaning("stop the music", paused = true))
    }

    @Test fun `with nothing paused, a goodbye ends it and words are a new task`() {
        assertEquals(Meant.Nothing, TalkTurn.meaning("thanks", paused = false))
        assertEquals(Meant.Nothing, TalkTurn.meaning("  ", paused = false))
        assertEquals(Meant.Nothing, TalkTurn.meaning(null, paused = true))
        assertEquals(Meant.Goal("carry on"), TalkTurn.meaning("carry on", paused = false))
        assertEquals(Meant.Goal("What's my battery?"), TalkTurn.meaning("What's my battery?", paused = false))
    }
}
