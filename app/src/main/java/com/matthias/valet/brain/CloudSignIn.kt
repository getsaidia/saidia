// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.brain

import android.app.Activity
import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * Google's part of signing in, kept behind this one interface so a build without Google's
 * libraries (F-Droid) only needs another [provider]: googleid isn't open source. The only class
 * that touches them is [GoogleSignInPlay].
 */
interface GoogleSignIn {
    sealed interface Result {
        /** [idToken] goes to the relay once and is dropped; [email] is for this phone's screens. */
        class Token(val idToken: String, val email: String) : Result
        data object Cancelled : Result
        /** No Google Play services here, or too old to sign in with. */
        data object NoGoogle : Result
        data object Failed : Result
    }

    /** [quiet]: only an account that already signed in to Saidia here, chosen for the person where Google allows it. */
    suspend fun token(activity: Activity, clientId: String, quiet: Boolean): Result

    /** After Sign out, so the next quiet try doesn't sign the person straight back in. */
    suspend fun forget(context: Context)

    companion object {
        @Volatile var provider: GoogleSignIn = GoogleSignInPlay
    }
}

/** Signing in to Saidia Cloud: Google's token, exchanged at once for the relay's session ([CloudAccount]). */
object CloudSignIn {

    sealed interface Outcome {
        data object SignedIn : Outcome
        /** The person closed Google's sheet: nothing to say. */
        data object Cancelled : Outcome
        data object NoGoogle : Outcome
        data class Failed(val line: String) : Outcome
    }

    suspend fun signIn(activity: Activity, quiet: Boolean = false): Outcome {
        val clientId = com.matthias.valet.BuildConfig.VALET_GOOGLE_CLIENT_ID
        return when (val r = GoogleSignIn.provider.token(activity, clientId, quiet)) {
            GoogleSignIn.Result.Cancelled -> Outcome.Cancelled
            GoogleSignIn.Result.NoGoogle -> Outcome.NoGoogle
            GoogleSignIn.Result.Failed -> Outcome.Failed(SignInWords.FAILED)
            is GoogleSignIn.Result.Token -> withContext(Dispatchers.IO) {
                exchange(BrainSettings(activity).relayUrl, r.idToken) { session, account ->
                    CloudAccount(activity).signedIn(session, account, r.email)
                }
            }
        }
    }

    suspend fun signOut(context: Context) {
        CloudAccount(context).signOut()
        runCatching { GoogleSignIn.provider.forget(context) }
    }

    /** POST /v1/session, blocking. [keep] gets the session; the Google token goes nowhere else. */
    internal fun exchange(relayUrl: String, idToken: String, keep: (CloudAccount.Session, String) -> Unit): Outcome = try {
        val r = Http.postJson("${relayUrl.trimEnd('/')}/v1/session", JSONObject().put("id_token", idToken), timeoutMs = 15_000)
        val session = CloudAccount.renewal(r.optString("session"), r.optString("expires"))
        val account = r.optString("account")
        if (session == null || !Regex("[0-9a-f]{16}").matches(account)) Outcome.Failed(SignInWords.FAILED)
        else { keep(session, account); Outcome.SignedIn }
    } catch (e: HttpFailed) {
        // The relay writes its refusals for the person; anything else gets our own line.
        val error = runCatching { JSONObject(e.body).getJSONObject("error") }.getOrNull()
        val line = error?.optString("message")?.takeIf { it.isNotBlank() && error.optString("status").startsWith("VALET_") }
        Outcome.Failed(line ?: SignInWords.FAILED)
    } catch (e: Unreachable) {
        Outcome.Failed(SignInWords.OFFLINE)
    } catch (e: BrainOffline) {
        Outcome.Failed(SignInWords.FAILED)
    }
}
