package com.tacorian.fireplace.notify

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.tacorian.fireplace.MainActivity
import com.tacorian.fireplace.R
import com.tacorian.fireplace.data.ConnectionStatus
import com.tacorian.fireplace.data.FireplaceHost
import com.tacorian.fireplace.data.ProflameClient
import com.tacorian.fireplace.ui.ROOM_STALE_MS
import com.tacorian.fireplace.widget.WidgetSync
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Foreground service that runs only while the fireplace is in thermostat mode, to guard against a
 * stale room reading even with the app closed. Its notification is posted once and never updated,
 * so swiping it away keeps it gone. Stops itself when thermostat mode ends or the module is unreachable.
 */
class FireplaceService : Service() {
  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
  private val client = ProflameClient(scope)
  private var started = false
  private var wakeLock: PowerManager.WakeLock? = null

  override fun onBind(intent: Intent?): IBinder? = null

  override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
    if (!started) {
      started = true
      ensureChannel(this)
      ServiceCompat.startForeground(
        this, NOTIFICATION_ID, buildNotification(),
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE else 0,
      )
      client.start(FireplaceHost.get(this))
      observe()
      guardThermostat()
    }
    return START_NOT_STICKY
  }

  private fun observe() {
    scope.launch {
      combine(client.state, client.status) { s, c -> s to c }.distinctUntilChanged().collect { (state, status) ->
        if (state.synced && status == ConnectionStatus.Connected && !state.isThermostat) stopSelf()
      }
    }
    // Can't guard what we can't reach; don't linger as a stuck notification.
    scope.launch {
      @OptIn(kotlinx.coroutines.FlowPreview::class)
      client.status.debounce(UNREACHABLE_MS).collect { if (it != ConnectionStatus.Connected) stopSelf() }
    }
    // Keep the home screen widget in step while the app is closed.
    scope.launch {
      @OptIn(kotlinx.coroutines.FlowPreview::class)
      client.state.debounce(500).collect { if (it.synced) WidgetSync.push(applicationContext, it) }
    }
  }

  /**
   * The module heats to the remote's last room reading. The remote mostly reports when the temperature
   * changes, but can miss changes, and a reading stuck below the target keeps the burner going. So in
   * thermostat mode, if the burner has burned for [ROOM_STALE_MS] with no new reading (the room should
   * be warming), the fireplace is turned off. While the thermostat idles, a quiet line is harmless.
   * If the module doesn't report burner state, any [ROOM_STALE_MS] without a reading counts.
   */
  private fun guardThermostat() {
    scope.launch {
      var thermostatSince: Long? = null
      var litSince: Long? = null
      while (isActive) {
        val state = client.state.value
        val now = System.currentTimeMillis()
        if (!state.isThermostat) {
          thermostatSince = null
          litSince = null
        } else if (state.synced && client.status.value == ConnectionStatus.Connected) {
          val start = thermostatSince ?: now.also { thermostatSince = it }
          val watchedSince = when (state.burnerLit) {
            false -> null.also { litSince = null }
            true -> litSince ?: now.also { litSince = it }
            null -> start
          }
          if (watchedSince != null && now - maxOf(watchedSince, state.roomUpdatedAt ?: 0L) >= ROOM_STALE_MS) {
            client.setPower(false)
            notifyStaleShutoff()
            thermostatSince = null
            litSince = null
          }
        }
        // Keep the CPU awake while the timer matters, so Doze can't postpone the shutoff.
        holdWakeLock(state.isThermostat)
        delay(GUARD_INTERVAL_MS)
      }
    }
  }

  private fun holdWakeLock(hold: Boolean) {
    val lock = wakeLock ?: getSystemService(PowerManager::class.java)
      .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "hearthstone:thermostat-guard")
      .apply { setReferenceCounted(false) }
      .also { wakeLock = it }
    if (hold && !lock.isHeld) lock.acquire() else if (!hold && lock.isHeld) lock.release()
  }

  private fun notifyStaleShutoff() {
    val minutes = ROOM_STALE_MS / 60_000
    val open = PendingIntent.getActivity(
      this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
      PendingIntent.FLAG_IMMUTABLE,
    )
    val alert = NotificationCompat.Builder(this, ALERT_CHANNEL_ID)
      .setSmallIcon(R.drawable.ic_stat_flame)
      .setContentTitle("Fireplace turned off")
      .setContentText("It burned $minutes min with no new room reading from the remote.")
      .setStyle(
        NotificationCompat.BigTextStyle().bigText(
          "In thermostat mode it burned $minutes min with no new room reading from the remote, so the reading " +
            "may be stuck and the room overheating. Press any button on the remote to send a fresh reading.",
        ),
      )
      .setContentIntent(open)
      .setAutoCancel(true)
      .build()
    getSystemService(NotificationManager::class.java).notify(ALERT_NOTIFICATION_ID, alert)
  }

  private fun buildNotification(): Notification {
    val open = PendingIntent.getActivity(
      this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
      PendingIntent.FLAG_IMMUTABLE,
    )
    return NotificationCompat.Builder(this, CHANNEL_ID)
      .setSmallIcon(R.drawable.ic_stat_flame)
      .setContentTitle("Thermostat safety on")
      .setContentText("Turns the fireplace off if the remote stops reporting the room temperature.")
      .setContentIntent(open)
      .setSilent(true)
      .setCategory(NotificationCompat.CATEGORY_SERVICE)
      .build()
  }
  override fun onDestroy() {
    wakeLock?.takeIf { it.isHeld }?.release()
    client.stop()
    scope.cancel()
  }

  companion object {
    private const val CHANNEL_ID = "thermostat_guard"
    private const val OLD_CHANNEL_ID = "fireplace_active"
    private const val NOTIFICATION_ID = 1
    private const val ALERT_CHANNEL_ID = "fireplace_alerts"
    private const val ALERT_NOTIFICATION_ID = 2
    private const val GUARD_INTERVAL_MS = 30_000L
    private const val UNREACHABLE_MS = 5 * 60_000L

    /** Starts the thermostat guard if it isn't already running. Safe to call repeatedly. */
    fun ensureRunning(context: Context) {
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
      ) return
      // Starting from the background can be refused by the OS; the app/widget will retry next time.
      runCatching { ContextCompat.startForegroundService(context, Intent(context, FireplaceService::class.java)) }
    }

    private fun ensureChannel(context: Context) {
      val manager = context.getSystemService(NotificationManager::class.java)
      manager.deleteNotificationChannel(OLD_CHANNEL_ID)
      if (manager.getNotificationChannel(CHANNEL_ID) == null) {
        manager.createNotificationChannel(
          NotificationChannel(CHANNEL_ID, "Thermostat safety", NotificationManager.IMPORTANCE_LOW).apply {
            description = "Shown while thermostat mode is guarded against a stuck room reading"
          },
        )
      }
      if (manager.getNotificationChannel(ALERT_CHANNEL_ID) == null) {
        manager.createNotificationChannel(
          NotificationChannel(ALERT_CHANNEL_ID, "Fireplace alerts", NotificationManager.IMPORTANCE_DEFAULT).apply {
            description = "When the app turns the fireplace off for safety"
          },
        )
      }
    }
  }
}
