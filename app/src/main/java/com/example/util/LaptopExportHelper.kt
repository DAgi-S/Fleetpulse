package com.example.util

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import com.example.R
import com.example.data.model.Fleet
import com.example.data.model.TrackPoint
import com.example.data.model.Vehicle
import com.google.firebase.FirebaseApp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

object LaptopExportHelper {

    private val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .writeTimeout(8, TimeUnit.SECONDS)
            .readTimeout(8, TimeUnit.SECONDS)
            .build()
    }

    private fun jsEscape(value: String): String =
        value
            .replace("\\", "\\\\")
            .replace("\"", "\\\"")
            .replace("\n", "")
            .replace("\r", "")
            .replace("<", "\\u003c")

    fun shareLaptopDashboardHtml(context: Context, fleet: Fleet): Result<Unit> = runCatching {
        val opts = FirebaseApp.getInstance().options
        val apiKey = opts.apiKey
        val projectId = opts.projectId.orEmpty()
        val appId = opts.applicationId
        val databaseId = context.getString(R.string.firestore_database_id)
        val authDomain = "$projectId.firebaseapp.com"

        val html = """<!DOCTYPE html>
<html lang="en">
<head>
<meta charset="UTF-8" />
<meta name="viewport" content="width=device-width, initial-scale=1.0" />
<title>FleetPulse Live — ${fleet.name.replace("<", "&lt;").replace(">", "&gt;")}</title>
<link rel="stylesheet" href="https://unpkg.com/leaflet@1.9.4/dist/leaflet.css" />
<script src="https://unpkg.com/leaflet@1.9.4/dist/leaflet.js"></script>
<style>
  * { box-sizing: border-box; margin: 0; padding: 0; }
  body { font-family: -apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, sans-serif; background: #0B1220; color: #F1F5F9; height: 100vh; display: flex; flex-direction: column; overflow: hidden; }
  header { height: 58px; background: #111A2C; border-bottom: 1px solid #23304A; display: flex; align-items: center; justify-content: space-between; padding: 0 20px; }
  .brand { display: flex; align-items: center; gap: 10px; font-weight: 700; font-size: 17px; letter-spacing: -0.3px; }
  .dot { width: 10px; height: 10px; border-radius: 50%; background: #00D2B4; box-shadow: 0 0 10px #00D2B4; }
  .code { font-family: monospace; background: #1A253A; padding: 4px 10px; border-radius: 6px; color: #00D2B4; font-size: 13px; border: 1px solid #2E3D5A; }
  main { flex: 1; display: flex; overflow: hidden; }
  aside { width: 320px; background: #111A2C; border-right: 1px solid #23304A; overflow-y: auto; padding: 14px; display: flex; flex-direction: column; gap: 10px; }
  #map { flex: 1; background: #0B1220; }
  .card { background: #1A253A; border: 1px solid #2E3D5A; border-radius: 12px; padding: 12px; cursor: pointer; transition: border-color .15s; }
  .card:hover { border-color: #00D2B4; }
  .row { display: flex; justify-content: space-between; align-items: center; }
  .badge { font-size: 11px; font-weight: 700; padding: 2px 8px; border-radius: 99px; }
  .MOVING { background: rgba(0,210,180,.18); color: #00D2B4; }
  .IDLE { background: rgba(245,158,11,.18); color: #F59E0B; }
  .OFFLINE { background: rgba(148,163,184,.18); color: #94A3B8; }
  .meta { font-family: monospace; font-size: 12px; color: #94A3B8; margin-top: 6px; }
  button { background: #00D2B4; color: #00201B; border: none; border-radius: 8px; padding: 8px 14px; font-weight: 700; cursor: pointer; }
  button.secondary { background: #1A253A; color: #F1F5F9; border: 1px solid #2E3D5A; }
  #authGate { position: fixed; inset: 0; background: rgba(11,18,32,0.96); display: flex; align-items: center; justify-content: center; z-index: 9999; }
  .authBox { background: #111A2C; border: 1px solid #2E3D5A; border-radius: 18px; padding: 32px; max-width: 400px; text-align: center; }
  .authBox h2 { margin-bottom: 10px; }
  .authBox p { color: #94A3B8; font-size: 14px; margin-bottom: 20px; line-height: 1.5; }
  .hidden { display: none !important; }
  .err { color: #EF4444; font-size: 12px; margin-top: 10px; }
</style>
</head>
<body>
<div id="authGate">
  <div class="authBox">
    <h2>FleetPulse Laptop Live View</h2>
    <p>Sign in with the same Google account you use in the FleetPulse Android app to live-track <strong>${fleet.name.replace("<", "&lt;").replace(">", "&gt;")}</strong>.</p>
    <button id="signInBtn">Sign in with Google</button>
    <div id="authErr" class="err"></div>
  </div>
</div>
<header>
  <div class="brand"><span class="dot"></span><span>FleetPulse — ${fleet.name.replace("<", "&lt;").replace(">", "&gt;")}</span></div>
  <div style="display:flex;align-items:center;gap:10px;">
    <span class="code">CODE: ${jsEscape(fleet.inviteCode)}</span>
    <button class="secondary" id="fitBtn">Fit All</button>
    <button class="secondary hidden" id="signOutBtn">Sign out</button>
  </div>
</header>
<main>
  <aside id="vehicleList"><div style="color:#94A3B8;font-size:13px;">Waiting for vehicles...</div></aside>
  <div id="map"></div>
</main>
<script type="module">
  import { initializeApp } from "https://www.gstatic.com/firebasejs/11.6.0/firebase-app.js";
  import { getAuth, GoogleAuthProvider, signInWithPopup, signOut, onAuthStateChanged } from "https://www.gstatic.com/firebasejs/11.6.0/firebase-auth.js";
  import { getFirestore, collection, query, where, onSnapshot } from "https://www.gstatic.com/firebasejs/11.6.0/firebase-firestore.js";

  const firebaseConfig = {
    apiKey: "${jsEscape(apiKey)}",
    authDomain: "${jsEscape(authDomain)}",
    projectId: "${jsEscape(projectId)}",
    appId: "${jsEscape(appId)}"
  };
  const FLEET_ID = "${jsEscape(fleet.id)}";
  const DATABASE_ID = "${jsEscape(databaseId)}";

  const app = initializeApp(firebaseConfig);
  const auth = getAuth(app);
  const db = getFirestore(app, DATABASE_ID);

  const map = L.map("map").setView([20, 0], 2);
  L.tileLayer("https://{s}.basemaps.cartocdn.com/dark_all/{z}/{x}/{y}{r}.png", {
    attribution: "&copy; OpenStreetMap &copy; CARTO",
    maxZoom: 19
  }).addTo(map);

  const markers = new Map();
  let lastVehicles = [];
  let unsub = null;

  document.getElementById("signInBtn").onclick = async () => {
    try { await signInWithPopup(auth, new GoogleAuthProvider()); }
    catch (e) { document.getElementById("authErr").textContent = e.message; }
  };
  document.getElementById("signOutBtn").onclick = () => signOut(auth);
  document.getElementById("fitBtn").onclick = () => fitAll();

  function fitAll() {
    const pts = lastVehicles.filter(v => v.hasFix).map(v => [v.latitude, v.longitude]);
    if (pts.length === 1) map.setView(pts[0], 15);
    else if (pts.length > 1) map.fitBounds(pts, { padding: [50, 50] });
  }

  onAuthStateChanged(auth, (user) => {
    if (unsub) { unsub(); unsub = null; }
    if (!user) {
      document.getElementById("authGate").classList.remove("hidden");
      document.getElementById("signOutBtn").classList.add("hidden");
      return;
    }
    document.getElementById("authGate").classList.add("hidden");
    document.getElementById("signOutBtn").classList.remove("hidden");

    const q = query(
      collection(db, "fleets", FLEET_ID, "vehicles"),
      where("memberUids", "array-contains", user.uid)
    );
    unsub = onSnapshot(q, (snap) => {
      lastVehicles = snap.docs.map(d => ({ id: d.id, ...d.data() }));
      render(lastVehicles);
    }, (err) => {
      document.getElementById("vehicleList").innerHTML = "<div class='err'>" + err.message + "</div>";
    });
  });

  function render(vehicles) {
    const listEl = document.getElementById("vehicleList");
    if (!vehicles.length) {
      listEl.innerHTML = "<div style='color:#94A3B8;font-size:13px;'>No vehicles in this fleet yet. Add one in the Android app.</div>";
      return;
    }
    listEl.innerHTML = "";
    vehicles.forEach((v) => {
      const card = document.createElement("div");
      card.className = "card";
      const spd = Number(v.speedKmh || 0).toFixed(1);
      const age = v.lastPingMs ? Math.max(0, Math.round((Date.now() - v.lastPingMs) / 1000)) + "s ago" : "No fix";
      card.innerHTML = "<div class='row'><strong>" + (v.name || "Vehicle") + "</strong><span class='badge " + (v.status || "OFFLINE") + "'>" + (v.status || "OFFLINE") + "</span></div>" +
        "<div class='meta'>" + (v.plateNumber || "-") + " · " + spd + " km/h · " + age + "</div>" +
        (v.hasFix ? "<div class='meta'>" + Number(v.latitude).toFixed(5) + ", " + Number(v.longitude).toFixed(5) + "</div>" : "<div class='meta'>Waiting for GPS broadcast</div>");
      card.onclick = () => { if (v.hasFix) map.setView([v.latitude, v.longitude], 16); };
      listEl.appendChild(card);

      if (v.hasFix) {
        const pos = [v.latitude, v.longitude];
        const color = v.status === "MOVING" ? "#00D2B4" : (v.status === "IDLE" ? "#F59E0B" : "#94A3B8");
        if (markers.has(v.id)) {
          markers.get(v.id).setLatLng(pos).setStyle({ color, fillColor: color }).setPopupContent("<strong>" + v.name + "</strong><br>" + spd + " km/h · " + (v.driverName || ""));
        } else {
          const m = L.circleMarker(pos, { radius: 9, color, fillColor: color, fillOpacity: 0.9, weight: 2 })
            .addTo(map).bindPopup("<strong>" + v.name + "</strong><br>" + spd + " km/h · " + (v.driverName || ""));
          markers.set(v.id, m);
        }
      }
    });
  }
</script>
</body>
</html>"""

        val dir = File(context.cacheDir, "exports").apply { mkdirs() }
        val file = File(dir, "FleetPulse_Laptop_Dashboard.html")
        file.writeText(html, Charsets.UTF_8)
        shareFile(
            context = context,
            file = file,
            mimeType = "text/html",
            title = "Share FleetPulse Laptop Dashboard"
        )
    }

    fun shareVehicleCsv(
        context: Context,
        vehicle: Vehicle,
        tracks: List<TrackPoint>
    ): Result<Unit> = runCatching {
        val sdf = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US)
        val csv = buildString {
            appendLine("timestamp_iso,epoch_ms,vehicle_name,plate,latitude,longitude,speed_kmh,heading_deg,accuracy_m")
            val safeName = vehicle.name.replace(",", " ")
            val safePlate = vehicle.plateNumber.replace(",", " ")
            if (tracks.isNotEmpty()) {
                tracks.forEach { p ->
                    appendLine(
                        "${sdf.format(Date(p.recordedAtMs))},${p.recordedAtMs},$safeName,$safePlate," +
                            "${p.latitude},${p.longitude},${p.speedKmh},${p.headingDeg},${p.accuracyM}"
                    )
                }
            } else if (vehicle.hasFix) {
                appendLine(
                    "${sdf.format(Date(vehicle.lastPingMs))},${vehicle.lastPingMs},$safeName,$safePlate," +
                        "${vehicle.latitude},${vehicle.longitude},${vehicle.speedKmh},${vehicle.headingDeg},${vehicle.accuracyM}"
                )
            }
        }
        val slug = vehicle.name.lowercase(Locale.US).replace(Regex("[^a-z0-9]+"), "_").trim('_')
            .ifEmpty { "vehicle" }
        val dir = File(context.cacheDir, "exports").apply { mkdirs() }
        val file = File(dir, "fleetpulse_${slug}_route.csv")
        file.writeText(csv, Charsets.UTF_8)
        shareFile(
            context = context,
            file = file,
            mimeType = "text/csv",
            title = "Export ${vehicle.name} GPS Route CSV"
        )
    }

    private fun shareFile(context: Context, file: File, mimeType: String, title: String) {
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            file
        )
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = mimeType
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, title)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val chooser = Intent.createChooser(intent, title).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(chooser)
    }

    suspend fun postWebhookTelemetry(
        url: String,
        secret: String,
        payloadJson: JSONObject
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            require(url.startsWith("http://") || url.startsWith("https://")) {
                "URL must start with http:// or https://"
            }
            val body = payloadJson.toString()
                .toRequestBody("application/json; charset=utf-8".toMediaType())
            val reqBuilder = Request.Builder()
                .url(url)
                .post(body)
                .header("Content-Type", "application/json")
            if (secret.isNotBlank()) {
                reqBuilder.header("Authorization", "Bearer $secret")
            }
            val start = System.currentTimeMillis()
            httpClient.newCall(reqBuilder.build()).execute().use { response ->
                val elapsed = System.currentTimeMillis() - start
                if (response.isSuccessful) {
                    "HTTP ${response.code} (${elapsed}ms)"
                } else {
                    error("HTTP ${response.code} ${response.message}")
                }
            }
        }
    }
}
