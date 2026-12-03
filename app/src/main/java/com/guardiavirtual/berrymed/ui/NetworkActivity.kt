// SPDX-License-Identifier: GPL-3.0-or-later
package com.guardiavirtual.berrymed.ui

import android.content.Context
import android.content.Intent
import android.net.wifi.WifiManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.guardiavirtual.berrymed.BerryMedApp
import com.guardiavirtual.berrymed.R
import com.guardiavirtual.berrymed.databinding.ActivityNetworkBinding
import com.guardiavirtual.berrymed.databinding.DialogNetworkPickBinding
import com.guardiavirtual.berrymed.databinding.ItemConnectionOptionBinding
import com.guardiavirtual.berrymed.i18n.AppLocale
import com.guardiavirtual.berrymed.net.SuitcaseWifi
import com.guardiavirtual.berrymed.net.WifiState
import com.guardiavirtual.berrymed.service.TotemRuntime
import com.guardiavirtual.berrymed.ui.status.ConnectionNotice
import com.guardiavirtual.berrymed.ui.status.ConnectionOptions
import com.guardiavirtual.berrymed.ui.status.ConnectionTestPanel
import com.guardiavirtual.berrymed.ui.status.WifiPanel
import kotlinx.coroutines.runBlocking
import kotlin.concurrent.thread

/**
 * Configuración → Conexión y redes, detrás del PIN (se llega desde
 * [MainActivity]). Tres cosas y nada más:
 *
 * - **Internet del maletín**: la red del módem que viene adentro de cada
 *   maletín. Se elige de las redes cercanas (o se escribe), con su clave, y
 *   al guardar se le pasa a Android (ver [SuitcaseWifi]).
 * - **Conexión actual**: red, señal, velocidad del enlace y banda.
 * - **Probar conexión** ([ConnectionTestPanel]).
 */
class NetworkActivity : AppCompatActivity() {
    private lateinit var binding: ActivityNetworkBinding
    private lateinit var test: ConnectionTestPanel
    private val handler = Handler(Looper.getMainLooper())
    private var editing = false
    /** La ventana «Redes cercanas», si está abierta. */
    private var picker: View? = null

    /** La ventana «¿Guardar esta red?» de Android: si la aceptó, queda anotado. */
    private val saveInAndroid = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val saved = SuitcaseWifi.saved(result.resultCode, result.data)
        runtime().log(if (saved) "[RED] Android guardó el Internet del maletín" else "[RED] Android no guardó el Internet del maletín")
        if (saved) {
            thread(name = "berry-suitcase-saved") {
                try {
                    runBlocking { runtime().store.markSuitcaseSaved() }
                } catch (error: Exception) {
                    Log.e(TotemRuntime.TAG, "[RED] No se pudo anotar que Android guardó la red: $error")
                }
            }
            message(R.string.net_suitcase_saved, R.color.ok)
        } else {
            message(R.string.net_suitcase_android_declined, R.color.warn)
        }
    }

    private val tick = object : Runnable {
        override fun run() {
            render()
            handler.postDelayed(this, TICK_MS)
        }
    }

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(UiScale.scaled(AppLocale.wrap(newBase)))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityNetworkBinding.inflate(layoutInflater)
        setContentView(binding.root)
        binding.root.padForSystemBars()
        test = ConnectionTestPanel(this, binding.networkTest, runtime())
        binding.networkBack.setOnClickListener { finish() }
        binding.crumbConfig.setOnClickListener { finish() }
        binding.crumbHome.setOnClickListener {
            startActivity(Intent(this, HomeActivity::class.java))
            finish()
        }
        binding.suitcaseChange.setOnClickListener { edit(true) }
        binding.suitcaseCancel.setOnClickListener { edit(false) }
        binding.suitcaseSave.setOnClickListener { save() }
        binding.suitcaseConnect.setOnClickListener { ConnectionOptions.connectSuitcase(this, runtime()) }
        binding.currentOther.setOnClickListener { startActivity(WifiPanel.intent()) }
        binding.suitcasePick.setOnClickListener { pickNetwork() }
        edit(!runtime().config.suitcaseConfigured())
    }

    override fun onStart() {
        super.onStart()
        handler.post(tick)
        startScan()
    }

    override fun onStop() {
        handler.removeCallbacks(tick)
        picker?.let { (it.parent as? ViewGroup)?.removeView(it) }
        picker = null
        super.onStop()
    }

    override fun onDestroy() {
        test.stop()
        super.onDestroy()
    }

    private fun runtime(): TotemRuntime = (application as BerryMedApp).runtime

    private fun edit(open: Boolean) {
        val config = runtime().config
        editing = open || !config.suitcaseConfigured()
        binding.suitcaseForm.visibility = if (editing) View.VISIBLE else View.GONE
        binding.suitcaseSummary.visibility = if (editing) View.GONE else View.VISIBLE
        binding.suitcaseEmpty.visibility = if (config.suitcaseConfigured()) View.GONE else View.VISIBLE
        binding.suitcaseCancel.visibility = if (config.suitcaseConfigured()) View.VISIBLE else View.GONE
        if (editing) {
            setSsid(config.suitcaseSsid, manual = false)
            binding.suitcasePassword.setText(config.suitcasePassword)
            startScan()
        }
        binding.suitcaseMessage.visibility = View.GONE
        render()
    }

    private fun save() {
        val ssid = binding.suitcaseSsid.text?.toString()?.trim().orEmpty()
        val password = binding.suitcasePassword.text?.toString().orEmpty()
        when {
            ssid.isEmpty() -> return message(R.string.net_suitcase_missing_ssid, R.color.test_fail)
            !SuitcaseWifi.passwordAccepted(password) -> return message(R.string.net_suitcase_bad_password, R.color.test_fail)
        }
        binding.suitcaseSave.isEnabled = false
        thread(name = "berry-suitcase-save") {
            val stored = try {
                runBlocking { runtime().store.saveSuitcaseWifi(ssid, password, savedInAndroid = false) }
                true
            } catch (error: Exception) {
                Log.e(TotemRuntime.TAG, "[RED] No se pudo guardar el Internet del maletín: $error")
                false
            }
            handler.post {
                binding.suitcaseSave.isEnabled = true
                if (!stored) return@post message(R.string.net_suitcase_save_failed, R.color.test_fail)
                // El nombre sí va al log; la clave nunca.
                runtime().log("[RED] Internet del maletín: $ssid")
                runtime().config = runtime().config.copy(suitcaseSsid = ssid, suitcasePassword = password, suitcaseSavedInAndroid = false)
                editing = false
                edit(false)
                handInToAndroid(ssid, password)
            }
        }
    }

    /** La opción B: Android pide confirmar una vez; antes de Android 11 queda la sugerencia. */
    private fun handInToAndroid(ssid: String, password: String) {
        val intent = SuitcaseWifi.saveIntent(ssid, password)
        if (intent != null) {
            try {
                saveInAndroid.launch(intent)
                return
            } catch (_: android.content.ActivityNotFoundException) {
                // Sin la ventana: queda la sugerencia.
            }
        }
        if (SuitcaseWifi.suggest(this, ssid, password)) {
            message(R.string.net_suitcase_saved, R.color.ok)
        } else {
            message(R.string.net_suitcase_old_android, R.color.warn)
        }
    }

    private fun message(text: Int, color: Int) {
        binding.suitcaseMessage.visibility = View.VISIBLE
        binding.suitcaseMessage.setText(text)
        binding.suitcaseMessage.setTextColor(getColor(color))
    }

    /** El nombre elegido; [manual] muestra el campo para escribirlo (y su teclado). */
    private fun setSsid(ssid: String, manual: Boolean) {
        binding.suitcaseSsid.setText(ssid)
        binding.suitcaseManual.visibility = if (manual) View.VISIBLE else View.GONE
        binding.suitcasePick.visibility = if (manual) View.GONE else View.VISIBLE
        if (ssid.isBlank()) {
            binding.suitcasePickText.setText(R.string.net_pick_placeholder)
            binding.suitcasePickText.setTextColor(getColor(R.color.muted))
        } else {
            binding.suitcasePickText.text = ssid
            binding.suitcasePickText.setTextColor(getColor(R.color.text))
        }
        if (manual) {
            binding.suitcaseSsid.requestFocus()
            binding.suitcaseSsid.setSelection(binding.suitcaseSsid.length())
            getSystemService(InputMethodManager::class.java)?.showSoftInput(binding.suitcaseSsid, InputMethodManager.SHOW_IMPLICIT)
        }
    }

    /** Pide a Android que busque redes; la lista llega después en [nearby]. Sin el permiso de ubicación no hay nada. */
    private fun startScan() {
        try {
            @Suppress("DEPRECATION")
            applicationContext.getSystemService(WifiManager::class.java)?.startScan()
        } catch (_: SecurityException) {
            // Sin permiso: la lista queda vacía y se escribe a mano.
        }
    }

    /** Las redes que ve la tablet, una por nombre (la más fuerte), la más fuerte primero. */
    private fun nearby(): List<Pair<String, Int>> = try {
        applicationContext.getSystemService(WifiManager::class.java)?.scanResults.orEmpty()
            .mapNotNull { result ->
                @Suppress("DEPRECATION")
                WifiState.cleanSsid(result.SSID)?.let { it to result.level }
            }
            .groupBy({ it.first }, { it.second })
            .map { (name, levels) -> name to levels.max() }
            .sortedByDescending { it.second }
    } catch (_: SecurityException) {
        emptyList()
    }

    /** La ventana «Redes cercanas»: tocar una la elige; se puede escribir el nombre a mano. */
    private fun pickNetwork() {
        getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(binding.root.windowToken, 0)
        startScan()
        val content = findViewById<FrameLayout>(android.R.id.content)
        val dialog = DialogNetworkPickBinding.inflate(layoutInflater, content, false)
        val close = {
            content.removeView(dialog.root)
            picker = null
        }
        dialog.root.setOnClickListener { close() }
        dialog.pickCancel.setOnClickListener { close() }
        dialog.pickManual.setOnClickListener {
            close()
            setSsid(binding.suitcaseSsid.text?.toString().orEmpty(), manual = true)
        }
        fun fill() {
            dialog.pickList.removeAllViews()
            val networks = nearby()
            if (networks.isEmpty()) {
                dialog.pickList.addView(
                    TextView(this).apply {
                        setText(R.string.net_pick_empty)
                        textSize = 15f
                        setTextColor(getColor(R.color.body))
                    },
                )
                return
            }
            val density = resources.displayMetrics.density
            networks.forEachIndexed { index, (name, level) ->
                val row = ItemConnectionOptionBinding.inflate(layoutInflater, dialog.pickList, false)
                val bars = WifiState.bars(level)
                val signal = getString(
                    when (bars) {
                        4 -> R.string.net_signal_excellent
                        3 -> R.string.net_signal_good
                        2 -> R.string.net_signal_fair
                        else -> R.string.net_signal_weak
                    },
                )
                val likely = name.startsWith(SUITCASE_PREFIX, ignoreCase = true)
                row.optionIcon.setImageResource(if (bars <= 1) R.drawable.ic_network_wifi_1_bar else R.drawable.ic_wifi)
                row.optionTitle.text = name
                row.optionDetail.text = getString(if (likely) R.string.net_pick_probably else R.string.net_pick_signal, signal)
                if (likely) {
                    row.root.setBackgroundResource(R.drawable.conn_option_primary)
                    row.optionIcon.imageTintList = ContextCompat.getColorStateList(this, R.color.primary)
                }
                row.root.setOnClickListener {
                    close()
                    setSsid(name, manual = false)
                }
                dialog.pickList.addView(row.root)
                if (index > 0) (row.root.layoutParams as LinearLayout.LayoutParams).topMargin = (8 * density).toInt()
            }
        }
        fill()
        // La búsqueda tarda unos segundos: la lista se completa sola.
        handler.postDelayed({ if (picker === dialog.root) fill() }, RESCAN_MS)
        content.addView(dialog.root)
        picker = dialog.root
    }

    private fun render() {
        val config = runtime().config
        val wifi = runtime().wifiState
        if (!editing && config.suitcaseConfigured()) {
            binding.suitcaseName.text = config.suitcaseSsid
            binding.suitcaseSaved.setText(
                if (config.suitcaseSavedInAndroid) R.string.net_suitcase_saved_android else R.string.net_suitcase_not_saved_android,
            )
            val current = wifi.connected && wifi.ssid == config.suitcaseSsid
            binding.suitcaseState.setText(if (current) R.string.net_suitcase_connected else R.string.net_suitcase_not_connected)
            val tone = getColor(if (current) R.color.ok else R.color.muted)
            binding.suitcaseState.setTextColor(tone)
            binding.suitcaseState.compoundDrawablesRelative[0]?.setTint(tone)
            binding.suitcaseConnect.isEnabled = !(current && wifi.validated)
        }
        renderCurrent(wifi)
        test.renderNetwork()
        ConnectionNotice.check(this, runtime())
    }

    private fun renderCurrent(w: WifiState) {
        val rows = binding.currentRows
        rows.removeAllViews()
        if (!w.connected) {
            row(getString(R.string.net_current_network), getString(R.string.net_no_wifi))
            return
        }
        row(getString(R.string.net_current_network), w.ssid ?: getString(R.string.status_wifi_connected))
        w.rssi?.let { rssi ->
            val word = when (WifiState.bars(rssi)) {
                4 -> R.string.net_signal_excellent
                3 -> R.string.net_signal_good
                2 -> R.string.net_signal_fair
                else -> R.string.net_signal_weak
            }
            row(getString(R.string.net_current_signal), getString(R.string.net_signal_value, rssi, getString(word)))
        }
        w.linkMbps?.let { row(getString(R.string.net_current_link), getString(R.string.net_link_value, it)) }
        w.frequencyMhz?.let { mhz ->
            val band = when {
                mhz < 3_000 -> R.string.net_band_24
                mhz < 5_925 -> R.string.net_band_5
                else -> R.string.net_band_6
            }
            row(getString(R.string.net_current_band), getString(band))
        }
    }

    private fun row(label: String, value: String) {
        val density = resources.displayMetrics.density
        val line = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, (8 * density).toInt(), 0, (8 * density).toInt())
        }
        line.addView(
            TextView(this).apply {
                text = label
                textSize = 15f
                setTextColor(getColor(R.color.muted))
            },
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f),
        )
        line.addView(
            TextView(this).apply {
                text = value
                textSize = 15f
                setTextColor(getColor(R.color.text))
                typeface = androidx.core.content.res.ResourcesCompat.getFont(context, R.font.barlow_semibold)
            },
        )
        binding.currentRows.addView(line)
        binding.currentRows.addView(
            View(this).apply { setBackgroundColor(ContextCompat.getColor(context, R.color.line)) },
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, (1 * density).toInt().coerceAtLeast(1)),
        )
    }

    private companion object {
        const val TICK_MS = 1_000L
        const val RESCAN_MS = 3_000L

        /** Los módems de los maletines son Netgear: su red empieza así. */
        const val SUITCASE_PREFIX = "NTGR"
    }
}
