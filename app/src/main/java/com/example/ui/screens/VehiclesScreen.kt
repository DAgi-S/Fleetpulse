package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.BatteryStd
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.outlined.DirectionsCar
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.model.Fleet
import com.example.data.model.TrackingSessionState
import com.example.data.model.Vehicle
import com.example.data.model.VehicleStatus
import com.example.ui.components.NoFleetOnboardingCard
import com.example.ui.components.StatusPill
import com.example.ui.components.TelemetryStatTile
import com.example.ui.components.formatTimeAgo
import com.example.ui.components.statusColor
import com.example.ui.components.vehicleTypeIcon
import com.example.ui.theme.AlertCoral
import com.example.ui.theme.TelemetryAmber
import java.util.Locale

@Composable
fun VehiclesScreen(
    activeFleet: Fleet?,
    vehicles: List<Vehicle>,
    trackingState: TrackingSessionState,
    onCreateFleet: () -> Unit,
    onJoinFleet: () -> Unit,
    onAddVehicle: () -> Unit,
    onEditVehicle: (Vehicle) -> Unit,
    onDeleteVehicle: (Vehicle) -> Unit,
    onViewOnMap: (Vehicle) -> Unit,
    onToggleBroadcast: (Vehicle) -> Unit
) {
    var searchQuery by remember { mutableStateOf("") }
    var vehicleToDelete by remember { mutableStateOf<Vehicle?>(null) }

    val filtered = remember(vehicles, searchQuery) {
        val q = searchQuery.trim().lowercase()
        if (q.isEmpty()) vehicles
        else vehicles.filter {
            it.name.lowercase().contains(q) ||
                it.plateNumber.lowercase().contains(q) ||
                it.driverName.lowercase().contains(q)
        }
    }

    if (activeFleet == null) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .padding(20.dp),
            contentAlignment = Alignment.Center
        ) {
            NoFleetOnboardingCard(
                onCreateFleet = onCreateFleet,
                onJoinFleet = onJoinFleet
            )
        }
        return
    }

    Scaffold(
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = onAddVehicle,
                icon = { Icon(Icons.Filled.Add, contentDescription = null) },
                text = { Text("Add Vehicle") },
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
                modifier = Modifier.testTag("vehicles_add_fab")
            )
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentAlignment = Alignment.TopCenter
        ) {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 760.dp),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 96.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                item {
                    Column {
                        Text(
                            text = "Fleet Vehicles",
                            style = MaterialTheme.typography.headlineMedium
                        )
                        Text(
                            text = "${activeFleet.name} · ${vehicles.size}/50 units registered",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(Modifier.height(14.dp))

                        // Summary Strip
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            val moving = vehicles.count { it.effectiveStatus == VehicleStatus.MOVING }
                            val idle = vehicles.count { it.effectiveStatus == VehicleStatus.IDLE }
                            val offline = vehicles.count { it.effectiveStatus == VehicleStatus.OFFLINE }
                            TelemetryStatTile(
                                label = "Moving",
                                value = moving.toString(),
                                valueColor = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.weight(1f)
                            )
                            TelemetryStatTile(
                                label = "Idle",
                                value = idle.toString(),
                                valueColor = TelemetryAmber,
                                modifier = Modifier.weight(1f)
                            )
                            TelemetryStatTile(
                                label = "Offline",
                                value = offline.toString(),
                                valueColor = AlertCoral,
                                modifier = Modifier.weight(1f)
                            )
                        }

                        if (vehicles.isNotEmpty()) {
                            Spacer(Modifier.height(12.dp))
                            OutlinedTextField(
                                value = searchQuery,
                                onValueChange = { searchQuery = it },
                                placeholder = { Text("Search name, plate, or driver") },
                                leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                                singleLine = true,
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("vehicles_search_input")
                            )
                        }
                    }
                }

                if (vehicles.isEmpty()) {
                    item {
                        Surface(
                            color = MaterialTheme.colorScheme.surface,
                            shape = MaterialTheme.shapes.large,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(28.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Icon(
                                    Icons.Outlined.DirectionsCar,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(44.dp)
                                )
                                Spacer(Modifier.height(12.dp))
                                Text("Add your first vehicle", style = MaterialTheme.typography.titleMedium)
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    "Register cars, vans, trucks, or bikes. Then bind any phone to stream live GPS straight to your map and laptop.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                } else {
                    items(filtered, key = { it.id }) { vehicle ->
                        val isBroadcastingThis =
                            trackingState.active && trackingState.vehicleId == vehicle.id
                        VehicleCard(
                            vehicle = vehicle,
                            isBroadcastingThis = isBroadcastingThis,
                            onEdit = { onEditVehicle(vehicle) },
                            onDelete = { vehicleToDelete = vehicle },
                            onViewOnMap = { onViewOnMap(vehicle) },
                            onToggleBroadcast = { onToggleBroadcast(vehicle) }
                        )
                    }
                }
            }
        }
    }

    vehicleToDelete?.let { target ->
        AlertDialog(
            onDismissRequest = { vehicleToDelete = null },
            title = { Text("Remove ${target.name}?") },
            text = { Text("This deletes the vehicle record from ${activeFleet.name}.") },
            confirmButton = {
                Button(
                    onClick = {
                        onDeleteVehicle(target)
                        vehicleToDelete = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = AlertCoral)
                ) {
                    Text("Remove", color = Color.White)
                }
            },
            dismissButton = {
                TextButton(onClick = { vehicleToDelete = null }) { Text("Cancel") }
            }
        )
    }
}

@Composable
private fun VehicleCard(
    vehicle: Vehicle,
    isBroadcastingThis: Boolean,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onViewOnMap: () -> Unit,
    onToggleBroadcast: () -> Unit
) {
    var menuExpanded by remember { mutableStateOf(false) }

    Surface(
        color = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(20.dp),
        border = BorderStroke(
            width = if (isBroadcastingThis) 1.5.dp else 1.dp,
            color = if (isBroadcastingThis) MaterialTheme.colorScheme.primary
            else MaterialTheme.colorScheme.outlineVariant
        ),
        tonalElevation = 2.dp,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("vehicle_card_${vehicle.id}")
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Surface(
                    color = statusColor(vehicle.effectiveStatus).copy(alpha = 0.14f),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.size(48.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = vehicleTypeIcon(vehicle.typeEnum),
                            contentDescription = null,
                            tint = statusColor(vehicle.effectiveStatus),
                            modifier = Modifier.size(26.dp)
                        )
                    }
                }
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = vehicle.name,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = buildString {
                            append(vehicle.typeEnum.label)
                            if (vehicle.plateNumber.isNotBlank()) append(" · ${vehicle.plateNumber}")
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                StatusPill(vehicle.effectiveStatus)
                Box {
                    IconButton(onClick = { menuExpanded = true }) {
                        Icon(Icons.Filled.MoreVert, contentDescription = "Vehicle options")
                    }
                    DropdownMenu(
                        expanded = menuExpanded,
                        onDismissRequest = { menuExpanded = false }
                    ) {
                        DropdownMenuItem(
                            text = { Text("Edit details") },
                            leadingIcon = { Icon(Icons.Filled.Edit, contentDescription = null) },
                            onClick = { menuExpanded = false; onEdit() }
                        )
                        DropdownMenuItem(
                            text = { Text("Remove vehicle", color = AlertCoral) },
                            leadingIcon = { Icon(Icons.Filled.DeleteOutline, contentDescription = null, tint = AlertCoral) },
                            onClick = { menuExpanded = false; onDelete() }
                        )
                    }
                }
            }

            Spacer(Modifier.height(12.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                TelemetryStatTile(
                    label = "Speed",
                    value = String.format(Locale.US, "%.0f km/h", vehicle.speedKmh),
                    modifier = Modifier.weight(1f)
                )
                TelemetryStatTile(
                    label = "Last Seen",
                    value = formatTimeAgo(vehicle.lastPingMs),
                    modifier = Modifier.weight(1f)
                )
                TelemetryStatTile(
                    label = "Pings",
                    value = vehicle.pingCount.toString(),
                    modifier = Modifier.weight(0.8f)
                )
            }

            Spacer(Modifier.height(10.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Driver: ${vehicle.driverName.ifBlank { "Unassigned" }}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (vehicle.batteryPct >= 0) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(
                            Icons.Filled.BatteryStd,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = "${vehicle.batteryPct}%",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            Spacer(Modifier.height(12.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = onViewOnMap,
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                ) {
                    Icon(Icons.Filled.Map, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Track")
                }
                Button(
                    onClick = onToggleBroadcast,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (isBroadcastingThis) AlertCoral else MaterialTheme.colorScheme.primary,
                        contentColor = if (isBroadcastingThis) Color.White else MaterialTheme.colorScheme.onPrimary
                    ),
                    modifier = Modifier
                        .weight(1.3f)
                        .height(48.dp)
                ) {
                    Icon(
                        imageVector = if (isBroadcastingThis) Icons.Filled.Stop else Icons.Filled.PlayArrow,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(if (isBroadcastingThis) "Stop" else "Broadcast")
                }
            }
        }
    }
}
