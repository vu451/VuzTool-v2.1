package com.example.tools

import android.app.ActivityManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class FloatingHudState(
  val running: Boolean = false,
  val opacity: Float = 0.88f,
)

/**
 * Draggable SYSTEM_ALERT_WINDOW Floating Performance HUD showing RAM, CPU, Battery °C/mA, and DNS VPN status.
 * Stage 3: Clamped within safe screen bounds (never hides off-screen or overlaps bottom navigation bar) with a clear Hide/Close button.
 */
class FloatingHudService : Service() {

  companion object {
    const val ACTION_START = "com.example.action.START_HUD"
    const val ACTION_STOP = "com.example.action.STOP_HUD"
    const val ACTION_OPACITY = "com.example.action.HUD_OPACITY"
    const val EXTRA_OPACITY = "opacity"
    private const val CHANNEL_ID = "vuz_floating_hud_channel"
    private const val NOTIF_ID = 4103

    private val _state = MutableStateFlow(FloatingHudState())
    val state: StateFlow<FloatingHudState> = _state.asStateFlow()

    fun startOrUpdate(context: Context, opacity: Float = _state.value.opacity) {
      val intent = Intent(context, FloatingHudService::class.java).apply {
        action = ACTION_START
        putExtra(EXTRA_OPACITY, opacity.coerceIn(0.25f, 1.0f))
      }
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        context.startForegroundService(intent)
      } else {
        context.startService(intent)
      }
    }

    fun stop(context: Context) {
      context.startService(Intent(context, FloatingHudService::class.java).setAction(ACTION_STOP))
    }
  }

  private var wm: WindowManager? = null
  private var overlayView: View? = null
  private var telemetryLabel: TextView? = null
  private val handler = Handler(Looper.getMainLooper())
  private val refreshRunnable = object : Runnable {
    override fun run() {
      updateTelemetryText()
      handler.postDelayed(this, 1500L)
    }
  }

  override fun onBind(intent: Intent?): IBinder? = null

  override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
    if (intent?.action == ACTION_STOP) {
      removeOverlay()
      stopSelf()
      return START_NOT_STICKY
    }
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.canDrawOverlays(this)) {
      stopSelf()
      return START_NOT_STICKY
    }
    val opacity = intent?.getFloatExtra(EXTRA_OPACITY, _state.value.opacity)?.coerceIn(0.25f, 1.0f) ?: 0.88f
    startForeground(NOTIF_ID, createNotification())
    if (overlayView == null) {
      attachOverlay(opacity)
      handler.post(refreshRunnable)
    } else {
      overlayView?.alpha = opacity
    }
    _state.value = FloatingHudState(running = true, opacity = opacity)
    return START_STICKY
  }

  private fun createNotification(): Notification {
    val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && nm.getNotificationChannel(CHANNEL_ID) == null) {
      nm.createNotificationChannel(
        NotificationChannel(CHANNEL_ID, "Vuz Floating HUD", NotificationManager.IMPORTANCE_LOW)
      )
    }
    return NotificationCompat.Builder(this, CHANNEL_ID)
      .setSmallIcon(android.R.drawable.ic_menu_info_details)
      .setContentTitle("Vz Tool Performance HUD")
      .setContentText("Monitoring RAM / Battery / DNS")
      .setOngoing(true)
      .build()
  }

  private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

  private fun screenBoundsPx(windowMgr: WindowManager): Pair<Int, Int> {
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
      val b = windowMgr.currentWindowMetrics.bounds
      b.width() to b.height()
    } else {
      val dm = resources.displayMetrics
      dm.widthPixels to dm.heightPixels
    }
  }

  private fun attachOverlay(opacity: Float) {
    val windowMgr = getSystemService(Context.WINDOW_SERVICE) as WindowManager
    wm = windowMgr
    val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
      WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
    } else {
      @Suppress("DEPRECATION")
      WindowManager.LayoutParams.TYPE_PHONE
    }

    val (screenW, screenH) = screenBoundsPx(windowMgr)
    val marginSide = dp(12)
    val safeTopY = dp(88)
    val maxBubbleW = dp(172)
    val safeBottomMargin = dp(136)

    val params = WindowManager.LayoutParams(
      WindowManager.LayoutParams.WRAP_CONTENT,
      WindowManager.LayoutParams.WRAP_CONTENT,
      type,
      WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
      PixelFormat.TRANSLUCENT,
    ).apply {
      gravity = Gravity.TOP or Gravity.START
      x = (screenW - maxBubbleW - marginSide).coerceAtLeast(marginSide)
      y = safeTopY
    }

    val container = LinearLayout(this).apply {
      orientation = LinearLayout.VERTICAL
      setPadding(dp(12), dp(8), dp(12), dp(8))
      alpha = opacity
      background = GradientDrawable().apply {
        setColor(Color.parseColor("#EB0F1115"))
        cornerRadius = dp(16).toFloat()
        setStroke(dp(1), Color.parseColor("#4FD8EB"))
      }
    }

    val titleRow = LinearLayout(this).apply {
      orientation = LinearLayout.HORIZONTAL
      gravity = Gravity.CENTER_VERTICAL
    }
    val header = TextView(this).apply {
      text = "VUZ HUD"
      textSize = 11f
      typeface = Typeface.MONOSPACE
      setTextColor(Color.parseColor("#4FD8EB"))
    }
    val closeBtn = TextView(this).apply {
      text = "✕ Ẩn"
      textSize = 11f
      typeface = Typeface.MONOSPACE
      setTextColor(Color.parseColor("#FB7185"))
      contentDescription = "Đóng cửa sổ nổi HUD"
      setPadding(dp(12), dp(4), dp(4), dp(4))
      minWidth = dp(48)
      minHeight = dp(32)
      gravity = Gravity.END or Gravity.CENTER_VERTICAL
      setOnClickListener {
        removeOverlay()
        stopSelf()
      }
    }
    titleRow.addView(header)
    titleRow.addView(closeBtn)

    val info = TextView(this).apply {
      textSize = 11f
      typeface = Typeface.MONOSPACE
      setTextColor(Color.parseColor("#F2F4F8"))
      text = "Loading..."
      maxWidth = dp(156)
    }
    telemetryLabel = info
    container.addView(titleRow)
    container.addView(info)

    var initX = 0
    var initY = 0
    var touchX = 0f
    var touchY = 0f
    container.setOnTouchListener { _, event ->
      when (event.action) {
        MotionEvent.ACTION_DOWN -> {
          initX = params.x
          initY = params.y
          touchX = event.rawX
          touchY = event.rawY
          true
        }
        MotionEvent.ACTION_MOVE -> {
          val w = container.width.takeIf { it > 0 } ?: maxBubbleW
          val h = container.height.takeIf { it > 0 } ?: dp(90)
          val maxX = (screenW - w - marginSide).coerceAtLeast(marginSide)
          val maxY = (screenH - h - safeBottomMargin).coerceAtLeast(safeTopY)
          params.x = (initX + (event.rawX - touchX).toInt()).coerceIn(marginSide, maxX)
          params.y = (initY + (event.rawY - touchY).toInt()).coerceIn(safeTopY / 2, maxY)
          runCatching { windowMgr.updateViewLayout(container, params) }
          true
        }
        else -> false
      }
    }

    overlayView = container
    windowMgr.addView(container, params)
    updateTelemetryText()
  }

  private fun updateTelemetryText() {
    val am = getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
    val mi = ActivityManager.MemoryInfo()
    am.getMemoryInfo(mi)
    val mb = 1024L * 1024L
    val ramAvail = mi.availMem / mb
    val ramTotal = (mi.totalMem / mb).coerceAtLeast(1L)
    val ramPct = ((ramTotal - ramAvail) * 100) / ramTotal

    val batIntent = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
    val tempC = (batIntent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0) / 10.0
    val bm = getSystemService(Context.BATTERY_SERVICE) as BatteryManager
    val currentMa = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW) / 1000
    val dns = VuzDnsVpnService.state.value
    val dnsLine = if (dns.running) "DNS: ${dns.upstreamDns} (${dns.queriesForwarded})" else "DNS: OFF"

    telemetryLabel?.text = buildString {
      append("RAM: $ramPct% (${ramAvail}MB free)\n")
      append("BAT: ${"%.1f".format(tempC)}°C | ${currentMa}mA\n")
      append(dnsLine)
    }
  }

  private fun removeOverlay() {
    handler.removeCallbacks(refreshRunnable)
    overlayView?.let { v -> runCatching { wm?.removeView(v) } }
    overlayView = null
    telemetryLabel = null
    _state.value = _state.value.copy(running = false)
    runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
  }

  override fun onDestroy() {
    removeOverlay()
    super.onDestroy()
  }
}
