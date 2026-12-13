package org.andypandy.relay

import android.app.Activity
import android.content.Context
import android.os.Build
import androidx.credentials.ClearCredentialStateRequest
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialException
import androidx.credentials.exceptions.NoCredentialException
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseAuthException
import com.google.firebase.auth.GoogleAuthProvider
import com.google.firebase.messaging.FirebaseMessaging
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeoutException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * `My devices` on this phone: Sign in with Google (Credential Manager), Firebase Auth, the FCM
 * token and the relay server's device API. Tokens are never stored or logged by Relay.
 *
 * FCM 26 deprecates getToken/deleteToken for installation-ID registration, but the HTTP v1
 * send and the web SDK still use registration tokens, so one server path serves both.
 */
@Suppress("DEPRECATION")
object DeviceAccount {
    private const val SIGN_IN_FAILED = "Google sign-in failed. Try again."

    val offered: Boolean
        get() = devicesOffered(BuildConfig.RELAY_API_BASE, BuildConfig.HAS_FIREBASE)

    val webLink: String get() = webAppLink(BuildConfig.RELAY_API_BASE)

    private fun api(): DevicesApi = DevicesApi(BuildConfig.RELAY_API_BASE, Https)

    private fun auth(): FirebaseAuth = FirebaseAuth.getInstance()

    /** `Continue with Google`: account picker, Firebase sign-in, then registers this phone. */
    suspend fun signIn(activity: Activity) {
        val clientId = activity.getString(R.string.default_web_client_id)
        val option = GetSignInWithGoogleOption.Builder(clientId).build()
        val request = GetCredentialRequest.Builder().addCredentialOption(option).build()
        val result = try {
            CredentialManager.create(activity).getCredential(activity, request)
        } catch (e: GetCredentialCancellationException) {
            throw SendFailure("Google sign-in was cancelled.", permanent = true)
        } catch (e: NoCredentialException) {
            throw SendFailure("Add a Google account to this phone first.", permanent = true)
        } catch (e: GetCredentialException) {
            throw SendFailure(SIGN_IN_FAILED, permanent = true)
        }
        val credential = result.credential
        val google = credential is CustomCredential &&
            credential.type == GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL
        if (!google) {
            throw SendFailure(SIGN_IN_FAILED, permanent = true)
        }
        val idToken = runCatching { GoogleIdTokenCredential.createFrom(credential.data).idToken }
            .getOrElse { throw SendFailure(SIGN_IN_FAILED, permanent = true) }
        withContext(Dispatchers.IO) {
            val firebase = GoogleAuthProvider.getCredential(idToken, null)
            try {
                GoogleAuth.await(auth().signInWithCredential(firebase))
            } catch (e: ExecutionException) {
                throw SendFailure(SIGN_IN_FAILED, permanent = true)
            }
        }
        register(activity, turnOn = true)
    }

    /** Registers (or refreshes) this phone, then saves the account and the device count. */
    suspend fun register(context: Context, turnOn: Boolean = false) {
        val user = auth().currentUser ?: throw SendFailure(DEVICES_SIGN_IN, permanent = true)
        val deviceId = SettingsStore.deviceId(context)
        val name = SettingsStore.get(context).devices.name.ifBlank { Build.MODEL ?: "Android" }
        val devices = withContext(Dispatchers.IO) {
            val messaging = FirebaseMessaging.getInstance()
            messaging.isAutoInitEnabled = true
            val fcm = GoogleAuth.await(messaging.token)
            api().register(idToken(), deviceId, name, fcm)
        }
        val account = user.email.orEmpty().ifEmpty { "Google account" }
        SettingsStore.setDevicesSignedIn(context, account, name, devices.size, turnOn)
    }

    suspend fun rename(context: Context, name: String) {
        SettingsStore.setDevicesName(context, name.trim().take(40))
        register(context)
    }

    suspend fun list(context: Context): List<DeviceInfo> {
        val devices = withContext(Dispatchers.IO) { api().list(idToken()) }
        SettingsStore.setDevicesCount(context, devices.size)
        return devices
    }

    suspend fun remove(context: Context, deviceId: String): List<DeviceInfo> {
        val devices = withContext(Dispatchers.IO) { api().remove(idToken(), deviceId) }
        SettingsStore.setDevicesCount(context, devices.size)
        return devices
    }

    /** Pushes one text to my other devices. Blocking; throws [SendFailure]. */
    fun push(body: PushBody) {
        api().push(idToken(), body)
    }

    /**
     * `Sign out`: unregisters this phone, drops its FCM token and signs out of Firebase and
     * Credential Manager. Each step is best effort; local settings are cleared regardless.
     */
    suspend fun signOut(context: Context) {
        val deviceId = SettingsStore.get(context).devices.deviceId
        withContext(Dispatchers.IO) {
            runCatching { api().remove(idToken(), deviceId) }
            runCatching {
                val messaging = FirebaseMessaging.getInstance()
                messaging.isAutoInitEnabled = false
                GoogleAuth.await(messaging.deleteToken())
            }
            runCatching { auth().signOut() }
        }
        runCatching {
            CredentialManager.create(context).clearCredentialState(ClearCredentialStateRequest())
        }
        SettingsStore.signOutDevices(context)
    }

    /** The signed-in user's Firebase ID token. Blocking; throws [SendFailure]. */
    private fun idToken(): String {
        val user = auth().currentUser ?: throw SendFailure(DEVICES_SIGN_IN, permanent = true)
        val token = try {
            GoogleAuth.await(user.getIdToken(false)).token
        } catch (e: ExecutionException) {
            val permanent = e.cause is FirebaseAuthException
            throw SendFailure(if (permanent) DEVICES_SIGN_IN else "No connection", permanent)
        } catch (e: TimeoutException) {
            throw SendFailure("Timed out", permanent = false)
        }
        return token ?: throw SendFailure(DEVICES_SIGN_IN, permanent = true)
    }
}
