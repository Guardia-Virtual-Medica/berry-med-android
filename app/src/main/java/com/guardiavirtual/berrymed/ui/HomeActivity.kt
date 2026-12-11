// SPDX-License-Identifier: GPL-3.0-or-later
package com.guardiavirtual.berrymed.ui

import android.app.ActivityOptions
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.media.AudioManager
import android.os.Bundle
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.guardiavirtual.berrymed.BerryMedApp
import com.guardiavirtual.berrymed.R
import com.guardiavirtual.berrymed.config.PinCheck
import com.guardiavirtual.berrymed.config.checkPin
import com.guardiavirtual.berrymed.databinding.ActivityHomeBinding
import com.guardiavirtual.berrymed.i18n.AppLocale
import com.guardiavirtual.berrymed.i18n.LanguageSwitch
import com.guardiavirtual.berrymed.i18n.resolve
import com.guardiavirtual.berrymed.service.MonitorService
import com.guardiavirtual.berrymed.ui.status.BatteryNotice
import com.guardiavirtual.berrymed.ui.status.PanelMode
import com.guardiavirtual.berrymed.ui.status.ConnectionNotice
import com.guardiavirtual.berrymed.ui.status.ConnectionPrompt
import com.guardiavirtual.berrymed.ui.status.StatusPanelActions
import com.guardiavirtual.berrymed.ui.status.StatusPanelUi

/**
 * Inicio: el distribuidor de la tablet, con tres cards. Es la pantalla de
 * inicio de Android (HOME) y la del ícono de Berry Med, y adonde vuelve todo:
 * Finalizar y atrás del Panel Local, atrás de la configuración y la casita
 * del panel lateral.
 *
 * - ONDOCTOR365 abre el kiosco; sin la URL configurada, pide el PIN y abre la configuración.
 * - Panel Local abre el Panel Local, sin PIN.
 * - Configuración pide el PIN (el único de la app) y abre la pantalla técnica ([MainActivity]).
 *
 * Arriba a la derecha, el idioma de la app ([LanguageDialog]); con una
 * consulta en curso no se cambia ([LanguageSwitch]).
 */
class HomeActivity : AppCompatActivity() {
    private lateinit var binding: ActivityHomeBinding
    private val permissions = AppPermissionAsker(this)

    /** Qué se abre al aceptar el PIN: la configuración, con el formulario abierto o no. */
    private var afterPin: Intent? = null

    /**
     * El cartel de conexión al abrir la app sin internet: una vez por
     * apertura de la app, y otra vez sólo si hubo internet y se volvió a
     * perder (ver [TotemRuntime.launchConnectionAsked]).
     */
    private val connection = ConnectionPrompt(this) { runtime() }

    /** El selector de idioma, si está abierto: se cierra si empieza una consulta. */
    private var languageDialog: LanguageDialog? = null

    /** El panel lateral se refresca cada medio segundo mientras Inicio se ve. */
    private val statusTick = object : Runnable {
        override fun run() {
            renderStatus()
            binding.statusPanel.postDelayed(this, STATUS_MS)
        }
    }

    /** Atrás cierra el PIN; con el PIN cerrado no hace nada: Inicio es la pantalla de inicio. */
    private val back = object : OnBackPressedCallback(true) {
        override fun handleOnBackPressed() {
            if (binding.pinLayer.visibility == View.VISIBLE) showPin(null)
        }
    }

    /** Toda la pantalla a la escala de diseño: ver [UiScale]. */
    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(UiScale.scaled(AppLocale.wrap(newBase)))
    }

    private var nightMask = 0
    private var started = false
    private var staleColors = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        nightMask = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
        // Android 12 o menos: sin idioma elegido, español (en 13 o más lo fija BerryMedApp).
        AppLocale.ensureChosen()
        // Los botones físicos mueven el volumen de medios, el mismo de la barra del panel lateral.
        volumeControlStream = AudioManager.STREAM_MUSIC
        binding = ActivityHomeBinding.inflate(layoutInflater)
        setContentView(binding.root)
        binding.homeRoot.padForSystemBars()
        SoftSwitch.arrive(this)
        setUpStatusPanel()
        ContextCompat.startForegroundService(this, Intent(this, MonitorService::class.java))
        // Cámara, micrófono, ubicación y notificaciones: todos juntos al abrir, como en el kiosco.
        permissions.askMissingOnOpen()
        onBackPressedDispatcher.addCallback(this, back)

        binding.homeOndoctor.setOnClickListener { openOndoctor() }
        binding.homeLocal.setOnClickListener { startActivity(Intent(this, LocalPanelActivity::class.java)) }
        binding.homeConfig.setOnClickListener { showPin(Intent(this, MainActivity::class.java)) }
        val language = AppLocale.current()
        binding.languageButton.setText(language.nativeName)
        binding.languageButton.contentDescription = getString(R.string.language_button, getString(language.nativeName))
        binding.languageButton.setOnClickListener { pickLanguage() }
        binding.contrastButton.setOnClickListener { SoftSwitch.run(this, skeleton()) { UiMode.toggle(this) } }
        // El dibujo es a dónde lleva: la luna pasa a oscuro, el sol a claro.
        binding.contrastButton.setIconResource(if (UiMode.isLight(this)) R.drawable.ic_mode_moon else R.drawable.ic_mode_sun)
        binding.contrastButton.contentDescription =
            getString(if (UiMode.isLight(this)) R.string.local_mode_dark else R.string.local_mode_light)

        binding.pinLayer.setOnClickListener { showPin(null) }
        binding.pinBackButton.setOnClickListener { showPin(null) }
        binding.pinEnterButton.setOnClickListener { tryPin() }
        // El teclado propio del PIN: sólo números.
        binding.pinInput.showSoftInputOnFocus = false
        listOf(
            binding.pinKey0, binding.pinKey1, binding.pinKey2, binding.pinKey3, binding.pinKey4,
            binding.pinKey5, binding.pinKey6, binding.pinKey7, binding.pinKey8, binding.pinKey9,
        ).forEachIndexed { digit, key ->
            // Los dígitos del 0 al 9 en cualquier idioma, como los del formulario.
            key.text = String.format(java.util.Locale.ROOT, "%d", digit)
            key.setOnClickListener { typePin(digit) }
        }
        binding.pinDelete.setOnClickListener { erasePin() }
        binding.pinInput.setOnEditorActionListener { _, action, _ ->
            if (action == EditorInfo.IME_ACTION_DONE) {
                tryPin()
                true
            } else {
                false
            }
        }
    }

    /**
     * Claro u oscuro cambió. Con Inicio a la vista se rearma ya, con los
     * colores nuevos. Si está por detrás (el botón se tocó en el Panel Local)
     * se rearma recién al volver: el manifest pide `uiMode` para que Android
     * no lo haga en el momento, que demoraba el cambio de la pantalla que sí
     * se está mirando.
     */
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        val night = newConfig.uiMode and Configuration.UI_MODE_NIGHT_MASK
        if (night == nightMask) return
        nightMask = night
        if (started) recreate() else staleColors = true
    }

    override fun onStart() {
        super.onStart()
        started = true
        if (staleColors) {
            staleColors = false
            recreate()
        }
        // Abierto o en el riel, como se dejó en el kiosco o en el Panel Local.
        binding.statusPanel.setOpen(runtime().statusPanelOpen)
        binding.statusPanel.removeCallbacks(statusTick)
        connection.start()
        statusTick.run()
    }

    /** A pantalla completa, como el kiosco y el Panel Local: las barras salen deslizando desde el borde. */
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideSystemBars()
    }

    private fun hideSystemBars() {
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller.hide(WindowInsetsCompat.Type.systemBars())
    }

    override fun onResume() {
        super.onResume()
        renderOndoctor()
    }

    override fun onStop() {
        started = false
        // Al volver, Inicio está limpio: sin el PIN abierto ni a medio escribir.
        showPin(null)
        connection.stop()
        binding.statusPanel.removeCallbacks(statusTick)
        super.onStop()
    }

    private fun runtime() = (application as BerryMedApp).runtime

    /** La silueta de Inicio para la tapa de [SoftSwitch]: las tres tarjetas, el título, los botones y el panel lateral. */
    private fun skeleton(): Skeleton = Skeleton.of(
        binding.homeRoot,
        cards = listOf(binding.homeOndoctor, binding.homeLocal, binding.homeConfig),
        blocks = listOf(binding.statusPanel, binding.pinLayer),
    )

    /** Wi-Fi, dispositivos y sonido, como en las otras pantallas; sin Modo ni casita: es Inicio. */
    private fun setUpStatusPanel() {
        val panel = binding.statusPanel
        panel.onToggle = { open -> runtime().statusPanelOpen = open }
        panel.onAudioChoice = { choice -> runtime().setCallAudioOutput(choice) }
        panel.onAction = { action -> StatusPanelActions.handle(this, runtime(), permissions, action) }
    }

    private fun renderStatus() {
        val snapshot = runtime().statusSnapshot()
        binding.statusPanel.render(StatusPanelUi.build(snapshot, PanelMode.HOME))
        renderLanguage(LanguageSwitch.blocked(snapshot.sessionActive, snapshot.teleInRoom) != null)
        askConnection(online = snapshot.wifi.connected && snapshot.wifi.validated)
        ConnectionNotice.check(this, runtime())
        BatteryNotice.check(this, runtime())
    }

    /** Sin internet, el cartel: el Internet del maletín, otra red o «Ahora no». No arriba del PIN ni del idioma. */
    private fun askConnection(online: Boolean) {
        val runtime = runtime()
        if (online) runtime.launchConnectionAsked = false
        val blocked = runtime.launchConnectionAsked ||
            binding.pinLayer.visibility == View.VISIBLE ||
            languageDialog?.showing == true
        if (connection.update(online, blocked)) runtime.launchConnectionAsked = true
    }

    /** Con una consulta en curso el botón de idioma se deshabilita y el motivo queda a la vista. */
    private fun renderLanguage(blocked: Boolean) {
        binding.languageButton.isEnabled = !blocked
        binding.languageBlocked.visibility = if (blocked) View.VISIBLE else View.GONE
        if (blocked) {
            languageDialog?.dismiss()
            languageDialog = null
        }
    }

    /**
     * El idioma de la app. Android recrea las pantallas abiertas con los textos
     * nuevos; por eso, con una consulta en curso, no se cambia: el kiosco
     * recargaría la web y se cortaría la videollamada.
     */
    private fun pickLanguage() {
        val snapshot = runtime().statusSnapshot()
        val blocked = LanguageSwitch.blocked(snapshot.sessionActive, snapshot.teleInRoom)
        if (blocked != null) {
            renderLanguage(true)
            binding.languageButton.announceForAccessibility(blocked.resolve(this))
            return
        }
        languageDialog?.dismiss()
        languageDialog = LanguageDialog.show(this, AppLocale.current()) { picked ->
            languageDialog = null
            val now = runtime().statusSnapshot()
            if (picked != AppLocale.current() && LanguageSwitch.blocked(now.sessionActive, now.teleInRoom) == null) {
                SoftSwitch.run(this, skeleton()) { AppLocale.set(picked) }
            }
        }
    }

    private fun kioskTarget(): HomeTarget {
        val runtime = runtime()
        return HomeTarget.of(runtime.configLoaded, runtime.config.kioskUrl)
    }

    /** Sin la URL del kiosco, la card lo dice. Con la configuración sin leer todavía, como siempre. */
    private fun renderOndoctor() {
        val missing = kioskTarget() == HomeTarget.SETTINGS
        binding.homeOndoctorBody.setText(if (missing) R.string.home_ondoctor_missing else R.string.home_ondoctor_body)
        binding.homeOndoctorBody.setTextColor(getColor(if (missing) R.color.warn else R.color.body))
    }

    private fun openOndoctor() {
        if (kioskTarget() == HomeTarget.SETTINGS) {
            showPin(Intent(this, MainActivity::class.java).putExtra(MainActivity.EXTRA_OPEN_CONFIG, true))
        } else {
            startActivity(Intent(this, KioskActivity::class.java))
        }
    }

    /** Abre el PIN para abrir [then] después, o lo cierra con null. */
    private fun showPin(then: Intent?) {
        afterPin = then
        binding.pinInput.setText("")
        binding.pinMessage.text = ""
        val open = then != null
        binding.pinMessage.setTextColor(getColor(R.color.warn))
        setPinKeysEnabled(true)
        binding.pinLayer.visibility = if (open) View.VISIBLE else View.GONE
        // El teclado de Android no aparece: el PIN tiene el suyo, sólo con números.
        getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(binding.pinInput.windowToken, 0)
        if (open) binding.pinInput.requestFocus()
    }

    private fun typePin(digit: Int) {
        val now = binding.pinInput.text?.toString().orEmpty()
        if (now.length >= PIN_MAX) return
        binding.pinMessage.text = ""
        binding.pinInput.setText(String.format(java.util.Locale.ROOT, "%s%d", now, digit))
        binding.pinInput.setSelection(binding.pinInput.length())
    }

    private fun erasePin() {
        val now = binding.pinInput.text?.toString().orEmpty()
        if (now.isEmpty()) return
        binding.pinInput.setText(now.dropLast(1))
        binding.pinInput.setSelection(binding.pinInput.length())
    }

    private fun tryPin() {
        val runtime = runtime()
        val wrong = when (checkPin(binding.pinInput.text?.toString(), runtime.config.localPanelPin, runtime.configLoaded)) {
            PinCheck.ACCEPTED -> null
            PinCheck.WRONG -> R.string.local_pin_wrong
            PinCheck.LOADING -> R.string.local_pin_loading
        }
        if (wrong != null) {
            binding.pinInput.setText("")
            binding.pinMessage.setText(wrong)
            return
        }
        val target = afterPin ?: return
        afterPin = null
        // El PIN queda a la vista, diciendo que abre, y Configuración entra de a poco encima:
        // nunca se vuelven a ver las tarjetas en el medio. Se limpia en onStop, ya tapado.
        binding.pinMessage.setTextColor(getColor(R.color.muted))
        binding.pinMessage.setText(R.string.home_pin_opening)
        setPinKeysEnabled(false)
        val options = ActivityOptions.makeCustomAnimation(this, R.anim.config_enter, R.anim.hold)
        startActivity(target, options.toBundle())
    }

    private fun setPinKeysEnabled(enabled: Boolean) {
        val keys = binding.pinKeypad.touchables + listOf(binding.pinEnterButton, binding.pinBackButton)
        keys.forEach { it.isEnabled = enabled }
    }

    private companion object {
        const val STATUS_MS = 500L
        const val PIN_MAX = 12
    }
}
