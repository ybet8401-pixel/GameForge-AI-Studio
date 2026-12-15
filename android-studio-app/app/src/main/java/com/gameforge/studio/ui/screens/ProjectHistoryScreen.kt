package com.gameforge.studio.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.gameforge.studio.ui.components.SectionHeader
import com.gameforge.studio.ui.components.SecondaryActionButton
import com.gameforge.studio.ui.components.StudioSurfaceCard
import com.gameforge.studio.ui.state.StudioViewModel
import com.gameforge.studio.ui.theme.StudioLayoutMetrics

@Composable
fun ProjectHistoryScreen(
    viewModel: StudioViewModel,
    layout: StudioLayoutMetrics
) {
    val ui by viewModel.uiState.collectAsState()

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = layout.screenPadding,
            end = layout.screenPadding,
            top = 12.dp,
            bottom = 28.dp
        ),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            SectionHeader(
                title = "Version History & Rollback",
                subtitle = "On-disk snapshots for ${ui.activeProject?.name ?: "active project"}"
            )
        }

        if (ui.snapshots.isEmpty()) {
            item {
                StudioSurfaceCard(padding = layout.cardPadding) {
                    Text(
                        text = "No snapshots recorded yet. Every AI generation, incremental edit, and Code Editor save automatically records a restorable version.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        } else {
            items(ui.snapshots, key = { it.versionId }) { snap ->
                StudioSurfaceCard(padding = layout.cardPadding) {
                    Text(
                        text = snap.versionId,
                        style = MaterialTheme.typography.titleSmall,
                        fontFamily = FontFamily.Monospace
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(snap.prompt, style = MaterialTheme.typography.bodyMedium)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "Changed: ${snap.changedFiles.joinToString(", ").ifBlank { snap.summary }}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(10.dp))
                    SecondaryActionButton(
                        text = "Rollback to this Version",
                        icon = Icons.Rounded.Restore,
                        onClick = { viewModel.rollbackToVersion(snap.versionId) }
                    )
                }
            }
        }
    }
}
