package com.alarm.naerilggeoyang

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.location.Location
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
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

        private const val VIBRATE_ON_MS = 700L
        private const val VIBRATE_OFF_MS = 250L
        private const val VIBRATE_CYCLE_MS = VIBRATE_ON_MS + VIBRATE_OFF_MS
    }

    private lateinit var fusedLocationClient: FusedLocationProviderClient
    private lateinit var locationCallback: LocationCallback
    private lateinit var audioManager: AudioManager

    private var mediaPlayer: MediaPlayer? = null
    private var audioFocusRequest: AudioFocusRequest? = null
    private var hasAudioFocus: Boolean = false
    private var isNoisyReceiverRegistered: Boolean = false

    private var vibrator: Vibrator? = null
    private var isVibrating: Boolean = false
    private val vibrationHandler = Handler(Looper.getMainLooper())

    private var destLat: Double = 0.0
    private var destLng: Double = 0.0
    private var destinationName: String = "목적지"

    private var alerted800m: Boolean = false
    private var alerted400m: Boolean = false

    // 이어폰 분리 감지 시 알람 소리 중지
    private val noisyReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY) {
                Log.d("ALARM_DEBUG", "이어폰 분리 감지 -> 알람 소리 중지")
                stopLoopingAlarm()
            }
        }
    }

    // 화면 꺼짐으로 시스템이 진동을 취소해도 다음 주기에 다시 울리도록 하는 루프
    private val vibrationRunnable = object : Runnable {
        override fun run() {
            if (!isVibrating) return
            vibrateOnce()
            vibrationHandler.postDelayed(this, VIBRATE_CYCLE_MS)
        }
    }

    override fun onCreate() {
        super.onCreate()
        createNotificationChannels()

        fusedLocationClient = LocationServices.getFusedLocationProviderClient(this)
        audioManager = getSystemService(AUDIO_SERVICE) as AudioManager
        vibrator = createVibrator()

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

                        if (distance <= 400.0 && !alerted400m) {
                            alerted800m = true
                            alerted400m = true

                            // 위치 업데이트는 멈춰 불필요한 재알림 방지 (알람 소리/진동은 사용자가 끌 때까지 유지)
                            fusedLocationClient.removeLocationUpdates(locationCallback)

                            // 400m 알림은 소리 없이 표시 (소리/진동은 서비스가 전담)
                            triggerStepAlert(400, "🚨 목적지 근처 도착! 앱에서 알림을 종료하세요!", false)

                            // 이어폰 연결 시: 소리 + 강한 연속 진동
                            // 이어폰 미연결 시: 강한 연속 진동만
                            if (hasHeadset) {
                                startLoopingAlarm()
                            } else {
                                stopLoopingAlarm()
                            }
                            startLoopingVibration()
                        } else if (distance <= 800.0 && !alerted800m) {
                            alerted800m = true
                            triggerStepAlert(800, "목적지가 800m 앞입니다. 내릴 준비를 하세요!", hasHeadset)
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
        stopLoopingVibration()
        alerted800m = false
        alerted400m = false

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

    private fun createVibrator(): Vibrator? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val manager = getSystemService(VIBRATOR_MANAGER_SERVICE) as? VibratorManager
            manager?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            getSystemService(VIBRATOR_SERVICE) as? Vibrator
        }
    }

    private fun vibrateOnce() {
        val vib = vibrator ?: return
        if (!vib.hasVibrator()) return

        try {
            val effect = if (vib.hasAmplitudeControl()) {
                VibrationEffect.createOneShot(VIBRATE_ON_MS, 255)
            } else {
                VibrationEffect.createOneShot(VIBRATE_ON_MS, VibrationEffect.DEFAULT_AMPLITUDE)
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                val attrs = VibrationAttributes.Builder()
                    .setUsage(VibrationAttributes.USAGE_ALARM)
                    .build()
                vib.vibrate(effect, attrs)
            } else {
                val attrs = AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ALARM)
                    .build()
                @Suppress("DEPRECATION")
                vib.vibrate(effect, attrs)
            }
        } catch (e: Exception) {
            Log.e("ALARM_DEBUG", "단발 진동 실행 실패", e)
        }
    }

    private fun startLoopingVibration() {
        val vib = vibrator ?: return
        if (!vib.hasVibrator() || isVibrating) return

        isVibrating = true
        vibrationHandler.removeCallbacks(vibrationRunnable)
        vibrationHandler.post(vibrationRunnable)
    }

    private fun stopLoopingVibration() {
        isVibrating = false
        vibrationHandler.removeCallbacks(vibrationRunnable)
        try {
            vibrator?.cancel()
        } catch (_: Exception) {
        }
    }

    private fun registerNoisyReceiver() {
        if (isNoisyReceiverRegistered) return
        try {
            val filter = IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY)
            ContextCompat.registerReceiver(
                this,
                noisyReceiver,
                filter,
                ContextCompat.RECEIVER_NOT_EXPORTED
            )
            isNoisyReceiverRegistered = true
        } catch (e: Exception) {
            Log.e("ALARM_DEBUG", "noisyReceiver 등록 실패", e)
        }
    }

    private fun unregisterNoisyReceiver() {
        if (!isNoisyReceiverRegistered) return
        try {
            unregisterReceiver(noisyReceiver)
        } catch (_: IllegalArgumentException) {
        }
        isNoisyReceiverRegistered = false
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

    private fun requestAlarmAudioFocus(): Boolean {
        if (hasAudioFocus) return true

        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
            .build()

        val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
            .setAudioAttributes(attrs)
            .setWillPauseWhenDucked(false)
            .setOnAudioFocusChangeListener { focusChange ->
                Log.d("ALARM_DEBUG", "AudioFocus 변경: $focusChange")
            }
            .build()

        audioFocusRequest = request
        val granted = audioManager.requestAudioFocus(request) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        hasAudioFocus = granted
        return granted
    }

    private fun releaseAlarmAudioFocus() {
        if (!hasAudioFocus && audioFocusRequest == null) return

        audioFocusRequest?.let { audioManager.abandonAudioFocusRequest(it) }
        audioFocusRequest = null
        hasAudioFocus = false
    }

    private fun startLoopingAlarm() {
        if (mediaPlayer != null) return

        requestAlarmAudioFocus()

        val targetUri = resolveAlarmUri()
        val fallbackUri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
            ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)

        val player = createAndStartPlayer(targetUri) ?: fallbackUri?.let { createAndStartPlayer(it) }
        if (player == null) {
            releaseAlarmAudioFocus()
            return
        }
        mediaPlayer = player
        registerNoisyReceiver()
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
                start()
            }
        } catch (e: Exception) {
            Log.e("ALARM_DEBUG", "MediaPlayer 재생 실패: $uri", e)
            null
        }
    }

    private fun stopLoopingAlarm() {
        unregisterNoisyReceiver()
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
        releaseAlarmAudioFocus()
    }

    private fun calculateDistance(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Float {
        val results = FloatArray(1)
        Location.distanceBetween(lat1, lon1, lat2, lon2, results)
        return results[0]
    }

    private fun isHeadsetConnected(): Boolean {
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
    }

    private fun triggerStepAlert(radiusMeter: Int, message: String, useSound: Boolean) {
        val intent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
        }
        val pendingIntent = PendingIntent.getActivity(
            this, radiusMeter, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val channelId = if (useSound) {
            ALERT_CHANNEL_SOUND
        } else {
            ALERT_CHANNEL_VIBRATE
        }

        val builder = NotificationCompat.Builder(this, channelId)
            .setContentTitle("내릴꺼양 알림 (${radiusMeter}m 전)")
            .setContentText(message)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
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
        stopLoopingVibration()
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