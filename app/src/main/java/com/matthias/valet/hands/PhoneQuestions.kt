// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.hands

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Questions Valet answers from the phone itself, with no model and no taps (PRD task 4, "How
 * much battery do I have?"): the battery, the time, the date and the next alarm. The values
 * come from [PhoneData] (read-only, from Android), so the answer is never a guess.
 *
 * Like the router, the whole question must match. Anything more ("…and turn on battery
 * saver") goes to the model as before.
 */
object PhoneQuestions {
    /** [answer]'s word for "don't say a time: show the alarm list" (Android's next alarm is early on this phone). */
    const val SHOW_ALARMS = "show_alarms"

    /** What is asked, and the [PhoneData] names its answer needs. */
    enum class Kind(val needs: List<String>) {
        BATTERY(listOf("battery")),
        CHARGING(listOf("battery")),
        TIME(emptyList()),
        DATE(emptyList()),
        NEXT_ALARM(listOf("next_alarm", "next_alarm_early")),
        /** "Is my phone in dark mode?": Android's own night mode, not two model steps through Quick Settings. */
        DARK_MODE(listOf("dark_mode")),
        /** "What can you do?": what Saidia does, said with no model and nothing done on the phone. */
        ABOUT(emptyList()),
        // Switches the phone reads itself: said as they are, on or
        // off, so "is Wi-Fi off?" gets a true answer too.
        WIFI(listOf("wifi_on")),
        BLUETOOTH(listOf("bluetooth_on")),
        AIRPLANE(listOf("airplane_mode_on")),
        MOBILE_DATA(listOf("mobile_data")),
        BATTERY_SAVER(listOf("battery_saver")),
        VOLUME(listOf("media_volume")),
        RINGER(listOf("ringer_mode")),
        STORAGE(listOf("storage")),
    }

    /**
     * Saidia's answer to "what can you do?" (on the cloud it went to the model, which ended "done" with its own note
     * about the question).
     */
    const val ABOUT_LINE = "I can open apps, call people and send WhatsApp messages, set timers and alarms, play music " +
        "and videos, and change settings like dark mode or Wi-Fi. I can also tell you the time, your battery or your " +
        "next alarm. Just say what you'd like."

    private val LEAD = Regex("^${com.matthias.valet.voice.SpokenName.LEAD}?(?:(?:please|pls|kindly)\\s+)?(?:(?:can|could|would|will) you\\s+)?" +
        "(?:please\\s+)?(?:tell me|check|show me|let me know|read(?: out)?(?: me)?|say|give me|find out|get me)?\\s*")
    private val TAIL = Regex("(?:,?\\s+(?:please|for me|thanks|thank you|now|right now|today))+$")

    private val ASKS: List<Pair<Kind, Regex>> = listOf(
        Kind.BATTERY to "how much (?:battery|charge|power)(?: (?:do i have|have i got|is left|left|remaining|is remaining|do i have left|have i got left|does (?:my|the|this) (?:phone|tablet) have))?",
        Kind.BATTERY to "(?:what(?:'s| is) )?(?:my |the )?(?:phone(?:'s)? |tablet(?:'s)? )?(?:battery|charge level)(?: level| percentage| percent| life| status)?(?: left)?",
        Kind.BATTERY to "how(?:'s| is) (?:my |the )?(?:phone(?:'s)? |tablet(?:'s)? )?battery(?: doing| looking)?",
        Kind.BATTERY to "what percent(?:age)? (?:is my|is the|am i on|is) (?:battery|phone|tablet)(?: on| at)?",
        Kind.BATTERY to "how full is (?:my |the )?battery",
        Kind.CHARGING to "is (?:my |the |this )?(?:phone|tablet|battery|device) charging",
        Kind.TIME to "what(?:'s| is) the time|what time is it|the time",
        Kind.DATE to "what(?:'s| is) (?:the date|today's date|the day)|what day is (?:it|today)|what(?:'s| is) today|the date|today's date",
        Kind.NEXT_ALARM to "(?:when|what time) is my (?:next )?alarm(?: set for)?|what(?:'s| is) my (?:next )?alarm|is (?:there an|my) alarm set|which alarm is set",
        Kind.DARK_MODE to "(?:is|are) (?:my |the |this )?(?:phone|tablet|screen|it|device)(?: (?:in|on|using|set to))? (?:dark|night) (?:mode|theme)(?: on)?|" +
            "(?:is|are) (?:the )?(?:dark|night) (?:mode|theme) (?:on|turned on|enabled|switched on)(?: on (?:my |the )?(?:phone|tablet))?|" +
            "am i (?:in|on|using) (?:dark|night) (?:mode|theme)|(?:is|are) (?:my |the )?(?:phone|tablet) (?:in|on) light (?:mode|theme)",
        Kind.ABOUT to "(?:(?:so|ok|okay|and|well|hey|hi|hello),? )?(?:what|how) (?:can|could|do) (?:you|we|i) do(?: now| here| for me| with you| next)?|" +
            "what (?:are you able|are you allowed) to do|what can you help(?: me)? with|how can you help(?: me)?|" +
            "what do you do|who are you|what are you|help|help me",
        Kind.WIFI to "(?:is|are) (?:my |the )?(?:wi-?fi|wi fi)(?: (?:on|off|turned on|turned off|enabled|switched on|switched off))?",
        Kind.BLUETOOTH to "(?:is|are) (?:my |the )?bluetooth(?: (?:on|off|turned on|turned off|enabled|switched on|switched off))?",
        Kind.AIRPLANE to "(?:is|am) (?:i |my |the )?(?:phone |tablet )?(?:in |on )?(?:airplane|aeroplane|flight|plane) mode(?: (?:on|off|turned on|enabled))?",
        Kind.MOBILE_DATA to "(?:is|are) (?:my |the )?(?:mobile|cellular) data(?: (?:on|off|turned on|turned off|enabled))?",
        Kind.BATTERY_SAVER to "(?:is|are) (?:my |the )?(?:battery saver|battery saving(?: mode)?|power saving(?: mode)?|power saver|low power mode)(?: (?:on|off|turned on|enabled))?",
        Kind.VOLUME to "what(?:'s| is) (?:my |the )?(?:media |music )?volume(?: (?:at|level|set to|on))?|how loud is (?:my |the )?(?:phone|tablet|volume|music)",
        Kind.RINGER to "(?:is|am) (?:i |my |the )?(?:phone |tablet )?(?:on |in )?(?:silent|vibrate|mute|muted)(?: mode)?|is (?:my |the )?(?:phone |tablet )?(?:ringer|ringtone) (?:on|off)",
        Kind.STORAGE to "how much (?:storage|space|free space|room)(?: (?:do i have|have i got|is left|left|is free|free|do i have left|is available))?(?: (?:on|in) (?:my |the )?(?:phone|tablet))?|" +
            "what(?:'s| is) my (?:free )?storage|is my (?:phone|tablet|storage) (?:full|almost full)",
    ).map { (k, p) -> k to Regex("^(?:$p)$") }

    /**
     * "whats my battery" as typed in a hurry: the usual short forms without their apostrophe, or
     * misspelt, read as written properly (Samsung A10s: "whats my battery" went to the model). Whole words only.
     */
    internal fun typed(t: String): String = SHORT.fold(t) { s, (from, to) -> from.replace(s, to) }

    private val SHORT = listOf(
        Regex("\\b(?:whats|wats|wat's|whts|what s)\\b") to "what's",
        Regex("\\bwat\\b") to "what",
        Regex("\\bhows\\b") to "how's",
        Regex("\\btodays\\b") to "today's",
        Regex("\\bphones\\b(?= (?:battery|charge))") to "phone's",
        Regex("\\btablets\\b(?= (?:battery|charge))") to "tablet's",
    )

    /** The question code can answer, or null. */
    fun match(request: String): Kind? {
        var t = request.lowercase().replace('\u2019', '\'').trim().trimEnd('?', '.', '!').trim()
        t = typed(t)
        t = TAIL.replace(LEAD.replace(t, ""), "").trim().trimEnd(',', '?').trim()
        if (t.isEmpty()) return null
        return ASKS.firstOrNull { it.second.matches(t) }?.first
    }

    /**
     * The spoken and shown answer, from the values [PhoneData] gave (`battery` = "68% charging",
     * `next_alarm` = "2026-12-25 06:30" or "none"; null or "unknown" when Android won't say).
     */
    fun answer(kind: Kind, values: Map<String, String?>, now: LocalDateTime): String {
        fun known(name: String) = values[name]?.takeIf { it.isNotBlank() && it != "unknown" }
        return when (kind) {
            Kind.BATTERY, Kind.CHARGING -> {
                val v = known("battery") ?: return "Android didn't say how much battery is left."
                val percent = v.substringBefore(' ')
                when {
                    v.endsWith(" not charging") -> if (kind == Kind.CHARGING) "No, it isn't charging. The battery is at $percent." else "The battery is at $percent."
                    v.endsWith(" charging") -> if (kind == Kind.CHARGING) "Yes, it's charging. The battery is at $percent." else "The battery is at $percent and charging."
                    else -> "The battery is at $percent."
                }
            }
            Kind.ABOUT -> ABOUT_LINE
            // Drafts.
            Kind.DARK_MODE -> when (known("dark_mode")) {
                "yes" -> "Yes, dark mode is on."
                "no" -> "No, dark mode is off."
                "auto", "custom" -> "Dark mode is on a schedule, so it turns on and off by itself."
                else -> "Android didn't say whether dark mode is on."
            }
            Kind.WIFI -> onOff(known("wifi_on"), "Wi-Fi")
            Kind.BLUETOOTH -> onOff(known("bluetooth_on"), "Bluetooth")
            Kind.AIRPLANE -> onOff(known("airplane_mode_on"), "Airplane mode")
            Kind.MOBILE_DATA -> onOff(known("mobile_data"), "Mobile data")
            Kind.BATTERY_SAVER -> onOff(known("battery_saver"), "Battery saver")
            Kind.VOLUME -> {
                val (level, top) = known("media_volume")?.split('/')?.mapNotNull { it.trim().toIntOrNull() }?.takeIf { it.size == 2 && it[1] > 0 }
                    ?: return "Android didn't say how loud the phone is."
                if (level == 0) "Media volume is off." else "Media volume is at ${level * 100 / top}%."
            }
            Kind.RINGER -> when (known("ringer_mode")) {
                "silent" -> "Your phone is on silent."
                "vibrate" -> "Your phone is on vibrate."
                "normal" -> "Your ringer is on."
                else -> "Android didn't say whether your phone is on silent."
            }
            Kind.STORAGE -> {
                val (free, total) = known("storage")?.split('/')?.mapNotNull { it.trim().toLongOrNull() }?.takeIf { it.size == 2 && it[1] > 0 }
                    ?: return "Android didn't say how much storage is free."
                "You have ${gb(free)} free of ${gb(total)}."
            }
            Kind.TIME -> "It's ${com.matthias.valet.data.ClockWords.time(now.toLocalTime())}."
            Kind.DATE -> "It's ${now.format(DateTimeFormatter.ofPattern("EEEE d MMMM", Locale.UK))}."
            Kind.NEXT_ALARM -> {
                // Early here (Xiaomi's Clock) or another app's (a Calendar reminder): TaskLoop opens the alarm list instead ([AlarmCheck.unsure]).
                if (known("next_alarm_early") == "yes") return SHOW_ALARMS
                val v = known("next_alarm") ?: return "Android didn't say when your next alarm is."
                if (v == "none") return "No alarm is set."
                val at = runCatching { LocalDateTime.parse(v, DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")) }.getOrNull()
                    ?: return "Your next alarm is at $v."
                "Your next alarm is ${day(at.toLocalDate(), now.toLocalDate())} at ${com.matthias.valet.data.ClockWords.time(at.toLocalTime())}."
            }
        }
    }

    /** "Wi-Fi is on." from a setting's 1 or 0 (Wi-Fi's 2 and 3 are on too), or PhoneReader's yes or no. */
    private fun onOff(v: String?, what: String): String {
        val on = when (val t = v?.trim()) { "yes" -> true; "no" -> false; else -> t?.toIntOrNull()?.let { it > 0 } }
        val inSentence = if (what == "Wi-Fi" || what == "Bluetooth") what else what.replaceFirstChar { it.lowercase() }
        return when (on) { true -> "$what is on."; false -> "$what is off."; null -> "Android didn't say whether $inSentence is on." }
    }

    /** Bytes as "12.3 GB" (a decimal GB, as phones show storage). */
    private fun gb(bytes: Long): String {
        val g = bytes / 1_000_000_000.0
        return if (g >= 100) "%.0f GB".format(Locale.UK, g) else "%.1f GB".format(Locale.UK, g)
    }

    private fun day(date: LocalDate, today: LocalDate): String = when (date) {
        today -> "today"
        today.plusDays(1) -> "tomorrow"
        else -> if (date.isBefore(today.plusDays(7))) "on " + date.format(DateTimeFormatter.ofPattern("EEEE", Locale.UK))
            else "on " + date.format(DateTimeFormatter.ofPattern("EEEE d MMMM", Locale.UK))
    }

    /** The values in a query's answer lines: `Data: battery=68% charging` -> battery to "68% charging". */
    fun values(lines: List<String>): Map<String, String?> = lines
        .filter { it.startsWith("Data: ") && !it.startsWith("Data: failed") }
        .associate { it.removePrefix("Data: ").substringBefore('=') to it.substringAfter('=', "").ifEmpty { null } }
}
