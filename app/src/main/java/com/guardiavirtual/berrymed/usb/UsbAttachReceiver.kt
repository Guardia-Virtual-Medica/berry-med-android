// SPDX-License-Identifier: GPL-3.0-or-later
package com.guardiavirtual.berrymed.usb

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import com.guardiavirtual.berrymed.BerryMedApp
import com.guardiavirtual.berrymed.service.MonitorService
import com.guardiavirtual.berrymed.service.TotemRuntime

class UsbAttachReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action == UsbManager.ACTION_USB_DEVICE_DETACHED) {
            IntentCompat.getParcelableExtra(intent, UsbManager.EXTRA_DEVICE, UsbDevice::class.java)
                ?.let { (context.applicationContext as BerryMedApp).runtime.onUsbDetached(it) }
        }
        // Desde segundo plano Android puede negar el arranque si la app no está
        // excluida de la optimización de batería. No es motivo para cerrar la app.
        try {
            ContextCompat.startForegroundService(context, Intent(context, MonitorService::class.java))
        } catch (error: Exception) {
            Log.w(TotemRuntime.TAG, "[USB] No se pudo arrancar el servicio al conectar un dispositivo: $error")
        }
    }
}
