package com.mamre.billing.ui.admin

import android.content.ActivityNotFoundException
import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mamre.billing.data.export.EXPORT_WARNING
import com.mamre.billing.data.export.ExportShare
import com.mamre.billing.data.export.ExportState
import com.mamre.billing.data.export.ExportViewModel
import com.mamre.billing.domain.export.lastExportLabel
import com.mamre.billing.ui.DataLabelChip
import com.mamre.billing.ui.components.AppCard
import com.mamre.billing.ui.components.AppTopBar
import com.mamre.billing.ui.components.PrimaryButton
import com.mamre.billing.ui.theme.Spacing
import java.time.ZoneId
import java.util.Locale

// Admin > Settings > Export (Doc 2 s5.3, s6; Doc 1 A-27): writes the files to the cache folder and opens the Android share sheet.
// The Owner is told first that the files have no password and hold customer data.

/** The app cannot see whether the phone's backup is on or when it last ran, so the text says what is needed and promises nothing. */
const val AUTOMATIC_BACKUP_TEXT =
    "Android can also copy this app's data to the phone's Google account, about once a day, when the phone is idle and on Wi-Fi. " +
        "It needs a Google account on the phone, a screen lock, and Backup turned on in the phone's settings."

@Composable
fun ExportScreen(onBack: () -> Unit, viewModel: ExportViewModel = hiltViewModel()) {
    val state by viewModel.ui.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val lastExportAt by viewModel.lastExportAt.collectAsStateWithLifecycle()
    var shareProblem by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(state) {
        val ready = state as? ExportState.Ready ?: return@LaunchedEffect
        // The files and the manifest are written; the export is recorded only when the share sheet is really launched.
        try {
            context.startActivity(Intent.createChooser(ExportShare.intent(context, ready.files), "Share the export"))
            shareProblem = null
            viewModel.shareLaunched()
        } catch (e: ActivityNotFoundException) {
            shareProblem = "No app on this phone can receive the files."
            viewModel.shareNotLaunched()
        }
    }
    ExportContent(
        state = state,
        shareProblem = shareProblem,
        onBack = onBack,
        onExport = { viewModel.export() },
        lastExport = lastExportLabel(lastExportAt, Locale.getDefault(), ZoneId.systemDefault()),
    )
}

@Composable
fun ExportContent(
    state: ExportState,
    shareProblem: String?,
    onBack: () -> Unit,
    onExport: () -> Unit,
    lastExport: String = lastExportLabel(null, Locale.getDefault(), ZoneId.systemDefault()),
) {
    Column(Modifier.fillMaxSize()) {
        AppTopBar(title = "Export", onBack = onBack, actions = { DataLabelChip() })
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(Spacing.lg),
            verticalArrangement = Arrangement.spacedBy(Spacing.md),
        ) {
            AppCard(containerColor = MaterialTheme.colorScheme.errorContainer) {
                Text("Before you share", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onErrorContainer)
                Text(EXPORT_WARNING, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onErrorContainer)
            }
            Text(
                "Two files are made: an Excel file with your bills, payments, customers and balances, and a zip file with the complete data. " +
                    "Keep both. They stay on this phone until you choose where to send them, for example Google Drive.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(lastExport, style = MaterialTheme.typography.titleMedium)
            AppCard {
                Text("Automatic backup", style = MaterialTheme.typography.titleMedium)
                Text(AUTOMATIC_BACKUP_TEXT, style = MaterialTheme.typography.bodyMedium)
            }
            (state as? ExportState.Failed)?.let { Text(it.message, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error) }
            shareProblem?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error) }
            PrimaryButton(
                if (state is ExportState.Working) "Making the files..." else "Export and share",
                onClick = onExport,
                enabled = state !is ExportState.Working,
            )
        }
    }
}
