package com.example

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DirectionsCar
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.Laptop
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.outlined.DirectionsCar
import androidx.compose.material.icons.outlined.Groups
import androidx.compose.material.icons.outlined.Laptop
import androidx.compose.material.icons.outlined.Map
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.credentials.CredentialManager
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.data.FleetRepository
import com.example.data.model.UiState
import com.example.data.model.Vehicle
import com.example.data.performSignOut
import com.example.service.LocationTrackingService
import com.example.ui.FleetViewModel
import com.example.ui.components.CreateFleetDialog
import com.example.ui.components.JoinFleetDialog
import com.example.ui.components.VehicleEditorDialog
import com.example.ui.screens.AuthScreen
import com.example.ui.screens.LaptopSyncScreen
import com.example.ui.screens.LiveMapScreen
import com.example.ui.screens.TeamScreen
import com.example.ui.screens.VehiclesScreen
import com.example.ui.theme.FleetPulseTheme
import com.example.ui.theme.ThemeMode
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import org.osmdroid.config.Configuration

private val Context.prefsDataStore by preferencesDataStore(name = "fleetpulse_prefs")
private val KEY_THEME_MODE = stringPreferencesKey("theme_mode")

private enum class FleetTab(
    val labelRes: Int,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    val testTag: String
) {
    MAP(R.string.nav_map, Icons.Filled.Map, Icons.Outlined.Map, "tab_map"),
    VEHICLES(R.string.nav_vehicles, Icons.Filled.DirectionsCar, Icons.Outlined.DirectionsCar, "tab_vehicles"),
    TEAM(R.string.nav_team, Icons.Filled.Groups, Icons.Outlined.Groups, "tab_team"),
    SYNC(R.string.nav_sync, Icons.Filled.Laptop, Icons.Outlined.Laptop, "tab_sync")
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        Configuration.getInstance().apply {
            userAgentValue = packageName
            osmdroidBasePath = filesDir
            osmdroidTileCache = cacheDir.resolve("osmdroid")
        }

        setContent {
            val scope = rememberCoroutineScope()
            val themeMode by remember {
                prefsDataStore.data.map { prefs ->
                    val raw = prefs[KEY_THEME_MODE]
                    ThemeMode.entries.firstOrNull { it.name == raw } ?: ThemeMode.DARK
                }
            }.collectAsStateWithLifecycle(initialValue = ThemeMode.DARK)

            FleetPulseTheme(themeMode = themeMode) {
                AppContent(
                    themeMode = themeMode,
                    onSetThemeMode = { mode ->
                        scope.launch {
                            prefsDataStore.edit { it[KEY_THEME_MODE] = mode.name }
                        }
                    }
                )
            }
        }
    }
}

@Composable
private fun AppContent(
    themeMode: ThemeMode,
    onSetThemeMode: (ThemeMode) -> Unit
) {
    var currentUser by remember { mutableStateOf(Firebase.auth.currentUser) }
    DisposableEffect(Unit) {
        val listener = FirebaseAuth.AuthStateListener { auth ->
            currentUser = auth.currentUser
        }
        Firebase.auth.addAuthStateListener(listener)
        onDispose { Firebase.auth.removeAuthStateListener(listener) }
    }

    val user = currentUser
    if (user == null) {
        AuthScreen(onAuthSuccess = { currentUser = Firebase.auth.currentUser })
    } else {
        key(user.uid) {
            FleetAppShell(
                currentUserId = user.uid,
                themeMode = themeMode,
                onSetThemeMode = onSetThemeMode
            )
        }
    }
}

@Composable
private fun FleetAppShell(
    currentUserId: String,
    themeMode: ThemeMode,
    onSetThemeMode: (ThemeMode) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val credentialManager = remember(context) { CredentialManager.create(context) }

    val viewModel: FleetViewModel = viewModel(
        key = currentUserId,
        factory = viewModelFactory {
            initializer {
                val app = checkNotNull(this[APPLICATION_KEY]) {
                    "APPLICATION_KEY missing from CreationExtras"
                }
                val dbId = app.getString(R.string.firestore_database_id)
                val db = FirebaseFirestore.getInstance(dbId)
                FleetViewModel(FleetRepository(db), currentUserId)
            }
        }
    )

    val userProfileUi by viewModel.userProfileState.collectAsStateWithLifecycle()
    val fleetsUi by viewModel.fleetsState.collectAsStateWithLifecycle()
    val activeFleet by viewModel.activeFleet.collectAsStateWithLifecycle()
    val vehiclesUi by viewModel.vehiclesState.collectAsStateWithLifecycle()
    val filteredVehicles by viewModel.filteredVehicles.collectAsStateWithLifecycle()
    val membersUi by viewModel.membersState.collectAsStateWithLifecycle()
    val selectedVehicle by viewModel.selectedVehicle.collectAsStateWithLifecycle()
    val selectedTracks by viewModel.selectedVehicleTracks.collectAsStateWithLifecycle()
    val showRouteTrail by viewModel.showRouteTrail.collectAsStateWithLifecycle()
    val mapFilter by viewModel.mapFilter.collectAsStateWithLifecycle()
    val isBusy by viewModel.isBusy.collectAsStateWithLifecycle()
    val webhookTestResult by viewModel.webhookTestResult.collectAsStateWithLifecycle()
    val trackingState by LocationTrackingService.sessionState.collectAsStateWithLifecycle()

    val userProfile = (userProfileUi as? UiState.Success)?.data
    val fleets = (fleetsUi as? UiState.Success)?.data.orEmpty()
    val allVehicles = (vehiclesUi as? UiState.Success)?.data.orEmpty()
    val members = (membersUi as? UiState.Success)?.data.orEmpty()

    var currentTab by rememberSaveable { mutableStateOf(FleetTab.MAP) }
    var showCreateFleet by remember { mutableStateOf(false) }
    var showJoinFleet by remember { mutableStateOf(false) }
    var showVehicleDialog by remember { mutableStateOf(false) }
    var editingVehicle by remember { mutableStateOf<Vehicle?>(null) }
    var pendingBroadcastFromList by remember { mutableStateOf<Vehicle?>(null) }

    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(Unit) {
        viewModel.events.collect { message ->
            snackbarHostState.showSnackbar(message)
        }
    }

    val startServiceForVehicle: (Vehicle) -> Unit = { vehicle ->
        val fleet = activeFleet
        if (fleet != null) {
            LocationTrackingService.start(
                context = context,
                fleetId = fleet.id,
                vehicleId = vehicle.id,
                vehicleName = vehicle.name,
                intervalSec = (userProfile?.pingIntervalSec ?: 5L).coerceIn(3L, 300L),
                webhookEnabled = userProfile?.webhookEnabled ?: false,
                webhookUrl = userProfile?.webhookUrl.orEmpty(),
                webhookSecret = userProfile?.webhookSecret.orEmpty()
            )
            viewModel.notifyMessage("Broadcasting live GPS as ${vehicle.name}")
        }
    }

    val permLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        val ok = grants[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
            grants[Manifest.permission.ACCESS_COARSE_LOCATION] == true
        if (ok) {
            pendingBroadcastFromList?.let { startServiceForVehicle(it) }
        } else {
            viewModel.notifyMessage("Location permission is required to broadcast GPS.")
        }
        pendingBroadcastFromList = null
    }

    val toggleBroadcastFromList: (Vehicle) -> Unit = { vehicle ->
        if (trackingState.active && trackingState.vehicleId == vehicle.id) {
            LocationTrackingService.stop(context)
            viewModel.notifyMessage("Stopped broadcast for ${vehicle.name}")
        } else {
            val fine = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
            val coarse = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
            if (fine || coarse) {
                startServiceForVehicle(vehicle)
            } else {
                pendingBroadcastFromList = vehicle
                val perms = buildList {
                    add(Manifest.permission.ACCESS_FINE_LOCATION)
                    add(Manifest.permission.ACCESS_COARSE_LOCATION)
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        add(Manifest.permission.POST_NOTIFICATIONS)
                    }
                }
                permLauncher.launch(perms.toTypedArray())
            }
        }
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useRail = maxWidth >= 700.dp

        Scaffold(
            snackbarHost = { SnackbarHost(snackbarHostState) },
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
            bottomBar = {
                if (!useRail) {
                    NavigationBar(
                        containerColor = MaterialTheme.colorScheme.surface,
                        windowInsets = WindowInsets.navigationBars
                    ) {
                        FleetTab.entries.forEach { tab ->
                            val selected = currentTab == tab
                            NavigationBarItem(
                                selected = selected,
                                onClick = { currentTab = tab },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                        contentDescription = stringResource(tab.labelRes)
                                    )
                                },
                                label = { Text(stringResource(tab.labelRes)) },
                                modifier = Modifier.testTag(tab.testTag)
                            )
                        }
                    }
                }
            }
        ) { innerPadding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                if (useRail) {
                    NavigationRail(containerColor = MaterialTheme.colorScheme.surface) {
                        FleetTab.entries.forEach { tab ->
                            val selected = currentTab == tab
                            NavigationRailItem(
                                selected = selected,
                                onClick = { currentTab = tab },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                        contentDescription = stringResource(tab.labelRes)
                                    )
                                },
                                label = { Text(stringResource(tab.labelRes)) },
                                modifier = Modifier.testTag(tab.testTag)
                            )
                        }
                    }
                }

                Box(modifier = Modifier.weight(1f)) {
                    when (currentTab) {
                        FleetTab.MAP -> LiveMapScreen(
                            activeFleet = activeFleet,
                            allVehicles = allVehicles,
                            filteredVehicles = filteredVehicles,
                            selectedVehicle = selectedVehicle,
                            selectedTracks = selectedTracks,
                            showRouteTrail = showRouteTrail,
                            mapFilter = mapFilter,
                            trackingState = trackingState,
                            pingIntervalSec = userProfile?.pingIntervalSec ?: 5L,
                            webhookEnabled = userProfile?.webhookEnabled ?: false,
                            webhookUrl = userProfile?.webhookUrl.orEmpty(),
                            webhookSecret = userProfile?.webhookSecret.orEmpty(),
                            onSelectVehicle = viewModel::selectVehicle,
                            onSetFilter = viewModel::setMapFilter,
                            onToggleRouteTrail = viewModel::toggleRouteTrail,
                            onCreateFleet = { showCreateFleet = true },
                            onJoinFleet = { showJoinFleet = true },
                            onAddVehicle = {
                                editingVehicle = null
                                showVehicleDialog = true
                            },
                            onSendSingleFix = viewModel::sendSingleFix,
                            onNotify = viewModel::notifyMessage
                        )

                        FleetTab.VEHICLES -> VehiclesScreen(
                            activeFleet = activeFleet,
                            vehicles = allVehicles,
                            trackingState = trackingState,
                            onCreateFleet = { showCreateFleet = true },
                            onJoinFleet = { showJoinFleet = true },
                            onAddVehicle = {
                                editingVehicle = null
                                showVehicleDialog = true
                            },
                            onEditVehicle = { v ->
                                editingVehicle = v
                                showVehicleDialog = true
                            },
                            onDeleteVehicle = viewModel::deleteVehicle,
                            onViewOnMap = { v ->
                                viewModel.selectVehicle(v.id)
                                currentTab = FleetTab.MAP
                            },
                            onToggleBroadcast = toggleBroadcastFromList
                        )

                        FleetTab.TEAM -> TeamScreen(
                            currentUserId = currentUserId,
                            fleets = fleets,
                            activeFleet = activeFleet,
                            members = members,
                            onSelectFleet = viewModel::selectFleet,
                            onCreateFleet = { showCreateFleet = true },
                            onJoinFleet = { showJoinFleet = true },
                            onLeaveFleet = viewModel::leaveFleet,
                            onChangeRole = viewModel::updateMemberRole,
                            onNotify = viewModel::notifyMessage
                        )

                        FleetTab.SYNC -> LaptopSyncScreen(
                            activeFleet = activeFleet,
                            vehicles = allVehicles,
                            selectedVehicleTracks = selectedTracks,
                            userProfile = userProfile,
                            webhookTestResult = webhookTestResult,
                            themeMode = themeMode,
                            isBusy = isBusy,
                            onSetThemeMode = onSetThemeMode,
                            onSaveWebhook = viewModel::saveWebhookSettings,
                            onTestWebhook = viewModel::testWebhook,
                            onSignOut = {
                                performSignOut(
                                    credentialManager = credentialManager,
                                    scope = scope,
                                    onBeforeSignOut = {
                                        if (trackingState.active) {
                                            LocationTrackingService.stop(context)
                                        }
                                    }
                                )
                            },
                            onNotify = viewModel::notifyMessage
                        )
                    }
                }
            }
        }
    }

    if (showCreateFleet) {
        CreateFleetDialog(
            isBusy = isBusy,
            onDismiss = { showCreateFleet = false },
            onCreate = { name ->
                viewModel.createFleet(name) { ok -> if (ok) showCreateFleet = false }
            }
        )
    }

    if (showJoinFleet) {
        JoinFleetDialog(
            isBusy = isBusy,
            onDismiss = { showJoinFleet = false },
            onJoin = { code ->
                viewModel.joinFleetByCode(code) { ok -> if (ok) showJoinFleet = false }
            }
        )
    }

    if (showVehicleDialog) {
        VehicleEditorDialog(
            existingVehicle = editingVehicle,
            isBusy = isBusy,
            onDismiss = { showVehicleDialog = false },
            onSave = { name, plate, type ->
                val editing = editingVehicle
                if (editing == null) {
                    viewModel.addVehicle(name, plate, type) { ok -> if (ok) showVehicleDialog = false }
                } else {
                    viewModel.updateVehicle(editing.id, name, plate, type) { ok -> if (ok) showVehicleDialog = false }
                }
            }
        )
    }
}
