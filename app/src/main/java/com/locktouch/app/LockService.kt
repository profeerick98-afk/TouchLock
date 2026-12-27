package com.locktouch.app

import android.app.Notification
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
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.provider.Settings
import android.util.DisplayMetrics
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.Toast
import androidx.core.app.NotificationCompat
import kotlin.math.abs

class LockService : Service() {

    companion object {
        const val PREFS_NAME = "locktouch_prefs"
        const val KEY_ALPHA = "icon_alpha"
        const val KEY_SIZE_DP = "icon_size_dp"
        const val KEY_UNLOCK_TAPS = "unlock_taps"
        const val KEY_VIBRATE = "vibrate_enabled"
        const val KEY_POS_X = "pos_x"
        const val KEY_POS_Y = "pos_y"

        const val ACTION_START = "com.locktouch.app.ACTION_START"
        const val ACTION_UPDATE_STYLE = "com.locktouch.app.ACTION_UPDATE_STYLE"
        const val ACTION_TOGGLE_LOCK = "com.locktouch.app.ACTION_TOGGLE_LOCK"
        const val ACTION_STOP = "com.locktouch.app.ACTION_STOP"

        private const val CHANNEL_ID = "locktouch_channel"
        private const val NOTIFICATION_ID = 1001
        private const val FADE_DELAY_MS = 3000L
        private const val FADED_ALPHA = 0.08f

        @Volatile
        var isRunning: Boolean = false
            private set
    }

    private lateinit var windowManager: WindowManager
    private lateinit var activeWm: WindowManager
    private var useAccessibility = false

    private val screenOffReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            unlockScreen()
        }
    }
    private lateinit var prefs: SharedPreferences

    private var floatingButton: ImageButton? = null
    private var buttonParams: WindowManager.LayoutParams? = null
    private var blockerView: View? = null

    private var isScreenLocked = false
    private var tapCount = 0
    private var lastTapTime = 0L

    private val handler = Handler(Looper.getMainLooper())
    private val fadeRunnable = Runnable {
        if (isScreenLocked) floatingButton?.alpha = FADED_ALPHA
    }

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        createNotificationChannel()
        activeWm = windowManager
        registerReceiver(screenOffReceiver, IntentFilter(Intent.ACTION_SCREEN_OFF))
        LockAccessibilityService.onDisconnected = { unlockScreen() }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_TOGGLE_LOCK -> {
                if (isRunning) {
                    if (isScreenLocked) unlockScreen() else lockScreen()
                }
                return START_STICKY
            }
            ACTION_UPDATE_STYLE -> {
                applyVisualStyle()
                return START_STICKY
            }
        }

        if (!isRunning) {
            startInForeground()
            if (!Settings.canDrawOverlays(this)) {
                Toast.makeText(
                    this,
                    "Falta el permiso para mostrar sobre otras apps",
                    Toast.LENGTH_LONG
                ).show()
                stopSelf()
                return START_NOT_STICKY
            }
            isRunning = true
            showFloatingButton()
        } else {
            applyVisualStyle()
        }

        return START_STICKY
    }

    private fun startInForeground() {
        val notification = buildNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun updateNotification() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(NOTIFICATION_ID, buildNotification())
    }

    private fun buildNotification(): Notification {
        val openAppIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val toggleIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, LockService::class.java).apply { action = ACTION_TOGGLE_LOCK },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = PendingIntent.getService(
            this,
            2,
            Intent(this, LockService::class.java).apply { action = ACTION_STOP },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val statusText = if (isScreenLocked) {
            "Pantalla bloqueada (encendida)"
        } else {
            "Listo — toca el candado flotante"
        }
        val toggleLabel = if (isScreenLocked) "Desbloquear" else "Bloquear"

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(if (isScreenLocked) R.drawable.ic_lock else R.drawable.ic_unlock)
            .setContentTitle("LockTouch")
            .setContentText(statusText)
            .setOngoing(true)
            .setContentIntent(openAppIntent)
            .addAction(0, toggleLabel, toggleIntent)
            .addAction(0, "Cerrar", stopIntent)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "LockTouch activo",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Mantiene el candado flotante activo en pantalla."
            }
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.createNotificationChannel(channel)
        }
    }

    private fun overlayContext(): Context {
        val access = LockAccessibilityService.instance
        return if (useAccessibility && access != null) access else this
    }

    private fun overlayType(): Int {
        if (useAccessibility) {
            return WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
        }
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }
    }

    private fun dpToPx(dp: Int): Int {
        return TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            dp.toFloat(),
            resources.displayMetrics
        ).toInt()
    }

    private fun showFloatingButton() {
        if (floatingButton != null) return

        val sizePx = dpToPx(prefs.getInt(KEY_SIZE_DP, 56))
        val btn = ImageButton(overlayContext()).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            val pad = (sizePx * 0.22f).toInt()
            setPadding(pad, pad, pad, pad)
            contentDescription = "LockTouch"
        }

        val params = WindowManager.LayoutParams(
            sizePx,
            sizePx,
            overlayType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                fitInsetsTypes = 0
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            }
        }
        placeInsideScreen(params)

        setupTouchAndDrag(btn, params)

        floatingButton = btn
        buttonParams = params

        applyVisualStyle()
        activeWm.addView(btn, params)
    }

    private fun removeFloatingButton() {
        floatingButton?.let {
            try {
                activeWm.removeView(it)
            } catch (_: Exception) {
            }
        }
        floatingButton = null
        buttonParams = null
    }

    private fun setupTouchAndDrag(btn: ImageButton, params: WindowManager.LayoutParams) {
        val touchSlopPx = dpToPx(10)
        var initialX = 0
        var initialY = 0
        var initialTouchX = 0f
        var initialTouchY = 0f
        var isDragging = false

        btn.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = params.x
                    initialY = params.y
                    initialTouchX = event.rawX
                    initialTouchY = event.rawY
                    isDragging = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - initialTouchX).toInt()
                    val dy = (event.rawY - initialTouchY).toInt()
                    if (abs(dx) > touchSlopPx || abs(dy) > touchSlopPx) {
                        isDragging = true
                    }
                    if (isDragging && !isScreenLocked) {
                        val metrics = resources.displayMetrics
                        val maxX = (metrics.widthPixels - params.width).coerceAtLeast(0)
                        val maxY = (metrics.heightPixels - params.height).coerceAtLeast(0)
                        params.x = (initialX + dx).coerceIn(0, maxX)
                        params.y = (initialY + dy).coerceIn(0, maxY)
                        try {
                            activeWm.updateViewLayout(btn, params)
                        } catch (_: Exception) {
                        }
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!isDragging) {
                        handleButtonTap()
                    } else if (!isScreenLocked) {
                        prefs.edit()
                            .putInt(KEY_POS_X, params.x)
                            .putInt(KEY_POS_Y, params.y)
                            .apply()
                    }
                    true
                }
                else -> false
            }
        }
    }

    private fun handleButtonTap() {
        if (!isScreenLocked) {
            tapCount = 0
            lockScreen()
            return
        }

        val requiredTaps = prefs.getInt(KEY_UNLOCK_TAPS, 2).coerceIn(1, 3)
        val now = System.currentTimeMillis()
        if (now - lastTapTime > 700) {
            tapCount = 0
        }
        lastTapTime = now
        tapCount++

        if (tapCount >= requiredTaps) {
            tapCount = 0
            unlockScreen()
        } else {
            showThenFade()
        }
    }

    private fun buildBlockerParams(isAccessibility: Boolean): WindowManager.LayoutParams {
        val width = if (isAccessibility) {
            WindowManager.LayoutParams.MATCH_PARENT
        } else {
            val dm = getRealScreenSize()
            maxOf(dm.first, dm.second)
        }
        val height = if (isAccessibility) {
            WindowManager.LayoutParams.MATCH_PARENT
        } else {
            val dm = getRealScreenSize()
            maxOf(dm.first, dm.second)
        }

        // NO usar FLAG_NOT_FOCUSABLE en la capa de bloqueo: sin foco la ventana no puede
        // ocultar ni controlar la barra de navegación ni activar el modo inmersivo pegajoso.
        val flags = WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
            WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
            WindowManager.LayoutParams.FLAG_FULLSCREEN

        return WindowManager.LayoutParams(
            width,
            height,
            overlayType(),
            flags,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 0
            y = 0
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                fitInsetsTypes = 0
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            }
        }
    }

    private fun getRealScreenSize(): Pair<Int, Int> {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bounds = activeWm.maximumWindowMetrics.bounds
            bounds.width() to bounds.height()
        } else {
            val dm = DisplayMetrics()
            @Suppress("DEPRECATION")
            activeWm.defaultDisplay.getRealMetrics(dm)
            dm.widthPixels to dm.heightPixels
        }
    }

    private fun applyImmersiveAndGestureBlocking(view: View) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            view.windowInsetsController?.let { controller ->
                controller.systemBarsBehavior =
                    WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                controller.hide(WindowInsets.Type.systemBars())
            }
        } else {
            @Suppress("DEPRECATION")
            view.systemUiVisibility = (
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                    or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                    or View.SYSTEM_UI_FLAG_FULLSCREEN
                    or View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                    or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                    or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                )
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && view.width > 0 && view.height > 0) {
            val edgeWidth = dpToPx(48)
            val rects = listOf(
                Rect(0, 0, edgeWidth, view.height),
                Rect((view.width - edgeWidth).coerceAtLeast(0), 0, view.width, view.height)
            )
            view.systemGestureExclusionRects = rects
        }
    }

    private fun lockScreen() {
        if (isScreenLocked) return
        isScreenLocked = true

        removeFloatingButton()
        val access = LockAccessibilityService.instance
        useAccessibility = access != null
        activeWm = access?.getSystemService(Context.WINDOW_SERVICE) as WindowManager?
            ?: windowManager

        if (!useAccessibility) {
            Toast.makeText(
                this,
                "Aviso: Accesibilidad inactiva; la barra inferior puede no bloquearse",
                Toast.LENGTH_LONG
            ).show()
        }

        val view = View(overlayContext()).apply {
            setBackgroundColor(Color.argb(1, 0, 0, 0))
            isClickable = true
            isFocusable = true
            isFocusableInTouchMode = true
            setOnTouchListener { _, event ->
                if (event.action == MotionEvent.ACTION_DOWN) {
                    showThenFade()
                }
                true
            }
            // Bloquea el botón físico/sistema Atrás mientras la pantalla esté bloqueada
            setOnKeyListener { _, keyCode, _ ->
                if (keyCode == KeyEvent.KEYCODE_BACK || keyCode == KeyEvent.KEYCODE_APP_SWITCH) {
                    showThenFade()
                    true
                } else {
                    false
                }
            }
            addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ ->
                if (isScreenLocked) {
                    applyImmersiveAndGestureBlocking(v)
                }
            }
        }

        val blockerParams = buildBlockerParams(useAccessibility)

        blockerView = view
        try {
            activeWm.addView(view, blockerParams)
            view.post {
                view.requestFocus()
                applyImmersiveAndGestureBlocking(view)
            }
        } catch (_: Exception) {
            useAccessibility = false
            activeWm = windowManager
            val fallbackParams = buildBlockerParams(false)
            try {
                activeWm.addView(view, fallbackParams)
                view.post { applyImmersiveAndGestureBlocking(view) }
            } catch (_: Exception) {
                blockerView = null
                isScreenLocked = false
                showFloatingButton()
                Toast.makeText(this, "No se pudo activar la capa de bloqueo", Toast.LENGTH_SHORT).show()
                return
            }
        }

        showFloatingButton()
        handler.removeCallbacks(fadeRunnable)
        handler.postDelayed(fadeRunnable, FADE_DELAY_MS)
        vibrateFeedback(45)
        updateNotification()

        val taps = prefs.getInt(KEY_UNLOCK_TAPS, 2)
        val msg = if (taps == 1) {
            "Bloqueado · 1 toque en el candado para desbloquear"
        } else {
            "Bloqueado · $taps toques en el candado para desbloquear"
        }
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
    }

    private fun unlockScreen() {
        if (!isScreenLocked) return
        isScreenLocked = false

        handler.removeCallbacks(fadeRunnable)
        removeFloatingButton()
        blockerView?.let {
            try {
                activeWm.removeView(it)
            } catch (_: Exception) {
            }
        }
        blockerView = null
        useAccessibility = false
        activeWm = windowManager
        showFloatingButton()
        vibrateFeedback(25)
        updateNotification()
        Toast.makeText(this, "Pantalla desbloqueada", Toast.LENGTH_SHORT).show()
    }

    private fun showThenFade() {
        handler.removeCallbacks(fadeRunnable)
        floatingButton?.alpha = 0.90f
        handler.postDelayed(fadeRunnable, FADE_DELAY_MS)
    }

    private fun placeInsideScreen(params: WindowManager.LayoutParams) {
        val metrics = resources.displayMetrics
        val maxX = (metrics.widthPixels - params.width).coerceAtLeast(0)
        val maxY = (metrics.heightPixels - params.height).coerceAtLeast(0)
        params.x = prefs.getInt(KEY_POS_X, 24).coerceIn(0, maxX)
        params.y = prefs.getInt(KEY_POS_Y, 320).coerceIn(0, maxY)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        blockerView?.let { v ->
            v.post {
                if (isScreenLocked) {
                    applyImmersiveAndGestureBlocking(v)
                }
            }
        }
        val btn = floatingButton ?: return
        val params = buttonParams ?: return
        placeInsideScreen(params)
        try {
            activeWm.updateViewLayout(btn, params)
        } catch (_: Exception) {
        }
    }

    private fun applyVisualStyle() {
        val btn = floatingButton ?: return
        val params = buttonParams ?: return

        val sizeDp = prefs.getInt(KEY_SIZE_DP, 56).coerceIn(36, 110)
        val sizePx = dpToPx(sizeDp)
        val alphaPercent = prefs.getInt(KEY_ALPHA, 65).coerceIn(10, 100)

        val bgColor = if (isScreenLocked) {
            Color.argb(220, 211, 47, 47)
        } else {
            Color.argb(210, 30, 136, 229)
        }

        val bg = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(bgColor)
            setStroke(dpToPx(2), Color.argb(180, 255, 255, 255))
        }

        btn.background = bg
        btn.setImageResource(if (isScreenLocked) R.drawable.ic_lock else R.drawable.ic_unlock)
        val pad = (sizePx * 0.22f).toInt()
        btn.setPadding(pad, pad, pad, pad)
        btn.alpha = alphaPercent / 100f

        if (params.width != sizePx || params.height != sizePx) {
            params.width = sizePx
            params.height = sizePx
            placeInsideScreen(params)
            try {
                activeWm.updateViewLayout(btn, params)
            } catch (_: Exception) {
            }
        }
    }

    private fun vibrateFeedback(ms: Long) {
        if (!prefs.getBoolean(KEY_VIBRATE, true)) return
        try {
            val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val vm = getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager
                vm.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                vibrator.vibrate(VibrationEffect.createOneShot(ms, VibrationEffect.DEFAULT_AMPLITUDE))
            } else {
                @Suppress("DEPRECATION")
                vibrator.vibrate(ms)
            }
        } catch (_: Exception) {
        }
    }

    override fun onDestroy() {
        handler.removeCallbacks(fadeRunnable)
        isRunning = false
        isScreenLocked = false

        unregisterReceiver(screenOffReceiver)
        LockAccessibilityService.onDisconnected = null
        removeFloatingButton()
        blockerView?.let {
            try {
                activeWm.removeView(it)
            } catch (_: Exception) {
            }
        }
        blockerView = null

        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
