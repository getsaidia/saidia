// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.ui.screens

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.matthias.valet.brain.CloudAccount
import com.matthias.valet.brain.CloudSignIn
import com.matthias.valet.brain.SignInWords
import com.matthias.valet.brain.Tasks
import com.matthias.valet.ui.ChipButton
import com.matthias.valet.ui.ValetCard
import com.matthias.valet.ui.theme.Valet
import com.matthias.valet.ui.theme.ValetType
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** One try at signing in, as a screen shows it: the first run's step and Settings use the same one. */
internal class SignInTry(private val context: Context, private val scope: CoroutineScope) {
    var working by mutableStateOf(false)
        private set
    /** Google's sign-in isn't on this phone: trying again won't help. */
    var noGoogle by mutableStateOf(false)
        private set
    /** Why the last try didn't work, or null. Closing Google's sheet isn't a failure. */
    var problem by mutableStateOf<String?>(null)
        private set

    fun start(onSignedIn: () -> Unit = {}) {
        val activity = context.activity() ?: return
        if (working) return
        working = true; problem = null
        scope.launch {
            try {
                when (val r = CloudSignIn.signIn(activity)) {
                    CloudSignIn.Outcome.SignedIn -> onSignedIn()
                    CloudSignIn.Outcome.Cancelled -> {}
                    CloudSignIn.Outcome.NoGoogle -> noGoogle = true
                    is CloudSignIn.Outcome.Failed -> problem = r.line
                }
            } finally {
                working = false
            }
        }
    }
}

@Composable
internal fun rememberSignInTry(): SignInTry {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    return remember { SignInTry(context, scope) }
}

private tailrec fun Context.activity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.activity()
    else -> null
}

/** Settings › Brain, under Saidia Cloud: who is signed in, with Sign out; or the button to sign in. Draft wording ([SignInWords]). */
@Composable
internal fun CloudAccountCard() {
    val c = Valet.colors
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val account = remember { CloudAccount(context) }
    val state = remember(CloudAccount.changes) { account.state }
    val signIn = rememberSignInTry()
    ValetCard {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (state == CloudAccount.State.SIGNED_IN) {
                Text(SignInWords.signedInAs(account.email.orEmpty()), style = ValetType.rowStrong, color = c.ink)
                // Never mid-task: the run's next step would have nobody to ask as.
                Text(if (Tasks.running) SignInWords.BUSY else SignInWords.AFTER_SIGN_OUT, style = ValetType.small, color = c.muted)
                if (!Tasks.running) ChipButton(SignInWords.SIGN_OUT, onClick = { scope.launch { CloudSignIn.signOut(context) } })
            } else {
                Text((CloudAccount.problem(state) ?: return@Column) + ".", style = ValetType.rowStrong, color = c.ink)
                Text(SignInWords.PRIVACY, style = ValetType.small, color = c.muted)
                if (signIn.noGoogle) Text(SignInWords.NO_GOOGLE, style = ValetType.small, color = c.ink)
                else ChipButton(if (signIn.working) SignInWords.WORKING else SignInWords.BUTTON, onClick = { signIn.start() })
                signIn.problem?.let { Text(it, style = ValetType.small, color = c.ink) }
            }
        }
    }
}
