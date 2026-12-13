package org.andypandy.relay

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/** Saving and removing an email setup, plus the real transports for the worker. */
object EmailSetup {
    fun relayApi(): RelayApi = RelayApi(BuildConfig.RELAY_API_BASE, Https)

    val relayOffered: Boolean
        get() = BuildConfig.RELAY_MAIL && relayEnabled(BuildConfig.RELAY_API_BASE)

    suspend fun saveGoogle(context: Context, account: String) {
        replace(context, EmailMethod.GOOGLE) { SettingsStore.setGoogle(context, account) }
    }

    suspend fun saveRelay(context: Context, device: Device) {
        replace(context, EmailMethod.RELAY) {
            SettingsStore.setRelay(context, device.email, device.token)
        }
    }

    suspend fun saveSmtp(context: Context, form: EmailForm) {
        replace(context, EmailMethod.SMTP) { SettingsStore.setEmail(context, form) }
    }

    /** `Remove`: clears everything here, then revokes the relay token or Google access. */
    suspend fun remove(context: Context) {
        replace(context, EmailMethod.NONE) { SettingsStore.removeEmail(context) }
    }

    /**
     * Saves the new setup, then, best effort in the background, revokes what the old one left
     * behind: a relay token always (a new one never equals it), Google access when leaving Google.
     */
    private suspend fun replace(context: Context, next: EmailMethod, save: suspend () -> Unit) {
        val old = SettingsStore.get(context).email
        val oldToken = SettingsStore.sealedToken(context)
        save()
        val app = context.applicationContext
        Forwarder.scope.launch(Dispatchers.IO) {
            if (old.method == EmailMethod.RELAY && oldToken != null) {
                runCatching { relayApi().revoke(Secrets.open(oldToken)) }
            }
            if (old.method == EmailMethod.GOOGLE && next != EmailMethod.GOOGLE) {
                runCatching { GoogleAuth.revoke(app, old.from) }
            }
        }
    }

    /** What the email worker sends with. */
    class Transports(private val context: Context) : TransportMaker {
        override fun smtp(config: SmtpConfig, password: String) = SmtpTransport(config, password)

        override fun gmail(from: String): EmailTransport {
            return GmailTransport(from, GoogleAuth.Tokens(context, from), Https)
        }

        override fun relay(token: String): EmailTransport = RelayTransport(relayApi(), token)
    }
}
