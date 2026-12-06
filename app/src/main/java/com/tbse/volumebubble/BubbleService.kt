package com.tbse.volumebubble

import android.app.AlarmManager
import android.app.AppOpsManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.media.AudioManager
import android.os.Build
import android.os.IBinder
import android.os.Handler
import android.os.Looper
import android.os.ResultReceiver
import android.os.SystemClock
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat

class BubbleService : Service() {
    private val preferences by lazy { BubblePreferences.open(this) }
    private val audio by lazy { getSystemService(Context.AUDIO_SERVICE) as AudioManager }
    private var overlay: BubbleOverlay? = null
    private var foreground = false
    private var watchingPermission = false
    private val addResults = mutableListOf<ResultReceiver>()
    private val handler = Handler(Looper.getMainLooper())
    private var watchingVolume = false
    private val levelUpdate = Runnable { updateLevel() }

    // VOLUME_CHANGED_ACTION is not in the public SDK but has been broadcast by AudioService on
    // every supported release; if a device never sends it the readout still updates after taps.
    private val volumeReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = scheduleLevelUpdate()
    }

    private val permissionListener = AppOpsManager.OnOpChangedListener { _, _ ->
        ContextCompat.getMainExecutor(this).execute {
            if (foreground && !BubblePreferences.canDraw(this)) stopSelf()
        }
    }

    private val preferenceListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        when (key) {
            BubblePreferences.ENABLED -> if (!isEnabled()) stopSelf()
            BubblePreferences.SIZE, BubblePreferences.OPACITY,
            BubblePreferences.LOCKED, BubblePreferences.COLOR -> overlay?.refresh()
            BubblePreferences.SHOW_LEVEL -> {
                overlay?.refresh()
                updateLevel()
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        try {
            ServiceCompat.startForeground(
                this, NOTIFICATION_ID, notification(),
                if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0
            )
            foreground = true
        } catch (exception: SecurityException) {
            Log.w(TAG, "Foreground permission unavailable", exception)
        } catch (exception: IllegalStateException) {
            // ForegroundServiceStartNotAllowedException extends IllegalStateException on API 31+.
            Log.w(TAG, "Foreground promotion was blocked", exception)
        }
        if (!foreground) return

        preferences.registerOnSharedPreferenceChangeListener(preferenceListener)
        if (Build.VERSION.SDK_INT >= 23) {
            val appOps = getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
            appOps.startWatchingMode(AppOpsManager.OPSTR_SYSTEM_ALERT_WINDOW, packageName, permissionListener)
            watchingPermission = true
        }
        ContextCompat.registerReceiver(
            this, volumeReceiver, IntentFilter(VOLUME_CHANGED_ACTION), ContextCompat.RECEIVER_NOT_EXPORTED
        )
        watchingVolume = true
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_REMOVE) {
            disable()
            return START_NOT_STICKY
        }
        val result = intent?.let { IntentCompat.getParcelableExtra(it, EXTRA_RESULT, ResultReceiver::class.java) }
        if (result != null) addResults.add(result)
        if (!foreground || !BubblePreferences.canDraw(this) || (result == null && !isEnabled())) {
            finishAdd(false)
            stopSelf(startId)
            return START_NOT_STICKY
        }
        return if (ensureOverlay()) START_STICKY else START_NOT_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        super.onTaskRemoved(rootIntent)
        // The started foreground service survives the task. Reattach if needed in the
        // same service; START_STICKY lets Android recreate it if the process is killed.
        if (foreground && isEnabled() && BubblePreferences.canDraw(this)) {
            ensureOverlay()
            scheduleRestart()
        }
    }

    /**
     * Some pre-Android 12 OEM builds kill the whole process when the task is swiped away.
     * An inexact alarm brings the service back without any extra permission. Android 12+
     * blocks foreground-service starts from inexact alarms, and there the service is kept
     * alive by its foreground state and START_STICKY instead.
     */
    private fun scheduleRestart() {
        if (Build.VERSION.SDK_INT >= 31) return
        try {
            val alarms = getSystemService(Context.ALARM_SERVICE) as AlarmManager
            alarms.set(AlarmManager.ELAPSED_REALTIME, SystemClock.elapsedRealtime() + RESTART_DELAY_MS, restartIntent())
        } catch (exception: RuntimeException) {
            Log.w(TAG, "Could not schedule bubble restart", exception)
        }
    }

    private fun cancelRestart() {
        if (Build.VERSION.SDK_INT >= 31) return
        try {
            (getSystemService(Context.ALARM_SERVICE) as AlarmManager).cancel(restartIntent())
        } catch (exception: RuntimeException) {
            Log.w(TAG, "Could not cancel bubble restart", exception)
        }
    }

    private fun restartIntent(): PendingIntent {
        val intent = Intent(this, BubbleService::class.java).setAction(ACTION_RESTORE)
        val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        return if (Build.VERSION.SDK_INT >= 26) {
            PendingIntent.getForegroundService(this, RESTART_REQUEST, intent, flags)
        } else {
            PendingIntent.getService(this, RESTART_REQUEST, intent, flags)
        }
    }

    private fun scheduleLevelUpdate() {
        handler.removeCallbacks(levelUpdate)
        handler.postDelayed(levelUpdate, LEVEL_UPDATE_DELAY_MS)
    }

    private fun updateLevel() {
        val current = overlay ?: return
        if (!preferences.getBoolean(BubblePreferences.SHOW_LEVEL, false)) return
        val stream = AudioManager.STREAM_MUSIC
        val muted = Build.VERSION.SDK_INT >= 23 && audio.isStreamMute(stream)
        current.showLevel(
            if (muted) null
            else BubblePreferences.volumePercent(audio.getStreamVolume(stream), audio.getStreamMaxVolume(stream))
        )
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        overlay?.refresh()
    }

    private fun ensureOverlay(): Boolean {
        val existing = overlay
        if (existing != null) {
            if (existing.isAttached) finishAdd(true)
            return true
        }
        val newOverlay = BubbleOverlay(this, preferences, ::showVolumePanel, ::toggleMute, ::disable) {
            finishAdd(false)
            stopSelf()
        }
        overlay = newOverlay
        updateLevel()
        return newOverlay.show { finishAdd(true) }
    }

    private fun finishAdd(success: Boolean) {
        if (addResults.isEmpty()) return
        if (success) preferences.edit().putBoolean(BubblePreferences.ENABLED, true).apply()
        addResults.forEach { it.send(if (success) ADDED else ADD_FAILED, null) }
        addResults.clear()
    }

    private fun isEnabled() = preferences.getBoolean(BubblePreferences.ENABLED, false)

    private fun disable() {
        cancelRestart()
        preferences.edit().putBoolean(BubblePreferences.ENABLED, false).apply()
        finishAdd(false)
        stopSelf()
    }

    override fun onDestroy() {
        foreground = false
        handler.removeCallbacks(levelUpdate)
        if (!isEnabled()) cancelRestart()
        if (watchingVolume) {
            unregisterReceiver(volumeReceiver)
            watchingVolume = false
        }
        finishAdd(false)
        overlay?.close()
        overlay = null
        preferences.unregisterOnSharedPreferenceChangeListener(preferenceListener)
        if (watchingPermission) {
            val appOps = getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
            appOps.stopWatchingMode(permissionListener)
        }
        super.onDestroy()
    }

    private fun showVolumePanel() = changeVolume {
        audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_SAME, AudioManager.FLAG_SHOW_UI)
    }

    private fun toggleMute() = changeVolume {
        val stream = AudioManager.STREAM_MUSIC
        if (audio.isVolumeFixed) return@changeVolume
        if (Build.VERSION.SDK_INT >= 23) {
            try {
                audio.adjustStreamVolume(stream, AudioManager.ADJUST_TOGGLE_MUTE, AudioManager.FLAG_SHOW_UI)
                return@changeVolume
            } catch (_: IllegalArgumentException) {
                // Fall back on devices that reject the toggle direction.
            }
        }
        val current = audio.getStreamVolume(stream)
        val max = audio.getStreamMaxVolume(stream)
        if (current > 0) {
            preferences.edit().putInt(BubblePreferences.PREVIOUS_VOLUME, current).apply()
            audio.setStreamVolume(stream, 0, AudioManager.FLAG_SHOW_UI)
        } else if (max > 0) {
            val previous = preferences.getInt(BubblePreferences.PREVIOUS_VOLUME, max / 2)
            audio.setStreamVolume(stream, previous.coerceIn(1, max), AudioManager.FLAG_SHOW_UI)
        }
    }

    private fun changeVolume(action: () -> Unit) {
        try {
            action()
            scheduleLevelUpdate()
        } catch (exception: SecurityException) {
            // Some devices restrict volume changes when a system audio policy is active.
            Log.w(TAG, "Media volume change was blocked", exception)
        }
    }

    private fun notification(): android.app.Notification {
        if (Build.VERSION.SDK_INT >= 26) {
            val manager = getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL, getString(R.string.bubble_notification_channel), NotificationManager.IMPORTANCE_LOW)
            )
        }
        val settings = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE
        )
        val remove = PendingIntent.getService(
            this, 0, Intent(this, BubbleService::class.java).setAction(ACTION_REMOVE),
            PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_bubble)
            .setContentTitle(getString(R.string.bubble_service_running))
            .setContentIntent(settings)
            .addAction(R.drawable.ic_stat_bubble, getString(R.string.remove_bubble), remove)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
    }

    companion object {
        private const val TAG = "BubbleService"
        private const val CHANNEL = "bubble_service"
        private const val NOTIFICATION_ID = 42
        private const val ACTION_REMOVE = "com.tbse.volumebubble.REMOVE_BUBBLE"
        private const val ACTION_RESTORE = "com.tbse.volumebubble.RESTORE_BUBBLE"
        private const val EXTRA_RESULT = "add_result"
        private const val VOLUME_CHANGED_ACTION = "android.media.VOLUME_CHANGED_ACTION"
        private const val RESTART_REQUEST = 1
        private const val RESTART_DELAY_MS = 2_000L
        private const val LEVEL_UPDATE_DELAY_MS = 150L
        const val ADDED = 1
        const val ADD_FAILED = 0

        fun start(context: Context, result: ResultReceiver? = null): Boolean {
            if (!BubblePreferences.canDraw(context)) return false
            val intent = Intent(context, BubbleService::class.java).putExtra(EXTRA_RESULT, result)
            return try {
                ContextCompat.startForegroundService(context, intent)
                true
            } catch (exception: SecurityException) {
                Log.w(TAG, "Service permission unavailable", exception)
                false
            } catch (exception: IllegalStateException) {
                Log.w(TAG, "Background foreground-service start was blocked", exception)
                false
            }
        }

        fun remove(context: Context) {
            BubblePreferences.open(context).edit().putBoolean(BubblePreferences.ENABLED, false).apply()
            context.stopService(Intent(context, BubbleService::class.java))
        }
    }
}
