// SPDX-License-Identifier: GPL-3.0-or-later
package com.guardiavirtual.berrymed.ui

import android.app.Activity
import android.app.Application
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.Window
import android.webkit.WebView
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sin

/**
 * El «pic» al tocar un botón, en todas las pantallas. El sonido de toque de
 * Android no sirve en la maleta: sale por los auriculares del jack (los del
 * estetoscopio) y quien toca la tablet no lo oye. Éste se arma acá, sin
 * archivo, y sale siempre por el parlante de la tablet.
 *
 * Suena al levantar el dedo de algo que se puede tocar (un botón, una tarjeta,
 * un segmento), no al deslizar ni al tocar el fondo. En el kiosco se le
 * pregunta a la página qué hay debajo del dedo, sin darle a la página ningún
 * método de la app (ver [KioskMark]). Los diálogos tienen su propia ventana y
 * no pasan por acá.
 */
object TouchSound {
    private const val RATE = 48_000
    private const val TONE_HZ = 1_900.0
    private const val LENGTH_MS = 28
    private const val DECAY = 9.0
    private const val VOLUME = 0.6

    /** Lo más que puede durar un toque para contar como toque y no como apretar largo. */
    private const val MAX_TAP_MS = 600L

    private var track: AudioTrack? = null
    private var worker: Handler? = null

    /** Si el gesto fue un toque: corto y sin moverse más que [slop]. Sin Android. */
    fun isTap(dx: Float, dy: Float, millis: Long, slop: Int): Boolean =
        millis <= MAX_TAP_MS && abs(dx) <= slop && abs(dy) <= slop

    /** El «pic»: un tono corto que se apaga solo, en PCM de 16 bits. Sin Android. */
    fun samples(): ShortArray {
        val count = RATE * LENGTH_MS / 1000
        return ShortArray(count) { i ->
            val t = i.toDouble() / count
            val wave = sin(2 * PI * TONE_HZ * i / RATE) * exp(-DECAY * t)
            (wave * VOLUME * Short.MAX_VALUE).toInt().toShort()
        }
    }

    fun install(app: Application) {
        val thread = HandlerThread("berry-touch-sound").apply { start() }
        worker = Handler(thread.looper).also { it.post { prepare(app) } }
        app.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityCreated(activity: Activity, state: Bundle?) = Unit
            override fun onActivityPostCreated(activity: Activity, state: Bundle?) {
                val window = activity.window
                val current = window.callback
                if (current !is Tap) window.callback = Tap(current, window)
            }
            override fun onActivityStarted(activity: Activity) = Unit
            override fun onActivityResumed(activity: Activity) = Unit
            override fun onActivityPaused(activity: Activity) = Unit
            override fun onActivityStopped(activity: Activity) = Unit
            override fun onActivitySaveInstanceState(activity: Activity, state: Bundle) = Unit
            override fun onActivityDestroyed(activity: Activity) = Unit
        })
    }

    private fun prepare(context: Context) {
        try {
            val data = samples()
            val built = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build(),
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(RATE)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build(),
                )
                .setTransferMode(AudioTrack.MODE_STATIC)
                .setBufferSizeInBytes(data.size * 2)
                .build()
            built.write(data, 0, data.size)
            val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
                .firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
                ?.let(built::setPreferredDevice)
            track = built
        } catch (_: Exception) {
            track = null
        }
    }

    /** Suena una vez; si todavía sonaba el anterior, lo corta y empieza de nuevo. */
    fun play() {
        worker?.post {
            val ready = track ?: return@post
            try {
                if (ready.playState == AudioTrack.PLAYSTATE_PLAYING) ready.stop()
                ready.reloadStaticData()
                ready.play()
            } catch (_: Exception) {
                // Sin sonido de toque no se pierde nada.
            }
        }
    }

    /** Mira cada toque de la ventana sin cambiarlo: sólo decide si suena. */
    private class Tap(private val base: Window.Callback, private val window: Window) : Window.Callback by base {
        private val slop = ViewConfiguration.get(window.context).scaledTouchSlop
        private var downX = 0f
        private var downY = 0f

        override fun dispatchTouchEvent(event: MotionEvent): Boolean {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.rawX
                    downY = event.rawY
                }
                MotionEvent.ACTION_UP ->
                    if (isTap(event.rawX - downX, event.rawY - downY, event.eventTime - event.downTime, slop)) {
                        touched(event.rawX.toInt(), event.rawY.toInt())
                    }
            }
            return base.dispatchTouchEvent(event)
        }

        // Los que la interfaz trae resueltos no se delegan solos.
        override fun onPointerCaptureChanged(hasCapture: Boolean) = base.onPointerCaptureChanged(hasCapture)

        private fun touched(x: Int, y: Int) {
            val target = pressable(window.decorView, x, y) ?: return
            if (target is WebView) askPage(target, x, y) else play()
        }

        /** Lo más adentro que hay bajo el dedo y, desde ahí hacia afuera, lo primero que se puede tocar. */
        private fun pressable(root: View, x: Int, y: Int): View? {
            var view: View? = deepest(root, x, y)
            while (view != null) {
                if (view is WebView) return view
                if (view.isClickable && view.isEnabled && view.hasOnClickListeners()) return view
                view = view.parent as? View
            }
            return null
        }

        private fun deepest(view: View, x: Int, y: Int): View? {
            if (view.visibility != View.VISIBLE) return null
            val at = IntArray(2)
            view.getLocationOnScreen(at)
            if (x < at[0] || y < at[1] || x >= at[0] + view.width || y >= at[1] + view.height) return null
            if (view is ViewGroup && view !is WebView) {
                for (i in view.childCount - 1 downTo 0) deepest(view.getChildAt(i), x, y)?.let { return it }
            }
            return view
        }

        /** En la página del kiosco: suena si bajo el dedo hay un botón, un enlace o un campo. */
        private fun askPage(web: WebView, x: Int, y: Int) {
            val at = IntArray(2)
            web.getLocationOnScreen(at)
            val script = "(function(){var r=window.devicePixelRatio||1;" +
                "var e=document.elementFromPoint(${x - at[0]}/r,${y - at[1]}/r);" +
                "return !!(e&&e.closest('button,a,input,select,textarea,label,summary,[role=button],[role=tab],[role=link],[onclick]'));})()"
            web.evaluateJavascript(script) { answer -> if (answer == "true") play() }
        }
    }
}
