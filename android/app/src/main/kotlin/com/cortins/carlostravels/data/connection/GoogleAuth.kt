package com.cortins.carlostravels.data.connection

import android.accounts.Account
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import com.cortins.carlostravels.data.sync.Problem
import com.cortins.carlostravels.data.sync.SyncException
import com.cortins.carlostravels.data.sync.TokenProvider
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.AuthorizationResult
import com.google.android.gms.auth.api.identity.ClearTokenRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.common.api.CommonStatusCodes
import com.google.android.gms.common.api.Scope
import com.google.android.gms.tasks.Task
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine

/**
 * Access to the family's Google Drive through Google's AuthorizationClient. Google recognises the
 * app by its package name and signing certificate, registered in the family's own Cloud project:
 * there is no key or secret in the app. Only the drive.file permission is ever asked for.
 */
class GoogleAuth(private val context: Context) {
    private val client get() = Identity.getAuthorizationClient(context)
    private val scopes = listOf(Scope(DRIVE_FILE))

    /** What a sign-in gave: Google's screen to show, or the access already. */
    class SignIn(val screen: PendingIntent?, val tokens: TokenProvider?)

    /**
     * With an [account] the request is for that one and no other. Without one the person is asked
     * which to use, even if some account already agreed for another group.
     */
    private suspend fun authorize(account: String?): AuthorizationResult {
        val request = AuthorizationRequest.builder().setRequestedScopes(scopes)
        if (account != null) {
            request.setAccount(Account(account, ACCOUNT_TYPE))
        } else {
            request.setPrompt(AuthorizationRequest.Prompt.SELECT_ACCOUNT)
        }
        return client.authorize(request.build()).await()
    }

    /** The permission of one account. With none noted there is no asking: a person has to choose. */
    fun tokens(account: String?): TokenProvider = object : TokenProvider {
        override suspend fun token(): String {
            val result = authorize(account ?: throw SyncException(Problem.SIGN_IN_NEEDED))
            if (result.hasResolution()) throw SyncException(Problem.SIGN_IN_NEEDED)
            return result.accessToken ?: throw SyncException(Problem.SIGN_IN_NEEDED)
        }

        override suspend fun invalidate(token: String) {
            client.clearToken(ClearTokenRequest.builder().setToken(token).build()).await()
        }
    }

    suspend fun signIn(account: String?): SignIn {
        val result = authorize(account)
        return if (result.hasResolution()) SignIn(result.pendingIntent, null) else SignIn(null, fixed(result.accessToken))
    }

    /** Reads the answer of Google's screen; throws when access was not granted. */
    fun consented(data: Intent?): TokenProvider {
        try {
            return fixed(client.getAuthorizationResultFromIntent(data).accessToken)
        } catch (e: ApiException) {
            throw problemOf(e)
        }
    }

    /** The access just granted, to find out whose it is. */
    private fun fixed(token: String?): TokenProvider {
        val granted = token ?: throw SyncException(Problem.SIGN_IN_NEEDED)
        return object : TokenProvider {
            override suspend fun token() = granted

            override suspend fun invalidate(token: String) {
                client.clearToken(ClearTokenRequest.builder().setToken(token).build()).await()
            }
        }
    }

    private fun problemOf(e: Exception): SyncException {
        val problem = when ((e as? ApiException)?.statusCode) {
            CommonStatusCodes.NETWORK_ERROR, CommonStatusCodes.TIMEOUT -> Problem.UNREACHABLE
            // Package name or SHA-1 not registered in any project, or registered wrongly.
            CommonStatusCodes.DEVELOPER_ERROR -> Problem.GOOGLE_SETUP
            CommonStatusCodes.CANCELED, CommonStatusCodes.SIGN_IN_REQUIRED, CommonStatusCodes.INVALID_ACCOUNT ->
                Problem.SIGN_IN_NEEDED
            else -> Problem.GOOGLE_UNAVAILABLE
        }
        return SyncException(problem, e)
    }

    private suspend fun <T> Task<T>.await(): T = suspendCancellableCoroutine { continuation ->
        addOnSuccessListener { continuation.resume(it) }
        addOnFailureListener { continuation.resumeWithException(problemOf(it)) }
        addOnCanceledListener { continuation.cancel() }
    }

    private companion object {
        const val ACCOUNT_TYPE = "com.google"
        const val DRIVE_FILE = "https://www.googleapis.com/auth/drive.file"
    }
}
