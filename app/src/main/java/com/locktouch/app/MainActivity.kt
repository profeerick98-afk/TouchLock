package com.locktouch.app

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.SwitchCompat
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat

class MainActivity : AppCompatActivity() {

    private lateinit var prefs: SharedPreferences
    private lateinit var toggleButton: Button
    private lateinit var statusText: TextView
    private lateinit var alphaValueText: TextView
    private lateinit var sizeValueText: TextView
    private lateinit var overlayPermButton: Button
    private lateinit var accessButton: Button

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = getSharedPreferences(LockService.PREFS_NAME, Context.MODE_PRIVATE)
        setContentView(buildUi())
        requestNotificationPermissionIfNeeded()
    }

    override fun onResume() {
        super.onResume()
        refreshStatus()
    }

    private fun dp(value: Int): Int {
        return TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            value.toFloat(),
            resources.displayMetrics
        ).toInt()
    }

    private fun cardBackground(): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(16).toFloat()
            setColor(Color.WHITE)
            setStroke(dp(1), Color.parseColor("#E3E8EF"))
        }
    }

    private fun buildUi(): ScrollView {
        val scroll = ScrollView(this).apply {
            setBackgroundColor(Color.parseColor("#F4F7FB"))
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(28), dp(20), dp(36))
        }

        // Encabezado
        val title = TextView(this).apply {
            text = "LockTouch"
            textSize = 28f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#1565C0"))
        }
        val subtitle = TextView(this).apply {
            text = "Candado flotante transparente para ver videos sin toques accidentales."
            textSize = 14f
            setTextColor(Color.parseColor("#546E7A"))
            setPadding(0, dp(4), 0, dp(20))
        }
        root.addView(title)
        root.addView(subtitle)

        // Tarjeta de estado y activación
        val mainCard = makeCard().apply {
            statusText = TextView(this@MainActivity).apply {
                textSize = 15f
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.parseColor("#263238"))
                setPadding(0, 0, 0, dp(12))
            }
            addView(statusText)

            toggleButton = Button(this@MainActivity).apply {
                textSize = 16f
                setTextColor(Color.WHITE)
                setAllCaps(false)
                setPadding(dp(16), dp(14), dp(16), dp(14))
                setOnClickListener { onToggleServiceClick() }
            }
            addView(toggleButton, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ))

            overlayPermButton = Button(this@MainActivity).apply {
                text = "Conceder permiso: Mostrar sobre otras apps"
                setAllCaps(false)
                setTextColor(Color.parseColor("#1565C0"))
                setBackgroundColor(Color.TRANSPARENT)
                setOnClickListener { openOverlayPermission() }
            }
            addView(overlayPermButton)

            accessButton = Button(this@MainActivity).apply {
                text = "Activar bloqueo de botones (Accesibilidad)"
                setAllCaps(false)
                setTextColor(Color.parseColor("#1565C0"))
                setBackgroundColor(Color.TRANSPARENT)
                setOnClickListener {
                    startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                }
            }
            addView(accessButton)
        }
        root.addView(mainCard)

        // Tarjeta de apariencia del candado
        val styleCard = makeCard().apply {
            addView(sectionTitle("Apariencia del candado"))

            val currentAlpha = prefs.getInt(LockService.KEY_ALPHA, 65)
            alphaValueText = TextView(this@MainActivity).apply {
                text = "Opacidad (visibilidad): $currentAlpha%"
                textSize = 14f
                setTextColor(Color.parseColor("#37474F"))
                setPadding(0, dp(8), 0, dp(4))
            }
            addView(alphaValueText)

            val alphaSeek = SeekBar(this@MainActivity).apply {
                max = 90 // 10% a 100%
                progress = (currentAlpha - 10).coerceIn(0, 90)
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                        val value = p + 10
                        alphaValueText.text = "Opacidad (visibilidad): $value%"
                        prefs.edit().putInt(LockService.KEY_ALPHA, value).apply()
                        notifyStyleUpdate()
                    }
                    override fun onStartTrackingTouch(sb: SeekBar?) {}
                    override fun onStopTrackingTouch(sb: SeekBar?) {}
                })
            }
            addView(alphaSeek)

            val currentSize = prefs.getInt(LockService.KEY_SIZE_DP, 56)
            sizeValueText = TextView(this@MainActivity).apply {
                text = "Tamaño del icono: ${currentSize} dp"
                textSize = 14f
                setTextColor(Color.parseColor("#37474F"))
                setPadding(0, dp(16), 0, dp(4))
            }
            addView(sizeValueText)

            val sizeSeek = SeekBar(this@MainActivity).apply {
                max = 74 // 36dp a 110dp
                progress = (currentSize - 36).coerceIn(0, 74)
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                        val value = p + 36
                        sizeValueText.text = "Tamaño del icono: $value dp"
                        prefs.edit().putInt(LockService.KEY_SIZE_DP, value).apply()
                        notifyStyleUpdate()
                    }
                    override fun onStartTrackingTouch(sb: SeekBar?) {}
                    override fun onStopTrackingTouch(sb: SeekBar?) {}
                })
            }
            addView(sizeSeek)
        }
        root.addView(styleCard)

        // Tarjeta de desbloqueo y extras
        val unlockCard = makeCard().apply {
            addView(sectionTitle("Método de desbloqueo"))

            val radioGroup = RadioGroup(this@MainActivity).apply {
                orientation = RadioGroup.VERTICAL
                setPadding(0, dp(4), 0, dp(8))
            }

            val savedTaps = prefs.getInt(LockService.KEY_UNLOCK_TAPS, 2)
            val options = listOf(
                1 to "1 toque en el candado",
                2 to "Doble toque en el candado (recomendado)",
                3 to "Triple toque en el candado"
            )

            options.forEach { (taps, label) ->
                val rb = RadioButton(this@MainActivity).apply {
                    id = 1000 + taps
                    text = label
                    textSize = 14f
                    isChecked = savedTaps == taps
                    setPadding(dp(4), dp(6), dp(4), dp(6))
                }
                radioGroup.addView(rb)
            }

            radioGroup.setOnCheckedChangeListener { _, checkedId ->
                val taps = checkedId - 1000
                prefs.edit().putInt(LockService.KEY_UNLOCK_TAPS, taps).apply()
            }
            addView(radioGroup)

            val vibrateSwitch = SwitchCompat(this@MainActivity).apply {
                text = "Vibrar al bloquear / desbloquear"
                textSize = 14f
                isChecked = prefs.getBoolean(LockService.KEY_VIBRATE, true)
                setPadding(0, dp(8), 0, dp(4))
                setOnCheckedChangeListener { _, isChecked ->
                    prefs.edit().putBoolean(LockService.KEY_VIBRATE, isChecked).apply()
                }
            }
            addView(vibrateSwitch)
        }
        root.addView(unlockCard)

        // Nota útil para Honor MagicOS
        val tip = TextView(this).apply {
            text = "Consejo para Honor Magic6 Lite:\nSi el sistema cierra el candado en segundo plano, ve a Ajustes → Batería → Inicio de aplicaciones → LockTouch y selecciona Gestionar manualmente (activa las 3 opciones)."
            textSize = 12.5f
            setTextColor(Color.parseColor("#607D8B"))
            gravity = Gravity.START
            setPadding(dp(4), dp(4), dp(4), 0)
        }
        root.addView(tip)

        scroll.addView(root)
        return scroll
    }

    private fun makeCard(): LinearLayout {
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = cardBackground()
            setPadding(dp(18), dp(16), dp(18), dp(16))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(16)
            }
        }
    }

    private fun sectionTitle(text: String): TextView {
        return TextView(this).apply {
            this.text = text
            textSize = 16f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#1565C0"))
            setPadding(0, 0, 0, dp(4))
        }
    }

    private fun hasOverlayPermission(): Boolean {
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.canDrawOverlays(this)
    }

    private fun openOverlayPermission() {
        val intent = Intent(
            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
            Uri.parse("package:$packageName")
        )
        startActivity(intent)
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(
                    this,
                    Manifest.permission.POST_NOTIFICATIONS
                ) != PackageManager.PERMISSION_GRANTED
            ) {
                ActivityCompat.requestPermissions(
                    this,
                    arrayOf(Manifest.permission.POST_NOTIFICATIONS),
                    101
                )
            }
        }
    }

    private fun onToggleServiceClick() {
        if (!hasOverlayPermission()) {
            Toast.makeText(
                this,
                "Primero concede el permiso para mostrar sobre otras apps.",
                Toast.LENGTH_LONG
            ).show()
            openOverlayPermission()
            return
        }

        if (LockService.isRunning) {
            startService(Intent(this, LockService::class.java).apply {
                action = LockService.ACTION_STOP
            })
            toggleButton.postDelayed({ refreshStatus() }, 200)
        } else {
            val intent = Intent(this, LockService::class.java).apply {
                action = LockService.ACTION_START
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                startForegroundService(intent)
            } else {
                startService(intent)
            }
            toggleButton.postDelayed({ refreshStatus() }, 250)
        }
    }

    private fun notifyStyleUpdate() {
        if (LockService.isRunning) {
            startService(Intent(this, LockService::class.java).apply {
                action = LockService.ACTION_UPDATE_STYLE
            })
        }
    }

    private fun refreshStatus() {
        val hasPerm = hasOverlayPermission()
        overlayPermButton.visibility = if (hasPerm) TextView.GONE else TextView.VISIBLE
        accessButton.visibility =
            if (LockAccessibilityService.instance != null) TextView.GONE else TextView.VISIBLE

        if (LockService.isRunning) {
            statusText.text = "Estado: Candado flotante activo"
            toggleButton.text = "Detener candado flotante"
            toggleButton.background = GradientDrawable().apply {
                cornerRadius = dp(12).toFloat()
                setColor(Color.parseColor("#D32F2F"))
            }
        } else {
            statusText.text = if (hasPerm) {
                "Estado: Listo para activar"
            } else {
                "Estado: Falta permiso de superposición"
            }
            toggleButton.text = "Activar candado flotante"
            toggleButton.background = GradientDrawable().apply {
                cornerRadius = dp(12).toFloat()
                setColor(Color.parseColor("#1E88E5"))
            }
        }
    }
}
