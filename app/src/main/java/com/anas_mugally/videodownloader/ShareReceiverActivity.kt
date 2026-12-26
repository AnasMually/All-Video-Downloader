package com.anas_mugally.videodownloader

import android.content.ClipboardManager
import android.content.Intent
import android.os.Bundle
import android.view.Gravity
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.anas_mugally.videodownloader.ui.MainViewModel
import com.anas_mugally.videodownloader.ui.SharedLinkSheet
import com.anas_mugally.videodownloader.ui.theme.DownloaderTheme

/** Compact share / text-selection / Quick-Tile target keeping the source app visible behind a Material sheet. */
class ShareReceiverActivity : ComponentActivity() {
    private var sharedText by mutableStateOf("")
    private var pendingClipboardRead = false
    private var waitingForClipboard by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setFinishOnTouchOutside(true)
        val initial = intent.sharedText()
        if (initial.isNotBlank()) {
            sharedText = initial
        } else if (intent.getBooleanExtra(EXTRA_READ_CLIPBOARD, false)) {
            pendingClipboardRead = true
            waitingForClipboard = true
        }
        setContent {
            val mainViewModel: MainViewModel = viewModel()
            val settings by mainViewModel.settings.collectAsStateWithLifecycle()
            DownloaderTheme(
                themeMode = settings.themeMode,
                dynamicColor = settings.dynamicColor,
            ) {
                SharedLinkSheet(
                    sharedText = sharedText,
                    waitingForClipboard = waitingForClipboard,
                    viewModel = mainViewModel,
                    onDismiss = ::closeShareTask,
                )
            }
        }
    }

    override fun onStart() {
        super.onStart()
        window.setLayout(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
        )
        window.setGravity(Gravity.BOTTOM)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus && pendingClipboardRead) {
            pendingClipboardRead = false
            waitingForClipboard = false
            val clipText = runCatching {
                val cm = getSystemService(ClipboardManager::class.java)
                cm?.primaryClip?.getItemAt(0)?.coerceToText(this)?.toString().orEmpty()
            }.getOrDefault("")
            sharedText = clipText
        }
    }

    private fun closeShareTask() {
        if (isTaskRoot) finishAndRemoveTask() else finish()
    }

    private fun Intent.sharedText(): String = when (action) {
        Intent.ACTION_SEND -> getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString().orEmpty()
        Intent.ACTION_PROCESS_TEXT -> getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT)?.toString().orEmpty()
        else -> getStringExtra(Intent.EXTRA_TEXT).orEmpty()
    }

    companion object {
        const val EXTRA_READ_CLIPBOARD = "read_clipboard_on_focus"
    }
}
