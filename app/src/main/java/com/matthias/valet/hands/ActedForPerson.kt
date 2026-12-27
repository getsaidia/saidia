// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.hands

import java.util.concurrent.atomic.AtomicInteger

/**
 * Counts the actions the person OK'd that Valet then carried out: a send, a call, a payment and
 * the like (RiskCheck). A run that did one is never rerun with the whole goal ("Try again",
 * "Switch to cloud", "Try with Gemini?"), or it could send or call a second time (PRD track A).
 *
 * Counted the moment Valet goes ahead, before the result: if the service then stops answering,
 * Valet can't tell whether it went through, and that counts as done. The service and the app's
 * task loop share one process, so the count is seen even when the service died mid-step.
 */
object ActedForPerson {
    private val count = AtomicInteger()

    /** Valet is about to carry out an action the person OK'd. */
    fun okd() { count.incrementAndGet() }

    /** A mark to compare with later, taken when a run starts. */
    fun mark(): Int = count.get()

    /** Whether an OK'd action was carried out since [mark]. */
    fun since(mark: Int): Boolean = count.get() != mark

    /**
     * Whether a run's goal may be run again: never after an OK'd action, and at most once a task
     * ([reruns]: how many times this task's goal was already run again). 
     */
    fun mayRerun(acted: Boolean, reruns: Int = 0) = !acted && reruns < MAX_RERUNS

    const val MAX_RERUNS = 1
}
