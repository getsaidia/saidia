// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.brain

/**
 * When a step goes to the brain with a screenshot as well as the text (PRD, "Mobile data": text
 * by default, a screenshot only when the text list is nearly empty or Valet is stuck). A
 * screenshot is ~50-90 KB against ~10 KB of text, so it's worth it only when the text can't
 * carry the screen: a game, a map, a video, a web page drawn as one picture, or a step that
 * keeps going wrong on a screen the list may be describing badly.
 */
object ScreenshotRule {

    /** Fewer numbered elements than this and the list is "nearly empty". */
    const val THIN = 4
    /** At most this many screenshots a task, so a stuck task can't eat the person's data. */
    const val MAX_PER_TASK = 5

    private val NUMBERED = Regex("(?m)^\\[\\d+] ")

    /**
     * Why this step should carry a screenshot, or null for text only. [history]: Valet's
     * "action -> result" lines so far; [note]: Valet's note on how the task is going
     * (StopPolicy's "Saidia: …" hint or warning); [sentSoFar]: screenshots already sent this task.
     */
    fun why(screen: String?, history: List<String>, note: String?, sentSoFar: Int): String? {
        if (sentSoFar >= MAX_PER_TASK) return null
        if (screen.isNullOrBlank()) return "no screen text"
        val elements = NUMBERED.findAll(screen).count()
        if (elements < THIN) return "only $elements element${if (elements == 1) "" else "s"} in the text"
        // StopPolicy's notes when the task is going round: failures, no change, no new screen.
        if (note != null && STUCK_NOTES.any { it in note }) return "stuck: " + note.removePrefix("Saidia: ")
        val last = history.lastOrNull()?.substringAfter(" -> ", "").orEmpty()
        if (last.endsWith("but nothing changed on screen")) return "the last action changed nothing"
        val results = history.takeLast(2).map { it.substringAfter(" -> ", "") }
        if (results.size == 2 && results.all { it.startsWith("failed") || it.startsWith("not run") })
            return "the last two actions failed"
        return null
    }

    /** The parts of StopPolicy's notes that mean the task isn't moving (not the step-count reminders). */
    private val STUCK_NOTES = listOf("failed", "changed nothing", "without reaching a new screen", "Look for another way", "stuck for")
}
