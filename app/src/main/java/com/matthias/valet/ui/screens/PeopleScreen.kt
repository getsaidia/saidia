// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.ui.screens

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.ContactsContract.CommonDataKinds.Phone
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import com.matthias.valet.R
import com.matthias.valet.people.Contact
import com.matthias.valet.people.ContactLinks
import com.matthias.valet.hands.CallPermission
import com.matthias.valet.people.PhonePeople
import com.matthias.valet.people.PhoneSims
import com.matthias.valet.people.Relations
import com.matthias.valet.ui.ChipButton
import com.matthias.valet.ui.RowDivider
import com.matthias.valet.ui.SafetyNote
import com.matthias.valet.ui.SectionLabel
import com.matthias.valet.ui.ValetCard
import com.matthias.valet.ui.theme.Valet
import com.matthias.valet.ui.theme.ValetType

/**
 * Who "my mother" is (PRD "Who my mother is"): the links Valet keeps between what you say and
 * your contacts, to see, change and delete. Picking a contact here uses the phone's own
 * contact picker, which needs no permission: Valet only gets the one contact you pick. Finding
 * a name you say ("Mummy") needs Contacts, and so does a WhatsApp call; making a phone call
 * straight away needs Phone calls (also asked for after the first Allow on a call's card). "Tidy my messages" is in Settings > People and messages.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PeopleScreen(onBack: () -> Unit) {
    val c = Valet.colors
    val context = LocalContext.current
    val people = remember { PhonePeople(context) }
    var links by remember { mutableStateOf(people.links.all()) }
    var choosing by remember { mutableStateOf<String?>(null) } // the relation a contact is being picked for
    var message by remember { mutableStateOf<String?>(null) }
    fun granted(p: String) = context.checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED
    var contactsOn by remember { mutableStateOf(granted(Manifest.permission.READ_CONTACTS)) }
    var callsOn by remember { mutableStateOf(granted(Manifest.permission.CALL_PHONE)) }

    val askContacts = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { contactsOn = it }
    val sims = remember { PhoneSims(context) }
    // With which SIMs there are (READ_PHONE_STATE): one question in Android's Phone group.
    val askCalls = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { results ->
        callsOn = results[Manifest.permission.CALL_PHONE] == true
        if (callsOn) sims.refusedCalls = false
    }
    // The phone's picker grants Valet the one row picked, so this works without Contacts.
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val relation = choosing
        choosing = null
        val uri = result.data?.data
        if (result.resultCode != Activity.RESULT_OK || uri == null || relation == null) return@rememberLauncherForActivityResult
        val picked = context.contentResolver.query(uri, arrayOf(Phone.DISPLAY_NAME, Phone.NUMBER, Phone.TYPE, Phone.LABEL), null, null, null)?.use { cur ->
            if (!cur.moveToFirst()) null
            else Contact(cur.getString(0).orEmpty(), cur.getString(1).orEmpty(),
                Phone.getTypeLabel(context.resources, cur.getInt(2), cur.getString(3)).toString())
        }
        message = if (picked == null) "Couldn\u2019t read that contact." else try {
            people.links.set(relation, picked)
            links = people.links.all()
            "Your $relation is now ${picked.describe()}."
        } catch (e: IllegalArgumentException) {
            "Not saved: ${e.message}."
        }
    }
    fun choose(relation: String) {
        choosing = relation
        pick.launch(Intent(Intent.ACTION_PICK, Phone.CONTENT_URI))
    }

    Column(
        Modifier.fillMaxSize().background(c.background).verticalScroll(rememberScrollState())
            .padding(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.clickable(onClick = onBack).padding(vertical = 4.dp)) {
            Icon(painterResource(R.drawable.ic_chevron_right), "Back", tint = c.ink, modifier = Modifier.size(20.dp).rotate(180f))
            Text("People", style = ValetType.title, color = c.ink, modifier = Modifier.padding(start = 6.dp))
        }
        Text("Who you mean when you say \u201cmy mother\u201d or \u201cdad\u201d. The first time, Saidia asks and saves it here.",
            style = ValetType.body, color = c.muted)

        SectionLabel("Saved")
        ValetCard {
            if (links.isEmpty()) {
                Text("No one yet. Say \u201ccall my mother\u201d, or add someone below.", style = ValetType.small, color = c.muted,
                    modifier = Modifier.padding(14.dp))
            }
            links.forEachIndexed { i, link ->
                if (i > 0) RowDivider()
                LinkRow(link, onChange = { choose(link.relation) }, onDelete = {
                    people.links.delete(link.relation)
                    links = people.links.all()
                    message = "Forgot your ${link.relation}. Saidia will ask next time."
                })
            }
        }
        message?.let { Text(it, style = ValetType.small, color = c.accentInk) }

        SectionLabel("Add someone")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            for (r in Relations.KEYS.filter { k -> links.none { it.relation == k } }.take(10)) {
                ChipButton("My $r", onClick = { choose(r) })
            }
        }

        // "Tidy my messages" is in Settings > People and messages now.

        SectionLabel("Permissions")
        ValetCard {
            PermissionLine("Contacts", "Finds the name you say, like \u201cMummy\u201d, and WhatsApp calls. Read on the phone only.", contactsOn) {
                askContacts.launch(Manifest.permission.READ_CONTACTS)
            }
            RowDivider()
            PermissionLine("Phone calls", "Rings after you say yes, from your phone\u2019s calling SIM. " +
                "Without it, the dialler opens and you tap Call.", callsOn) {
                askCalls.launch(CallPermission.PERMISSIONS)
            }
        }
        SafetyNote("These links stay on this phone. Saidia always shows who, where and the exact message, and waits for your yes before it calls or sends.")
    }
}

@Composable
private fun LinkRow(link: ContactLinks.Link, onChange: () -> Unit, onDelete: () -> Unit) {
    val c = Valet.colors
    Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 11.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text("My ${link.relation}", style = ValetType.caption, color = c.muted)
            Text(link.name, style = ValetType.rowTitle, color = c.ink)
            Text(listOfNotNull(link.label, link.number).joinToString(" \u00b7 "), style = ValetType.caption, color = c.muted)
        }
        Text("Change", style = ValetType.chip, color = c.accentInk, modifier = Modifier.clickable(onClick = onChange).padding(6.dp))
        Icon(painterResource(R.drawable.ic_delete), "Delete", tint = c.muted,
            modifier = Modifier.size(32.dp).clickable(onClick = onDelete).padding(6.dp))
    }
}

@Composable
private fun PermissionLine(title: String, subtitle: String, on: Boolean, onAllow: () -> Unit) {
    val c = Valet.colors
    Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 11.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(title, style = ValetType.rowTitle, color = c.ink)
            Text(subtitle, style = ValetType.caption, color = c.muted)
        }
        if (on) Text("On", style = ValetType.chip, color = c.accentInk)
        else ChipButton("Allow", onClick = onAllow)
    }
}
