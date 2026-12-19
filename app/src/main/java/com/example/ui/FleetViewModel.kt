package com.example.ui

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.FleetRepository
import com.example.data.model.Fleet
import com.example.data.model.FleetMember
import com.example.data.model.MemberRole
import com.example.data.model.TrackPoint
import com.example.data.model.UiState
import com.example.data.model.UserProfile
import com.example.data.model.Vehicle
import com.example.data.model.VehicleStatus
import com.example.data.model.VehicleType
import com.example.util.LaptopExportHelper
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import org.json.JSONObject

enum class MapFilter(val label: String) {
    ALL("All"),
    MOVING("Moving"),
    IDLE("Idle"),
    OFFLINE("Offline")
}

@OptIn(ExperimentalCoroutinesApi::class)
class FleetViewModel(
    private val repository: FleetRepository,
    val currentUserId: String
) : ViewModel() {

    private val _selectedFleetId = MutableStateFlow("")
    private val _selectedVehicleId = MutableStateFlow<String?>(null)
    val selectedVehicleId: StateFlow<String?> = _selectedVehicleId.asStateFlow()

    private val _showRouteTrail = MutableStateFlow(true)
    val showRouteTrail: StateFlow<Boolean> = _showRouteTrail.asStateFlow()

    private val _mapFilter = MutableStateFlow(MapFilter.ALL)
    val mapFilter: StateFlow<MapFilter> = _mapFilter.asStateFlow()

    private val _isBusy = MutableStateFlow(false)
    val isBusy: StateFlow<Boolean> = _isBusy.asStateFlow()

    private val _webhookTestResult = MutableStateFlow<String?>(null)
    val webhookTestResult: StateFlow<String?> = _webhookTestResult.asStateFlow()

    private val _events = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val events: SharedFlow<String> = _events.asSharedFlow()

    val userProfileState: StateFlow<UiState<UserProfile?>> =
        repository.observeUserProfile(currentUserId)
            .toUiStateFlow("observe user profile")

    val fleetsState: StateFlow<UiState<List<Fleet>>> =
        repository.observeFleets(currentUserId)
            .toUiStateFlow("observe fleets")

    val activeFleet: StateFlow<Fleet?> = combine(
        fleetsState,
        userProfileState,
        _selectedFleetId
    ) { fleetsUi, profileUi, manualFleetId ->
        val fleets = (fleetsUi as? UiState.Success)?.data.orEmpty()
        if (fleets.isEmpty()) return@combine null
        val savedId = (profileUi as? UiState.Success)?.data?.activeFleetId.orEmpty()
        fleets.firstOrNull { it.id == manualFleetId }
            ?: fleets.firstOrNull { it.id == savedId }
            ?: fleets.first()
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS),
        initialValue = null
    )

    val vehiclesState: StateFlow<UiState<List<Vehicle>>> = activeFleet
        .flatMapLatest { fleet ->
            if (fleet == null) flowOf(UiState.Success(emptyList()))
            else repository.observeVehicles(fleet.id, currentUserId)
                .toUiStateFlow("observe vehicles")
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS),
            initialValue = UiState.Loading
        )

    val membersState: StateFlow<UiState<List<FleetMember>>> = activeFleet
        .flatMapLatest { fleet ->
            if (fleet == null) flowOf(UiState.Success(emptyList()))
            else repository.observeMembers(fleet.id, currentUserId)
                .toUiStateFlow("observe members")
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS),
            initialValue = UiState.Loading
        )

    val filteredVehicles: StateFlow<List<Vehicle>> = combine(
        vehiclesState,
        _mapFilter
    ) { vehiclesUi, filter ->
        val all = (vehiclesUi as? UiState.Success)?.data.orEmpty()
        when (filter) {
            MapFilter.ALL -> all
            MapFilter.MOVING -> all.filter { it.effectiveStatus == VehicleStatus.MOVING }
            MapFilter.IDLE -> all.filter { it.effectiveStatus == VehicleStatus.IDLE }
            MapFilter.OFFLINE -> all.filter { it.effectiveStatus == VehicleStatus.OFFLINE }
        }
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS),
        initialValue = emptyList()
    )

    val selectedVehicle: StateFlow<Vehicle?> = combine(
        vehiclesState,
        _selectedVehicleId
    ) { vehiclesUi, id ->
        val list = (vehiclesUi as? UiState.Success)?.data.orEmpty()
        list.firstOrNull { it.id == id }
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS),
        initialValue = null
    )

    val selectedVehicleTracks: StateFlow<List<TrackPoint>> = combine(
        activeFleet,
        _selectedVehicleId,
        _showRouteTrail
    ) { fleet, vehicleId, showTrail ->
        Triple(fleet?.id, vehicleId, showTrail)
    }.flatMapLatest { (fleetId, vehicleId, showTrail) ->
        if (!showTrail || fleetId.isNullOrBlank() || vehicleId.isNullOrBlank()) {
            flowOf(emptyList())
        } else {
            repository.observeTrackHistory(fleetId, vehicleId, currentUserId)
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    Log.w(TAG, "Error loading track trail", firestoreError ?: error)
                    emit(emptyList())
                }
        }
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS),
        initialValue = emptyList()
    )

    init {
        viewModelScope.launch {
            repository.ensureUserProfile()
        }
    }

    private fun <T> Flow<T>.toUiStateFlow(label: String): StateFlow<UiState<T>> =
        map<T, UiState<T>> { UiState.Success(it) }
            .catch { error ->
                val firestoreError = generateSequence(error) { it.cause }
                    .filterIsInstance<FirebaseFirestoreException>()
                    .firstOrNull()
                if (firestoreError == null && error is CancellationException) throw error
                val rootError = firestoreError ?: error
                Log.w(TAG, "Failed to $label", rootError)
                emit(UiState.Error(rootError.message ?: "Failed to $label"))
            }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS),
                initialValue = UiState.Loading
            )

    fun selectFleet(fleetId: String) {
        _selectedFleetId.value = fleetId
        _selectedVehicleId.value = null
        viewModelScope.launch {
            repository.updateActiveFleet(fleetId)
        }
    }

    fun selectVehicle(vehicleId: String?) {
        _selectedVehicleId.value = vehicleId
    }

    fun setMapFilter(filter: MapFilter) {
        _mapFilter.value = filter
    }

    fun toggleRouteTrail() {
        _showRouteTrail.value = !_showRouteTrail.value
    }

    fun createFleet(name: String, onDone: (Boolean) -> Unit = {}) {
        viewModelScope.launch {
            _isBusy.value = true
            val result = repository.createFleet(name)
            _isBusy.value = false
            result.fold(
                onSuccess = { fleet ->
                    _selectedFleetId.value = fleet.id
                    _events.tryEmit("Fleet '${fleet.name}' created · Code: ${fleet.inviteCode}")
                    onDone(true)
                },
                onFailure = { err ->
                    _events.tryEmit(err.message ?: "Could not create fleet")
                    onDone(false)
                }
            )
        }
    }

    fun joinFleetByCode(code: String, onDone: (Boolean) -> Unit = {}) {
        viewModelScope.launch {
            _isBusy.value = true
            val result = repository.joinFleetByCode(code)
            _isBusy.value = false
            result.fold(
                onSuccess = { fleet ->
                    _selectedFleetId.value = fleet.id
                    _events.tryEmit("Joined '${fleet.name}'")
                    onDone(true)
                },
                onFailure = { err ->
                    _events.tryEmit(err.message ?: "Could not join fleet")
                    onDone(false)
                }
            )
        }
    }

    fun leaveFleet(fleet: Fleet) {
        viewModelScope.launch {
            _isBusy.value = true
            val result = repository.leaveFleet(fleet)
            _isBusy.value = false
            result.fold(
                onSuccess = {
                    if (_selectedFleetId.value == fleet.id) _selectedFleetId.value = ""
                    _events.tryEmit("Left '${fleet.name}'")
                },
                onFailure = { err -> _events.tryEmit(err.message ?: "Could not leave fleet") }
            )
        }
    }

    fun updateMemberRole(memberUid: String, role: MemberRole) {
        val fleet = activeFleet.value ?: return
        viewModelScope.launch {
            val result = repository.updateMemberRole(fleet.id, memberUid, role)
            result.onFailure { err ->
                _events.tryEmit(err.message ?: "Could not update member role")
            }.onSuccess {
                _events.tryEmit("Member role updated to ${role.label}")
            }
        }
    }

    fun addVehicle(name: String, plate: String, type: VehicleType, onDone: (Boolean) -> Unit = {}) {
        val fleet = activeFleet.value ?: run {
            _events.tryEmit("Create or join a fleet first.")
            onDone(false)
            return
        }
        viewModelScope.launch {
            _isBusy.value = true
            val result = repository.addVehicle(fleet, name, plate, type)
            _isBusy.value = false
            result.fold(
                onSuccess = { v ->
                    _selectedVehicleId.value = v.id
                    _events.tryEmit("Added ${v.name}")
                    onDone(true)
                },
                onFailure = { err ->
                    _events.tryEmit(err.message ?: "Could not add vehicle")
                    onDone(false)
                }
            )
        }
    }

    fun updateVehicle(
        vehicleId: String,
        name: String,
        plate: String,
        type: VehicleType,
        onDone: (Boolean) -> Unit = {}
    ) {
        val fleet = activeFleet.value ?: return
        viewModelScope.launch {
            _isBusy.value = true
            val result = repository.updateVehicleDetails(fleet.id, vehicleId, name, plate, type)
            _isBusy.value = false
            result.fold(
                onSuccess = {
                    _events.tryEmit("Updated $name")
                    onDone(true)
                },
                onFailure = { err ->
                    _events.tryEmit(err.message ?: "Could not update vehicle")
                    onDone(false)
                }
            )
        }
    }

    fun deleteVehicle(vehicle: Vehicle) {
        val fleet = activeFleet.value ?: return
        viewModelScope.launch {
            val result = repository.deleteVehicle(fleet.id, vehicle.id)
            result.fold(
                onSuccess = {
                    if (_selectedVehicleId.value == vehicle.id) _selectedVehicleId.value = null
                    _events.tryEmit("Removed ${vehicle.name}")
                },
                onFailure = { err -> _events.tryEmit(err.message ?: "Could not remove vehicle") }
            )
        }
    }

    fun sendSingleFix(
        vehicle: Vehicle,
        latitude: Double,
        longitude: Double,
        speedKmh: Double,
        headingDeg: Double,
        accuracyM: Double,
        batteryPct: Int
    ) {
        val fleet = activeFleet.value ?: return
        viewModelScope.launch {
            val result = repository.publishGpsFix(
                fleetId = fleet.id,
                vehicleId = vehicle.id,
                latitude = latitude,
                longitude = longitude,
                speedKmh = speedKmh,
                headingDeg = headingDeg,
                accuracyM = accuracyM,
                batteryPct = batteryPct,
                trackingActive = false,
                recordTrackPoint = true
            )
            result.fold(
                onSuccess = { _events.tryEmit("Sent GPS fix for ${vehicle.name}") },
                onFailure = { err -> _events.tryEmit(err.message ?: "Failed to send GPS fix") }
            )
        }
    }

    fun saveWebhookSettings(url: String, secret: String, enabled: Boolean, intervalSec: Int) {
        viewModelScope.launch {
            _isBusy.value = true
            val result = repository.saveWebhookSettings(url, secret, enabled, intervalSec)
            _isBusy.value = false
            result.fold(
                onSuccess = { _events.tryEmit("Sync settings saved") },
                onFailure = { err -> _events.tryEmit(err.message ?: "Could not save settings") }
            )
        }
    }

    fun testWebhook(url: String, secret: String) {
        viewModelScope.launch {
            _webhookTestResult.value = "Testing connection…"
            val payload = JSONObject().apply {
                put("event", "fleetpulse_ping_test")
                put("fleetId", activeFleet.value?.id.orEmpty())
                put("userId", currentUserId)
                put("timestampMs", System.currentTimeMillis())
            }
            val result = LaptopExportHelper.postWebhookTelemetry(url.trim(), secret.trim(), payload)
            _webhookTestResult.value = result.fold(
                onSuccess = { "Success: $it" },
                onFailure = { "Failed: ${it.message ?: "unreachable"}" }
            )
        }
    }

    fun notifyMessage(message: String) {
        _events.tryEmit(message)
    }

    private companion object {
        const val TAG = "FleetVM"
        const val STOP_TIMEOUT_MS = 5000L
    }
}
