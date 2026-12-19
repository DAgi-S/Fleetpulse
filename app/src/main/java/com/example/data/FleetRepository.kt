package com.example.data

import android.content.Context
import com.example.R
import com.example.data.model.Fleet
import com.example.data.model.FleetInvite
import com.example.data.model.FleetMember
import com.example.data.model.MemberRole
import com.example.data.model.TrackPoint
import com.example.data.model.UserProfile
import com.example.data.model.Vehicle
import com.example.data.model.VehicleStatus
import com.example.data.model.VehicleType
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await
import java.security.SecureRandom

class FleetRepository(
    private val db: FirebaseFirestore,
    private val auth: FirebaseAuth = Firebase.auth
) {
    constructor(context: Context) : this(
        FirebaseFirestore.getInstance(
            context.applicationContext.getString(R.string.firestore_database_id)
        )
    )

    private val random = SecureRandom()

    private fun requireUserId(): String =
        auth.currentUser?.uid
            ?: throw IllegalStateException("User must be signed in with Google before accessing Firestore.")

    private fun currentDisplayName(): String {
        val user = auth.currentUser
        val name = user?.displayName?.trim().orEmpty()
        if (name.isNotEmpty()) return name.take(80)
        val emailPrefix = user?.email?.substringBefore("@")?.trim().orEmpty()
        return if (emailPrefix.isNotEmpty()) emailPrefix.take(80) else "Fleet User"
    }

    private fun generateInviteCode(): String {
        val alphabet = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
        return buildString(6) {
            repeat(6) { append(alphabet[random.nextInt(alphabet.length)]) }
        }
    }

    // --- Real-time Observers ---

    fun observeUserProfile(userId: String): Flow<UserProfile?> = flow {
        val path = "users/$userId"
        emitAll(
            db.collection("users").document(userId)
                .snapshots()
                .map { snapshot ->
                    if (snapshot.exists()) {
                        snapshot.toObject(
                            UserProfile::class.java,
                            DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                        )
                    } else null
                }
                .catch { error ->
                    logStreamErrorIfSignedIn(userId, error, OperationType.GET, path)
                    throw error
                }
        )
    }

    fun observeFleets(userId: String): Flow<List<Fleet>> = flow {
        val path = "fleets"
        emitAll(
            db.collection("fleets")
                .whereArrayContains("memberUids", userId)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        Fleet::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    ).sortedBy { it.name.lowercase() }
                }
                .catch { error ->
                    logStreamErrorIfSignedIn(userId, error, OperationType.LIST, path)
                    throw error
                }
        )
    }

    fun observeVehicles(fleetId: String, userId: String): Flow<List<Vehicle>> = flow {
        val path = "fleets/$fleetId/vehicles"
        emitAll(
            db.collection("fleets").document(fleetId)
                .collection("vehicles")
                .whereArrayContains("memberUids", userId)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        Vehicle::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    ).sortedBy { it.name.lowercase() }
                }
                .catch { error ->
                    logStreamErrorIfSignedIn(userId, error, OperationType.LIST, path)
                    throw error
                }
        )
    }

    fun observeMembers(fleetId: String, userId: String): Flow<List<FleetMember>> = flow {
        val path = "fleets/$fleetId/members"
        emitAll(
            db.collection("fleets").document(fleetId)
                .collection("members")
                .whereArrayContains("memberUids", userId)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        FleetMember::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    ).sortedWith(
                        compareBy<FleetMember> { it.role != MemberRole.OWNER.name }
                            .thenBy { it.displayName.lowercase() }
                    )
                }
                .catch { error ->
                    logStreamErrorIfSignedIn(userId, error, OperationType.LIST, path)
                    throw error
                }
        )
    }

    fun observeTrackHistory(
        fleetId: String,
        vehicleId: String,
        userId: String,
        limitCount: Long = 150L
    ): Flow<List<TrackPoint>> = flow {
        val path = "fleets/$fleetId/vehicles/$vehicleId/tracks"
        emitAll(
            db.collection("fleets").document(fleetId)
                .collection("vehicles").document(vehicleId)
                .collection("tracks")
                .whereArrayContains("memberUids", userId)
                .limit(limitCount)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        TrackPoint::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    ).sortedBy { it.recordedAtMs }
                }
                .catch { error ->
                    logStreamErrorIfSignedIn(userId, error, OperationType.LIST, path)
                    throw error
                }
        )
    }

    private fun logStreamErrorIfSignedIn(
        uid: String,
        error: Throwable,
        op: OperationType,
        path: String
    ) {
        val firestoreError = generateSequence(error) { it.cause }
            .filterIsInstance<FirebaseFirestoreException>()
            .firstOrNull()
        if (firestoreError == null && error is CancellationException) return
        val exceptionToLog = firestoreError ?: (error as? Exception) ?: return
        if (auth.currentUser?.uid == uid) {
            handleFirestoreError(exceptionToLog, op, path)
        }
    }

    // --- User Profile & Sync Settings ---

    suspend fun ensureUserProfile(): Result<UserProfile> {
        var path = "users/unknown"
        return try {
            val uid = requireUserId()
            val ref = db.collection("users").document(uid)
            path = ref.path
            val snap = ref.get().await()
            if (snap.exists()) {
                val profile = snap.toObject(
                    UserProfile::class.java,
                    DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                ) ?: UserProfile(userId = uid, displayName = currentDisplayName())
                Result.success(profile)
            } else {
                val displayName = currentDisplayName()
                val email = auth.currentUser?.email?.take(120).orEmpty()
                val payload = mapOf<String, Any?>(
                    "userId" to uid,
                    "displayName" to displayName,
                    "email" to email,
                    "activeFleetId" to "",
                    "webhookUrl" to "",
                    "webhookSecret" to "",
                    "webhookEnabled" to false,
                    "pingIntervalSec" to 5L,
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                ).filterValues { it != null }
                ref.set(payload).await()
                Result.success(
                    UserProfile(
                        id = uid,
                        userId = uid,
                        displayName = displayName,
                        email = email,
                        pingIntervalSec = 5L
                    )
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    suspend fun updateActiveFleet(fleetId: String): Result<Unit> {
        var path = "users/unknown"
        return try {
            val uid = requireUserId()
            val ref = db.collection("users").document(uid)
            path = ref.path
            ref.update(
                mapOf(
                    "activeFleetId" to fleetId.take(128),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun saveWebhookSettings(
        webhookUrl: String,
        webhookSecret: String,
        webhookEnabled: Boolean,
        pingIntervalSec: Int
    ): Result<Unit> {
        var path = "users/unknown"
        return try {
            val uid = requireUserId()
            val cleanUrl = webhookUrl.trim().take(500)
            require(
                cleanUrl.isEmpty() ||
                    cleanUrl.startsWith("https://") ||
                    cleanUrl.startsWith("http://")
            ) { "Webhook URL must start with http:// or https://" }
            val clampedInterval = pingIntervalSec.coerceIn(3, 300).toLong()
            val ref = db.collection("users").document(uid)
            path = ref.path
            ref.update(
                mapOf(
                    "webhookUrl" to cleanUrl,
                    "webhookSecret" to webhookSecret.trim().take(200),
                    "webhookEnabled" to webhookEnabled,
                    "pingIntervalSec" to clampedInterval,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    // --- Fleet Lifecycle (Create, Join via Invite Code, Leave) ---

    suspend fun createFleet(name: String): Result<Fleet> {
        var path = "fleets"
        return try {
            val uid = requireUserId()
            val cleanName = name.trim().take(80)
            require(cleanName.isNotEmpty()) { "Fleet name cannot be empty." }

            val fleetRef = db.collection("fleets").document()
            path = fleetRef.path
            val fleetId = fleetRef.id

            // Retry invite code once if collision occurs
            var inviteCode = generateInviteCode()
            val existingInvite = db.collection("fleetInvites").document(inviteCode).get().await()
            if (existingInvite.exists()) {
                inviteCode = generateInviteCode()
            }

            val inviteRef = db.collection("fleetInvites").document(inviteCode)
            val memberRef = fleetRef.collection("members").document(uid)

            val fleetPayload = mapOf(
                "ownerId" to uid,
                "name" to cleanName,
                "inviteCode" to inviteCode,
                "memberUids" to listOf(uid),
                "vehicleIds" to emptyList<String>(),
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            )
            val invitePayload = mapOf(
                "inviteCode" to inviteCode,
                "fleetId" to fleetId,
                "fleetName" to cleanName,
                "ownerId" to uid,
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            )
            val memberPayload = mapOf(
                "userId" to uid,
                "fleetId" to fleetId,
                "displayName" to currentDisplayName(),
                "role" to MemberRole.OWNER.name,
                "assignedVehicleId" to "",
                "assignedVehicleName" to "",
                "lastSeenMs" to System.currentTimeMillis(),
                "memberUids" to listOf(uid),
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            )

            // Create fleet and invite first so rule exists() checks pass cleanly
            fleetRef.set(fleetPayload).await()
            inviteRef.set(invitePayload).await()
            memberRef.set(memberPayload).await()
            updateActiveFleet(fleetId)

            Result.success(
                Fleet(
                    id = fleetId,
                    ownerId = uid,
                    name = cleanName,
                    inviteCode = inviteCode,
                    memberUids = listOf(uid),
                    vehicleIds = emptyList()
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, path)
            Result.failure(e)
        }
    }

    suspend fun joinFleetByCode(rawCode: String): Result<Fleet> {
        var path = "fleetInvites"
        return try {
            val uid = requireUserId()
            val code = rawCode.trim().uppercase().replace(" ", "").replace("-", "")
            require(code.length in 6..12 && code.all { it.isLetterOrDigit() }) {
                "Enter a valid 6-character invite code."
            }

            val inviteRef = db.collection("fleetInvites").document(code)
            path = inviteRef.path
            val inviteSnap = inviteRef.get().await()
            if (!inviteSnap.exists()) {
                return Result.failure(IllegalArgumentException("Invite code '$code' not found."))
            }
            val invite = inviteSnap.toObject(
                FleetInvite::class.java,
                DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
            ) ?: return Result.failure(IllegalArgumentException("Invalid invite record."))

            val fleetRef = db.collection("fleets").document(invite.fleetId)
            path = fleetRef.path

            // Try adding self to fleet (idempotent if already joined)
            try {
                fleetRef.update(
                    mapOf(
                        "memberUids" to FieldValue.arrayUnion(uid),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            } catch (joinErr: FirebaseFirestoreException) {
                // If already a member, reading fleet below will succeed
                if (joinErr.code != FirebaseFirestoreException.Code.PERMISSION_DENIED) {
                    throw joinErr
                }
            }

            val fleetSnap = fleetRef.get().await()
            val fleet = fleetSnap.toObject(
                Fleet::class.java,
                DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
            ) ?: return Result.failure(IllegalStateException("Could not load fleet after joining."))

            val updatedMembers = (fleet.memberUids + uid).distinct()

            // Create or refresh own member doc
            val ownMemberRef = fleetRef.collection("members").document(uid)
            val ownMemberSnap = ownMemberRef.get().await()
            if (!ownMemberSnap.exists()) {
                ownMemberRef.set(
                    mapOf(
                        "userId" to uid,
                        "fleetId" to fleet.id,
                        "displayName" to currentDisplayName(),
                        "role" to MemberRole.DRIVER.name,
                        "assignedVehicleId" to "",
                        "assignedVehicleName" to "",
                        "lastSeenMs" to System.currentTimeMillis(),
                        "memberUids" to updatedMembers,
                        "createdAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            }

            // Sync self into existing member docs and vehicle docs (single-doc updates, zero list before join)
            for (existingMemberUid in fleet.memberUids) {
                if (existingMemberUid == uid) continue
                try {
                    fleetRef.collection("members").document(existingMemberUid).update(
                        mapOf(
                            "memberUids" to FieldValue.arrayUnion(uid),
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                    ).await()
                } catch (_: Exception) {
                    // Skip if doc already updated or missing
                }
            }
            for (vehicleId in fleet.vehicleIds) {
                try {
                    fleetRef.collection("vehicles").document(vehicleId).update(
                        mapOf(
                            "memberUids" to FieldValue.arrayUnion(uid),
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                    ).await()
                } catch (_: Exception) {
                    // Skip if vehicle deleted or already synced
                }
            }

            updateActiveFleet(fleet.id)
            Result.success(fleet.copy(memberUids = updatedMembers))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    suspend fun updateMemberRole(
        fleetId: String,
        memberUid: String,
        role: MemberRole
    ): Result<Unit> {
        val path = "fleets/$fleetId/members/$memberUid"
        return try {
            requireUserId()
            db.collection("fleets").document(fleetId)
                .collection("members").document(memberUid)
                .update(
                    mapOf(
                        "role" to role.name,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun leaveFleet(fleet: Fleet): Result<Unit> {
        val path = "fleets/${fleet.id}"
        return try {
            val uid = requireUserId()
            require(fleet.ownerId != uid) { "Fleet owner cannot leave the fleet." }
            val fleetRef = db.collection("fleets").document(fleet.id)
            fleetRef.collection("members").document(uid).delete().await()
            fleetRef.update(
                mapOf(
                    "memberUids" to FieldValue.arrayRemove(uid),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    // --- Vehicles CRUD ---

    suspend fun addVehicle(
        fleet: Fleet,
        name: String,
        plateNumber: String,
        vehicleType: VehicleType
    ): Result<Vehicle> {
        var path = "fleets/${fleet.id}/vehicles"
        return try {
            val uid = requireUserId()
            val cleanName = name.trim().take(60)
            require(cleanName.isNotEmpty()) { "Vehicle name cannot be empty." }
            require(fleet.vehicleIds.size < 50) { "Maximum of 50 vehicles per fleet reached." }
            val cleanPlate = plateNumber.trim().uppercase().take(24)

            val fleetRef = db.collection("fleets").document(fleet.id)
            val vehicleRef = fleetRef.collection("vehicles").document()
            path = vehicleRef.path
            val members = (fleet.memberUids + uid).distinct()

            val payload = mapOf(
                "fleetId" to fleet.id,
                "ownerId" to uid,
                "memberUids" to members,
                "name" to cleanName,
                "plateNumber" to cleanPlate,
                "vehicleType" to vehicleType.name,
                "status" to VehicleStatus.OFFLINE.name,
                "driverUid" to "",
                "driverName" to "",
                "latitude" to 0.0,
                "longitude" to 0.0,
                "speedKmh" to 0.0,
                "headingDeg" to 0.0,
                "accuracyM" to 0.0,
                "batteryPct" to -1L,
                "hasFix" to false,
                "trackingActive" to false,
                "lastPingMs" to 0L,
                "pingCount" to 0L,
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            )
            vehicleRef.set(payload).await()
            fleetRef.update(
                mapOf(
                    "vehicleIds" to FieldValue.arrayUnion(vehicleRef.id),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()

            Result.success(
                Vehicle(
                    id = vehicleRef.id,
                    fleetId = fleet.id,
                    ownerId = uid,
                    memberUids = members,
                    name = cleanName,
                    plateNumber = cleanPlate,
                    vehicleType = vehicleType.name
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, path)
            Result.failure(e)
        }
    }

    suspend fun updateVehicleDetails(
        fleetId: String,
        vehicleId: String,
        name: String,
        plateNumber: String,
        vehicleType: VehicleType
    ): Result<Unit> {
        val path = "fleets/$fleetId/vehicles/$vehicleId"
        return try {
            requireUserId()
            val cleanName = name.trim().take(60)
            require(cleanName.isNotEmpty()) { "Vehicle name cannot be empty." }
            db.collection("fleets").document(fleetId)
                .collection("vehicles").document(vehicleId)
                .update(
                    mapOf(
                        "name" to cleanName,
                        "plateNumber" to plateNumber.trim().uppercase().take(24),
                        "vehicleType" to vehicleType.name,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun deleteVehicle(fleetId: String, vehicleId: String): Result<Unit> {
        val path = "fleets/$fleetId/vehicles/$vehicleId"
        return try {
            requireUserId()
            val fleetRef = db.collection("fleets").document(fleetId)
            fleetRef.collection("vehicles").document(vehicleId).delete().await()
            try {
                fleetRef.update(
                    mapOf(
                        "vehicleIds" to FieldValue.arrayRemove(vehicleId),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            } catch (_: Exception) {
                // Non-owner creator cleanup fallback
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, path)
            Result.failure(e)
        }
    }

    // --- Live GPS Telemetry Upload ---

    suspend fun publishGpsFix(
        fleetId: String,
        vehicleId: String,
        latitude: Double,
        longitude: Double,
        speedKmh: Double,
        headingDeg: Double,
        accuracyM: Double,
        batteryPct: Int,
        trackingActive: Boolean,
        recordTrackPoint: Boolean
    ): Result<Unit> {
        val path = "fleets/$fleetId/vehicles/$vehicleId"
        return try {
            val uid = requireUserId()
            val safeLat = latitude.coerceIn(-90.0, 90.0)
            val safeLng = longitude.coerceIn(-180.0, 180.0)
            val safeSpeed = speedKmh.coerceIn(0.0, 400.0)
            val safeHeading = ((headingDeg % 360.0) + 360.0) % 360.0
            val safeAcc = accuracyM.coerceIn(0.0, 50000.0)
            val safeBattery = batteryPct.coerceIn(-1, 100).toLong()
            val nowMs = System.currentTimeMillis()
            val status = if (safeSpeed >= 3.0) VehicleStatus.MOVING.name else VehicleStatus.IDLE.name
            val driverName = currentDisplayName()

            val vehicleRef = db.collection("fleets").document(fleetId)
                .collection("vehicles").document(vehicleId)

            vehicleRef.update(
                mapOf(
                    "status" to status,
                    "driverUid" to uid,
                    "driverName" to driverName,
                    "latitude" to safeLat,
                    "longitude" to safeLng,
                    "speedKmh" to safeSpeed,
                    "headingDeg" to safeHeading,
                    "accuracyM" to safeAcc,
                    "batteryPct" to safeBattery,
                    "hasFix" to true,
                    "trackingActive" to trackingActive,
                    "lastPingMs" to nowMs,
                    "pingCount" to FieldValue.increment(1L),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()

            if (recordTrackPoint) {
                val vehicleSnap = vehicleRef.get().await()
                val rawMembers = vehicleSnap.get("memberUids") as? List<*>
                val members = rawMembers?.filterIsInstance<String>().orEmpty()
                    .ifEmpty { listOf(uid) }
                val trackRef = vehicleRef.collection("tracks").document()
                trackRef.set(
                    mapOf(
                        "fleetId" to fleetId,
                        "vehicleId" to vehicleId,
                        "recordedByUid" to uid,
                        "memberUids" to members,
                        "latitude" to safeLat,
                        "longitude" to safeLng,
                        "speedKmh" to safeSpeed,
                        "headingDeg" to safeHeading,
                        "accuracyM" to safeAcc,
                        "recordedAtMs" to nowMs,
                        "createdAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            }

            // Update member heartbeat silently
            try {
                db.collection("fleets").document(fleetId)
                    .collection("members").document(uid)
                    .update(
                        mapOf(
                            "assignedVehicleId" to vehicleId,
                            "lastSeenMs" to nowMs,
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                    ).await()
            } catch (_: Exception) {
                // Non-fatal
            }

            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun markVehicleTrackingStopped(fleetId: String, vehicleId: String): Result<Unit> {
        val path = "fleets/$fleetId/vehicles/$vehicleId"
        return try {
            requireUserId()
            db.collection("fleets").document(fleetId)
                .collection("vehicles").document(vehicleId)
                .update(
                    mapOf(
                        "trackingActive" to false,
                        "status" to VehicleStatus.IDLE.name,
                        "speedKmh" to 0.0,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }
}
