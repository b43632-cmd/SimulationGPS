package com.example.mocklocation

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import com.google.android.gms.maps.CameraUpdateFactory
import com.google.android.gms.common.ConnectionResult
import com.google.android.gms.common.GoogleApiAvailability
import com.google.android.gms.maps.GoogleMap
import com.google.android.gms.maps.OnMapReadyCallback
import com.google.android.gms.maps.SupportMapFragment
import com.google.android.gms.maps.model.LatLng
import com.google.android.gms.maps.model.Marker
import com.google.android.gms.maps.model.MarkerOptions

class MainActivity : AppCompatActivity(), OnMapReadyCallback {
    private var map: GoogleMap? = null
    private var marker: Marker? = null
    private lateinit var preferences: SharedPreferences
    private var catalog = LocationCatalog()
    private var selectedId: String? = null
    private var storageReady = true
    private lateinit var latitude: EditText
    private lateinit var longitude: EditText
    private lateinit var locationName: EditText
    private lateinit var spinner: Spinner
    private lateinit var adapter: ArrayAdapter<String>
    private val mapLoadHandler = Handler(Looper.getMainLooper())
    private var mapTilesLoaded = false
    private var playServicesAvailable = false
    private val mapLoadTimeout = Runnable {
        if (!mapTilesLoaded) findViewById<TextView>(R.id.tvMapLoadStatus).setText(R.string.map_load_delayed)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        @Suppress("DEPRECATION")
        val version = packageManager.getPackageInfo(packageName, 0).versionName
        supportActionBar?.title = getString(R.string.app_name) + " " + version
        latitude = findViewById(R.id.etLatitude)
        longitude = findViewById(R.id.etLongitude)
        locationName = findViewById(R.id.etLocationName)
        spinner = findViewById(R.id.spinnerLocations)
        preferences = getSharedPreferences("MockLocations", Context.MODE_PRIVATE)
        try {
            catalog = LocationCodec.decode(preferences.getString("saved_locations", "[]") ?: "[]")
        } catch (_: Exception) {
            // Never overwrite an unreadable user's collection with an empty list.
            storageReady = false
            findViewById<TextView>(R.id.tvLocationMessage).setText(R.string.location_load_failed)
        }
        selectedId = savedInstanceState?.getString("selected_location_id")
        adapter = ArrayAdapter(this, android.R.layout.simple_spinner_item, mutableListOf<String>())
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        spinner.adapter = adapter
        refreshLocations(selectedId)
        selectedLocation()?.let { fillFields(it) }
        spinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                val selected = catalog.locations.getOrNull(position - 1)
                if (selected?.id == selectedId) return
                selectedId = selected?.id
                if (selected != null) fillFields(selected)
                else locationName.text.clear()
                updateLocationControls()
            }
            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }

        findViewById<Button>(R.id.btnSaveLocation).setOnClickListener { saveLocation(null) }
        findViewById<Button>(R.id.btnUpdateLocation).setOnClickListener {
            selectedId?.let { saveLocation(it) }
        }
        findViewById<Button>(R.id.btnDeleteLocation).setOnClickListener { confirmDelete() }
        findViewById<Button>(R.id.btnDeduplicate).setOnClickListener { confirmDeduplicate() }
        findViewById<Button>(R.id.btnStartMock).setOnClickListener { startMock() }
        findViewById<Button>(R.id.btnStopMock).setOnClickListener {
            val previous = MockServiceStatus.status.value ?: MockStatus()
            MockServiceStatus.publish(previous.copy(phase = MockPhase.STOPPING))
            if (!stopService(Intent(this, MockLocationService::class.java))) {
                MockServiceStatus.publish(MockStatus())
            }
        }
        MockServiceStatus.status.observe(this) { renderStatus(it) }
        findViewById<TextView>(R.id.tvMapLoadStatus).setOnClickListener { showMapDiagnostics() }
        playServicesAvailable = GoogleApiAvailability.getInstance().isGooglePlayServicesAvailable(this) ==
            ConnectionResult.SUCCESS
        if (playServicesAvailable) {
            (supportFragmentManager.findFragmentById(R.id.map) as SupportMapFragment).getMapAsync(this)
        } else {
            findViewById<TextView>(R.id.tvMapLoadStatus).setText(R.string.map_play_services_unavailable)
        }
        requestPermissionsIfNeeded()
    }

    override fun onStart() {
        super.onStart()
        if (!mapTilesLoaded && playServicesAvailable) mapLoadHandler.postDelayed(mapLoadTimeout, 20_000)
    }

    override fun onStop() {
        mapLoadHandler.removeCallbacks(mapLoadTimeout)
        super.onStop()
    }

    private fun showMapDiagnostics() {
        val report = MapDiagnostics.report(this)
        AlertDialog.Builder(this)
            .setTitle(R.string.map_diagnostics)
            .setMessage(report)
            .setPositiveButton(R.string.map_retry) { _, _ -> recreate() }
            .setNeutralButton(R.string.copy_diagnostics) { _, _ ->
                val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                clipboard.setPrimaryClip(android.content.ClipData.newPlainText(getString(R.string.map_diagnostics), report))
                toast(R.string.diagnostics_copied)
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString("selected_location_id", selectedId)
        super.onSaveInstanceState(outState)
    }

    override fun onMapReady(googleMap: GoogleMap) {
        map = googleMap
        // onMapReady only means the SDK is initialized, not that authorization or tiles succeeded.
        googleMap.setOnMapLoadedCallback {
            mapTilesLoaded = true
            mapLoadHandler.removeCallbacks(mapLoadTimeout)
            findViewById<TextView>(R.id.tvMapLoadStatus).visibility = View.GONE
        }
        googleMap.moveCamera(CameraUpdateFactory.newLatLngZoom(LatLng(22.730522, 120.321092), 15f))
        readCoordinates(showError = false)?.let { showMarker(it, locationName.text.toString()) }
        googleMap.setOnMapClickListener {
            latitude.setText(it.latitude.toString())
            longitude.setText(it.longitude.toString())
            showMarker(Coordinates(it.latitude, it.longitude), locationName.text.toString())
        }
    }

    private fun selectedLocation() = catalog.locations.firstOrNull { it.id == selectedId }

    private fun fillFields(location: SavedLocation) {
        latitude.setText(location.coordinates.latitude.toString())
        longitude.setText(location.coordinates.longitude.toString())
        locationName.setText(location.name)
        showMarker(location.coordinates, location.name)
    }

    private fun showMarker(coordinates: Coordinates, title: String) {
        if (!coordinates.isValid) return
        val currentMap = map ?: return
        val position = LatLng(coordinates.latitude, coordinates.longitude)
        if (marker == null) marker = currentMap.addMarker(MarkerOptions().position(position).title(title))
        else {
            marker?.position = position
            marker?.title = title
        }
        currentMap.animateCamera(CameraUpdateFactory.newLatLng(position))
    }

    private fun refreshLocations(id: String?) {
        selectedId = id?.takeIf { wanted -> catalog.locations.any { it.id == wanted } }
        adapter.clear()
        adapter.add(getString(R.string.select_location))
        // Coordinates disambiguate legacy entries with the same name.
        adapter.addAll(catalog.locations.map {
            it.name + " (" + it.coordinates.latitude + ", " + it.coordinates.longitude + ")"
        })
        adapter.notifyDataSetChanged()
        spinner.setSelection(catalog.locations.indexOfFirst { it.id == selectedId } + 1)
        updateLocationControls()
    }

    private fun updateLocationControls() {
        findViewById<Button>(R.id.btnSaveLocation).isEnabled = storageReady
        findViewById<Button>(R.id.btnUpdateLocation).isEnabled = storageReady && selectedId != null
        findViewById<Button>(R.id.btnDeleteLocation).isEnabled = storageReady && selectedId != null
        findViewById<Button>(R.id.btnDeduplicate).isEnabled = storageReady &&
            catalog.withoutExactDuplicates().locations.size < catalog.locations.size
        if (storageReady) findViewById<TextView>(R.id.tvLocationMessage).text = selectedLocation()?.let {
            getString(R.string.editing_location, it.name)
        } ?: getString(R.string.location_help)
    }

    private fun readCoordinates(showError: Boolean = true): Coordinates? {
        val coordinates = Coordinates.parse(latitude.text.toString(), longitude.text.toString())
        if (coordinates == null && showError) {
            latitude.error = getString(R.string.latitude_range)
            longitude.error = getString(R.string.longitude_range)
        } else if (coordinates != null) {
            latitude.error = null
            longitude.error = null
        }
        return coordinates
    }

    private fun saveLocation(id: String?) {
        if (!storageReady) return
        val coordinates = readCoordinates() ?: return
        try {
            val updated = catalog.save(id, locationName.text.toString(), coordinates)
            if (!persist(updated)) return
            refreshLocations(id ?: catalog.locations.last().id)
            selectedLocation()?.let { fillFields(it) }
            toast(if (id == null) R.string.location_added else R.string.location_updated)
        } catch (e: LocationValidationException) {
            val message = when (e.problem) {
                LocationProblem.EMPTY_NAME -> R.string.name_required
                LocationProblem.INVALID_COORDINATES -> R.string.coordinates_invalid
                LocationProblem.DUPLICATE_NAME -> R.string.duplicate_name
                LocationProblem.DUPLICATE_COORDINATES -> R.string.duplicate_coordinates
                LocationProblem.NOT_FOUND -> R.string.location_not_found
            }
            toast(message)
        }
    }

    private fun persist(next: LocationCatalog): Boolean {
        val saved = try {
            preferences.edit().putString("saved_locations", LocationCodec.encode(next)).commit()
        } catch (_: Exception) { false }
        if (!saved) {
            toast(R.string.location_save_failed)
            return false
        }
        catalog = next
        return true
    }

    private fun confirmDelete() {
        val selected = selectedLocation() ?: return
        AlertDialog.Builder(this).setTitle(R.string.delete_location)
            .setMessage(getString(R.string.delete_confirmation, selected.name,
                selected.coordinates.latitude.toString(), selected.coordinates.longitude.toString()))
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.delete_location) { _, _ ->
                if (persist(catalog.delete(selected.id))) {
                    refreshLocations(null)
                    locationName.text.clear()
                    latitude.text.clear()
                    longitude.text.clear()
                    marker?.remove()
                    marker = null
                    toast(R.string.location_deleted)
                }
            }.show()
    }

    private fun confirmDeduplicate() {
        val deduplicated = catalog.withoutExactDuplicates()
        val count = catalog.locations.size - deduplicated.locations.size
        if (count == 0) return
        AlertDialog.Builder(this).setTitle(R.string.deduplicate_locations)
            .setMessage(getString(R.string.deduplicate_confirmation, count))
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.confirm) { _, _ ->
                val previous = selectedLocation()
                if (persist(deduplicated)) {
                    val retained = catalog.locations.firstOrNull { it.id == previous?.id }
                        ?: catalog.locations.firstOrNull {
                            it.name.trim().equals(previous?.name?.trim(), ignoreCase = true) &&
                                it.coordinates == previous?.coordinates
                        }
                    refreshLocations(retained?.id)
                    retained?.let { fillFields(it) }
                    toast(R.string.deduplicated)
                }
            }.show()
    }

    private fun startMock() {
        val coordinates = readCoordinates() ?: return
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION)
            != PackageManager.PERMISSION_GRANTED) {
            toast(R.string.location_permission_required)
            requestPermissionsIfNeeded()
            return
        }
        showMarker(coordinates, locationName.text.toString())
        // Read the current form, never an old map selection.
        MockServiceStatus.publish(MockStatus(MockPhase.STARTING, coordinates))
        try {
            ContextCompat.startForegroundService(this, Intent(this, MockLocationService::class.java).apply {
                putExtra("LAT", coordinates.latitude)
                putExtra("LNG", coordinates.longitude)
            })
        } catch (e: Exception) {
            MockServiceStatus.publish(MockStatus(MockPhase.ERROR, coordinates,
                getString(R.string.start_failed) + (e.message ?: "")))
        }
    }

    private fun renderStatus(status: MockStatus) {
        val text = when (status.phase) {
            MockPhase.STOPPED -> getString(R.string.status_stopped)
            MockPhase.STARTING -> getString(R.string.status_starting)
            MockPhase.RUNNING -> getString(R.string.status_running,
                status.target?.latitude.toString(), status.target?.longitude.toString())
            MockPhase.STOPPING -> getString(R.string.status_stopping)
            MockPhase.ERROR -> getString(R.string.status_error, status.detail)
        }
        findViewById<TextView>(R.id.tvMockStatus).text = text
        val transitioning = status.phase == MockPhase.STARTING || status.phase == MockPhase.STOPPING
        findViewById<Button>(R.id.btnStartMock).apply {
            isEnabled = !transitioning
            setText(if (status.phase == MockPhase.RUNNING) R.string.update_mock else R.string.start_mock)
        }
        findViewById<Button>(R.id.btnStopMock).isEnabled =
            status.phase == MockPhase.RUNNING || status.phase == MockPhase.STARTING
    }

    private fun requestPermissionsIfNeeded() {
        val needed = mutableListOf<String>()
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION)
            != PackageManager.PERMISSION_GRANTED) {
            needed.add(Manifest.permission.ACCESS_FINE_LOCATION)
            needed.add(Manifest.permission.ACCESS_COARSE_LOCATION)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED) needed.add(Manifest.permission.POST_NOTIFICATIONS)
        if (needed.isNotEmpty()) ActivityCompat.requestPermissions(this, needed.toTypedArray(), 100)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>,
        grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 100 && ContextCompat.checkSelfPermission(this,
                Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            toast(R.string.location_permission_required)
        }
    }

    private fun toast(message: Int) = Toast.makeText(this, message, Toast.LENGTH_LONG).show()
}
