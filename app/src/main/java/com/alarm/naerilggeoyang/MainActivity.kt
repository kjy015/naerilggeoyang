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

class MainActivity : AppCompatActivity() {

    private lateinit var etDestination: EditText
    private lateinit var btnStartService: Button
    private lateinit var tvStatus: TextView

    // 기기 내에 상태를 안전하게 저장하기 위한 SharedPreferences 선언
    private val prefs: SharedPreferences by lazy {
        getSharedPreferences("AppPrefs", Context.MODE_PRIVATE)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        etDestination = findViewById(R.id.etDestination)
        btnStartService = findViewById(R.id.btnStartService)
        tvStatus = findViewById(R.id.tvStatus)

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

                // 서비스 시작 상태와 목적지 저장
                prefs.edit()
                    .putBoolean("isServiceRunning", true)
                    .putString("destination", destination)
                    .apply()

                // 서비스 시작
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
                // 서비스 종료 상태 저장
                prefs.edit()
                    .putBoolean("isServiceRunning", false)
                    .remove("destination")
                    .apply()

                // 서비스 종료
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

    override fun onResume() {
        super.onResume()
        // 앱 화면으로 다시 돌아올 때마다 저장된 상태를 읽어와 UI 복원
        checkServiceAndUpdateUI()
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
            etDestination.isEnabled = false // 추적 중에는 입력창 잠금
        } else {
            btnStartService.text = "하차 알림 시작하기"
            tvStatus.text = "알림이 중지되어 있습니다."
            etDestination.isEnabled = true // 중지 시 입력창 해제
            if (etDestination.text.toString().isNotEmpty() && prefs.getString("destination", null) == null) {
                etDestination.setText("")
            }
        }
    }
}