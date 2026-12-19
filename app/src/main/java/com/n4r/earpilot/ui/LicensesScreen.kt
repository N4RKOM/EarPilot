package com.n4r.earpilot.ui

import android.content.ActivityNotFoundException
import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import com.n4r.earpilot.R

private const val GPL_URL = "https://www.gnu.org/licenses/gpl-3.0.html"
private const val APACHE_URL = "https://www.apache.org/licenses/LICENSE-2.0"
private const val OSM_COPYRIGHT_URL = "https://www.openstreetmap.org/copyright"

private data class Library(val name: String, val owner: String)

/** Every library shipped in the release build; all of them are Apache License 2.0. */
private val libraries = listOf(
    Library("AndroidX (Core, Activity, Lifecycle, Navigation)", "Android Open Source Project"),
    Library("Jetpack Compose and Material 3", "Android Open Source Project"),
    Library("Dagger Hilt", "The Dagger Authors"),
    Library("kotlinx.coroutines", "JetBrains s.r.o. and contributors"),
    Library("Timber", "Jake Wharton"),
    Library("osmdroid", "osmdroid contributors"),
)

@Composable
internal fun LicensesPage() {
    val context = LocalContext.current
    val open = { url: String ->
        try {
            context.startActivity(Intent(Intent.ACTION_VIEW, url.toUri()))
        } catch (_: ActivityNotFoundException) {
            // No browser installed: the license text is also shipped in the repository.
        }
    }
    LicensesContent(
        onOpenGpl = { open(GPL_URL) },
        onOpenApache = { open(APACHE_URL) },
        onOpenMapCopyright = { open(OSM_COPYRIGHT_URL) },
    )
}

@Composable
internal fun LicensesContent(
    onOpenGpl: () -> Unit,
    onOpenApache: () -> Unit,
    onOpenMapCopyright: () -> Unit,
) {
    LazyColumn(
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        item { SettingsSectionTitle(stringResource(R.string.licenses_app_title)) }
        item {
            RlmeSegmentedGroup {
                item {
                    LicenseRow(
                        stringResource(R.string.app_name),
                        stringResource(R.string.licenses_app_detail),
                    )
                }
                item {
                    SettingsNavigationRow(
                        icon = Symbols.Info,
                        title = stringResource(R.string.licenses_full_text),
                        description = stringResource(R.string.licenses_full_text_detail),
                        onClick = onOpenGpl,
                    )
                }
            }
        }
        item { SettingsSectionTitle(stringResource(R.string.licenses_libraries_title)) }
        item {
            RlmeSegmentedGroup {
                libraries.forEach { library ->
                    item { LicenseRow(library.name, "${library.owner} · Apache License 2.0") }
                }
                item {
                    SettingsNavigationRow(
                        icon = Symbols.Info,
                        title = stringResource(R.string.licenses_apache_text),
                        description = stringResource(R.string.licenses_apache_text_detail),
                        onClick = onOpenApache,
                    )
                }
            }
        }
        item { SettingsSectionTitle(stringResource(R.string.licenses_map_title)) }
        item {
            RlmeSegmentedGroup {
                item {
                    SettingsNavigationRow(
                        icon = Symbols.Map,
                        title = stringResource(R.string.licenses_map_data),
                        description = stringResource(R.string.licenses_map_data_detail),
                        onClick = onOpenMapCopyright,
                    )
                }
            }
        }
        item {
            Text(
                stringResource(R.string.licenses_warranty),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
        }
    }
}

@Composable
private fun LicenseRow(title: String, detail: String) {
    ListItem(
        colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        headlineContent = { Text(title) },
        supportingContent = { Text(detail) },
        leadingContent = { Icon(Symbols.Inventory2, null) },
    )
}
