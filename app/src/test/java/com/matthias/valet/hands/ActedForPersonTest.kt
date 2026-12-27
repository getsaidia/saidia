// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.hands

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ActedForPersonTest {

    @Test
    fun `a run with no OK'd action may be rerun`() {
        val mark = ActedForPerson.mark()
        assertFalse(ActedForPerson.since(mark))
        assertTrue(ActedForPerson.mayRerun(ActedForPerson.since(mark)))
    }

    @Test
    fun `a run that sent or called is never rerun`() {
        val mark = ActedForPerson.mark()
        ActedForPerson.okd()
        assertTrue(ActedForPerson.since(mark))
        assertFalse(ActedForPerson.mayRerun(ActedForPerson.since(mark)))
    }

    @Test
    fun `an OK'd action in an earlier run doesn't stop the next one being rerun`() {
        ActedForPerson.okd()
        val mark = ActedForPerson.mark() // the next run starts
        assertFalse(ActedForPerson.since(mark))
    }

    @Test
    fun `a goal is run again at most once a task`() {
        assertTrue(ActedForPerson.mayRerun(acted = false, reruns = 0)) // the first run: Try again offered
        assertFalse(ActedForPerson.mayRerun(acted = false, reruns = 1)) // after one retry: no more
        assertFalse(ActedForPerson.mayRerun(acted = true, reruns = 0)) // it sent or called: never
        assertFalse(ActedForPerson.mayRerun(acted = true, reruns = 1))
    }
}
