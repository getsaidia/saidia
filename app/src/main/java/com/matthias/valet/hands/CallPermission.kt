// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.hands

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Handler
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.matthias.valet.ui.ValetCard
import com.matthias.valet.ui.ValetMark
import com.matthias.valet.ui.theme.Valet
import com.matthias.valet.ui.theme.ValetTheme
import com.matthias.valet.ui.theme.ValetType

/**
 * Asks for the Phone permission in the middle of a task, right after the person's Allow on a
 * call's card, so the first call rings instead of stopping at the dialler. Android only asks
 * from an Activity, and the call runs in the accessibility service, so this starts a small
 * see-through [CallPermissionActivity] in a task of its own (the service may start activities
 * from the background). It shows one line why, above Android's own question, and finishes as
 * soon as there's an answer: the app underneath comes back, and the service places the call.
 *
 * Calls (CALL_PHONE) and reading which SIMs there are (READ_PHONE_STATE: to name the phone's
 * default SIM on the card, or to offer each SIM when the phone asks every time) are asked together:
 * they're one question in Android's "Phone" group.
 *
 * Any other permission a task needs is asked the same way, in place, with its own line
 * ([CONTACTS]): the person never has to go to Valet's settings.
 */
object CallPermission {

    val PERMISSIONS = arrayOf(Manifest.permission.CALL_PHONE, Manifest.permission.READ_PHONE_STATE)
    val CONTACTS = arrayOf(Manifest.permission.READ_CONTACTS)

    /** What the open ask is for: the first is the one that decides the answer. */
    var asking: Array<String> = PERMISSIONS
        private set

    /** Whether Android's question is up now, waiting on the person. */
    val waiting: Boolean get() = pending != null

    /** The person's answer: may Valet place calls now. */
    enum class Answer { Allowed, Refused, NoAnswer }

    private var pending: ((Answer) -> Unit)? = null
    /** The screen while it's up, to close it if the wait runs out first. */
    var screen: java.lang.ref.WeakReference<android.app.Activity>? = null
    private var timeout: Runnable? = null
    private var handler: Handler? = null

    /** Shows Android's question for [permissions] with [reason] above it; [onAnswer] runs once, on [handler]'s thread. */
    fun request(context: Context, reason: String, handler: Handler, permissions: Array<String> = PERMISSIONS, onAnswer: (Answer) -> Unit) {
        answer(Answer.NoAnswer) // an earlier ask still open: it's over
        asking = permissions
        pending = onAnswer
        this.handler = handler
        val t = Runnable { answer(Answer.NoAnswer) }
        timeout = t
        handler.postDelayed(t, WAIT_MS)
        try {
            context.startActivity(Intent(context, CallPermissionActivity::class.java)
                .putExtra(CallPermissionActivity.EXTRA_REASON, reason)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION or Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS))
        } catch (e: RuntimeException) {
            answer(Answer.NoAnswer)
        }
    }

    /** From the activity: the first answer counts. */
    fun answer(a: Answer) {
        val p = pending ?: return
        pending = null
        timeout?.let { handler?.removeCallbacks(it) }
        timeout = null
        screen?.get()?.takeIf { !it.isFinishing }?.finish()
        screen = null
        val h = handler
        if (h != null) h.post { p(a) } else p(a)
    }

    val open: Boolean get() = pending != null

    /**
     * The person was sent to Saidia's settings page ([PermissionBlock]): wait [SETTINGS_WAIT_MS]
     * from now for them to come back, instead of [WAIT_MS].
     */
    fun toSettings() {
        val h = handler ?: return
        timeout?.let { h.removeCallbacks(it) }
        val t = Runnable { answer(Answer.NoAnswer) }
        timeout = t
        h.postDelayed(t, SETTINGS_WAIT_MS)
    }

    /** Saidia's own record of a Deny, per permission: with Android's rationale it tells "blocked" ([PermissionBlock]). */
    fun deniedBefore(context: Context, permission: String) = prefs(context).getBoolean(permission, false)
    fun remember(context: Context, permission: String, denied: Boolean) {
        prefs(context).edit().apply { if (denied) putBoolean(permission, true) else remove(permission) }.apply()
    }
    private fun prefs(context: Context) = context.getSharedPreferences("permission_denials", Context.MODE_PRIVATE)

    /** Back from settings within this: carry on if it's on now. */
    const val SETTINGS_WAIT_MS = 180_000L

    /** How long Valet waits for an answer before it opens the dialler instead (the task waits 120 s in all, the card up to 45). */
    const val WAIT_MS = 40_000L
}

/** The see-through screen behind Android's permission question ([CallPermission]). */
class CallPermissionActivity : ComponentActivity() {

    private val ask = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { results ->
        val key = CallPermission.asking.first()
        val allowed = results[key] == true || checkSelfPermission(key) == PackageManager.PERMISSION_GRANTED
        if (allowed) {
            CallPermission.remember(this, key, denied = false)
            return@registerForActivityResult CallPermission.answer(CallPermission.Answer.Allowed) // closes this screen
        }
        val blocked = PermissionBlock.blocked(granted = false, rationale = shouldShowRequestPermissionRationale(key),
            deniedBefore = CallPermission.deniedBefore(this, key), boxShown = boxShown)
        CallPermission.remember(this, key, denied = true)
        if (!blocked) return@registerForActivityResult CallPermission.answer(CallPermission.Answer.Refused)
        // Android won't ask again: the card with Open settings / Cancel, said aloud in a spoken task.
        com.matthias.valet.Logs.status("Valet", "permission: Android won't ask again; offering Saidia's settings page")
        settingsCard.value = PermissionBlock.line(CallPermission.asking)
        offerByVoice(PermissionBlock.line(CallPermission.asking))
    }

    /** Android's box took the screen from this one (focus lost while asking): it was shown. */
    private var boxShown = false
    private var asked = false
    /** The person went to Saidia's settings page: on coming back, carry on if it's on. */
    private var inSettings = false
    private val settingsCard = androidx.compose.runtime.mutableStateOf<String?>(null)

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus && asked && settingsCard.value == null) boxShown = true
    }

    override fun onResume() {
        super.onResume()
        if (!inSettings) return
        inSettings = false
        val key = CallPermission.asking.first()
        val on = checkSelfPermission(key) == PackageManager.PERMISSION_GRANTED
        if (on) CallPermission.remember(this, key, denied = false)
        // Never touched for them: the person turned it on, or the task ends plainly.
        CallPermission.answer(if (on) CallPermission.Answer.Allowed else CallPermission.Answer.Refused)
    }

    private fun openSettings() {
        settingsCard.value = null
        inSettings = true
        CallPermission.toSettings()
        if (listening) com.matthias.valet.voice.VoiceTurns.cancel()
        try {
            startActivity(Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                android.net.Uri.fromParts("package", packageName, null)))
        } catch (e: RuntimeException) {
            inSettings = false
            CallPermission.answer(CallPermission.Answer.Refused)
        }
    }

    private fun cancel() {
        if (listening) com.matthias.valet.voice.VoiceTurns.cancel()
        CallPermission.answer(CallPermission.Answer.Refused)
    }

    /** In a spoken task: the line, then one listen for "open settings" or "cancel". The buttons work either way. */
    private fun offerByVoice(line: String) {
        val app = applicationContext
        if (!com.matthias.valet.voice.VoiceApproval.shouldAsk(com.matthias.valet.voice.VoiceTurns.spokenTask,
                com.matthias.valet.voice.Voice.quiet(app), com.matthias.valet.voice.Voice.talkBackOn(app))) return
        sayAndListen(line, line, tries = 0)
    }

    /**
     * Says [say], then one listen for "open settings" or "cancel". Nothing heard or unclear: once
     * more with "Sorry, I didn't catch that." and the line;
     * after the second miss the mic stays off and the buttons stay up. Silent: no listen.
     */
    private fun sayAndListen(say: String, line: String, tries: Int) {
        val app = applicationContext
        val main = android.os.Handler(mainLooper)
        com.matthias.valet.voice.Voice.sayThen(app, say) {
            main.post {
                if (settingsCard.value == null || !com.matthias.valet.voice.VoiceTurns.micReady(app, valetInFront = true)) return@post
                listening = true
                com.matthias.valet.voice.VoiceTurns.listen(app, com.matthias.valet.voice.Conversation.FOLLOW_UP_MS) { heard ->
                    main.post {
                        listening = false
                        if (settingsCard.value == null) return@post
                        when (PermissionBlock.spoken(heard?.text)) {
                            true -> openSettings()
                            false -> cancel()
                            null -> if (tries + 1 < MAX_LISTENS) sayAndListen("${com.matthias.valet.voice.AskAloud.AGAIN} $line", line, tries + 1)
                        }
                    }
                }
            }
        }
    }

    /** This screen's own listen is open: only that one is closed when it goes. */
    private var listening = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Nothing waiting (the wait ran out, or Android restarted this screen later): nothing to ask.
        if (!CallPermission.open) { finish(); return }
        CallPermission.screen = java.lang.ref.WeakReference(this)
        val reason = intent.getStringExtra(EXTRA_REASON).orEmpty()
        setContent {
            ValetTheme {
                val c = Valet.colors
                val blocked = settingsCard.value
                Column(Modifier.fillMaxWidth().statusBarsPadding().padding(12.dp)) {
                    ValetCard {
                        Column(Modifier.padding(16.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Start) {
                                ValetMark(32.dp)
                                Spacer(Modifier.width(12.dp))
                                Text(blocked ?: reason, style = ValetType.rowStrong, color = c.ink)
                            }
                            if (blocked != null) {
                                Spacer(Modifier.height(12.dp))
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    com.matthias.valet.ui.ChipButton(PermissionBlock.CANCEL, onClick = { cancel() })
                                    com.matthias.valet.ui.ChipButton(PermissionBlock.OPEN, onClick = { openSettings() }, selected = true)
                                }
                            }
                        }
                    }
                }
            }
        }
        // A spoken task hears the reason too, before Android's question.
        if (savedInstanceState == null) com.matthias.valet.voice.PermissionByVoice.say(this, reason)
        if (savedInstanceState == null) { asked = true; ask.launch(CallPermission.asking) }
    }

    override fun onDestroy() {
        if (isFinishing && listening) com.matthias.valet.voice.VoiceTurns.cancel()
        // Gone without an answer (Back, or another app came in front): the call goes to the dialler.
        if (isFinishing) CallPermission.answer(CallPermission.Answer.NoAnswer)
        super.onDestroy()
    }

    companion object {
        const val EXTRA_REASON = "reason"
        /** Listens for "open settings" or "cancel": the first, and one more after a miss. */
        const val MAX_LISTENS = 2
    }
}
