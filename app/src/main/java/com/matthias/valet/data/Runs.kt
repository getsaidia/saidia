// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.data

/** How a task ended. */
enum class RunStatus { Done, Stopped, Failed }

/** One action Valet took, as shown in the step log. */
data class Step(
    val label: String,      // in plain words: Tapped "Search"
    val action: String,     // the raw action: tap #1
    val askedUser: Boolean = false,
)

/** One finished task. */
data class Run(
    val goal: String,
    val summary: String,    // what was achieved, for the Done screen
    val status: RunStatus,
    val detail: String,     // the short line under the goal in Recent
    val steps: List<Step>,
    val duration: String,
    val model: String,
    val id: String? = null,  // the run log's name (files/sessions/<id>.jsonl); null for the samples
    /** A run that didn't finish: why, in Saidia's own words ([com.matthias.valet.brain.TaskLoop.Outcome.reason]). */
    val reason: String? = null,
    /** The small status line on the run's screen: "Done · 1:00", "Stopped by you", "Didn’t finish". */
    val statusLine: String = "",
    /** False for a run Saidia did on the phone without asking a model (a battery answer, a chat read). */
    val usedModel: Boolean = true,
    /** The run page's thumbs: the person's last answer (true 👍, false 👎), from the page or the bubble; null if none. */
    val thumbs: Boolean? = null,
    /** The person's last comment on the run page; null if none. Kept in the run's own log. */
    val comment: String? = null,
    /** The phone it ran on, one line ("Xiaomi 2509BRP2DG · Android 16 (HyperOS 3) · English"); null in older logs. */
    val phone: String? = null,
    /** A done run that Saidia's own code checked; false when only the model said so, or nothing could be seen. */
    val checked: Boolean = true,
    /** The app a run that didn't finish left in front ("Calendar"); null if none. */
    val leftOpen: String? = null,
)

/**
 * Placeholder runs for the previews. Home's Recent list shows the real runs ([RunLogs]);
 * [suggestions] are the one-tap "Try" chips.
 */
object SampleRuns {
    val messageGift = Run(
        goal = "Message Gift \u201con my way\u201d",
        summary = "Messaged Gift \u201con my way\u201d in WhatsApp",
        status = RunStatus.Done,
        detail = "Done \u00b7 7 steps \u00b7 0:34",
        steps = listOf(
            Step("Opened WhatsApp", "open_app"),
            Step("Tapped \u201cSearch\u201d", "tap #1"),
            Step("Typed \u201cGift\u201d", "type #4"),
            Step("Opened the chat with Gift", "tap #3"),
            Step("Typed \u201con my way\u201d", "type #12"),
            Step("Asked you \u00b7 you said Send", "ask_user", askedUser = true),
            Step("Tapped \u201cSend\u201d", "tap #14"),
        ),
        duration = "0:34",
        model = "Cloud model",
    )

    val recent = listOf(
        messageGift,
        Run("Turn on dark mode", "", RunStatus.Stopped, "Stopped by you \u00b7 step 3", emptyList(), "0:09", "Cloud model"),
        Run("Set an alarm for 6:30", "", RunStatus.Failed, "Didn\u2019t finish \u00b7 hit 30-step limit", emptyList(), "1:52", "Cloud model"),
    )

    /** The test tasks from the build plan, offered as one-tap suggestions. */
    val suggestions = listOf("Turn on dark mode", "Set an alarm for 6:30", "Search YouTube", "New note")
}
