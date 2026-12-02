// SPDX-License-Identifier: GPL-3.0-or-later
package com.guardiavirtual.berrymed.ui

/**
 * La marca con la que la web del kiosco sabe que corre adentro de Berry Med: el `WebView` la deja
 * en `window.BerryMed`. En Chrome, en otro tótem o en otra maleta no existe.
 *
 * Hoy la web la usa para dos cosas, y en cualquier otro equipo no la encuentra y no cambia nada:
 * - En esta maleta la cámara de la tablet y el otoscopio no entran juntos en el USB (ver
 *   `docs/hardware.md`), así que mientras el otoscopio está encendido la videollamada suelta la
 *   cámara (PR 71 de gvm.mt.totem).
 * - La pantalla del DNI usa un teclado numérico dibujado en la página y no abre el teclado de
 *   Android, que taparía el campo y el botón Ingresar (PR 76 de gvm.mt.totem). La web mira la marca
 *   al cargar la página, por eso va con `addJavascriptInterface` antes del primer `loadUrl`.
 *
 * Es sólo un aviso: no tiene ningún método con `@JavascriptInterface`, así que la página no puede
 * llamar a nada de la app. No va en el user agent porque Zoom lo lee para elegir cómo dibujar el
 * video (ver [KioskUserAgent]).
 */
object KioskMark {
    const val NAME = "BerryMed"
}
