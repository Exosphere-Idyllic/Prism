# Fase 3 — Pantalla de control de sesión en pantalla de bloqueo (diseño corto)

## Objetivo
Añadir `LockScreenSessionActivity` (Compose) para controlar la reproducción sobre la pantalla de bloqueo sin desbloquear el dispositivo, reutilizando `PlaybackManager` y `PlaylistRepository` vía Koin sin duplicar `MediaSession` ni reemplazar los controles de sistema de Media3 (`1001`).

## Decisiones aprobadas

1. **Compatibilidad `minSdk = 24` y tema**
   - `setShowWhenLocked(true)` y `setTurnScreenOn(true)` en API 27+ (`Build.VERSION_CODES.O_MR1`).
   - Fallback a `FLAG_SHOW_WHEN_LOCKED` y `FLAG_TURN_SCREEN_ON` en API 24–26.
   - No activar `FLAG_KEEP_SCREEN_ON`: respetar el timeout normal de pantalla.
   - Usar `@style/Theme.Prism` en `AndroidManifest.xml` (no existe `Theme.Prism.Translucent`).

2. **Estado y arquitectura sin duplicar `MediaSession`**
   - Inyectar `PlaybackManager`, `PlaylistRepository`, `SettingsPreferences` y `DispatcherProvider` vía Koin (mismo patrón que `BubbleActivity.kt`), sin instanciar `PlaybackViewModel`.
   - `SongArtwork` (Coil 3 puro, `size = 512`) para mantener el render ligero en pantalla de bloqueo.
   - Reutilizar `CompactProgressSlider` (`ui/components/`, track `4.dp`, thumb circular `12.dp`, sin gap ni stopIndicator, touch target estándar de Material 3) compartido entre `DynamicIslandOverlay` y `LockScreenSessionScreen`.
   - Cerrar con `finish()` cuando `song == null` o si `lockScreenSessionEnabled` es `false`.

3. **Punto de entrada y salida de keyguard**
   - Icono `Icons.Default.Lock` en la barra superior de `PlayerScreen` (`trailingContent`, junto a EQ y Letras), visible únicamente cuando `lockScreenSessionEnabled && currentSong != null`. No se añade un 6.º botón a `PlaybackToolsBar`.
   - Al pulsar **“Abrir app”** o **“EQ”** con el dispositivo bloqueado:
     - API 26+: `KeyguardManager.requestDismissKeyguard(activity, callback)`; navegar solo en `onDismissSucceeded()` (si cancela o falla, no navegar).
     - API 24–25: fallback lanzando `MainActivity` directamente.
   - No se añade slot extra en `PrismMediaNotificationProvider`.

4. **Preferencia y documentación**
   - `lockScreenSessionEnabled: Boolean = true` en `SettingsState` y DataStore (`lock_screen_session_enabled`). Sin migración: clave ausente = `true` para usuarios nuevos y existentes.
   - Toggle en `SettingsScreen` para desactivar la función.
   - Documentar `ui/lockscreen/` en `docs/UI.md` y el consumo de `PlaybackManager` en `docs/PLAYER.md`.

## Checklist manual de validación
- [ ] Dispositivo con PIN/patrón: abrir desde el candado de `PlayerScreen`, bloquear la pantalla y comprobar que `LockScreenSessionActivity` se muestra sobre keyguard.
- [ ] Controles anterior / play-pause / siguiente / seek / favorito sincronizados con la notificación Media3 (`1001`).
- [ ] Al pulsar “Cerrar”, la Activity se cierra pero la reproducción continúa sin interrupciones.
- [ ] Al pulsar “Abrir app” o “EQ” sobre keyguard: se solicita desbloqueo; si el usuario cancela no navega, si desbloquea abre el destino correcto.
- [ ] No se crea una segunda `MediaSession` ni se mantiene la pantalla encendida indefinidamente.
- [ ] Desactivar “Pantalla de controles en bloqueo” en Ajustes oculta el candado en `PlayerScreen` y cierra la Activity si estaba abierta.
- [ ] En API 24–26: el fallback de flags de ventana y lanzamiento directo a `MainActivity` no crashea.

## Orden de commits
1. `feat(lockscreen): add LockScreenSessionActivity shell with showWhenLocked and turnScreenOn`
2. `feat(lockscreen): implement Compose session controls for lock screen`
3. `feat(lockscreen): expose lock screen session entry point from player tools`
4. `feat(settings): add lock screen session controls preference and document module`
5. `test(lockscreen): validate lock screen session activity lifecycle and controls`
