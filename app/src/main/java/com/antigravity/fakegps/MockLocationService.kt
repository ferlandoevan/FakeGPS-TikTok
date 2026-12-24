package com.antigravity.fakegps

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.location.Criteria
import android.location.Location
import android.location.LocationManager
import android.location.provider.ProviderProperties
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import com.google.android.gms.location.FusedLocationProviderClient
import com.google.android.gms.location.LocationServices
import kotlin.random.Random

class MockLocationService : Service() {

    companion object {
        const val ACTION_START = "com.antigravity.fakegps.ACTION_START"
        const val ACTION_STOP = "com.antigravity.fakegps.ACTION_STOP"
        const val EXTRA_LAT = "extra_lat"
        const val EXTRA_LNG = "extra_lng"
        const val EXTRA_LABEL = "extra_label"

        const val BROADCAST_STATUS = "com.antigravity.fakegps.STATUS"
        const val EXTRA_IS_RUNNING = "is_running"
        const val EXTRA_ERROR = "error"

        private const val CHANNEL_ID = "fake_gps_channel"
        private const val NOTIFICATION_ID = 1001
        private const val UPDATE_INTERVAL_MS = 500L

        @Volatile
        var isRunning: Boolean = false
            private set

        @Volatile
        var activeLat: Double = 0.0
            private set

        @Volatile
        var activeLng: Double = 0.0
            private set
    }

    private lateinit var locationManager: LocationManager
    private lateinit var fusedClient: FusedLocationProviderClient
    private val handler = Handler(Looper.getMainLooper())
    private var targetLat: Double = -6.1754
    private var targetLng: Double = 106.8272
    private var targetLabel: String = "Lokasi Pilihan"
    private var fusedMockReady: Boolean = false

    private val updateRunnable = object : Runnable {
        override fun run() {
            if (!isRunning) return
            pushMockLocation()
            handler.postDelayed(this, UPDATE_INTERVAL_MS)
        }
    }

    override fun onCreate() {
        super.onCreate()
        locationManager = getSystemService(Context.LOCATION_SERVICE) as LocationManager
        fusedClient = LocationServices.getFusedLocationProviderClient(this)
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopMocking()
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_START, null -> {
                if (intent != null) {
                    targetLat = intent.getDoubleExtra(EXTRA_LAT, targetLat)
                    targetLng = intent.getDoubleExtra(EXTRA_LNG, targetLng)
                    targetLabel = intent.getStringExtra(EXTRA_LABEL) ?: "Lokasi Pilihan"
                }
                startMocking()
            }
        }
        return START_STICKY
    }

    private fun startMocking() {
        val notification = buildNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }

        try {
            setupTestProviders()
            isRunning = true
            activeLat = targetLat
            activeLng = targetLng
            enableFusedMockMode(true)
            handler.removeCallbacks(updateRunnable)
            handler.post(updateRunnable)
            sendStatusBroadcast(true, null)
        } catch (e: SecurityException) {
            isRunning = false
            sendStatusBroadcast(
                false,
                "Izin Mock Location belum aktif. Pilih FakeGPS TikTok di Opsi Pengembang -> Pilih aplikasi lokasi tiruan."
            )
            stopSelf()
        } catch (e: Exception) {
            isRunning = false
            sendStatusBroadcast(false, "Gagal memulai GPS palsu: ${e.message}")
            stopSelf()
        }
    }

    private fun getTargetProviders(): List<String> {
        val list = mutableListOf(
            LocationManager.GPS_PROVIDER,
            LocationManager.NETWORK_PROVIDER
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            list.add(LocationManager.FUSED_PROVIDER)
        }
        return list
    }

    @Suppress("DEPRECATION")
    private fun setupTestProviders() {
        for (provider in getTargetProviders()) {
            try {
                locationManager.removeTestProvider(provider)
            } catch (_: Exception) {
            }

            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    val props = ProviderProperties.Builder()
                        .setHasAltitudeSupport(true)
                        .setHasSpeedSupport(true)
                        .setHasBearingSupport(true)
                        .setPowerUsage(ProviderProperties.POWER_USAGE_LOW)
                        .setAccuracy(ProviderProperties.ACCURACY_FINE)
                        .build()
                    locationManager.addTestProvider(provider, props)
                } else {
                    locationManager.addTestProvider(
                        provider,
                        false,
                        false,
                        false,
                        false,
                        true,
                        true,
                        true,
                        Criteria.POWER_LOW,
                        Criteria.ACCURACY_FINE
                    )
                }
                locationManager.setTestProviderEnabled(provider, true)
            } catch (sec: SecurityException) {
                throw sec
            } catch (_: Exception) {
                // Some devices restrict adding FUSED_PROVIDER directly; GPS & NETWORK still work
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun enableFusedMockMode(enable: Boolean) {
        try {
            fusedClient.setMockMode(enable)
                .addOnSuccessListener {
                    fusedMockReady = enable
                    if (enable && isRunning) {
                        pushFusedLocationOnly()
                    }
                }
                .addOnFailureListener {
                    fusedMockReady = false
                }
        } catch (_: Exception) {
            fusedMockReady = false
        }
    }

    private fun createMockLocation(provider: String, lat: Double, lng: Double): Location {
        val now = System.currentTimeMillis()
        val elapsedNanos = SystemClock.elapsedRealtimeNanos()
        return Location(provider).apply {
            latitude = lat
            longitude = lng
            altitude = 18.0
            accuracy = 2.5f
            bearing = 0.0f
            speed = 0.0f
            time = now
            elapsedRealtimeNanos = elapsedNanos
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                bearingAccuracyDegrees = 1.0f
                verticalAccuracyMeters = 1.0f
                speedAccuracyMetersPerSecond = 0.1f
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun pushMockLocation() {
        // Tiny realistic GPS drift (~0.2m) so WhatsApp & TikTok treat the signal as live
        val jitterLat = (Random.nextDouble() - 0.5) * 0.000003
        val jitterLng = (Random.nextDouble() - 0.5) * 0.000003
        val lat = targetLat + jitterLat
        val lng = targetLng + jitterLng

        for (provider in getTargetProviders()) {
            val loc = createMockLocation(provider, lat, lng)
            try {
                locationManager.setTestProviderLocation(provider, loc)
            } catch (_: SecurityException) {
                stopMocking()
                sendStatusBroadcast(false, "Izin Mock Location dicabut.")
                stopSelf()
                return
            } catch (_: Exception) {
            }
        }

        if (fusedMockReady) {
            try {
                val fusedLoc = createMockLocation(LocationManager.GPS_PROVIDER, lat, lng)
                fusedClient.setMockLocation(fusedLoc)
            } catch (_: Exception) {
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun pushFusedLocationOnly() {
        try {
            val fusedLoc = createMockLocation(LocationManager.GPS_PROVIDER, targetLat, targetLng)
            fusedClient.setMockLocation(fusedLoc)
        } catch (_: Exception) {
        }
    }

    private fun stopMocking() {
        isRunning = false
        fusedMockReady = false
        handler.removeCallbacks(updateRunnable)
        for (provider in getTargetProviders()) {
            try {
                locationManager.setTestProviderEnabled(provider, false)
                locationManager.removeTestProvider(provider)
            } catch (_: Exception) {
            }
        }
        enableFusedMockMode(false)
        sendStatusBroadcast(false, null)
    }

    private fun sendStatusBroadcast(running: Boolean, error: String?) {
        val intent = Intent(BROADCAST_STATUS).apply {
            setPackage(packageName)
            putExtra(EXTRA_IS_RUNNING, running)
            if (error != null) putExtra(EXTRA_ERROR, error)
        }
        sendBroadcast(intent)
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "FakeGPS Aktif",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Menampilkan status GPS palsu yang sedang berjalan"
            }
            val manager = getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(): Notification {
        val openIntent = Intent(this, MainActivity::class.java)
        val openPending = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = Intent(this, MockLocationService::class.java).apply {
            action = ACTION_STOP
        }
        val stopPending = PendingIntent.getService(
            this,
            1,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("FakeGPS Aktif: $targetLabel")
            .setContentText(String.format("%.5f, %.5f • Siap untuk TikTok & WhatsApp", targetLat, targetLng))
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setOngoing(true)
            .setContentIntent(openPending)
            .addAction(android.R.drawable.ic_media_pause, "Hentikan", stopPending)
            .build()
    }

    override fun onDestroy() {
        stopMocking()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
