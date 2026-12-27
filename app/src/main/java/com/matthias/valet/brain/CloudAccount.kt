// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.brain

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue

/**
 * Who this phone is to Saidia Cloud: signed in with Google, or not. Kept:
 * the relay's session token (encrypted, [KeyVault]), when it ends, the account id the relay counts
 * by, and the email, which only this phone's screens show. Google's own token is never kept.
 *
 * In its own prefs, not the brain's: anything saved there makes a fresh install look like an old
 * one ([BrainSettings.initialKind]).
 */
class CloudAccount(context: Context) {

    private val app = context.applicationContext
    private val prefs = app.getSharedPreferences("cloud_account", Context.MODE_PRIVATE)
    private val vault = KeyVault(prefs)

    enum class State {
        /** This build has no Google client ID or no relay: Saidia Cloud works as before sign-in. */
        NOT_IN_BUILD,
        SIGNED_OUT,
        SIGNED_IN,
        /** Was signed in, and the session no longer works: worth trying to sign in again quietly. */
        LAPSED,
    }

    val state: State get() = stateOf(IN_BUILD, session() != null, prefs.getLong(ENDS, 0L), System.currentTimeMillis(), prefs.contains(EMAIL))

    /** The email signed in with, for "Signed in as ...". Never sent anywhere. */
    val email: String? get() = prefs.getString(EMAIL, null)

    /** The relay's id for the account, which is the Tester ID once signed in; null when signed out. */
    val accountId: String? get() = prefs.getString(ACCOUNT, null)

    internal fun session(): String? = vault.get(SESSION)

    internal fun signedIn(s: Session, account: String, email: String) = synchronized(LOCK) {
        vault.put(SESSION, s.token)
        prefs.edit().putLong(ENDS, s.endsMs).putString(ACCOUNT, account).putString(EMAIL, email).apply()
        identityChanged()
    }

    /** Forgets the session on this phone. The next request can't be made until the person signs in again. */
    fun signOut() = synchronized(LOCK) {
        prefs.edit().clear().apply()
        identityChanged()
    }

    /** The relay renewed the session a request was sent with. Dropped if the person has signed out or changed account since. */
    internal fun renewed(sentWith: String, s: Session) = synchronized(LOCK) {
        if (session() != sentWith) return@synchronized
        vault.put(SESSION, s.token)
        prefs.edit().putLong(ENDS, s.endsMs).apply()
    }

    /** The relay said this session no longer works; the email stays, so the state is [State.LAPSED]. */
    internal fun refused(sentWith: String) = synchronized(LOCK) {
        if (session() != sentWith) return@synchronized
        vault.put(SESSION, null)
        prefs.edit().remove(ENDS).apply()
        changes++
    }

    // The daily limit, the count left and the tester answer were the old identity's.
    private fun identityChanged() {
        BrainSettings(app).forgetAllowance()
        com.matthias.valet.data.RunSend.forgetTester(app)
        changes++
    }

    /** What a request to the relay carries: this account's session, or null when there's none that works. */
    fun relaySession(): RelaySession? = if (state != State.SIGNED_IN) null else object : RelaySession {
        override fun token() = session()
        override fun renewed(sentWith: String, session: Session) = this@CloudAccount.renewed(sentWith, session)
        override fun refused(sentWith: String) = this@CloudAccount.refused(sentWith)
    }

    /** A session token from the relay, and when it ends. */
    data class Session(val token: String, val endsMs: Long)

    /** The signed-in side of a request: the token now (it can be renewed mid-task), and what the relay said about it. */
    interface RelaySession {
        fun token(): String?
        fun renewed(sentWith: String, session: Session)
        fun refused(sentWith: String)
    }

    companion object {
        private const val SESSION = "session"
        private const val ENDS = "ends"
        private const val ACCOUNT = "account"
        private const val EMAIL = "email"
        private val LOCK = Any()

        /** Goes up when someone signs in or out, or a session lapses, so screens that read the state draw again. */
        var changes by mutableIntStateOf(0)
            private set

        /** Whether this build has sign-in: a relay, and the web client ID it checks tokens for. */
        val IN_BUILD: Boolean
            get() = com.matthias.valet.BuildConfig.VALET_RELAY_URL.isNotBlank() && com.matthias.valet.BuildConfig.VALET_GOOGLE_CLIENT_ID.isNotBlank()

        fun stateOf(inBuild: Boolean, hasSession: Boolean, endsMs: Long, nowMs: Long, wasSignedIn: Boolean): State = when {
            !inBuild -> State.NOT_IN_BUILD
            hasSession && nowMs < endsMs -> State.SIGNED_IN
            // Also a phone restored from a backup: the email came along, but its session can't be decrypted here.
            wasSignedIn -> State.LAPSED
            else -> State.SIGNED_OUT
        }

        /** Why Saidia Cloud can't be used in this state, or null when it can. */
        fun problem(state: State): String? = when (state) {
            State.NOT_IN_BUILD, State.SIGNED_IN -> null
            State.SIGNED_OUT -> SignInWords.NEEDED
            State.LAPSED -> SignInWords.LAPSED
        }

        const val RENEWED_HEADER = "X-Saidia-Session"
        const val RENEWED_ENDS_HEADER = "X-Saidia-Session-Ends"

        /** The relay's renewal on a reply, or null: [ends] is in seconds since 1970. */
        fun renewal(token: String?, ends: String?): Session? {
            val seconds = ends?.trim()?.toLongOrNull()?.takeIf { it > 0 } ?: return null
            return token?.trim()?.takeIf { it.isNotEmpty() }?.let { Session(it, seconds * 1000) }
        }

        /** Whether an error reply says the session no longer works. */
        fun isRefusal(code: Int, body: String?): Boolean = code == 401 &&
            runCatching { org.json.JSONObject(body.orEmpty()).getJSONObject("error").getString("status") }.getOrNull() == "VALET_SIGN_IN"

        /** The headers that say who is asking. Signed in, never the install token too: it would tie the two together. */
        fun headers(session: String?, installToken: String): Map<String, String> =
            if (session != null) mapOf("Authorization" to "Bearer $session") else mapOf("X-Valet-Install" to installToken)
    }
}

/** Saidia Cloud before signing in, or after a session lapsed. Ends as "sign_in_needed"; nothing on screen was read by the cloud. */
class SignInNeeded(message: String) : BrainOffline(message)

/**
 * Every line sign-in shows. DRAFT, except the three marked PRIVACY, which are agreed.
 */
object SignInWords {
    const val TITLE = "Sign in for Saidia Cloud"
    /** PRIVACY. Agreed wording: don't change it without asking the maintainers. */
    const val WHY = "Your free requests each day belong to your Google account, so they move with you to a new phone."
    /** PRIVACY. Agreed wording: don't change it without asking the maintainers. */
    const val PRIVACY = "Google tells Saidia's server who you are once. The server keeps a code made from your Google account " +
        "to count your requests, never your name or email. Your email stays on this phone, so you can see which account you used."
    /** PRIVACY. Agreed wording: don't change it without asking the maintainers. */
    const val NOTHING_YET = "Nothing on your screen is sent by signing in. You'll see what's sent next, before you agree."
    const val BUTTON = "Continue with Google"
    const val WORKING = "Signing in…"
    const val TRY_AGAIN = "Try again"
    const val PHONE_INSTEAD = "Use on this phone instead"

    const val NEEDED = "Saidia Cloud needs you to sign in with Google"
    const val LAPSED = "Your Saidia Cloud sign-in has ended. Sign in with Google again"
    const val NO_GOOGLE = "Saidia Cloud needs a Google account, and this phone doesn't have Google's sign-in. You can use Saidia on this phone only."
    const val NO_GOOGLE_NO_PHONE = "Saidia Cloud needs a Google account, and this phone doesn't have Google's sign-in."
    const val OFFLINE = "Can't reach Saidia Cloud. Check Wi-Fi or mobile data, then try again."
    const val FAILED = "Signing in didn't work. Try again in a moment."

    fun signedInAs(email: String) = "Signed in as $email"
    const val SIGN_OUT = "Sign out"
    const val AFTER_SIGN_OUT = "Saidia Cloud stops until you sign in again."
    const val BUSY = "You can sign out when the task has finished."
    const val HOME_ROW = "Sign in to use Saidia Cloud"
    const val SPOKEN = "Saidia Cloud needs you to sign in. Open Saidia to do it"
    const val RUN_LIST = "Saidia Cloud needed you to sign in"
}
