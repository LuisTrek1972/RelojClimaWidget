package com.luistrek.relojclima

import android.Manifest
import android.app.AlarmManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.*
import android.location.Geocoder
import android.location.Location
import android.location.LocationManager
import android.os.Bundle
import android.widget.RemoteViews
import androidx.core.content.ContextCompat
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.gms.tasks.CancellationTokenSource
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.*
import kotlin.concurrent.thread
import kotlin.math.roundToInt

class ClockWeatherWidget : AppWidgetProvider() {

    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        scheduleNextMinuteUpdate(context)
        for (appWidgetId in appWidgetIds) {
            updateWidget(context, appWidgetManager, appWidgetId)
        }
        fetchWeatherAndUpdate(context)
    }

    override fun onAppWidgetOptionsChanged(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetId: Int,
        newOptions: Bundle
    ) {
        super.onAppWidgetOptionsChanged(context, appWidgetManager, appWidgetId, newOptions)
        updateWidget(context, appWidgetManager, appWidgetId)
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        when (intent.action) {
            Intent.ACTION_TIME_TICK,
            Intent.ACTION_TIME_CHANGED,
            Intent.ACTION_TIMEZONE_CHANGED,
            "com.luistrek.relojclima.ACTION_REFRESH" -> {
                scheduleNextMinuteUpdate(context)
                val manager = AppWidgetManager.getInstance(context)
                val ids = manager.getAppWidgetIds(ComponentName(context, ClockWeatherWidget::class.java))
                for (id in ids) {
                    updateWidget(context, manager, id)
                }
                if (intent.action == "com.luistrek.relojclima.ACTION_REFRESH") {
                    fetchWeatherAndUpdate(context)
                }
            }
        }
    }

    companion object {
        private const val PREFS_NAME = "RelojClimaPrefs"

        fun scheduleNextMinuteUpdate(context: Context) {
            val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            val intent = Intent(context, ClockWeatherWidget::class.java).apply {
                action = "com.luistrek.relojclima.ACTION_REFRESH"
            }
            val pendingIntent = PendingIntent.getBroadcast(
                context, 0, intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val cal = Calendar.getInstance().apply {
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
                add(Calendar.MINUTE, 1)
            }
            try {
                alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC, cal.timeInMillis, pendingIntent)
            } catch (_: SecurityException) {
                alarmManager.set(AlarmManager.RTC, cal.timeInMillis, pendingIntent)
            }
        }

        fun updateWidget(context: Context, manager: AppWidgetManager, appWidgetId: Int) {
            val options = manager.getAppWidgetOptions(appWidgetId)
            val density = context.resources.displayMetrics.density
            val minW = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 320)
            val maxH = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, 130)

            val widthPx = (minW * density).toInt().coerceAtLeast(400)
            val heightPx = (maxH * density).toInt().coerceAtLeast(160)

            val bitmap = renderWidgetBitmap(context, widthPx, heightPx)
            val views = RemoteViews(context.packageName, R.layout.widget_clock_weather)
            views.setImageViewBitmap(R.id.widget_canvas, bitmap)

            val configIntent = Intent(context, MainActivity::class.java).apply {
                putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
            }
            val pendingIntent = PendingIntent.getActivity(
                context, appWidgetId, configIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(R.id.widget_root, pendingIntent)
            manager.updateAppWidget(appWidgetId, views)
        }

        fun renderWidgetBitmap(context: Context, w: Int, h: Int): Bitmap {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val bgColor = prefs.getInt("bgColor", Color.parseColor("#661E242B"))
            val borderColor = prefs.getInt("borderColor", Color.WHITE)
            val timeColor = prefs.getInt("timeColor", Color.WHITE)
            val weatherColor = prefs.getInt("weatherColor", Color.WHITE)
            val heightRatio = prefs.getInt("heightRatio", 82) / 100f
            val sideMarginDp = prefs.getInt("sideMargin", 16).toFloat()

            val tempText = prefs.getString("lastTemp", "--°") ?: "--°"
            val cityText = prefs.getString("lastCity", "Ubicación") ?: "Ubicación"
            val weatherCode = prefs.getInt("lastWeatherCode", 0)

            val density = context.resources.displayMetrics.density
            val padSide = sideMarginDp * density
            val strokeW = 2f * density
            val cornerR = 20f * density

            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG)

            // 1. Fondo y Borde redondeado
            val rect = RectF(strokeW, strokeW, w - strokeW, h - strokeW)
            paint.style = Paint.Style.FILL
            paint.color = bgColor
            canvas.drawRoundRect(rect, cornerR, cornerR, paint)

            paint.style = Paint.Style.STROKE
            paint.strokeWidth = strokeW
            paint.color = borderColor
            canvas.drawRoundRect(rect, cornerR, cornerR, paint)

            // 2. Línea divisoria vertical (no llega a los bordes superior/inferior)
            val dividerX = w * 0.54f
            val dividerMarginY = h * 0.18f
            paint.strokeWidth = 2f * density
            canvas.drawLine(dividerX, dividerMarginY, dividerX, h - dividerMarginY, paint)

            // 3. Hora a la izquierda (escalada en altura hasta el porcentaje elegido)
            val now = Date()
            val timeStr = SimpleDateFormat("HH:mm", Locale.getDefault()).format(now)
            val availLeftW = (dividerX - padSide * 1.8f).coerceAtLeast(60f)
            val targetTimeH = (h - strokeW * 2) * heightRatio

            val timePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = timeColor
                typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD)
                textSize = 100f
            }
            val bounds = Rect()
            timePaint.getTextBounds(timeStr, 0, timeStr.length, bounds)

            val scaleY = targetTimeH / bounds.height().coerceAtLeast(1)
            timePaint.textSize = 100f * scaleY
            timePaint.getTextBounds(timeStr, 0, timeStr.length, bounds)
            val scaleX = (availLeftW / bounds.width().coerceAtLeast(1)).coerceAtMost(1.0f)
            timePaint.textScaleX = scaleX
            timePaint.getTextBounds(timeStr, 0, timeStr.length, bounds)

            val timeX = padSide - bounds.left
            val timeY = (h / 2f) + (bounds.height() / 2f) - bounds.bottom
            canvas.drawText(timeStr, timeX, timeY, timePaint)

            // 4. Bloque derecho justificado a la derecha (Fecha + Icono + Temperatura + Ciudad)
            val rightEdge = w - padSide

            val rawDate = SimpleDateFormat("EEEE d", Locale("es", "ES")).format(now)
            val dateStr = rawDate.replaceFirstChar { it.uppercase() }
            val datePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = weatherColor
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                textAlign = Paint.Align.RIGHT
                textSize = (h * 0.15f).coerceIn(13f * density, 22f * density)
            }
            canvas.drawText(dateStr, rightEdge, h * 0.28f, datePaint)

            val tempPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = weatherColor
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                textAlign = Paint.Align.RIGHT
                textSize = (h * 0.28f).coerceIn(20f * density, 38f * density)
            }
            val tempY = h * 0.62f
            canvas.drawText(tempText, rightEdge, tempY, tempPaint)

            val cityPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = weatherColor
                alpha = 210
                textAlign = Paint.Align.RIGHT
                textSize = (h * 0.12f).coerceIn(11f * density, 16f * density)
            }
            canvas.drawText(cityText, rightEdge, h * 0.80f, cityPaint)

            val tempWidth = tempPaint.measureText(tempText)
            val iconRadius = (h * 0.14f).coerceIn(12f * density, 24f * density)
            val iconCenterX = (rightEdge - tempWidth - iconRadius * 1.5f)
                .coerceAtLeast(dividerX + padSide * 0.6f + iconRadius)
            val iconCenterY = tempY - (tempPaint.textSize * 0.35f)
            drawWeatherIcon(canvas, weatherCode, iconCenterX, iconCenterY, iconRadius, weatherColor)

            return bmp
        }

        private fun drawWeatherIcon(
            canvas: Canvas, code: Int, cx: Float, cy: Float, r: Float, tintColor: Int
        ) {
            val p = Paint(Paint.ANTI_ALIAS_FLAG)
            when {
                code == 0 -> {
                    p.style = Paint.Style.FILL
                    p.color = Color.parseColor("#FFC107")
                    canvas.drawCircle(cx, cy, r * 0.85f, p)
                }
                code in 1..2 -> {
                    p.style = Paint.Style.FILL
                    p.color = Color.parseColor("#FFC107")
                    canvas.drawCircle(cx + r * 0.35f, cy - r * 0.3f, r * 0.55f, p)
                    drawCloud(canvas, cx - r * 0.1f, cy + r * 0.15f, r * 0.85f, tintColor)
                }
                code in 3..48 -> {
                    drawCloud(canvas, cx, cy, r * 0.95f, tintColor)
                }
                code in 51..86 -> {
                    drawCloud(canvas, cx, cy - r * 0.15f, r * 0.85f, tintColor)
                    p.color = Color.parseColor("#4FC3F7")
                    p.strokeWidth = r * 0.14f
                    p.strokeCap = Paint.Cap.ROUND
                    canvas.drawLine(cx - r * 0.35f, cy + r * 0.45f, cx - r * 0.5f, cy + r * 0.85f, p)
                    canvas.drawLine(cx, cy + r * 0.45f, cx - r * 0.15f, cy + r * 0.85f, p)
                    canvas.drawLine(cx + r * 0.35f, cy + r * 0.45f, cx + r * 0.2f, cy + r * 0.85f, p)
                }
                code >= 95 -> {
                    drawCloud(canvas, cx, cy - r * 0.15f, r * 0.85f, tintColor)
                    p.style = Paint.Style.FILL
                    p.color = Color.parseColor("#FFEB3B")
                    val path = Path().apply {
                        moveTo(cx + r * 0.05f, cy + r * 0.2f)
                        lineTo(cx - r * 0.25f, cy + r * 0.6f)
                        lineTo(cx + r * 0.02f, cy + r * 0.6f)
                        lineTo(cx - r * 0.15f, cy + r * 1.0f)
                        lineTo(cx + r * 0.3f, cy + r * 0.5f)
                        lineTo(cx + r * 0.02f, cy + r * 0.5f)
                        close()
                    }
                    canvas.drawPath(path, p)
                }
            }
        }

        private fun drawCloud(canvas: Canvas, cx: Float, cy: Float, r: Float, color: Int) {
            val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.FILL
                this.color = color
            }
            canvas.drawCircle(cx - r * 0.35f, cy + r * 0.1f, r * 0.42f, p)
            canvas.drawCircle(cx + r * 0.35f, cy + r * 0.12f, r * 0.38f, p)
            canvas.drawCircle(cx, cy - r * 0.15f, r * 0.5f, p)
            canvas.drawRect(cx - r * 0.35f, cy + r * 0.1f, cx + r * 0.35f, cy + r * 0.52f, p)
        }

        private fun getSystemFallbackLocation(context: Context): Location? {
            return try {
                val lm = context.getSystemService(Context.LOCATION_SERVICE) as LocationManager
                val providers = listOf(
                    LocationManager.NETWORK_PROVIDER,
                    LocationManager.GPS_PROVIDER,
                    LocationManager.PASSIVE_PROVIDER
                )
                var best: Location? = null
                for (provider in providers) {
                    if (lm.isProviderEnabled(provider) || provider == LocationManager.PASSIVE_PROVIDER) {
                        @Suppress("MissingPermission")
                        val loc = lm.getLastKnownLocation(provider)
                        if (loc != null && (best == null || loc.time > best.time)) {
                            best = loc
                        }
                    }
                }
                best
            } catch (_: Exception) {
                null
            }
        }

        fun fetchWeatherAndUpdate(context: Context) {
            val hasFine = ContextCompat.checkSelfPermission(
                context, Manifest.permission.ACCESS_FINE_LOCATION
            ) == PackageManager.PERMISSION_GRANTED
            val hasCoarse = ContextCompat.checkSelfPermission(
                context, Manifest.permission.ACCESS_COARSE_LOCATION
            ) == PackageManager.PERMISSION_GRANTED

            if (!hasFine && !hasCoarse) {
                context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
                    .putString("lastCity", "Sin permiso GPS")
                    .apply()
                refreshAllWidgets(context)
                return
            }

            val fusedClient = LocationServices.getFusedLocationProviderClient(context)
            val cts = CancellationTokenSource()
            val priority = if (hasFine) {
                Priority.PRIORITY_BALANCED_POWER_ACCURACY
            } else {
                Priority.PRIORITY_LOW_POWER
            }

            fusedClient.getCurrentLocation(priority, cts.token)
                .addOnSuccessListener { currentLoc ->
                    if (currentLoc != null) {
                        processLocation(context, currentLoc.latitude, currentLoc.longitude)
                    } else {
                        fusedClient.lastLocation.addOnSuccessListener { lastLoc ->
                            val fallback = lastLoc ?: getSystemFallbackLocation(context)
                            if (fallback != null) {
                                processLocation(context, fallback.latitude, fallback.longitude)
                            } else {
                                context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
                                    .putString("lastCity", "GPS sin señal")
                                    .apply()
                                refreshAllWidgets(context)
                            }
                        }.addOnFailureListener {
                            val fallback = getSystemFallbackLocation(context)
                            if (fallback != null) {
                                processLocation(context, fallback.latitude, fallback.longitude)
                            } else {
                                context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
                                    .putString("lastCity", "GPS sin señal")
                                    .apply()
                                refreshAllWidgets(context)
                            }
                        }
                    }
                }
                .addOnFailureListener {
                    fusedClient.lastLocation.addOnSuccessListener { lastLoc ->
                        val fallback = lastLoc ?: getSystemFallbackLocation(context)
                        if (fallback != null) {
                            processLocation(context, fallback.latitude, fallback.longitude)
                        } else {
                            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
                                .putString("lastCity", "GPS sin señal")
                                .apply()
                            refreshAllWidgets(context)
                        }
                    }
                }
        }

        private fun processLocation(context: Context, lat: Double, lon: Double) {
            thread {
                try {
                    val urlStr =
                        "https://api.open-meteo.com/v1/forecast?latitude=$lat&longitude=$lon¤t=temperature_2m,weather_code"
                    val conn = URL(urlStr).openConnection() as HttpURLConnection
                    conn.connectTimeout = 7000
                    conn.readTimeout = 7000
                    val body = conn.inputStream.bufferedReader().readText()
                    val current = JSONObject(body).getJSONObject("current")
                    val temp = current.getDouble("temperature_2m").roundToInt()
                    val code = current.getInt("weather_code")

                    var city = String.format(Locale.US, "%.2f, %.2f", lat, lon)
                    try {
                        @Suppress("DEPRECATION")
                        val addresses = Geocoder(context, Locale("es", "ES"))
                            .getFromLocation(lat, lon, 1)
                        if (!addresses.isNullOrEmpty()) {
                            val addr = addresses[0]
                            city = addr.locality
                                ?: addr.subAdminArea
                                ?: addr.adminArea
                                ?: city
                        }
                    } catch (_: Exception) {
                    }

                    context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
                        .putString("lastTemp", "${temp}°")
                        .putInt("lastWeatherCode", code)
                        .putString("lastCity", city)
                        .apply()

                    refreshAllWidgets(context)
                } catch (_: Exception) {
                }
            }
        }

        private fun refreshAllWidgets(context: Context) {
            val manager = AppWidgetManager.getInstance(context)
            val ids = manager.getAppWidgetIds(ComponentName(context, ClockWeatherWidget::class.java))
            for (id in ids) {
                updateWidget(context, manager, id)
            }
        }
    }
}
