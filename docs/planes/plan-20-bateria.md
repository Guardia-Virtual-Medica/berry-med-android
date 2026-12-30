# Plan 20: la batería del maletín (monitor SMBus del CH1000)

Plan para un agente (11 dic 2026), sobre `main` en `181c154` (1.6.0). Los números de línea son de ese commit. La documentación de la placa es la que mandó el electrónico, en su **segunda versión del 11 dic 2026** («Especificación_interfaz_SMBUS _2.pdf», con los avisos espontáneos): la especificación de la interfaz USB, `INTEGRACION_ANDROID.md`, `README.md` del firmware y la guía de conexiones. `INTEGRACION_ANDROID.md` y el `README.md` no se actualizaron y todavía dicen que la única línea espontánea es `boot`: vale el PDF. **El formato del JSON, los comandos y los umbrales del equipo salen de esa especificación; este plan dice dónde va cada cosa en la app.**

Regla que ordena todo, la misma del plan 16: **el panel muestra, no decide.** La batería es la del maletín (pack Inspired Energy NH2057QE34 en el cargador CH1000), **no** la de la tablet: no se mezcla con `BatteryManager` de Android.

## Qué es

- La batería en el panel lateral: el porcentaje («56%»), color según el nivel y un rayito mientras carga. Sin texto.
- Avisos en pantalla al bajar de 25 % y de 10 %.
- En Configuración, una pantalla nueva **Uso de batería**: la carga en el tiempo, con sus horas, y el estado de la batería.

## El equipo, en lo que importa a la app

- ESP32-C3 con USB nativo: CDC-ACM `303A:1001` (Espressif), 115200 8N1. Se abre con **DTR = 1 y RTS = 0**, sin pulsos: pueden reiniciar la placa. Después de abrir, esperar ~0,5 s antes de pedir nada.
- Los datos completos llegan **sólo a pedido**: una línea JSON por cada `status\n`. `whois\n` responde `9342010100`.
- **Líneas espontáneas** (sección 4 del PDF), cada una en su propia línea:

  | Evento | Cuándo | Qué hace la app |
  |---|---|---|
  | `{"event":"boot","fw":"smbus_monitor","battery_present":bool,"charger_plugged":bool}` | La placa arrancó. | Descarta el estado y consulta `status` en 500 ms. |
  | `{"event":"charger","charger_plugged":bool}` | Cambió el cargador, ya filtrado (300 ms). | Actualiza el rayo **en el momento** y consulta `status` ya y otra vez a los 3 s: la corriente tarda un refresco del equipo (2 s) en cambiar de signo. |
  | `{"event":"battery","battery_present":bool}` | Se puso o se sacó el pack, ya filtrado (1 s). | Con `false`, «Sin batería» en el momento y se descartan los datos. Con `true`, consulta `status`. |
  | `{"event":"sleep","reason":"soc_low","soc_pct":N}` | Una vez, con carga ≤ 2 % y descargando. Se rearma con ≥ 5 %, al enchufar o al cambiar el pack. | Nivel CRITICAL y el aviso crítico ya, aunque no toque por tiempo (punto 5). Es sólo un aviso: el equipo no se apaga. |
  | `{"event":"charge_complete","soc_pct":N\|null}` | Una vez, con el cargador enchufado y `FULLY_CHARGED`. Se rearma al desenchufar. | Estado «Cargada» y la línea en el historial (punto 6). Sin diálogo. |

  `refresh`, `active_with_charger`, `error`, `help` y `deep_sleep` se ignoran (van a la consola).
- **Una línea espontánea puede llegar entre un `status` y su respuesta.** La respuesta no se reconoce por el orden sino por la forma: es un JSON **sin** la clave `event` y con `battery_present`. El número de `whois` es una línea sólo con dígitos.
- Respuesta en milisegundos. Timeout de ~1 s y 2 o 3 reintentos antes de decir «sin comunicación».
- Datos:
  - **porcentaje:** `regs.RelativeStateOfCharge.value`;
  - **cargando:** `charger_plugged` y `regs.Current.value > 0`. `BatteryStatus.flags.DISCHARGING` no sirve: vale 1 también en reposo;
  - **cargada:** `BatteryStatus.flags.FULLY_CHARGED`;
  - **tiempos:** `AverageTimeToEmpty` y `AverageTimeToFull`, en minutos, `null` si no aplica;
  - **salud:** `FullChargeCapacity / DesignCapacity`, `CycleCount`, `Temperature`;
  - **frescura:** cada registro trae `age_ms`.
- `low_battery` del equipo es fijo en firmware: SOC ≤ 15 %, tensión < 92 % de `DesignVoltage` o alarma de la batería. Sale con 18 %. **Los umbrales de 25 % y 10 % los calcula la app.** El `low_battery` del equipo y la alarma `REMAINING_CAPACITY_ALARM` ponen **al menos LOW** (con 15 % el equipo ya avisa, y pintarlo de rojo adelantaría el crítico). `TERMINATE_DISCHARGE_ALARM`, `FULLY_DISCHARGED` y el aviso `sleep` sí ponen CRITICAL aunque el porcentaje diga otra cosa.
- Si `BatteryMode.flags.CAPACITY_MODE` es 1, las capacidades vienen en 10 mWh y no en mAh.
- **Estado del firmware:** no se compiló con el core real del ESP32 ni se probó en hardware (dice la especificación). El parser se prueba con los ejemplos de la sección 10 del PDF.

## Decisiones (11 dic 2026)

- **Eventos para lo que cambia de golpe, consulta periódica para lo que cambia despacio**, como hacen los teléfonos y las notebooks. El electrónico sumó los eventos `charger` y `battery` (pedido del 11 dic 2026), así que el cargador y el pack se ven al instante y el porcentaje, que baja de a un punto cada varios minutos, se consulta poco:
  - cada **30 s** con una pantalla de la app adelante y la pantalla encendida;
  - cada **60 s** en segundo plano o con la pantalla apagada, para el historial;
  - una consulta **inmediata** al llegar `charger`, `battery` o `boot`, al volver la app a primer plano, al reconectar el USB y al abrir Uso de batería.
  - Los intervalos van en constantes. No es tráfico de red: es un mensaje por el USB a la placa.
- **Si el evento no llega** (firmware viejo, o se perdió la línea), lo cubre la consulta: a lo sumo 30 s de demora con la pantalla encendida.
- **Historial sólo en la tablet**, 7 días. No se manda a OnDoctor ni a ningún servidor.
- La parte técnica (tensión, celdas, corriente, contadores del bus) va en **Avanzado**, dentro de Uso de batería.

## 1. Reconocer el monitor sin que lo tome el termómetro

**Qué pasa hoy.** El termómetro toma «el puerto serie que no es la plaqueta» (`usb/UsbHub.kt:104`, `:209`), y Espressif `303A` ya está en `usb_device_filter.xml` como posible chip del termómetro. Sin cambios, `ThermometerLink` abriría el monitor de batería y lo dejaría abierto esperando lecturas.

**Cambios.**

- `KnownDevices`: `BATTERY_MONITOR_VENDOR = 0x303A`, `BATTERY_MONITOR_PRODUCT = 0x1001` e `isBatteryMonitorCandidate(vendor, product)`. **Sin nombre ni `UsbRole` propio**: el electrónico confirmó (11 dic) que el termómetro Viproud, el BBLove, el tensiómetro U90B, el oxímetro Berry y el monitor son todos ESP32-C3, así que `303A:1001` sólo dice «puede ser». Sin permiso queda como termómetro, que es como ya se pedía.
- **Identificación sólo por `whois`.** Es la única forma. `whois` responde diez dígitos `TTBBMMFFRR`: tipo, marca, modelo, firmware y registro regulatorio. Los del maletín (11 dic 2026): monitor de batería `9342010100`, termómetro BBLove AET-R1D1/R1B1 `0417010100`, termómetro Viproud FC-IR209 `0416010000`, oxímetro Femmto OHT80 `0141011300`, oxímetro Berry BM1000D `0100000400`; el tensiómetro U90B todavía no tiene. El monitor se reconoce por tipo, marca y modelo (`934201…`, `protocol/WhoisId.kt`), no por el número entero, que cambia con el firmware. Cualquier otro número (o una trama `55 AA`, o una lectura del termómetro) lo descarta en el momento, sin esperar. Los resultados quedan en `UsbHub`, como `notBerry`:
  - `markBatteryMonitor(deviceId)`;
  - `markNotBatteryMonitor(deviceId)`.
- `berryCandidates` (`usb/UsbHub.kt:98`) deja afuera los puertos confirmados como monitor. Hoy `BerryLink.probe` (`usb/BerryLink.kt:151`) abriría el monitor, le mandaría la secuencia de arranque del PM6750 y esperaría 5 s una cabecera `55 AA` antes de soltarlo.
- `thermometerMayTake` (`:209`) no toma un `303A:1001` hasta que esté probado que no es el monitor. Sacá la condición a una función pura con test, como la de hoy.
- Si un puerto confirmado como monitor manda tramas `55 AA` o lecturas del termómetro, se lo devuelve, como hace `ThermometerLink` con la plaqueta.
> **Cambió el 30 de diciembre de 2026.** Lo del punto que sigue ya no es así: uno que no responde `whois` se escucha, y una medición lo confirma como termómetro. El reconocimiento pasó de `BatteryLink` a `WhoisLink`. Ver `docs/decisiones.md`.

- Un `303A:1001` que no responde `whois` **sigue reservado** (nadie lo toma) y se vuelve a probar a los 10 s: sin respuesta no se sabe qué es. El termómetro toma sólo uno que respondió tipo `04` (o mandó una lectura); uno que respondió otro tipo (un oxímetro) no lo toma.
- Sin monitor y con un ESP32-C3 sin permiso, la fila de la batería se toca para pedir el permiso (`UsbHub.espressifWithoutPermission`): puede ser él.

**Tests.** `UsbRolesTest` y uno nuevo para la exclusión del termómetro: un `303A:1001` sin probar no va al termómetro; uno probado que no es el monitor, sí; un puerto de ST nunca.

## 2. `BatteryLink`: el hilo que habla con el monitor

- `usb/BatteryLink.kt`, hilo `berry-battery` junto a los otros en `TotemRuntime.start()` (`service/TotemRuntime.kt:368-371`). Mismo esquema que `ThermometerLink`: `run()` que nunca deja escapar una excepción, `acquire`, `readLines`, `unmark` al salir.
- `UsbHub.open` hoy no toca DTR ni RTS. Sumá un `open(driver, dtr = true, rts = false)` o el ajuste después de abrir, sólo para este equipo.
- Secuencia: abrir → esperar 500 ms → `whois` → leer líneas hasta 1 s; si alguna es `9342010100`, marcar y quedar; si no, reintentar una vez y después `markNotBatteryMonitor` y soltar → `status` según el intervalo. Mientras espera el número puede llegar un `boot` o un `charger`: no cuentan como respuesta.
- **Un solo lector y un solo escritor.** El hilo lee siempre y clasifica cada línea (`BatteryLine.classify`, pura): `WHOIS`, `STATUS`, `EVENT(nombre)` u `OTHER`. Los pedidos (`status`) salen del mismo hilo, entre lecturas, sin esperar en bloque. «Sin respuesta» es no haber recibido un `STATUS` en 1 s desde el último pedido.
- Lectura por líneas (`\r\n`). Se descartan las que no empiezan con `{` y no son el número de `whois`, y también las que no parsean. Buffer con tope, como el termómetro.
- **Intervalo:** `BatteryPoll.intervalMs(foreground, screenOn)`, pura. «Adelante» es cualquier actividad de la app entre `onStart` y `onStop`. Hoy `TotemRuntime` sólo sabe si el kiosco está adelante (`setKioskVisible`, `service/TotemRuntime.kt:381`). Sumá un contador de actividades visibles con el mismo estilo, alimentado desde `BerryMedApp` con `registerActivityLifecycleCallbacks`. La pantalla encendida sale de `PowerManager.isInteractive`.
- `pollNow()`: la llaman la vuelta a primer plano, el `USB_DEVICE_ATTACHED` del monitor y la pantalla Uso de batería.
- Los eventos, como dice la tabla de «El equipo»: `charger` y `battery` cambian el estado **antes** de la próxima respuesta (el panel se pinta cada 500 ms, así el rayo aparece en menos de un segundo) y piden `status`; `sleep` y `charge_complete` van a `BatteryState` y al historial; `boot` descarta el estado y consulta en 500 ms.
- Sin respuesta tres veces seguidas: estado «Sin comunicación», cerrar y volver a abrir en 5 s.
- Expone `@Volatile var latest: BatteryState?`, el instante de la última respuesta y, para Testing, la última línea cruda.

## 3. El modelo, sin Android

- `protocol/BatteryProtocol.kt`: `parseBatteryStatus(line: String): BatteryReading?` con Gson (ya está), tolerante a `null` y a claves que faltan. Saca sólo lo que se usa: presente, cargador, `low_battery`, `bus_ok`, líneas trabadas, porcentaje, corriente, tensión, temperatura, tiempos, flags de `BatteryStatus` y `CAPACITY_MODE`, capacidades, ciclos, modelo y fabricante, celdas y el `age_ms` de `Voltage`.
- `service/BatteryState.kt`, puro:
  - `enum BatteryPresence { NO_LINK, ABSENT, BUS_FAULT, STALE, OK }`:
    - `NO_LINK`: no hay monitor o no contesta;
    - `ABSENT`: `battery_present:false`. Es normal, no un error;
    - `BUS_FAULT`: `bus_ok:false`, `sda_stuck_low` o `scl_stuck_low`;
    - `STALE`: la última respuesta tiene más de 2,5 intervalos, o `Voltage.age_ms` > 15 s;
    - `OK`.
  - `enum Charge { CHARGING, FULL, PLUGGED_NOT_CHARGING, DISCHARGING }`, desde `charger_plugged`, el signo de `Current` y `FULLY_CHARGED`. Un `charger` con `true` pasa a CHARGING en el momento; recién si 10 s después la corriente sigue en 0 o negativa y no está llena, pasa a PLUGGED_NOT_CHARGING. `charge_complete` pasa a FULL.
  - `enum Level { NORMAL, LOW, CRITICAL }` con **histéresis de 3 puntos**: entra en LOW con ≤ 25 % y sale con ≥ 28 %; entra en CRITICAL con ≤ 10 % y sale con ≥ 13 %. `low_battery` del equipo o `REMAINING_CAPACITY_ALARM` lo ponen al menos en LOW; `TERMINATE_DISCHARGE_ALARM`, `FULLY_DISCHARGED` o `sleep`, en CRITICAL. Es una clase con estado (`LevelTracker`), porque la histéresis necesita el nivel anterior.

**Tests.** `BatteryProtocolTest` con los JSON de las secciones 10.1 y 10.2 del PDF, una línea cortada, basura y `whois`. `BatteryLineTest`: cada evento de la sección 4 (`charge_complete` con `soc_pct` `null` incluido) se clasifica como evento y nunca como respuesta, y una respuesta a `status` se reconoce aunque llegue después de un evento. `BatteryStateTest` con cada estado y cada borde de la histéresis (25, 26, 27, 28; 10 a 13), cargando con `Current` en 0, y `CAPACITY_MODE`.

## 4. En el panel lateral

El handoff del plan 16 no trae la batería: **las medidas de abajo son una propuesta con los tokens que ya existen; confirmalas con diseño antes de mergear.**

- **Panel abierto:** una fila nueva de 64 dp **debajo de la cabecera del Wi-Fi**, **sin texto** (decisión del 11 dic):
  - caja de 40 × 40 dp con el ícono de batería dibujado (ver abajo);
  - el porcentaje, «56%», en Barlow Semi Condensed 600, 20 sp;
  - al lado, el rayito (`ic_bolt`) mientras carga o llena con el cargador.
  - El estado en palabras («Cargando · llena en 45 min», «Quedan 2 h 10 min», «Sin datos recientes»…) no se muestra: va en Testing y en la descripción para el lector de pantalla.
- **Riel:** un ítem después del Wi-Fi, con el ícono y abajo el porcentaje (13 sp) con el rayito.
- **No va en Dispositivos.** Ni el conteo «6/7» ni el orden fijo cambian.
- **Colores**, sólo de `colors.xml`:
  - NORMAL en `text2`;
  - LOW en `warn` #FFB020;
  - CRITICAL en `alarm` #FF4D4F, con fondo `alarmBg`;
  - sin datos (`NO_LINK`, `STALE`, `ABSENT`, `BUS_FAULT`) en `faint`, con «—» en lugar del porcentaje.
- **Ícono:** `ui/status/BatteryIconView.kt`, dibujado con `Canvas` como las ondas: el cuerpo, el borne y el relleno proporcional al nivel, del color del nivel. Sin animación: la carga la dice el rayito.
  - **Enchufado sin cargar:** sin rayito.
- **De dónde sale el dato:** `StatusSnapshot` (`service/StatusSnapshot.kt:15`) suma `battery: BatteryUiState?`. `StatusPanelUi` arma la fila con una función pura. El refresco es el loop de 500 ms que ya existe.
- También en el inicio (`HomeActivity`) y en Configuración, si entra en la cabecera sin empujar nada. Si no entra, sólo en el panel lateral.

**Tests.** `BatteryRowTest`: cada combinación de nivel, carga y presencia da el porcentaje, el color y el rayito esperados.

## 5. Avisos

- `ui/BatteryAlert.kt`, puro: decide **si** se muestra un aviso con el `Level` anterior, el actual, si está cargando y cuándo fue el último. Lo pinta cada actividad con el estilo de los diálogos de cambio de modo (handoff del plan 16, «Diálogos de cambio de modo»).
- **Bajó a LOW (≤ 25 %):**
  - título «Batería baja»;
  - cuerpo: «Queda 24 % (unos 40 min). Conectá el cargador del maletín.»;
  - un botón, «Entendido».
  - Una vez por cada entrada a LOW. No sale si está cargando.
- **Bajó a CRITICAL (≤ 10 %):** fondo `alarmBg` y borde `alarm`.
  - Cuerpo: «Queda 8 %. El maletín se va a apagar pronto. Conectá el cargador ahora.»
  - **Vuelve a salir cada 5 minutos** mientras siga en CRITICAL y sin cargar.
  - Se cierra solo al enchufar el cargador (evento `charger`, sin esperar la consulta).
  - El evento `sleep` (≤ 2 %) lo muestra en el momento, aunque no hayan pasado los 5 minutos, con el cuerpo «Queda 2 %. Conectá el cargador ahora.».
- **Durante una consulta o una teleconsulta en una sala:** el diálogo tapa sólo el contenido, no el panel lateral. A confirmar: si se prefiere no interrumpir, en consulta va sólo el color del panel y el diálogo sale al terminar.
- El estado de los avisos vive en `TotemRuntime`, en memoria, como `statusPanelOpen`: un aviso cerrado en el kiosco no vuelve a salir al pasar al Panel Local.

**Tests.** `BatteryAlertTest`: entra a LOW una vez y sale un aviso; oscilar entre 25 y 26 no repite el aviso; CRITICAL se repite a los 5 min y no antes; enchufar el cargador cierra el aviso y no muestra ninguno.

## 6. Historial

- `service/BatteryHistory.kt`: un archivo de texto en `filesDir/battery/`, uno por día (`2026-12-11.csv`). Cada línea lleva el instante en ms de época, el porcentaje, la carga (C, F, P, D), la corriente en mA, la temperatura y la presencia.
- **Una muestra por minuto**, aunque la consulta sea cada 30 s. También una con cada evento `charger`, `battery`, `charge_complete` y `sleep`, para que el gráfico y la lista de eventos marquen el momento justo.
- Se borran los archivos de más de 7 días al arrancar y una vez por día.
- Sin Room: es una lista que se agrega y se lee entera. Una semana son ~10 000 líneas, menos de 1 MB.
- La lectura y el armado de la serie son puros, con `Reader`/`String`, para probarlos sin Android.
- **Huecos:** sin muestras durante más de 3 minutos es un hueco: la tablet estaba apagada o no había monitor. El gráfico no une los puntos a través de un hueco.
- Lo escribe el servicio, que corre siempre en primer plano (`MonitorService`). Así hay historial con la pantalla apagada.

**Tests.** `BatteryHistoryTest`: una muestra por minuto, cambios de carga intercalados, borrado de los archivos viejos, una línea rota ignorada y la detección de huecos.

## 7. Configuración → Uso de batería

- Un botón **Uso de batería** en Configuración, junto a Red y Testing (`res/layout/activity_main.xml:366-371`, `ui/MainActivity.kt:143-144`), que abre `ui/BatteryActivity.kt` con su layout `activity_battery.xml`. Mismo estilo que `NetworkActivity`.
- **Cabecera:** el ícono grande, el porcentaje y el estado con el tiempo («Quedan ~3 h», «Llena en 45 min», «Cargada»).
- **Gráfico:** `ui/BatteryChartView.kt`, `Canvas` a mano como `EcgPaperView` (las librerías de gráficos no van en este proyecto).
  - Eje Y de 0 a 100 % con líneas en 25 % (`warn`) y 10 % (`alarm`).
  - Eje X con horas.
  - Segmentado **24 h · 7 días**.
  - Los tramos cargando, con fondo verde tenue y un rayo arriba.
  - Los huecos, sin línea.
  - Tocar el gráfico muestra la hora y el porcentaje de ese punto.
- **Resumen**, desde el historial con funciones puras:
  - «Última carga completa: hoy 08:40»;
  - «Desde la última carga: 4 h 20 min de uso»;
  - «Últimas 24 h: 15 h con batería, 6 h cargando, 3 h sin datos».
- **Estado de la batería:**
  - salud (`FullChargeCapacity / DesignCapacity`, por ejemplo «92 %»);
  - ciclos;
  - temperatura;
  - modelo (`DeviceName`), fabricante y fecha de fabricación.
- **Eventos:** las últimas 20 líneas, del estilo «10:32 Bajó de 25 %», «11:05 Se conectó el cargador» o «13:10 Carga completa». Salen del historial, no se guardan aparte.
- **Avanzado**, plegado:
  - tensión;
  - corriente instantánea y promedio;
  - celdas y su desbalance (máx − mín de las no nulas);
  - tensión y corriente de carga pedidas;
  - `source`;
  - los contadores de `stats`.
- Mientras está abierta, la consulta va cada 5 s (para ver la corriente y los tiempos moverse) y hay un `pollNow()` al entrar.

**Tests.** `BatteryUsageTest`: resumen y eventos desde un historial armado a mano, con y sin huecos.

## 8. Testing

Una tarjeta **Monitor de batería** en `TestingActivity`, con:
- el puerto;
- la respuesta a `whois`;
- la última línea cruda, recortada;
- `ts_ms` y el estado;
- un botón «Pedir estado» que llama a `pollNow()`.

Sirve para la validación con el equipo real y para soporte.

## 9. Textos y documentación

- Todos los textos van en `values/strings.xml`, `values-en` y `values-pt`. El lint y `StringsCatalogTest` frenan los que falten (plan 19). Los plurales de horas y minutos van con `plurals`.
- `docs/hardware.md`: el monitor en la tabla de equipos, en el filtro USB y en el árbol del armado. Dónde se enchufa (dock, no hub: no tiene que apagarse nunca).
- `README.md`: la fila del monitor en **Equipos** y «Cómo se recupera sola» (placa reiniciada, sin respuesta, batería retirada).
- `docs/decisiones.md`: la entrada del 11 de diciembre de 2026 con las decisiones de arriba.

## Hecho en el PR 1 (11 dic 2026)

- Puntos 1 a 5, 8 y 9. Uso de batería y el historial (puntos 6 y 7) quedan para el PR 2.
- El panel muestra sólo el porcentaje y el rayito: sin texto de estado.
- Las consultas van cada 30 s con alguna pantalla de la app adelante y la pantalla encendida, cada 60 s si no, y en el momento con un aviso `charger`, `battery` o `boot` y al volver la app adelante. Uso de batería abierta (PR 2) pide cada 5 s.
- Los avisos salen en Inicio, en el kiosco (también durante la teleconsulta) y en el Panel Local. El de 25 % se cierra tocando fuera; el de 10 % sólo con «Entendido». No suenan: un pitido se confundiría con las alarmas clínicas.
- Sin compilar contra el equipo real: el firmware nuevo todavía no se probó. Ver la validación de abajo.

## Hecho en el PR 2 (11 dic 2026)

- Puntos 6 y 7: `service/BatteryHistory.kt` (el archivo por día y el guardado), `service/BatteryUsage.kt` (tramos, huecos, totales, última carga completa, uso desde que se desenchufó y eventos, puros), `ui/BatteryChartView.kt` y `ui/BatteryActivity.kt`, con el botón **Uso de batería** en Configuración.
- El historial lo anota el hilo del monitor (`BatteryLink`) después de cada respuesta y de cada aviso, así se guarda también con la pantalla apagada mientras corre el servicio.
- El gráfico sigue la guía de visualización: una serie (sin leyenda, la nombra el título) en `primary`, las líneas de 25 % y 10 % en `warn` y `alarm` con su número, el fondo verde de enchufada con su leyenda, líneas cortadas en los huecos, y al tocar una línea vertical con la hora y el porcentaje.
- Lo que el plan pedía y no entró, la tensión y la corriente de carga pedidas, los contadores de `stats` y el rayo del gráfico, quedó para el PR 3.
- Sin probar en una tablet: no había emulador ni equipo conectado.

## Hecho en el PR 3 (11 dic 2026)

- Avanzado suma la **tensión y la corriente de carga pedidas** (`ChargingVoltage` y `ChargingCurrent`; si el registro no se leyó, lo que la batería difundió al cargador en `bcast`) y los **contadores del bus** (`stats`), con su nombre del firmware porque son para el electrónico.
- El gráfico pone un **rayito** arriba de cada tramo enchufada más ancho que el rayito.
- El PR 2 (#60) quedó fusionado en `battery-level` después de que esa rama entrara a `main`: este PR lo lleva a `main`.

## Cómo se entrega

Dos PR, cada uno revisado antes de mergear:

1. **Lectura, panel y avisos:** puntos 1 a 5, 8 y 9.
2. **Historial y Uso de batería:** puntos 6 y 7.

## Validación con el equipo real

| Qué | Cómo |
|---|---|
| Reconocimiento | Enchufar el monitor con el termómetro conectado: Testing muestra `whois` = 934201… en el monitor y el termómetro sigue midiendo. |
| Sin batería | Sacar el pack: «Sin batería», en gris, sin aviso. |
| Carga | Enchufar el CH1000: en menos de 1 s el rayito (evento `charger`). Desenchufar: el rayo se va en menos de 1 s y aparece «Quedan …» con la consulta siguiente. |
| Carga completa | Dejar cargar hasta el final: llega `charge_complete`, el panel dice «Cargada» y la lista de eventos lo muestra. |
| Sacar y poner el pack | «Sin batería» en menos de 2 s (evento `battery`, filtrado 1 s) y vuelta al porcentaje al ponerlo. |
| Evento entre pedido y respuesta | En Testing, enchufar y desenchufar el cargador varias veces seguidas: nunca «Sin comunicación». |
| Niveles | Con el pack en ~30 %, dejarlo bajar: naranja y aviso en 25 %, rojo y aviso repetido en 10 %. Sin batería a mano, `LOW_SOC_PCT` del firmware no sirve para esto: usá el JSON de prueba en los tests. |
| Reinicio de la placa | Desenchufar y enchufar el monitor: vuelve solo, sin «Sin comunicación» más de 10 s. |
| Pantalla apagada | Una hora con la pantalla apagada: el gráfico tiene esa hora, con un punto por minuto. |
| Termómetro ESP32 | Si el termómetro también es `303A:1001`: que `whois` lo descarte y siga midiendo. |

## Preguntas abiertas

- Resuelta (11 dic): el termómetro es un ESP32-C3, como el resto. Falta confirmar en el equipo real que `whois\n` no le cambia nada y qué número responde.
- ¿El electrónico puede actualizar `INTEGRACION_ANDROID.md` y el `README.md` del firmware con los eventos nuevos? Hoy sólo los trae el PDF.
- ¿Los avisos salen también en medio de una teleconsulta, o se guardan para el final?
- La fila de batería del panel lateral: confirmar con diseño.
