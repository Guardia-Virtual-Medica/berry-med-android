// SPDX-License-Identifier: GPL-3.0-or-later
package com.guardiavirtual.berrymed.ui.status

import android.app.Activity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.core.content.ContextCompat
import com.guardiavirtual.berrymed.R
import com.guardiavirtual.berrymed.databinding.DialogBatteryAlertBinding
import com.guardiavirtual.berrymed.i18n.resolve
import com.guardiavirtual.berrymed.service.BatteryAlertKind
import com.guardiavirtual.berrymed.service.BatteryView
import com.guardiavirtual.berrymed.service.TotemRuntime
import com.guardiavirtual.berrymed.ui.UiScale

/**
 * Los avisos de batería del maletín (plan 20): con 25 % uno naranja, que se
 * cierra con «Entendido» o tocando fuera; con 10 % (o si la batería lo pide)
 * uno rojo, que sólo se cierra con «Entendido» y vuelve cada cinco minutos.
 * Al enchufar el cargador se cierran solos. Las pantallas llaman a [check]
 * en su refresco; cuándo avisar lo decide [com.guardiavirtual.berrymed.service.BatteryAlerts],
 * que vive en el runtime.
 */
object BatteryNotice {
    fun check(activity: Activity, runtime: TotemRuntime) {
        val view = runtime.batteryView()
        val step = runtime.batteryAlerts.next(view, System.nanoTime())
        if (step.close) dismiss(activity)
        val kind = step.show ?: return
        dismiss(activity)
        show(activity, kind, view)
    }

    private fun dismiss(activity: Activity) {
        val content = activity.findViewById<FrameLayout>(android.R.id.content) ?: return
        content.findViewWithTag<View>(TAG)?.let { content.removeView(it) }
    }

    private fun show(activity: Activity, kind: BatteryAlertKind, view: BatteryView) {
        val content = activity.findViewById<FrameLayout>(android.R.id.content) ?: return
        val context = UiScale.wrap(activity)
        val binding = DialogBatteryAlertBinding.inflate(LayoutInflater.from(context), content, false)
        val critical = kind == BatteryAlertKind.CRITICAL
        val soc = view.soc ?: 0
        val (title, body) = when {
            view.sleep -> Pair(R.string.battery_alert_empty_title, context.getString(R.string.battery_alert_empty_body))
            critical -> Pair(R.string.battery_alert_critical_title, context.getString(R.string.battery_alert_critical_body, soc))
            else -> Pair(R.string.battery_alert_low_title, context.getString(R.string.battery_alert_low_body, soc))
        }
        val accent = ContextCompat.getColor(context, if (critical) R.color.alarmText else R.color.warn)
        binding.batteryAlertTitle.setText(title)
        binding.batteryAlertTitle.setTextColor(accent)
        binding.batteryAlertBody.text = body
        val minutes = view.minutesToEmpty?.takeIf { it > 0 }
        binding.batteryAlertTime.visibility = if (minutes == null) View.GONE else View.VISIBLE
        if (minutes != null) {
            binding.batteryAlertTime.text = context.getString(
                R.string.battery_alert_time,
                StatusPanelUi.duration(minutes).resolve(context),
            )
        }
        binding.batteryAlertBox.setBackgroundResource(if (critical) R.drawable.status_icon_box_alarm else R.drawable.panel_icon_box)
        binding.batteryAlertIcon.setColors(accent, accent)
        binding.batteryAlertIcon.setLevel(view.soc)
        binding.root.tag = TAG
        binding.batteryAlertOk.setOnClickListener { content.removeView(binding.root) }
        // El naranja se va tocando fuera; el rojo pide «Entendido».
        if (!critical) binding.root.setOnClickListener { content.removeView(binding.root) }
        content.addView(binding.root)
    }

    private const val TAG = "battery-alert"
}
