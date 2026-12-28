package com.alarm.naerilggeoyang

import android.Manifest
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.graphics.PointF
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.Geocoder
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
import android.text.Editable
import android.text.Html
import android.text.TextWatcher
import android.util.Log
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.ListPopupWindow
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import androidx.core.graphics.toColorInt
import androidx.lifecycle.lifecycleScope
import com.naver.maps.geometry.LatLng
import com.naver.maps.map.CameraUpdate
import com.naver.maps.map.LocationTrackingMode
import com.naver.maps.map.MapFragment
import com.naver.maps.map.NaverMap
import com.naver.maps.map.OnMapReadyCallback
import com.naver.maps.map.overlay.CircleOverlay
import com.naver.maps.map.overlay.Marker
import com.naver.maps.map.overlay.OverlayImage
import com.naver.maps.map.util.FusedLocationSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale
import kotlin.math.abs
import kotlin.time.Duration.Companion.milliseconds

data class FavoritePlace(
    val title: String,
    val lat: Double,
    val lng: Double
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("title", title)
        put("lat", lat)
        put("lng", lng)
    }

    fun toLatLng(): LatLng = LatLng(lat, lng)

    companion object {
        fun fromJson(obj: JSONObject): FavoritePlace? {
            val title = obj.optString("title").trim()
            val lat = obj.optDouble("lat", Double.NaN)
            val lng = obj.optDouble("lng", Double.NaN)
            if (title.isBlank() || !lat.isFinite() || !lng.isFinite()) return null
            return FavoritePlace(title = title, lat = lat, lng = lng)
        }
    }
}

data class PlaceCandidate(
    val title: String,
    val address: String,
    val latLng: LatLng
) {
    fun displayLabel(): String {
        return if (address.isNotBlank()) "$title ($address)" else title
    }
}

class MainActivity : AppCompatActivity(), OnMapReadyCallback {

    companion object {
        // NAVER API HUB (naerilggeoyang 앱)에서 발급받은 Client ID / Client Secret 입력
        private const val NAVER_SEARCH_CLIENT_ID = BuildConfig.NAVER_SEARCH_CLIENT_ID
        private const val NAVER_SEARCH_CLIENT_SECRET = BuildConfig.NAVER_SEARCH_CLIENT_SECRET
        private const val NAVER_LOCAL_SEARCH_URL = "https://naverapihub.apigw.ntruss.com/search/v1/local"
        private const val LOCATION_PERMISSION_REQUEST_CODE = 1000
        private const val ALERT_RADIUS_METERS = 800.0
        private const val FAVORITES_KEY = "favoritePlacesJson"
        private const val ARROW_HEADING_OFFSET_DEG = 270f
    }

    private lateinit var etDestination: EditText
    private lateinit var btnStartService: Button
    private lateinit var btnDefaultSound: Button
    private lateinit var btnPickFile: Button
    private lateinit var tvStatus: TextView
    private lateinit var tvSelectedSound: TextView

    private lateinit var naverMap: NaverMap
    private lateinit var locationSource: FusedLocationSource

    private var userMarker: Marker? = null
    private var destinationMarker: Marker? = null
    private var destinationCircle: CircleOverlay? = null

    private var suggestionPopup: ListPopupWindow? = null
    private var autocompleteJob: Job? = null
    private var startSearchJob: Job? = null
    private var searchGeneration: Long = 0L
    private var isProgrammaticTextChange: Boolean = false
    private var selectedCandidate: PlaceCandidate? = null

    private val prefs: SharedPreferences by lazy {
        getSharedPreferences("AppPrefs", MODE_PRIVATE)
    }

    private val pickAudioLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            try {
                contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
                val fileName = queryDisplayName(uri) ?: "선택한 음원"
                prefs.edit {
                    putString("alarmSoundType", "CUSTOM")
                    putString("customAlarmUri", uri.toString())
                    putString("customAlarmName", fileName)
                }

                updateSoundLabel()
                Toast.makeText(this, "알람음 설정: $fileName", Toast.LENGTH_SHORT).show()
            } catch (e: SecurityException) {
                e.printStackTrace()
                Toast.makeText(this, "파일 접근 권한을 가져오지 못했습니다.", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private lateinit var sensorManager: SensorManager
    private var rotationSensor: Sensor? = null
    private var currentAzimuthDeg: Float = 0f
    private var hasSensorReading: Boolean = false

    private fun computeArrowAngle(azimuthDeg: Float): Float {
        return (azimuthDeg + ARROW_HEADING_OFFSET_DEG) % 360f
    }

    private fun invalidatePendingStartSearch() {
        searchGeneration++
        startSearchJob?.cancel()
        startSearchJob = null
        btnStartService.isEnabled = true
    }

    private val sensorListener = object : SensorEventListener {
        private val rotationMatrix = FloatArray(9)
        private val orientationAngles = FloatArray(3)

        override fun onSensorChanged(event: SensorEvent) {
            if (event.sensor.type == Sensor.TYPE_ROTATION_VECTOR) {
                SensorManager.getRotationMatrixFromVector(rotationMatrix, event.values)
                SensorManager.getOrientation(rotationMatrix, orientationAngles)

                val azimuthRad = orientationAngles[0]
                val azimuthDeg = ((Math.toDegrees(azimuthRad.toDouble()).toFloat() + 360f) % 360f)
                currentAzimuthDeg = azimuthDeg
                hasSensorReading = true

                // 화살표 원본이 오른쪽(90도 방향)을 향하므로 180도 반전 보정(+270도)
                val arrowAngle = computeArrowAngle(azimuthDeg)
                if (arrowAngle.isFinite()) {
                    userMarker?.angle = arrowAngle
                }
            }
        }

        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        sensorManager = getSystemService(SENSOR_SERVICE) as SensorManager
        rotationSensor = sensorManager.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)

        etDestination = findViewById(R.id.etDestination)
        btnStartService = findViewById(R.id.btnStartService)
        btnDefaultSound = findViewById(R.id.btnDefaultSound)
        btnPickFile = findViewById(R.id.btnPickFile)
        tvStatus = findViewById(R.id.tvStatus)
        tvSelectedSound = findViewById(R.id.tvSelectedSound)

        locationSource = FusedLocationSource(this, LOCATION_PERMISSION_REQUEST_CODE)

        val fm = supportFragmentManager
        val mapFragment = fm.findFragmentById(R.id.mapView) as? MapFragment
            ?: MapFragment.newInstance().also {
                fm.beginTransaction().add(R.id.mapView, it).commit()
            }
        mapFragment.getMapAsync(this)

        checkPermissions()
        updateSoundLabel()
        setupDestinationAutocomplete()

        // 입력창을 길게 누르면 저장된 즐겨찾기 목록을 열 수 있음
        etDestination.setOnLongClickListener {
            if (etDestination.isEnabled) {
                suggestionPopup?.dismiss()
                showFavoritePlacesDialog()
            }
            true
        }

        findViewById<Button?>(R.id.btnFavorites)?.setOnClickListener {
            suggestionPopup?.dismiss()
            showFavoritePlacesDialog()
        }

        btnDefaultSound.setOnClickListener {
            prefs.edit {
                putString("alarmSoundType", "DEFAULT")
                remove("customAlarmUri")
                remove("customAlarmName")
            }
            updateSoundLabel()
            Toast.makeText(this, "시스템 기본 알람음으로 설정했습니다.", Toast.LENGTH_SHORT).show()
        }

        btnPickFile.setOnClickListener {
            pickAudioLauncher.launch(arrayOf("audio/*"))
        }

        btnStartService.setOnClickListener {
            val destination = etDestination.text.toString().trim()
            val buttonText = btnStartService.text.toString()

            Log.d("MAIN_DEBUG", "버튼 클릭됨! 현재 버튼 텍스트: $buttonText, destination: $destination")

            if (buttonText.contains("시작")) {
                if (destination.isEmpty()) {
                    Toast.makeText(this, "목적지를 입력해주세요!", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                suggestionPopup?.dismiss()
                searchAndStartTracking(destination)
            } else {
                stopTracking()
            }
        }
    }

    private fun setupDestinationAutocomplete() {
        suggestionPopup = ListPopupWindow(this).apply {
            anchorView = etDestination
            isModal = false
        }

        etDestination.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit

            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                if (isProgrammaticTextChange) return

                val query = s?.toString()?.trim().orEmpty()
                invalidatePendingStartSearch()

                // 사용자가 직접 글자를 수정하면 기존 선택 좌표 무효화
                if (selectedCandidate != null && selectedCandidate?.title != query) {
                    selectedCandidate = null
                }

                autocompleteJob?.cancel()
                if (query.length < 2 || !etDestination.isEnabled) {
                    suggestionPopup?.dismiss()
                    return
                }

                autocompleteJob = lifecycleScope.launch {
                    delay(300.milliseconds)
                    val candidates = searchLocalPlaces(query, display = 5)
                    if (!etDestination.isEnabled || etDestination.text.toString().trim() != query) {
                        return@launch
                    }
                    showCandidatePopup(candidates)
                }
            }

            override fun afterTextChanged(s: Editable?) = Unit
        })
    }

    private fun showCandidatePopup(candidates: List<PlaceCandidate>) {
        val popup = suggestionPopup ?: return
        if (candidates.isEmpty() || isFinishing || isDestroyed) {
            popup.dismiss()
            return
        }

        val labels = candidates.map { it.displayLabel() }
        val adapter = ArrayAdapter(this, android.R.layout.simple_dropdown_item_1line, labels)

        popup.setAdapter(adapter)
        popup.setOnItemClickListener { _, _, position, _ ->
            if (position in candidates.indices) {
                val chosen = candidates[position]
                invalidatePendingStartSearch()
                selectedCandidate = chosen
                setDestinationTextSilently(chosen.title)
                popup.dismiss()

                // 선택 즉시 즐겨찾기 반영 및 목적지 오버레이 미리보기
                addFavoritePlace(FavoritePlace(chosen.title, chosen.latLng.latitude, chosen.latLng.longitude))
                drawDestinationOverlay(chosen.latLng, chosen.title)
            }
        }

        if (!popup.isShowing) {
            popup.show()
        }
    }

    private fun setDestinationTextSilently(text: String) {
        isProgrammaticTextChange = true
        etDestination.setText(text)
        etDestination.setSelection(text.length)
        isProgrammaticTextChange = false
    }

    private fun stripHtml(raw: String): String {
        return Html.fromHtml(raw, Html.FROM_HTML_MODE_LEGACY)
            .toString()
            .replace("\\\\/", "/")
            .trim()
    }

    private suspend fun searchLocalPlaces(query: String, display: Int = 5): List<PlaceCandidate> =
        withContext(Dispatchers.IO) {
            if (query.isBlank()) return@withContext emptyList()

            val clientId = NAVER_SEARCH_CLIENT_ID.trim()
            val clientSecret = NAVER_SEARCH_CLIENT_SECRET.trim()
            if (
                clientId.isBlank() || clientSecret.isBlank() ||
                clientId.startsWith("여기에_") || clientSecret.startsWith("여기에_")
            ) {
                Log.w("NAVER_SEARCH", "NAVER API HUB Client ID / Secret이 설정되지 않았습니다.")
                return@withContext emptyList()
            }

            var conn: HttpURLConnection? = null
            try {
                val encodedQuery = URLEncoder.encode(query, "UTF-8")
                val endpoint = "$NAVER_LOCAL_SEARCH_URL?query=$encodedQuery&display=$display"
                val url = URL(endpoint)
                conn = (url.openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 5000
                    readTimeout = 5000
                    setRequestProperty("X-NCP-APIGW-API-KEY-ID", clientId)
                    setRequestProperty("X-NCP-APIGW-API-KEY", clientSecret)
                    setRequestProperty("Accept", "application/json")
                }

                val code = conn.responseCode
                val stream = if (code in 200..299) conn.inputStream else conn.errorStream
                val body = stream?.let { input ->
                    BufferedReader(InputStreamReader(input, "UTF-8")).use { it.readText() }
                }.orEmpty()

                if (code !in 200..299) {
                    Log.e("NAVER_SEARCH", "HTTP $code: $body")
                    return@withContext emptyList()
                }

                val root = JSONObject(body)
                val items = root.optJSONArray("items") ?: JSONArray()
                val results = mutableListOf<PlaceCandidate>()

                for (i in 0 until items.length()) {
                    val item = items.optJSONObject(i) ?: continue
                    val rawTitle = item.optString("title")
                    val title = stripHtml(rawTitle)
                    val roadAddress = stripHtml(item.optString("roadAddress"))
                    val address = roadAddress.ifBlank { stripHtml(item.optString("address")) }

                    val mapxRaw = item.optString("mapx").trim().toDoubleOrNull()
                    val mapyRaw = item.optString("mapy").trim().toDoubleOrNull()
                    if (title.isBlank() || mapxRaw == null || mapyRaw == null) continue

                    // 지역 검색 API의 mapx/mapy 정수 좌표(10^7 스케일)를 위/경도로 변환
                    val lng = if (abs(mapxRaw) > 1000.0) mapxRaw / 1e7 else mapxRaw
                    val lat = if (abs(mapyRaw) > 1000.0) mapyRaw / 1e7 else mapyRaw

                    if (lat in -90.0..90.0 && lng in -180.0..180.0) {
                        results.add(
                            PlaceCandidate(
                                title = title,
                                address = address,
                                latLng = LatLng(lat, lng)
                            )
                        )
                    }
                }
                results
            } catch (e: Exception) {
                Log.e("NAVER_SEARCH", "검색 요청 실패", e)
                emptyList()
            } finally {
                conn?.disconnect()
            }
        }

    private fun loadFavoritePlaces(): MutableList<FavoritePlace> {
        val raw = prefs.getString(FAVORITES_KEY, null) ?: return mutableListOf()
        return try {
            val arr = JSONArray(raw)
            val list = mutableListOf<FavoritePlace>()
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                FavoritePlace.fromJson(obj)?.let { list.add(it) }
            }
            list
        } catch (e: Exception) {
            e.printStackTrace()
            mutableListOf()
        }
    }

    private fun saveFavoritePlaces(list: List<FavoritePlace>) {
        val arr = JSONArray()
        list.forEach { arr.put(it.toJson()) }
        prefs.edit {
            putString(FAVORITES_KEY, arr.toString())
        }
    }

    private fun addFavoritePlace(place: FavoritePlace) {
        val updated = loadFavoritePlaces().filterNot {
            val sameCoords = abs(it.lat - place.lat) < 1e-5 && abs(it.lng - place.lng) < 1e-5
            sameCoords
        }.toMutableList()
        updated.add(0, place)
        saveFavoritePlaces(updated.take(20))
    }

    private fun removeFavoritePlace(target: FavoritePlace) {
        val updated = loadFavoritePlaces().filterNot {
            it.title == target.title && abs(it.lat - target.lat) < 1e-6 && abs(it.lng - target.lng) < 1e-6
        }
        saveFavoritePlaces(updated)
    }

    private fun showFavoritePlacesDialog() {
        val favorites = loadFavoritePlaces()
        if (favorites.isEmpty()) {
            Toast.makeText(
                this,
                "저장된 즐겨찾기가 없어요. 목적지 추적을 시작하면 자동으로 저장됩니다.",
                Toast.LENGTH_SHORT
            ).show()
            return
        }

        val labels = favorites.map { it.title }.toTypedArray()

        AlertDialog.Builder(this)
            .setTitle("즐겨찾기 목적지 (길게 누르면 삭제)")
            .setItems(labels) { _, which ->
                val chosen = favorites[which]
                invalidatePendingStartSearch()
                selectedCandidate = PlaceCandidate(chosen.title, "", chosen.toLatLng())
                setDestinationTextSilently(chosen.title)
                startTrackingWithLatLng(chosen.toLatLng(), chosen.title)
            }
            .setNegativeButton("닫기", null)
            .create()
            .apply {
                setOnShowListener {
                    listView.setOnItemLongClickListener { _, _, position, _ ->
                        val target = favorites[position]
                        removeFavoritePlace(target)
                        dismiss()
                        Toast.makeText(
                            this@MainActivity,
                            "'${target.title}' 즐겨찾기에서 삭제됨",
                            Toast.LENGTH_SHORT
                        ).show()
                        showFavoritePlacesDialog()
                        true
                    }
                }
                show()
            }
    }

    private suspend fun geocodeFallback(destinationName: String): LatLng? =
        withContext(Dispatchers.IO) {
            try {
                val geocoder = Geocoder(this@MainActivity, Locale.KOREA)
                @Suppress("DEPRECATION")
                val addresses = geocoder.getFromLocationName(destinationName, 1)
                if (!addresses.isNullOrEmpty()) {
                    LatLng(addresses[0].latitude, addresses[0].longitude)
                } else {
                    null
                }
            } catch (e: Exception) {
                e.printStackTrace()
                null
            }
        }

    private suspend fun resolveDestination(destinationName: String): PlaceCandidate? {
        val localResults = searchLocalPlaces(destinationName, display = 1)
        if (localResults.isNotEmpty()) {
            return localResults.first()
        }
        val geocoded = geocodeFallback(destinationName) ?: return null
        return PlaceCandidate(title = destinationName, address = "", latLng = geocoded)
    }

    private fun updateSoundLabel() {
        val soundType = prefs.getString("alarmSoundType", "DEFAULT")
        val customName = prefs.getString("customAlarmName", "선택한 음원")
        tvSelectedSound.text = if (soundType == "CUSTOM") {
            "알람음: 내 파일 ($customName)"
        } else {
            "알람음: 시스템 기본 알람음"
        }
    }

    private fun queryDisplayName(uri: Uri): String? {
        return contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (nameIndex >= 0 && cursor.moveToFirst()) {
                cursor.getString(nameIndex)
            } else null
        }
    }

    private fun searchAndStartTracking(destinationName: String) {
        val preselected = selectedCandidate
        if (preselected != null && preselected.title.equals(destinationName, ignoreCase = true)) {
            invalidatePendingStartSearch()
            addFavoritePlace(
                FavoritePlace(preselected.title, preselected.latLng.latitude, preselected.latLng.longitude)
            )
            startTrackingWithLatLng(preselected.latLng, preselected.title)
            return
        }

        val requestId = ++searchGeneration
        startSearchJob?.cancel()
        btnStartService.isEnabled = false
        tvStatus.text = getString(R.string.searching_destination, destinationName)

        startSearchJob = lifecycleScope.launch {
            val resolved = try {
                resolveDestination(destinationName)
            } finally {
                if (requestId == searchGeneration) {
                    btnStartService.isEnabled = true
                }
            }

            if (requestId != searchGeneration || isFinishing || isDestroyed) {
                return@launch
            }

            if (resolved == null) {
                tvStatus.text = "알림이 중지되어 있습니다."
                Toast.makeText(
                    this@MainActivity,
                    "목적지를 찾을 수 없습니다. 역 이름이나 주소를 정확히 입력해주세요.",
                    Toast.LENGTH_SHORT
                ).show()
                return@launch
            }

            selectedCandidate = resolved
            setDestinationTextSilently(resolved.title)
            addFavoritePlace(
                FavoritePlace(resolved.title, resolved.latLng.latitude, resolved.latLng.longitude)
            )
            startTrackingWithLatLng(resolved.latLng, resolved.title)
        }
    }

    private fun startTrackingWithLatLng(latLng: LatLng, destinationName: String) {
        drawDestinationOverlay(latLng, destinationName)

        prefs.edit {
            putBoolean("isServiceRunning", true)
            putString("destination", destinationName)
            putFloat("destLat", latLng.latitude.toFloat())
            putFloat("destLng", latLng.longitude.toFloat())
        }

        val intent = Intent(this@MainActivity, MyLocationService::class.java).apply {
            putExtra("DESTINATION", destinationName)
            putExtra("DEST_LAT", latLng.latitude)
            putExtra("DEST_LNG", latLng.longitude)
            putExtra("RADIUS", ALERT_RADIUS_METERS)
        }
        startForegroundService(intent)

        updateUI(true, destinationName)
        Toast.makeText(
            this@MainActivity,
            "하차 알림 추적을 시작합니다. (1차 ${ALERT_RADIUS_METERS.toInt()}m / 최종 400m)",
            Toast.LENGTH_SHORT
        ).show()
    }

    private fun drawDestinationOverlay(latLng: LatLng, title: String) {
        if (!::naverMap.isInitialized) return

        destinationMarker?.map = null
        destinationCircle?.map = null

        destinationMarker = Marker().apply {
            position = latLng
            captionText = title
            map = naverMap
        }

        destinationCircle = CircleOverlay().apply {
            center = latLng
            radius = ALERT_RADIUS_METERS
            color = "#33FF0000".toColorInt()
            outlineColor = "#CCFF0000".toColorInt()
            outlineWidth = 4
            map = naverMap
        }

        naverMap.locationTrackingMode = LocationTrackingMode.NoFollow
        naverMap.moveCamera(CameraUpdate.scrollTo(latLng))
    }

    private fun stopTracking() {
        Log.d("MAIN_DEBUG", "stopTracking() 실행됨!")
        invalidatePendingStartSearch()

        prefs.edit {
            putBoolean("isServiceRunning", false)
            remove("destination")
            remove("destLat")
            remove("destLng")
        }

        val intent = Intent(this, MyLocationService::class.java)
        val stopped = stopService(intent)
        Log.d("MAIN_DEBUG", "stopService 결과: $stopped")

        destinationMarker?.map = null
        destinationCircle?.map = null
        if (::naverMap.isInitialized) {
            naverMap.locationTrackingMode = LocationTrackingMode.Follow
        }

        updateUI(false, "")
        Toast.makeText(this, "하차 알림 추적을 종료합니다.", Toast.LENGTH_SHORT).show()
    }

    private fun updateUserMarker(latLng: LatLng, bearing: Float = 0f) {
        if (!::naverMap.isInitialized) return
        if (!latLng.latitude.isFinite() || !latLng.longitude.isFinite()) return

        val sizePx = (22f * resources.displayMetrics.density).toInt()

        if (userMarker == null) {
            userMarker = Marker().apply {
                icon = OverlayImage.fromResource(R.drawable.ic_user_arrow)
                width = sizePx
                height = sizePx
                anchor = PointF(0.5f, 0.5f)
                isFlat = true
            }
        }

        userMarker?.apply {
            position = latLng
            val targetAngle = if (hasSensorReading) {
                computeArrowAngle(currentAzimuthDeg)
            } else {
                bearing
            }
            if (targetAngle.isFinite()) {
                angle = targetAngle
            }
            map = naverMap
        }
    }

    override fun onMapReady(map: NaverMap) {
        naverMap = map
        naverMap.locationSource = locationSource
        naverMap.locationTrackingMode = LocationTrackingMode.Follow

        naverMap.locationOverlay.isVisible = false

        naverMap.addOnLocationChangeListener { location ->
            if (location.latitude.isFinite() && location.longitude.isFinite()) {
                val currentLatLng = LatLng(location.latitude, location.longitude)
                updateUserMarker(currentLatLng, location.bearing)
            }
        }

        val isRunning = prefs.getBoolean("isServiceRunning", false)
        if (isRunning) {
            val destName = prefs.getString("destination", "") ?: ""
            val lat = prefs.getFloat("destLat", 0f).toDouble()
            val lng = prefs.getFloat("destLng", 0f).toDouble()
            if (lat != 0.0 && lng != 0.0) {
                drawDestinationOverlay(LatLng(lat, lng), destName)
            }
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<String>, grantResults: IntArray) {
        if (locationSource.onRequestPermissionsResult(requestCode, permissions, grantResults)) {
            if (!locationSource.isActivated) {
                naverMap.locationTrackingMode = LocationTrackingMode.None
            }
            return
        }
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
    }

    private fun checkPermissions() {
        val permissions = mutableListOf(
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION
        )

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            permissions.add(Manifest.permission.POST_NOTIFICATIONS)
        }

        val missingPermissions = permissions.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }

        if (missingPermissions.isNotEmpty()) {
            ActivityCompat.requestPermissions(this, missingPermissions.toTypedArray(), 100)
        }
    }

    override fun onResume() {
        super.onResume()
        rotationSensor?.let {
            sensorManager.registerListener(
                sensorListener,
                it,
                SensorManager.SENSOR_DELAY_UI
            )
        }
        checkServiceAndUpdateUI()
        updateSoundLabel()
    }

    override fun onPause() {
        super.onPause()
        sensorManager.unregisterListener(sensorListener)
        suggestionPopup?.dismiss()
    }

    private fun checkServiceAndUpdateUI() {
        val isRunning = prefs.getBoolean("isServiceRunning", false)
        val destination = prefs.getString("destination", "") ?: ""
        updateUI(isRunning, destination)
    }

    private fun updateUI(isRunning: Boolean, destination: String) {
        Log.d("MAIN_DEBUG", "updateUI 호출됨 - isRunning: $isRunning")
        if (isRunning) {
            btnStartService.text = "하차 알림 종료하기"
            tvStatus.text = getString(R.string.tracking_destination, destination)
            setDestinationTextSilently(destination)
            etDestination.isEnabled = false
            suggestionPopup?.dismiss()
        } else {
            btnStartService.text = "하차 알림 시작하기"
            tvStatus.text = "알림이 중지되어 있습니다."
            etDestination.isEnabled = true
            if (etDestination.text.toString().isNotEmpty() && prefs.getString("destination", null) == null) {
                selectedCandidate = null
                setDestinationTextSilently("")
            }
        }
    }

    override fun onDestroy() {
        autocompleteJob?.cancel()
        startSearchJob?.cancel()
        suggestionPopup?.dismiss()
        userMarker?.map = null
        userMarker = null
        super.onDestroy()
    }
}