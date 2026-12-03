// SPDX-License-Identifier: GPL-3.0-or-later
package com.guardiavirtual.berrymed.ui.status

import android.app.Activity
import android.view.Gravity
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.guardiavirtual.berrymed.R
import com.guardiavirtual.berrymed.service.TotemRuntime
import com.guardiavirtual.berrymed.ui.UiScale

/**
 * El cartelito de arriba «Conectado al Internet del maletín»: aparece de a
 * poco, queda [SHOWN_MS] y se va solo. No se toca ni tapa nada que importe.
 * Las pantallas llaman a [check] en su refresco; cuándo avisar lo decide
 * [SuitcaseJoin], que vive en el runtime.
 */
object ConnectionNotice {
    private const val SHOWN_MS = 3_000L
    private const val FADE_MS = 220L

    fun check(activity: Activity, runtime: TotemRuntime) {
        if (runtime.suitcaseJoin.next(runtime.wifiState, runtime.config.suitcaseSsid)) {
            show(activity, activity.getString(R.string.conn_joined_suitcase))
        }
    }

    private fun show(activity: Activity, text: String) {
        val content = activity.findViewById<FrameLayout>(android.R.id.content) ?: return
        val context = UiScale.wrap(activity)
        val density = context.resources.displayMetrics.density
        val notice = TextView(context).apply {
            this.text = text
            textSize = 17f
            gravity = Gravity.CENTER_VERTICAL
            setTextColor(ContextCompat.getColor(context, R.color.text))
            setBackgroundResource(R.drawable.panel_card)
            elevation = 8 * density
            val icon = ContextCompat.getDrawable(context, R.drawable.ic_suitcase)?.mutate()
            icon?.setTint(ContextCompat.getColor(context, R.color.ok))
            setCompoundDrawablesRelativeWithIntrinsicBounds(icon, null, null, null)
            compoundDrawablePadding = (10 * density).toInt()
            val padH = (20 * density).toInt()
            val padV = (12 * density).toInt()
            setPadding(padH, padV, padH, padV)
            alpha = 0f
            isClickable = false
            isFocusable = false
        }
        val params = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.TOP or Gravity.CENTER_HORIZONTAL,
        ).apply { topMargin = (20 * density).toInt() }
        content.addView(notice, params)
        notice.animate().alpha(1f).setDuration(FADE_MS).withEndAction {
            notice.animate().alpha(0f).setStartDelay(SHOWN_MS).setDuration(FADE_MS).withEndAction {
                (notice.parent as? ViewGroup)?.removeView(notice)
            }.start()
        }.start()
    }
}
