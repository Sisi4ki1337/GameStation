package com.example.host

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.example.AppContainer
import com.example.MainActivity
import com.example.R

/**
 * Dedicated Foreground Service for MediaProjection screen capture.
 * Started strictly AFTER user grants MediaProjection consent and calls startForeground()
 * with FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION before getMediaProjection() is invoked,
 * satisfying Android 14-16 security requirements while remaining compatible with Android 9.
 */
class HostScreenCaptureService : Service() {

  override fun onBind(intent: Intent?): IBinder? = null

  override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
    if (intent?.action == ACTION_STOP) {
      pendingPermissionData = null
      AppContainer.get(this).hostStreamingManager.stopStreaming(notifyServiceStop = false)
      stopForegroundCompat()
      stopSelf()
      return START_NOT_STICKY
    }

    ensureNotificationChannel()
    val notification = buildNotification()
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
      startForeground(
        NOTIFICATION_ID,
        notification,
        ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION,
      )
    } else {
      startForeground(NOTIFICATION_ID, notification)
    }

    val permissionData = pendingPermissionData
    pendingPermissionData = null
    if (permissionData != null) {
      AppContainer.get(this).hostStreamingManager.startCaptureWithPermissionData(permissionData)
    } else {
      stopForegroundCompat()
      stopSelf()
    }

    return START_NOT_STICKY
  }

  override fun onDestroy() {
    AppContainer.get(this).hostStreamingManager.stopStreaming(notifyServiceStop = false)
    super.onDestroy()
  }

  @Suppress("DEPRECATION")
  private fun stopForegroundCompat() {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
      stopForeground(STOP_FOREGROUND_REMOVE)
    } else {
      stopForeground(true)
    }
  }

  private fun ensureNotificationChannel() {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
      val manager = getSystemService(NotificationManager::class.java)
      val channel = NotificationChannel(
        CHANNEL_ID,
        getString(R.string.notification_capture_channel_name),
        NotificationManager.IMPORTANCE_LOW,
      )
      manager?.createNotificationChannel(channel)
    }
  }

  private fun buildNotification(): Notification {
    val openIntent = Intent(this, MainActivity::class.java).apply {
      flags = Intent.FLAG_ACTIVITY_SINGLE_TOP
    }
    val pendingFlags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
      PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    } else {
      PendingIntent.FLAG_UPDATE_CURRENT
    }
    val pendingIntent = PendingIntent.getActivity(this, 1, openIntent, pendingFlags)

    return NotificationCompat.Builder(this, CHANNEL_ID)
      .setSmallIcon(R.mipmap.ic_launcher)
      .setContentTitle(getString(R.string.app_name))
      .setContentText(getString(R.string.notification_capture_running))
      .setOngoing(true)
      .setContentIntent(pendingIntent)
      .build()
  }

  companion object {
    private const val CHANNEL_ID = "gamestation_media_projection"
    private const val NOTIFICATION_ID = 4769
    const val ACTION_START = "com.example.host.CAPTURE_START"
    const val ACTION_STOP = "com.example.host.CAPTURE_STOP"

    @Volatile
    private var pendingPermissionData: Intent? = null

    fun start(context: Context, permissionData: Intent) {
      pendingPermissionData = permissionData
      val intent = Intent(context, HostScreenCaptureService::class.java).apply {
        action = ACTION_START
      }
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        context.startForegroundService(intent)
      } else {
        context.startService(intent)
      }
    }

    fun stop(context: Context) {
      pendingPermissionData = null
      val intent = Intent(context, HostScreenCaptureService::class.java).apply {
        action = ACTION_STOP
      }
      context.startService(intent)
    }
  }
}
