# Fase 2 — Corregir errores visuales de la Dynamic Island (diseño corto)

## Objetivo
Eliminar el solapamiento con la status bar / cutout, garantizar que la ventana `WindowManager` se redimensione sin recortes ni tamaños fijos al expandir/colapsar, adaptar el `Slider` al espacio compacto de la píldora manteniendo el área táctil de Material 3, y evitar que el auto-colapso interrumpa interacciones activas.

## Decisiones aprobadas

1. **Posicionamiento y status bar (`FloatingOverlayService.kt`)**
   - Usar una sola fuente de verdad **sin** activar `params.fitInsetsTypes` (evita doble descuento entre OEMs).
   - API 30+: `topInsetPx = maxOf(statusBars.top, displayCutout?.safeInsetTop ?: 0)`.
   - API < 30: fallback con `resources.getIdentifier("status_bar_height", "dimen", "android")`.
   - `initialMarginY = topInsetPx + 12.dp`; `minY = topInsetPx + 8.dp`; `maxY = (screenH - viewH - minY).coerceAtLeast(minY)`.
   - Helper puro `clampOverlayPosition(...)` compartido entre `onDrag` y el re-clamp al redimensionar.

2. **Redimensionado de ventana overlay (`FloatingOverlayService.kt`)**
   - Mantener **siempre** `layoutParams.width = WRAP_CONTENT` y `layoutParams.height = WRAP_CONTENT` (nunca asignar píxeles fijos).
   - Registrar `ViewTreeObserver.OnGlobalLayoutListener`, guardar `lastMeasuredWidth`/`lastMeasuredHeight` aparte y, cuando cambien, hacer `view.post` para re-clamp de `x`/`y` y llamar `windowManager.updateViewLayout(view, currentParams)`.
   - Remover el listener en `onDestroy()`.

3. **Transición y tap target (`DynamicIslandOverlay.kt`)**
   - Opción A: quitar `.animateContentSize()` del `Surface` y quitar `AnimatedContent`; render directo `if (!expanded) CollapsedPill(...) else ExpandedIsland(...)`.
   - Mover el tap de expansión a `CollapsedPill` y permitir colapsar desde el header de `ExpandedIsland` (evita colapsos accidentales al tocar espacios vacíos).

4. **Slider compacto (`DynamicIslandOverlay.kt`)**
   - En `material3:1.4.0`, `SliderTokens` usa defaults expresivos (`ActiveTrackHeight = 16.dp`, `HandleHeight = 44.dp`, `StopIndicatorSize = 4.dp`, `ActiveHandleLeading/TrailingSpace = 6.dp`), demasiado grandes para una píldora de `308.dp`.
   - Quitar `.height(24.dp)` del `Slider` y dejar `Modifier.fillMaxWidth()` para conservar el touch target estándar de Material 3.
   - Personalizar `thumb` (círculo `12.dp`) y `track` (`4.dp` de altura, sin `stopIndicator` ni `gap`).
   - **Fuera de alcance:** `PlaybackProgress.kt` del player principal no se toca en Fase 2.

5. **Auto-colapso (`DynamicIslandOverlay.kt`)**
   - Llamar `bumpInteraction()` en `detectDragGestures` (`onDragStart` y `onDrag`).
   - Pasar `onInteraction: () -> Unit` a `ExpandedIsland` y llamarlo en `Slider.onValueChange` y `Slider.onValueChangeFinished`.

## Orden de commits
1. `fix(floating): respect status bar insets in overlay window positioning`
2. `fix(floating): resize overlay window when Compose content changes`
3. `fix(floating): remove conflicting size animations and clipping in DynamicIslandOverlay`
4. `fix(floating): correct slider layout and touch target in expanded island`
5. `fix(floating): reset auto-collapse timer on slider and drag interaction`
6. `test(floating): validate DynamicIslandOverlay insets, resizing and interaction`
