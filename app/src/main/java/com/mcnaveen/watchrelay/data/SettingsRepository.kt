package com.mcnaveen.watchrelay.data

import android.content.SharedPreferences
import com.mcnaveen.watchrelay.delivery.Pairing
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class SettingsRepository(private val prefs: SharedPreferences) {

    private val _settings = MutableStateFlow(load())
    val settings: StateFlow<AppSettings> = _settings.asStateFlow()

    /** Atomically applies [transform] to the current settings and persists the result. */
    @Synchronized
    fun update(transform: (AppSettings) -> AppSettings) {
        val current = _settings.value
        val updated = transform(current)
        if (updated == current) return
        _settings.value = updated
        persist(updated)
    }

    /** Makes sure a pairing code exists (generated on first launch or if the stored one is invalid). */
    @Synchronized
    fun ensurePairingCode(): String {
        val current = _settings.value.pairingCode
        if (Pairing.normalize(current).length == Pairing.CODE_LENGTH) return current
        val code = Pairing.generateCode()
        update { it.copy(pairingCode = code) }
        return code
    }

    private fun load(): AppSettings {
        val d = AppSettings()
        return AppSettings(
            bridgeEnabled = prefs.getBoolean(KEY_BRIDGE_ENABLED, d.bridgeEnabled),
            pairingCode = prefs.getString(KEY_PAIRING_CODE, d.pairingCode) ?: d.pairingCode,
            forwardAllApps = prefs.getBoolean(KEY_FORWARD_ALL, d.forwardAllApps),
            selectedPackages = prefs.getStringSet(KEY_SELECTED_PACKAGES, emptySet())?.toSet() ?: emptySet(),
            includeAppName = prefs.getBoolean(KEY_INCLUDE_APP_NAME, d.includeAppName),
            forwardOngoing = prefs.getBoolean(KEY_FORWARD_ONGOING, d.forwardOngoing),
            dedupeSeconds = prefs.getInt(KEY_DEDUPE_SECONDS, d.dedupeSeconds),
            apnsTeamId = prefs.getString(KEY_APNS_TEAM, d.apnsTeamId) ?: d.apnsTeamId,
            apnsKeyId = prefs.getString(KEY_APNS_KEY_ID, d.apnsKeyId) ?: d.apnsKeyId,
            apnsKeyPem = prefs.getString(KEY_APNS_KEY_PEM, d.apnsKeyPem) ?: d.apnsKeyPem,
            apnsTopic = prefs.getString(KEY_APNS_TOPIC, d.apnsTopic) ?: d.apnsTopic,
            apnsSandbox = prefs.getBoolean(KEY_APNS_SANDBOX, d.apnsSandbox),
            apnsToken = prefs.getString(KEY_APNS_TOKEN, d.apnsToken) ?: d.apnsToken,
            apnsTokenEnv = prefs.getString(KEY_APNS_TOKEN_ENV, d.apnsTokenEnv) ?: d.apnsTokenEnv,
        )
    }

    private fun persist(s: AppSettings) {
        prefs.edit()
            .putBoolean(KEY_BRIDGE_ENABLED, s.bridgeEnabled)
            .putString(KEY_PAIRING_CODE, s.pairingCode)
            .putBoolean(KEY_FORWARD_ALL, s.forwardAllApps)
            .putStringSet(KEY_SELECTED_PACKAGES, s.selectedPackages)
            .putBoolean(KEY_INCLUDE_APP_NAME, s.includeAppName)
            .putBoolean(KEY_FORWARD_ONGOING, s.forwardOngoing)
            .putInt(KEY_DEDUPE_SECONDS, s.dedupeSeconds)
            .putString(KEY_APNS_TEAM, s.apnsTeamId)
            .putString(KEY_APNS_KEY_ID, s.apnsKeyId)
            .putString(KEY_APNS_KEY_PEM, s.apnsKeyPem)
            .putString(KEY_APNS_TOPIC, s.apnsTopic)
            .putBoolean(KEY_APNS_SANDBOX, s.apnsSandbox)
            .putString(KEY_APNS_TOKEN, s.apnsToken)
            .putString(KEY_APNS_TOKEN_ENV, s.apnsTokenEnv)
            .apply()
    }

    companion object {
        private const val KEY_BRIDGE_ENABLED = "bridge_enabled"
        private const val KEY_PAIRING_CODE = "pairing_code"
        private const val KEY_FORWARD_ALL = "forward_all_apps"
        private const val KEY_SELECTED_PACKAGES = "selected_packages"
        private const val KEY_INCLUDE_APP_NAME = "include_app_name"
        private const val KEY_FORWARD_ONGOING = "forward_ongoing"
        private const val KEY_DEDUPE_SECONDS = "dedupe_seconds"
        private const val KEY_APNS_TEAM = "apns_team"
        private const val KEY_APNS_KEY_ID = "apns_key_id"
        private const val KEY_APNS_KEY_PEM = "apns_key_pem"
        private const val KEY_APNS_TOPIC = "apns_topic"
        private const val KEY_APNS_SANDBOX = "apns_sandbox"
        private const val KEY_APNS_TOKEN = "apns_token"
        private const val KEY_APNS_TOKEN_ENV = "apns_token_env"
    }
}
