package com.antigravity.fakegps

import android.Manifest
import android.annotation.SuppressLint
import android.app.AppOpsManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Process
import android.provider.Settings
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.antigravity.fakegps.databinding.ActivityMainBinding
import com.google.android.material.chip.Chip
import org.json.JSONArray
import org.osmdroid.config.Configuration
import org.osmdroid.events.MapEventsReceiver
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.overlay.MapEventsOverlay
import org.osmdroid.views.overlay.Marker
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import kotlin.concurrent.thread

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private var selectedLat = -6.1754
    private var selectedLng = 106.8272
    private var selectedLabel = "Jakarta (Monas)"
    private var locationMarker: Marker? = null

    data class PresetLocation(val name: String, val lat: Double, val lng: Double)

    private val presets = listOf(
        PresetLocation("🇯🇵 Tokyo", 35.6595, 139.7004),
        PresetLocation("🇰🇷 Seoul", 37.4979, 127.0276),
        PresetLocation("🇫🇷 Paris", 48.8584, 2.2945),
        PresetLocation("🇺🇸 New York", 40.7580, -73.9855),
        PresetLocation("🇬🇧 London", 51.5007, -0.1246),
        PresetLocation("🇮🇩 Jakarta", -6.1754, 106.8272),
        PresetLocation("🇮🇩 Bali", -8.6478, 115.1385)
    )

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        val fineGranted = grants[Manifest.permission.ACCESS_FINE_LOCATION] == true
        if (fineGranted) {
            toggleMockLocation()
        } else {
            Toast.makeText(
                this,
                "Izin lokasi diperlukan agar GPS palsu dapat berjalan.",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    private val statusReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val running = intent?.getBooleanExtra(MockLocationService.EXTRA_IS_RUNNING, false) ?: false
            val error = intent?.getStringExtra(MockLocationService.EXTRA_ERROR)
            updateUiState(running)
            if (!error.isNullOrBlank()) {
                showSetupDialog(error)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        Configuration.getInstance().userAgentValue = packageName
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        setupMap()
        setupPresets()
        setupListeners()

        if (MockLocationService.isRunning) {
            selectedLat = MockLocationService.activeLat
            selectedLng = MockLocationService.activeLng
            selectedLabel = "Lokasi Aktif"
        }
        updateSelectedPoint(selectedLat, selectedLng, selectedLabel, animate = true)
        updateUiState(MockLocationService.isRunning)
    }

    @SuppressLint("UnspecifiedRegisterReceiverFlag")
    override fun onResume() {
        super.onResume()
        binding.mapView.onResume()
        val filter = IntentFilter(MockLocationService.BROADCAST_STATUS)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(statusReceiver, filter, RECEIVER_NOT_EXPORTED)
        } else {
            registerReceiver(statusReceiver, filter)
        }
        updateUiState(MockLocationService.isRunning)
    }

    override fun onPause() {
        super.onPause()
        binding.mapView.onPause()
        try {
            unregisterReceiver(statusReceiver)
        } catch (_: Exception) {
        }
    }

    private fun setupMap() {
        binding.mapView.apply {
            setTileSource(TileSourceFactory.MAPNIK)
            setMultiTouchControls(true)
            controller.setZoom(14.0)
        }

        val eventsOverlay = MapEventsOverlay(object : MapEventsReceiver {
            override fun singleTapConfirmedHelper(p: GeoPoint): Boolean {
                updateSelectedPoint(p.latitude, p.longitude, "Pin Peta", animate = false)
                if (MockLocationService.isRunning) {
                    startMockService()
                }
                return true
            }

            override fun longPressHelper(p: GeoPoint): Boolean = false
        })
        binding.mapView.overlays.add(eventsOverlay)
    }

    private fun setupPresets() {
        for (preset in presets) {
            val chip = Chip(this).apply {
                text = preset.name
                setTextColor(Color.WHITE)
                setChipBackgroundColorResource(android.R.color.background_dark)
                setOnClickListener {
                    updateSelectedPoint(preset.lat, preset.lng, preset.name, animate = true)
                    if (MockLocationService.isRunning) {
                        startMockService()
                    }
                }
            }
            binding.chipGroupPresets.addView(chip)
        }
    }

    private fun setupListeners() {
        binding.btnSearch.setOnClickListener { performSearch() }
        binding.etSearch.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                performSearch()
                true
            } else {
                false
            }
        }

        binding.btnCustomCoords.setOnClickListener { showCustomCoordsDialog() }
        binding.btnToggleMock.setOnClickListener { toggleMockLocation() }
        binding.btnShareWa.setOnClickListener { handleWhatsAppShare() }
        binding.btnCheckMaps.setOnClickListener { openInGoogleMaps() }
        binding.btnSetupGuide.setOnClickListener { showSetupDialog(null) }
    }

    private fun updateSelectedPoint(lat: Double, lng: Double, label: String, animate: Boolean) {
        selectedLat = lat
        selectedLng = lng
        selectedLabel = label

        binding.tvLocationLabel.text = label
        binding.tvCoordinates.text = String.format("%.5f, %.5f", lat, lng)

        val point = GeoPoint(lat, lng)
        if (locationMarker == null) {
            locationMarker = Marker(binding.mapView).apply {
                setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
                binding.mapView.overlays.add(this)
            }
        }
        locationMarker?.apply {
            position = point
            title = label
        }

        if (animate) {
            binding.mapView.controller.animateTo(point)
        }
        binding.mapView.invalidate()
    }

    private fun performSearch() {
        val query = binding.etSearch.text.toString().trim()
        if (query.isEmpty()) return

        binding.btnSearch.isEnabled = false
        thread {
            try {
                val encoded = URLEncoder.encode(query, "UTF-8")
                val url = URL("https://nominatim.openstreetmap.org/search?q=$encoded&format=json&limit=1")
                val conn = (url.openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    setRequestProperty("User-Agent", "$packageName/1.0")
                    connectTimeout = 8000
                    readTimeout = 8000
                }
                val body = conn.inputStream.bufferedReader().readText()
                val arr = JSONArray(body)
                runOnUiThread {
                    binding.btnSearch.isEnabled = true
                    if (arr.length() > 0) {
                        val obj = arr.getJSONObject(0)
                        val lat = obj.getDouble("lat")
                        val lng = obj.getDouble("lon")
                        val displayName = obj.optString("display_name", query).split(",").firstOrNull() ?: query
                        updateSelectedPoint(lat, lng, displayName, animate = true)
                        if (MockLocationService.isRunning) {
                            startMockService()
                        }
                    } else {
                        Toast.makeText(this, "Lokasi tidak ditemukan.", Toast.LENGTH_SHORT).show()
                    }
                }
            } catch (e: Exception) {
                runOnUiThread {
                    binding.btnSearch.isEnabled = true
                    Toast.makeText(this, "Gagal mencari lokasi: ${e.message}", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    private fun toggleMockLocation() {
        if (MockLocationService.isRunning) {
            val stopIntent = Intent(this, MockLocationService::class.java).apply {
                action = MockLocationService.ACTION_STOP
            }
            startService(stopIntent)
            updateUiState(false)
            return
        }

        if (!hasRequiredPermissions()) {
            val perms = mutableListOf(
                Manifest.permission.ACCESS_FINE_LOCATION,
                Manifest.permission.ACCESS_COARSE_LOCATION
            )
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                perms.add(Manifest.permission.POST_NOTIFICATIONS)
            }
            permissionLauncher.launch(perms.toTypedArray())
            return
        }

        if (!isMockLocationEnabled()) {
            showSetupDialog(
                "Aplikasi ini belum dipilih sebagai aplikasi lokasi tiruan di Opsi Pengembang."
            )
            return
        }

        startMockService()
    }

    private fun startMockService() {
        val intent = Intent(this, MockLocationService::class.java).apply {
            action = MockLocationService.ACTION_START
            putExtra(MockLocationService.EXTRA_LAT, selectedLat)
            putExtra(MockLocationService.EXTRA_LNG, selectedLng)
            putExtra(MockLocationService.EXTRA_LABEL, selectedLabel)
        }
        ContextCompat.startForegroundService(this, intent)
        updateUiState(true)
        Toast.makeText(
            this,
            "GPS Palsu aktif di $selectedLabel! Silakan buka TikTok.",
            Toast.LENGTH_SHORT
        ).show()
    }

    private fun hasRequiredPermissions(): Boolean {
        val fine = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        return fine
    }

    private fun isMockLocationEnabled(): Boolean {
        return try {
            val opsManager = getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
            val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                opsManager.unsafeCheckOpNoThrow(
                    AppOpsManager.OPSTR_MOCK_LOCATION,
                    Process.myUid(),
                    packageName
                )
            } else {
                @Suppress("DEPRECATION")
                opsManager.checkOpNoThrow(
                    AppOpsManager.OPSTR_MOCK_LOCATION,
                    Process.myUid(),
                    packageName
                )
            }
            mode == AppOpsManager.MODE_ALLOWED
        } catch (_: Exception) {
            false
        }
    }

    private fun updateUiState(running: Boolean) {
        if (running) {
            binding.tvStatusBadge.text = "AKTIF"
            binding.tvStatusBadge.setTextColor(Color.parseColor("#25F4EE"))
            binding.btnToggleMock.text = "Hentikan GPS Palsu"
            binding.btnToggleMock.setBackgroundColor(Color.parseColor("#333333"))
        } else {
            binding.tvStatusBadge.text = "NONAKTIF"
            binding.tvStatusBadge.setTextColor(Color.parseColor("#CCCCCC"))
            binding.btnToggleMock.text = "Aktifkan GPS Palsu"
            binding.btnToggleMock.setBackgroundColor(Color.parseColor("#FE2C55"))
        }
    }

    private fun showCustomCoordsDialog() {
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 24, 48, 8)
        }
        val etLat = EditText(this).apply {
            hint = "Latitude (contoh: 35.6595)"
            setText(selectedLat.toString())
        }
        val etLng = EditText(this).apply {
            hint = "Longitude (contoh: 139.7004)"
            setText(selectedLng.toString())
        }
        container.addView(etLat)
        container.addView(etLng)

        AlertDialog.Builder(this)
            .setTitle("Masukkan Koordinat Manual")
            .setView(container)
            .setPositiveButton("Terapkan") { _, _ ->
                val lat = etLat.text.toString().toDoubleOrNull()
                val lng = etLng.text.toString().toDoubleOrNull()
                if (lat != null && lng != null && lat in -90.0..90.0 && lng in -180.0..180.0) {
                    updateSelectedPoint(lat, lng, "Koordinat Kustom", animate = true)
                    if (MockLocationService.isRunning) {
                        startMockService()
                    }
                } else {
                    Toast.makeText(this, "Koordinat tidak valid!", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    private fun handleWhatsAppShare() {
        if (!MockLocationService.isRunning) {
            if (!hasRequiredPermissions() || !isMockLocationEnabled()) {
                toggleMockLocation()
                return
            }
            startMockService()
        }

        val options = arrayOf(
            "Buka WhatsApp (untuk Sharelock / Live Location)",
            "Kirim Link Lokasi ke Chat WhatsApp"
        )

        AlertDialog.Builder(this)
            .setTitle("Sharelock ke WhatsApp ($selectedLabel)")
            .setItems(options) { _, which ->
                if (which == 0) {
                    val waIntent = packageManager.getLaunchIntentForPackage("com.whatsapp")
                        ?: packageManager.getLaunchIntentForPackage("com.whatsapp.w4b")
                    if (waIntent != null) {
                        Toast.makeText(
                            this,
                            "Di chat WA, ketuk Lampiran (📎) -> Lokasi -> Kirim lokasi Anda saat ini.",
                            Toast.LENGTH_LONG
                        ).show()
                        startActivity(waIntent)
                    } else {
                        Toast.makeText(this, "Aplikasi WhatsApp tidak ditemukan.", Toast.LENGTH_SHORT).show()
                    }
                } else {
                    val mapsUrl = "https://maps.google.com/?q=$selectedLat,$selectedLng"
                    val shareText = "Lokasi saya sekarang di $selectedLabel:\n$mapsUrl"
                    val sendIntent = Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_TEXT, shareText)
                        setPackage("com.whatsapp")
                    }
                    try {
                        startActivity(sendIntent)
                    } catch (_: Exception) {
                        sendIntent.setPackage(null)
                        startActivity(Intent.createChooser(sendIntent, "Bagikan Lokasi"))
                    }
                }
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    private fun openInGoogleMaps() {
        val uri = Uri.parse("geo:$selectedLat,$selectedLng?q=$selectedLat,$selectedLng($selectedLabel)")
        val mapIntent = Intent(Intent.ACTION_VIEW, uri)
        try {
            startActivity(mapIntent)
        } catch (_: Exception) {
            val webUri = Uri.parse("https://maps.google.com/?q=$selectedLat,$selectedLng")
            startActivity(Intent(Intent.ACTION_VIEW, webUri))
        }
    }

    private fun showSetupDialog(extraMessage: String?) {
        val message = buildString {
            if (!extraMessage.isNullOrBlank()) {
                append(extraMessage)
                append("\n\n")
            }
            append("Agar GPS palsu bekerja di TikTok & Sharelock WhatsApp:\n")
            append("1. Buka Pengaturan HP -> Tentang Ponsel.\n")
            append("2. Ketuk 'Nomor Bentukan' (Build Number) 7x hingga Opsi Pengembang aktif.\n")
            append("3. Masuk ke Opsi Pengembang -> Pilih aplikasi lokasi tiruan (Mock location app).\n")
            append("4. Pilih 'FakeGPS TikTok'.\n")
            append("5. Kembali ke sini lalu tekan 'Aktifkan GPS Palsu'.\n\n")
            append("Tips Sharelock WhatsApp:\n")
            append("• Pastikan status FakeGPS sudah AKTIF sebelum membuka WhatsApp -> Lampiran -> Lokasi.\n")
            append("• Jika pin di WhatsApp masih kembali ke lokasi asli, matikan sementara 'Akurasi Lokasi Google' (Google Location Accuracy) di Pengaturan Lokasi HP.")
        }

        AlertDialog.Builder(this)
            .setTitle("Pengaturan Lokasi Tiruan")
            .setMessage(message)
            .setPositiveButton("Buka Opsi Pengembang") { _, _ ->
                try {
                    startActivity(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS))
                } catch (_: Exception) {
                    startActivity(Intent(Settings.ACTION_SETTINGS))
                }
            }
            .setNegativeButton("Tutup", null)
            .show()
    }
}
