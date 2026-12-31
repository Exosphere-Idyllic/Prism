# Prism 🎧

Reproductor de música local para Android, escrito en Kotlin + Jetpack Compose,
con reproducción en segundo plano vía Media3/ExoPlayer y un ecualizador
paramétrico con motor DSP propio.

Para una descripción funcional completa del proyecto, ver
[`docs/PROJECT_OVERVIEW.md`](docs/PROJECT_OVERVIEW.md).

## Características

- 📚 Biblioteca musical con canciones, álbumes, artistas y playlists,
  indexada desde `MediaStore` con escaneo incremental en segundo plano.
- ▶️ Reproducción persistente en un `MediaSessionService`, con controles en
  notificación y pantalla de bloqueo.
- 🔔 Notificación única de reproducción (`ID 1001`): alterna entre tarjeta
  nativa Media3 (`MediaStyle`) con slots configurables y notificación
  personalizada con controles rápidos (`DecoratedCustomViewStyle`: portada,
  transporte, favorito, acceso a EQ y modo flotante), con fallback automático
  a nativa si falta `POST_NOTIFICATIONS`.
- 🔒 Pantalla de sesión en bloqueo opcional (`LockScreenSessionActivity`):
  controles Compose sobre el keyguard sin duplicar `MediaSession`, respetando
  el timeout de pantalla y pidiendo desbloqueo solo al abrir la app o el EQ.
- 🪟 Funciones flotantes opcionales: píldora tipo *Dynamic Island* sobre otras
  apps (`FloatingOverlayService`, con respeto a insets/cutout, redimensionado
  dinámico, slider compacto y auto-colapso) y ventana compacta
  (`BubbleActivity`).
- 🎛️ Herramientas de reproducción extendidas: bucle A-B, temporizador de
  apagado con fade-out, velocidad de reproducción (0.5x–2.0x), control de
  volumen del sistema y detalles técnicos del archivo.
- ⚙️ Pantalla de ajustes para tema, acentos, notificaciones, experiencia
  flotante, controles en bloqueo y comportamiento de reproducción/audio.
- 🎚️ Ecualizador paramétrico de 8/10 bandas con curva de respuesta en tiempo
  real y limitador anti-clipping.
- 📝 Letras sincronizadas (embebidas o `.lrc`).
- 🖼️ Portadas personalizables por canción o álbum con soporte para imágenes
  estáticas, SVG, GIF y WebP animado (Coil 3).
- ⭐ Favoritos y playlists.

## Empezando

### Requisitos

- Android Studio (Ladybug o superior recomendado)
- JDK 17
- SDK de Android con `compileSdk`/`targetSdk` 37 instalado
- Un dispositivo o emulador con `minSdk` 24 (Android 7.0) o superior

### Compilar y ejecutar

```bash
git clone https://github.com/Exosphere-Idyllic/Prism.git
cd Prism
./gradlew assembleDebug
```

Para instalar directamente en un dispositivo/emulador conectado:

```bash
./gradlew installDebug
```

Al abrir la app por primera vez, Prism solicitará el permiso de acceso a
audio (`READ_MEDIA_AUDIO` en Android 13+, `READ_EXTERNAL_STORAGE` en
versiones anteriores) y realizará un escaneo completo de la librería musical
del dispositivo.

### Ejecutar tests

```bash
./gradlew testDebugUnitTest
```

## Arquitectura y módulos

El proyecto sigue Clean Architecture por capas, con inyección de dependencias
vía Koin. Cada capa vive en su propio paquete bajo
`app/src/main/java/com/example/prism/`:

| Módulo | Paquete | Descripción | Documentación |
|---|---|---|---|
| Core | `core/` | DI (Koin) y utilidades transversales | [docs/CORE.md](CORE.md) |
| Util | `core/util/` | Dispatchers de corrutinas, formateo | [docs/UTIL.md](UTIL.md) |
| Data | `data/` | Room, DataStore, escáner de MediaStore, artwork, letras | [docs/DATA.md](DATA.md) |
| Domain | `domain/` | Modelos e interfaces de repositorio | [docs/DOMAIN.md](DOMAIN.md) |
| Repository | `data/repository/` | Implementaciones concretas de los repositorios de dominio | [docs/REPOSITORY.md](REPOSITORY.md) |
| Player | `player/` | Servicio de reproducción Media3 y motor DSP del ecualizador | [docs/PLAYER.md](PLAYER.md) |
| UI | `ui/`, `navigation/` | Pantallas Compose, ViewModels y navegación | [docs/UI.md](UI.md) |

Documentación adicional:

- [`docs/EQUALIZER_ARCHITECTURE.md`](EQUALIZER_ARCHITECTURE.md) — diseño
  detallado del motor DSP del ecualizador (filtros biquad, cascada,
  limitador).
- [`docs/superpowers/specs/`](superpowers/specs/) — diseños de fase 1
  (notificación única y artwork), fase 2 (*Dynamic Island*) y fase 3
  (pantalla de sesión en bloqueo).

### Flujo de dependencias

```
ui  ─depende de─▶  domain  ◀─depende de─  data
 │                                          │
 └────────── player (servicio) ─────────────┘
```

`domain` no depende de Android ni de ninguna otra capa: define modelos e
interfaces puras. `data` y `player` implementan esas interfaces o las
consumen. `ui` consume `domain` (vía interfaces) y se comunica con `player`
únicamente a través de `PlaybackManager`, que internamente habla con el
servicio por `MediaController` (IPC), nunca en llamada directa.

## Configuración

Prism no requiere claves de API ni configuración adicional: toda la música
proviene del propio dispositivo. La única configuración persistente es local
(Room + DataStore) y se crea automáticamente en el primer arranque.

## Contribuir

1. Crea una rama a partir de `main`.
2. Sigue las convenciones ya presentes en el código: Clean Architecture,
   `DispatcherProvider` inyectado en lugar de `Dispatchers.IO` directo,
   interfaces segregadas por responsabilidad (ISP) en `domain/repository`.
3. Añade tests unitarios para lógica nueva en `data`, `domain` o `player`
   (usa `Turbine` para `Flow`/`StateFlow` y `MockK` para dobles de prueba).
4. Verifica que `./gradlew testDebugUnitTest` pase antes de abrir un PR.
