// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.ui.screens

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.matthias.valet.R
import com.matthias.valet.data.BlockedApps
import com.matthias.valet.hands.PrivateScreens
import com.matthias.valet.ui.BigButton
import com.matthias.valet.ui.RowDivider
import com.matthias.valet.ui.SafetyNote
import com.matthias.valet.ui.SectionLabel
import com.matthias.valet.ui.ValetCard
import com.matthias.valet.ui.theme.Valet
import com.matthias.valet.ui.theme.ValetType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Settings > Blocked apps: the apps Valet stops at, so it neither reads nor acts in them.
 * Each home-screen app has a switch; the built-in password managers are
 * always blocked. The list stays on this phone ([BlockedApps]).
 */
@Composable
fun BlockedAppsScreen(onBack: () -> Unit) {
    val c = Valet.colors
    val context = LocalContext.current
    val store = remember { BlockedApps(context) }
    var yours by remember { mutableStateOf(store.packages()) }
    var allowed by remember { mutableStateOf(store.allowed()) }
    var apps by remember { mutableStateOf<Map<String, String>?>(null) }
    var launchers by remember { mutableStateOf(emptySet<String>()) }
    // Reading every app's name takes a moment on a phone with many apps: off the main thread.
    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) {
            launchers = homeApps(context)
            apps = launcherApps(context)
        }
    }

    Column(
        Modifier.fillMaxSize().background(c.background).verticalScroll(rememberScrollState())
            .padding(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.clickable(onClick = onBack).padding(vertical = 4.dp)) {
            Icon(painterResource(R.drawable.ic_chevron_right), "Back", tint = c.ink, modifier = Modifier.size(20.dp).rotate(180f))
            Text("Blocked apps", style = ValetType.title, color = c.ink, modifier = Modifier.padding(start = 6.dp))
        }
        Text("If one of these apps comes to the front during a task, Saidia stops there. It doesn\u2019t read the screen or tap anything in it.",
            style = ValetType.body, color = c.muted)

        val shown = apps
        val rows = shown?.let { PrivateScreens.rows(it, yours, context.packageName, launchers, allowed) }
        // Banking and payment apps first, by name only. A task stops in them by itself ("yes, stop automatically in banking
// apps"); switched off, one is allowed.
        val (money, other) = rows.orEmpty().partition { it.money }
        val toggle = { row: PrivateScreens.AppRow, on: Boolean ->
            store.setStops(row.pkg, row.money, on); yours = store.packages(); allowed = store.allowed()
        }
        if (money.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                SectionLabel(MONEY_LABEL)
                Text(MONEY_NOTE, style = ValetType.small, color = c.muted)
            }
            ValetCard {
                money.forEachIndexed { i, row ->
                    if (i > 0) RowDivider()
                    AppSwitch(row) { toggle(row, it) }
                }
            }
            if (money.any { !it.blocked }) {
                BigButton(BLOCK_ALL, onClick = {
                    money.filter { !it.blocked }.forEach { store.setStops(it.pkg, money = true, stops = true) }
                    yours = store.packages(); allowed = store.allowed()
                })
            }
        }

        SectionLabel(if (money.isEmpty()) "Apps" else OTHER_LABEL)
        ValetCard {
            if (rows == null) {
                Text("Finding your apps\u2026", style = ValetType.small, color = c.muted, modifier = Modifier.padding(14.dp))
            } else {
                other.forEachIndexed { i, row ->
                    if (i > 0) RowDivider()
                    AppSwitch(row) { toggle(row, it) }
                }
            }
        }
        SafetyNote("Password managers are always blocked. On Android 11 and later, Saidia also stops at any screen its app keeps private from screenshots.")
    }
}


private const val MONEY_LABEL = "Looks like banking or payments"
private const val MONEY_NOTE = "Saidia stops in these by itself, going by their names only. Switch one off if it isn\u2019t a banking app, and check the other apps too."
private const val BLOCK_ALL = "Block all of these"
private const val OTHER_LABEL = "Other apps"

@Composable
private fun AppSwitch(row: PrivateScreens.AppRow, onChange: (Boolean) -> Unit) {
    val c = Valet.colors
    Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(row.name, style = ValetType.rowTitle, color = c.ink)
            row.detail?.let { Text(it, style = ValetType.caption, color = c.muted) }
            if (row.always) Text("Always blocked: a password manager", style = ValetType.caption, color = c.muted)
        }
        Switch(
            checked = row.blocked,
            onCheckedChange = if (row.always) null else onChange,
            enabled = !row.always,
            modifier = if (row.always) Modifier.semantics { stateDescription = "Always blocked" } else Modifier,
        )
    }
}

/** The apps on the home screen: package to name. */
private fun launcherApps(context: Context): Map<String, String> {
    val pm = context.packageManager
    val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
    return runCatching { pm.queryIntentActivities(launcher, 0) }.getOrDefault(emptyList())
        .associate { it.activityInfo.packageName to it.loadLabel(pm).toString() }
}

/** The home screen apps themselves: never blocked, so not listed. */
private fun homeApps(context: Context): Set<String> {
    val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
    return runCatching { context.packageManager.queryIntentActivities(home, 0) }.getOrDefault(emptyList())
        .map { it.activityInfo.packageName }.toSet()
}
