// SPDX-License-Identifier: GPL-3.0-or-later
package com.guardiavirtual.berrymed.ui.status

import android.app.Activity
import android.content.res.ColorStateList
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.guardiavirtual.berrymed.R
import com.guardiavirtual.berrymed.databinding.ViewConnectionTestBinding
import com.guardiavirtual.berrymed.i18n.Txt
import com.guardiavirtual.berrymed.i18n.resolve
import com.guardiavirtual.berrymed.i18n.txt
import com.guardiavirtual.berrymed.net.ConnectionResult
import com.guardiavirtual.berrymed.net.ConnectionTester
import com.guardiavirtual.berrymed.net.Grade
import com.guardiavirtual.berrymed.net.Measures
import com.guardiavirtual.berrymed.net.Metric
import com.guardiavirtual.berrymed.net.Quality
import com.guardiavirtual.berrymed.service.TotemRuntime
import kotlin.math.roundToInt

/**
 * Lo que hace `view_connection_test.xml`: «Probar conexión» corre la prueba
 * del runtime y muestra el anillo, el resultado y cada medición. Al
 * terminar la deja en [TotemRuntime.lastConnection] (las barritas del panel
 * lateral la usan). Al abrirse muestra la última prueba de esta red, si hay.
 */
class ConnectionTestPanel(
    private val activity: Activity,
    private val binding: ViewConnectionTestBinding,
    private val runtime: TotemRuntime,
) {
    private var tester: ConnectionTester? = null
    /** El resultado a la vista: mientras está, la red que se muestra es la que se midió. */
    private var shown: ConnectionResult? = null

    val running: Boolean get() = tester != null

    init {
        binding.testStart.setOnClickListener { start() }
        binding.testOther.setOnClickListener { activity.startActivity(WifiPanel.intent()) }
        val last = runtime.lastConnection
        if (last != null && last.freshFor(runtime.wifiState.ssid, android.os.SystemClock.elapsedRealtime())) show(last)
        renderNetwork()
    }

    /**
     * El nombre de la red, arriba: la de ahora antes de medir y mientras
     * mide, la que se midió cuando hay resultado. Si es el Internet del
     * maletín, lo dice. La pantalla lo llama en su refresco.
     */
    fun renderNetwork() {
        val ssid = if (tester == null && shown != null) shown?.ssid else runtime.wifiState.ssid
        val connected = runtime.wifiState.connected || (tester == null && shown != null)
        val suitcase = runtime.config.suitcaseSsid.trim()
        val context = binding.root.context
        binding.testSsid.text = when {
            !connected -> context.getString(R.string.conn_test_no_network)
            ssid == null -> context.getString(R.string.conn_test_network, context.getString(R.string.status_wifi_connected))
            suitcase.isNotEmpty() && ssid == suitcase -> context.getString(R.string.conn_test_network_suitcase, ssid)
            else -> context.getString(R.string.conn_test_network, ssid)
        }
    }

    fun start() {
        if (tester != null) return
        val test = runtime.connectionTester()
        tester = test
        binding.testStart.isEnabled = false
        binding.testBody.visibility = View.VISIBLE
        binding.testRing.measuring()
        binding.testScore.text = ""
        binding.testOf.visibility = View.GONE
        binding.testPill.visibility = View.GONE
        binding.testOther.visibility = View.GONE
        binding.testMetrics.removeAllViews()
        binding.testTitle.setText(R.string.conn_testing)
        binding.testSummary.setText(R.string.conn_step_wifi)
        renderNetwork()
        test.start(
            onStep = { step -> activity.runOnUiThread { showStep(step) } },
            onDone = { result ->
                activity.runOnUiThread {
                    if (tester !== test) return@runOnUiThread
                    tester = null
                    binding.testStart.isEnabled = true
                    binding.testStart.setText(R.string.conn_test_again)
                    if (result == null) {
                        binding.testRing.show(0, color(R.color.line3))
                        binding.testTitle.setText(R.string.conn_test_failed)
                        binding.testSummary.text = ""
                    } else {
                        runtime.lastConnection = result
                        show(result)
                    }
                    renderNetwork()
                }
            },
        )
    }

    /** La pantalla se va: la prueba sigue sola un momento y su resultado se descarta. */
    fun stop() {
        tester?.cancel()
        tester = null
    }

    private fun showStep(step: ConnectionTester.Step) {
        if (tester == null) return
        binding.testSummary.setText(
            when (step) {
                ConnectionTester.Step.WIFI -> R.string.conn_step_wifi
                ConnectionTester.Step.LATENCY -> R.string.conn_step_latency
                ConnectionTester.Step.DOWNLOAD -> R.string.conn_step_download
                ConnectionTester.Step.UPLOAD -> R.string.conn_step_upload
            },
        )
    }

    private fun show(result: ConnectionResult) {
        shown = result
        binding.testBody.visibility = View.VISIBLE
        binding.testStart.setText(R.string.conn_test_again)
        val color = color(qualityColor(result.quality))
        binding.testRing.show(result.score, color)
        binding.testScore.text = String.format(java.util.Locale.ROOT, "%d", result.score)
        binding.testOf.visibility = View.VISIBLE
        binding.testPill.visibility = View.VISIBLE
        binding.testPill.setText(qualityName(result.quality))
        binding.testPill.backgroundTintList = ColorStateList.valueOf(color)
        binding.testTitle.setText(qualityName(result.quality))
        binding.testSummary.setText(
            when {
                !result.measures.reached -> R.string.conn_summary_unreachable
                result.quality == Quality.STABLE -> R.string.conn_summary_stable
                result.quality == Quality.MEDIUM -> R.string.conn_summary_medium
                else -> R.string.conn_summary_bad
            },
        )
        binding.testOther.visibility = if (result.quality == Quality.STABLE) View.GONE else View.VISIBLE
        binding.testMetrics.removeAllViews()
        for (metric in Metric.entries) addRow(metric, result.grade(metric), value(metric, result.measures))
    }

    private fun addRow(metric: Metric, grade: Grade, value: Txt) {
        val context = binding.root.context
        val density = context.resources.displayMetrics.density
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, (7 * density).toInt(), 0, (7 * density).toInt())
        }
        val gradeColor = color(gradeColor(grade))
        val dot = View(context).apply {
            setBackgroundResource(R.drawable.panel_dot)
            backgroundTintList = ColorStateList.valueOf(gradeColor)
        }
        row.addView(dot, LinearLayout.LayoutParams((9 * density).toInt(), (9 * density).toInt()))
        row.addView(
            text(metricName(metric), R.color.text, 15f),
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = (12 * density).toInt()
            },
        )
        row.addView(text(value.resolve(context), R.color.text, 15f, bold = true))
        val pill = text(context.getString(gradeName(grade)), android.R.color.white, 12f, bold = true).apply {
            setBackgroundResource(R.drawable.conn_pill)
            backgroundTintList = ColorStateList.valueOf(gradeColor)
            gravity = Gravity.CENTER
            setPadding((8 * density).toInt(), (2 * density).toInt(), (8 * density).toInt(), (2 * density).toInt())
        }
        row.addView(
            pill,
            LinearLayout.LayoutParams((76 * density).toInt(), LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                marginStart = (12 * density).toInt()
            },
        )
        binding.testMetrics.addView(row)
    }

    private fun text(value: Any, colorRes: Int, size: Float, bold: Boolean = false): TextView =
        TextView(binding.root.context).apply {
            if (value is Int) setText(value) else text = value.toString()
            setTextColor(color(colorRes))
            textSize = size
            includeFontPadding = false
            if (bold) typeface = androidx.core.content.res.ResourcesCompat.getFont(context, R.font.barlow_semibold)
        }

    private fun color(res: Int) = ContextCompat.getColor(binding.root.context, res)

    companion object {
        fun qualityName(q: Quality): Int = when (q) {
            Quality.STABLE -> R.string.conn_quality_stable
            Quality.MEDIUM -> R.string.conn_quality_medium
            Quality.BAD -> R.string.conn_quality_bad
        }

        fun qualityColor(q: Quality): Int = when (q) {
            Quality.STABLE -> R.color.ok
            Quality.MEDIUM -> R.color.warn
            Quality.BAD -> R.color.alarm
        }

        private fun gradeColor(g: Grade): Int = when (g) {
            Grade.GOOD -> R.color.ok
            Grade.FAIR -> R.color.warn
            Grade.BAD -> R.color.alarm
        }

        private fun gradeName(g: Grade): Int = when (g) {
            Grade.GOOD -> R.string.conn_grade_good
            Grade.FAIR -> R.string.conn_grade_fair
            Grade.BAD -> R.string.conn_grade_bad
        }

        private fun metricName(m: Metric): Int = when (m) {
            Metric.WIFI -> R.string.conn_metric_wifi
            Metric.LATENCY -> R.string.conn_metric_latency
            Metric.JITTER -> R.string.conn_metric_jitter
            Metric.LOSS -> R.string.conn_metric_loss
            Metric.DOWNLOAD -> R.string.conn_metric_download
            Metric.UPLOAD -> R.string.conn_metric_upload
        }

        /** El valor de cada medición, con el decimal del idioma; «—» si no se pudo medir. */
        fun value(m: Metric, x: Measures): Txt {
            val none = txt(R.string.conn_value_none)
            return when (m) {
                Metric.WIFI -> when {
                    x.rssi != null && x.linkMbps != null -> txt(R.string.conn_value_wifi, x.rssi, x.linkMbps)
                    x.rssi != null -> txt(R.string.conn_value_dbm, x.rssi)
                    else -> none
                }
                Metric.LATENCY -> x.latencyMs?.let { txt(R.string.conn_value_ms, it.roundToInt()) } ?: none
                Metric.JITTER -> x.jitterMs?.let { txt(R.string.conn_value_ms, it.roundToInt()) } ?: none
                Metric.LOSS -> txt(R.string.conn_value_pct, x.lossPct.roundToInt())
                Metric.DOWNLOAD -> x.downMbps?.let { txt(R.string.conn_value_mbps, it) } ?: none
                Metric.UPLOAD -> x.upMbps?.let { txt(R.string.conn_value_mbps, it) } ?: none
            }
        }
    }
}
