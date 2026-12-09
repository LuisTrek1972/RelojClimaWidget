package com.luistrek.relojclima

import android.Manifest
import android.app.Activity
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Bundle
import android.widget.*
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat

class MainActivity : AppCompatActivity() {

    private var appWidgetId = AppWidgetManager.INVALID_APPWIDGET_ID
    private lateinit var previewImage: ImageView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        appWidgetId = intent?.extras?.getInt(
            AppWidgetManager.EXTRA_APPWIDGET_ID,
            AppWidgetManager.INVALID_APPWIDGET_ID
        ) ?: AppWidgetManager.INVALID_APPWIDGET_ID

        val hasFine = ContextCompat.checkSelfPermission(
            this, Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        val hasCoarse = ContextCompat.checkSelfPermission(
            this, Manifest.permission.ACCESS_COARSE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED

        if (!hasFine && !hasCoarse) {
            ActivityCompat.requestPermissions(
                this,
                arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION),
                101
            )
        } else {
            ClockWeatherWidget.fetchWeatherAndUpdate(this)
        }

        val prefs = getSharedPreferences("RelojClimaPrefs", Context.MODE_PRIVATE)

        val scroll = ScrollView(this)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(40, 40, 40, 40)
        }
        scroll.addView(root)

        val previewFrame = FrameLayout(this).apply {
            setBackgroundColor(Color.parseColor("#2B3A4A"))
            setPadding(24, 24, 24, 24)
        }
        previewImage = ImageView(this).apply {
            layoutParams = FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, 340)
            scaleType = ImageView.ScaleType.FIT_XY
        }
        previewFrame.addView(previewImage)
        root.addView(previewFrame)

        // 1. Control de altura de los números de la hora (50% a 95% del alto)
        val heightLabel = TextView(this).apply {
            text = "Altura de la hora dentro del borde: ${prefs.getInt("heightRatio", 82)}%"
            setPadding(0, 32, 0, 8)
        }
        val heightSeek = SeekBar(this).apply {
            max = 45
            progress = prefs.getInt("heightRatio", 82) - 50
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                    val valPct = p + 50
                    heightLabel.text = "Altura de la hora dentro del borde: $valPct%"
                    prefs.edit().putInt("heightRatio", valPct).apply()
                    refreshPreview()
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        }
        root.addView(heightLabel)
        root.addView(heightSeek)

        // 2. Control de margen lateral
        val marginLabel = TextView(this).apply {
            text = "Margen lateral: ${prefs.getInt("sideMargin", 16)} dp"
            setPadding(0, 24, 0, 8)
        }
        val marginSeek = SeekBar(this).apply {
            max = 32
            progress = (prefs.getInt("sideMargin", 16) - 4).coerceIn(0, 32)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                    val dp = p + 4
                    marginLabel.text = "Margen lateral: $dp dp"
                    prefs.edit().putInt("sideMargin", dp).apply()
                    refreshPreview()
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        }
        root.addView(marginLabel)
        root.addView(marginSeek)

        // 3. Control de opacidad del fondo (0% = totalmente transparente)
        val currentBg = prefs.getInt("bgColor", Color.parseColor("#661E242B"))
        val alphaLabel = TextView(this).apply {
            val pct = (Color.alpha(currentBg) * 100) / 255
            text = "Opacidad del fondo (0% = transparente): $pct%"
            setPadding(0, 24, 0, 8)
        }
        val alphaSeek = SeekBar(this).apply {
            max = 255
            progress = Color.alpha(currentBg)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                    val old = prefs.getInt("bgColor", Color.parseColor("#661E242B"))
                    val updated = Color.argb(p, Color.red(old), Color.green(old), Color.blue(old))
                    prefs.edit().putInt("bgColor", updated).apply()
                    alphaLabel.text = "Opacidad del fondo (0% = transparente): ${(p * 100) / 255}%"
                    refreshPreview()
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        }
        root.addView(alphaLabel)
        root.addView(alphaSeek)

        // 4. Selectores de color
        root.addView(createColorButton("Color base del fondo", "bgColor", true))
        root.addView(createColorButton("Color del borde y línea central", "borderColor", false))
        root.addView(createColorButton("Color de los números de la hora", "timeColor", false))
        root.addView(createColorButton("Color de fecha, tiempo y temperatura", "weatherColor", false))

        // 5. Botón Guardar y Aplicar
        val saveBtn = Button(this).apply {
            text = "Aplicar y actualizar widget"
            setPadding(0, 32, 0, 32)
            setOnClickListener {
                val manager = AppWidgetManager.getInstance(this@MainActivity)
                val ids = manager.getAppWidgetIds(ComponentName(this@MainActivity, ClockWeatherWidget::class.java))
                for (id in ids) {
                    ClockWeatherWidget.updateWidget(this@MainActivity, manager, id)
                }
                ClockWeatherWidget.fetchWeatherAndUpdate(this@MainActivity)

                if (appWidgetId != AppWidgetManager.INVALID_APPWIDGET_ID) {
                    val resultValue = Intent().apply {
                        putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
                    }
                    setResult(Activity.RESULT_OK, resultValue)
                }
                Toast.makeText(this@MainActivity, "Widget actualizado", Toast.LENGTH_SHORT).show()
                finish()
            }
        }
        val params = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = 36 }
        root.addView(saveBtn, params)

        setContentView(scroll)
        refreshPreview()
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 101 && grantResults.any { it == PackageManager.PERMISSION_GRANTED }) {
            ClockWeatherWidget.fetchWeatherAndUpdate(this)
            refreshPreview()
        }
    }

    private fun refreshPreview() {
        previewImage.setImageBitmap(ClockWeatherWidget.renderWidgetBitmap(this, 900, 340))
    }

    private fun createColorButton(label: String, prefKey: String, keepAlpha: Boolean): Button {
        val prefs = getSharedPreferences("RelojClimaPrefs", Context.MODE_PRIVATE)
        val palette = listOf(
            "Blanco" to "#FFFFFF",
            "Negro" to "#000000",
            "Gris oscuro" to "#1E242B",
            "Azul marino" to "#0D1B2A",
            "Cian" to "#00E5FF",
            "Verde menta" to "#00E676",
            "Amarillo" to "#FFD600",
            "Naranja" to "#FF6D00",
            "Rojo coral" to "#FF5252"
        )
        return Button(this).apply {
            text = label
            setOnClickListener {
                val names = palette.map { it.first }.toTypedArray()
                AlertDialog.Builder(this@MainActivity)
                    .setTitle(label)
                    .setItems(names) { _, which ->
                        val chosen = Color.parseColor(palette[which].second)
                        val finalColor = if (keepAlpha) {
                            val currentAlpha = Color.alpha(prefs.getInt(prefKey, Color.parseColor("#661E242B")))
                            Color.argb(currentAlpha, Color.red(chosen), Color.green(chosen), Color.blue(chosen))
                        } else {
                            chosen
                        }
                        prefs.edit().putInt(prefKey, finalColor).apply()
                        refreshPreview()
                    }
                    .show()
            }
        }
    }
}
