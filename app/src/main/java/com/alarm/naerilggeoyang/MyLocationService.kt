package com.alarm.naerilggeoyang

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.IBinder
import android.os.Looper
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.google.android.gms.location.*

class MyLocationService : Service() {

    private val CHANNEL_ID = "location_service_channel"
    private val NOTIFICATION_ID = 1

    // GPS 위치를 가져올 핵심 요원과 콜백(결과를 받을 리스너) 선언
    private lateinit var fusedLocationClient: FusedLocationProviderClient
    private lateinit var locationCallback: LocationCallback

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()

        // 요원 초기화
        fusedLocationClient = LocationServices.getFusedLocationProviderClient(this)

        // 위치가 바뀔 때마다 실행될 동작 정의
        locationCallback = object : LocationCallback() {
            override fun onLocationResult(locationResult: LocationResult) {
                for (location in locationResult.locations) {
                    val lat = location.latitude   // 위도
                    val lon = location.longitude  // 경도

                    // 로그캣(Logcat) 창에 현재 위치가 찍힘
                    Log.d("GPS_TEST", "현재 위치 - 위도: $lat, 경도: $lon")

                    // TODO: 나중에 여기에 목적지 좌표와 현재 위치를 비교하여 반경 안에 들어오면 알림을 울리는 코드를 넣을 것
                }
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val destination = intent?.getStringExtra("DESTINATION") ?: "목적지"

        // 포그라운드 서비스에 필수적인 상단 알림 생성
        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("내릴꺼양 🐑")
            .setContentText("'$destination' (으)로 이동 중... 위치 추적 중입니다.")
            .setSmallIcon(R.mipmap.ic_launcher)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()

        // 5초 이내에 startForeground 호출 필수
        startForeground(NOTIFICATION_ID, notification)

        // GPS 위치 추적 시작 함수 호출
        startLocationUpdates()

        return START_STICKY
    }

    // 실시간 위치 요청을 시작하는 함수
    private fun startLocationUpdates() {
        // 위치 요청서 설정 (5초마다 갱신, 고정밀 GPS 모드)
        val locationRequest = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 5000L).apply {
            setMinUpdateIntervalMillis(2000L) // 가장 빠르게 갱신될 때의 간격 (2초)
            setIntervalMillis(5000L)         // 기본 갱신 간격 (5초)
        }.build()

        // 위치 권한이 허용되어 있는지 체크 후 추적 시작
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED) {
            fusedLocationClient.requestLocationUpdates(
                locationRequest,
                locationCallback,
                Looper.getMainLooper()
            )
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        // 서비스가 종료될 때 위치 추적도 같이 멈춤 (배터리 소모 방지)
        fusedLocationClient.removeLocationUpdates(locationCallback)
    }

    override fun onBind(intent: Intent?): IBinder? {
        return null
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "위치 추적 서비스",
                NotificationManager.IMPORTANCE_LOW
            )
            val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            manager.createNotificationChannel(channel)
        }
    }
}