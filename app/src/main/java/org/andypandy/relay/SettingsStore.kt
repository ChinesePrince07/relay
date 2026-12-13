package org.andypandy.relay

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

private val Context.store: DataStore<Preferences> by preferencesDataStore(name = "settings")

/** Settings in DataStore Preferences. Every change saves at once. */
object SettingsStore {
    private val ON = booleanPreferencesKey("on")
    private val MODE = stringPreferencesKey("mode")
    private val SENDERS = stringPreferencesKey("senders")
    private val NUMBER1 = stringPreferencesKey("line1_number")
    private val ENABLED1 = booleanPreferencesKey("line1_enabled")
    private val NUMBER2 = stringPreferencesKey("line2_number")
    private val ENABLED2 = booleanPreferencesKey("line2_enabled")
    private val EMAIL_ON = booleanPreferencesKey("email_enabled")
    private val EMAIL_TO = stringPreferencesKey("email_to")
    private val SMTP_HOST = stringPreferencesKey("smtp_host")
    private val SMTP_PORT = intPreferencesKey("smtp_port")
    private val SMTP_USER = stringPreferencesKey("smtp_user")
    private val SMTP_PASS = stringPreferencesKey("smtp_password_ciphertext")
    private val SMTP_IV = stringPreferencesKey("smtp_password_iv")
    private val EMAIL_METHOD = stringPreferencesKey("email_method")
    private val EMAIL_FROM = stringPreferencesKey("email_from")
    private val RELAY_TOKEN = stringPreferencesKey("relay_token_ciphertext")
    private val RELAY_IV = stringPreferencesKey("relay_token_iv")
    private val CONSENT = booleanPreferencesKey("consent")
    private val SLOT = intPreferencesKey("slot")
    private val CALLS = booleanPreferencesKey("missed_calls")
    private val LOOK = stringPreferencesKey("look")
    private val ICON_MATERIAL = stringPreferencesKey("icon_material")
    private val ICON_GLYPH = stringPreferencesKey("icon_glyph")
    private val ASKED = stringSetPreferencesKey("asked_permissions")
    private val CALL_PHASE = stringPreferencesKey("call_phase")
    private val CALL_NUMBER = stringPreferencesKey("call_number")
    private val CALL_SLOT = intPreferencesKey("call_slot")
    private val ROAMING = booleanPreferencesKey("text_while_roaming")
    private val ONLY_WORDS = stringPreferencesKey("only_words")
    private val NEVER_WORDS = stringPreferencesKey("never_words")
    private val TEXT_FORMAT = stringPreferencesKey("text_format")
    private val SUBJECT_FORMAT = stringPreferencesKey("subject_format")
    private val NOTIFY = booleanPreferencesKey("notify_failures")
    private val DEVICES_ACCOUNT = stringPreferencesKey("devices_account")
    private val DEVICES_ID = stringPreferencesKey("devices_id")
    private val DEVICES_NAME = stringPreferencesKey("devices_name")
    private val DEVICES_ON = booleanPreferencesKey("devices_enabled")
    private val DEVICES_SHOW = booleanPreferencesKey("devices_show")
    private val DEVICES_COUNT = intPreferencesKey("devices_count")
    private val PHONES = stringPreferencesKey("phones_json")
    private val EMAILS = stringPreferencesKey("emails_json")
    private val NEXT_ID = intPreferencesKey("next_destination_id")

    fun flow(context: Context): Flow<Settings> = context.store.data.map { read(it) }

    suspend fun get(context: Context): Settings = flow(context).first()

    /** Whether the first-run disclosure was accepted. */
    fun consented(context: Context): Flow<Boolean> = context.store.data.map { it[CONSENT] ?: false }

    suspend fun setConsented(context: Context) = edit(context) { it[CONSENT] = true }

    fun asked(context: Context): Flow<Set<String>> {
        return context.store.data.map { it[ASKED] ?: emptySet() }
    }

    suspend fun markAsked(context: Context, permissions: Collection<String>) {
        context.store.edit { it[ASKED] = (it[ASKED] ?: emptySet()) + permissions }
    }

    suspend fun setOn(context: Context, on: Boolean) = edit(context) { it[ON] = on }

    suspend fun setMode(context: Context, mode: Mode) = edit(context) { it[MODE] = mode.name }

    suspend fun setSenders(context: Context, text: String) = edit(context) { it[SENDERS] = text }

    suspend fun setSlot(context: Context, slot: Int) = edit(context) { it[SLOT] = slot }

    suspend fun setMissedCalls(context: Context, on: Boolean) = edit(context) { it[CALLS] = on }

    suspend fun setLook(context: Context, look: String) = edit(context) { it[LOOK] = look }

    /** Stores the launcher icon [choice] for [look]; each look keeps its own. */
    suspend fun setIcon(context: Context, look: String, choice: String) = edit(context) {
        it[if (look == "glyph") ICON_GLYPH else ICON_MATERIAL] = choice
    }

    suspend fun setTextWhileRoaming(context: Context, on: Boolean) {
        edit(context) { it[ROAMING] = on }
    }

    suspend fun setNotifyFailures(context: Context, on: Boolean) = edit(context) { it[NOTIFY] = on }

    suspend fun setWords(context: Context, only: String, never: String) {
        edit(context) {
            it[ONLY_WORDS] = only
            it[NEVER_WORDS] = never
        }
    }

    /** Saves both formats; a blank one is stored blank and renders as the default. */
    suspend fun setFormats(context: Context, text: String, subject: String) {
        edit(context) {
            it[TEXT_FORMAT] = text
            it[SUBJECT_FORMAT] = subject
        }
    }

    /** Changes the phone and email lists (and the id counter) in one save. */
    suspend fun editDests(context: Context, change: (Dests) -> Dests) {
        edit(context) { writeDests(it, change(readDests(it))) }
    }

    suspend fun setEmailEnabled(context: Context, on: Boolean) = edit(context) { it[EMAIL_ON] = on }

    /**
     * Saves the email destination and turns it on. An empty password keeps the saved one; a new
     * one is sealed with the Keystore first. If sealing fails no password is stored, so email
     * stays "not configured" and the tile shows `Set up`.
     */
    suspend fun setEmail(context: Context, form: EmailForm) {
        val sealed = if (form.password.isEmpty()) {
            null
        } else {
            withContext(Dispatchers.IO) { runCatching { Secrets.seal(form.password) }.getOrNull() }
        }
        val failed = form.password.isNotEmpty() && sealed == null
        edit(context) {
            // Switching from another method drops its secrets; an SMTP edit keeps the password.
            if (readEmail(it).method != EmailMethod.SMTP) {
                clearEmail(it)
            }
            it[EMAIL_METHOD] = EmailMethod.SMTP.name
            writeDests(it, readDests(it).ensureEmail(form.to))
            it[SMTP_HOST] = form.host.trim()
            it[SMTP_PORT] = form.port.trim().toInt()
            it[SMTP_USER] = form.user.trim()
            if (sealed != null) {
                it[SMTP_PASS] = sealed.cipherText
                it[SMTP_IV] = sealed.iv
            }
            if (failed) {
                it.remove(SMTP_PASS)
                it.remove(SMTP_IV)
            }
            it[EMAIL_ON] = true
        }
    }

    /** Google: mail comes from [account]; with no address yet, it also goes to [account]. */
    suspend fun setGoogle(context: Context, account: String) {
        edit(context) {
            clearEmail(it)
            it[EMAIL_METHOD] = EmailMethod.GOOGLE.name
            it[EMAIL_FROM] = account
            val dests = readDests(it)
            if (dests.emails.isEmpty()) {
                writeDests(it, dests.addEmail(account))
            }
            it[EMAIL_ON] = true
        }
    }

    /** Relay: the verified [address] and its device token, sealed. Throws if sealing fails. */
    suspend fun setRelay(context: Context, address: String, token: String) {
        val sealed = withContext(Dispatchers.IO) { Secrets.seal(token) }
        edit(context) {
            clearEmail(it)
            it[EMAIL_METHOD] = EmailMethod.RELAY.name
            writeDests(it, readDests(it).onlyEmail(address))
            it[RELAY_TOKEN] = sealed.cipherText
            it[RELAY_IV] = sealed.iv
            it[EMAIL_ON] = true
        }
    }

    /** Clears every stored email setting, secret and address. */
    suspend fun removeEmail(context: Context) {
        edit(context) {
            clearEmail(it)
            writeDests(it, readDests(it).copy(emails = emptyList()))
            it[EMAIL_ON] = false
        }
    }

    /** Keeps the address list: an old single `Send to` is saved as a list first. */
    private fun clearEmail(prefs: MutablePreferences) {
        writeDests(prefs, readDests(prefs))
        val keys = listOf(EMAIL_METHOD, EMAIL_TO, EMAIL_FROM, SMTP_HOST, SMTP_USER, SMTP_PASS)
        for (key in keys + listOf(SMTP_IV, RELAY_TOKEN, RELAY_IV)) {
            prefs.remove(key)
        }
        prefs.remove(SMTP_PORT)
    }

    /** The sealed password, or null when none is saved. Only the email worker opens it. */
    suspend fun sealedPassword(context: Context): Sealed? {
        val prefs = context.store.data.first()
        val text = prefs[SMTP_PASS] ?: return null
        val iv = prefs[SMTP_IV] ?: return null
        return Sealed(text, iv)
    }

    /** The sealed relay device token, or null when none is saved. */
    suspend fun sealedToken(context: Context): Sealed? {
        val prefs = context.store.data.first()
        val text = prefs[RELAY_TOKEN] ?: return null
        val iv = prefs[RELAY_IV] ?: return null
        return Sealed(text, iv)
    }

    /** This install's random device id, made on first use and kept across sign-ins. */
    suspend fun deviceId(context: Context): String {
        var id = ""
        context.store.edit {
            id = it[DEVICES_ID] ?: UUID.randomUUID().toString()
            it[DEVICES_ID] = id
        }
        return id
    }

    /**
     * Registered as [account]. [turnOn] (first sign-in) turns sending on; a later refresh keeps
     * the switches as they are. Showing always waits for its own switch.
     */
    suspend fun setDevicesSignedIn(
        context: Context,
        account: String,
        name: String,
        count: Int,
        turnOn: Boolean,
    ) {
        edit(context) {
            it[DEVICES_ACCOUNT] = account
            it[DEVICES_NAME] = name
            it[DEVICES_COUNT] = count
            if (turnOn) {
                it[DEVICES_ON] = true
            }
        }
    }

    suspend fun setDevicesEnabled(context: Context, on: Boolean) {
        edit(context) { it[DEVICES_ON] = on }
    }

    suspend fun setDevicesShow(context: Context, on: Boolean) {
        edit(context) { it[DEVICES_SHOW] = on }
    }

    suspend fun setDevicesName(context: Context, name: String) {
        edit(context) { it[DEVICES_NAME] = name }
    }

    suspend fun setDevicesCount(context: Context, count: Int) {
        edit(context) { it[DEVICES_COUNT] = count }
    }

    /** Signed out: everything but the device id and name is cleared. */
    suspend fun signOutDevices(context: Context) {
        edit(context) {
            it.remove(DEVICES_ACCOUNT)
            it.remove(DEVICES_COUNT)
            it[DEVICES_ON] = false
            it[DEVICES_SHOW] = false
        }
    }

    suspend fun callState(context: Context): CallState {
        val prefs = context.store.data.first()
        val phase = prefs[CALL_PHASE]?.let { runCatching { CallPhase.valueOf(it) }.getOrNull() }
        return CallState(
            phase = phase ?: CallPhase.IDLE,
            number = prefs[CALL_NUMBER]?.takeIf { it.isNotEmpty() },
            slot = prefs[CALL_SLOT]?.takeIf { it > 0 },
        )
    }

    suspend fun setCallState(context: Context, state: CallState) {
        edit(context) {
            it[CALL_PHASE] = state.phase.name
            it[CALL_NUMBER] = state.number ?: ""
            it[CALL_SLOT] = state.slot ?: 0
        }
    }

    private suspend fun edit(context: Context, change: (MutablePreferences) -> Unit) {
        context.store.edit { change(it) }
    }

    /**
     * The lists, or, in settings saved before lists, the two old lines and the one old
     * address. Unreadable JSON also falls back to those.
     */
    internal fun readDests(prefs: Preferences): Dests {
        val phones = prefs[PHONES]?.let { decodeList<Phone>(it) } ?: migratePhones(
            prefs[NUMBER1],
            prefs[ENABLED1],
            prefs[NUMBER2],
            prefs[ENABLED2],
        )
        val emails = prefs[EMAILS]?.let { decodeList<Recipient>(it) }
            ?: migrateEmails(prefs[EMAIL_TO])
        return Dests(phones, emails, nextDestId(prefs[NEXT_ID], phones, emails))
    }

    private fun writeDests(prefs: MutablePreferences, dests: Dests) {
        prefs[PHONES] = LOG_JSON.encodeToString(dests.phones)
        prefs[EMAILS] = LOG_JSON.encodeToString(dests.emails)
        prefs[NEXT_ID] = dests.nextId
    }

    private inline fun <reified T> decodeList(text: String): List<T>? {
        return runCatching { LOG_JSON.decodeFromString<List<T>>(text) }.getOrNull()
    }

    /** Keys added later are missing in older settings; each falls back to its default. */
    internal fun read(prefs: Preferences): Settings {
        val mode = prefs[MODE]?.let { runCatching { Mode.valueOf(it) }.getOrNull() }
        val dests = readDests(prefs)
        return Settings(
            on = prefs[ON] ?: true,
            mode = mode ?: Mode.ALL,
            senders = prefs[SENDERS] ?: "",
            phones = dests.phones,
            emails = dests.emails,
            email = readEmail(prefs),
            slot = prefs[SLOT] ?: 1,
            missedCalls = prefs[CALLS] ?: false,
            look = prefs[LOOK] ?: "material",
            iconMaterial = prefs[ICON_MATERIAL] ?: ICON_A,
            iconGlyph = prefs[ICON_GLYPH] ?: ICON_A,
            textWhileRoaming = prefs[ROAMING] ?: true,
            onlyWords = prefs[ONLY_WORDS] ?: "",
            neverWords = prefs[NEVER_WORDS] ?: "",
            textFormat = prefs[TEXT_FORMAT] ?: DEFAULT_TEXT_FORMAT,
            subjectFormat = prefs[SUBJECT_FORMAT] ?: DEFAULT_SUBJECT_FORMAT,
            notifyFailures = prefs[NOTIFY] ?: false,
            devices = readDevices(prefs),
        )
    }

    /** Settings from before `My devices` have none of these keys: the feature reads as off. */
    private fun readDevices(prefs: Preferences): Devices {
        return Devices(
            account = prefs[DEVICES_ACCOUNT] ?: "",
            deviceId = prefs[DEVICES_ID] ?: "",
            name = prefs[DEVICES_NAME] ?: "",
            enabled = prefs[DEVICES_ON] ?: false,
            show = prefs[DEVICES_SHOW] ?: false,
            count = prefs[DEVICES_COUNT] ?: 0,
        )
    }

    private fun readEmail(prefs: Preferences): Email {
        val user = prefs[SMTP_USER] ?: ""
        val hasPassword = prefs[SMTP_PASS] != null && prefs[SMTP_IV] != null
        return Email(
            enabled = prefs[EMAIL_ON] ?: false,
            method = storedMethod(prefs[EMAIL_METHOD], user, hasPassword),
            from = prefs[EMAIL_FROM] ?: "",
            host = prefs[SMTP_HOST] ?: DEFAULT_SMTP_HOST,
            port = prefs[SMTP_PORT] ?: DEFAULT_SMTP_PORT,
            user = user,
            hasPassword = hasPassword,
            hasToken = prefs[RELAY_TOKEN] != null && prefs[RELAY_IV] != null,
        )
    }
}
