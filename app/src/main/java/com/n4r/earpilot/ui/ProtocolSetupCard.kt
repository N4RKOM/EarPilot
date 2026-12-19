@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package com.n4r.earpilot.ui

import androidx.compose.material3.ButtonDefaults
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.n4r.earpilot.R
import com.n4r.earpilot.viewmodel.ProtocolSetupState

@Composable
internal fun ProtocolSetupCard(
    state: ProtocolSetupState,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val failed = state as? ProtocolSetupState.Failed
    Card(
        modifier = modifier
            .fillMaxWidth()
            .semantics { liveRegion = LiveRegionMode.Polite }
            .testTag("protocol_setup_card"),
        shape = MaterialTheme.shapes.extraLarge,
        colors = CardDefaults.cardColors(
            containerColor = if (failed != null) {
                MaterialTheme.colorScheme.errorContainer
            } else {
                MaterialTheme.colorScheme.secondaryContainer
            },
        ),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                when (state) {
                    ProtocolSetupState.Detecting -> {
                        val description = stringResource(R.string.protocol_setup_progress_accessibility)
                        LoadingIndicator(
                            modifier = Modifier.size(32.dp).semantics {
                                contentDescription = description
                            },
                        )
                    }
                    is ProtocolSetupState.Failed -> Icon(
                        Symbols.ErrorOutline,
                        contentDescription = null,
                        modifier = Modifier.size(32.dp),
                    )
                    else -> Icon(
                        Symbols.AutoAwesome,
                        contentDescription = null,
                        modifier = Modifier.size(32.dp),
                    )
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = stringResource(
                            when (state) {
                                ProtocolSetupState.Detecting -> R.string.protocol_setup_detecting_title
                                is ProtocolSetupState.Failed -> R.string.protocol_setup_failed_title
                                else -> R.string.protocol_setup_idle_title
                            },
                        ),
                        style = MaterialTheme.typography.titleLarge,
                    )
                    Text(
                        text = failed?.message?.let { stringResource(it.stringRes) }
                            ?: stringResource(
                                if (state is ProtocolSetupState.Detecting) {
                                    R.string.protocol_setup_detecting_detail
                                } else {
                                    R.string.protocol_setup_idle_detail
                                },
                            ),
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (failed != null) {
                            MaterialTheme.colorScheme.onErrorContainer
                        } else {
                            MaterialTheme.colorScheme.onSecondaryContainer
                        },
                    )
                }
            }
            if (state is ProtocolSetupState.Idle || state is ProtocolSetupState.Failed) {
                FilledTonalButton(
                    onClick = onRetry,
                    modifier = Modifier.fillMaxWidth().testTag("protocol_setup_retry"),
                    shapes = ButtonDefaults.shapes(),
                ) {
                    Icon(Symbols.AutoAwesome, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.protocol_setup_retry))
                }
            }
        }
    }
}
