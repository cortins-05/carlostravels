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
import com.google.android.gms.auth.api.identity.RevokeAccessRequest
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
class GoogleAuth(private val context: Context) : TokenProvider {
    private val client get() = Identity.getAuthorizationClient(context)
    private val scopes = listOf(Scope(DRIVE_FILE))

    private suspend fun authorize(): AuthorizationResult =
        client.authorize(AuthorizationRequest.builder().setRequestedScopes(scopes).build()).await()

    override suspend fun token(): String {
        val result = authorize()
        if (result.hasResolution()) throw SyncException(Problem.SIGN_IN_NEEDED)
        return result.accessToken ?: throw SyncException(Problem.SIGN_IN_NEEDED)
    }

    override suspend fun invalidate(token: String) {
        client.clearToken(ClearTokenRequest.builder().setToken(token).build()).await()
    }

    /** Null when access is already granted; else the screen of Google that has to be shown. */
    suspend fun consent(): PendingIntent? = authorize().let { if (it.hasResolution()) it.pendingIntent else null }

    /** Reads the answer of Google's screen; throws when access was not granted. */
    fun consented(data: Intent?) {
        try {
            if (client.getAuthorizationResultFromIntent(data).accessToken == null) {
                throw SyncException(Problem.SIGN_IN_NEEDED)
            }
        } catch (e: ApiException) {
            throw problemOf(e)
        }
    }

    /** Withdraws the permission, so that the next time another account can be chosen. */
    suspend fun forget(email: String) {
        client.revokeAccess(
            RevokeAccessRequest.builder().setAccount(Account(email, "com.google")).setScopes(scopes).build(),
        ).await()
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
        const val DRIVE_FILE = "https://www.googleapis.com/auth/drive.file"
    }
}
