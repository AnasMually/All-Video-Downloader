package com.anas_mugally.videodownloader.ui

import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.anas_mugally.videodownloader.BuildConfig
import com.anas_mugally.videodownloader.R
import com.anas_mugally.videodownloader.data.EngineState
import com.anas_mugally.videodownloader.data.LoginPlatform
import com.anas_mugally.videodownloader.domain.AppSettings
import com.anas_mugally.videodownloader.domain.AudioOutputFormat
import com.anas_mugally.videodownloader.domain.FileNameMode
import com.anas_mugally.videodownloader.domain.ThemeMode
import com.anas_mugally.videodownloader.vault.PinVerifyResult
import com.anas_mugally.videodownloader.vault.VaultPinCodec

private val SPEED_LIMIT_PRESETS_KBPS = listOf(
    0,
    500,
    1024,
    2048,
    5120,
    10240,
)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    contentPadding: PaddingValues,
    settings: AppSettings,
    engineState: EngineState,
    notificationsGranted: Boolean,
    signedInPlatforms: Set<LoginPlatform>,
    vaultPinConfigured: Boolean,
    onSignInPlatform: (LoginPlatform) -> Unit,
    onSignOutPlatform: (LoginPlatform) -> Unit,
    onWifiOnlyChanged: (Boolean) -> Unit,
    onDynamicColorChanged: (Boolean) -> Unit,
    onThemeModeChanged: (ThemeMode) -> Unit,
    onOutputFolderSaved: (String) -> Unit,
    onFileNameModeChanged: (FileNameMode) -> Unit,
    onMaxConcurrentChanged: (Int) -> Unit,
    onMaxSpeedKbpsChanged: (Int) -> Unit,
    onDefaultAudioFormatChanged: (AudioOutputFormat) -> Unit,
    onVaultBiometricChanged: (Boolean) -> Unit,
    onChangeVaultPin: (currentPin: String, newPin: String) -> PinVerifyResult,
    onSetupVaultPin: (pin: String) -> Boolean,
    onOpenVault: () -> Unit,
    onRequestNotifications: () -> Unit,
) {
    val context = LocalContext.current
    var outputFolder by rememberSaveable { mutableStateOf(settings.outputFolder) }
    var showPinDialog by remember { mutableStateOf(false) }
    LaunchedEffect(settings.outputFolder) { outputFolder = settings.outputFolder }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(contentPadding),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            Text(
                text = stringResource(R.string.settings_downloads_title),
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
            )
            Text(
                text = stringResource(R.string.settings_downloads_subtitle),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        item {
            SettingsCard(title = stringResource(R.string.speed_and_concurrency), icon = R.drawable.ic_download) {
                Text(
                    text = stringResource(R.string.concurrent_downloads),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = stringResource(R.string.concurrent_downloads_desc),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    val counts = listOf(1, 2, 3)
                    counts.forEachIndexed { index, count ->
                        SegmentedButton(
                            selected = settings.maxConcurrentDownloads == count,
                            onClick = { onMaxConcurrentChanged(count) },
                            shape = SegmentedButtonDefaults.itemShape(index = index, count = counts.size),
                        ) {
                            Text(count.toString())
                        }
                    }
                }
                HorizontalDivider()
                Text(
                    text = stringResource(R.string.max_download_speed),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = stringResource(R.string.max_download_speed_desc),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    SPEED_LIMIT_PRESETS_KBPS.forEach { kbps ->
                        FilterChip(
                            selected = settings.maxSpeedKbps == kbps,
                            onClick = { onMaxSpeedKbpsChanged(kbps) },
                            label = {
                                Text(
                                    when (kbps) {
                                        0 -> stringResource(R.string.speed_unlimited)
                                        500 -> "500 KB/s"
                                        1024 -> "1 MB/s"
                                        2048 -> "2 MB/s"
                                        5120 -> "5 MB/s"
                                        10240 -> "10 MB/s"
                                        else -> "$kbps KB/s"
                                    },
                                )
                            },
                        )
                    }
                }
                HorizontalDivider()
                Text(
                    text = stringResource(R.string.default_audio_format),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = stringResource(R.string.default_audio_format_desc),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    SegmentedButton(
                        selected = settings.defaultAudioFormat == AudioOutputFormat.M4A,
                        onClick = { onDefaultAudioFormatChanged(AudioOutputFormat.M4A) },
                        shape = SegmentedButtonDefaults.itemShape(index = 0, count = 2),
                    ) { Text("M4A") }
                    SegmentedButton(
                        selected = settings.defaultAudioFormat == AudioOutputFormat.MP3,
                        onClick = { onDefaultAudioFormatChanged(AudioOutputFormat.MP3) },
                        shape = SegmentedButtonDefaults.itemShape(index = 1, count = 2),
                    ) { Text("MP3") }
                }
            }
        }

        item {
            SettingsCard(title = stringResource(R.string.private_vault), icon = R.drawable.ic_lock) {
                SettingSwitchRow(
                    title = stringResource(R.string.vault_biometric_setting),
                    description = stringResource(R.string.vault_biometric_setting_desc),
                    checked = settings.vaultBiometricEnabled,
                    onCheckedChange = onVaultBiometricChanged,
                )
                HorizontalDivider()
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    FilledTonalButton(onClick = onOpenVault) {
                        Icon(
                            painter = painterResource(R.drawable.ic_lock),
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.open_vault))
                    }
                    OutlinedButton(onClick = { showPinDialog = true }) {
                        Text(
                            stringResource(
                                if (vaultPinConfigured) R.string.vault_change_pin else R.string.vault_create_pin,
                            ),
                        )
                    }
                }
            }
        }

        item {
            SettingsCard(title = stringResource(R.string.platform_accounts), icon = R.drawable.ic_cookie) {
                Text(
                    text = stringResource(R.string.platform_accounts_subtitle),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                LoginPlatform.entries.forEachIndexed { index, platform ->
                    if (index > 0) HorizontalDivider()
                    val isSignedIn = platform in signedInPlatforms
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(platform.displayName, fontWeight = FontWeight.SemiBold)
                            Text(
                                text = stringResource(
                                    if (isSignedIn) R.string.signed_in else R.string.not_signed_in,
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = if (isSignedIn) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                            )
                        }
                        if (isSignedIn) {
                            TextButton(onClick = { onSignOutPlatform(platform) }) {
                                Text(stringResource(R.string.sign_out))
                            }
                        } else {
                            FilledTonalButton(onClick = { onSignInPlatform(platform) }) {
                                Text(stringResource(R.string.sign_in))
                            }
                        }
                    }
                }
            }
        }

        item {
            SettingsCard(title = stringResource(R.string.network), icon = R.drawable.ic_wifi) {
                SettingSwitchRow(
                    title = stringResource(R.string.wifi_only),
                    description = stringResource(R.string.wifi_only_description),
                    checked = settings.wifiOnly,
                    onCheckedChange = onWifiOnlyChanged,
                )
            }
        }

        item {
            SettingsCard(title = stringResource(R.string.appearance), icon = R.drawable.ic_palette) {
                SettingSwitchRow(
                    title = stringResource(R.string.dynamic_colors),
                    description = stringResource(R.string.dynamic_colors_description),
                    checked = settings.dynamicColor,
                    onCheckedChange = onDynamicColorChanged,
                )
                HorizontalDivider()
                Text(
                    text = stringResource(R.string.theme),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
                ThemeMode.entries.forEach { mode ->
                    RadioSettingRow(
                        title = when (mode) {
                            ThemeMode.SYSTEM -> stringResource(R.string.theme_system)
                            ThemeMode.LIGHT -> stringResource(R.string.theme_light)
                            ThemeMode.DARK -> stringResource(R.string.theme_dark)
                        },
                        selected = settings.themeMode == mode,
                        onClick = { onThemeModeChanged(mode) },
                        leadingIcon = if (mode == ThemeMode.DARK) R.drawable.ic_dark_mode else null,
                    )
                }
            }
        }

        item {
            SettingsCard(title = stringResource(R.string.storage_and_naming), icon = R.drawable.ic_folder) {
                Text(
                    text = stringResource(R.string.output_folder_description),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall,
                )
                OutlinedTextField(
                    value = outputFolder,
                    onValueChange = { outputFolder = it },
                    label = { Text(stringResource(R.string.output_folder)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Button(
                    onClick = { onOutputFolderSaved(outputFolder) },
                    enabled = outputFolder.isNotBlank(),
                ) {
                    Text(stringResource(R.string.save))
                }
                HorizontalDivider()
                Text(
                    text = stringResource(R.string.file_name),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
                FileNameMode.entries.forEach { mode ->
                    RadioSettingRow(
                        title = when (mode) {
                            FileNameMode.TITLE -> stringResource(R.string.file_name_title)
                            FileNameMode.TITLE_AND_ID -> stringResource(R.string.file_name_title_id)
                            FileNameMode.MEDIA_ID -> stringResource(R.string.file_name_id)
                        },
                        selected = settings.fileNameMode == mode,
                        onClick = { onFileNameModeChanged(mode) },
                    )
                }
            }
        }

        item {
            SettingsCard(title = stringResource(R.string.notifications), icon = R.drawable.ic_notifications) {
                Text(
                    text = if (notificationsGranted || Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                        stringResource(R.string.notifications_enabled)
                    } else {
                        stringResource(R.string.notifications_disabled)
                    },
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (!notificationsGranted && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        FilledTonalButton(onClick = onRequestNotifications) {
                            Text(stringResource(R.string.allow_notifications))
                        }
                    }
                    TextButton(
                        onClick = {
                            context.startActivity(
                                Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                                    putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                                },
                            )
                        },
                    ) {
                        Text(stringResource(R.string.open_system_settings))
                    }
                }
            }
        }

        item {
            SettingsCard(title = stringResource(R.string.privacy_and_engine), icon = R.drawable.ic_security) {
                Text(
                    text = stringResource(R.string.no_storage_permission),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                HorizontalDivider()
                Text(
                    text = stringResource(
                        R.string.engine_status,
                        when {
                            engineState.ready -> stringResource(R.string.engine_ready)
                            engineState.initializing -> stringResource(R.string.engine_initializing)
                            else -> stringResource(R.string.engine_unavailable)
                        },
                    ),
                )
                engineState.version?.let { version ->
                    Text(
                        text = stringResource(R.string.engine_version, version),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Text(
                    text = BuildConfig.VIDEOFLOW_API_BASE_URL,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = stringResource(R.string.app_version, BuildConfig.VERSION_NAME),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = stringResource(R.string.legal_download_notice),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }

    if (showPinDialog) {
        VaultPinManageDialog(
            pinAlreadySet = vaultPinConfigured,
            onDismiss = { showPinDialog = false },
            onSetupPin = { pin ->
                if (onSetupVaultPin(pin)) {
                    showPinDialog = false
                    true
                } else {
                    false
                }
            },
            onChangePin = { current, next ->
                val result = onChangeVaultPin(current, next)
                if (result is PinVerifyResult.Success) {
                    showPinDialog = false
                }
                result
            },
        )
    }
}

@Composable
private fun VaultPinManageDialog(
    pinAlreadySet: Boolean,
    onDismiss: () -> Unit,
    onSetupPin: (String) -> Boolean,
    onChangePin: (String, String) -> PinVerifyResult,
) {
    val context = LocalContext.current
    var currentPin by remember { mutableStateOf("") }
    var newPin by remember { mutableStateOf("") }
    var confirmPin by remember { mutableStateOf("") }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                stringResource(if (pinAlreadySet) R.string.vault_change_pin else R.string.vault_create_pin),
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (pinAlreadySet) {
                    OutlinedTextField(
                        value = currentPin,
                        onValueChange = { if (it.length <= 6 && it.all(Char::isDigit)) { currentPin = it; errorMessage = null } },
                        label = { Text(stringResource(R.string.vault_current_pin_label)) },
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                OutlinedTextField(
                    value = newPin,
                    onValueChange = { if (it.length <= 6 && it.all(Char::isDigit)) { newPin = it; errorMessage = null } },
                    label = { Text(stringResource(R.string.vault_new_pin_label)) },
                    placeholder = { Text(stringResource(R.string.vault_pin_hint)) },
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = confirmPin,
                    onValueChange = { if (it.length <= 6 && it.all(Char::isDigit)) { confirmPin = it; errorMessage = null } },
                    label = { Text(stringResource(R.string.vault_pin_confirm_label)) },
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                errorMessage?.let { msg ->
                    Text(
                        text = msg,
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    when {
                        !VaultPinCodec.isValidPinFormat(newPin) ->
                            errorMessage = context.getString(R.string.vault_pin_invalid)
                        newPin != confirmPin ->
                            errorMessage = context.getString(R.string.vault_pin_mismatch)
                        pinAlreadySet -> {
                            when (val result = onChangePin(currentPin, newPin)) {
                                is PinVerifyResult.Success -> Unit
                                is PinVerifyResult.Invalid ->
                                    errorMessage = context.getString(R.string.vault_pin_wrong_attempts, result.remainingAttempts)
                                is PinVerifyResult.LockedOut ->
                                    errorMessage = context.getString(R.string.vault_pin_locked_out, result.remainingSeconds)
                            }
                        }
                        else -> {
                            if (!onSetupPin(newPin)) {
                                errorMessage = context.getString(R.string.vault_pin_invalid)
                            }
                        }
                    }
                },
            ) {
                Text(stringResource(R.string.save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.cancel))
            }
        },
    )
}

@Composable
private fun SettingsCard(
    title: String,
    @DrawableRes icon: Int,
    content: @Composable () -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    painterResource(icon),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                )
                Spacer(Modifier.width(10.dp))
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                )
            }
            content()
        }
    }
}

@Composable
private fun SettingSwitchRow(
    title: String,
    description: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, fontWeight = FontWeight.SemiBold)
            Text(
                text = description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.width(12.dp))
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun RadioSettingRow(
    title: String,
    selected: Boolean,
    onClick: () -> Unit,
    @DrawableRes leadingIcon: Int? = null,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = onClick)
        leadingIcon?.let {
            Icon(painterResource(it), contentDescription = null)
            Spacer(Modifier.width(8.dp))
        }
        TextButton(onClick = onClick) {
            Text(title)
        }
    }
}
