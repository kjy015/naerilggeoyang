package com.alarm.naerilggeoyang

import android.Manifest
import android.content.Intent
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

    private var isServiceRunning = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        val etDestination = findViewById<EditText>(R.id.etDestination)
        val btnStartService = findViewById<Button>(R.id.btnStartService)
        val tvStatus = findViewById<TextView>(R.id.tvStatus)

        // 위치 권한 요청
        checkPermissions()

        btnStartService.setOnClickListener {
            val destination = etDestination.text.toString().trim()

            if (!isServiceRunning) {
                if (destination.isEmpty()) {
                    Toast.makeText(this, "목적지를 입력해주세요!", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }

                // 서비스 시작
                val intent = Intent(this, MyLocationService::class.java)
                intent.putExtra("DESTINATION", destination)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    startForegroundService(intent)
                } else {
                    startService(intent)
                }

                isServiceRunning = true
                btnStartService.text = "하차 알림 종료하기"
                tvStatus.text = "'$destination' (으)로 이동 중... 알림 추적 중"
                Toast.makeText(this, "하차 알림 추적을 시작합니다.", Toast.LENGTH_SHORT).show()
            } else {
                // 서비스 종료
                val intent = Intent(this, MyLocationService::class.java)
                stopService(intent)

                isServiceRunning = false
                btnStartService.text = "하차 알림 시작하기"
                tvStatus.text = "알림이 중지되어 있습니다."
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
}