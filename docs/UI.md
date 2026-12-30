# Módulo UI

**Paquetes:** `com.example.prism.ui`, `com.example.prism.navigation`

La capa de presentación: pantallas y componentes Jetpack Compose (Material 3)
más los `ViewModel` que les dan estado. Consume exclusivamente las interfaces
de `domain/repository` y `player/PlaybackManager`/`player/effects/EqualizerController`
— nunca accede a Room, DataStore o `MediaStore` directamente.

## Contenido

```
ui/
├── theme/          # Color, tipografía y Theme de Material 3
├── components/     # Componentes reutilizables entre pantallas
├── library/        # Pantalla principal (tabs: canciones/álbumes/playlists/artistas)
├── album/          # Detalle de álbum
├── artist/         # Detalle de artista
├── playlist/        # Detalle de playlist + diálogos
├── player/         # Reproductor a pantalla completa + letras
├── equalizer/      # Pantalla del ecualizador
├── floating/       # UI flotante: DynamicIslandOverlay y BubbleActivity
├── lockscreen/     # Pantalla opcional de control de sesión sobre bloqueo
└── settings/       # Pantalla y ViewModel de ajustes de la app
navigation/
├── AppNavigation.kt
└── NavKeys.kt
```

## Navegación (`navigation/`)

Usa **Navigation 3** (`androidx.navigation3`), la API de navegación basada
en pila de `NavKey` serializables en lugar de rutas por string.

- **`NavKeys.kt`** define cada destino como un `@Serializable` `data
  object`/`data class` implementando `NavKey`: `SongList`, `Player`,
  `Equalizer`, `AlbumDetail(albumId, albumName, coverPath,
  customCoverUri)`, `ArtistDetail(artistName)`,
  `PlaylistDetail(playlistId, playlistName)`.
- **`AppNavigation.kt`** — `MainNavigation()` es el único punto de entrada
  Compose de la app (llamado desde `MainActivity`). Mantiene el
  `backStack` con `rememberNavBackStack(SongList)`, obtiene
  `PlaybackViewModel` y `LibraryViewModel` vía `koinViewModel()` **una sola
  vez** a este nivel (se pasan hacia abajo a todas las pantallas, en lugar
  de que cada pantalla resuelva su propia instancia — así el estado de
  reproducción y de biblioteca sobrevive a la navegación entre pantallas).
  Define transiciones de deslizamiento con easing personalizado, distintas
  para navegación hacia adelante, hacia atrás y gesto de retroceso
  predictivo (`predictivePopTransitionSpec`).

## Tema (`ui/theme/`)

`PrismTheme` (Material 3) con `Color.kt` y `Type.kt` definiendo la paleta y
tipografía de la app. Sin lógica de negocio.

## Componentes compartidos (`ui/components/`)

| Archivo | Contenido |
|---|---|
| `LandscapistImage.kt` | `PrismCoilImage` — wrapper centralizado de Landscapist `CoilImage` (Coil 3), integrando `CrossfadePlugin`, `PlaceholderPlugin` (loading/failure) y extracción de paleta vía `PalettePlugin` (`com.kmpalette`). Diseñado exclusivamente para vistas destacadas (player, hero de álbum y previews). |
| `Artwork.kt` | `PlayerSongArtwork`/`AlbumHeroArtwork` (impulsados por `PrismCoilImage` con Landscapist) y `SongArtwork`/`AlbumArtwork` (impulsados por Coil 3 `AsyncImage` puro). Si no hay artwork, eligen deterministamente uno de 5 drawables por defecto en función del hash del ID. |
| `CommonComponents.kt` | `SearchBar`, `SongListShimmer` (skeleton de carga con `Modifier.shimmer()` que anima solo en fase de dibujo, sin recomposición por frame), `PermissionRequest`, `EmptyLibrary`, `NoSearchResults`. |
| `DetailComponents.kt` | `DetailTopBar`, `DetailHeroHeader`, `DetailSongList` — piezas reutilizadas por las tres pantallas de detalle (álbum, artista, playlist). |
| `EditArtworkDialog.kt` | Diálogo para cambiar o restablecer el artwork personalizado de una canción/álbum, con selección de imagen vía Android Photo Picker (`PickVisualMedia`). |
| `MiniPlayer.kt` | Reproductor compacto persistente en la parte inferior de la biblioteca, con su propia barra de progreso (`MiniPlayerProgressBar`). |
| `SongList.kt` | `SongList`/`SongListItem` — el ítem de lista reutilizado en biblioteca, álbum, artista y playlist. |

### Estrategia Híbrida de Renderizado de Imágenes (Landscapist + Coil 3)

Para garantizar un rendimiento estricto a 60/120 Hz en dispositivos de gama media y baja, la aplicación adopta una estrategia híbrida dividida por contexto de uso:

#### 1. Componentes migrados a Landscapist (`PrismCoilImage`)
- **`PlayerSongArtwork` (`PlayerScreen`)**: Renderizado en alta resolución (`512px`), animación `CrossfadePlugin(400)` y extracción reactiva de paleta vía `PalettePlugin` para teñir el fondo de pantalla con `Animatable` en fase de dibujo.
- **`AlbumHeroArtwork` (`AlbumDetailScreen`)**: Imagen hero de cabecera (`256px`) con `CrossfadePlugin(350)` y estados de placeholder deterministas.

#### 2. Componentes que DEBEN mantenerse en Coil 3 puro (Prohibido migrar a Landscapist)
| Componente / Mecanismo | Archivo | Razón técnica |
|---|---|---|
| `SongArtwork` (ítems de lista) | `Artwork.kt`, `SongList.kt`, `DetailComponents.kt` | `AsyncImage` no realiza subcomposición interna. Landscapist introduce capas de recomposición adicionales que provocan pérdida de frames (*jank*) durante el desplazamiento rápido (*fling scrolling*). |
| `AlbumArtwork` (grid de álbumes) | `Artwork.kt`, `LibraryTabs.kt` | Idéntica razón: preserva fluidez en grids y listas extensas. |
| `MiniPlayer` artwork | `MiniPlayer.kt` | Componente persistente en pantalla de alta frecuencia de interacción; debe ser lo más ligero posible en memoria y CPU. |
| Prefetch por ventana visible | `SongList.kt`, `DetailComponents.kt` | Invoca directamente `imageLoader.enqueue(ImageRequest)` con debounce sobre la posición del viewport. Landscapist no provee APIs de precalentamiento de caché antes del layout. |
| `CoilBitmapLoader` | `player/CoilBitmapLoader.kt` | Requerido por Media3 (`MediaSession`) para generar `Bitmap` de software síncrono/asíncrono para las notificaciones del sistema de Android. Landscapist es solo UI de Compose y no puede participar en servicios de segundo plano. |
| Pipeline de bajo nivel (`Keyers` y `Fetchers`) | `data/artwork/*` | `AlbumArtFetcher`, `SongArtworkKeyer`, `AlbumArtworkKeyer`, `MediaStoreArtworkKeyer` constituyen la infraestructura compartida que alimenta tanto a Coil 3 puro como a Landscapist y Media3 a través de `SingletonImageLoader`. |


## Biblioteca (`ui/library/`)

### `LibraryViewModel`

ViewModel de la pantalla principal. Depende únicamente de
`LibraryRepository`, `PlaylistRepository` y `ScannerRepository` (ISP: no hay
un `ViewModel` "Dios" con acceso a todo).

- `songsFlow: Flow<PagingData<Song>>` — pipeline reactivo:
  `_searchQuery → debounce(300ms si hay texto, 0ms si está vacío) →
  flatMapLatest(libraryRepository.getSongsFlow) → cachedIn(viewModelScope)`.
- `albumsFlow`/`artistsFlow` — mismo patrón de debounce, pero materializados
  como `StateFlow` con `SharingStarted.Lazily`: la query permanece activa
  mientras el `ViewModel` viva, incluso sin suscriptores, para que cambiar
  de pestaña (Canciones ↔ Álbumes) no dispare una nueva consulta a Room.
- `playlistsWithCountsFlow`/`favoriteSongIds` — `StateFlow` con
  `SharingStarted.WhileSubscribed(5000)`, convertidos a colecciones
  inmutables de `kotlinx.collections.immutable` (`persistentListOf`,
  `persistentSetOf`) para evitar recomposiciones espurias en Compose por
  igualdad estructural de listas mutables.
- Expone `isLoading`/`totalSongsCount` directamente desde
  `ScannerRepository`, y `loadLocalSongs()` que dispara
  `scannerRepository.triggerScan()`. El `ViewModel` **no** llama a
  `startObserving`/`stopObserving` — ese ciclo de vida lo gestiona
  `PrismApplication` a nivel de proceso, para evitar conflictos si varias
  instancias de la pantalla se crean/destruyen.

### `SongListScreen`

Pantalla contenedora con 4 pestañas (`LibraryTab`: Biblioteca, Álbumes,
Playlists, Artistas), gestión del permiso de audio en tiempo de ejecución
(`READ_MEDIA_AUDIO`/`READ_EXTERNAL_STORAGE` según versión de Android),
barra de búsqueda, y el `MiniPlayer` anclado en la parte inferior. Cada
pestaña usa `LazyColumn`/`LazyVerticalGrid` con estado de scroll retenido
(`rememberLazyListState`/`rememberLazyGridState`).

### `LibraryTabs.kt`

Ítems específicos de cada pestaña: `AlbumGridItem`, `PlaylistListItem`,
`ArtistListItem`.

## Pantallas de detalle (`ui/album`, `ui/artist`, `ui/playlist`)

`AlbumDetailScreen`, `ArtistDetailScreen` y `PlaylistDetailScreen` comparten
la misma forma: reciben el `LibraryViewModel`/`PlaybackViewModel` ya creados
en `AppNavigation`, obtienen su propio `Flow<List<Song>>` filtrado
(`getSongsByAlbum`, `getSongsByArtist`, `getSongsForPlaylist`), y renderizan
`DetailTopBar` + `DetailHeroHeader` + `DetailSongList`.

`playlist/Dialogs.kt` contiene `AddToPlaylistDialog` y
`CreatePlaylistDialog`, usados desde la biblioteca y desde el detalle de
playlist.

## Reproductor (`ui/player/`)

### `PlaybackViewModel`

El `ViewModel` más delgado del proyecto: expone directamente los tres
`StateFlow` de `PlaybackManager` (`currentSong`, `isPlayingState`,
`progressState`) y delega cada acción (`playSong`, `togglePlayPause`,
`next`, `previous`, `seekTo`) sin lógica adicional — es una fachada fina
entre Compose y el módulo `player` (ver [PLAYER.md](./PLAYER.md)).

### `LyricsViewModel`

Deliberadamente separado de `PlaybackViewModel` (SRP): resuelve y cachea las
letras de la canción activa. `loadLyrics(song)` evita recargar si ya se
resolvió la misma canción (`song.id == currentSongId`), cancela una carga en
curso si la canción cambia antes de completarse (`loadJob?.cancel()`), y
permite `selectSource` (alternar entre letra embebida y LRC) y
`setCustomLyricsUri` (asignar un `.lrc` elegido por el usuario, recargando
tras guardar).

### `PlayerScreen`

Pantalla a pantalla completa con artwork, controles de transporte
(`PlaybackControls`), barra de progreso (`PlaybackProgress`), acceso a letras
(`LyricsDisplay`), ecualizador y hojas de herramientas de reproducción
(`components/PlaybackToolsSheets.kt`: velocidad de reproducción, bucle A-B,
temporizador de apagado, volumen del sistema y detalles técnicos de la pista).
`components/` contiene estas piezas desglosadas para mantener `PlayerScreen`
como orquestador y no como un archivo monolítico.

## Ecualizador (`ui/equalizer/`)

### `EqualizerUiState`

Estado inmutable de la pantalla: `enabled`, `mode`, `preampDb`,
`selectedPreset`, `availablePresets`, `bands`, `limiterEnabled`,
`selectedBandId` (banda actualmente seleccionada para inspección en modo
avanzado).

### `EqualizerViewModel`

Se suscribe a `EqualizerRepository.equalizerConfig` para mantener
`EqualizerUiState` sincronizado, y **debounce de 100 ms**
(`scheduleDebouncedSync`) antes de reenviar cambios de preamp/bandas al
`EqualizerController` — imprescindible porque arrastrar un slider o un nodo
en el Canvas paramétrico genera decenas de eventos por segundo, y cada
sincronización implica serialización JSON + IPC hacia el servicio de
reproducción. Los cambios de banda (`setBandGain`, `setBandFrequency`,
`setBandQ`, `setBandFilterType`, `updateBandParametric`) actualizan primero
el estado local (respuesta visual inmediata) y solo después de la ventana de
debounce llaman al `EqualizerController`. Los cambios discretos (`toggleEnabled`,
`setMode`, `selectPreset`, `toggleLimiter`, `reset`) se envían de inmediato,
sin debounce, porque no se disparan en ráfaga.

### `EqualizerScreen.kt`

La pantalla más grande de la UI (800+ líneas). Compone:

- `ModeSegmentedControl` — alterna entre modo Simple y Avanzado.
- `IsoBandsRow` + `VerticalBandSlider` — los 10 sliders verticales del modo
  simple (frecuencias ISO fijas).
- `PresetSelectorRow` — selector horizontal de presets predefinidos.
- `PreampCard` — control de ganancia de preamplificación.
- `BandChipsRow` + `BandInspectorCard` — en modo avanzado, selección de
  banda y panel de edición detallada (frecuencia, ganancia, Q, tipo de
  filtro) de la banda seleccionada.

### `equalizer/components/ParametricEqCanvas.kt`

El Canvas interactivo del modo avanzado: dibuja la curva de respuesta en
frecuencia acumulada `|H(f)|` (usando `BiquadCoefficients.magnitudeDb` de
cada banda activa) y expone nodos arrastrables por gesto táctil para editar
frecuencia y ganancia simultáneamente. Incluye las funciones de mapeo entre
espacio de datos y espacio de pantalla:

- `freqToNormalizedX`/`normalizedXToFreq` — escala **logarítmica** en el eje
  de frecuencia (20 Hz–20 kHz), como en cualquier ecualizador profesional.
- `dbToNormalizedY`/`normalizedYToDb` — escala lineal en el eje de ganancia
  (+15 dB a -15 dB).

## Funciones flotantes (`ui/floating/`)

- **`DynamicIslandOverlay.kt`**: componente Compose tipo píldora renderizado
  por `FloatingOverlayService`. Permite expandir/contraer los controles
  (play/pause, anterior/siguiente, barra de progreso con *seek*, favorito,
  acceso directo al ecualizador, abrir la app y cerrar), se puede arrastrar en
  pantalla mediante `detectDragGestures` y se auto-colapsa tras 5 segundos de
  inactividad (`AUTO_COLLAPSE_DELAY_MS = 5_000L`) cuando
  `floatingAutoCollapse` está activo.
- **`BubbleActivity.kt`**: `ComponentActivity` compacta y opcional que reutiliza
  el mismo `PlaybackManager` y `PlaylistRepository` vía Koin para ofrecer
  controles completos (portada, slider de progreso, shuffle, repeat, favorito,
  acceso a EQ y app principal) sin duplicar la `MediaSession`.

## Pantalla de sesión en bloqueo (`ui/lockscreen/`)

- **`LockScreenSessionActivity.kt`**: `ComponentActivity` opcional mostrada
  sobre el keyguard (`setShowWhenLocked`/`setTurnScreenOn` en API 27+,
  fallback `FLAG_SHOW_WHEN_LOCKED`/`FLAG_TURN_SCREEN_ON` en API 24–26, sin
  `FLAG_KEEP_SCREEN_ON`). Reutiliza `PlaybackManager`, `PlaylistRepository`,
  `SettingsPreferences` y `DispatcherProvider` vía Koin sin duplicar
  `MediaSession`. Al pulsar “Abrir app” o “EQ” sobre pantalla bloqueada usa
  `KeyguardManager.requestDismissKeyguard(...)` en API 26+ (con fallback
  directo en API 24–25).
- **`LockScreenSessionScreen.kt`**: UI Compose ligera con `SongArtwork`
  (Coil 3 puro), `CompactProgressSlider` (compartido en `ui/components/`),
  controles de transporte, favorito, EQ, “Abrir app” y “Cerrar”. Se cierra con
  `finish()` si `song == null` o si `lockScreenSessionEnabled` es `false`.

## Ajustes (`ui/settings/`)

`SettingsScreen` y `SettingsViewModel` gestionan las preferencias persistidas
en `SettingsPreferences` (DataStore `settings_preferences`):

- **Apariencia**: `themeMode` (`DARK`, `LIGHT`, `SYSTEM`),
  `dynamicColorEnabled` y `accentPreset` (`INDIGO`, `CYAN`, `EMERALD`, `ROSE`,
  `AMBER`).
- **Notificaciones y controles Media3**:
  `quickControlsNotificationEnabled`, `quickNotificationBehavior`
  (`ALWAYS_WITH_SESSION` / `ONLY_WHILE_PLAYING`), `mediaNotifUseSeekButtons`,
  `mediaNotifPrimaryExtra` y `mediaNotifSecondaryExtra` (`FAVORITE`, `SHUFFLE`,
  `REPEAT`, `NONE`).
- **Experiencia flotante**: `floatingMode` (`OVERLAY`, `BUBBLE`, `OFF`),
  `autoShowFloatingOnBackground` y `floatingAutoCollapse`.
- **Audio y reproducción**: `seekIncrementSeconds` (5, 10, 15 o 30 s),
  `pauseOnHeadsetDisconnect`, `stopOnTaskRemoved`, `rememberPlaybackState` y
  `lockScreenSessionEnabled`.
