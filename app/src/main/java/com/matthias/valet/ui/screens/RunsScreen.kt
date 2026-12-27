// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import com.matthias.valet.R
import com.matthias.valet.data.Run
import com.matthias.valet.data.RunLogs
import com.matthias.valet.data.RunTimes
import com.matthias.valet.ui.ChipButton
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.graphicsLayer
import com.matthias.valet.ui.RowDivider
import com.matthias.valet.ui.SectionLabel
import com.matthias.valet.ui.ValetCard
import com.matthias.valet.ui.theme.Valet
import com.matthias.valet.ui.theme.ValetType

/**
 * Every run on the phone, newest first, by day ("See all" on Home). A
 * drop-down picks Today, the last 7 days, this month or all, with a line counting how they went;
 * tapping a count shows only those.
 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun RunsScreen(runs: List<Run>, storage: String, onBack: () -> Unit, onOpenRun: (Run) -> Unit) {
    val c = Valet.colors
    val today = remember { java.time.LocalDate.now() }
    var range by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf(RunTimes.Range.ALL) }
    var kind by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf(RunTimes.Kind.ALL) }
    val summary = remember(runs, range) { RunTimes.summary(runs, range, today) }
    val shown = remember(summary, kind) { summary.runs.filter { RunTimes.ofKind(it, kind) } }
    val days = remember(shown) { shown.groupBy { dayHeading(it.id, today) }.toList() }
    LazyColumn(
        modifier = Modifier.fillMaxSize().background(c.background),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 22.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Row(Modifier.fillMaxWidth().height(44.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) {
                    Icon(painterResource(R.drawable.ic_arrow_back), "Back to home", tint = c.ink, modifier = Modifier.size(22.dp))
                }
                Text(ALL_RUNS, style = ValetType.rowStrong, color = c.ink)
            }
        }
        item { Text("${RunLogs.KEPT} $storage", style = ValetType.small, color = c.muted) }
        if (runs.isEmpty()) item { Text(NO_RUNS, style = ValetType.small, color = c.muted) }
        else item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                RangePicker(range, onPick = { range = it; kind = RunTimes.Kind.ALL })
                // The count for the range; a tap shows only those runs, a second tap all of them again.
                androidx.compose.foundation.layout.FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    ChipButton(RunTimes.runsLine(summary.total), onClick = { kind = RunTimes.Kind.ALL }, selected = kind == RunTimes.Kind.ALL)
                    ChipButton(RunTimes.doneLine(summary.done), selected = kind == RunTimes.Kind.DONE,
                        onClick = { kind = if (kind == RunTimes.Kind.DONE) RunTimes.Kind.ALL else RunTimes.Kind.DONE })
                    ChipButton(RunTimes.notDoneLine(summary.notDone), selected = kind == RunTimes.Kind.NOT_DONE,
                        onClick = { kind = if (kind == RunTimes.Kind.NOT_DONE) RunTimes.Kind.ALL else RunTimes.Kind.NOT_DONE })
                }
                if (shown.isEmpty()) Text(NO_RUNS_HERE, style = ValetType.small, color = c.muted)
            }
        }
        items(days, key = { it.first }) { (day, inDay) ->
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SectionLabel(day)
                ValetCard {
                    inDay.forEachIndexed { i, run ->
                        if (i > 0) RowDivider()
                        RecentRow(run, onClick = { onOpenRun(run) })
                    }
                }
            }
        }
    }
}

/** The range drop-down: the chosen range, tap to pick another. */
@Composable
private fun RangePicker(range: RunTimes.Range, onPick: (RunTimes.Range) -> Unit) {
    val c = Valet.colors
    var open by remember { androidx.compose.runtime.mutableStateOf(false) }
    androidx.compose.foundation.layout.Box {
        Row(
            modifier = Modifier.height(44.dp)
                .background(c.surface, androidx.compose.foundation.shape.RoundedCornerShape(22.dp))
                .border(1.dp, c.chipBorder, androidx.compose.foundation.shape.RoundedCornerShape(22.dp))
                .clickable(onClickLabel = CHOOSE_RANGE) { open = true }
                .padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(range.title, style = ValetType.chip, color = c.ink)
            Icon(painterResource(R.drawable.ic_chevron_right), null, tint = c.muted,
                modifier = Modifier.size(16.dp).graphicsLayer { rotationZ = 90f })
        }
        androidx.compose.material3.DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            RunTimes.Range.entries.forEach { r ->
                androidx.compose.material3.DropdownMenuItem(text = { Text(r.title) }, onClick = { onPick(r); open = false })
            }
        }
    }
}

/**
 * When the run with log [id] started, for its card: "Today 14:18", "Yesterday 9:02 pm", "24 Dec,
 * 21:40", in the phone's language and its 12- or 24-hour setting. Null for a run without a log.
 */
@Composable
internal fun startedLabel(id: String?): String? {
    val context = androidx.compose.ui.platform.LocalContext.current
    val today = remember { java.time.LocalDate.now() }
    val locale = context.resources.configuration.locales[0]
    val is24 = remember { android.text.format.DateFormat.is24HourFormat(context) }
    val formats = remember(locale, is24) {
        fun f(skeleton: String) = java.time.format.DateTimeFormatter.ofPattern(
            android.text.format.DateFormat.getBestDateTimePattern(locale, skeleton), locale)
        Triple(f(if (is24) "Hm" else "hm"), f("dMMM"), f("dMMMy"))
    }
    return RunTimes.label(id, today, { formats.first.format(it) },
        { if (it.year == today.year) formats.second.format(it) else formats.third.format(it) })
}

const val CHOOSE_RANGE = "Choose which runs to show"
const val NO_RUNS_HERE = "No runs here."
const val ALL_RUNS = "All runs"
const val SEE_ALL = "See all"
const val NO_RUNS = "No runs yet."

/**
 * The full list's day heading: "Today", "Yesterday", then the date in the phone's own language and
 * format (Valet is for any country), from the log's name ("2026-12-25T09-41-00").
 */
internal fun dayHeading(id: String?, today: java.time.LocalDate): String {
    val day = id?.take(10)?.let { runCatching { java.time.LocalDate.parse(it) }.getOrNull() } ?: return "Recent"
    return when (day) {
        today -> "Today"
        today.minusDays(1) -> "Yesterday"
        else -> day.format(java.time.format.DateTimeFormatter.ofLocalizedDate(java.time.format.FormatStyle.MEDIUM))
    }
}
