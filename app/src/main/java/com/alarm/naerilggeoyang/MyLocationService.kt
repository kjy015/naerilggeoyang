package com.alarm.naerilggeoyang

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.PackageManager
import android.location.Location
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.net.Uri
import android.os.IBinder
import android.os.Looper
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import com.google.android.gms.location.*

class MyLocationService : Service() {

    companion object {
        private const val CHANNEL_ID = "location_service_channel"
        private const val ALERT_CHANNEL_SOUND = "alert_channel_sound"
        private const val ALERT_CHANNEL_VIBRATE = "alert_channel_vibrate"
        private const val NOTIFICATION_ID = 1
    }

    private lateinit var fusedLocationClient: FusedLocationProviderClient
    private lateinit var locationCallback: LocationCallback
    private lateinit var audioManager: AudioManager

    private var mediaPlayer: MediaPlayer? = null

    private var destLat: Double = 0.0
    private var destLng: Double = 0.0
    private var destinationName: String = "목적지"

    private var alerted1km: Boolean = false
    private var alerted500m: Boolean = false
    private var alerted300m: Boolean = false

    override fun onCreate() {
        super.onCreate()
        createNotificationChannels()

        fusedLocationClient = LocationServices.getFusedLocationProviderClient(this)
        audioManager = getSystemService(AUDIO_SERVICE) as AudioManager

        locationCallback = object : LocationCallback() {
            override fun onLocationResult(locationResult: LocationResult) {
                for (location in locationResult.locations) {
                    val lat = location.latitude
                    val lon = location.longitude

                    Log.d("GPS_TEST", "현재 위치 위도: $lat, 경도: $lon")

                    if (destLat != 0.0 && destLng != 0.0) {
                        val distance = calculateDistance(lat, lon, destLat, destLng)
                        Log.d("GPS_TEST", "목적지까지 남은 거리: ${distance}m")

                        val hasHeadset = isHeadsetConnected()

                        if (distance <= 300.0 && !alerted300m) {
                            alerted1km = true
                            alerted500m = true
                            alerted300m = true

                            // 위치 업데이트는 멈춰 불필요한 재알림 방지 (알람 소리는 사용자가 끌 때까지 유지)
                            fusedLocationClient.removeLocationUpdates(locationCallback)

                            // 300m 알림은 소리 없이 표시 (소리는 MediaPlayer가 전담)
                            triggerStepAlert(300, "🚨 목적지 근처 도착! 앱에서 알림을 종료하세요!", false)
                            // 시범 테스트용(나중에 이거 지우고 밑의 주석 풀기): 이어폰 없이도 300m 반복 알람 울림
                            // startLoopingAlarm()

                            // 컴퓨터 시범 테스트시 이 부분 지우기
                            if (hasHeadset) {
                                startLoopingAlarm()
                            }
                            //

                        } else if (distance <= 500.0 && !alerted500m) {
                            alerted1km = true
                            alerted500m = true
                            triggerStepAlert(500, "목적지가 500m 앞입니다. 내릴 준비를 하세요!", hasHeadset)
                        } else if (distance <= 1000.0 && !alerted1km) {
                            alerted1km = true
                            triggerStepAlert(1000, "곧 목적지에 접근합니다 (약 1km 전)", false)

                        }
                    }
                }
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent != null) {
            destinationName = intent.getStringExtra("DESTINATION") ?: "목적지"
            destLat = intent.getDoubleExtra("DEST_LAT", 0.0)
            destLng = intent.getDoubleExtra("DEST_LNG", 0.0)
        }

        stopLoopingAlarm()
        alerted1km = false
        alerted500m = false
        alerted300m = false

        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("내릴꺼양 🐑")
            .setContentText("'$destinationName' (으)로 이동 중... 위치 추적 중입니다.")
            .setSmallIcon(R.mipmap.ic_launcher)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()

        startForeground(NOTIFICATION_ID, notification)
        startLocationUpdates()

        return START_NOT_STICKY
    }

    private fun resolveAlarmUri(): Uri {
        val prefs = getSharedPreferences("AppPrefs", MODE_PRIVATE)
        val soundType = prefs.getString("alarmSoundType", "DEFAULT")
        val customUriStr = prefs.getString("customAlarmUri", null)

        if (soundType == "CUSTOM" && !customUriStr.isNullOrBlank()) {
            return customUriStr.toUri()
        }

        return RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
            ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
    }

    private fun startLoopingAlarm() {
        if (mediaPlayer != null) return

        val targetUri = resolveAlarmUri()
        val fallbackUri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
            ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)

        mediaPlayer = createAndStartPlayer(targetUri) ?: fallbackUri?.let { createAndStartPlayer(it) }
    }

    private fun findPreferredHeadsetDevice(): AudioDeviceInfo? {
        val devices = audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        return devices.firstOrNull { device ->
            when (device.type) {
                AudioDeviceInfo.TYPE_WIRED_HEADSET,
                AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
                AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
                AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
                AudioDeviceInfo.TYPE_BLE_HEADSET,
                AudioDeviceInfo.TYPE_USB_HEADSET,
                AudioDeviceInfo.TYPE_AUX_LINE -> true
                else -> false
            }
        }
    }

    private fun createAndStartPlayer(uri: Uri): MediaPlayer? {
        return try {
            MediaPlayer().apply {
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build()
                )
                setDataSource(this@MyLocationService, uri)
                isLooping = true
                prepare()
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    findPreferredHeadsetDevice()?.let { device ->
                        setPreferredDevice(device)
                    }
                }
                start()
            }
        } catch (e: Exception) {
            e.printStackTrace()
            null
        }
    }

    private fun stopLoopingAlarm() {
        mediaPlayer?.let { player ->
            try {
                if (player.isPlaying) {
                    player.stop()
                }
            } catch (_: IllegalStateException) {
            }
            player.release()
        }
        mediaPlayer = null
    }

    private fun calculateDistance(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Float {
        val results = FloatArray(1)
        Location.distanceBetween(lat1, lon1, lat2, lon2, results)
        return results[0]
    }

    private fun isHeadsetConnected(): Boolean {
        // 시범 테스트용(나중에 이거 지우고 밑의 주석 풀기): 이어폰 미연결 상태에서도 소리 채널 사용
        // return true

        // 에뮬레이터 테스트 시 true 로 두고 테스트 가능
        val devices = audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        for (device in devices) {
            when (device.type) {
                AudioDeviceInfo.TYPE_WIRED_HEADSET,
                AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
                AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
                AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
                AudioDeviceInfo.TYPE_BLE_HEADSET,
                AudioDeviceInfo.TYPE_USB_HEADSET,
                AudioDeviceInfo.TYPE_AUX_LINE -> return true
                else -> Unit
            }
        }
        return false
        //
    }

    private fun triggerStepAlert(radiusMeter: Int, message: String, useSound: Boolean) {
        val intent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
        }
        val pendingIntent = PendingIntent.getActivity(
            this, radiusMeter, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val channelId = if (radiusMeter == 1000) {
            CHANNEL_ID
        } else if (useSound) {
            ALERT_CHANNEL_SOUND
        } else {
            ALERT_CHANNEL_VIBRATE
        }

        val builder = NotificationCompat.Builder(this, channelId)
            .setContentTitle("내릴꺼양 알림 (${radiusMeter}m 전)")
            .setContentText(message)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setPriority(
                if (radiusMeter == 1000) NotificationCompat.PRIORITY_LOW
                else NotificationCompat.PRIORITY_HIGH
            )
            .setContentIntent(pendingIntent)
            .setAutoCancel(true)

        val notificationManager = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        notificationManager.notify(NOTIFICATION_ID + radiusMeter, builder.build())
    }

    private fun startLocationUpdates() {
        val locationRequest = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 5000L).apply {
            setMinUpdateIntervalMillis(2000L)
            setIntervalMillis(5000L)
        }.build()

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
        stopLoopingAlarm()
        fusedLocationClient.removeLocationUpdates(locationCallback)
        stopForeground(STOP_FOREGROUND_REMOVE)
    }

    override fun onBind(intent: Intent?): IBinder? {
        return null
    }

    private fun createNotificationChannels() {
        val manager = getSystemService(NOTIFICATION_SERVICE) as NotificationManager

        val serviceChannel = NotificationChannel(
            CHANNEL_ID,
            "위치 추적 서비스",
            NotificationManager.IMPORTANCE_LOW
        )
        manager.createNotificationChannel(serviceChannel)

        val soundUri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
        val soundChannel = NotificationChannel(
            ALERT_CHANNEL_SOUND,
            "하차 도착 알림 (소리 포함)",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            enableVibration(true)
            enableLights(true)
            setSound(
                soundUri,
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_NOTIFICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
            )
        }
        manager.createNotificationChannel(soundChannel)

        val vibrateChannel = NotificationChannel(
            ALERT_CHANNEL_VIBRATE,
            "하차 도착 알림 (진동만)",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            enableVibration(true)
            enableLights(true)
            setSound(null, null)
        }
        manager.createNotificationChannel(vibrateChannel)
    }
}