// SPDX-License-Identifier: AGPL-3.0-or-later
package com.matthias.valet.brain

import android.app.Activity
import android.content.Context
import android.util.Log
import androidx.credentials.ClearCredentialStateRequest
import androidx.credentials.CredentialManager
import androidx.credentials.CredentialOption
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialException
import androidx.credentials.exceptions.GetCredentialProviderConfigurationException
import androidx.credentials.exceptions.GetCredentialUnsupportedException
import com.google.android.libraries.identity.googleid.GetGoogleIdOption
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.android.libraries.identity.googleid.GoogleIdTokenParsingException

/**
 * "Sign in with Google" through Android's Credential Manager. The only file that uses Google's
 * libraries ([GoogleSignIn]): androidx.credentials is Apache-2.0, googleid is under the Android
 * SDK licence.
 */
object GoogleSignInPlay : GoogleSignIn {

    override suspend fun token(activity: Activity, clientId: String, quiet: Boolean): GoogleSignIn.Result {
        val option: CredentialOption =
            // One account that already uses Saidia is taken by itself; Google may show its sheet for a moment.
            if (quiet) GetGoogleIdOption.Builder().setServerClientId(clientId).setFilterByAuthorizedAccounts(true).setAutoSelectEnabled(true).build()
            // The button: every account on the phone, or adding one.
            else GetSignInWithGoogleOption.Builder(clientId).build()
        return try {
            val credential = CredentialManager.create(activity)
                .getCredential(activity, GetCredentialRequest.Builder().addCredentialOption(option).build()).credential
            if (credential is CustomCredential && credential.type == GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
                val google = GoogleIdTokenCredential.createFrom(credential.data)
                GoogleSignIn.Result.Token(google.idToken, google.id)
            } else {
                com.matthias.valet.Logs.warn(TAG, "Google sign-in failed: not a Google ID token")
                GoogleSignIn.Result.Failed
            }
        } catch (e: GetCredentialCancellationException) {
            // Also what Google often reports for a wrong client ID or an unregistered SHA-1, so a build
            // that is set up wrong looks like a person closing the sheet. This line is the only trace.
            com.matthias.valet.Logs.status(TAG, "Google sign-in cancelled, by the person or by Google (check the client ID and SHA-1): ${e.type}")
            GoogleSignIn.Result.Cancelled
        } catch (e: GetCredentialProviderConfigurationException) {
            com.matthias.valet.Logs.warn(TAG, "No Google sign-in on this phone: ${e.type}")
            GoogleSignIn.Result.NoGoogle
        } catch (e: GetCredentialUnsupportedException) {
            com.matthias.valet.Logs.warn(TAG, "No Google sign-in on this phone: ${e.type}")
            GoogleSignIn.Result.NoGoogle
        } catch (e: GetCredentialException) {
            com.matthias.valet.Logs.warn(TAG, "Google sign-in failed: ${e.type}") // the kind only: a message could name the account
            GoogleSignIn.Result.Failed
        } catch (e: GoogleIdTokenParsingException) {
            com.matthias.valet.Logs.warn(TAG, "Google sign-in failed: its answer could not be read")
            GoogleSignIn.Result.Failed
        }
    }

    override suspend fun forget(context: Context) {
        CredentialManager.create(context).clearCredentialState(ClearCredentialStateRequest())
    }

    private const val TAG = "SaidiaSignIn"
}
