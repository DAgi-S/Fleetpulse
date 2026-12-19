package com.example.service

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.location.Location
import android.os.BatteryManager
import android.os.Build
import android.os.IBinder
import android.os.Looper
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R
import com.example.data.FleetRepository
import com.example.data.model.TrackingSessionState
import com.example.util.LaptopExportHelper
import com.google.android.gms.location.FusedLocationProviderClient
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.util.Locale

class LocationTrackingService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private lateinit var fusedClient: FusedLocationProviderClient
    private lateinit var repository: FleetRepository
    private var locationCallback: LocationCallback? = null

    private var activeFleetId: String = ""
    private var activeVehicleId: String = ""
    private var activeVehicleName: String = ""
    private var intervalSec: Long = 5L
    private var webhookEnabled: Boolean = false
    private var webhookUrl: String = ""
    private var webhookSecret: String = ""
    private var lastTrackSavedMs: Long = 0L
    private var lastTrackLocation: Location? = null

    override fun onCreate() {
        super.onCreate()
        fusedClient = LocationServices.getFusedLocationProviderClient(this)
        repository = FleetRepository(applicationContext)
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopTrackingInternal(updateRemote = true)
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_START, null -> {
                activeFleetId = intent?.getStringExtra(EXTRA_FLEET_ID).orEmpty()
                activeVehicleId = intent?.getStringExtra(EXTRA_VEHICLE_ID).orEmpty()
                activeVehicleName = intent?.getStringExtra(EXTRA_VEHICLE_NAME).orEmpty().ifEmpty { "Vehicle" }
                intervalSec = (intent?.getLongExtra(EXTRA_INTERVAL_SEC, 5L) ?: 5L).coerceIn(3L, 300L)
                webhookEnabled = intent?.getBooleanExtra(EXTRA_WEBHOOK_ENABLED, false) ?: false
                webhookUrl = intent?.getStringExtra(EXTRA_WEBHOOK_URL).orEmpty()
                webhookSecret = intent?.getStringExtra(EXTRA_WEBHOOK_SECRET).orEmpty()

                if (activeFleetId.isBlank() || activeVehicleId.isBlank() || Firebase.auth.currentUser == null) {
                    stopSelf()
                    return START_NOT_STICKY
                }
                if (!hasLocationPermission()) {
                    _sessionState.update {
                        it.copy(active = false, statusText = "Location permission required")
                    }
                    stopSelf()
                    return START_NOT_STICKY
                }

                startForegroundCompat(buildNotification("Acquiring GPS signal…"))
                _sessionState.value = TrackingSessionState(
                    active = true,
                    fleetId = activeFleetId,
                    vehicleId = activeVehicleId,
                    vehicleName = activeVehicleName,
                    batteryPct = readBatteryPct(),
                    statusText = "Waiting for GPS fix…"
                )
                beginLocationUpdates()
                return START_STICKY
            }
            else -> return START_NOT_STICKY
        }
    }

    private fun startForegroundCompat(notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun hasLocationPermission(): Boolean {
        val fine = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION)
        val coarse = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION)
        return fine == PackageManager.PERMISSION_GRANTED || coarse == PackageManager.PERMISSION_GRANTED
    }

    @Suppress("MissingPermission")
    private fun beginLocationUpdates() {
        locationCallback?.let { fusedClient.removeLocationUpdates(it) }

        val callback = object : LocationCallback() {
            override fun onLocationResult(result: LocationResult) {
                val loc = result.lastLocation ?: return
                handleNewLocation(loc)
            }
        }
        locationCallback = callback

        val request = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, intervalSec * 1000L)
            .setMinUpdateIntervalMillis((intervalSec * 1000L / 2L).coerceAtLeast(2000L))
            .setWaitForAccurateLocation(false)
            .build()

        try {
            fusedClient.lastLocation.addOnSuccessListener { loc ->
                if (loc != null) handleNewLocation(loc)
            }
            fusedClient.requestLocationUpdates(request, callback, Looper.getMainLooper())
        } catch (e: SecurityException) {
            Log.e(TAG, "Location permission missing", e)
            _sessionState.update { it.copy(active = false, statusText = "Location permission denied") }
            stopSelf()
        }
    }

    private fun handleNewLocation(location: Location) {
        if (Firebase.auth.currentUser == null) {
            stopSelf()
            return
        }
        val speedKmh = if (location.hasSpeed()) (location.speed * 3.6).coerceIn(0.0, 400.0) else 0.0
        val headingDeg = if (location.hasBearing()) location.bearing.toDouble() else 0.0
        val accuracyM = if (location.hasAccuracy()) location.accuracy.toDouble() else 0.0
        val battery = readBatteryPct()
        val nowMs = System.currentTimeMillis()

        val distMoved = lastTrackLocation?.distanceTo(location) ?: Float.MAX_VALUE
        val shouldRecordTrack = (nowMs - lastTrackSavedMs >= 15_000L) || distMoved >= 25f
        if (shouldRecordTrack) {
            lastTrackSavedMs = nowMs
            lastTrackLocation = location
        }

        val notifText = String.format(
            Locale.US,
            "%.1f km/h · ±%.0fm · Live",
            speedKmh,
            accuracyM
        )
        updateNotification(notifText)

        serviceScope.launch {
            val result = repository.publishGpsFix(
                fleetId = activeFleetId,
                vehicleId = activeVehicleId,
                latitude = location.latitude,
                longitude = location.longitude,
                speedKmh = speedKmh,
                headingDeg = headingDeg,
                accuracyM = accuracyM,
                batteryPct = battery,
                trackingActive = true,
                recordTrackPoint = shouldRecordTrack
            )

            var webhookStatus = _sessionState.value.lastWebhookStatus
            if (webhookEnabled && webhookUrl.isNotBlank()) {
                val payload = JSONObject().apply {
                    put("fleetId", activeFleetId)
                    put("vehicleId", activeVehicleId)
                    put("vehicleName", activeVehicleName)
                    put("driverUid", Firebase.auth.currentUser?.uid.orEmpty())
                    put("latitude", location.latitude)
                    put("longitude", location.longitude)
                    put("speedKmh", speedKmh)
                    put("headingDeg", headingDeg)
                    put("accuracyM", accuracyM)
                    put("batteryPct", battery)
                    put("timestampMs", nowMs)
                }
                val whRes = LaptopExportHelper.postWebhookTelemetry(webhookUrl, webhookSecret, payload)
                webhookStatus = whRes.fold(
                    onSuccess = { "Synced $it" },
                    onFailure = { "Webhook err: ${it.message?.take(40)}" }
                )
            }

            _sessionState.update { prev ->
                prev.copy(
                    active = true,
                    latitude = location.latitude,
                    longitude = location.longitude,
                    speedKmh = speedKmh,
                    headingDeg = headingDeg,
                    accuracyM = accuracyM.toFloat(),
                    batteryPct = battery,
                    pingsSent = if (result.isSuccess) prev.pingsSent + 1L else prev.pingsSent,
                    lastUploadMs = if (result.isSuccess) nowMs else prev.lastUploadMs,
                    statusText = if (result.isSuccess) {
                        String.format(Locale.US, "Live · ±%.0fm", accuracyM)
                    } else {
                        "Upload failed: ${result.exceptionOrNull()?.message?.take(36) ?: "retry"}"
                    },
                    lastWebhookStatus = webhookStatus
                )
            }
        }
    }

    private fun readBatteryPct(): Int {
        return try {
            val bm = getSystemService(Context.BATTERY_SERVICE) as BatteryManager
            bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY).coerceIn(-1, 100)
        } catch (_: Exception) {
            -1
        }
    }

    private fun stopTrackingInternal(updateRemote: Boolean) {
        locationCallback?.let { fusedClient.removeLocationUpdates(it) }
        locationCallback = null
        val fleet = activeFleetId
        val vehicle = activeVehicleId
        if (updateRemote && fleet.isNotBlank() && vehicle.isNotBlank() && Firebase.auth.currentUser != null) {
            serviceScope.launch {
                repository.markVehicleTrackingStopped(fleet, vehicle)
            }
        }
        _sessionState.update { TrackingSessionState(active = false, statusText = "Stopped") }
        stopForeground(STOP_FOREGROUND_REMOVE)
    }

    override fun onDestroy() {
        locationCallback?.let { fusedClient.removeLocationUpdates(it) }
        serviceScope.cancel()
        _sessionState.update { it.copy(active = false, statusText = "Idle") }
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.tracking_channel_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = getString(R.string.tracking_channel_desc)
                setShowBadge(false)
            }
            val nm = getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(content: String): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val openPending = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stopIntent = Intent(this, LocationTrackingService::class.java).apply {
            action = ACTION_STOP
        }
        val stopPending = PendingIntent.getService(
            this,
            1,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setContentTitle("FleetPulse: $activeVehicleName")
            .setContentText(content)
            .setOngoing(true)
            .setContentIntent(openPending)
            .addAction(android.R.drawable.ic_media_pause, "Stop", stopPending)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
    }

    private fun updateNotification(content: String) {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(NOTIFICATION_ID, buildNotification(content))
    }

    companion object {
        private const val TAG = "LocationTrackingSvc"
        private const val CHANNEL_ID = "fleetpulse_tracking"
        private const val NOTIFICATION_ID = 4102

        const val ACTION_START = "com.example.action.START_TRACKING"
        const val ACTION_STOP = "com.example.action.STOP_TRACKING"

        const val EXTRA_FLEET_ID = "fleet_id"
        const val EXTRA_VEHICLE_ID = "vehicle_id"
        const val EXTRA_VEHICLE_NAME = "vehicle_name"
        const val EXTRA_INTERVAL_SEC = "interval_sec"
        const val EXTRA_WEBHOOK_ENABLED = "webhook_enabled"
        const val EXTRA_WEBHOOK_URL = "webhook_url"
        const val EXTRA_WEBHOOK_SECRET = "webhook_secret"

        private val _sessionState = MutableStateFlow(TrackingSessionState())
        val sessionState: StateFlow<TrackingSessionState> = _sessionState.asStateFlow()

        fun start(
            context: Context,
            fleetId: String,
            vehicleId: String,
            vehicleName: String,
            intervalSec: Long,
            webhookEnabled: Boolean,
            webhookUrl: String,
            webhookSecret: String
        ) {
            val intent = Intent(context, LocationTrackingService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_FLEET_ID, fleetId)
                putExtra(EXTRA_VEHICLE_ID, vehicleId)
                putExtra(EXTRA_VEHICLE_NAME, vehicleName)
                putExtra(EXTRA_INTERVAL_SEC, intervalSec)
                putExtra(EXTRA_WEBHOOK_ENABLED, webhookEnabled)
                putExtra(EXTRA_WEBHOOK_URL, webhookUrl)
                putExtra(EXTRA_WEBHOOK_SECRET, webhookSecret)
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun stop(context: Context) {
            val intent = Intent(context, LocationTrackingService::class.java).apply {
                action = ACTION_STOP
            }
            context.startService(intent)
        }
    }
}
