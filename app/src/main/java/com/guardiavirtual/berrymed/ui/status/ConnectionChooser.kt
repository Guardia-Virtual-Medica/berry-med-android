// SPDX-License-Identifier: GPL-3.0-or-later
package com.guardiavirtual.berrymed.ui.status

import android.app.Activity
import android.content.ActivityNotFoundException
import android.os.SystemClock
import android.view.LayoutInflater
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.Toast
import androidx.core.content.ContextCompat
import com.guardiavirtual.berrymed.R
import com.guardiavirtual.berrymed.databinding.DialogConnectionBinding
import com.guardiavirtual.berrymed.databinding.DialogConnectionTestBinding
import com.guardiavirtual.berrymed.databinding.ItemConnectionOptionBinding
import com.guardiavirtual.berrymed.i18n.resolve
import com.guardiavirtual.berrymed.net.SuitcaseWifi
import com.guardiavirtual.berrymed.service.TotemRuntime
import com.guardiavirtual.berrymed.ui.UiScale

/**
 * Las dos opciones de conexión, iguales en el cartel y en la pantalla de sin
 * conexión del kiosco: el Internet del maletín y otra red Wi-Fi.
 */
object ConnectionOptions {
    fun choice(runtime: TotemRuntime): ConnectionChoice = ConnectionChoices.of(
        wifi = runtime.wifiState,
        suitcaseSsid = runtime.config.suitcaseSsid,
        savedInAndroid = runtime.config.suitcaseSavedInAndroid,
        test = runtime.lastConnection,
        now = SystemClock.elapsedRealtime(),
    )

    /** Pinta las dos filas en el orden de [choice]; [after] corre después de tocar una (cerrar el cartel). */
    fun bind(
        activity: Activity,
        runtime: TotemRuntime,
        container: LinearLayout,
        suitcase: ItemConnectionOptionBinding,
        other: ItemConnectionOptionBinding,
        choice: ConnectionChoice,
        after: () -> Unit = {},
    ) {
        val context = container.context
        suitcase.optionIcon.setImageResource(R.drawable.ic_suitcase)
        suitcase.optionTitle.setText(R.string.suitcase_internet)
        suitcase.optionDetail.text = choice.suitcaseDetail.resolve(context)
        suitcase.optionRoot.alpha = if (choice.suitcase == SuitcaseState.NOT_CONFIGURED) 0.6f else 1f
        other.optionIcon.setImageResource(R.drawable.ic_wifi)
        other.optionTitle.setText(R.string.conn_option_other)
        other.optionDetail.setText(R.string.conn_option_other_detail)
        style(suitcase, choice.primary == PrimaryOption.SUITCASE)
        style(other, choice.primary == PrimaryOption.OTHER)
        // La recomendada arriba.
        val first = if (choice.primary == PrimaryOption.OTHER) other.root else suitcase.root
        val second = if (first === other.root) suitcase.root else other.root
        if (container.getChildAt(0) !== first) {
            container.removeView(first)
            container.removeView(second)
            container.addView(first)
            container.addView(second)
        }
        (second.layoutParams as LinearLayout.LayoutParams).topMargin = (10 * context.resources.displayMetrics.density).toInt()
        (first.layoutParams as LinearLayout.LayoutParams).topMargin = 0
        suitcase.root.setOnClickListener {
            connectSuitcase(activity, runtime, choice)
            after()
        }
        other.root.setOnClickListener {
            activity.startActivity(WifiPanel.intent())
            after()
        }
    }

    private fun style(row: ItemConnectionOptionBinding, primary: Boolean) {
        val context = row.root.context
        row.root.setBackgroundResource(if (primary) R.drawable.conn_option_primary else R.drawable.conn_option)
        row.optionIcon.imageTintList = ContextCompat.getColorStateList(context, if (primary) R.color.primary else R.color.text2)
    }

    /**
     * La opción B: la app no se conecta sola. Si Android todavía no guardó la
     * red, se le pide guardarla (su ventana «¿Guardar esta red?»); si ya la
     * tiene, se abre la lista de Wi-Fi y se avisa cuál tocar, sin clave.
     */
    fun connectSuitcase(activity: Activity, runtime: TotemRuntime, choice: ConnectionChoice = choice(runtime)) {
        val config = runtime.config
        val ssid = config.suitcaseSsid.trim()
        when (choice.suitcase) {
            SuitcaseState.NOT_CONFIGURED -> {
                Toast.makeText(activity, R.string.conn_need_config, Toast.LENGTH_LONG).show()
                return
            }
            SuitcaseState.CURRENT -> return
            else -> Unit
        }
        if (!config.suitcaseSavedInAndroid) {
            val save = SuitcaseWifi.saveIntent(ssid, config.suitcasePassword)
            if (save != null) {
                try {
                    activity.startActivity(save)
                    return
                } catch (_: ActivityNotFoundException) {
                    // Sin la ventana de guardar: queda la sugerencia y la lista.
                }
            }
            SuitcaseWifi.suggest(activity, ssid, config.suitcasePassword)
        }
        activity.startActivity(WifiPanel.intent())
        Toast.makeText(activity, activity.getString(R.string.conn_tap_hint, ssid), Toast.LENGTH_LONG).show()
    }
}

/**
 * El cartel de conexión, arriba de toda la pantalla: qué pasa con internet,
 * las dos opciones, «Probar conexión» y cerrar. Se actualiza solo cada
 * segundo mientras está a la vista (la conexión cambia mientras se elige).
 * [fromPanel]: se abrió tocando el Wi-Fi del panel lateral, y el botón de
 * cerrar dice «Cerrar» en vez de «Ahora no».
 */
class ConnectionChooser private constructor(
    private val activity: Activity,
    private val runtime: TotemRuntime,
    private val binding: DialogConnectionBinding,
) {
    val showing: Boolean get() = binding.root.parent != null

    private val refresh = object : Runnable {
        override fun run() {
            if (!showing) return
            render()
            binding.root.postDelayed(this, REFRESH_MS)
        }
    }

    fun dismiss() {
        binding.root.removeCallbacks(refresh)
        (binding.root.parent as? ViewGroup)?.removeView(binding.root)
    }

    private fun render() {
        val choice = ConnectionOptions.choice(runtime)
        val context = binding.root.context
        binding.connTitle.text = choice.title.resolve(context)
        binding.connBody.text = choice.body.resolve(context)
        val online = choice.case == ConnectionCase.ONLINE
        binding.connIcon.setImageResource(if (online) R.drawable.ic_wifi else R.drawable.ic_wifi_off)
        binding.connIcon.setBackgroundResource(if (online) R.drawable.panel_icon_box else R.drawable.offline_badge)
        binding.connIcon.imageTintList = ContextCompat.getColorStateList(context, if (online) R.color.ok else R.color.warn)
        ConnectionOptions.bind(activity, runtime, binding.connOptions, binding.connSuitcase, binding.connOther, choice, ::dismiss)
    }

    companion object {
        private const val REFRESH_MS = 1_000L

        fun show(activity: Activity, runtime: TotemRuntime, fromPanel: Boolean): ConnectionChooser {
            val content = activity.findViewById<FrameLayout>(android.R.id.content)
            val binding = DialogConnectionBinding.inflate(LayoutInflater.from(UiScale.wrap(activity)), content, false)
            val chooser = ConnectionChooser(activity, runtime, binding)
            binding.connClose.setText(if (fromPanel) R.string.conn_close else R.string.conn_later)
            binding.connClose.setOnClickListener { chooser.dismiss() }
            binding.root.setOnClickListener { chooser.dismiss() }
            binding.connTest.setOnClickListener { ConnectionTestDialog.show(activity, runtime, startNow = true) }
            chooser.render()
            content.addView(binding.root)
            binding.root.postDelayed(chooser.refresh, REFRESH_MS)
            return chooser
        }
    }
}

/** «Probar conexión» encima de cualquier pantalla, sin pasar por el PIN. */
class ConnectionTestDialog private constructor(private val binding: DialogConnectionTestBinding) {
    private var panel: ConnectionTestPanel? = null

    fun dismiss() {
        panel?.stop()
        (binding.root.parent as? ViewGroup)?.removeView(binding.root)
    }

    companion object {
        fun show(activity: Activity, runtime: TotemRuntime, startNow: Boolean): ConnectionTestDialog {
            val content = activity.findViewById<FrameLayout>(android.R.id.content)
            val binding = DialogConnectionTestBinding.inflate(LayoutInflater.from(UiScale.wrap(activity)), content, false)
            val dialog = ConnectionTestDialog(binding)
            val panel = ConnectionTestPanel(activity, binding.testPanel, runtime)
            dialog.panel = panel
            binding.testClose.setOnClickListener { dialog.dismiss() }
            // Tocar afuera no la cierra mientras mide: se perdería la prueba.
            binding.root.setOnClickListener { if (!panel.running) dialog.dismiss() }
            content.addView(binding.root)
            if (startNow) panel.start()
            return dialog
        }
    }
}

/**
 * Cuándo aparece el cartel solo, sin tocar nada: después de unos segundos
 * sin internet ([NoWifiPrompt]), una vez por apertura de la pantalla, y se
 * va solo cuando vuelve internet. Lo usan Inicio y el kiosco.
 */
class ConnectionPrompt(private val activity: Activity, private val runtime: () -> TotemRuntime) {
    private val prompt = NoWifiPrompt()
    private var chooser: ConnectionChooser? = null

    val showing: Boolean get() = chooser?.showing == true

    fun start() {
        prompt.restart()
    }

    fun stop() {
        chooser?.dismiss()
        chooser = null
    }

    /** [online]: Wi-Fi con internet. [blocked]: hay otra cosa arriba y el cartel espera. Devuelve si lo mostró. */
    fun update(online: Boolean, blocked: Boolean): Boolean =
        when (prompt.next(SystemClock.elapsedRealtime(), online, showing, blocked)) {
            NoWifiPrompt.Step.SHOW -> {
                chooser = ConnectionChooser.show(activity, runtime(), fromPanel = false)
                true
            }
            NoWifiPrompt.Step.HIDE -> {
                stop()
                false
            }
            NoWifiPrompt.Step.NOTHING -> false
        }
}
