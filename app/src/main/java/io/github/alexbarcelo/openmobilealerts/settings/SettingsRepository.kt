package io.github.alexbarcelo.openmobilealerts.settings

import android.content.Context
import android.os.Build
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

data class AppSettings(
    /** Name sent to the bridge and used as silence author. */
    val deviceName: String,
    val onboardingCompleted: Boolean,
    /** Resolved alerts older than this are removed from history. */
    val historyRetentionDays: Int,
)

private val Context.dataStore by preferencesDataStore(name = "settings")

class SettingsRepository(private val context: Context) {
    private val deviceNameKey = stringPreferencesKey("device_name")
    private val onboardingKey = booleanPreferencesKey("onboarding_completed")
    private val retentionKey = intPreferencesKey("history_retention_days")

    val settings: Flow<AppSettings> = context.dataStore.data.map { prefs ->
        AppSettings(
            deviceName = prefs[deviceNameKey]?.takeIf { it.isNotBlank() } ?: defaultDeviceName(),
            onboardingCompleted = prefs[onboardingKey] ?: false,
            historyRetentionDays = prefs[retentionKey] ?: DEFAULT_RETENTION_DAYS,
        )
    }

    suspend fun current(): AppSettings = settings.first()

    suspend fun setDeviceName(value: String) = context.dataStore.edit { it[deviceNameKey] = value.trim() }

    suspend fun setOnboardingCompleted(value: Boolean) = context.dataStore.edit { it[onboardingKey] = value }

    suspend fun setHistoryRetentionDays(value: Int) = context.dataStore.edit { it[retentionKey] = value }

    companion object {
        const val DEFAULT_RETENTION_DAYS = 7
        val RETENTION_CHOICES = listOf(1, 7, 30, 90)

        fun defaultDeviceName(): String = Build.MODEL.orEmpty().ifBlank { "Android" }
    }
}
