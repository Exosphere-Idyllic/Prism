# Módulo Player

**Paquete:** `com.example.prism.player`

El módulo Player contiene todo lo relacionado con la reproducción real del
audio: el servicio en segundo plano (Media3), el puente entre la UI y ese
servicio, y el motor DSP propio del ecualizador. Es, junto con `data`, una de
las dos capas de infraestructura, y la única que corre parcialmente **fuera
del proceso de UI** (un `MediaSessionService` puede sobrevivir a que la
Activity se destruya).

## Contenido

```
player/
├── PlaybackService.kt          # MediaSessionService — el servicio real de reproducción
├── PlaybackManager.kt          # Interfaz + impl. consumida por la UI (habla con el servicio vía MediaController)
├── ProgressTracker.kt          # Polling de progreso de reproducción, consciente de suscriptores
├── ProgressState.kt            # Modelo (posición, duración)
├── MediaItemBuilder.kt         # Song -> androidx.media3.common.MediaItem
├── CustomCommandDispatcher.kt  # Interfaz mínima para enviar comandos IPC al servicio
├── PrismRenderersFactory.kt    # Inyecta el AudioProcessor del ecualizador en el pipeline de ExoPlayer
├── PlaybackExtrasModels.kt     # Modelos ABLoopState, SleepTimerState, VolumeState, SongTechnicalDetails y constantes IPC
├── PlaybackSessionCoordinator.kt # Puente en proceso entre PlaybackService y PlaybackManagerImpl
├── PrismSessionPlayer.kt       # ForwardingSimpleBasePlayer para evitar doble-shuffle en ExoPlayer
├── SystemVolumeController.kt   # Observador y control reactivo del volumen STREAM_MUSIC
├── effects/                    # Motor DSP del ecualizador
│   ├── BiquadCoefficients.kt
│   ├── BiquadFilter.kt
│   ├── EqualizerAudioProcessor.kt
│   ├── EqualizerCommands.kt
│   ├── EqualizerController.kt
│   └── EqualizerControllerImpl.kt
├── notification/               # Notificación única (ID 1001): Media3 nativa o personalizada
│   ├── PrismMediaNotificationProvider.kt
│   ├── CustomNotificationViewsBuilder.kt
│   ├── NotificationConstants.kt
│   └── NotificationActionReceiver.kt
└── floating/                   # Experiencia flotante opcional (overlay Dynamic Island / ventana compacta)
    ├── FloatingExperienceController.kt
    ├── FloatingOverlayService.kt
    └── OverlayPermissionHelper.kt
```

## Arquitectura general del módulo

```
UI (ViewModels)
   │  PlaybackManager (interfaz)
   ▼
PlaybackManagerImpl  ── MediaController ──IPC──▶  PlaybackService (MediaSessionService)
   │                                                   │
   │ ProgressTracker (polling 250ms, solo si hay        ├─ ExoPlayer
   │ suscriptores activos y está reproduciendo)          ├─ PrismRenderersFactory
   ▼                                                    │    └─ EqualizerAudioProcessor (AudioProcessor)
StateFlow<Song?>, StateFlow<Boolean>, StateFlow<ProgressState>       │
                                                          └─ MediaSession.Callback (comandos custom de EQ)
```

La UI **nunca** llama directamente a `ExoPlayer` ni al `PlaybackService`.
Toda la comunicación pasa por `MediaController`/`MediaSession`, la API de
Media3 diseñada para este tipo de arquitectura cliente-servicio, lo que
permite que la reproducción continúe aunque la Activity se destruya (p. ej.
con la pantalla apagada) y que el sistema gestione la notificación y los
controles de la pantalla de bloqueo automáticamente.

## `PlaybackService`

`MediaSessionService` (API estable de Media3) responsable de:

- Construir el `ExoPlayer` con `AudioAttributes` de tipo música,
  `setHandleAudioBecomingNoisy(true)` (pausa automática al desconectar
  auriculares) y `WAKE_MODE_LOCAL` (mantiene la CPU activa durante la
  reproducción con pantalla apagada).
- Instalar `PrismRenderersFactory` para inyectar el `EqualizerAudioProcessor`
  en el pipeline de audio de ExoPlayer.
- Configurar un `DefaultLoadControl` con buffers ajustados (15–30 s de
  buffer, 1.5 s antes de empezar a reproducir, 5 s tras un rebuffering).
- Crear la `MediaSession` con un `MediaSession.Callback` que:
  - Añade comandos de sesión personalizados (`SessionCommand`) para el
    ecualizador — ver [`EqualizerCommands`](#equalizercommandskt) — durante
    `onConnect`.
  - Procesa esos comandos en `onCustomCommand`, aplicándolos directamente
    sobre el `EqualizerAudioProcessor` en memoria (sin pasar por Room ni
    DataStore: la persistencia ya ocurrió en el lado de la UI, vía
    `EqualizerRepository`).
  - Resuelve `onAddMediaItems` reconstruyendo la URI de reproducción si un
    `MediaItem` llega sin `localConfiguration` (caso de reanudación desde
    controles externos, p. ej. Android Auto).
- Alternar el offload de audio (`AudioOffloadPreferences`) según el
  ecualizador esté activo o no: el offload de hardware es incompatible con
  el procesamiento DSP en software, así que se desactiva mientras el EQ está
  encendido.
- Liberar `ExoPlayer` y `MediaSession` en `onDestroy`, y detenerse a sí mismo
  en `onTaskRemoved` si no hay reproducción en curso.

`PlaybackService` es `KoinComponent` (no una clase gestionada por Koin
directamente, porque el sistema Android la instancia) y obtiene
`EqualizerAudioProcessor` y `EqualizerRepository` vía `by inject()`.

## `PlaybackManager` / `PlaybackManagerImpl`

Interfaz consumida por `PlaybackViewModel` (ver [UI.md](./UI.md)):

```kotlin
interface PlaybackManager {
    val currentSong: StateFlow<Song?>
    val isPlayingState: StateFlow<Boolean>
    val progressState: StateFlow<ProgressState>
    val shuffleModeState: StateFlow<Boolean>
    val repeatModeState: StateFlow<Int>

    fun playSong(song: Song, playlistSongs: List<Song> = emptyList())
    fun togglePlayPause()
    fun next()
    fun previous()
    fun seekTo(positionMs: Long)
    fun toggleShuffle()
    fun toggleRepeatMode()
    fun release()
}
```

`PlaybackManagerImpl` mantiene un `MediaController` (construido de forma
asíncrona con `MediaController.Builder(...).buildAsync()`) y traduce sus
eventos (`Player.Listener`) a los `StateFlow` de arriba.

Puntos destacables de la implementación:

- **Conexión diferida**: si se llama a `playSong` antes de que el
  `MediaController` esté listo, la petición se guarda en un
  `AtomicReference<Pair<Song, List<Song>>?>` (`pendingPlay`) y se ejecuta en
  cuanto la conexión se completa.
- **Cola Virtual basada en IDs y Ventaneo (`INITIAL_WINDOW = 51`)**: al reproducir
  desde la biblioteca completa, en lugar de invocar `getAllSongs()` (que cargaba
  miles de entidades pesadas con Strings y URIs en memoria causando GC janks),
  se utiliza `getAllSongIds()` (`SELECT id FROM songs`). ExoPlayer recibe una
  ventana deslizante de 51 pistas resueltas bajo demanda con `getSongsByIds()`,
  lo que garantiza seguridad contra `TransactionTooLargeException` en Binder IPC.
- **Reproducción Aleatoria (Shuffle)**: gestionada mediante una cola virtual de IDs
  en memoria (`shuffledQueueIds`). Al activar shuffle, la canción actual se mantiene
  y las restantes se barajan aleatoriamente. Al reproducir desde un álbum o playlist
  contextual, la cola adopta exclusivamente los IDs de esa lista.
- **Modo de Repetición (Repeat Mode)**: cicla de forma nativa entre `REPEAT_MODE_OFF`,
  `REPEAT_MODE_ALL` y `REPEAT_MODE_ONE` comunicándolo directamente al `MediaController`.
- **Persistencia en DataStore**: `PlaybackPreferences` persiste tanto `shuffle_enabled`
  como `repeat_mode` para restaurarlos al inicializar el reproductor.
- **Resolución de metadatos ausentes**: si el `MediaController` reporta una
  transición a una canción que no está en `activePlaylist` en memoria (poco
  habitual, pero posible tras reconexión), se resuelve consultando
  `LibraryRepository.getSongById` de forma asíncrona.
- `sendCustomCommand` implementa `CustomCommandDispatcher`, usado
  exclusivamente por `EqualizerControllerImpl` para reenviar cambios de
  configuración del ecualizador al servicio.

## `ProgressTracker`

Aísla el *polling* de posición de reproducción (SRP), con una optimización
de batería relevante: el polling (cada 250 ms) solo está activo cuando **a
la vez** (a) hay al menos un suscriptor activo al `StateFlow` de progreso
(`_progressState.subscriptionCount`) y (b) la reproducción está en curso.
Si la pantalla de reproducción no está visible, no hay nadie observando el
`Flow` y el polling se detiene automáticamente.

También suprime el "jitter" visual tras un `seek`: durante el segundo
siguiente a un `seekTo`, ignora las actualizaciones de posición provenientes
del polling para no mostrar brevemente la posición antigua antes de que el
controller confirme el salto.

## `MediaItemBuilder.kt`

Extensión `Song.toMediaItem()` que construye un `androidx.media3.common.MediaItem`
con metadatos completos (título, artista, álbum, número de pista, artwork)
para que el sistema los muestre en notificación y pantalla de bloqueo. La
resolución de la URI de artwork sigue el mismo orden de prioridad que
`AlbumArtFetcher` (custom → artwork ya resuelto → MediaStore por `albumId` →
URI de la propia canción → `null`).

## `PrismRenderersFactory`

`DefaultRenderersFactory` de ExoPlayer con `buildAudioSink` sobreescrito para
insertar `equalizerAudioProcessor` en la cadena de `AudioProcessor` del
`DefaultAudioSink`. Es el punto exacto donde el motor DSP del ecualizador se
conecta al pipeline de audio de ExoPlayer.

---

## Motor DSP del ecualizador (`player/effects/`)

> Para el diseño completo (diagrama de capas, matemática de los filtros y
> flujo de comunicación), ver también
> [`docs/EQUALIZER_ARCHITECTURE.md`](../EQUALIZER_ARCHITECTURE.md).

### `BiquadCoefficients`

Calcula los coeficientes normalizados (`a0 = 1`) de un filtro biquad de
segundo orden (IIR) según las fórmulas del *Audio EQ Cookbook* de Robert
Bristow-Johnson, para cada `EqFilterType` (`BELL`, `LOW_SHELF`, `HIGH_SHELF`,
`LOW_PASS`, `HIGH_PASS`, `NOTCH`). Incluye protecciones numéricas: recorta la
frecuencia por debajo de Nyquist, recorta `Q`, y devuelve `BYPASS`
(coeficientes identidad) cuando la ganancia es esencialmente 0 dB (evita
procesamiento innecesario en bandas neutras).

También expone `magnitudeDb(freqHz, sampleRate)`, que evalúa
matemáticamente la respuesta en frecuencia `|H(f)|` del filtro sin necesidad
de un analizador FFT — es lo que dibuja la curva del ecualizador paramétrico
en la UI (`ParametricEqCanvas`).

### `BiquadFilter`

Filtro biquad en **Direct Form II Transposed**, con registros de estado
(`d1`, `d2`) independientes por canal. `processSample(sample, channel)` no
hace ninguna asignación de memoria — diseño imprescindible porque se llama
una vez por muestra de audio en tiempo real.

### `EqualizerAudioProcessor`

`androidx.media3.common.audio.AudioProcessor` — el punto donde el audio
crudo se transforma. Características clave:

- Mantiene hasta `MAX_BANDS = 16` `BiquadFilter` en cascada (uno por banda
  configurada) y soporta hasta `MAX_CHANNELS = 8`.
- La configuración (`EqualizerConfig`) se guarda en un `AtomicReference`
  para lectura/escritura *lock-free* y *thread-safe* entre el hilo de UI
  (que la actualiza) y el hilo de audio (que la lee).
- Los coeficientes se **recalculan solo cuando cambia la configuración**
  (`recalculateCoefficients`), nunca por muestra — el trabajo por muestra en
  `queueInput` es exclusivamente aplicar los coeficientes ya calculados.
- Si el ecualizador está desactivado, `queueInput` hace una copia directa de
  bytes sin ningún procesamiento (bypass de coste cero).
- Soporta PCM de 16 bits y PCM float.
- Aplica preamplificación, la cascada de filtros biquad, y opcionalmente un
  **limitador *soft-knee*** (`softClip`) para evitar *clipping* digital
  duro: es transparente por debajo de ~-3.5 dBFS y comprime suavemente por
  encima mediante una función polinómica (sin funciones trascendentales,
  más barata en CPU de audio en tiempo real).

### `EqualizerCommands.kt`

Constantes de nombres de comando y claves de `Bundle` usadas en la IPC de
`SessionCommand` entre la UI (a través de `EqualizerControllerImpl`) y
`PlaybackService.onCustomCommand`: configurar todo el `EqualizerConfig`,
activar/desactivar, ajustar preamp, actualizar una banda, aplicar un preset,
o resetear.

### `EqualizerController` / `EqualizerControllerImpl`

Interfaz de cara a la UI (`ui/equalizer/EqualizerViewModel`), separada
deliberadamente de `PlaybackManager` (ISP): la gestión del ecualizador no
tiene nada que ver con transporte de reproducción (play/pause/seek).

`EqualizerControllerImpl`:
- Delega toda mutación de estado (`setEnabled`, `setMode`, `setBand`, etc.)
  en `EqualizerRepository` (fuente de verdad persistida — ver
  [REPOSITORY.md](./REPOSITORY.md)).
- Se suscribe (`collectLatest`) al `StateFlow` de `EqualizerRepository` y,
  ante cada cambio, serializa la configuración a JSON y la reenvía al
  servicio con `CustomCommandDispatcher.sendCustomCommand` — así el
  `EqualizerAudioProcessor` que vive dentro de `PlaybackService` se mantiene
  sincronizado con lo que el usuario configura en la UI, sin acoplar
  directamente `ui` con `player`.

---

## Notificaciones (`player/notification/`)

Prism mantiene **una sola notificación de reproducción** (`ID 1001`, canal
`prism_playback_channel`) sin duplicar el estado de `MediaSession`:

| Componente | Rol |
|---|---|
| `PrismMediaNotificationProvider` | Implementa `MediaNotification.Provider` con un único `if`: si el ajuste `quickControlsNotificationEnabled` está apagado (por defecto) o falta el permiso `POST_NOTIFICATIONS` en Android 13+, delega en `DefaultMediaNotificationProvider.Builder` (tarjeta nativa `MediaStyle` con barra de progreso y slots de botones). Si está activo y con permiso, construye la notificación personalizada (`DecoratedCustomViewStyle`, `VISIBILITY_PUBLIC`, `deleteIntent` vía `actionFactory.createNotificationDismissalIntent`, portada asíncrona vía `mediaSession.bitmapLoader`). También borra el canal heredado `prism_quick_controls_channel` (`1002`). |
| `CustomNotificationViewsBuilder` | Construye los `RemoteViews` de la notificación personalizada: **colapsada** (carátula, título, artista e iconos Anterior, Play/Pausa, Siguiente con `contentDescription`) y **expandida** (además Favorito, EQ vía `PendingIntent.getActivity` y Píldora/Ventana). Los botones de transporte usan `actionFactory.createMediaActionPendingIntent(...)`. |
| `NotificationConstants` | Centraliza `EXTRA_NAV_TARGET`, `NAV_TARGET_EQUALIZER` y las constantes heredadas usadas para limpiar el antiguo canal `1002`. |
| `NotificationActionReceiver` | `BroadcastReceiver` (`KoinComponent`) que atiende `ACTION_TOGGLE_PILL` y `ACTION_TOGGLE_FAVORITE` usando `goAsync()` para trabajo en segundo plano. |

`PlaybackService` invoca `triggerNotificationUpdate()` (Media3 1.9+) cada vez
que cambian favoritos, el modo de notificación, `floatingMode` o la visibilidad
de la píldora, garantizando el repintado inmediato de la notificación aunque el
evento no venga del `Player`.

> **Nota de compatibilidad (Media3 1.9.4):** `MediaNotificationManager.updateNotificationInternal`
> inyecta `android.mediaSession` en `Notification.extras` independientemente del
> proveedor. Validado en dispositivo físico (**Infinix X669D**, Android 12 / API 31, XOS)
> y emulador (**Medium_Phone**, Android 17 / API 37, SystemUI stock): sin
> `MediaStyle`, ambos muestran la notificación personalizada en la cortina (y
> en pantalla de bloqueo con PIN gracias a `VISIBILITY_PUBLIC`), sin tarjeta
> multimedia nativa ni en Ajustes rápidos, manteniendo vivos los controles de
> auriculares/Bluetooth y el fallback automático a nativa sin `POST_NOTIFICATIONS`.

---

## Funciones flotantes (`player/floating/`)

Permite controlar la reproducción desde cualquier app compartiendo el mismo
`PlaybackManager` gestionado por Koin (sin crear una segunda `MediaSession`):

- **`FloatingExperienceController` / `OverlayFloatingController`**: abstracción
  con tres modos (`FloatingExperienceMode`):
  - `OVERLAY`: muestra la píldora *Dynamic Island* mediante
    `FloatingOverlayService`. Soporta `show()`, `showAuto()` (para mostrarla
    automáticamente al pasar a segundo plano), `hide()`, `hideIfAutoShown()` y
    `toggle()`.
  - `BUBBLE`: abre la ventana compacta opcional `BubbleActivity` (Activity
    normal, no burbuja de conversación del sistema).
  - `OFF`: deshabilitado (no-op).
- **`FloatingOverlayService`** (`prism_overlay_channel` / `1003`):
  `LifecycleService` + `SavedStateRegistryOwner` que inserta un `ComposeView`
  en `WindowManager` (`TYPE_APPLICATION_OVERLAY` en Android 8+,
  `FLAG_NOT_FOCUSABLE`, `FLAG_LAYOUT_IN_SCREEN`, `PixelFormat.TRANSLUCENT`).
  Si se inicia con la app en segundo plano, se promueve a servicio en primer
  plano (`FOREGROUND_SERVICE_TYPE_SPECIAL_USE` en Android 14+) con una
  notificación silenciosa de prioridad mínima. Renderiza `DynamicIslandOverlay`
  con soporte de arrastre acotado a los límites de la pantalla, respeto a
  insets de barra de estado/cutout (sin `fitInsetsTypes` para evitar doble
  descuento), redimensionado dinámico mediante `OnGlobalLayoutListener`
  manteniendo `WRAP_CONTENT`, slider compacto (`CompactProgressSlider`) y
  reinicio del temporizador de auto-colapso al arrastrar la píldora o el
  slider.
- **`OverlayPermissionHelper`**: utilidades para comprobar
  `Settings.canDrawOverlays(context)` y abrir los ajustes del sistema
  (`ACTION_MANAGE_OVERLAY_PERMISSION`).

## Control de sesión en pantalla de bloqueo

`ui/lockscreen/LockScreenSessionActivity` ofrece una pantalla Compose opcional
sobre el keyguard que **no duplica la `MediaSession`** ni sustituye la
notificación de Media3 (`1001`). Reutiliza directamente las instancias
singleton de `PlaybackManager`, `PlaylistRepository`, `SettingsPreferences` y
`DispatcherProvider` vía Koin (mismo patrón que `BubbleActivity`), respetando
la preferencia `SettingsState.lockScreenSessionEnabled`:

- Usa `setShowWhenLocked(true)` / `setTurnScreenOn(true)` en API 27+ (con
  fallback a `FLAG_SHOW_WHEN_LOCKED` / `FLAG_TURN_SCREEN_ON` en API 24–26) y
  omite intencionalmente `FLAG_KEEP_SCREEN_ON` para respetar el timeout de
  pantalla.
- Al pulsar **“Abrir app”** o **“EQ”** con el dispositivo bloqueado solicita
  desbloqueo con `KeyguardManager.requestDismissKeyguard(...)` en API 26+
  (fallback directo en API 24–25) y navega solo si el desbloqueo tiene éxito.
- Se cierra con `finish()` cuando `song == null` o se desactiva
  `lockScreenSessionEnabled`.

---

## Controles extendidos y corrección de shuffle

- **`PrismSessionPlayer`**: envuelve el `ExoPlayer` subyacente mediante
  `ForwardingSimpleBasePlayer` para que ExoPlayer permanezca en modo lineal
  (`shuffleModeEnabled = false`) y reproduzca la ventana ya barajada por
  `PlaybackManagerImpl` sin hacer *doble shuffle*. Al mismo tiempo,
  `MediaSession`, notificaciones, Wear OS y Android Auto ven el estado real de
  shuffle y delegan los cambios a través de `onShuffleRequested`.
- **`PlaybackSessionCoordinator`**: puente en proceso compartido entre
  `PlaybackService` y `PlaybackManagerImpl` para:
  - Enrutar solicitudes externas de shuffle/repeat (notificación, Bluetooth,
    Android Auto) a través de la lógica de ventaneo de `PlaybackManagerImpl`.
  - Mantener vivos `ABLoopState` y `SleepTimerState` en el servicio incluso
    con la UI cerrada.
- **`PlaybackExtrasModels.kt`**: define `ABLoopState` (`Off`, `PointASet`,
  `Active`), `SleepTimerState` (`Off`, `Countdown`, `EndOfTrack`),
  `VolumeState`, `SongTechnicalDetails` y las constantes de comandos IPC
  `PlaybackSessionCommands` (bucle A-B, temporizador de apagado con fade-out
  de 3 s y presets de velocidad 0.5x–2.0x).
- **`SystemVolumeController`**: observa y controla `AudioManager.STREAM_MUSIC`
  mediante un `ContentObserver` (registrado solo mientras hay suscriptores a
  `volumeState`), manteniendo sincronizado el slider de la UI con los botones
  físicos de volumen.
