package com.alarm.naerilggeoyang

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import com.naver.maps.map.MapView
import com.naver.maps.map.NaverMapSdk

class MainActivity : AppCompatActivity() {

    private lateinit var etDestination: EditText
    private lateinit var btnStartService: Button
    private lateinit var tvStatus: TextView
    private lateinit var mapView: MapView // 지도 뷰 선언

    private val prefs: SharedPreferences by lazy {
        getSharedPreferences("AppPrefs", Context.MODE_PRIVATE)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        setContentView(R.layout.activity_main)

        // 2. 뷰 초기화 (중복 코드 제거 완료)
        etDestination = findViewById(R.id.etDestination)
        btnStartService = findViewById(R.id.btnStartService)
        tvStatus = findViewById(R.id.tvStatus)
        mapView = findViewById(R.id.mapView)

        // 3. 네이버 지도 뷰 생명주기 연동 (필수)
        mapView.onCreate(savedInstanceState)

        // 위치 권한 요청
        checkPermissions()

        btnStartService.setOnClickListener {
            val destination = etDestination.text.toString().trim()
            val isRunning = prefs.getBoolean("isServiceRunning", false)

            if (!isRunning) {
                if (destination.isEmpty()) {
                    Toast.makeText(this, "목적지를 입력해주세요!", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }

                prefs.edit()
                    .putBoolean("isServiceRunning", true)
                    .putString("destination", destination)
                    .apply()

                val intent = Intent(this, MyLocationService::class.java).apply {
                    putExtra("DESTINATION", destination)
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    startForegroundService(intent)
                } else {
                    startService(intent)
                }

                updateUI(true, destination)
                Toast.makeText(this, "하차 알림 추적을 시작합니다.", Toast.LENGTH_SHORT).show()
            } else {
                prefs.edit()
                    .putBoolean("isServiceRunning", false)
                    .remove("destination")
                    .apply()

                val intent = Intent(this, MyLocationService::class.java)
                stopService(intent)

                updateUI(false, "")
                Toast.makeText(this, "하차 알림 추적을 종료합니다.", Toast.LENGTH_SHORT).show()
            }
        }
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

    // 지도 뷰 생명주기 메서드 동기화 (네이버 지도 공식 가이드 필수 항목)
    override fun onStart() {
        super.onStart()
        mapView.onStart()
    }

    override fun onResume() {
        super.onResume()
        mapView.onResume()
        checkServiceAndUpdateUI()
    }

    override fun onPause() {
        super.onPause()
        mapView.onPause()
    }

    override fun onStop() {
        super.onStop()
        mapView.onStop()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        mapView.onSaveInstanceState(outState)
    }

    override fun onLowMemory() {
        super.onLowMemory()
        mapView.onLowMemory()
    }

    override fun onDestroy() {
        super.onDestroy()
        mapView.onDestroy()
    }

    private fun checkServiceAndUpdateUI() {
        val isRunning = prefs.getBoolean("isServiceRunning", false)
        val destination = prefs.getString("destination", "") ?: ""
        updateUI(isRunning, destination)
    }

    private fun updateUI(isRunning: Boolean, destination: String) {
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
}