package com.example.ui.screens

import android.Manifest
import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.graphics.drawable.BitmapDrawable
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.FilterCenterFocus
import androidx.compose.material.icons.filled.GpsFixed
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Route
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.data.model.Fleet
import com.example.data.model.TrackPoint
import com.example.data.model.TrackingSessionState
import com.example.data.model.Vehicle
import com.example.data.model.VehicleStatus
import com.example.service.LocationTrackingService
import com.example.ui.MapFilter
import com.example.ui.components.NoFleetOnboardingCard
import com.example.ui.components.StatusPill
import com.example.ui.components.TelemetryStatTile
import com.example.ui.components.formatTimeAgo
import com.example.ui.components.statusColor
import com.example.ui.components.vehicleTypeIcon
import com.example.ui.theme.AlertCoral
import com.example.ui.theme.RouteBlue
import com.example.ui.theme.TelemetryAmber
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.BoundingBox
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.Polyline
import java.util.Locale

@Composable
fun LiveMapScreen(
    activeFleet: Fleet?,
    allVehicles: List<Vehicle>,
    filteredVehicles: List<Vehicle>,
    selectedVehicle: Vehicle?,
    selectedTracks: List<TrackPoint>,
    showRouteTrail: Boolean,
    mapFilter: MapFilter,
    trackingState: TrackingSessionState,
    pingIntervalSec: Long,
    webhookEnabled: Boolean,
    webhookUrl: String,
    webhookSecret: String,
    onSelectVehicle: (String?) -> Unit,
    onSetFilter: (MapFilter) -> Unit,
    onToggleRouteTrail: () -> Unit,
    onCreateFleet: () -> Unit,
    onJoinFleet: () -> Unit,
    onAddVehicle: () -> Unit,
    onSendSingleFix: (Vehicle, Double, Double, Double, Double, Double, Int) -> Unit,
    onNotify: (String) -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val isDarkMap = MaterialTheme.colorScheme.background.luminance() < 0.4f
    val primaryArgb = MaterialTheme.colorScheme.primary.toArgb()
    val routeBlueArgb = RouteBlue.toArgb()
    val amberArgb = TelemetryAmber.toArgb()
    val coralArgb = AlertCoral.toArgb()

    var pendingBroadcastVehicle by remember { mutableStateOf<Vehicle?>(null) }
    var pendingSingleFixVehicle by remember { mutableStateOf<Vehicle?>(null) }
    var mapViewRef by remember { mutableStateOf<MapView?>(null) }
    var didInitialCenter by remember(activeFleet?.id) { mutableStateOf(false) }

    val startServiceForVehicle: (Vehicle) -> Unit = { vehicle ->
        val fleet = activeFleet
        if (fleet != null) {
            LocationTrackingService.start(
                context = context,
                fleetId = fleet.id,
                vehicleId = vehicle.id,
                vehicleName = vehicle.name,
                intervalSec = pingIntervalSec,
                webhookEnabled = webhookEnabled,
                webhookUrl = webhookUrl,
                webhookSecret = webhookSecret
            )
            onNotify("Broadcasting live GPS as ${vehicle.name}")
        }
    }

    @SuppressLint("MissingPermission")
    val fetchAndSendSingleFix: (Vehicle) -> Unit = { vehicle ->
        val client = LocationServices.getFusedLocationProviderClient(context)
        val bm = context.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
        val battery = runCatching {
            bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY).coerceIn(-1, 100)
        }.getOrDefault(-1)

        client.getCurrentLocation(Priority.PRIORITY_HIGH_ACCURACY, null)
            .addOnSuccessListener { loc ->
                if (loc != null) {
                    onSendSingleFix(
                        vehicle,
                        loc.latitude,
                        loc.longitude,
                        if (loc.hasSpeed()) (loc.speed * 3.6).coerceIn(0.0, 400.0) else 0.0,
                        if (loc.hasBearing()) loc.bearing.toDouble() else 0.0,
                        if (loc.hasAccuracy()) loc.accuracy.toDouble() else 0.0,
                        battery
                    )
                    mapViewRef?.controller?.animateTo(GeoPoint(loc.latitude, loc.longitude), 15.5, 600L)
                } else {
                    onNotify("No GPS fix available yet. Enable Location on your device.")
                }
            }
            .addOnFailureListener {
                onNotify("Could not read GPS location: ${it.localizedMessage ?: "error"}")
            }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        val locationOk = grants[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
            grants[Manifest.permission.ACCESS_COARSE_LOCATION] == true
        if (locationOk) {
            pendingBroadcastVehicle?.let { startServiceForVehicle(it) }
            pendingSingleFixVehicle?.let { fetchAndSendSingleFix(it) }
        } else {
            onNotify("Location permission is required to broadcast live GPS.")
        }
        pendingBroadcastVehicle = null
        pendingSingleFixVehicle = null
    }

    val requestLocationAndStart: (Vehicle) -> Unit = { vehicle ->
        val fineGranted = ContextCompat.checkSelfPermission(
            context, Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        val coarseGranted = ContextCompat.checkSelfPermission(
            context, Manifest.permission.ACCESS_COARSE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        if (fineGranted || coarseGranted) {
            startServiceForVehicle(vehicle)
        } else {
            pendingBroadcastVehicle = vehicle
            val perms = buildList {
                add(Manifest.permission.ACCESS_FINE_LOCATION)
                add(Manifest.permission.ACCESS_COARSE_LOCATION)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    add(Manifest.permission.POST_NOTIFICATIONS)
                }
            }
            permissionLauncher.launch(perms.toTypedArray())
        }
    }

    val requestLocationAndSendFix: (Vehicle) -> Unit = { vehicle ->
        val fineGranted = ContextCompat.checkSelfPermission(
            context, Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        val coarseGranted = ContextCompat.checkSelfPermission(
            context, Manifest.permission.ACCESS_COARSE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        if (fineGranted || coarseGranted) {
            fetchAndSendSingleFix(vehicle)
        } else {
            pendingSingleFixVehicle = vehicle
            permissionLauncher.launch(
                arrayOf(
                    Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION
                )
            )
        }
    }

    val fitFleet: () -> Unit = {
        val mv = mapViewRef
        val fixed = filteredVehicles.filter { it.hasFix }
        if (mv != null && fixed.isNotEmpty()) {
            if (fixed.size == 1) {
                mv.controller.animateTo(GeoPoint(fixed[0].latitude, fixed[0].longitude), 15.0, 500L)
            } else {
                val box = BoundingBox.fromGeoPoints(fixed.map { GeoPoint(it.latitude, it.longitude) })
                mv.zoomToBoundingBox(box.increaseByScale(1.35f), true, 120)
            }
        } else if (mv != null && trackingState.active && trackingState.latitude != 0.0) {
            mv.controller.animateTo(GeoPoint(trackingState.latitude, trackingState.longitude), 15.0, 500L)
        } else {
            onNotify("No GPS coordinates received yet. Broadcast a vehicle to see it here.")
        }
    }

    @SuppressLint("MissingPermission")
    val centerMyLocation: () -> Unit = {
        val fineOk = ContextCompat.checkSelfPermission(
            context, Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        val coarseOk = ContextCompat.checkSelfPermission(
            context, Manifest.permission.ACCESS_COARSE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        if (fineOk || coarseOk) {
            LocationServices.getFusedLocationProviderClient(context).lastLocation
                .addOnSuccessListener { loc ->
                    if (loc != null) {
                        mapViewRef?.controller?.animateTo(
                            GeoPoint(loc.latitude, loc.longitude),
                            15.5,
                            500L
                        )
                    } else {
                        onNotify("Waiting for device GPS signal.")
                    }
                }
        } else {
            permissionLauncher.launch(
                arrayOf(
                    Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION
                )
            )
        }
    }

    // Center camera once when first vehicle gets a fix
    LaunchedEffect(allVehicles.any { it.hasFix }, mapViewRef) {
        if (!didInitialCenter && mapViewRef != null && allVehicles.any { it.hasFix }) {
            didInitialCenter = true
            fitFleet()
        }
    }

    // Keep MapView lifecycle synced
    DisposableEffect(lifecycleOwner, mapViewRef) {
        val mv = mapViewRef ?: return@DisposableEffect onDispose {}
        val obs = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> mv.onResume()
                Lifecycle.Event.ON_PAUSE -> mv.onPause()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(obs)
        onDispose { lifecycleOwner.lifecycle.removeObserver(obs) }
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

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val isWide = maxWidth >= 700.dp

        Row(modifier = Modifier.fillMaxSize()) {
            // Optional Side Roster on tablets / foldables
            if (isWide) {
                Surface(
                    color = MaterialTheme.colorScheme.surface,
                    tonalElevation = 1.dp,
                    modifier = Modifier
                        .width(300.dp)
                        .fillMaxHeight()
                        .statusBarsPadding()
                ) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        Text(
                            text = activeFleet.name,
                            style = MaterialTheme.typography.titleLarge,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "${allVehicles.size} vehicles · Code ${activeFleet.inviteCode}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(Modifier.height(12.dp))
                        LazyColumn(
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            items(filteredVehicles, key = { it.id }) { v ->
                                SideVehicleRow(
                                    vehicle = v,
                                    selected = v.id == selectedVehicle?.id,
                                    onClick = {
                                        onSelectVehicle(v.id)
                                        if (v.hasFix) {
                                            mapViewRef?.controller?.animateTo(
                                                GeoPoint(v.latitude, v.longitude),
                                                15.5,
                                                500L
                                            )
                                        }
                                    }
                                )
                            }
                        }
                    }
                }
            }

            // Full-bleed Map Area
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
            ) {
                AndroidView(
                    factory = { ctx ->
                        MapView(ctx).apply {
                            setTileSource(TileSourceFactory.MAPNIK)
                            setMultiTouchControls(true)
                            isTilesScaledToDpi = true
                            controller.setZoom(3.5)
                            controller.setCenter(GeoPoint(25.0, -40.0))
                            mapViewRef = this
                        }
                    },
                    update = { mv ->
                        applyDarkModeFilter(mv, isDarkMap)
                        mv.overlays.clear()

                        // Draw route breadcrumb trail for selected vehicle
                        if (showRouteTrail && selectedTracks.size >= 2) {
                            val line = Polyline(mv).apply {
                                outlinePaint.color = routeBlueArgb
                                outlinePaint.strokeWidth = 10f
                                outlinePaint.strokeCap = Paint.Cap.ROUND
                                outlinePaint.strokeJoin = Paint.Join.ROUND
                                setPoints(selectedTracks.map { GeoPoint(it.latitude, it.longitude) })
                            }
                            mv.overlays.add(line)
                        }

                        // Draw vehicle markers
                        filteredVehicles.filter { it.hasFix }.forEach { vehicle ->
                            val markerColor = when (vehicle.effectiveStatus) {
                                VehicleStatus.MOVING -> primaryArgb
                                VehicleStatus.IDLE -> amberArgb
                                VehicleStatus.OFFLINE -> coralArgb
                            }
                            val isSelected = vehicle.id == selectedVehicle?.id
                            val marker = Marker(mv).apply {
                                position = GeoPoint(vehicle.latitude, vehicle.longitude)
                                setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
                                title = vehicle.name
                                icon = createVehicleMarkerDrawable(
                                    context = mv.context,
                                    color = markerColor,
                                    label = vehicle.name.take(10),
                                    headingDeg = vehicle.headingDeg.toFloat(),
                                    selected = isSelected
                                )
                                setOnMarkerClickListener { _, _ ->
                                    onSelectVehicle(vehicle.id)
                                    mv.controller.animateTo(position, mv.zoomLevelDouble.coerceAtLeast(14.5), 400L)
                                    true
                                }
                            }
                            mv.overlays.add(marker)
                        }
                        mv.invalidate()
                    },
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag("live_osm_map")
                )

                // Top Overlay HUD: Fleet Header + Live Broadcast Badge + Filter Chips
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .statusBarsPadding()
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Surface(
                            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f),
                            shape = RoundedCornerShape(16.dp),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                            tonalElevation = 3.dp
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(9.dp)
                                        .clip(CircleShape)
                                        .background(
                                            if (allVehicles.any { it.effectiveStatus == VehicleStatus.MOVING })
                                                MaterialTheme.colorScheme.primary
                                            else TelemetryAmber
                                        )
                                )
                                Column {
                                    Text(
                                        text = activeFleet.name,
                                        style = MaterialTheme.typography.titleSmall,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    val movingCount = allVehicles.count { it.effectiveStatus == VehicleStatus.MOVING }
                                    Text(
                                        text = "${allVehicles.size} vehicles · $movingCount moving",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }

                        if (trackingState.active) {
                            Surface(
                                color = MaterialTheme.colorScheme.primary,
                                shape = CircleShape,
                                modifier = Modifier
                                    .clickable { LocationTrackingService.stop(context) }
                                    .testTag("active_broadcast_pill")
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Icon(
                                        Icons.Filled.GpsFixed,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onPrimary,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Text(
                                        text = "LIVE · ${trackingState.pingsSent}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onPrimary,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }
                        }
                    }

                    // Filter Chips
                    LazyRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        contentPadding = PaddingValues(end = 12.dp)
                    ) {
                        items(MapFilter.entries) { filter ->
                            val count = when (filter) {
                                MapFilter.ALL -> allVehicles.size
                                MapFilter.MOVING -> allVehicles.count { it.effectiveStatus == VehicleStatus.MOVING }
                                MapFilter.IDLE -> allVehicles.count { it.effectiveStatus == VehicleStatus.IDLE }
                                MapFilter.OFFLINE -> allVehicles.count { it.effectiveStatus == VehicleStatus.OFFLINE }
                            }
                            FilterChip(
                                selected = mapFilter == filter,
                                onClick = { onSetFilter(filter) },
                                label = { Text("${filter.label} ($count)") },
                                colors = FilterChipDefaults.filterChipColors(
                                    containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.90f),
                                    selectedContainerColor = MaterialTheme.colorScheme.primaryContainer
                                ),
                                modifier = Modifier.testTag("filter_chip_${filter.name.lowercase()}")
                            )
                        }
                    }
                }

                // Right Floating Map Controls
                Column(
                    modifier = Modifier
                        .align(Alignment.CenterEnd)
                        .padding(end = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    SmallFloatingActionButton(
                        onClick = fitFleet,
                        containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
                        contentColor = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("map_fit_all_button")
                    ) {
                        Icon(Icons.Filled.FilterCenterFocus, contentDescription = "Fit all vehicles")
                    }
                    SmallFloatingActionButton(
                        onClick = centerMyLocation,
                        containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
                        contentColor = MaterialTheme.colorScheme.primary,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("map_my_location_button")
                    ) {
                        Icon(Icons.Filled.MyLocation, contentDescription = "Center on my location")
                    }
                    SmallFloatingActionButton(
                        onClick = onAddVehicle,
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("map_add_vehicle_button")
                    ) {
                        Icon(Icons.Filled.Add, contentDescription = "Add vehicle")
                    }
                }

                // Empty Vehicles Prompt Overlay
                if (allVehicles.isEmpty()) {
                    Surface(
                        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
                        shape = RoundedCornerShape(20.dp),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(16.dp)
                            .fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(16.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("No vehicles yet", style = MaterialTheme.typography.titleMedium)
                                Text(
                                    "Add a vehicle to start live GPS broadcasting from this phone or another device.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Spacer(Modifier.width(12.dp))
                            Button(
                                onClick = onAddVehicle,
                                modifier = Modifier.testTag("empty_map_add_vehicle")
                            ) {
                                Text("Add")
                            }
                        }
                    }
                }

                // Selected Vehicle Telemetry Card
                androidx.compose.animation.AnimatedVisibility(
                    visible = selectedVehicle != null,
                    enter = slideInVertically { it },
                    exit = slideOutVertically { it },
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(14.dp)
                ) {
                    selectedVehicle?.let { vehicle ->
                        val isBroadcastingThis =
                            trackingState.active && trackingState.vehicleId == vehicle.id
                        VehicleTelemetryCard(
                            vehicle = vehicle,
                            isBroadcastingThis = isBroadcastingThis,
                            showRouteTrail = showRouteTrail,
                            trackCount = selectedTracks.size,
                            onClose = { onSelectVehicle(null) },
                            onToggleTrail = onToggleRouteTrail,
                            onCopyCoords = {
                                val text = String.format(
                                    Locale.US,
                                    "%.6f, %.6f",
                                    vehicle.latitude,
                                    vehicle.longitude
                                )
                                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                cm.setPrimaryClip(ClipData.newPlainText("GPS Coordinates", text))
                                onNotify("Copied $text")
                            },
                            onOpenExternalMaps = {
                                val uri = Uri.parse(
                                    "geo:${vehicle.latitude},${vehicle.longitude}?q=${vehicle.latitude},${vehicle.longitude}(${Uri.encode(vehicle.name)})"
                                )
                                val intent = Intent(Intent.ACTION_VIEW, uri)
                                runCatching { context.startActivity(intent) }
                                    .onFailure { onNotify("No maps app found to open coordinates.") }
                            },
                            onSendFixNow = { requestLocationAndSendFix(vehicle) },
                            onToggleBroadcast = {
                                if (isBroadcastingThis) {
                                    LocationTrackingService.stop(context)
                                    onNotify("Stopped GPS broadcast for ${vehicle.name}")
                                } else {
                                    requestLocationAndStart(vehicle)
                                }
                            }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SideVehicleRow(
    vehicle: Vehicle,
    selected: Boolean,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        color = if (selected) MaterialTheme.colorScheme.primaryContainer
        else MaterialTheme.colorScheme.surfaceContainer,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(
            1.dp,
            if (selected) MaterialTheme.colorScheme.primary
            else MaterialTheme.colorScheme.outlineVariant
        ),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(
                imageVector = vehicleTypeIcon(vehicle.typeEnum),
                contentDescription = null,
                tint = statusColor(vehicle.effectiveStatus),
                modifier = Modifier.size(22.dp)
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(vehicle.name, style = MaterialTheme.typography.titleSmall, maxLines = 1)
                Text(
                    text = if (vehicle.hasFix) {
                        String.format(Locale.US, "%.0f km/h · %s", vehicle.speedKmh, formatTimeAgo(vehicle.lastPingMs))
                    } else "Waiting for GPS",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun VehicleTelemetryCard(
    vehicle: Vehicle,
    isBroadcastingThis: Boolean,
    showRouteTrail: Boolean,
    trackCount: Int,
    onClose: () -> Unit,
    onToggleTrail: () -> Unit,
    onCopyCoords: () -> Unit,
    onOpenExternalMaps: () -> Unit,
    onSendFixNow: () -> Unit,
    onToggleBroadcast: () -> Unit
) {
    Surface(
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.96f),
        shape = RoundedCornerShape(22.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        tonalElevation = 6.dp,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    color = statusColor(vehicle.effectiveStatus).copy(alpha = 0.16f),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.size(44.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = vehicleTypeIcon(vehicle.typeEnum),
                            contentDescription = null,
                            tint = statusColor(vehicle.effectiveStatus),
                            modifier = Modifier.size(24.dp)
                        )
                    }
                }
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = vehicle.name,
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        StatusPill(vehicle.effectiveStatus)
                    }
                    Text(
                        text = buildString {
                            if (vehicle.plateNumber.isNotBlank()) append("${vehicle.plateNumber} · ")
                            append(vehicle.driverName.ifBlank { "No driver" })
                            append(" · ${formatTimeAgo(vehicle.lastPingMs)}")
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                IconButton(onClick = onClose, modifier = Modifier.testTag("close_telemetry_card")) {
                    Icon(Icons.Filled.Close, contentDescription = "Close details")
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
                    label = "Accuracy",
                    value = if (vehicle.hasFix) String.format(Locale.US, "±%.0fm", vehicle.accuracyM) else "—",
                    modifier = Modifier.weight(1f)
                )
                TelemetryStatTile(
                    label = "Battery",
                    value = if (vehicle.batteryPct >= 0) "${vehicle.batteryPct}%" else "—",
                    modifier = Modifier.weight(1f)
                )
            }

            if (vehicle.hasFix) {
                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = String.format(Locale.US, "%.5f, %.5f", vehicle.latitude, vehicle.longitude),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row {
                        IconButton(onClick = onCopyCoords) {
                            Icon(Icons.Filled.ContentCopy, contentDescription = "Copy coordinates", modifier = Modifier.size(18.dp))
                        }
                        IconButton(onClick = onOpenExternalMaps) {
                            Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = "Open in Maps", modifier = Modifier.size(18.dp))
                        }
                        IconButton(onClick = onToggleTrail) {
                            Icon(
                                Icons.Filled.Route,
                                contentDescription = "Toggle route trail ($trackCount points)",
                                tint = if (showRouteTrail) RouteBlue else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(10.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = onSendFixNow,
                    modifier = Modifier
                        .height(48.dp)
                        .testTag("send_fix_now_button")
                ) {
                    Icon(Icons.Filled.GpsFixed, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Ping")
                }
                Button(
                    onClick = onToggleBroadcast,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (isBroadcastingThis) AlertCoral else MaterialTheme.colorScheme.primary,
                        contentColor = if (isBroadcastingThis) Color.White else MaterialTheme.colorScheme.onPrimary
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("broadcast_toggle_button")
                ) {
                    Icon(
                        imageVector = if (isBroadcastingThis) Icons.Filled.Stop else Icons.Filled.PlayArrow,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(if (isBroadcastingThis) "Stop Broadcast" else "Broadcast This Phone")
                }
            }
        }
    }
}

private fun applyDarkModeFilter(mapView: MapView, isDark: Boolean) {
    val tiles = mapView.overlayManager.tilesOverlay
    if (isDark) {
        val invertMatrix = ColorMatrix(
            floatArrayOf(
                -0.88f, 0f, 0f, 0f, 232f,
                0f, -0.84f, 0f, 0f, 232f,
                0f, 0f, -0.76f, 0f, 240f,
                0f, 0f, 0f, 1f, 0f
            )
        )
        tiles.setColorFilter(ColorMatrixColorFilter(invertMatrix))
    } else {
        tiles.setColorFilter(null)
    }
}

private fun createVehicleMarkerDrawable(
    context: Context,
    color: Int,
    label: String,
    headingDeg: Float,
    selected: Boolean
): BitmapDrawable {
    val density = context.resources.displayMetrics.density
    val width = (110 * density).toInt()
    val height = (60 * density).toInt()
    val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    val cx = width / 2f
    val cy = height * 0.62f

    // Selection halo
    if (selected) {
        val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color
            alpha = 70
        }
        canvas.drawCircle(cx, cy, 18f * density, haloPaint)
    }

    // Outer white ring
    val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.color = android.graphics.Color.WHITE
        style = Paint.Style.FILL
    }
    canvas.drawCircle(cx, cy, 12.5f * density, ringPaint)

    // Colored core
    val corePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.color = color
        style = Paint.Style.FILL
    }
    canvas.drawCircle(cx, cy, 10f * density, corePaint)

    // Heading arrow inside pin
    canvas.save()
    canvas.rotate(headingDeg, cx, cy)
    val arrow = Path().apply {
        moveTo(cx, cy - 6.5f * density)
        lineTo(cx + 4.5f * density, cy + 4f * density)
        lineTo(cx, cy + 1.5f * density)
        lineTo(cx - 4.5f * density, cy + 4f * density)
        close()
    }
    val arrowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.color = android.graphics.Color.WHITE
        style = Paint.Style.FILL
    }
    canvas.drawPath(arrow, arrowPaint)
    canvas.restore()

    // Compact label pill above pin
    val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.color = android.graphics.Color.WHITE
        textSize = 10.5f * density
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        textAlign = Paint.Align.CENTER
    }
    val textWidth = textPaint.measureText(label)
    val pillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.color = android.graphics.Color.argb(225, 11, 18, 32)
    }
    val pillLeft = cx - textWidth / 2f - 6f * density
    val pillRight = cx + textWidth / 2f + 6f * density
    val pillTop = 2f * density
    val pillBottom = 18f * density
    canvas.drawRoundRect(pillLeft, pillTop, pillRight, pillBottom, 6f * density, 6f * density, pillPaint)
    canvas.drawText(label, cx, pillBottom - 4.5f * density, textPaint)

    return BitmapDrawable(context.resources, bitmap)
}
