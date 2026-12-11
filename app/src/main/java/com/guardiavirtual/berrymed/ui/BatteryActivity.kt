// SPDX-License-Identifier: GPL-3.0-or-later
package com.guardiavirtual.berrymed.ui

import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.format.DateFormat
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.content.res.ResourcesCompat
import androidx.core.widget.ImageViewCompat
import com.guardiavirtual.berrymed.BerryMedApp
import com.guardiavirtual.berrymed.R
import com.guardiavirtual.berrymed.databinding.ActivityBatteryBinding
import com.guardiavirtual.berrymed.i18n.AppLocale
import com.guardiavirtual.berrymed.i18n.resolve
import com.guardiavirtual.berrymed.protocol.BatteryReading
import com.guardiavirtual.berrymed.service.BatteryHistory
import com.guardiavirtual.berrymed.service.BatterySample
import com.guardiavirtual.berrymed.service.BatteryUsage
import com.guardiavirtual.berrymed.service.BatteryView
import com.guardiavirtual.berrymed.service.TotemRuntime
import com.guardiavirtual.berrymed.service.UsageEventKind
import com.guardiavirtual.berrymed.ui.status.BatteryNotice
import com.guardiavirtual.berrymed.ui.status.BatteryTint
import com.guardiavirtual.berrymed.ui.status.StatusPanelUi
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.TimeZone
import kotlin.concurrent.thread

/**
 * Configuración → Uso de batería (plan 20, punto 7), detrás del PIN (se
 * llega desde [MainActivity]): la carga de ahora, el resumen, el gráfico de
 * las últimas 24 h o 7 días, el estado de la batería, los eventos y, plegado,
 * lo avanzado. El historial es el de [BatteryHistory], sólo en la tablet.
 * Mientras está abierta, el monitor se consulta cada 5 s.
 */
class BatteryActivity : AppCompatActivity() {
    private lateinit var binding: ActivityBatteryBinding
    private val handler = Handler(Looper.getMainLooper())
    private var week = false
    private var samples: List<BatterySample> = emptyList()
    private var loadedAt = 0L
    private var loading = false
    private var healthShown: List<Pair<String, String>>? = null
    private var advancedShown: List<Pair<String, String>>? = null

    private val tick = object : Runnable {
        override fun run() {
            render()
            if (System.currentTimeMillis() - loadedAt >= RELOAD_MS) load()
            handler.postDelayed(this, TICK_MS)
        }
    }

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(UiScale.scaled(AppLocale.wrap(newBase)))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityBatteryBinding.inflate(layoutInflater)
        setContentView(binding.root)
        binding.root.padForSystemBars()
        binding.batteryBack.setOnClickListener { finish() }
        binding.crumbConfig.setOnClickListener { finish() }
        binding.crumbHome.setOnClickListener {
            startActivity(Intent(this, HomeActivity::class.java))
            finish()
        }
        binding.rangeDay.setOnClickListener { setRange(false) }
        binding.rangeWeek.setOnClickListener { setRange(true) }
        binding.advancedToggle.setOnClickListener {
            val open = binding.advancedRows.visibility != View.VISIBLE
            binding.advancedRows.visibility = if (open) View.VISIBLE else View.GONE
            binding.advancedToggle.setCompoundDrawablesRelativeWithIntrinsicBounds(
                null,
                null,
                ContextCompat.getDrawable(this, if (open) R.drawable.ic_expand_more else R.drawable.ic_chevron_right),
                null,
            )
        }
        binding.chart.timeLabel = { ms -> if (week) day(ms) else clock(ms) }
        binding.chart.pointLabel = { s ->
            getString(R.string.battery_chart_point, if (week) whenText(s.atMs) else clock(s.atMs), percent(s.soc))
        }
        binding.chart.emptyText = getString(R.string.battery_chart_empty)
        setRange(false)
    }

    override fun onStart() {
        super.onStart()
        // Mientras está abierta, la consulta va cada 5 s, y la primera ya.
        runtime().batteryDetailOpen = true
        loadedAt = 0L
        handler.post(tick)
    }

    override fun onStop() {
        handler.removeCallbacks(tick)
        runtime().batteryDetailOpen = false
        super.onStop()
    }

    private fun runtime(): TotemRuntime = (application as BerryMedApp).runtime

    private fun setRange(week: Boolean) {
        this.week = week
        binding.rangeDay.isSelected = !week
        binding.rangeWeek.isSelected = week
        renderHistory()
    }

    /** Lee el historial en otro hilo: una semana son unas 10 000 líneas. */
    private fun load() {
        if (loading) return
        loading = true
        loadedAt = System.currentTimeMillis()
        val history = runtime().batteryHistory
        thread(name = "berry-battery-history") {
            val now = System.currentTimeMillis()
            val read = history.read(now - WEEK_MS, now)
            handler.post {
                loading = false
                samples = read
                if (!isFinishing && !isDestroyed) renderHistory()
            }
        }
    }

    private fun render() {
        val view = runtime().batteryView()
        renderNow(view)
        renderHealth(view)
        renderAdvanced(view.reading)
        BatteryNotice.check(this, runtime())
    }

    private fun renderNow(view: BatteryView) {
        val row = StatusPanelUi.battery(view)
        val tint = ContextCompat.getColor(
            this,
            when (row.tint) {
                BatteryTint.NORMAL -> R.color.text
                BatteryTint.LOW -> R.color.warn
                BatteryTint.CRITICAL -> R.color.alarmText
                BatteryTint.NONE -> R.color.faint
            },
        )
        binding.nowIcon.setColors(tint, tint)
        binding.nowIcon.setLevel(row.soc)
        binding.nowBox.setBackgroundResource(
            if (row.tint == BatteryTint.CRITICAL) R.drawable.status_icon_box_alarm else R.drawable.panel_icon_box,
        )
        binding.nowPercent.text = row.percent?.resolve(this) ?: getString(R.string.status_battery_unknown)
        binding.nowPercent.setTextColor(tint)
        binding.nowBolt.visibility = if (row.bolt) View.VISIBLE else View.GONE
        ImageViewCompat.setImageTintList(binding.nowBolt, android.content.res.ColorStateList.valueOf(tint))
        binding.nowState.text = StatusPanelUi.batteryText(view).resolve(this)
    }

    private fun renderHistory() {
        val now = System.currentTimeMillis()
        val from = now - if (week) WEEK_MS else DAY_MS
        val shown = samples.filter { it.atMs >= from }
        binding.chart.setData(
            shown,
            from,
            now,
            stepMs = if (week) DAY_MS else 4 * HOUR_MS,
            offsetMs = TimeZone.getDefault().getOffset(now).toLong(),
        )

        val full = BatteryUsage.lastFullAt(samples)
        binding.summaryFull.text =
            if (full == null) getString(R.string.battery_last_full_never) else getString(R.string.battery_last_full, whenText(full))
        val used = BatteryUsage.useSinceCharge(samples, now)
        binding.summaryUse.visibility = if (used == null) View.GONE else View.VISIBLE
        if (used != null) binding.summaryUse.text = getString(R.string.battery_since_charge, duration(used))
        val day = BatteryUsage.totals(samples, now - DAY_MS, now)
        binding.summaryDay.text = getString(
            R.string.battery_last_day,
            duration(day.batteryMs),
            duration(day.chargingMs),
            duration(day.noDataMs),
        )
        renderEvents()
    }

    private fun renderEvents() {
        val rows = binding.eventRows
        rows.removeAllViews()
        val events = BatteryUsage.events(samples)
        if (events.isEmpty()) {
            rows.addView(text(getString(R.string.battery_events_empty), R.color.muted))
            return
        }
        events.forEach { event ->
            rows.addView(pair(whenText(event.atMs), getString(eventText(event.kind))))
        }
    }

    private fun eventText(kind: UsageEventKind): Int = when (kind) {
        UsageEventKind.CHARGER_ON -> R.string.battery_event_charger_on
        UsageEventKind.CHARGER_OFF -> R.string.battery_event_charger_off
        UsageEventKind.FULL -> R.string.battery_event_full
        UsageEventKind.BATTERY_OUT -> R.string.battery_event_battery_out
        UsageEventKind.BATTERY_IN -> R.string.battery_event_battery_in
        UsageEventKind.BELOW_LOW -> R.string.battery_event_below_low
        UsageEventKind.BELOW_CRITICAL -> R.string.battery_event_below_critical
        UsageEventKind.EMPTY -> R.string.battery_event_empty
    }

    /** Salud, ciclos, temperatura, modelo, fabricante y fecha; sin datos, el estado en palabras. */
    private fun renderHealth(view: BatteryView) {
        val r = view.reading
        val rows = if (r == null) {
            listOf(Pair("", StatusPanelUi.batteryText(view).resolve(this)))
        } else {
            listOf(
                R.string.battery_label_health to health(r),
                R.string.battery_label_cycles to (r.cycleCount?.toString() ?: DASH),
                R.string.battery_label_temperature to (r.temperatureC?.let { getString(R.string.battery_value_celsius, it) } ?: DASH),
                R.string.battery_label_model to (r.deviceName ?: DASH),
                R.string.battery_label_maker to (r.manufacturer ?: DASH),
                R.string.battery_label_made to (r.manufactureDate ?: DASH),
            ).map { (label, value) -> Pair(getString(label), value) }
        }
        if (rows == healthShown) return
        healthShown = rows
        fill(binding.healthRows, rows)
    }

    /** Lo de diagnóstico: tensión, corrientes, celdas y su desbalance, y de dónde sale la lectura. */
    private fun renderAdvanced(r: BatteryReading?) {
        val cells = r?.cellsMv.orEmpty()
        val rows = listOf(
            R.string.battery_label_voltage to (r?.voltageMv?.let { getString(R.string.battery_value_mv, it) } ?: DASH),
            R.string.battery_label_current to (r?.currentMa?.let { getString(R.string.battery_value_ma, it) } ?: DASH),
            R.string.battery_label_avg_current to (r?.averageCurrentMa?.let { getString(R.string.battery_value_ma, it) } ?: DASH),
            R.string.battery_label_cells to if (cells.isEmpty()) {
                DASH
            } else {
                getString(R.string.battery_value_cells, cells.joinToString(" · "), cells.max() - cells.min())
            },
            R.string.battery_label_charging_voltage to (r?.chargingVoltageMv?.let { getString(R.string.battery_value_mv, it) } ?: DASH),
            R.string.battery_label_charging_current to (r?.chargingCurrentMa?.let { getString(R.string.battery_value_ma, it) } ?: DASH),
            R.string.battery_label_source to (r?.source ?: DASH),
        ).map { (label, value) -> Pair(getString(label), value) } +
            // Los contadores del bus van con su nombre del firmware: son para el electrónico.
            r?.stats.orEmpty().map { (name, count) -> Pair(name, count.toString()) }
        if (rows == advancedShown) return
        advancedShown = rows
        fill(binding.advancedRows, rows)
    }

    /** `FullChargeCapacity / DesignCapacity`: cuánto guarda hoy respecto de nueva. */
    private fun health(r: BatteryReading): String {
        val full = r.fullChargeCapacity ?: return DASH
        val design = r.designCapacity?.takeIf { it > 0 } ?: return DASH
        return percent((full * 100 / design).coerceAtMost(100))
    }

    private fun fill(container: LinearLayout, rows: List<Pair<String, String>>) {
        container.removeAllViews()
        rows.forEach { (label, value) ->
            container.addView(if (label.isEmpty()) text(value, R.color.muted) else pair(label, value))
        }
    }

    /** Un renglón: el rótulo apagado a la izquierda y el valor a la derecha. */
    private fun pair(label: String, value: String): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(34)
        }
        val left = text(label, R.color.muted)
        val right = text(value, R.color.text).apply {
            gravity = Gravity.END
            fontFeatureSettings = "tnum"
        }
        row.addView(left, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(right, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        return row
    }

    private fun text(value: String, color: Int): TextView = TextView(this).apply {
        text = value
        textSize = 15f
        typeface = ResourcesCompat.getFont(this@BatteryActivity, R.font.barlow_regular) ?: Typeface.DEFAULT
        setTextColor(ContextCompat.getColor(this@BatteryActivity, color))
        setPadding(0, dp(4), 0, dp(4))
    }

    private fun percent(value: Int?): String =
        value?.let { getString(R.string.status_battery_percent, it) } ?: DASH

    private fun duration(ms: Long): String = StatusPanelUi.duration((ms / 60_000L).toInt()).resolve(this)

    private fun locale() = resources.configuration.locales[0]

    private fun clock(ms: Long): String = SimpleDateFormat("HH:mm", locale()).format(Date(ms))

    private fun day(ms: Long): String =
        SimpleDateFormat(DateFormat.getBestDateTimePattern(locale(), "EEEd"), locale()).format(Date(ms))

    /** «hoy 08:40», «ayer 21:15» o «lun 8 21:15». */
    private fun whenText(ms: Long): String {
        val then = Calendar.getInstance().apply { timeInMillis = ms }
        val today = Calendar.getInstance()
        val days = today.get(Calendar.DAY_OF_YEAR) - then.get(Calendar.DAY_OF_YEAR) +
            365 * (today.get(Calendar.YEAR) - then.get(Calendar.YEAR))
        return when (days) {
            0 -> getString(R.string.battery_today_at, clock(ms))
            1 -> getString(R.string.battery_yesterday_at, clock(ms))
            else -> getString(R.string.battery_day_at, day(ms), clock(ms))
        }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    companion object {
        private const val TICK_MS = 1_000L

        /** El historial se vuelve a leer cada 30 s: se agrega una muestra por minuto. */
        private const val RELOAD_MS = 30_000L
        private const val HOUR_MS = 3_600_000L
        private const val DAY_MS = 24 * HOUR_MS
        private const val WEEK_MS = BatteryHistory.KEEP_DAYS * DAY_MS
        private const val DASH = "—"
    }
}
