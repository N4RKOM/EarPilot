package com.n4r.earpilot.ui

import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.ButtonDefaults
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.n4r.earpilot.R
import com.n4r.earpilot.viewmodel.MainViewModel
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
@Composable
internal fun LogsPage(vm: MainViewModel) {
    val logs by vm.logs.collectAsStateWithLifecycle()
    val showRawLogs by vm.showRawLogs.collectAsStateWithLifecycle()
    val visibleLogs = if (showRawLogs) logs else logs.filterNot { it.direction == "RX" || it.direction == "TX" }
    val context = LocalContext.current
    val resources = LocalResources.current
    var pendingExport by remember { mutableStateOf<String?>(null) }
    var confirmExport by rememberSaveable { mutableStateOf(false) }
    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        val text = pendingExport
        if (uri != null && text != null) {
            val result = runCatching {
                context.contentResolver.openOutputStream(uri)?.bufferedWriter()?.use { it.write(text) }
                    ?: error(resources.getString(R.string.logs_export_open_error))
            }
            Toast.makeText(
                context,
                resources.getString(if (result.isSuccess) R.string.logs_export_saved else R.string.logs_export_failed),
                Toast.LENGTH_SHORT,
            ).show()
        }
        pendingExport = null
    }
    if (confirmExport) {
        AlertDialog(
            onDismissRequest = { confirmExport = false },
            icon = { Icon(Symbols.PrivacyTip, null) },
            title = { Text(stringResource(R.string.logs_export_title)) },
            text = { Text(stringResource(R.string.logs_export_detail)) },
            confirmButton = {
                Button(onClick = {
                    confirmExport = false
                    pendingExport = vm.exportLogs()
                    val timestamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"))
                    exportLauncher.launch("rlme-diagnostics-$timestamp.txt")
                },
                    shapes = ButtonDefaults.shapes(),) { Text(stringResource(R.string.action_choose_file)) }
            },
            dismissButton = {
                TextButton(onClick = { confirmExport = false }, shapes = ButtonDefaults.shapes()) { Text(stringResource(R.string.action_cancel)) }
            },
        )
    }
    Column {
        RlmeToggleRow(
            title = stringResource(R.string.logs_show_raw),
            description = stringResource(R.string.logs_show_raw_detail),
            checked = showRawLogs,
            onCheckedChange = vm::setShowRawLogs,
            modifier = Modifier.padding(horizontal = 16.dp),
        )
        Row(Modifier.padding(16.dp).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.logs_title), style = MaterialTheme.typography.headlineSmall, modifier = Modifier.weight(1f))
            IconButton(
                onClick = { confirmExport = true },
                enabled = logs.isNotEmpty(),
                shapes = IconButtonDefaults.shapes(),
            ) { Icon(Symbols.SaveAlt, stringResource(R.string.logs_export)) }
            TextButton(vm::clearLogs, shapes = ButtonDefaults.shapes()) { Text(stringResource(R.string.action_clear)) }
        }
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (visibleLogs.isEmpty()) item { EmptyState(stringResource(R.string.logs_empty), stringResource(R.string.logs_empty_detail)) }
            items(visibleLogs.asReversed()) { entry ->
                Surface(color = when (entry.direction) { "ERROR" -> MaterialTheme.colorScheme.errorContainer; "RX" -> MaterialTheme.colorScheme.tertiaryContainer; "TX" -> MaterialTheme.colorScheme.secondaryContainer; else -> MaterialTheme.colorScheme.surfaceContainer }, shape = MaterialTheme.shapes.small) {
                    Row(Modifier.padding(10.dp)) { Text(entry.time, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.labelSmall); Spacer(Modifier.width(8.dp)); Text(entry.direction, style = MaterialTheme.typography.labelSmallEmphasized); Spacer(Modifier.width(8.dp)); Text(entry.message, fontFamily = if (entry.direction == "RX") FontFamily.Monospace else FontFamily.Default, style = MaterialTheme.typography.bodySmall) }
                }
            }
        }
    }
}

@Composable internal fun EmptyState(title: String, detail: String) = Column(Modifier.fillMaxWidth().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) { Icon(Symbols.Info, null, Modifier.size(40.dp), tint = MaterialTheme.colorScheme.primary); Text(title, style = MaterialTheme.typography.titleLarge); Text(detail, color = MaterialTheme.colorScheme.onSurfaceVariant) }
