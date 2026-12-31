# Fase 1 — Una sola notificación y artwork correcto (diseño corto)

## Objetivo
Dejar la notificación de Media3 (`1001`, `prism_playback_channel`) como única notificación de reproducción por defecto, corregir el artwork roto en notificación/pantalla de bloqueo, y asegurar buen contraste en los botones de la notificación independiente opcional (`1002`).

## Cambios aprobados

1. **Settings (`SettingsPreferences.kt`)**
   - Cambiar default de `quickControlsNotificationEnabled` a `false` en `SettingsState` y en `settingsFlow.map`.
   - Añadir migración única de DataStore (`single_notification_migrated`) mediante `produceMigrations` para poner `quickControlsNotificationEnabled = false` una sola vez a usuarios existentes.
   - Mantener la preferencia visible en Ajustes como opción *opt-in*.

2. **Notificación independiente (`IndependentNotificationManager.kt` — Opción A: opt-in real)**
   - Mantener el `combine` reactivo en `start()` para que activar/desactivar el toggle en Ajustes surta efecto inmediatamente sin reiniciar la app.
   - Cuando `quickControlsNotificationEnabled == false`, `shouldShowNotification(...)` devuelve `false` y se cancela `NOTIFICATION_ID (1002)`.
   - Al arrancar (`start()`), si el toggle está en `false`, igualmente se cancela cualquier `1002` residual antes/durante la primera emisión.
   - No bloquear `1002` cuando Media3 esté en sesión, porque de otro modo el toggle opt-in quedaría inoperante.

3. **Contraste de botones en `1002` (`notification_independent_expanded.xml`)**
   - Añadir `notif_text_primary` en `res/values/colors.xml` y `res/values-night/colors.xml` y aplicarlo a los botones `btn_pill_expanded`, `btn_eq_expanded`, `btn_fav_expanded`, `btn_next_expanded` para que sean legibles tanto en tema claro como oscuro.
   - También aplicar `android:tint` / contraste seguro si se requiere en `notification_independent_collapsed.xml`.

4. **Fix real del artwork en Media3 (enfoque `coil3.Uri`)**
   - En Coil 3, el pipeline ejecuta `Mapper → Keyer → Fetcher` y convierte `android.net.Uri` a `coil3.Uri` antes de consultar keyers/fetchers.
   - `MediaStoreArtworkKeyer` y `AlbumArtFetcher.UriFactory` siguen tipados a `android.net.Uri`, por lo que nunca se invocan en producción.
   - Migrar ambos a `coil3.Uri` (reutilizando `PrismArtworkUri` vía `data.toAndroidUri()`), evitando acoplar `CoilBitmapLoader` a `LibraryRepository`.
   - Añadir test de integración que pase por un `ImageLoader` real de Coil 3 verificando que una `android.net.Uri` con esquema `prism-art://song/<id>` llega hasta el pipeline de `AlbumArtFetcher` / `MediaStoreArtworkKeyer`.

5. **`MediaItemBuilder.kt`**
   - Si no hay `customArtworkUri` válida y `id.isNotBlank()`, asignar `setArtworkUri(PrismArtworkUri.forSong(id))` para que todo `MediaItem` lleve una URI de artwork coherente sin disparar checks de permisos de `content://` en el hilo principal.

6. **Verificación de `1001` y `1003`**
   - `PrismMediaNotificationProvider` ya expone `CommandButton`s para Favorito, Shuffle, Repeat y Seek ±Ns (defaults `SHUFFLE` y `FAVORITE`). No se desplazan esas acciones.
   - `FloatingOverlayService` (`1003`) ya usa `IMPORTANCE_MIN`, `setSilent(true)`, `PRIORITY_MIN`, `setShowBadge(false)` y solo se promueve a foreground en segundo plano; `autoShowFloatingOnBackground` ya es `false` por defecto. Se documenta como notificación técnica de Android mientras el overlay esté activo en segundo plano.

## Pruebas
- Actualizar `SettingsPreferencesTest` (default `false` + migración única `single_notification_migrated`).
- Actualizar `MediaItemBuilderTest` (fallback `PrismArtworkUri.forSong(id)`).
- Actualizar `ArtworkFetcherTest` para `coil3.Uri` y añadir prueba real a través de `ImageLoader`.
- Mantener `IndependentNotificationManagerTest` y `CoilBitmapLoaderTest` pasando.
- Ejecutar `./gradlew testDebugUnitTest`.
