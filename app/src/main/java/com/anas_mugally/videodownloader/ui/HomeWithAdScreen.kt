package com.anas_mugally.videodownloader.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.anas_mugally.videodownloader.data.EngineState
import com.anas_mugally.videodownloader.data.LoginPlatform
import com.anas_mugally.videodownloader.data.MyAppAd
import com.anas_mugally.videodownloader.domain.AudioOutputFormat
import com.anas_mugally.videodownloader.domain.DownloadKind
import com.anas_mugally.videodownloader.domain.QuickQualityPreset

@Composable
fun HomeWithAdScreen(
    contentPadding: PaddingValues,
    state: MainUiState,
    engineState: EngineState,
    ad: MyAppAd?,
    onUrlChange: (String) -> Unit,
    onAnalyze: () -> Unit,
    onLoadPlaylist: () -> Unit,
    onApplyClipboardBanner: () -> Unit,
    onDismissClipboardBanner: () -> Unit,
    onToggleDetectedLink: (String) -> Unit,
    onSelectAllDetectedLinks: (Boolean) -> Unit,
    onOpenSingleDetectedLink: (String) -> Unit,
    onDownloadSelectedBatchLinks: () -> Unit,
    onTogglePlaylistItem: (String) -> Unit,
    onSelectAllPlaylistItems: (Boolean) -> Unit,
    onOpenSinglePlaylistItem: (String) -> Unit,
    onDownloadSelectedPlaylist: () -> Unit,
    onKindSelected: (DownloadKind) -> Unit,
    onQuickPresetSelected: (QuickQualityPreset) -> Unit,
    onQuickDownload: () -> Unit,
    onSignInToPlatform: (LoginPlatform) -> Unit,
    onFormatSelected: (String) -> Unit,
    onAudioTrackSelected: (String) -> Unit,
    onSubtitleSelected: (String) -> Unit,
    onSubtitleDownload: () -> Unit,
    onAudioOutputFormatSelected: (AudioOutputFormat) -> Unit,
    onTrimEnabledChanged: (Boolean) -> Unit,
    onTrimRangeChanged: (Long, Long) -> Unit,
    onSaveToVaultChanged: (Boolean) -> Unit,
    onDownload: () -> Unit,
    onAdClick: (MyAppAd) -> Unit,
) {
    val showAd = state.media != null && ad != null
    val homePadding = if (showAd) {
        PaddingValues(
            top = contentPadding.calculateTopPadding(),
            bottom = contentPadding.calculateBottomPadding() + 132.dp,
        )
    } else {
        contentPadding
    }

    Box(Modifier.fillMaxSize()) {
        HomeScreen(
            contentPadding = homePadding,
            state = state,
            engineState = engineState,
            onUrlChange = onUrlChange,
            onAnalyze = onAnalyze,
            onLoadPlaylist = onLoadPlaylist,
            onApplyClipboardBanner = onApplyClipboardBanner,
            onDismissClipboardBanner = onDismissClipboardBanner,
            onToggleDetectedLink = onToggleDetectedLink,
            onSelectAllDetectedLinks = onSelectAllDetectedLinks,
            onOpenSingleDetectedLink = onOpenSingleDetectedLink,
            onDownloadSelectedBatchLinks = onDownloadSelectedBatchLinks,
            onTogglePlaylistItem = onTogglePlaylistItem,
            onSelectAllPlaylistItems = onSelectAllPlaylistItems,
            onOpenSinglePlaylistItem = onOpenSinglePlaylistItem,
            onDownloadSelectedPlaylist = onDownloadSelectedPlaylist,
            onKindSelected = onKindSelected,
            onQuickPresetSelected = onQuickPresetSelected,
            onQuickDownload = onQuickDownload,
            onSignInToPlatform = onSignInToPlatform,
            onFormatSelected = onFormatSelected,
            onAudioTrackSelected = onAudioTrackSelected,
            onSubtitleSelected = onSubtitleSelected,
            onSubtitleDownload = onSubtitleDownload,
            onAudioOutputFormatSelected = onAudioOutputFormatSelected,
            onTrimEnabledChanged = onTrimEnabledChanged,
            onTrimRangeChanged = onTrimRangeChanged,
            onSaveToVaultChanged = onSaveToVaultChanged,
            onDownload = onDownload,
        )

        if (showAd) {
            MyAppAdCard(
                ad = requireNotNull(ad),
                onClick = onAdClick,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(
                        start = 20.dp,
                        end = 20.dp,
                        bottom = contentPadding.calculateBottomPadding() + 8.dp,
                    ),
            )
        }
    }
}
