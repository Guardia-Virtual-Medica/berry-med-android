# ONDOCTOR365 Suitcase para Android

> Desde la 1.5.1 la app se llama **ONDOCTOR365 Suitcase** (antes Berry Med): es lo que dicen el launcher, Ajustes → Apps y las pantallas, en los tres idiomas. El repo, el paquete (`com.guardiavirtual.berrymed`) y el código conservan `berry-med` / `berrymed`.

App de tótem que reemplaza a `berry-monitor.exe`. Lee el monitor PM6750 (la plaqueta Berry) y el termómetro por USB y, mientras dura una consulta, manda las mediciones a la API una vez por segundo, con el mismo JSON que el monitor de Windows.

La documentación del proyecto está en [`docs/`](docs/): los planes de cada etapa (`docs/planes/`), las decisiones de producto con su fecha ([`docs/decisiones.md`](docs/decisiones.md)), el armado del tótem ([`docs/hardware.md`](docs/hardware.md)), el handoff de diseño del Panel Local (`docs/redisenio/`) y las revisiones (`docs/revisiones/`).

Adelante, en la tablet, va el kiosco de la plataforma médica, **dentro de Berry Med** (ver [Kiosco](#kiosco)): Berry Med es la app de inicio de la tablet y lo muestra a pantalla completa. Detrás, el servicio de Berry Med lee los equipos y arranca solo al encender la tablet. La configuración se abre desde el kiosco con un gesto oculto y el PIN.

## Cómo funciona

1. **Al encender la tablet** arranca el servicio de Berry Med, sin abrir ninguna pantalla. Queda en primer plano para Android (con una notificación fija) y sigue andando con la pantalla apagada. También arranca solo después de instalar una versión nueva.
2. **Conecta los equipos USB**: la plaqueta, el termómetro y el hub YKUSH3 (ver [Equipos](#equipos)). Si falta alguno, sigue con los demás.
3. **Escucha las órdenes por Pusher.** Se suscribe al canal público del tótem y espera estos eventos. Pusher no transporta las mediciones.

   | Evento | Qué hace |
   |---|---|
   | `start-monitoring` (configurable) | Limpia lo que quedó de la consulta anterior y empieza a enviar. |
   | `stop-monitoring` (configurable) | Deja de enviar y limpia. |
   | `start-blood-pressure` (fijo) | Le pide al equipo una medición de presión. |
   | `start_oth`, `stop_oth`, `start_steth`, `stop_steth` (fijos) | Enciende o apaga el otoscopio o el estetoscopio en la teleconsulta (ver [Teleconsulta](#teleconsulta-otoscopio-y-estetoscopio)). No dependen de que haya una consulta de signos enviando. |

4. **Durante la consulta**, una vez por segundo, a ritmo fijo y sin esperar la respuesta anterior, hace un `POST` a `{URL base}/{tótem}/metrics`. Cada paquete lleva como mucho un segundo de datos (unos 7 KB): el servidor lo reenvía al médico por Pusher, que no acepta mensajes de más de 10 KB. Lleva todo lo que llegó desde el envío anterior: las 7 derivaciones de ECG (unas 250 muestras por segundo cada una), la onda de SpO₂, la de respiración, los latidos y los signos vitales. No manda nada si no hay ningún dato útil; una lectura del termómetro sola cuenta como dato útil. Cualquier `2xx` es un envío correcto. Ante un error de red o un `5xx` espera medio segundo y reintenta una vez; un `4xx` no se reintenta. Cada intento tiene 5 s en total, así un paquete no tarda más de unos 11 s: uno que llega tarde ya no le sirve al médico, que mira en vivo. Si la red se traba y se juntan más de 10 paquetes, se tiran los más viejos; la consola lo registra ("Se descartó un paquete") y el último envío dice cuántos se descartaron en la consulta.
   - **Si se perdió el inicio.** El `start-monitoring` sale cuando el profesional entra a la videollamada. Si en ese momento la tablet no estaba escuchando (se conectó tarde, se reinició o se actualizó), mientras espera manda cada 10 segundos un `POST` de prueba con el último segundo de mediciones. Si la plataforma responde `200`, hay una toma de signos abierta y empieza a enviar cada segundo; si responde `404`, sigue esperando. Después de un `stop-monitoring` espera 90 segundos antes de volver a probar, porque la plataforma sigue aceptando paquetes un minuto después del fin.
   - **Si se perdió el fin.** Con la sesión andando, tres respuestas `404` seguidas quieren decir que la toma se cerró, y deja de enviar. No cuentan los `404` de los primeros 5 s de la consulta (la plataforma puede tardar un momento en abrir la toma) ni los que llegan tarde de una consulta anterior.
   - **No hay tope de tiempo.** La consulta termina sólo con el `stop-monitoring` o con esos tres `404`. Cada inicio limpia todo antes de empezar.
5. **La presión** arranca con `start-blood-pressure` si la plaqueta está conectada y no hay otra medición en curso. Un pedido que no se puede atender no borra la presión que se está mostrando. El equipo informa el estado de la medición dos veces por segundo mientras mide; la medición se da por terminada cuando:
   - el equipo informa un resultado final;
   - deja de informar durante 30 s (pasa cuando termina en error o interferencia); este plazo cuenta desde el primer aviso, porque a veces tarda en empezar a inflar;
   - pasan 3 minutos sin cierre: ahí se manda STOP para no dejar el manguito inflado.
6. **El termómetro** sólo manda una lectura cuando alguien mide. La última lectura reemplaza la temperatura de la plaqueta en el envío, y se manda aunque la plaqueta esté desenchufada o muda. Una lectura pertenece a quien se la tomó: se borra al empezar y al terminar cada consulta, y al abrir y al cerrar el [Panel Local](#panel-local), así lo que se midió en el panel no sale nunca a OnDoctor. Sin consulta, el `POST` de prueba de cada 10 s lleva la lectura sólo si es **reciente**, de hace 60 s o menos; una más vieja no va ni cuenta como dato útil. Si esa prueba encuentra la toma abierta (la tablet se perdió el `start-monitoring`), la consulta arranca con la lectura si es reciente (es de quien se acaba de medir) y sin ella si no. Con la consulta en curso, toda lectura que llega se manda, como siempre.

## Equipos

La tablet va a un dock USB-C con carga (un solo puerto USB-C no alcanza para todo). Del dock salen la plaqueta y el hub YKUSH3 (con su fuente); del hub, un equipo por puerto: 1 otoscopio, 2 adaptador de audio con el estetoscopio, 3 termómetro. Los auriculares van al jack de la tablet.

| Equipo | Cómo lo reconoce la app |
|---|---|
| Plaqueta PM6750 | Puerto serie que manda tramas `55 AA` a 115200 baudios. Es un STM32 (fabricante `0483`): un puerto de ST que no contesta sigue siendo la plaqueta, y se vuelve a probar hasta que arranque. |
| Termómetro infrarrojo | Va en el puerto 3 del hub, que queda siempre encendido. Como sólo manda cuando alguien mide, no se lo puede reconocer por lo que transmite: toma el puerto serie que no es la plaqueta y lo deja abierto esperando. Un puerto de ST nunca va al termómetro, y un ESP32-C3 (`303A:1001`) sólo si respondió `whois` como termómetro (`04…`) o si mandó una medición: así nunca toma el monitor de batería. |
| Hub YKUSH3 (Yepkit) | HID `04D8:F11B`. Tres puertos USB que se encienden y apagan por comando. En qué puerto va cada equipo se configura en la pantalla (por defecto 1 otoscopio, 2 estetoscopio, 3 termómetro). Se cambian a mano desde Testing, y el [Panel Local](#panel-local) enciende el del otoscopio con su botón Encender y el del estetoscopio al tocar Escuchar, si estaban apagados. El panel sólo apaga los puertos que encendió él: uno que ya estaba encendido queda encendido al salir. **Con el kiosco adelante** el otoscopio y el estetoscopio quedan encendidos; **en reposo** (configuración, Testing, Panel Local u otra app adelante) quedan apagados. En los dos, **el termómetro queda siempre encendido**, también con el Panel Local o una videollamada en curso: nadie apaga su puerto (ver [Hub YKUSH3 en Testing](#testing)). Encender es sólo darles energía: no transmite nada (ver [Teleconsulta](#teleconsulta-otoscopio-y-estetoscopio)). Si el hub no contestó la lectura del estado, el panel enciende el puerto igual pero no lo apaga al salir: prefiere dejarlo prendido de más que dejar a la teleconsulta sin el equipo. Cada equipo va en un puerto distinto; la pantalla no deja guardar dos en el mismo. |
| Monitor de batería | ESP32-C3 `303A:1001` que lee la batería del maletín. Como el termómetro y otros equipos también son ESP32-C3, se lo reconoce sólo por lo que responde a `whois` (`934201…`; los termómetros responden `04…`). Su porcentaje va en el panel lateral, debajo del Wi-Fi, sin texto: «56%» en naranja con 25 % o menos y en rojo con 10 % o menos, con un rayito mientras carga, y avisa con 25 % y con 10 %. Ver [plan 20](docs/planes/plan-20-bateria.md). |
| Otoscopio | Cámara UVC `349C:3301` (MJPEG, en cuadrado). Android la lista como cámara externa si el fabricante de la tablet lo habilitó; si no, el Panel Local la abre directo por USB y por eso pide su permiso USB. Trae además un micrófono y un almacenamiento, que no se usan. |
| Adaptador del estetoscopio | Placa de audio USB `3302:29E3` con jack de 3,5 mm; el estetoscopio Dalia StethoAI va al jack. Android la lista como audio USB; el Panel Local la busca por su nombre ("USB Audio" por defecto). |
| Auriculares por el jack de la tablet | Auriculares con cable en la ficha de 3,5 mm de la tablet. Android los lista como "auricular(es) con cable (jack)" sólo mientras están enchufados, sin nombre que configurar. Son los auriculares del armado: el estetoscopio y la videollamada (con **Auriculares**) salen por ahí. Si no hay nada en el jack, Berry Med busca un auricular USB por su nombre (**Nombre del auricular USB**, "H390" por defecto, y si no, "Logitech"), que queda sólo como respaldo: el armado ya no lo lleva y el hub no tiene puerto para él. Si la tablet no tiene ficha de 3,5 mm y se usa un adaptador USB-C a jack, Android lo lista como auricular USB con su propio nombre: ese nombre va en **Nombre del auricular USB**. |

El relé `USBRelay2` que cortaba los 12 V de la plaqueta ya no va: el firmware de la plaqueta se corrigió y no se traba.

## Cómo se recupera sola

| Qué pasa | Qué hace la app |
|---|---|
| Se reinicia la tablet o se instala una versión nueva | Arranca el servicio sola. Con "Usar de forma predeterminada" marcado, Android le da el permiso USB a cada equipo sin preguntar. |
| Se perdió el `start-monitoring` o el `stop-monitoring` | Lo detecta por la respuesta de la plataforma al `POST` de prueba (cada 10 s mientras espera) o a los envíos (tres `404` seguidos). Ver el punto 4 de [Cómo funciona](#cómo-funciona). |
| Se corta el wifi | La librería de Pusher reintenta unos 85 s y se rinde. A los 30 s la app le pide otra tanda, y así mientras no haya conexión. Si queda más de 5 min conectando sin respuesta, arma una conexión nueva (cada vez espera el doble, hasta una hora). |
| La plaqueta deja de mandar datos 5 s (colgada, o apagada con el USB conectado) | Borra sus valores (frecuencia, SpO₂, presión, ondas) para no mandarlos congelados como si fueran actuales. La temperatura del termómetro sigue llegando. |
| La plaqueta deja de mandar datos 20 s | Cierra el puerto, lo vuelve a abrir y repite la secuencia de arranque. |
| El puerto de la plaqueta abre pero no transmite, no abre, o no acepta la secuencia de arranque | Lo vuelve a probar cada 5 s hasta que arranque. |
| Se desenchufa el cable de la plaqueta | Espera que vuelva y la toma de nuevo apenas aparece. Una presión que estaba midiendo se pierde (la plaqueta arranca de cero): queda "sin resultado" y se puede pedir otra apenas vuelve. |
| Un puerto que no es de ST no contesta | No es la plaqueta: queda para el termómetro. |
| Un ESP32-C3 (`303A:1001`) responde a `whois` un número que no es el del monitor de batería | No es el monitor. Si es un termómetro (`04…`) lo toma el termómetro; si es otro equipo, nadie. |
| Un ESP32-C3 (`303A:1001`) no responde a `whois` | Se le pregunta en tres rondas (unos 30 s) y queda escuchándolo. La fila Temperatura dice **Por confirmar**: con la primera medición se sabe que es el termómetro, y esa medición ya vale. Mientras tanto se le vuelve a preguntar una vez por minuto. Lo que mande y no se entienda sale en la consola de Testing. Si después se lo desenchufa y se lo vuelve a enchufar, se lo reconoce solo, sin otra medición, hasta que se reinicie la app. |
| El monitor de batería no contesta tres consultas seguidas, o se desenchufa | La batería muestra «—» en lugar del porcentaje, para no mostrar uno viejo; cierra el puerto y lo vuelve a buscar cada 5 s. |
| Llega un byte cortado o una trama rota | Se descarta sin cortar la lectura ni cerrar la app. |
| El archivo de configuración se corrompe | Vuelve a la configuración vacía y la pantalla avisa, en lugar de cerrar la app. |

## Configuración paso a paso

Este procedimiento deja una tablet lista para el tótem. Hacé las tareas en orden. Hacé un solo paso por vez. La sección [Configuración](#configuración) explica cada campo.

Estas palabras aparecen antes del paso al que se aplican:

- **PRECAUCIÓN**: si no cumplís la instrucción, podés dañar un equipo, perder datos o interrumpir una consulta.
- **NOTA**: da información útil para el paso que sigue.

### Antes de empezar

Prepará estos equipos:

- La tablet Android.
- El dock USB-C con carga.
- La plaqueta PM6750 y el termómetro.
- El hub YKUSH3 y su fuente de 5 V.
- El otoscopio.
- El adaptador de audio USB y el estetoscopio.
- Auriculares con cable para el jack de la tablet.
- El APK de ONDOCTOR365 Suitcase.
- Una computadora con `adb`.

Pedí estos datos:

- El entorno de OnDoctor: Producción o Dev.
- El identificador del tótem (`external_id`).
- La URL del kiosco.
- La contraseña del tótem en el kiosco.

### Tarea 1: instalar ONDOCTOR365 Suitcase

**PRECAUCIÓN**: Instalá siempre un APK firmado con la misma clave. Con otra clave tenés que desinstalar la app, y eso borra la configuración.

1. Activá la depuración USB en la tablet.
2. Conectá la tablet a la computadora.
3. Ejecutá este comando en la computadora:

   ```bash
   adb install -r -g ondoctor365-suitcase-android-<versión>.apk
   ```

   `-g` da de entrada todos los permisos de la app (cámara, micrófono, ubicación y notificaciones), así no aparece ningún cartel al abrirla. Los permisos USB no: ésos se aceptan en la tarea 3.

4. Controlá que el comando muestre `Success`.
5. Desconectá la tablet de la computadora.

### Tarea 2: conectar los equipos

**PRECAUCIÓN**: Usá una fuente de 5,00 a 5,25 V para el hub. Otra tensión puede dañar el hub.

1. Poné el jumper de alimentación del hub en `VEXT`.
2. Conectá la fuente de 5 V al hub.
3. Conectá el dock a la tablet.
4. Conectá la alimentación del dock.
5. Conectá la plaqueta al dock.
6. Conectá el hub al dock con un cable USB 3.0 Micro-B.
7. Conectá el otoscopio al puerto 1 del hub.
8. Conectá el adaptador de audio al puerto 2 del hub.
9. Conectá el estetoscopio al jack del adaptador de audio.
10. Conectá el termómetro al puerto 3 del hub.
11. Conectá los auriculares al jack de la tablet.

### Tarea 3: aceptar los permisos USB

**PRECAUCIÓN**: Marcá siempre "Usar de forma predeterminada". Sin esa casilla, Android muestra el pedido arriba del kiosco en cada reinicio.

**NOTA**: Android muestra un pedido por equipo, de a uno: plaqueta, hub YKUSH3 y termómetro. El siguiente aparece cuando contestás el anterior.

1. Tocá el ícono de ONDOCTOR365 Suitcase.
2. Marcá "Usar de forma predeterminada" en el pedido.
3. Aceptá el pedido.
4. Hacé los pasos 2 y 3 en cada pedido que aparezca.

**NOTA**: Si la pantalla dice "Falta aceptar el permiso USB", tocá la ruedita de arriba a la derecha y **Pedir permiso USB**. En el kiosco y en el Panel Local, la fila del equipo en el panel lateral dice **Falta permiso**: tocala.

### Tarea 4: completar el configurador

**NOTA**: Se entra con **Configuración** en Inicio y el PIN. La primera vez, la configuración se abre sola. Después se abre con **USB-config** en la pantalla principal; la flecha de arriba o atrás la cierran sin guardar.

Paso Destino:

1. Tocá **Destino**.
2. En **Entorno**, elegí Producción o Dev.
3. En **Identificador del tótem**, escribí el `external_id`.
4. Tocá **Siguiente**.

Paso Órdenes:

5. Controlá que **Canal público** diga `totem.<external_id>`.
6. Tocá **Siguiente**.

Paso Plaqueta:

**NOTA**: Si nadie te indicó otro valor, dejá la ganancia en x1 y el modo en Monitor.

7. Controlá que **Puerto del otoscopio** diga 1.
8. Controlá que **Puerto del estetoscopio** diga 2.
9. Controlá que **Puerto del termómetro** diga 3.
10. Tocá **Siguiente**.

Paso Kiosco:

11. En **URL del kiosco**, escribí la URL.
12. En **Audio de la videollamada**, elegí **Auriculares (jack de la tablet)** o **Parlante de la tablet**.
13. Tocá **Guardar y aplicar**.
14. Controlá que aparezca el mensaje "Configuración guardada. El tótem la usa desde ahora."

**NOTA**: Con el permiso del hub, Berry Med apaga los puertos del otoscopio y del estetoscopio. El puerto del termómetro queda siempre encendido. Una configuración guardada antes de esta versión, que tenía el puerto del auricular, carga el termómetro en el 3.

### Tarea 5: controlar los nombres de audio

**NOTA**: Android muestra un equipo de audio sólo con su puerto encendido.

1. Tocá **Testing**.
2. En **Hub YKUSH3**, tocá **Encender** en el puerto 2.
3. Buscá la sección **Dispositivos que ve Android**.
4. En **Audio**, leé el nombre del adaptador.
5. Con los auriculares en el jack, controlá que aparezcan como "auricular(es) con cable (jack)".
6. Tocá **Apagar** en el puerto 2.
7. Tocá **← Volver**.
8. Tocá **Plaqueta**.
9. Controlá que **Nombre del adaptador del estetoscopio** coincida con el nombre leído.
10. Tocá **Kiosco**.
11. Si cambiaste el nombre, tocá **Guardar y aplicar**.

### Tarea 6: completar la puesta en marcha

Estos pasos están en la lista **Puesta en marcha** del paso Kiosco. El punto verde indica que el ítem está hecho. El punto ámbar indica que falta.

**NOTA**: Si un ítem tiene el punto verde, pasá al ítem siguiente.

1. En **Cámara y micrófono**, tocá **Dar permisos**.
2. Aceptá el permiso de la cámara.
3. Aceptá el permiso del micrófono.
4. En **Sin optimización de batería**, tocá **Evitar que se duerma**.
5. Aceptá el pedido de Android.
6. Controlá que **Servicio con cámara y micrófono para la teleconsulta** tenga el punto verde.

**NOTA**: El servicio suma la cámara y el micrófono solo. Si el punto sigue ámbar, volvé a abrir esta pantalla.

### Tarea 7: aceptar el permiso USB del otoscopio

**PRECAUCIÓN**: Hacé esta tarea después de dar el permiso de la cámara. Sin ese permiso, Android puede negar el pedido sin mostrarlo.

**PRECAUCIÓN**: Si no hacés esta tarea, el pedido aparece arriba del kiosco en la primera consulta.

**NOTA**: Con el kiosco adelante el puerto del otoscopio queda encendido, así que alcanza con aceptar el permiso una vez marcando la casilla.

1. En **Permiso USB del otoscopio**, tocá **Abrir Testing**.
2. En **Hub YKUSH3**, tocá **Encender** en el puerto 1.
3. Esperá el pedido de Android.
4. Marcá "Usar de forma predeterminada".
5. Aceptá el pedido.
6. Volvé (el punto queda verde si el puerto sigue encendido). Al salir de Testing el puerto vuelve a lo que corresponda: apagado en reposo, encendido con el kiosco.

### Tarea 8: guardar el arranque del hub

**PRECAUCIÓN**: Hacé esta tarea sólo al instalar o al cambiar el audio de la videollamada. Esta orden escribe en la memoria del hub.

1. En Testing, tocá **Guardar este arranque en el hub**.
2. Controlá que la pantalla diga "El hub guardó el arranque". El hub arranca con el estado del kiosco: los tres puertos encendidos (el 3 apagado si la llamada sale por el parlante).
3. Tocá **← Volver**.

### Tarea 9: preparar Android y OnDoctor

**PRECAUCIÓN**: Hacé esta tarea antes de elegir la app de inicio. Después, el kiosco ocupa toda la pantalla.

**NOTA**: Con un bloqueo seguro, Android no avisa el encendido y Berry Med no arranca.

1. Abrí los ajustes de Android.
2. Elegí un bloqueo de pantalla sin PIN, sin patrón y sin contraseña.
3. Sacá la app o el ajuste que abra Chrome al encender la tablet.
4. Si la marca tiene una lista propia de apps que se duermen, sacá ONDOCTOR365 Suitcase de esa lista.
5. En OnDoctor, habilitá el otoscopio o el estetoscopio para el tótem.
6. Volvé a ONDOCTOR365 Suitcase.

### Tarea 10: elegir ONDOCTOR365 Suitcase como app de inicio

**NOTA**: Después de esta tarea, Android abre **Inicio**, con las cards ONDOCTOR365, Panel Local y Configuración. Desde el kiosco se vuelve a Inicio con la casita del panel lateral (o cinco toques en la esquina de arriba a la izquierda), confirmando. El único PIN es el de **Configuración**.

1. En **ONDOCTOR365 Suitcase como app de inicio**, tocá **Elegir app de inicio**.
2. Elegí ONDOCTOR365 Suitcase.
3. Si Android pregunta, tocá **Siempre**.
4. Tocá el botón de inicio de la tablet.
5. Controlá que aparezca Inicio.

**NOTA**: Con la tablet conectada a la computadora, los pasos 1 a 3 se hacen con un comando (una vez por tablet):

```bash
adb shell cmd package set-home-activity com.guardiavirtual.berrymed/.ui.HomeActivity
```

Para volver atrás, en la tablet: **Ajustes → Apps → Apps predeterminadas → App de inicio** y elegí el inicio de Android. Para llegar a los Ajustes con ONDOCTOR365 Suitcase como inicio: **Configuración** en Inicio, el PIN, y en la ruedita **Ajustes de Android**.

**NOTA**: Hasta la versión con Inicio, la app de inicio era el kiosco (`.ui.KioskActivity`). Al instalar esta versión en una tablet que ya la tenía elegida, Android vuelve a preguntar qué app de inicio usar: elegí ONDOCTOR365 Suitcase y **Siempre**, o corré el comando de arriba.

### Tarea 11: configurar el tótem en el kiosco

1. En el kiosco, escribí el identificador del tótem.
2. Escribí la contraseña del tótem.
3. Confirmá el ingreso.

### Tarea 12: probar la tablet

1. Reiniciá la tablet con todos los equipos conectados.
2. Controlá que el kiosco aparezca solo.
3. Controlá que no aparezca un pedido de permiso USB.
4. Empezá una consulta de prueba.
5. Desconectá la plaqueta.
6. Conectá la plaqueta.
7. Controlá que la plaqueta vuelva sin tocar la pantalla.
8. Controlá que el kiosco siga adelante.

Para probar el audio y los instrumentos, seguí la sección [Probar el Panel Local en el tótem](#probar-el-panel-local-en-el-tótem).

### Si algo falla

| Problema | Causa posible | Acción |
|---|---|---|
| El kiosco dice "Falta la URL del kiosco". | La URL no está guardada. | Hacé la tarea 4, pasos 11 a 14. |
| La pantalla dice "Falta aceptar el permiso USB". | Un equipo no tiene permiso. | Tocá la ruedita de arriba a la derecha y **Pedir permiso USB**. |
| El médico no ve el otoscopio. | El otoscopio no está habilitado para el tótem. | Hacé la tarea 9, paso 5. |
| El médico no ve el otoscopio. | El otoscopio no tiene permiso USB. | Hacé la tarea 7. |
| El otoscopio no transmite en la videollamada y aparece un pedido de permiso. | Falta el permiso USB del otoscopio. | Aceptá el pedido marcando "Usar de forma predeterminada". El puerto queda encendido: el próximo **Encender** del kiosco lo publica. Si se cerró el pedido, la teleconsulta lo vuelve a hacer aparecer apagando y encendiendo el puerto; también **Pedir permiso USB** en la ruedita. Si no aparece, hacé la tarea 7. |
| El kiosco dice que no se pudo abrir y no hay conexión. | La tablet no está conectada al wifi. | Conectá el wifi. El kiosco se recarga solo. Si no, la casita (o cinco toques) y **Recargar**. |
| No se escucha la videollamada. | No hay auriculares en el jack de la tablet. | Enchufá los auriculares en el jack de la tablet. |
| El estetoscopio no suena. | No hay auriculares en el jack de la tablet. | Enchufá los auriculares en el jack de la tablet. Después tocá **Parar** y **Escuchar**. |
| El termómetro no mide. | El termómetro no está en el puerto 3 del hub o el puerto está apagado. | Controlá que esté en el puerto 3 y que su luz del hub esté encendida. Si está apagada, mirá las líneas `[YKUSH]`: Berry Med lo enciende solo en menos de un segundo. Controlá que **Puerto del termómetro** diga 3. |
| Un puerto no cambia. | El hub no contesta. | Mirá las líneas `[YKUSH]` con `adb logcat -s BerryMed`. |

## Pantalla principal

Con los colores, las letras y los botones del [Panel Local](#panel-local), para que se lean como una sola app:

- **Cabecera**: la **flecha**, que hace lo mismo que atrás (cierra USB-config o vuelve a [Inicio](#inicio)); el breadcrumb **Inicio › Configuración** (con **› USB-config** si el formulario está abierto; Inicio y Configuración se tocan para volver ahí); el título "Configuración del Maletín de atención" y, debajo, **Última actualización de USB-config** con la fecha y la hora del último **Guardar y aplicar** (el sonido del panel lateral no la cambia; si se guardó antes de esta versión dice "sin registro todavía"); los chips **Plaqueta**, **Pusher** y **Termómetro** (punto verde conectado, ámbar conectado sin mediciones todavía, gris sin conectar) y la **ruedita**, con **Pedir permiso USB**, **Evitar que se duerma** y **Ajustes de Android** (con Berry Med como pantalla de inicio, el camino a los ajustes de la tablet).
- **Permisos y red al abrir**: Inicio, la pantalla principal, el kiosco y el Panel Local piden juntos, al abrirse, los permisos de la app que falten (cámara, micrófono, ubicación y, desde Android 13, notificaciones). Desde la 1.6.0, si después de 10 s al abrir la app no hay internet, aparece **El maletín no tiene internet** con el **Internet del maletín** (la red del módem del maletín, que se carga en Configuración → **Conexión y redes**), **Conectar a otra red Wi-Fi**, **Probar conexión** (puntaje de 1 a 100) y **Ahora no**. El mismo cartel sale al entrar a ONDOCTOR365 sin conexión y al tocar el Wi-Fi del panel lateral. Si el Internet del maletín no tiene servicio (sin saldo o sin señal), ofrece primero otra red. No aparece arriba del PIN de Configuración, de la espera del Panel Local ni de otro diálogo.
- **Vitales**: FC, SpO₂, Resp, Temp y PA en tarjetas, cada una en su color fijo, como en el panel.
- **Estado**: lo que hace la plaqueta, el último dato, Pusher, el termómetro, el hub, la sesión y el último envío.
- **Botones**: **USB-config** (abre la configuración) y **Testing**. ONDOCTOR365 y el Panel Local se abren desde [Inicio](#inicio).

## Configuración

Se abre con **USB-config**, como una capa sobre la pantalla principal; la flecha de arriba o atrás la cierran sin guardar. Se abre sola la primera vez (sin el identificador del tótem), desde el kiosco sin URL (**Abrir la configuración**) y desde la card ONDOCTOR365 de Inicio si falta la URL (con el PIN). En cuatro pasos:

- **Destino**: el entorno de OnDoctor, el identificador del tótem (su `external_id`) y la URL base de la API. Elegir el entorno completa la URL base, la clave y el cluster de Pusher; se pueden cambiar a mano antes de guardar:

  | Entorno | URL base | Clave de Pusher | Cluster |
  |---|---|---|---|
  | Producción | `https://portal.ondoctor365.com/api/v1/webhooks/totem` | `b5b07bcf4eb9935b29c7` | `sa1` |
  | Dev | `https://portal-dev.ondoctor365.com/api/v1/webhooks/totem` | `37b143a0f816ccba0eb2` | `sa1` |

  La URL base tiene que empezar con `https://` y no terminar en `/metrics`; la pantalla muestra cómo queda armada. La ruta `medical_devices` del `readme.txt` del exe es de la plataforma anterior. OnDoctor no pide usuario ni contraseña para recibir mediciones, así que el `POST` va sin autenticación.
- **Órdenes**: la clave de Pusher (viene del entorno), el cluster (un desplegable, `us2` o `sa1`; por defecto `sa1`), el canal y los nombres de los eventos de inicio y fin. El canal se arma solo como `totem.<external_id>` con el identificador de Destino, y lo sigue mientras nadie lo cambie a mano. Tiene que ser público: un canal `private-` o `presence-` no se conecta y la pantalla lo marca. La clave del exe viejo es de otra plataforma y no recibe las órdenes de OnDoctor.
- **Plaqueta**: la ganancia y el modo de ECG, la ganancia de respiración, el modo de presión y la presión de inflado. La ganancia y el modo se aplican apenas se guardan, sin reconectar. Abajo, en qué puerto del hub YKUSH3 va el otoscopio, el estetoscopio y el termómetro (uno distinto para cada uno; el del termómetro, **Puerto del termómetro**, queda siempre encendido); bajo **Estetoscopio**, cómo se llaman para Android el adaptador y, de respaldo, un auricular USB (se leen en Testing → Dispositivos que ve Android; por defecto `USB Audio` y `H390`); y el PIN de la configuración, el que pide Inicio (`1515` si se deja vacío).
- **Kiosco**: la **URL del kiosco** (la misma que abría Chrome, con el slug de la organización; vacía o `http(s)://` con dominio), el **audio de la videollamada** (Auriculares, el de fábrica, o Parlante de la tablet; con Auriculares la llamada sale por el jack de la tablet si hay algo enchufado, si no por un auricular USB de respaldo si hubiera y, si tampoco, por el parlante; con Parlante sólo la llamada va al parlante y el estetoscopio del Panel Local sigue por los auriculares) y la **puesta en marcha**, una lista con un punto verde (hecho), ámbar (falta) o gris (Berry Med no lo puede ver ahora) que se recalcula al volver a la pantalla:
  - **Cámara y micrófono**: los dos permisos otorgados. **Dar permisos** pide los que faltan; si Android ya no muestra el diálogo, abre los ajustes de la app.
  - **ONDOCTOR365 Suitcase como app de inicio**: el botón de inicio abre ONDOCTOR365 Suitcase. **Elegir app de inicio** abre la lista de apps de inicio de Android.
  - **Servicio con cámara y micrófono para la teleconsulta**: el servicio ya los sumó (en Android 10 o menos no hace falta). Se resuelve solo con esta pantalla adelante y los permisos dados.
  - **Sin optimización de batería**: lo mismo que **Evitar que se duerma**, en el menú de la ruedita de arriba a la derecha de la pantalla principal.
  - **Permiso USB del otoscopio**: verde si el otoscopio está enchufado y Berry Med tiene su permiso USB, ámbar si está enchufado sin permiso, gris si no está (su puerto apagado), y el texto dice cuál de los tres es. Si quedó marcada la casilla "Usar de forma predeterminada" Berry Med no lo puede saber. Con el kiosco adelante su puerto queda encendido, así que alcanza con aceptarlo una vez marcando "Usar de forma predeterminada": se enciende en Testing, se acepta y se apaga; **Abrir Testing** lleva ahí. El pedido es uno solo, el de Android con la casilla; si se cerró sin aceptar, **Pedir permiso USB** lo hace aparecer de nuevo.
  - **Configurar el tótem en el kiosco**: Berry Med no lo puede saber. La primera vez el kiosco pide el identificador y la contraseña del tótem, porque no usa la sesión de Chrome. **Abrir el kiosco** se habilita con la URL guardada.

  Abajo, lo que va **fuera de la tablet**: en OnDoctor, el otoscopio o el estetoscopio habilitados para el tótem; sacar lo que abra Chrome al prender (modo kiosco, app de administración); y cómo volver a la configuración desde el kiosco.

Todo queda guardado en la tablet. La pantalla también muestra los signos vitales, si la plaqueta está funcional, el último dato, la conexión con Pusher, el termómetro, el hub YKUSH3 y el resultado del último envío.

## Uso de batería

En Configuración, el botón **Uso de batería** (plan 20) abre la carga del maletín en el tiempo:

- **Ahora**: el porcentaje, el rayito si carga y, en palabras, cuánto queda o cuánto falta para llenarse.
- **Resumen**: la última carga completa, el uso desde que se desenchufó y, en las últimas 24 h, cuánto estuvo con batería, enchufada y sin datos.
- **Gráfico** de 24 h o 7 días: la carga de 0 a 100 %, las líneas de 25 % y 10 %, los tramos enchufada en verde y, sin línea, los huecos (la tablet apagada o sin monitor). Al tocarlo muestra la hora y el porcentaje.
- **Estado de la batería**: salud (cuánto guarda hoy respecto de nueva), ciclos, temperatura, modelo, fabricante y fecha de fabricación.
- **Eventos**: los últimos 20 (cargador, carga completa, bajó a 25 % o a 10 %, se sacó o se puso la batería, agotada).
- **Avanzado**, plegado: tensión, corrientes, celdas y su desbalance, la tensión y la corriente de carga que pide la batería y los contadores del bus del monitor.

El historial queda **sólo en la tablet**, una muestra por minuto y una más con cada aviso del monitor, 7 días (`filesDir/battery/`, un archivo por día). Mientras la pantalla está abierta, el monitor se consulta cada 5 s.

## Instalar y dejarla sola

Para preparar una tablet nueva, seguí [Configuración paso a paso](#configuración-paso-a-paso). Esta sección explica el motivo de cada requisito.

1. **Abrir ONDOCTOR365 Suitcase una vez después de instalarla.** Android no le avisa el encendido a una app que nunca se abrió.
2. **Aceptar el permiso USB de la plaqueta, el termómetro, el hub YKUSH3 y el otoscopio marcando "Usar de forma predeterminada".** Android da el permiso por cada conexión: después de un reinicio, cada equipo vuelve como un dispositivo nuevo. Con la casilla marcada lo da solo. Para eso abre una pantalla de Berry Med que no muestra nada y se cierra enseguida, así que el kiosco queda adelante. Sin la casilla, cada reinicio muestra un pedido de permiso arriba del kiosco. El adaptador del estetoscopio y el auricular no piden permiso: Android los maneja como audio. El otoscopio sí, por si la tablet no lo lista como cámara (ver [Panel Local](#panel-local)); con el kiosco adelante su puerto queda encendido y el pedido aparece arriba del kiosco, así que conviene provocarlo una vez al instalar, encendiendo el puerto en Testing → Hub YKUSH3 (el paso Kiosco lo recuerda y tiene el botón). Aceptar el permiso, marcar la casilla y apagar el puerto; si no se apaga, queda encendido hasta el próximo reposo. Para el otoscopio el pedido es uno solo, el de Android con la casilla: Berry Med no lo pide por su cuenta. Si se cerró sin aceptar, **Pedir permiso USB** lo hace aparecer de nuevo: apaga y enciende el puerto del otoscopio unos 2 s y Android lo ve como recién conectado (sin YKUSH3, Berry Med lo pide con un pedido sin casilla, que vale hasta que se desenchufa).

   Conviene abrir el Panel Local una vez y aceptar el permiso de la cámara **antes** de aceptar el permiso USB del otoscopio: en Android 10 o más, Android puede negar sin diálogo el permiso USB de un dispositivo de video si la app todavía no tiene el de cámara.

   Los pedidos van **de a uno**, en el orden plaqueta, hub YKUSH3 y termómetro: Android muestra un solo diálogo por vez y, si le llegan varios juntos, abre uno y los demás se pierden sin respuesta (se vio en la tablet al reiniciar). El siguiente sale cuando se contesta el anterior, aceptado o rechazado, o al minuto si nadie lo contestó. Cada equipo se pide una sola vez, para no tapar el kiosco una y otra vez. Si alguien rechaza o cierra el pedido, la pantalla de Berry Med dice "Falta aceptar el permiso USB" y el panel lateral dice **Falta permiso** en la fila del equipo; se resuelve tocando esa fila o con **Pedir permiso USB**, en el menú de la ruedita de arriba a la derecha de la pantalla principal, que vuelve a pedir todo lo que falta, también en fila. Un equipo sin permiso no frena a los demás.

   Android no conserva estos permisos al reiniciar si no quedó marcada la casilla, y una app común no puede evitar el diálogo: eso necesitaría algo a nivel sistema (ver `docs/decisiones.md`).
3. **Completar el paso Kiosco de la configuración** (ver [Configuración](#configuración)): cargar la URL del kiosco, guardar y dejar en verde la lista de puesta en marcha (permisos de cámara y micrófono, Berry Med como app de inicio, el servicio con cámara y micrófono y sin optimización de batería), abrir el kiosco para configurar el tótem y resolver lo que va fuera de la tablet. La optimización de batería es imprescindible: si Android cierra el servicio, sólo puede volver a levantarlo si la app está excluida.
4. **Sacar a ONDOCTOR365 Suitcase de las listas propias de la marca.** Algunas marcas tienen, además de la optimización de batería de Android, su propia lista de apps que se duermen.
5. **Sin bloqueo con PIN, patrón ni contraseña.** Con bloqueo seguro Android no avisa el encendido hasta que alguien desbloquea, y la app no arranca.
6. **Instalar siempre un APK firmado con la misma clave.** Si cambia la clave hay que desinstalar, y eso borra la configuración.
7. **Probarlo con el kiosco adelante**: reiniciar la tablet con todo enchufado (tiene que abrir el kiosco solo) y, con una consulta andando, desenchufar y volver a enchufar la plaqueta. En los dos casos la plaqueta tiene que volver sola, sin tocar la pantalla y sin que el kiosco quede tapado.

Para ver qué está haciendo, con la tablet conectada a una computadora:

```bash
adb logcat -s BerryMed
```

El servicio corre siempre como `connectedDevice`. `dataSync` no sirve: en Android 15 no puede arrancar al encender la tablet y tiene un tope de 6 horas por día. Cuando una pantalla de Berry Med está adelante (el kiosco, la principal, Testing o el Panel Local) y los permisos están otorgados, pasa a `connectedDevice|camera|microphone` y ya no baja; Android no deja sumar esos tipos desde segundo plano ni al encender la tablet. Como el kiosco es la app de inicio, eso pasa solo apenas arranca.

## Testing

El botón **Testing** de la pantalla principal abre un panel para comprobar, en la tablet, que cada equipo transmite, antes de que nada se procese y se mande. No abre puertos propios: muestra lo que el servicio ya está leyendo.

- **Iniciar prueba** frena los `POST` de prueba de cada 10 s mientras el panel está abierto. Pusher sigue conectado: si llega un `start-monitoring`, gana la consulta y la prueba se corta sola. Con una consulta enviando o con el [Panel Local](#panel-local) abierto, la prueba no arranca. Al salir de la pantalla la prueba se corta y, si quedó una presión midiendo, se manda STOP.
- **Una tarjeta por medición de la plaqueta.** ECG, SpO₂, respiración y temperatura muestran el valor, las muestras por segundo y un punto verde si llegaron datos en los últimos 3 s. **Probar** mira 5 s de tramas y da OK o el motivo:

  | Medición | OK si en 5 s | Si no |
  |---|---|---|
  | ECG | llegan 200 muestras/s o más y los electrodos están puestos | "No llega la onda", "Llegan N muestras/s", "Electrodos sueltos" |
  | SpO₂ | llegan la onda y los valores, con saturación | "No llega la onda", "Sin dedo en el sensor" |
  | Respiración | llega la onda | "No llega la onda de respiración" |
  | Temperatura | llegan tramas con valor | "La plaqueta no manda temperatura", "Sensor sin conectar" |

  Los umbrales de SpO₂ y respiración son provisorios: alcanza con que llegue la onda.
- **Presión**: **Medir** y **Parar** infla y desinfla de verdad, con los mismos plazos que una medición pedida por Pusher. Con una consulta enviando o con el Panel Local abierto, **Parar** no hace nada y lo dice: la presión la pidió el médico o quien atiende en el panel.
- **Termómetro**: la última lectura, hace cuánto llegó y la última línea cruda. Sólo manda cuando alguien aprieta el gatillo.
- **Hub YKUSH3**: **Leer estado** consulta los tres puertos sin cambiarlos; **Encender** y **Apagar** conmutan cada puerto, y la pantalla dice qué equipo lleva cada uno según la configuración. Con una consulta enviando o con el [Panel Local](#panel-local) abierto (pantalla dividida, o Testing que quedó abierto atrás) no se cambia ningún puerto y lo dice: se le podría apagar el otoscopio o el estetoscopio a quien atiende. **Leer estado** y **Guardar este arranque en el hub** andan igual, porque no tocan los puertos. La fila del termómetro dice "termómetro · se vuelve a encender solo": **Apagar** anda, como prueba a mano, y el servicio lo vuelve a encender en el segundo siguiente. El servicio lleva los puertos a su estado la primera vez que el hub se puede usar (con permiso) y cuando el kiosco queda adelante o deja de estarlo; la salida de audio ya no cambia ningún puerto. **Con el kiosco adelante**, otoscopio y estetoscopio encendidos (`[YKUSH] Puertos con el kiosco: …`); **en reposo**, con cualquier otra pantalla adelante, apagados (`[YKUSH] Puertos en reposo: …`). En los dos, el termómetro encendido; un puerto libre queda como está. El diálogo del PIN del kiosco no cambia nada. Si hay una consulta enviando, **la pantalla Testing abierta** (aunque la prueba no haya empezado), el Panel Local abierto o la teleconsulta publicando, sólo enciende el termómetro (encender no le saca nada a nadie, también si el hub se reconecta) y lo demás lo hace apenas se libere: nunca se apaga un equipo en plena llamada. Así, un puerto encendido a mano en Testing queda encendido mientras se está ahí (antes el reposo lo apagaba y el pedido de permiso del otoscopio aparecía y se iba); al salir de Testing los puertos vuelven a lo que corresponda (`[YKUSH] Se cerró Testing: …`). **Guardar este arranque en el hub** guarda el estado del kiosco (con el termómetro encendido) en la memoria del hub, porque la tablet arranca en el kiosco, para los segundos entre que recibe energía y arranca el servicio; dice en pantalla si el hub aceptó. Sale sólo con ese botón: es persistente y no se puede leer antes.
- **Dispositivos que ve Android**: los dispositivos USB con sus interfaces y permiso, los dispositivos de audio (tipo, nombre, entrada o salida, frecuencia) y las cámaras con su orientación. Sirve para validar el armado antes del Panel Local: si las placas de audio USB conviven y si el otoscopio aparece como cámara externa. Se renueva cada 3 s.
- **Teleconsulta (LiveKit)**: si el servicio tiene cámara y micrófono, el estado de la sala (desconectada, conectando, conectada, error) con su nombre y a qué hora se vio el token y a qué hora vence para entrar (el token nunca se muestra), qué pista publica, los cuadros por segundo del otoscopio, el nivel del estetoscopio, si Android silencia la captura y el último error. Abajo, una **prueba manual** con **Servidor** y **Token** y los botones **Publicar otoscopio**, **Publicar estetoscopio** y **Cortar**: hace lo mismo que el token del kiosco, para probar con un servidor LiveKit propio y un token de `lk token create`. Sigue con Testing cerrado hasta **Cortar**, hasta que se abra el Panel Local o hasta que el kiosco muestre un token; mientras tanto, las órdenes de Pusher para los instrumentos se ignoran.
- **Transmisión (no se envía)**: la URL y el JSON que saldría, con su tamaño, y **Copiar JSON**.
- **Consola**: los últimos logs del servicio, los mismos de `adb logcat -s BerryMed`.

## Panel Local

Para atención **presencial, sin teleconsulta**: el médico o el enfermero que está al lado del paciente ve en la tablet todos los instrumentos en vivo, sin el kiosco adelante. Es una cosa o la otra: con el panel abierto la tablet no hace teleconsulta.

- **Cómo se entra.** ONDOCTOR365 Suitcase pone tres íconos en la tablet, con el mismo dibujo sobre fondos distintos: **ONDOCTOR365 Suitcase** (verde) abre [Inicio](#inicio), **Panel Local** (azul) abre directo el panel para la atención presencial y **ONDOCTOR365** (violeta) abre el kiosco del paciente. Al panel también se entra con la card **Panel Local** de Inicio. Al salir (Finalizar, Volver, atrás o la casita del panel lateral) vuelve a Inicio. Si la tablet arrancó sin pasar por ONDOCTOR365 Suitcase, el panel levanta el servicio.
- **Sin PIN.** Entra directo, cada vez que vuelve al frente arranca de cero (el PIN es sólo para [Configuración](#inicio)). Con una consulta enviando no entra: muestra una pantalla de espera con "Hay una consulta enviando: el Panel Local espera a que termine." y **Volver**, y entra sola apenas la consulta termina.
- **Qué muestra.** Pantalla apaisada, a pantalla completa, siempre oscura y sin apagarse, pensada para 1280×800 dp (en otras tablets se estira la parte izquierda y los vitales quedan en 312 dp). A la derecha va el [panel lateral](#panel-lateral): con él abierto el Panel Local mide 984 dp y con el riel 1216 dp. La pantalla de espera y el diálogo de Finalizar tapan sólo el Panel Local, no el panel lateral. Nada scrollea. Cada vez que se desbloquea arranca en blanco, sin nada de la persona anterior: sin ondas de antes, sin temperatura, sin presión (se ve sólo la que se pida con **Medir** desde que se abrió), con el estetoscopio en **Corazón** y el volumen en 6, el ECG en 25 mm/s, 10 mm/mV y las siete derivaciones, y el ECG a la vista. La cámara de la tablet (frontal o trasera) queda como estaba: no es un dato del paciente.
  - **Cabecera**: la hora y la fecha y, a la derecha, **Finalizar**. Los chips de los equipos ya no están: el estado de cada uno se ve en el panel lateral.
  - **ECG en espera**: cada vez que se entra al panel el ECG arranca en espera, con la grilla apagada, sin ondas y **Congelar** deshabilitado, para no mirar líneas verdes quietas. **Iniciar medición**, o tocar en cualquier lado del ECG, lo arranca (la tira de abajo de los dispositivos sigue lo mismo). Midiendo, si no hay señal (electrodos sueltos según la plaqueta, o la II plana: menos de 0,1 mV de variación en los últimos 2 s), las ondas pasan a gris con el aviso "Sin señal · revisá los electrodos"; vuelven a verde solas apenas hay señal. **Detener**, abajo a la derecha del ECG mientras mide, lo vuelve a la espera (si estaba congelado, lo descongela). Un doble toque no deshace el primero: en Iniciar/Detener del ECG y en **Medir**/**Cancelar** de la presión, un segundo toque dentro de 0,7 s se ignora (antes, Medir dos veces cancelaba la medición recién empezada y Detener dos veces volvía a arrancar el ECG).
  - **ECG**: con el panel lateral abierto la barra del ECG va en dos filas (arriba ECG, la señal y Congelar; abajo las derivaciones, la velocidad y la ganancia) y con el riel en una. Las derivaciones con barrido como un monitor, sobre una grilla de 1 mm y 5 mm medida con la densidad real de la pantalla. Se elige ver la II sola, las tres de los miembros o las siete; la velocidad (12,5, 25 o 50 mm/s) y la ganancia (5, 10 o 20 mm/mV). Arriba dice si la señal es buena, débil o no hay. **Congelar** deja quieto el trazo con la hora en que se congeló (la plaqueta sigue mandando y la FC sigue cambiando) y **Reanudar** vuelve a barrer desde el principio.
  - **Vitales**, siempre en el mismo lugar a la derecha: **FC** (con los electrodos sueltos o el código de arritmia que informa la plaqueta), **SpO₂** con el pulso, **respiración**, **presión** y **temperatura**. La presión muestra el último resultado con la media entre paréntesis y la hora ("10:07 · hace 4 min", "recién"); **Medir** la pide y, mientras mide, se ve la presión del manguito, si está inflando o midiendo, una barra y **Cancelar**. Si terminó sin presión (manguito flojo, demoró, se canceló) dice "Última medición sin resultado". La temperatura es la del termómetro infrarrojo, con la hora de la lectura; desconectado, la tarjeta queda punteada.
  - **Dock** con el otoscopio, el estetoscopio y la cámara de la tablet, siempre los tres. Cada uno dice su estado ("En vivo", "Escuchando", "Lista", "desconectado"); sin el equipo no abre. Tocar uno lo **abre** en lugar del ECG, con una **tira de ECG** de la derivación II y la FC debajo; se vuelve con **← ECG**, **Ver ECG**, el mismo tile o el gesto de atrás. Abrir un dispositivo no lo enciende y volver al ECG no lo apaga: el otoscopio sigue transmitiendo y el estetoscopio sigue sonando.
  - La **cámara** de la tablet: vista previa, siempre con la cámara frontal, y **Congelar** para mirar una imagen quieta. Pide el permiso de la cámara la primera vez.
  - **Capturas** del otoscopio y de la cámara, en dos pasos: **Congelar** deja la imagen quieta ("CONGELADO · sin guardar") y ahí **Guardar captura** la agrega a la lista de ese dispositivo con la hora y vuelve al vivo, o **Descartar y volver** sigue en vivo sin guardarla. Abajo se ven las últimas cuatro en miniatura con la cuenta total; tocar una la muestra en el visor hasta **Volver al vivo**. Viven sólo en memoria (las anteriores a la última quedan como miniatura) y se descartan al finalizar o al bloquearse el panel; cambiar de dispositivo no las borra.
  - El **otoscopio**: abrir su panel lo enciende solo (el otoscopio prende al recibir los 5 V del puerto, sin tocar su botón ni elegir nada en su pantalla) y **Encender** queda para volver a prenderlo después de Apagar. Encender prende su puerto en el YKUSH3, que es enchufarlo y prender su luz, y espera hasta 30 s a que Android lo vea. Si estaba apagado lo enciende; si ya estaba encendido no lo toca. El otoscopio no manda imagen hasta que alguien elige **«Computer»** en su propia pantalla, y al elegirlo se desenchufa y se vuelve a enchufar solo: mientras tanto el panel dice «Esperando imagen» y muestra «Prendé el otoscopio y elegí «Computer» en su pantalla.»; cuando el otoscopio se reconecta, el panel lo abre de nuevo solo (`[OTOSCOPIO] Se reconectó …`) y recién con imagen dice «En vivo». Si no aparece, apaga el puerto si lo encendió el panel y lo dice; si aparece por USB sin permiso, vuelve a pedirlo, deja el puerto encendido y dice que falta aceptar el permiso USB. La imagen va en un círculo, a 800×800 o la más cercana que ofrezca (más grande se come el ancho de banda del USB que comparte con la plaqueta). **Congelar** deja la imagen quieta para guardarla o descartarla (ver Capturas) y **Apagar** suelta la cámara y apaga el puerto si lo encendió el panel. Mientras está encendido, la cámara de la tablet queda en pausa (Android no garantiza dos cámaras abiertas a la vez) y vuelve sola al apagarlo. Hay dos caminos para el video y se eligen solos: si la tablet lista el otoscopio como cámara externa, va **por Camera2**; si no, **por UVC**, directo por USB con su permiso. Por los dos se piden 30 cuadros por segundo si el otoscopio los ofrece. El encabezado dice cuál usó y, desde el primer segundo, los cuadros por segundo que llegan ("En vivo · UVC · 30 cuadros/s"). Como el dispositivo USB aparece un momento antes que la cámara, se esperan 2 s a que aparezca la cámara antes de ir por UVC. Sin YKUSH3 se intenta directo. Al salir del panel el puerto queda como estaba antes de abrirlo.
  - El **estetoscopio**: **Escuchar** enciende en el YKUSH3 el puerto del adaptador si está apagado y, si lo encendió, espera hasta 5 s a que Android vea la placa de audio; si no encendió nada, usa lo que hay. Después empieza a sonar por los auriculares enchufados en el jack de la tablet o, si no hay nada ahí, por un auricular USB de respaldo si hubiera, con el fonocardiograma en vivo. La salida se elige al tocar Escuchar: si se enchufan o desenchufan los auriculares en plena escucha, hay que Parar y Escuchar de nuevo. Con los auriculares en el jack, la espera es sólo por el adaptador. El **filtro** se cambia en vivo, sin cortar la escucha: **Corazón** (20 a 250 Hz, el de arranque), **Pulmón** (100 a 1000 Hz, para que los latidos no tapen los ruidos respiratorios) y **Amplio** (20 a 1000 Hz); el visor dice cuál está puesto. El **volumen** va de 0 a 10 con − y + (5 deja la señal como llega, 10 la duplica y 0 es silencio; arranca en 6). **Grabar todavía no está disponible** (`PanelUi.RECORDING_AVAILABLE` en falso): mientras escucha, Escuchar queda apagado, se corta con Parar y la lista de grabaciones no se ve. Lo que sigue vale para cuando se habilite. Mientras escucha, el botón principal es **Grabar 15 s**: graba lo que suena, ya filtrado y con el volumen, con la cuenta regresiva en el botón y en el dock ("Grabando · 12 s"), y al terminar la agrega a la lista con su filtro y su hora; tocarlo mientras graba corta y guarda lo que lleva. Mientras graba, el filtro no se cambia (la grabación lleva su nombre). Debajo del fonocardiograma se ven las últimas tres grabaciones: tocar una la **reproduce por los auriculares**, con el mismo orden (si se estaba escuchando, primero para la escucha) y tocarla otra vez la para; sin auriculares no se reproduce y lo dice. Las grabaciones viven sólo en memoria y se descartan al finalizar o al bloquearse el panel. **Parar** deja de escuchar sin tocar los puertos (si estaba grabando, guarda lo que lleva si pasó de 1 s); al salir del panel se apagan los puertos que encendió el panel. Pide el permiso del micrófono la primera vez. Sin auriculares, ni en el jack ni el USB, no suena (el parlante de la tablet se acoplaría con el estetoscopio): sólo se ve la onda y el panel lo dice. El adaptador y el auricular USB se eligen por el nombre configurado, nunca el micrófono ni el parlante por defecto, y ni el micrófono del auricular USB ni el del jack hacen de estetoscopio. Sin YKUSH3 se intenta directo.
  - **Finalizar** pregunta antes de cerrar; **Finalizar sesión** cierra el panel (como hacía Salir) y **Cancelar**, tocar afuera o el gesto de atrás vuelven al panel.
- **Qué no hace.** No identifica al paciente, no guarda nada (ni las imágenes congeladas ni el sonido: lo que se capture o grabe en el panel vive sólo mientras está abierto y se descarta al finalizar o al bloquearse), no envía nada a OnDoctor y no tiene PDF. **No tiene alarmas**: ni límites de FC ni colores de alarma, el color de cada número es fijo. El termómetro infrarrojo no tiene botones: manda una lectura cuando alguien aprieta el gatillo, y la tarjeta sólo dice si está conectado y la última lectura. Mientras está abierto no sale ningún `POST`, ni siquiera el de prueba de cada 10 s, y se ignoran `start-monitoring`, `stop-monitoring` y `start-blood-pressure` (quedan en la consola). Si estaba abierto Testing, la prueba se corta; con el panel abierto, Testing no deja iniciar otra, porque el panel está atendiendo a un paciente. Al salir (con **Finalizar**, el gesto de atrás desde el ECG o cambiando de app) todo vuelve a la normalidad y, si quedó una presión midiendo, se manda STOP.
- **La escala del ECG es la del papel, en milímetros reales.** 25 mm/s son 25 mm de pantalla por segundo, no una aproximación en dp. La escala vertical, en cambio, es aproximada: la plaqueta manda cada muestra como un byte de 0 a 255 con la línea de base en 128 y no documenta cuántos milivoltios son. El papel supone 40 unidades por mV; la ganancia sirve para ajustarlo a ojo.
- **Tipografía e íconos**: Barlow y Barlow Semi Condensed (licencia OFL, en `app/src/main/res/font/`, con sus licencias en `app/src/main/assets/fonts/`) e íconos de Material Symbols Rounded (Apache 2.0).

## Panel lateral

Una columna fija a la derecha, en [Inicio](#inicio), en el [kiosco](#kiosco) y en el [Panel Local](#panel-local), con cuatro cosas siempre a la vista. Al abrir la app aparece **cerrado**, en un **riel** de 64 dp con los mismos estados en íconos; tocar el riel lo abre (296 dp) y el botón de arriba lo vuelve a cerrar. Abierto o cerrado se mantiene al pasar del kiosco al panel y vuelve al riel al reiniciar la app. Tiene fondo azul oscuro con un borde celeste, para distinguirlo del resto. Debajo del botón de arriba va la **casita**, que lleva a [Inicio](#inicio) (en el panel abierto, al lado del botón de cerrar). No se abre solo cuando algo pasa a rojo: movería la página en medio de una llamada.

- **Wi-Fi**: el nombre de la red, si la señal es buena o débil (cuatro barras: 4 desde −60 dBm, 3 hasta −70, 2 hasta −80 y 1 por debajo; débil es una barra), "Sin internet" si Android no comprobó que la red llega a internet y "Sin Wi-Fi" si no hay. La cabecera se toca siempre, con red o sin red (el chevron se ve siempre, con red al lado de las barras), y abre el panel de Wi-Fi de Android encima de Berry Med, con la lista de redes y la clave; en el riel, el ícono del Wi-Fi hace lo mismo. El nombre necesita el **permiso de ubicación**, que se pide al abrir junto con los demás: sin él, Android lo esconde, el panel dice "Wi-Fi conectado" y "Falta permiso", y tocar la cabecera pide la ubicación (o abre los ajustes de la app si Android ya no deja pedirla). Lo lee de la red por defecto con su propio `NetworkCallback` (`WifiWatch`).
- **Batería**: la carga del maletín, solo el porcentaje («56%»), en naranja con 25 % o menos y en rojo con 10 % o menos, con un rayito mientras carga. Sin datos, «—». Con 25 % y con 10 % sale un aviso (ver [plan 20](docs/planes/plan-20-bateria.md)).
- **Modo**: **Remoto** (el kiosco de ONDOCTOR365, teleconsulta) o **Local** (el Panel Local, presencial; "esperando la consulta" mientras espera que termine una consulta enviando), con el botón para pasar al otro:
  - **Remoto → Local**: pregunta "¿Pasar al Panel Local?" y con **Cambiar** abre el Panel Local, sin PIN. Con una consulta enviando o la teleconsulta en una sala, el botón queda bloqueado (punteado, con candado) y dice "Hay una consulta en curso. Terminala para cambiar.".
  - **Local → Remoto**: con el panel desbloqueado pregunta "¿Volver a ONDOCTOR365?" y con **Volver** hace lo mismo que **Finalizar** (se detiene el ECG, se apagan el otoscopio y la cámara, se descartan capturas y grabaciones) y abre el kiosco. Desde la pantalla de espera vuelve sin preguntar: todavía no empezó nada.
- **Dispositivos**: SpO2, ECG, Presión, Temperatura, Otoscopio, Estetoscopio y Hub USB, con un conteo de los que están en verde ("6/7"). Verde con punto lleno, ámbar con punto lleno y rojo con aro hueco y la fila marcada, para que no se distingan sólo por el color. De dónde sale cada uno:
  - **SpO2, ECG y Presión**: la plaqueta. "Conectado" si mandó datos en los últimos 3 s, "Conectando" si está conectada sin datos frescos, "Desconectado" si no. El ECG dice además "Electrodos sueltos" (ámbar).
  - **Temperatura**: el termómetro infrarrojo, conectado o no.
  - **Otoscopio y Estetoscopio**: "En vivo" encendido o escuchando, "Conectando" mientras arranca, "Conectado" enchufado. En el Panel Local, con el YKUSH3, "Listo": sus puertos arrancan apagados y se encienden al abrirlos, y eso no es un error. Sin YKUSH3, "Sin hub"; con el YKUSH3 en el kiosco y sin el equipo, "Desconectado".
  - **Hub USB**: el YKUSH3 enchufado y con permiso.
  - **Falta permiso** (ámbar, no el rojo de desconectado): el equipo está enchufado pero sin permiso, y la fila se toca para pedirlo. La plaqueta (SpO2, ECG y Presión), el hub y el termómetro, por el permiso USB: tocar la fila vuelve a pedir en fila lo que falta, como **Pedir permiso USB** pero sin tocar el otoscopio. El otoscopio, por su permiso USB (se apaga y enciende su puerto para que Android lo pida con la casilla) o por el de la cámara de la app. El estetoscopio es audio y no lleva permiso USB: lo que le puede faltar es el micrófono. Los permisos de la app se vuelven a pedir al tocar la fila; si Android ya no deja (rechazado dos veces), se abren los ajustes de la app.
  - El rojo es la única excepción al "sin alarmas" del Panel Local: un instrumento desconectado es algo para resolver antes de atender.
- **Sonido**: **Auricular** o **Altavoz**, en los dos modos. Con Auricular todo suena por el auricular; con Altavoz la videollamada va por el altavoz y el micrófono de la tablet, y el estetoscopio sigue en el auricular (por el parlante se acopla). Es el mismo ajuste que "Sonido de la videollamada" de la configuración (`callAudioOutput`: Altavoz es "parlante"), se guarda al tocarlo y no pide PIN. Sin nada en el jack, Auricular no se puede tocar y se ve Altavoz, sin cambiar lo guardado: al volver a enchufar el auricular vuelve solo. Sin auricular, el estetoscopio no suena y la ayuda lo dice.

El panel sólo muestra: lee lo que ya sabe la app (`TotemRuntime.statusSnapshot`, sin efectos) y no cambia cómo se conectan los equipos. Diseño en `docs/redisenio/design_handoff_panel_lateral/`.

## Inicio

La pantalla de inicio de la tablet (`HomeActivity`, con `HOME` en el manifiesto) y la del ícono de **ONDOCTOR365 Suitcase**: Android la abre al encender y el botón de inicio vuelve a ella. Va a pantalla completa, como el kiosco y el Panel Local, con el [panel lateral](#panel-lateral) a la derecha: Wi-Fi, Dispositivos y Sonido, sin Modo ni casita (todavía no se eligió y ya se está en Inicio). Como en el Panel Local, el otoscopio y el estetoscopio apagados por el hub dicen «Listo». Tiene tres cards grandes:

- **ONDOCTOR365** (con el corazón-estetoscopio del logo, sobre su turquesa) abre el [kiosco](#kiosco), sin PIN. Sin URL del kiosco guardada, la card lo dice en ámbar y tocarla pide el PIN y abre la configuración.
- **Panel Local** (azul) abre el [Panel Local](#panel-local), sin PIN.
- **Configuración** ("Ajustes y parámetros del sistema") pide el PIN (el único de la app, `1515` por defecto) y abre la pantalla de configuración y estado, con USB-config y Testing.

Arriba a la derecha, el **idioma** de la app: un botón con el globo y el nombre del idioma en uso («Español», «English», «Português»). Abre un diálogo con los tres, cada uno con su propio nombre, el actual marcado y **Cancelar**; elegir otro cambia toda la app al momento (ver [Idiomas](#idiomas)). **Con una consulta en curso** (signos enviando o la videollamada en la sala) el botón queda deshabilitado y a su izquierda dice «Hay una consulta en curso. Terminala para cambiar el idioma.»: cambiar el idioma recarga el kiosco y cortaría la llamada.

Todo vuelve a Inicio: **Finalizar**, **Volver** de la pantalla de espera y atrás con el ECG a la vista en el Panel Local; atrás en la configuración (Testing vuelve a la configuración). La **casita** del panel lateral también: en el Panel Local pide confirmar (como volver a ONDOCTOR365) y en el kiosco también pide confirmar, sin PIN, con **Recargar** a mano. Atrás en Inicio no hace nada.

## Kiosco

El kiosco de OnDoctor corre dentro de Berry Med, como lo hacía la app del proveedor, y no en Chrome: la pantalla **Kiosco** es un `WebView` a pantalla completa, horizontal y sin barras, con la **URL del kiosco** de la configuración.

- **Se abre desde [Inicio](#inicio)**, con la card **ONDOCTOR365**. Sin URL del kiosco guardada pasa sola a la configuración (`HomeTarget`); mientras no leyó la configuración guardada espera, no decide con los valores de fábrica. Si no hay Wi-Fi, a los 5 s aparece **Sin conexión** con **Elegir red**.
- **También se abre** con el ícono **ONDOCTOR365** de la tablet (violeta), sin PIN. Todos vuelven al mismo kiosco, sin recargar la página ni cortar la llamada. El kiosco tiene su propia tarea: el ícono de **ONDOCTOR365 Suitcase** muestra siempre Inicio.
- **Panel lateral.** A la derecha del `WebView` va el [panel lateral](#panel-lateral); la página se achica a su lado (984 dp abierto, 1216 dp con el riel) y se acomoda sola, sin recargar. Desde ahí se pasa al Panel Local, sin PIN. La pantalla de sin conexión tapa sólo la página.
- **Atrás no sale.** Para volver a Inicio: la **casita** del panel lateral (o **cinco toques en la esquina de arriba a la izquierda** en menos de 3 s) y confirmar en "¿Volver al inicio?" con **Ir al inicio**, sin PIN. El mismo diálogo tiene **Recargar**, que abre el kiosco de nuevo desde cero; **Cancelar** y tocar afuera lo cierran. **Con una consulta en curso** (signos enviando o la videollamada en la sala) la casita no deja salir ni recargar: dice "No se puede salir del kiosco" con "Hay una consulta en curso. Terminala para cambiar.", igual que el cambio de modo. Los **cinco toques** sí dejan, aun con la consulta: son la salida del técnico si una consulta quedó trabada. Al volver, el kiosco sigue donde estaba.
- **Si la página no carga** (la tablet todavía no se conectó al wifi, el servidor no contesta), el kiosco lo dice en su propia pantalla y vuelve a intentar solo: apenas hay red, cada 10 s y al volver al kiosco. La pantalla tiene un botón **Reintentar**. En el diálogo del PIN está además **Recargar**, que vuelve a abrir la URL del kiosco desde cero (también pide el PIN).
- La página tiene JavaScript, almacenamiento, cookies (también de terceros) y reproducción sin toque. El navegador se presenta como Chrome para Android (sin la marca `wv` de WebView). Cámara y micrófono se le dan sólo al origen de la URL del kiosco y a los de Zoom (`zoom.us`, `zoom.com`, `zoomgov.com`), y sólo si Android ya se los dio a Berry Med.
- En `adb logcat -s BerryMed`, las líneas `[KIOSCO]`: qué origen se abrió, permisos negados y los errores de la consola de la página (sin tokens). Con el APK de prueba (debug), la página se inspecciona desde el Chrome de la computadora en `chrome://inspect`.

## Teleconsulta: otoscopio y estetoscopio

Durante la teleconsulta de OnDoctor el médico ve el otoscopio y escucha el estetoscopio del tótem. La videollamada sigue siendo la de Zoom, ahora dentro del kiosco de Berry Med; los instrumentos van aparte, por la sala de LiveKit del encuentro (`encounter-{id}`). No hace falta ningún cambio en la API, en el kiosco ni en la app del médico: es lo mismo que hacía la app del proveedor.

1. Al crear el encuentro, el kiosco navega a una dirección con `serverUrl` y `token` (`/{slug}/waiting-room?serverUrl=…&token=…`, `/triage-manual?…` o `/cmd/sessionResume?…`; también se acepta `koplak://auth?serverUrl=…&token=…`). Berry Med toma el token de esa dirección y **entra a la sala enseguida, sin publicar nada**: el token sirve 15 minutos para entrar, y una vez adentro LiveKit lo renueva. `serverUrl` es el subdominio de LiveKit Cloud: si no es una dirección, el servidor es `wss://{serverUrl}.livekit.cloud`.
2. En el kiosco, el paciente toca **Encender** en la tarjeta del otoscopio o del estetoscopio. La API manda `start_oth` o `start_steth` por el canal del tótem y Berry Med **publica** la pista: el video del otoscopio o el audio del estetoscopio. Con el kiosco adelante los puertos del otoscopio y del estetoscopio ya están encendidos y los usa como están; sólo les dan energía, la transmisión empieza recién con esta orden. Si el puerto del instrumento estaba apagado lo enciende (el del termómetro nunca lo toca: queda siempre encendido), y al terminar apaga sólo lo que encendió. Si el otoscopio está enchufado pero sin permiso USB, no apaga el puerto: vuelve a pedir el permiso y dice "Falta aceptar el permiso USB del otoscopio en la tablet"; con el permiso aceptado, el próximo `start_oth` lo publica.
3. Uno a la vez, como en el kiosco: encender uno despublica el otro. **Apagar** (`stop_oth`, `stop_steth`) y el `stop-monitoring` (que llega también al terminar los signos, antes de la videollamada) **despublican y siguen en la sala**. El puerto queda encendido mientras siga el kiosco.
4. **Sale de la sala** cuando el kiosco muestra un token nuevo (otro paciente: sale y entra con el nuevo), cuando vuelve al inicio, al login o al setup (`/{slug}`, `/{slug}/login`, `/{slug}/setup`) o a las 3 horas. Si la sala se cae y LiveKit no la recupera, vuelve a entrar una sola vez, si no pasaron 15 minutos desde que vio el token.

Detalles:

- **Otoscopio**: elige el camino como el Panel Local. Por **UVC** (preferido: va directo por USB y no compite con la cámara de la tablet que usa Zoom) o por **Camera2**. Va a 800×800 o lo que entregue el otoscopio, hasta 30 cuadros por segundo, unos 1,5 Mbps, sin simulcast y sin achicar la imagen si falta ancho de banda (se bajan los cuadros). Con la pista publicada, Testing → Teleconsulta tiene que mostrar unos **30 cuadros/s**; 0 cuadros es que no llega imagen. La pista se publica recién con el primer cuadro: si el otoscopio abre y no manda ninguno en 5 s, se suelta todo y la teleconsulta dice **"El otoscopio abrió pero no manda imagen"**, con una línea `[TELE]`. Por UVC, libuvc necesita una superficie donde dibujar para leer la cámara: la teleconsulta le da una que nadie ve (ver [`docs/hardware.md`](docs/hardware.md#otoscopio)).
- **Estetoscopio**: sólo el adaptador por su nombre configurado, nunca el micrófono de la tablet ni el del auricular. Sin procesamiento de voz (eco, ruido, ganancia automática y pasa-altos apagados), fuente `UNPROCESSED` si la tablet la tiene (si no, `MIC`), con el filtro Amplio (20 a 1000 Hz) y el volumen por defecto del Panel Local, en Opus a 64 kbps sin DTX. Berry Med no toca el modo ni el foco del audio; el dispositivo de la llamada sí (ver **Audio de la videollamada**).
- **El micrófono se comparte.** Como el kiosco y el estetoscopio son la misma app, Android no silencia la captura del estetoscopio aunque Zoom tenga el micrófono abierto (ver [`docs/hardware.md`](docs/hardware.md#el-micrófono-compartido)). Testing muestra si Android silencia la captura.
- **Las órdenes sin sala** (el kiosco no mostró un token) o de otro encuentro se ignoran y quedan en la consola. **Con el Panel Local abierto** también, y abrir el panel despublica lo que haya: los instrumentos son del panel.
- **Requisitos**: el tótem tiene que tener el otoscopio o el estetoscopio habilitados en el panel de administración de OnDoctor (si no, el kiosco no muestra los botones), los permisos de cámara y micrófono otorgados y el kiosco como app de inicio (así el servicio tiene cámara y micrófono desde el arranque).
- **Qué mirar**: Testing → **Teleconsulta (LiveKit)** y, en `adb logcat -s BerryMed`, las líneas `[TELE]` (token visto, sala, qué publica, por qué no; nunca el token) y `[PUSHER]` (qué orden llegó y de qué encuentro).
- **Audio de la videollamada**: Berry Med fija el dispositivo de comunicación de Android en el elegido en el paso Kiosco y lo reafirma si el `WebView` lo cambia (a lo sumo una vez por segundo; tras cinco intentos seguidos deja de insistir, con una línea `[LLAMADA]`). Con **Auriculares**, primero los auriculares del jack de la tablet, si hay algo enchufado (Chromium ya los prefiere solo y Berry Med lo confirma), después un auricular USB de respaldo por su nombre (el armado ya no lo lleva) y, si tampoco está, el parlante. Con un auricular USB se habla por su micrófono; con auriculares del jack, por su micrófono si tienen y si no por el de la tablet; con el parlante, por el micrófono de la tablet: Android los mueve juntos. Nunca elige el adaptador del estetoscopio. Sólo actúa con Android 12 o más y en modo comunicación: Testing → Teleconsulta muestra la salida elegida, el dispositivo actual y el modo. Sin ese modo la elección depende de Android y, con el kiosco adelante, el adaptador del estetoscopio y el micrófono del otoscopio están encendidos durante toda la llamada: es el riesgo principal. Testing → Teleconsulta dice también qué entradas están grabando y desde qué dispositivo, para ver que la llamada use el micrófono del auricular. Falta confirmarlo en la tablet con Zoom (ver [`docs/hardware.md`](docs/hardware.md#cómo-se-elige-la-salida-de-la-llamada)).
- La sala no se suscribe a nada y Berry Med no reproduce nada de LiveKit. No graba ni manda el audio o el video a otro lado.

## Probar el Panel Local en el tótem

Con el armado completo (ver [`docs/hardware.md`](docs/hardware.md)), la tablet conectada a una computadora y, en otra terminal, `adb logcat -s BerryMed` andando. En este orden:

1. **Testing → Dispositivos que ve Android**, con todo enchufado y los tres puertos del YKUSH3 encendidos (Leer estado; si alguno está apagado, Encender):
   - que aparezca la placa de audio USB del adaptador del estetoscopio y los auriculares del jack, y anotar con qué nombre lista Android al adaptador: va en Configuración → Plaqueta → Estetoscopio si no coincide con `USB Audio`;
   - que la luz del puerto 3 del hub quede encendida siempre: con el kiosco, la configuración, Testing y el Panel Local;
   - en Cámaras, si el otoscopio aparece como cámara externa ("externa (USB)") o sólo como dispositivo USB.
2. **Panel Local con la plaqueta**: ECG (las derivaciones barriendo, señal buena con los electrodos puestos), SpO₂ con el dedo en el sensor, respiración, presión (Medir, ver el manguito inflando y el resultado con la hora) y termómetro (apretar el gatillo y que llegue la lectura).
3. **Estetoscopio**: con auriculares en el jack de la tablet, Escuchar y comprobar que suena por ahí sin acople (el log dice "(jack de la tablet)"); con el estetoscopio en el pecho, que se vea la onda; anotar qué volumen y qué filtro hacen falta; cuando la grabación esté habilitada, Grabar 15 s y reproducir la grabación por los auriculares.
4. **Otoscopio**: Encender, que prenda la luz y aparezca la imagen; anotar por qué camino fue (el encabezado dice "En vivo · Camera2" o "En vivo · UVC"); Congelar y Guardar captura; Apagar. Al salir del panel, el puerto del otoscopio tiene que quedar como estaba antes de abrirlo (con Leer estado en Testing).
5. **Al salir**, que el kiosco y la teleconsulta sigan andando: los puertos que estaban encendidos siguen encendidos y la consulta envía como siempre.

Si algo falla, en `adb logcat -s BerryMed`:

| Qué falla | Qué buscar |
|---|---|
| El hub no cambia un puerto | Líneas `[YKUSH]`: "El hub no contesta" o "El hub rechazó". |
| El otoscopio no aparece o no da imagen | Líneas `[OTOSCOPIO]`: si apareció y por qué camino se abrió, "No apareció en 8 s", "Está enchufado pero sin permiso USB", "No abrió …" con el motivo. |
| La imagen del otoscopio se ve trabada | Los cuadros por segundo en el encabezado del otoscopio y la línea `[OTOSCOPIO] Imagen por UVC a …`: "30 cuadros/s" o "cadencia a elección de la cámara". Si la cadencia queda por debajo de 20 más de 5 s, una línea `[OTOSCOPIO] … viene a N cuadros/s`. Si dice 30 y aun así se ve trabada, el problema no es la cadencia. |
| El estetoscopio no suena o no hay onda | Líneas `[ESTETO]`: "Escuchando por …" dice qué entrada y qué salida eligió, y si es el jack de la tablet o el auricular USB; "No se pudo abrir el auricular" o "la captura" con el error. |
| La plaqueta, la presión o el termómetro | Líneas `[USB]` (puerto de la plaqueta), `[NIBP]` (presión) y `[THERM]` (termómetro). |
| El panel no abre o se ignoran órdenes | Líneas `[LOCAL]` y `[SESIÓN]`. |
| La teleconsulta no muestra el otoscopio o el estetoscopio | Líneas `[TELE]` y `[PUSHER]`, y Testing → Teleconsulta (LiveKit). |
| El kiosco no abre, no pide cámara o la videollamada falla | Líneas `[KIOSCO]`, y la consola de la página con el APK de prueba (ver [Kiosco](#kiosco)). |

Lo que el emulador no puede mostrar está en "Riesgos a confirmar en la tablet real" de [`docs/hardware.md`](docs/hardware.md#riesgos-a-confirmar-en-la-tablet-real): si el otoscopio aparece por Camera2 o sólo por UVC, con qué nombre aparece el adaptador de audio, el ancho de banda con otoscopio, audio y termómetro a la vez en el mismo hub, que `setPreferredDevice` enrute de verdad al adaptador y a los auriculares del jack, y el permiso USB del otoscopio negado sin diálogo si falta el de cámara.

## Qué no hace esta versión

No publica `/health` y no usa Bluetooth. La aplicación web no cambia: cuando el `POST` llega, sigue igual que con el exe. Ojo con el volumen: el exe por USB pierde una de cada dos tramas, así que esta app manda el doble de muestras de ECG que un tótem con Windows.

## Compilar

Abrir la carpeta en Android Studio y ejecutar el módulo `app`, o desde la terminal:

```bash
./gradlew test assembleDebug
```

Hace falta JDK 17 y el Android SDK 35. En una Mac con Homebrew, el JDK 17 se apunta con `JAVA_HOME`:

```bash
JAVA_HOME=/opt/homebrew/opt/openjdk@17 ./gradlew test assembleDebug
```

Los tests no necesitan la plaqueta. `local.properties` (la ruta del SDK) es de cada máquina y no se commitea.

Cada versión publicada tiene su APK en [Releases](https://github.com/Guardia-Virtual-Medica/berry-med-android/releases), con el SHA-256 en las notas. No hay CI: el APK de la release se compila a mano (`assembleDebug`), se copia como `ondoctor365-suitcase-android-<versionName>.apk` (hasta la 1.5.0 se llamaba `berry-med-<versionName>.apk`) y se sube con `gh release create v<versionName> ondoctor365-suitcase-android-<versionName>.apk`. Para instalarlo en la tablet conectada por USB:

```bash
adb install -r -g ondoctor365-suitcase-android-1.7.1.apk
```

O, recién compilado:

```bash
adb install -r -g app/build/outputs/apk/debug/app-debug.apk
```

`-g` da de entrada los permisos de la app, sin carteles (ver [Tarea 1](#tarea-1-instalar-ondoctor365-suitcase)).

El APK es debug y lleva la clave debug de la máquina que lo compiló. Siempre firmado con la misma clave: si cambia, hay que desinstalar y eso borra la configuración (ver [Instalar y dejarla sola](#instalar-y-dejarla-sola)).

Para probar sin tablet está el emulador `berry_tablet`: Android 15, 2560×1600 a 320 dpi, que son los 1280×800 dp para los que está pensado el Panel Local.

## Idiomas

La app está en **español** (el de origen, rioplatense), **inglés** (de Estados Unidos) y **portugués** (de Brasil). Se elige con el botón de idioma de [Inicio](#inicio); en Android 13 o más también desde **Ajustes → Apps → ONDOCTOR365 Suitcase → Idioma**. Android recuerda la elección, también después de reiniciar o de instalar una versión nueva, y la aplica a toda la app: pantallas, diálogos, panel lateral y la notificación del servicio (que cambia en el momento, sin reabrir nada). La web del kiosco es aparte: recibe el idioma de la app en `navigator.language`, pero hoy no lo usa.

**Español hasta que alguien elija.** La app no sigue el idioma de la tablet: sin idioma elegido queda en español, así una tablet con el sistema en inglés no pasa a inglés al actualizar. En Android 13 o más lo fija `BerryMedApp` al arrancar, con el `LocaleManager` del sistema (y el log dice `[IDIOMA] Nadie eligió idioma: la app queda en español`); en los anteriores, la primera pantalla. Lo hace `i18n/AppLocale.kt`; los idiomas que hay están en `i18n/AppLanguage.kt`.

**Bloqueado en consulta.** Con una consulta enviando o la teleconsulta en la sala no se cambia el idioma (`LanguageSwitch.blocked`, la misma regla que el cambio de modo): Android recrea las pantallas, el kiosco recargaría la web y se cortaría la videollamada.

**El log, siempre en español**, sea cual sea el idioma de la pantalla: soporte lee un solo idioma y este README cita líneas textuales. Vale para logcat, la consola de Testing y las líneas que llevan un mensaje que también se ve en pantalla (ver `LogText` más abajo).

**El glosario.** [`docs/glosario-idiomas.md`](docs/glosario-idiomas.md) tiene el vocabulario del producto, los términos clínicos y las abreviaturas, y los nombres de las arritmias en los tres idiomas. Las traducciones las redactó un modelo: los términos clínicos los tiene que aprobar una persona antes de usar la app con pacientes en inglés o en portugués.

**Cómo se agrega un texto.** Va a `app/src/main/res/values/strings.xml`, nunca escrito en el código ni en el layout, y en la misma entrada de `values-en/strings.xml` y `values-pt/strings.xml` (`StringsCatalogTest` falla si falta en alguno). Una frase entera por entrada: no se arma pegando pedazos ni metiendo una palabra con su artículo, porque en otro idioma cambian el orden y el género. Los valores van como parámetros numerados (`%1$s`, `%2$d`), así cada idioma los ubica donde quiere. Lo que es igual en todos los idiomas (nombres propios, marcas, unidades, los nombres de los idiomas en el selector) va a `values/donottranslate.xml` con `translatable="false"`. Las líneas de log (`[USB] …`) se quedan en español y en el código.

**Cómo se agrega un idioma.** Una carpeta `values-xx/strings.xml` con todas las entradas, una línea en `AppLanguage` (la etiqueta y el nombre del idioma en su idioma, en `donottranslate.xml`), otra en `res/xml/locales_config.xml` y otra en `resourceConfigurations` de `app/build.gradle.kts`: `AppLanguageTest` comprueba que los cuatro digan lo mismo. `fmt_locale` y los patrones de fecha van traducidos. Un idioma que no use letras latinas necesita además otra tipografía: Barlow no las trae.

**Fechas y números.** Siguen al idioma de los textos, no al de la tablet: la entrada `fmt_locale` del diccionario dice con qué idioma y país se escriben (`es-AR`, `en-US`, `pt-BR`), y `fmt_long_date` y `fmt_short_date_time` son los patrones de fecha («Jueves 29 de octubre de 2026», «Thursday, October 29, 2026», «Quinta-feira, 29 de outubro de 2026»). `PanelFormat` los recibe (la pantalla lo arma con `panelFormat()`; si un patrón no se puede leer, usa los del español); el decimal sale del idioma (12,5 / 12.5) y la hora va siempre en 24 h. El porcentaje también es una entrada: «98 %» en español, «98%» en inglés y portugués. Lo que va a la API sigue con `Locale.US`: el cuerpo del `POST` es el mismo en los tres idiomas.

**Textos que arma el código.** Lo que no es una pantalla (los modelos, el runtime, el servicio) devuelve un `Txt` (`i18n/Txt.kt`): la clave y sus parámetros, y la pantalla lo resuelve con `resolve(context)`. `Txt.Plural` es una entrada `<plurals>` (en español y portugués con `one`, `many` y `other`, `many` igual a `other`; en inglés `one` y `other`); `Txt.Join` pone frases enteras una al lado de la otra («Termómetro sin conectar. Hub YKUSH3 sin conectar.», «a, b, c»). Un número con decimales entra como número y la entrada dice cómo escribirlo (`%1$.1f`): `resolve` lo escribe con `fmt_locale` del mismo diccionario. El servicio resuelve con `AppLocale.localized(context)`.

**`LogText`.** Cuando una línea de log lleva un mensaje que también se ve en pantalla, se resuelve con `LogText` (`i18n/LogText.kt`), un contexto fijo en español que arma una vez el runtime (`TotemRuntime.logText`). A las reglas sin Android se les pasa como función (`HubRestState.logLine(…, ::logText)`), y en los tests se les pasa `::es`. Los números del log van con `Locale.US`.

**Qué controla cada test** (corren con `./gradlew test`):

| Test | Qué controla |
|---|---|
| `HardcodedTextTest.noNewHardcodedTextInKotlin` | Ninguna frase nueva escrita en un `.kt` de `src/main`. Lo que ya no está en el código tiene que salir de la lista: la lista sólo se achica. |
| `HardcodedTextTest.layoutsHaveNoHardcodedText` | Ningún texto con letras, ni número con decimal, escrito en un layout (`tools:text` no cuenta). |
| `LintBaselineTest` | `app/lint-baseline.xml` no esconde ningún `HardcodedText`, `SetTextI18n`, `MissingTranslation` ni `ExtraTranslation`. |
| `StringsCatalogTest` | Las traducciones contra el español: las mismas entradas, nada de más, nada traducido que sea `translatable="false"`, los mismos parámetros, ningún `%s` sin número y ninguna entrada vacía. `sin-traducir.txt` está vacía: todo está en los tres idiomas. |
| `AppLanguageTest` | El selector, las carpetas `values-xx`, `locales_config.xml` y `resourceConfigurations` dicen los mismos idiomas; `pt-BR` es portugués; el español es el de por defecto. |
| `LanguageSwitchTest` | El idioma no se cambia con una consulta enviando ni con la teleconsulta en sala. |
| `ArrhythmiaAndPluralsTest` | Las 12 arritmias del protocolo tienen nombre en los tres idiomas; cada `<plurals>` tiene sus formas en cada idioma. |
| `…InOtherLanguages` (`StatusPanelUiTest`, `PanelUiTest`, `TestingSessionTest`, `TotemStatusTest`, `PanelFormatTest`) y `TeleStreamerTest.theScreenInEnglishTheLogInSpanish` | Las mismas reglas leídas en inglés y en portugués, con su decimal, su fecha y su plural; el log, en español con la pantalla en inglés. |

**Las listas.** Están en `app/src/test/resources/i18n/`. `textos-en-codigo.txt` tiene tres partes: `## PENDIENTE` (vacía: una frase nueva en el código es un error, va al diccionario), `## LAYOUTS` lo mismo en los layouts, y `## PERMITIDO` lo que se queda en el código a propósito, revisado uno por uno: lo que no es texto para una persona (cabeceras HTTP, `<unknown ssid>`, el nombre que se busca de un equipo) y los motivos que sólo terminan en una línea de log. `sin-traducir.txt` está vacía. Se regeneran contra el código con:

```bash
I18N_REGENERAR=1 JAVA_HOME=/opt/homebrew/opt/openjdk@17 ./gradlew testDebugUnitTest --tests '*HardcodedTextTest*' --tests '*StringsCatalogTest*'
```

Después se mira el diff: una línea nueva en `## PENDIENTE` o en `sin-traducir.txt` es un texto que falta pasar al diccionario o traducir. El test cuenta como frase dos palabras seguidas, una letra con tilde o una sola palabra con mayúscula, con o sin signo al final («Escuchando.»); una palabra suelta en minúscula («ninguno», «salida») no la ve: para eso está el seudo-idioma.

**El lint.** `./gradlew lintDebug` da error con `HardcodedText`, `SetTextI18n`, `MissingTranslation`, `ExtraTranslation`, `StringFormatMatches`, `StringFormatCount` y `MissingQuantity`. El baseline (`app/lint-baseline.xml`) no tiene ninguno de los cuatro primeros.

**Seudo-idiomas.** `./gradlew assembleDebug -Pseudo` compila con los seudo-idiomas de Android: `en-XA` (acentos y textos un 30 % más largos) y `ar-XB` (de derecha a izquierda). En el emulador, con el idioma en `en-XA`, lo que pasa por el diccionario sale `[Çöñ åçéñţöš]` y lo que sigue escrito en el código sale normal; además se ve qué se corta o se desborda con un texto más largo. No va en el APK que se publica.

```bash
adb -s emulator-5554 shell cmd locale set-app-locales com.guardiavirtual.berrymed --locales en-XA
# Sin idioma elegido (la app vuelve al español al abrir):
adb -s emulator-5554 shell cmd locale set-app-locales com.guardiavirtual.berrymed --locales ""
```

## Licencia

GNU GPLv3, igual que el monitor de Windows del que sale el protocolo. Ver [LICENSE](LICENSE).
