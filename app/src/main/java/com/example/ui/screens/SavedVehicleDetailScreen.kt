package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.EditNote
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.model.SavedVehicle
import com.example.model.SimilarVehicle
import com.example.ui.components.SaveOrEditNoteDialog
import com.example.ui.components.VehicleSpecSheet
import com.example.ui.theme.ElectricCyan

@Composable
fun SavedVehicleDetailScreen(
    vehicle: SavedVehicle?,
    onBack: () -> Unit,
    onToggleStarred: (SavedVehicle) -> Unit,
    onUpdateNote: (String, String) -> Unit,
    onDelete: (SavedVehicle) -> Unit,
    onInspectSimilar: (SimilarVehicle) -> Unit,
    modifier: Modifier = Modifier
) {
    if (vehicle == null) {
        Column(
            modifier = modifier
                .fillMaxSize()
                .padding(24.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text("Vehicle not found.", style = MaterialTheme.typography.titleLarge)
            Spacer(modifier = Modifier.height(12.dp))
            TextButton(onClick = onBack) {
                Text("Back to Garage")
            }
        }
        return
    }

    var showEditNoteDialog by remember { mutableStateOf(false) }

    if (showEditNoteDialog) {
        SaveOrEditNoteDialog(
            title = "Edit Note",
            initialNote = vehicle.userNote,
            confirmLabel = "Save Note",
            onConfirm = { updated ->
                showEditNoteDialog = false
                onUpdateNote(vehicle.id, updated)
            },
            onDismiss = { showEditNoteDialog = false }
        )
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .widthIn(max = 640.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            IconButton(
                onClick = onBack,
                modifier = Modifier.testTag("detail_back_button")
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                    contentDescription = "Back to Garage"
                )
            }

            Text(
                text = vehicle.displayTitle,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f)
            )

            Row {
                IconButton(
                    onClick = { onToggleStarred(vehicle) },
                    modifier = Modifier.testTag("detail_star_button")
                ) {
                    Icon(
                        imageVector = if (vehicle.starred) Icons.Filled.Star else Icons.Outlined.StarBorder,
                        contentDescription = "Toggle star",
                        tint = if (vehicle.starred) ElectricCyan else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                IconButton(
                    onClick = {
                        onDelete(vehicle)
                        onBack()
                    },
                    modifier = Modifier.testTag("detail_delete_button")
                ) {
                    Icon(
                        imageVector = Icons.Outlined.DeleteOutline,
                        contentDescription = "Delete vehicle",
                        tint = MaterialTheme.colorScheme.error
                    )
                }
            }
        }

        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Personal Note Card
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "PERSONAL NOTE",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = vehicle.userNote.ifBlank { "No note added yet." },
                            style = MaterialTheme.typography.bodyMedium,
                            color = if (vehicle.userNote.isBlank()) {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            } else {
                                MaterialTheme.colorScheme.onSurface
                            }
                        )
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    IconButton(
                        onClick = { showEditNoteDialog = true },
                        modifier = Modifier.testTag("edit_note_button")
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.EditNote,
                            contentDescription = "Edit personal note",
                            tint = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            }

            VehicleSpecSheet(
                vehicle = vehicle.toDetectedVehicle(),
                onSimilarVehicleClick = onInspectSimilar
            )
        }
    }
}
