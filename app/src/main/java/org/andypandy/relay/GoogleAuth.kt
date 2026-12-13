package org.andypandy.relay

import android.accounts.Account
import android.content.Context
import com.google.android.gms.auth.api.identity.AuthorizationClient
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.AuthorizationResult
import com.google.android.gms.auth.api.identity.ClearTokenRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.auth.api.identity.RevokeAccessRequest
import com.google.android.gms.common.ConnectionResult
import com.google.android.gms.common.GoogleApiAvailability
import com.google.android.gms.common.api.Scope
import com.google.android.gms.tasks.Task
import com.google.android.gms.tasks.Tasks
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/**
 * Google Identity Services' AuthorizationClient for `gmail.send` + `userinfo.email`. We store no
 * token and no secret: every send asks [authorize] again, which answers without UI once granted.
 */
object GoogleAuth {
    private const val ACCOUNT_TYPE = "com.google"
    private val SCOPES = listOf(GMAIL_SEND_SCOPE, USERINFO_EMAIL_SCOPE).map { Scope(it) }

    fun available(context: Context): Boolean {
        val status = GoogleApiAvailability.getInstance().isGooglePlayServicesAvailable(context)
        return status == ConnectionResult.SUCCESS
    }

    fun client(context: Context): AuthorizationClient = Identity.getAuthorizationClient(context)

    fun request(account: String? = null): AuthorizationRequest {
        val builder = AuthorizationRequest.builder().setRequestedScopes(SCOPES)
        if (account != null) {
            builder.setAccount(Account(account, ACCOUNT_TYPE))
        }
        return builder.build()
    }

    /** Blocking wait for a Play services task; never call on the main thread. */
    fun <T> await(task: Task<T>): T = Tasks.await(task, 30, TimeUnit.SECONDS)

    /** After consent: the account address from userinfo. Blocking; throws [SendFailure]. */
    fun accountEmail(result: AuthorizationResult): String {
        val token = result.accessToken
        if (token == null || GMAIL_SEND_SCOPE !in result.grantedScopes) {
            throw SendFailure("Allow Relay to send email to continue.", permanent = true)
        }
        val response = Https.call(userInfoRequest(token))
        return parseUserEmail(response.body)
            ?: throw SendFailure("Could not read your Google address. Try again.", permanent = true)
    }

    /** Best effort: asks Google to drop Relay's access for [account]. Blocking. */
    fun revoke(context: Context, account: String) {
        val request = RevokeAccessRequest.builder()
            .setAccount(Account(account, ACCOUNT_TYPE))
            .setScopes(SCOPES)
            .build()
        await(client(context).revokeAccess(request))
    }

    /** Tokens for background sends from [account]. */
    class Tokens(private val context: Context, private val account: String) : GoogleTokens {
        override fun token(): String {
            val result = try {
                await(client(context).authorize(request(account)))
            } catch (e: ExecutionException) {
                throw SendFailure("Google sign-in failed", permanent = false)
            } catch (e: TimeoutException) {
                throw SendFailure("Timed out", permanent = false)
            }
            if (result.hasResolution()) {
                throw SendFailure(SIGN_IN_AGAIN, permanent = true)
            }
            return result.accessToken ?: throw SendFailure(SIGN_IN_AGAIN, permanent = true)
        }

        override fun clear(token: String) {
            await(client(context).clearToken(ClearTokenRequest.builder().setToken(token).build()))
        }
    }
}
