// SPDX-License-Identifier: GPL-3.0-or-later
package com.guardiavirtual.berrymed.ui

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.text.Editable
import android.text.TextWatcher
import android.util.Log
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.view.ContextThemeWrapper
import android.view.View
import android.widget.PopupMenu
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.core.widget.TextViewCompat
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import com.guardiavirtual.berrymed.i18n.AppLocale
import com.guardiavirtual.berrymed.BerryMedApp
import com.guardiavirtual.berrymed.R
import com.guardiavirtual.berrymed.config.BerryConfig
import com.guardiavirtual.berrymed.config.CALL_AUDIO_HEADSET
import com.guardiavirtual.berrymed.config.CALL_AUDIO_SPEAKER
import com.guardiavirtual.berrymed.config.DEFAULT_HEADSET
import com.guardiavirtual.berrymed.config.DEFAULT_LOCAL_PIN
import com.guardiavirtual.berrymed.config.DEFAULT_STETHO_INPUT
import com.guardiavirtual.berrymed.config.Environment
import com.guardiavirtual.berrymed.config.buildMetricsUrl
import com.guardiavirtual.berrymed.config.defaultChannel
import com.guardiavirtual.berrymed.config.hasWebScheme
import com.guardiavirtual.berrymed.config.kioskUrlAccepted
import com.guardiavirtual.berrymed.config.ykushPortOrDefault
import com.guardiavirtual.berrymed.databinding.ActivityMainBinding
import com.guardiavirtual.berrymed.databinding.ItemKioskCheckBinding
import com.guardiavirtual.berrymed.i18n.resolve
import com.guardiavirtual.berrymed.service.ForegroundAccess
import com.guardiavirtual.berrymed.service.MonitorService
import com.guardiavirtual.berrymed.service.TotemRuntime
import com.guardiavirtual.berrymed.service.TotemState
import com.guardiavirtual.berrymed.ui.panel.Link
import com.guardiavirtual.berrymed.ui.panel.panelFormat
import kotlinx.coroutines.runBlocking
import kotlin.concurrent.thread

class MainActivity : AppCompatActivity() {
    private lateinit var binding: ActivityMainBinding
    private var step = 0
    private var filling = false
    /** La URL del kiosco guardada: "Abrir el kiosco" sólo con la del campo ya guardada. */
    private var savedKioskUrl = ""
    private val handler = Handler(Looper.getMainLooper())
    /** Atrás cierra la capa de configuración; sin la capa, vuelve a Inicio. */
    private val closeConfigOnBack = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() = showConfig(false)
    }
    private val permissions = AppPermissionAsker(this) { renderChecklist() }
    private val tick = object : Runnable {
        override fun run() {
            if (::binding.isInitialized) {
                render(runtime().state.value)
                // Los tipos del servicio cambian un rato después de promote: el paso los sigue.
                if (step == STEP_KIOSK) renderChecklist()
            }
            handler.postDelayed(this, 500)
        }
    }

    /** Toda la pantalla a la escala de diseño: ver [UiScale]. */
    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(UiScale.scaled(AppLocale.wrap(newBase)))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Los botones físicos mueven el volumen de medios, el mismo de la barra del panel lateral.
        volumeControlStream = AudioManager.STREAM_MUSIC
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        binding.root.padForSystemBars()
        ContextCompat.startForegroundService(this, Intent(this, MonitorService::class.java))
        permissions.askMissingOnOpen()
        showStep(0)
        // Va antes que closeConfigOnBack: con el formulario cerrado, atrás vuelve a Inicio.
        onBackPressedDispatcher.addCallback(
            this,
            object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() = goHome()
            },
        )
        onBackPressedDispatcher.addCallback(this, closeConfigOnBack)
        // La flecha es atrás; en el breadcrumb, Inicio vuelve a Inicio y Configuración cierra USB-config.
        binding.homeBack.setOnClickListener { onBackPressedDispatcher.onBackPressed() }
        binding.crumbHome.setOnClickListener { goHome() }
        binding.crumbConfig.setOnClickListener { showConfig(false) }
        if (intent.getBooleanExtra(EXTRA_OPEN_CONFIG, false)) showConfig(true)
        val watcher = object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = preview()
            override fun afterTextChanged(s: Editable?) = Unit
        }
        binding.apiUrl.addTextChangedListener(watcher)
        binding.totemId.addTextChangedListener(watcher)
        binding.totemId.addTextChangedListener(ChannelFollower())
        // "Abrir el kiosco" se habilita sólo con la URL del campo ya guardada.
        binding.kioskUrl.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = renderChecklist()
            override fun afterTextChanged(s: Editable?) = Unit
        })
        binding.environment.setOnCheckedStateChangeListener { _, _ ->
            if (!filling) applyEnvironment()
        }
        binding.nextButton.setOnClickListener { advance() }
        binding.backButton.setOnClickListener {
            clearMessage()
            showStep(step - 1)
        }
        stepLabels().forEachIndexed { index, label ->
            label.setOnClickListener {
                clearMessage()
                showStep(index)
            }
        }
        binding.saveButton.setOnClickListener { save() }
        binding.settingsButton.setOnClickListener { showSettingsMenu(it) }
        binding.usbButton.setOnClickListener { showConfig(true) }
        binding.testingButton.setOnClickListener { startActivity(Intent(this, TestingActivity::class.java)) }
        binding.networkButton.setOnClickListener { startActivity(Intent(this, NetworkActivity::class.java)) }
        binding.batteryButton.setOnClickListener { startActivity(Intent(this, BatteryActivity::class.java)) }
        binding.checkPermissions.action.setOnClickListener { askMediaPermissions() }
        binding.checkHome.action.setOnClickListener { openHomeSettings() }
        // El mismo pedido que "Evitar que se duerma" del menú de la ruedita.
        binding.checkBattery.action.setOnClickListener { askBatteryExemption() }
        // El puerto se enciende en Testing, como cualquier otro: no hay otro camino para eso.
        binding.checkOtoscope.action.setOnClickListener { startActivity(Intent(this, TestingActivity::class.java)) }
        binding.checkTotem.action.setOnClickListener { startActivity(Intent(this, KioskActivity::class.java)) }
        thread(name = "berry-config-load") {
            val saved = try {
                runBlocking { runtime().store.load() }
            } catch (error: Exception) {
                Log.e(TotemRuntime.TAG, "[CONFIG] No se pudo leer la configuración: $error")
                null
            }
            handler.post {
                savedKioskUrl = saved?.kioskUrl?.trim().orEmpty()
                fill(saved ?: BerryConfig())
                if (saved == null) {
                    // Sin leer lo guardado no se sabe cuándo fue: mejor nada que "nunca".
                    binding.lastUpdate.text = ""
                    binding.formMessage.setTextColor(getColor(R.color.test_fail))
                    binding.formMessage.setText(R.string.load_failed)
                }
                // Primera instalación: sin el identificador del tótem no hay nada que mostrar todavía.
                if (saved == null || saved.totemId.isBlank()) showConfig(true)
            }
        }
    }

    /** Otra pantalla manda a la configuración (el kiosco sin URL, por ejemplo): MainActivity es singleTask. */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.getBooleanExtra(EXTRA_OPEN_CONFIG, false)) showConfig(true)
    }

    /** La capa de configuración tapa el contenido de abajo de la cabecera. Cerrarla no guarda. */
    private fun goHome() {
        startActivity(Intent(this, HomeActivity::class.java))
        finish()
    }

    private fun showConfig(open: Boolean) {
        binding.configLayer.visibility = if (open) View.VISIBLE else View.GONE
        binding.mainContent.visibility = if (open) View.GONE else View.VISIBLE
        // El breadcrumb suma › USB-config, y Configuración pasa a tocarse para cerrarlo.
        binding.crumbUsbSeparator.visibility = binding.configLayer.visibility
        binding.crumbUsb.visibility = binding.configLayer.visibility
        binding.crumbConfig.isClickable = open
        binding.crumbConfig.setTextAppearance(if (open) R.style.Crumb_Link else R.style.Crumb)
        closeConfigOnBack.isEnabled = open
        if (!open) currentFocus?.clearFocus()
        if (open && step == STEP_KIOSK) renderChecklist()
    }

    override fun onStart() {
        super.onStart()
        handler.post(tick)
    }

    /** Con la pantalla adelante el servicio suma cámara y micrófono para la teleconsulta. */
    override fun onResume() {
        super.onResume()
        MonitorService.promote(this)
        // Al volver de Ajustes (app de inicio, batería, permisos) la lista muestra lo nuevo.
        renderChecklist()
    }

    /** "Dar permisos" del paso Kiosco: cámara y micrófono, los que falten. */
    private fun askMediaPermissions() {
        val missing = MEDIA_PERMISSIONS.filterNot(::granted)
        if (missing.isEmpty()) return renderChecklist()
        ActivityCompat.requestPermissions(this, missing.toTypedArray(), REQUEST_MEDIA)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        // Recién otorgados: el servicio los suma ahora, con la pantalla todavía adelante.
        MonitorService.promote(this)
        renderChecklist()
        if (requestCode != REQUEST_MEDIA || grantResults.isEmpty()) return
        // Negado y sin explicación pendiente: Android ya no muestra el diálogo
        // (se negó dos veces o "No volver a preguntar"). Sólo quedan los ajustes de la app.
        val blocked = permissions.indices.any { i ->
            grantResults.getOrNull(i) != PackageManager.PERMISSION_GRANTED &&
                !ActivityCompat.shouldShowRequestPermissionRationale(this, permissions[i])
        }
        if (blocked) openAppSettings()
    }

    private fun granted(permission: String): Boolean =
        ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED

    private fun openAppSettings() {
        try {
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
        } catch (_: ActivityNotFoundException) {
            startActivity(Intent(Settings.ACTION_SETTINGS))
        }
    }

    /** La lista de apps de inicio; algunas tablets no la tienen y queda Ajustes a secas. */
    private fun openHomeSettings() {
        try {
            startActivity(Intent(Settings.ACTION_HOME_SETTINGS))
        } catch (_: ActivityNotFoundException) {
            startActivity(Intent(Settings.ACTION_SETTINGS))
        }
    }

    /** La app que abre el botón de inicio. Con otra elegida, o sin elegir (el selector), no es Berry Med. */
    private fun berryMedIsHome(): Boolean {
        val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        val resolved = packageManager.resolveActivity(home, PackageManager.MATCH_DEFAULT_ONLY)
        return resolved?.activityInfo?.packageName == packageName
    }

    private fun ignoringBatteryOptimizations(): Boolean =
        getSystemService(PowerManager::class.java)?.isIgnoringBatteryOptimizations(packageName) == true

    /** Junta lo que dice Android y pinta la lista; qué está hecho lo decide [KioskChecklist]. */
    private fun renderChecklist() {
        if (!::binding.isInitialized) return
        val types = runtime().foregroundTypes
        val typed = binding.kioskUrl.text?.toString()?.trim().orEmpty()
        val input = KioskChecklistInput(
            cameraGranted = granted(Manifest.permission.CAMERA),
            microphoneGranted = granted(Manifest.permission.RECORD_AUDIO),
            berryMedIsHome = berryMedIsHome(),
            sdkInt = Build.VERSION.SDK_INT,
            serviceCamera = ForegroundAccess.hasCamera(types),
            serviceMicrophone = ForegroundAccess.hasMicrophone(types),
            ignoringBatteryOptimizations = ignoringBatteryOptimizations(),
            kioskUrlSaved = typed.isNotEmpty() && kioskUrlAccepted(typed) && typed == savedKioskUrl,
            otoscopePlugged = runtime().otoscopeProbe.usbDevice() != null,
            otoscopePermission = runtime().otoscopeProbe.usbReady(),
        )
        for (item in KioskChecklist.items(input)) {
            val done = item.done == true
            when (item.check) {
                KioskCheck.PERMISSIONS -> paintCheck(
                    binding.checkPermissions, item, R.string.check_permissions,
                    getString(if (done) R.string.check_permissions_done else R.string.check_permissions_missing),
                    R.string.check_permissions_action,
                )
                KioskCheck.HOME -> paintCheck(
                    binding.checkHome, item, R.string.check_home,
                    getString(if (done) R.string.check_home_done else R.string.check_home_missing),
                    R.string.check_home_action,
                )
                KioskCheck.SERVICE -> paintCheck(
                    binding.checkService, item, R.string.check_service,
                    getString(if (done) R.string.check_service_done else R.string.check_service_missing),
                    null,
                )
                KioskCheck.BATTERY -> paintCheck(
                    binding.checkBattery, item, R.string.check_battery,
                    getString(if (done) R.string.check_battery_done else R.string.check_battery_missing),
                    R.string.battery,
                )
                KioskCheck.OTOSCOPE_USB -> paintCheck(
                    binding.checkOtoscope, item, R.string.check_otoscope,
                    getString(
                        when (item.done) {
                            true -> R.string.check_otoscope_granted
                            false -> R.string.check_otoscope_missing
                            null -> R.string.check_otoscope_absent
                        },
                    ) + "\n" + getString(R.string.check_otoscope_detail),
                    R.string.check_otoscope_action,
                )
                KioskCheck.TOTEM -> paintCheck(
                    binding.checkTotem, item, R.string.check_totem,
                    if (item.actionEnabled) {
                        getString(R.string.check_totem_detail)
                    } else {
                        getString(R.string.check_totem_detail) + "\n" + getString(R.string.check_totem_needs_url)
                    },
                    R.string.check_totem_action,
                )
            }
        }
    }

    /** Verde hecho, ámbar falta; gris cuando Berry Med no lo puede saber. */
    private fun paintCheck(row: ItemKioskCheckBinding, item: KioskCheckItem, title: Int, detail: String, action: Int?) {
        val color = when (item.done) {
            true -> R.color.ok
            false -> R.color.warn
            null -> R.color.line3
        }
        row.dot.backgroundTintList = ColorStateList.valueOf(getColor(color))
        row.title.setText(title)
        row.detail.text = detail
        row.action.visibility = if (item.action && action != null) View.VISIBLE else View.GONE
        if (action != null) row.action.setText(action)
        row.action.isEnabled = item.actionEnabled
    }

    override fun onStop() {
        handler.removeCallbacks(tick)
        super.onStop()
    }

    private fun runtime() = (application as BerryMedApp).runtime

    /** La línea de la cabecera: cuándo se guardó USB-config, o que nunca. */
    private fun showLastUpdate(savedAt: Long) {
        binding.lastUpdate.text = if (savedAt > 0L) {
            getString(R.string.last_update, panelFormat().dateTime(savedAt))
        } else {
            getString(R.string.last_update_never)
        }
    }

    private fun fill(config: BerryConfig) {
        showLastUpdate(config.savedAt)
        filling = true
        select(binding.environment, ENVIRONMENT_VALUES, config.environment)
        binding.apiUrl.setText(config.apiBaseUrl)
        binding.totemId.setText(config.totemId)
        binding.pusherKey.setText(config.pusherKey)
        binding.pusherCluster.setText(config.pusherCluster, false)
        binding.channel.setText(config.publicChannel)
        binding.startEvent.setText(config.startEventName)
        binding.stopEvent.setText(config.stopEventName)
        binding.nibpTarget.setText(config.nibpTargetPressureMmhg)
        // Con dígitos de 0 a 9 en cualquier idioma: el campo se vuelve a leer como número al guardar.
        binding.ykushOtoscope.setText(String.format(java.util.Locale.ROOT, "%d", config.ykushOtoscopePort))
        binding.ykushStethoscope.setText(String.format(java.util.Locale.ROOT, "%d", config.ykushStethoscopePort))
        binding.ykushThermometer.setText(String.format(java.util.Locale.ROOT, "%d", config.ykushThermometerPort))
        binding.localPin.setText(config.localPanelPin)
        binding.stethoInputName.setText(config.stethoInputName)
        binding.headsetName.setText(config.headsetName)
        binding.kioskUrl.setText(config.kioskUrl)
        select(binding.callAudio, CALL_AUDIO_VALUES, config.callAudioOutput)
        select(binding.ecgGain, GAIN_VALUES, config.ecgGain)
        select(binding.ecgMode, MODE_VALUES, config.ecgMode)
        select(binding.respGain, GAIN_VALUES, config.respGain)
        select(binding.nibpMode, NIBP_VALUES, config.nibpMode)
        filling = false
        preview()
    }

    /** Al elegir un entorno se cargan sus valores; antes de guardar se pueden cambiar. */
    private fun applyEnvironment() {
        val environment = Environment.fromKey(value(binding.environment, ENVIRONMENT_VALUES))
        binding.apiUrl.setText(environment.apiBaseUrl)
        binding.pusherKey.setText(environment.pusherKey)
        binding.pusherCluster.setText(environment.pusherCluster, false)
    }

    /** El canal sigue al identificador del tótem mientras nadie lo haya cambiado a mano. */
    private inner class ChannelFollower : TextWatcher {
        private var previous = ""

        override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {
            previous = s?.toString().orEmpty()
        }

        override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit

        override fun afterTextChanged(s: Editable?) {
            if (filling) return
            val channel = binding.channel.text?.toString()?.trim().orEmpty()
            if (channel.isNotEmpty() && channel != defaultChannel(previous)) return
            binding.channel.setText(defaultChannel(s?.toString().orEmpty()))
        }
    }

    private fun advance() {
        val missing = missingField(step)
        if (missing != null) {
            binding.formMessage.setText(missing)
            binding.formMessage.setTextColor(getColor(R.color.test_fail))
            return
        }
        clearMessage()
        showStep(step + 1)
    }

    /** Las etiquetas de arriba, en el orden de los hijos de `steps`. */
    private fun stepLabels() = listOf(binding.stepDestination, binding.stepOrders, binding.stepDevice, binding.stepKiosk)

    /** El último paso sale de los hijos del `ViewFlipper`: sumar un paso no obliga a tocar los topes. */
    private fun lastStep() = binding.steps.childCount - 1

    private fun showStep(index: Int) {
        val last = lastStep()
        step = index.coerceIn(0, last)
        binding.steps.displayedChild = step
        binding.backButton.visibility = if (step == 0) View.GONE else View.VISIBLE
        binding.nextButton.visibility = if (step == last) View.GONE else View.VISIBLE
        binding.saveButton.visibility = if (step == last) View.VISIBLE else View.GONE
        if (step == STEP_KIOSK) renderChecklist()
        stepLabels().forEachIndexed { i, label ->
            val current = i == step
            label.setTextColor(getColor(if (current) R.color.primary else R.color.muted))
            label.setTypeface(null, if (current) Typeface.BOLD else Typeface.NORMAL)
        }
    }

    private fun missingField(index: Int): Int? = when (index) {
        0 -> when {
            binding.apiUrl.text.isNullOrBlank() -> R.string.missing_api
            !hasWebScheme(binding.apiUrl.text.toString()) -> R.string.missing_scheme
            binding.totemId.text.isNullOrBlank() -> R.string.missing_totem
            else -> null
        }
        1 -> when {
            binding.pusherKey.text.isNullOrBlank() -> R.string.missing_pusher
            binding.channel.text.isNullOrBlank() -> R.string.missing_channel
            else -> null
        }
        2 -> if (readForm().ykushPortsShared()) R.string.ykush_shared else null
        STEP_KIOSK -> if (kioskUrlAccepted(binding.kioskUrl.text?.toString().orEmpty())) null else R.string.missing_kiosk_url
        else -> null
    }

    private fun clearMessage() {
        binding.formMessage.text = ""
    }

    private fun save() {
        val blocked = (0..lastStep()).firstNotNullOfOrNull { index ->
            missingField(index)?.let { index to it }
        }
        if (blocked != null) {
            showStep(blocked.first)
            binding.formMessage.setText(blocked.second)
            binding.formMessage.setTextColor(getColor(R.color.test_fail))
            return
        }
        val config = readForm().copy(savedAt = System.currentTimeMillis())
        binding.formMessage.setTextColor(getColor(R.color.text))
        binding.formMessage.setText(R.string.saving)
        thread(name = "berry-config-save") {
            val saved = try {
                runBlocking { runtime().store.save(config) }
                true
            } catch (error: Exception) {
                Log.e(TotemRuntime.TAG, "[CONFIG] No se pudo guardar la configuración: $error")
                false
            }
            handler.post {
                if (saved) {
                    savedKioskUrl = config.kioskUrl
                    showLastUpdate(config.savedAt)
                    renderChecklist()
                }
                binding.formMessage.setTextColor(getColor(if (saved) R.color.ok else R.color.test_fail))
                binding.formMessage.setText(if (saved) R.string.saved else R.string.save_failed)
            }
        }
    }

    private fun readForm(): BerryConfig {
        val totemId = binding.totemId.text?.toString()?.trim().orEmpty()
        val environment = Environment.fromKey(value(binding.environment, ENVIRONMENT_VALUES))
        return BerryConfig(
            environment = environment.key,
            apiBaseUrl = binding.apiUrl.text?.toString()?.trim().orEmpty(),
            totemId = totemId,
            pusherKey = binding.pusherKey.text?.toString()?.trim().orEmpty(),
            pusherCluster = binding.pusherCluster.text?.toString()?.trim().orEmpty().ifBlank { environment.pusherCluster },
            publicChannel = binding.channel.text?.toString()?.trim().orEmpty().ifBlank { defaultChannel(totemId) },
            startEventName = binding.startEvent.text?.toString()?.trim().orEmpty().ifBlank { "start-monitoring" },
            stopEventName = binding.stopEvent.text?.toString()?.trim().orEmpty().ifBlank { "stop-monitoring" },
            ecgGain = value(binding.ecgGain, GAIN_VALUES),
            ecgMode = value(binding.ecgMode, MODE_VALUES),
            respGain = value(binding.respGain, GAIN_VALUES),
            nibpMode = value(binding.nibpMode, NIBP_VALUES),
            nibpTargetPressureMmhg = binding.nibpTarget.text?.toString()?.trim().orEmpty(),
            ykushOtoscopePort = ykushPortOrDefault(binding.ykushOtoscope.text?.toString(), 1),
            ykushStethoscopePort = ykushPortOrDefault(binding.ykushStethoscope.text?.toString(), 2),
            ykushThermometerPort = ykushPortOrDefault(binding.ykushThermometer.text?.toString(), 3),
            localPanelPin = binding.localPin.text?.toString()?.trim().orEmpty().ifBlank { DEFAULT_LOCAL_PIN },
            stethoInputName = binding.stethoInputName.text?.toString()?.trim().orEmpty().ifBlank { DEFAULT_STETHO_INPUT },
            headsetName = binding.headsetName.text?.toString()?.trim().orEmpty().ifBlank { DEFAULT_HEADSET },
            kioskUrl = binding.kioskUrl.text?.toString()?.trim().orEmpty(),
            callAudioOutput = value(binding.callAudio, CALL_AUDIO_VALUES),
        )
    }

    private fun preview() {
        val base = binding.apiUrl.text?.toString()?.trim().orEmpty()
        val totem = binding.totemId.text?.toString()?.trim().orEmpty()
        binding.urlPreview.text = if (base.isBlank() || totem.isBlank()) {
            getString(R.string.url_preview_empty)
        } else {
            buildMetricsUrl(base, totem)
        }
    }

    private fun render(state: TotemState) {
        paint(binding.heartRate, state.heartRate, R.color.ecg)
        paint(binding.spo2Pulse, state.spo2Pulse, R.color.spo2)
        paint(binding.respRate, state.respRate, R.color.resp)
        paint(binding.temperature, state.temperature, R.color.temp)
        paint(binding.nibp, state.nibp, R.color.pa)
        binding.berryStatus.setText(if (state.berryUp) R.string.main_berry_ok else R.string.main_berry_down)
        binding.berryDot.backgroundTintList = ColorStateList.valueOf(
            getColor(if (state.berryUp) R.color.ok else R.color.line3),
        )
        binding.lastData.text = state.lastData.resolve(this)
        binding.pusherStatus.setText(if (state.pusherUp) R.string.main_pusher_ok else R.string.main_pusher_down)
        binding.otherStatus.text = state.others.resolve(this)
        binding.lastPost.text = state.lastPost.resolve(this)
        chip(binding.chipBerry, if (state.berryUp) Link.CONNECTED else Link.DISCONNECTED)
        chip(binding.chipPusher, if (state.pusherUp) Link.CONNECTED else Link.DISCONNECTED)
        chip(
            binding.chipThermo,
            when {
                !state.thermoConnected && state.thermoUnconfirmed -> Link.CONNECTING
                !state.thermoConnected -> Link.DISCONNECTED
                state.thermoMeasured -> Link.CONNECTED
                else -> Link.CONNECTING
            },
        )
    }

    /** Cada vital en su color fijo, como en el Panel Local; sin dato, "—" apagado. */
    private fun paint(view: TextView, value: String, color: Int) {
        val empty = value == "—" || value == "-" || value == "- -" || value == "- - /- -"
        view.text = if (empty) "—" else value
        view.setTextColor(getColor(if (empty) R.color.faint else color))
    }

    /** Los chips de la cabecera, con los colores de los del Panel Local. */
    private fun chip(view: TextView, link: Link) {
        val dot = when (link) {
            Link.CONNECTED -> R.color.ok
            Link.CONNECTING -> R.color.warn
            Link.DISCONNECTED -> R.color.line3
        }
        view.setBackgroundResource(if (link == Link.DISCONNECTED) R.drawable.panel_chip_off else R.drawable.panel_chip_on)
        view.setTextColor(getColor(if (link == Link.DISCONNECTED) R.color.faint else R.color.text2))
        TextViewCompat.setCompoundDrawableTintList(view, ColorStateList.valueOf(getColor(dot)))
    }

    /**
     * La ruedita de arriba a la derecha: Pedir permiso USB, Evitar que se
     * duerma y Ajustes de Android. Con Berry Med como pantalla de inicio,
     * éste es el camino a los ajustes de la tablet (se llega con el PIN desde
     * el kiosco).
     */
    private fun showSettingsMenu(anchor: View) {
        val menu = PopupMenu(ContextThemeWrapper(this, R.style.ThemeOverlay_BerryMed_Menu), anchor)
        menu.menu.add(R.string.usb_request).setOnMenuItemClickListener {
            runtime().requestUsbPermissionAgain()
            true
        }
        menu.menu.add(R.string.battery).setOnMenuItemClickListener {
            askBatteryExemption()
            true
        }
        menu.menu.add(R.string.android_settings).setOnMenuItemClickListener {
            startActivity(Intent(Settings.ACTION_SETTINGS))
            true
        }
        menu.show()
    }

    /** Algunas tablets no tienen el diálogo directo: se va a la lista general, y si tampoco está, se avisa. */
    private fun askBatteryExemption() {
        val direct = Intent(
            Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
            Uri.parse("package:$packageName"),
        )
        val list = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
        for (intent in listOf(direct, list)) {
            try {
                startActivity(intent)
                return
            } catch (_: ActivityNotFoundException) {
            }
        }
        binding.formMessage.setTextColor(getColor(R.color.test_fail))
        binding.formMessage.setText(R.string.battery_unavailable)
        // Desde la ruedita la capa está cerrada y el mensaje no se vería.
        if (binding.configLayer.visibility != View.VISIBLE) {
            Toast.makeText(this, R.string.battery_unavailable, Toast.LENGTH_LONG).show()
        }
    }

    private fun select(group: ChipGroup, values: Array<String>, selected: String) {
        val index = values.indexOf(selected).coerceAtLeast(0)
        (group.getChildAt(index) as? Chip)?.isChecked = true
    }

    private fun value(group: ChipGroup, values: Array<String>): String {
        val checked = group.checkedChipId
        val index = (0 until group.childCount).indexOfFirst { group.getChildAt(it).id == checked }
        return values.getOrElse(index) { values.first() }
    }

    companion object {
        /** Abre la pantalla con la capa de configuración a la vista. */
        const val EXTRA_OPEN_CONFIG = "com.guardiavirtual.berrymed.OPEN_CONFIG"

        /** El paso Kiosco, el cuarto hijo de `steps`. */
        private const val STEP_KIOSK = 3
        private const val REQUEST_MEDIA = 2
        private val MEDIA_PERMISSIONS = listOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO)
        /** En el orden de los chips: Producción, Dev. */
        private val ENVIRONMENT_VALUES = arrayOf(Environment.Prod.key, Environment.Dev.key)
        /** En el orden de los chips: Parlante de la tablet (el de fábrica), Auricular. */
        private val CALL_AUDIO_VALUES = arrayOf(CALL_AUDIO_SPEAKER, CALL_AUDIO_HEADSET)
        private val GAIN_VALUES = arrayOf("x0.25", "x0.5", "x1", "x2")
        private val MODE_VALUES = arrayOf("operacion", "monitor", "diagnostico")
        private val NIBP_VALUES = arrayOf("adulto", "nino", "neonato")
    }
}
