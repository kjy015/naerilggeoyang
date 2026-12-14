package com.alarm.naerilggeoyang

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.graphics.Color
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
import android.util.Log
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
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
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

class MainActivity : AppCompatActivity(), OnMapReadyCallback {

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

    private val LOCATION_PERMISSION_REQUEST_CODE = 1000
    private val ALERT_RADIUS_METERS = 500.0

    private val prefs: SharedPreferences by lazy {
        getSharedPreferences("AppPrefs", Context.MODE_PRIVATE)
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
                prefs.edit()
                    .putString("alarmSoundType", "CUSTOM")
                    .putString("customAlarmUri", uri.toString())
                    .putString("customAlarmName", fileName)
                    .apply()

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

                // 화살표 원본이 오른쪽(90도 방향)을 향하므로 방향 기준 보정
                val arrowAngle = (azimuthDeg + 90f) % 360f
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

        sensorManager = getSystemService(Context.SENSOR_SERVICE) as SensorManager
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

        btnDefaultSound.setOnClickListener {
            prefs.edit()
                .putString("alarmSoundType", "DEFAULT")
                .remove("customAlarmUri")
                .remove("customAlarmName")
                .apply()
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
                searchAndStartTracking(destination)
            } else {
                stopTracking()
            }
        }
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
        btnStartService.isEnabled = false
        tvStatus.text = "'$destinationName' 위치 검색 중..."

        lifecycleScope.launch {
            val latLng = withContext(Dispatchers.IO) {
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

            btnStartService.isEnabled = true

            if (latLng == null) {
                tvStatus.text = "알림이 중지되어 있습니다."
                Toast.makeText(this@MainActivity, "목적지를 찾을 수 없습니다. 역 이름이나 주소를 정확히 입력해주세요.", Toast.LENGTH_SHORT).show()
                return@launch
            }

            drawDestinationOverlay(latLng, destinationName)

            prefs.edit()
                .putBoolean("isServiceRunning", true)
                .putString("destination", destinationName)
                .putFloat("destLat", latLng.latitude.toFloat())
                .putFloat("destLng", latLng.longitude.toFloat())
                .apply()

            val intent = Intent(this@MainActivity, MyLocationService::class.java).apply {
                putExtra("DESTINATION", destinationName)
                putExtra("DEST_LAT", latLng.latitude)
                putExtra("DEST_LNG", latLng.longitude)
                putExtra("RADIUS", ALERT_RADIUS_METERS)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                startForegroundService(intent)
            } else {
                startService(intent)
            }

            updateUI(true, destinationName)
            Toast.makeText(this@MainActivity, "하차 알림 추적을 시작합니다. (반경 ${ALERT_RADIUS_METERS.toInt()}m)", Toast.LENGTH_SHORT).show()
        }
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
            color = Color.parseColor("#33FF0000")
            outlineColor = Color.parseColor("#CCFF0000")
            outlineWidth = 4
            map = naverMap
        }

        naverMap.locationTrackingMode = LocationTrackingMode.NoFollow
        naverMap.moveCamera(CameraUpdate.scrollTo(latLng))
    }

    private fun stopTracking() {
        Log.d("MAIN_DEBUG", "stopTracking() 실행됨!")

        prefs.edit()
            .putBoolean("isServiceRunning", false)
            .remove("destination")
            .remove("destLat")
            .remove("destLng")
            .apply()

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

    private fun dpToPx(dp: Float): Int {
        return (dp * resources.displayMetrics.density).toInt()
    }

    private fun updateUserMarker(latLng: LatLng, bearing: Float = 0f) {
        if (!::naverMap.isInitialized) return
        if (!latLng.latitude.isFinite() || !latLng.longitude.isFinite()) return

        val sizePx = dpToPx(22f)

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
                (currentAzimuthDeg + 90f) % 360f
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
            tvStatus.text = "'$destination' (으)로 이동 중... 알림 추적 중"
            etDestination.setText(destination)
            etDestination.isEnabled = false
        } else {
            btnStartService.text = "하차 알림 시작하기"
            tvStatus.text = "알림이 중지되어 있습니다."
            etDestination.isEnabled = true
            if (etDestination.text.toString().isNotEmpty() && prefs.getString("destination", null) == null) {
                etDestination.setText("")
            }
        }
    }

    override fun onDestroy() {
        userMarker?.map = null
        userMarker = null
        super.onDestroy()
    }
}