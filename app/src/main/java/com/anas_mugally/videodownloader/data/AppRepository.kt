package com.anas_mugally.videodownloader.data

import android.content.Context
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.anas_mugally.videodownloader.domain.AppSettings
import com.anas_mugally.videodownloader.domain.AudioOutputFormat
import com.anas_mugally.videodownloader.domain.DownloadFormatTools
import com.anas_mugally.videodownloader.domain.DownloadKind
import com.anas_mugally.videodownloader.domain.DownloadStatus
import com.anas_mugally.videodownloader.domain.DownloadTask
import com.anas_mugally.videodownloader.domain.FileNameMode
import com.anas_mugally.videodownloader.domain.QuickQualityMatcher
import com.anas_mugally.videodownloader.domain.QuickQualityPreset
import com.anas_mugally.videodownloader.domain.ThemeMode
import java.io.IOException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.appDataStore by preferencesDataStore(name = "all_video_downloader")

class AppRepository(context: Context) {
    private val dataStore = context.applicationContext.appDataStore

    val settings: Flow<AppSettings> = dataStore.data
        .safePreferences()
        .map(::decodeSettings)

    val tasks: Flow<List<DownloadTask>> = dataStore.data
        .safePreferences()
        .map { preferences ->
            TaskJsonCodec.decode(preferences[Keys.tasks])
                .sortedByDescending(DownloadTask::createdAt)
        }

    suspend fun updateSettings(transform: (AppSettings) -> AppSettings) {
        dataStore.edit { preferences ->
            val transformed = transform(decodeSettings(preferences))
            val safePresetId = QuickQualityMatcher.presetFromFormatId(transformed.lastQuickPresetId)?.formatId
                ?: QuickQualityPreset.P720.formatId
            val next = transformed.copy(
                outputFolder = DownloadFormatTools.safeFolderName(
                    transformed.outputFolder,
                ),
                maxConcurrentDownloads = transformed.maxConcurrentDownloads.coerceIn(
                    AppSettings.MIN_CONCURRENT_DOWNLOADS,
                    AppSettings.MAX_CONCURRENT_DOWNLOADS,
                ),
                maxSpeedKbps = transformed.maxSpeedKbps.coerceAtLeast(0),
                lastQuickPresetId = safePresetId,
                lastVideoTargetHeight = transformed.lastVideoTargetHeight?.takeIf { it > 0 },
            )
            preferences[Keys.wifiOnly] = next.wifiOnly
            preferences[Keys.dynamicColor] = next.dynamicColor
            preferences[Keys.themeMode] = next.themeMode.name
            preferences[Keys.outputFolder] = next.outputFolder
            preferences[Keys.fileNameMode] = next.fileNameMode.name
            preferences[Keys.maxConcurrentDownloads] = next.maxConcurrentDownloads
            preferences[Keys.maxSpeedKbps] = next.maxSpeedKbps
            preferences[Keys.defaultAudioFormat] = next.defaultAudioFormat.name
            preferences[Keys.vaultBiometricEnabled] = next.vaultBiometricEnabled
            preferences[Keys.lastSelectedKind] = next.lastSelectedKind.name
            preferences[Keys.lastQuickPresetId] = next.lastQuickPresetId
            preferences[Keys.lastVideoTargetHeight] = next.lastVideoTargetHeight ?: BEST_HEIGHT_SENTINEL
        }
    }

    suspend fun upsertTask(task: DownloadTask) {
        updateTasks { current ->
            val withoutExisting = current.filterNot { it.id == task.id }
            retainHistory(listOf(task) + withoutExisting)
        }
    }

    suspend fun updateTask(id: String, transform: (DownloadTask) -> DownloadTask) {
        updateTasks { current ->
            current.map { task ->
                if (task.id == id) transform(task).copy(updatedAt = System.currentTimeMillis()) else task
            }
        }
    }

    suspend fun task(id: String): DownloadTask? = tasks.first().firstOrNull { it.id == id }

    suspend fun deleteTask(id: String) {
        updateTasks { current -> current.filterNot { it.id == id } }
    }

    suspend fun clearFinished() {
        updateTasks { current ->
            current.filterNot { task ->
                task.status == DownloadStatus.COMPLETED ||
                    task.status == DownloadStatus.FAILED ||
                    task.status == DownloadStatus.CANCELLED
            }
        }
    }

    suspend fun recoverInterruptedTasks() {
        updateTasks { current ->
            current.map { task ->
                if (task.status == DownloadStatus.DOWNLOADING) {
                    task.copy(status = DownloadStatus.QUEUED, error = null)
                } else {
                    task
                }
            }
        }
    }

    private suspend fun updateTasks(transform: (List<DownloadTask>) -> List<DownloadTask>) {
        dataStore.edit { preferences ->
            val current = TaskJsonCodec.decode(preferences[Keys.tasks])
            preferences[Keys.tasks] = TaskJsonCodec.encode(retainHistory(transform(current)))
        }
    }

    private fun retainHistory(tasks: List<DownloadTask>): List<DownloadTask> {
        val sorted = tasks.distinctBy(DownloadTask::id).sortedByDescending(DownloadTask::createdAt)
        val active = sorted.filter { it.isActive || it.status == DownloadStatus.PAUSED }
        val history = sorted.filterNot { it in active }.take(MAX_HISTORY_ITEMS)
        return (active + history).distinctBy(DownloadTask::id)
    }

    private fun decodeSettings(preferences: Preferences): AppSettings {
        val rawPresetId = preferences[Keys.lastQuickPresetId]
        val safePresetId = rawPresetId
            ?.let(QuickQualityMatcher::presetFromFormatId)
            ?.formatId
            ?: QuickQualityPreset.P720.formatId
        val storedHeight = preferences[Keys.lastVideoTargetHeight]
        val decodedHeight = when {
            storedHeight == null -> AppSettings.DEFAULT_VIDEO_TARGET_HEIGHT
            storedHeight <= 0 -> null
            else -> storedHeight
        }
        return AppSettings(
            wifiOnly = preferences[Keys.wifiOnly] ?: false,
            dynamicColor = preferences[Keys.dynamicColor] ?: true,
            themeMode = preferences.enumValue(Keys.themeMode, ThemeMode.SYSTEM),
            outputFolder = DownloadFormatTools.safeFolderName(
                preferences[Keys.outputFolder] ?: AppSettings.DEFAULT_OUTPUT_FOLDER,
            ),
            fileNameMode = preferences.enumValue(Keys.fileNameMode, FileNameMode.TITLE_AND_ID),
            maxConcurrentDownloads = (preferences[Keys.maxConcurrentDownloads] ?: AppSettings.DEFAULT_CONCURRENT_DOWNLOADS)
                .coerceIn(AppSettings.MIN_CONCURRENT_DOWNLOADS, AppSettings.MAX_CONCURRENT_DOWNLOADS),
            maxSpeedKbps = (preferences[Keys.maxSpeedKbps] ?: 0).coerceAtLeast(0),
            defaultAudioFormat = preferences.enumValue(Keys.defaultAudioFormat, AudioOutputFormat.M4A),
            vaultBiometricEnabled = preferences[Keys.vaultBiometricEnabled] ?: true,
            lastSelectedKind = preferences.enumValue(Keys.lastSelectedKind, DownloadKind.VIDEO),
            lastQuickPresetId = safePresetId,
            lastVideoTargetHeight = decodedHeight,
        )
    }

    private fun Flow<Preferences>.safePreferences(): Flow<Preferences> = catch { error ->
        if (error is IOException) emit(emptyPreferences()) else throw error
    }

    private inline fun <reified T : Enum<T>> Preferences.enumValue(
        key: Preferences.Key<String>,
        fallback: T,
    ): T = runCatching { enumValueOf<T>(this[key].orEmpty()) }.getOrDefault(fallback)

    private object Keys {
        val wifiOnly = booleanPreferencesKey("wifi_only")
        val dynamicColor = booleanPreferencesKey("dynamic_color")
        val themeMode = stringPreferencesKey("theme_mode")
        val outputFolder = stringPreferencesKey("output_folder")
        val fileNameMode = stringPreferencesKey("file_name_mode")
        val maxConcurrentDownloads = intPreferencesKey("max_concurrent_downloads")
        val maxSpeedKbps = intPreferencesKey("max_speed_kbps")
        val defaultAudioFormat = stringPreferencesKey("default_audio_format")
        val vaultBiometricEnabled = booleanPreferencesKey("vault_biometric_enabled")
        val lastSelectedKind = stringPreferencesKey("last_selected_kind")
        val lastQuickPresetId = stringPreferencesKey("last_quick_preset_id")
        val lastVideoTargetHeight = intPreferencesKey("last_video_target_height")
        val tasks = stringPreferencesKey("download_tasks_v1")
    }

    private companion object {
        const val MAX_HISTORY_ITEMS = 500
        const val BEST_HEIGHT_SENTINEL = -1
    }
}
