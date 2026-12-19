package com.example.data.model

import androidx.annotation.Keep
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.ServerTimestamp

enum class VehicleType(val label: String) {
    CAR("Car"),
    VAN("Van"),
    TRUCK("Truck"),
    MOTORCYCLE("Motorcycle"),
    BUS("Bus");

    companion object {
        fun fromRaw(raw: String?): VehicleType =
            entries.firstOrNull { it.name == raw } ?: CAR
    }
}

enum class VehicleStatus(val label: String) {
    MOVING("Moving"),
    IDLE("Idle"),
    OFFLINE("Offline");

    companion object {
        fun fromRaw(raw: String?): VehicleStatus =
            entries.firstOrNull { it.name == raw } ?: OFFLINE
    }
}

enum class MemberRole(val label: String) {
    OWNER("Owner"),
    DRIVER("Driver"),
    VIEWER("Viewer");

    companion object {
        fun fromRaw(raw: String?): MemberRole =
            entries.firstOrNull { it.name == raw } ?: DRIVER
    }
}

sealed interface UiState<out T> {
    data object Loading : UiState<Nothing>
    data class Success<T>(val data: T) : UiState<T>
    data class Error(val message: String) : UiState<Nothing>
}

@Keep
@IgnoreExtraProperties
data class UserProfile(
    @DocumentId val id: String = "",
    val userId: String = "",
    val displayName: String = "",
    val email: String = "",
    val activeFleetId: String = "",
    val webhookUrl: String = "",
    val webhookSecret: String = "",
    val webhookEnabled: Boolean = false,
    val pingIntervalSec: Long = 5L,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class FleetInvite(
    @DocumentId val id: String = "",
    val inviteCode: String = "",
    val fleetId: String = "",
    val fleetName: String = "",
    val ownerId: String = "",
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class Fleet(
    @DocumentId val id: String = "",
    val ownerId: String = "",
    val name: String = "",
    val inviteCode: String = "",
    val memberUids: List<String> = emptyList(),
    val vehicleIds: List<String> = emptyList(),
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class FleetMember(
    @DocumentId val id: String = "",
    val userId: String = "",
    val fleetId: String = "",
    val displayName: String = "",
    val role: String = MemberRole.DRIVER.name,
    val assignedVehicleId: String = "",
    val assignedVehicleName: String = "",
    val lastSeenMs: Long = 0L,
    val memberUids: List<String> = emptyList(),
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class Vehicle(
    @DocumentId val id: String = "",
    val fleetId: String = "",
    val ownerId: String = "",
    val memberUids: List<String> = emptyList(),
    val name: String = "",
    val plateNumber: String = "",
    val vehicleType: String = VehicleType.CAR.name,
    val status: String = VehicleStatus.OFFLINE.name,
    val driverUid: String = "",
    val driverName: String = "",
    val latitude: Double = 0.0,
    val longitude: Double = 0.0,
    val speedKmh: Double = 0.0,
    val headingDeg: Double = 0.0,
    val accuracyM: Double = 0.0,
    val batteryPct: Long = -1L,
    val hasFix: Boolean = false,
    val trackingActive: Boolean = false,
    val lastPingMs: Long = 0L,
    val pingCount: Long = 0L,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    val typeEnum: VehicleType get() = VehicleType.fromRaw(vehicleType)
    val effectiveStatus: VehicleStatus
        get() {
            if (!hasFix) return VehicleStatus.OFFLINE
            val ageMs = System.currentTimeMillis() - lastPingMs
            return if (lastPingMs > 0L && ageMs > 5 * 60 * 1000L && !trackingActive) {
                VehicleStatus.OFFLINE
            } else {
                VehicleStatus.fromRaw(status)
            }
        }
}

@Keep
@IgnoreExtraProperties
data class TrackPoint(
    @DocumentId val id: String = "",
    val fleetId: String = "",
    val vehicleId: String = "",
    val recordedByUid: String = "",
    val memberUids: List<String> = emptyList(),
    val latitude: Double = 0.0,
    val longitude: Double = 0.0,
    val speedKmh: Double = 0.0,
    val headingDeg: Double = 0.0,
    val accuracyM: Double = 0.0,
    val recordedAtMs: Long = 0L,
    @ServerTimestamp val createdAt: Timestamp? = null
)

data class TrackingSessionState(
    val active: Boolean = false,
    val fleetId: String = "",
    val vehicleId: String = "",
    val vehicleName: String = "",
    val latitude: Double = 0.0,
    val longitude: Double = 0.0,
    val speedKmh: Double = 0.0,
    val headingDeg: Double = 0.0,
    val accuracyM: Float = 0f,
    val batteryPct: Int = -1,
    val pingsSent: Long = 0L,
    val lastUploadMs: Long = 0L,
    val statusText: String = "Idle",
    val lastWebhookStatus: String = ""
)
