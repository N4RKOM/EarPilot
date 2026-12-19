package com.n4r.earpilot.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.n4r.earpilot.BuildConfig
import com.n4r.earpilot.R
import com.n4r.earpilot.protocol.headsetFirmware
import com.n4r.earpilot.transport.ProtocolFamily
import com.n4r.earpilot.viewmodel.MainViewModel

@Composable
internal fun AboutPage(vm: MainViewModel, openLicenses: () -> Unit = {}) {
    val context = LocalContext.current
    val uiPreferences by UiPreferences.state.collectAsStateWithLifecycle()
    val devices by vm.devices.collectAsStateWithLifecycle()
    val rememberedAddress by vm.rememberedDeviceAddress.collectAsStateWithLifecycle()
    val headsetState by vm.tlState.collectAsStateWithLifecycle()
    val protocolFamily by vm.protocolFamily.collectAsStateWithLifecycle()
    val appName = stringResource(R.string.app_name)
    val versionCopied = stringResource(R.string.about_version_copied)
    val reportCopied = stringResource(R.string.about_report_copied)
    AboutContent(
        showProtocols = uiPreferences.advancedMode,
        onCopyVersion = {
            context.copyText(appName, "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})", versionCopied)
        },
        onCopyReport = {
            val report = AboutReport(
                appName = appName,
                versionName = BuildConfig.VERSION_NAME,
                versionCode = BuildConfig.VERSION_CODE,
                buildType = BuildConfig.BUILD_TYPE,
                androidRelease = Build.VERSION.RELEASE,
                sdkInt = Build.VERSION.SDK_INT,
                phoneManufacturer = Build.MANUFACTURER,
                phoneModel = Build.MODEL,
                headsetName = devices.firstOrNull { it.address.equals(rememberedAddress, ignoreCase = true) }?.name,
                headsetFirmware = headsetState.firmwareVersions.headsetFirmware()
                    .takeIf { protocolFamily == ProtocolFamily.TL_OPPO_V1 },
                protocol = protocolFamily.title.takeIf { protocolFamily != ProtocolFamily.UNKNOWN },
            )
            context.copyText(appName, report.format(), reportCopied)
        },
        onOpenLicenses = openLicenses,
        onOpenAppInfo = {
            context.startActivity(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)),
            )
        },
    )
}

@Composable
internal fun AboutContent(
    showProtocols: Boolean,
    onCopyVersion: () -> Unit,
    onCopyReport: () -> Unit,
    onOpenAppInfo: () -> Unit,
    onOpenLicenses: () -> Unit = {},
) {
    LazyColumn(
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        item { AboutHeader(onCopyVersion) }
        item { SettingsSectionTitle(stringResource(R.string.about_compat_title)) }
        item {
            RlmeSegmentedGroup {
                item {
                    AboutRow(
                        Symbols.Headphones,
                        stringResource(R.string.about_compat_realme),
                        stringResource(R.string.about_compat_realme_detail),
                    )
                }
                item {
                    AboutRow(
                        Symbols.DevicesOther,
                        stringResource(R.string.about_compat_other),
                        stringResource(R.string.about_compat_other_detail),
                    )
                }
            }
        }
        if (showProtocols) {
            item { SettingsSectionTitle(stringResource(R.string.about_transports)) }
            item {
                RlmeCard(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        InfoRow("TL / OPPOv1", stringResource(R.string.about_control_diagnostics))
                        InfoRow("WM / SimpleSpp", stringResource(R.string.about_passive_diagnostics))
                        InfoRow("LD / Airoha RACE", stringResource(R.string.about_passive_diagnostics))
                        InfoRow("BLE", stringResource(R.string.about_gatt))
                    }
                }
            }
        }
        item { SettingsSectionTitle(stringResource(R.string.about_privacy_title)) }
        item {
            RlmeSegmentedGroup {
                item {
                    AboutRow(
                        Symbols.NoAccounts,
                        stringResource(R.string.about_privacy_account),
                        stringResource(R.string.about_privacy_account_detail),
                    )
                }
                item {
                    AboutRow(
                        Symbols.Public,
                        stringResource(R.string.about_privacy_network),
                        stringResource(R.string.about_privacy_network_detail),
                    )
                }
                item {
                    AboutRow(
                        Symbols.VerifiedUser,
                        stringResource(R.string.about_privacy_commands),
                        stringResource(R.string.about_privacy_commands_detail),
                    )
                }
                item {
                    AboutRow(
                        Symbols.CloudOff,
                        stringResource(R.string.about_privacy_backup),
                        stringResource(R.string.backup_privacy_note),
                    )
                }
            }
        }
        item { SettingsSectionTitle(stringResource(R.string.about_background_title)) }
        item {
            RlmeSegmentedGroup {
                item {
                    AboutRow(
                        Symbols.BluetoothConnected,
                        stringResource(R.string.about_background_connection),
                        stringResource(R.string.about_background_connection_detail),
                    )
                }
                item {
                    AboutRow(
                        Symbols.Schedule,
                        stringResource(R.string.about_background_battery),
                        stringResource(R.string.about_background_battery_detail),
                    )
                }
            }
        }
        item { SettingsSectionTitle(stringResource(R.string.about_actions_title)) }
        item {
            RlmeSegmentedGroup {
                item {
                    AboutRow(
                        Symbols.ContentCopy,
                        stringResource(R.string.about_copy_report),
                        stringResource(R.string.about_copy_report_detail),
                        onClick = onCopyReport,
                    )
                }
                item {
                    SettingsNavigationRow(
                        icon = Symbols.AppSettingsAlt,
                        title = stringResource(R.string.about_app_info),
                        description = stringResource(R.string.about_app_info_detail),
                        onClick = onOpenAppInfo,
                    )
                }
                item {
                    SettingsNavigationRow(
                        icon = Symbols.Inventory2,
                        title = stringResource(R.string.about_licenses),
                        description = stringResource(R.string.about_licenses_detail),
                        onClick = onOpenLicenses,
                    )
                }
            }
        }
        item {
            Text(
                stringResource(R.string.about_disclaimer),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
        }
    }
}

@Composable
private fun AboutHeader(onCopyVersion: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().padding(top = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        // The launcher foreground is drawn on a 108dp canvas with a 72dp visible area, so it is
        // scaled up by 108/72 inside the clip to match the home screen icon.
        Box(
            Modifier
                .padding(bottom = 8.dp)
                .size(96.dp)
                .clip(CircleShape)
                .background(colorResource(R.color.launcher_background)),
            contentAlignment = Alignment.Center,
        ) {
            Image(painterResource(R.drawable.ic_launcher_foreground), null, Modifier.requiredSize(144.dp))
        }
        Text(
            stringResource(R.string.app_name),
            style = MaterialTheme.typography.headlineMediumEmphasized,
        )
        Text(
            stringResource(R.string.about_version, BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier
                .clip(MaterialTheme.shapes.small)
                .clickable(onClick = onCopyVersion)
                .padding(horizontal = 8.dp, vertical = 4.dp),
        )
    }
}

@Composable
private fun AboutRow(
    icon: ImageVector,
    title: String,
    detail: String,
    onClick: (() -> Unit)? = null,
) {
    ListItem(
        colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        headlineContent = { Text(title) },
        supportingContent = { Text(detail) },
        leadingContent = { Icon(icon, null) },
        modifier = if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier,
    )
}

/**
 * Stock Android 13+ confirms copies itself, but some skins (HyperOS among them) show nothing,
 * so the toast is always shown.
 */
private fun Context.copyText(label: String, text: String, confirmation: String) {
    getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText(label, text))
    Toast.makeText(this, confirmation, Toast.LENGTH_SHORT).show()
}
