package com.invictus.kodex.feature.zipapply

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.IntentCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.invictus.kodex.KodexApp
import com.invictus.kodex.MainActivity
import com.invictus.kodex.core.zipapply.ZipPrefs
import com.invictus.kodex.R
import com.invictus.kodex.core.locale.AppLanguage
import com.invictus.kodex.ui.theme.KodexTheme

/** "Share / Open with Kodex" for a zip of changed files. Nothing is written until Apply is tapped. */
class ZipApplyActivity : ComponentActivity() {

    private val viewModel: ZipApplyViewModel by viewModels()
    private var storageGranted by mutableStateOf(false)

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AppLanguage.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (!ZipPrefs.enabled) {
            finishAndRemoveTask()
            return
        }
        val uri = if (intent.action == Intent.ACTION_SEND) {
            IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
        } else intent.data
        if (uri == null) {
            finishAndRemoveTask()
            return
        }
        val permission = (application as KodexApp).container.storagePermission
        storageGranted = permission.isGranted()
        if (storageGranted) viewModel.load(uri)
        setContent {
            KodexTheme(paintSystemBars = false) {
                if (storageGranted) {
                    val state by viewModel.state.collectAsStateWithLifecycle()
                    LaunchedEffect(state.leaveForGit) { if (state.leaveForGit) showGit() }
                    ZipApplySheet(state, viewModel, onClose = ::finishAndRemoveTask)
                } else {
                    ZipSheetFrame(busy = false, onClose = ::finishAndRemoveTask) {
                        Column(
                            Modifier.fillMaxWidth().padding(32.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Text(stringResource(R.string.zip_need_storage))
                            Button(onClick = { permission.openSettings(this@ZipApplyActivity) }) {
                                Text(stringResource(R.string.zip_grant))
                            }
                        }
                    }
                }
            }
        }
        pendingUri = uri
    }

    private var pendingUri: Uri? = null

    private fun showGit() {
        startActivity(
            Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
        )
        finishAndRemoveTask()
    }

    /** Leaving the sheet closes it for good: no card in Recents, and no stale zip on the next share. */
    override fun onStop() {
        super.onStop()
        // Stay alive for rotation, the storage-permission trip and a write still in progress.
        if (!isChangingConfigurations && !isFinishing && storageGranted && !viewModel.state.value.busy) {
            finishAndRemoveTask()
        }
    }

    override fun onResume() {
        super.onResume()
        val uri = pendingUri ?: return
        storageGranted = (application as KodexApp).container.storagePermission.isGranted()
        if (storageGranted) viewModel.load(uri)
    }
}
