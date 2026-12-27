# DoramaTV

App nativa y ultraligera independiente de Android TV (Android 7.0+ / API 24) conectada directamente a **doramasia.com** vía GraphQL pública (`user-api.seriesapi.co/graphql`), sin plugins, sin WebView y sin motor JS embebido.

## Características
- **UI 100% Android TV Leanback (tema Rose):**
  - Riel lateral flotante de solo iconos que se expande al enfocarlo con el D-pad.
  - Hero cinematográfico de pantalla completa y HUD superior derecho (`Idioma`, `Servidor`, `Hora`).
  - Fila local de **Continuar viendo** en formato **16:9** con barra de progreso.
  - Secciones: `Inicio`, `Buscar` (teclado D-pad), `Películas`, `Doramas`, `Géneros` (16 categorías) y `Ajustes` de dos columnas.
  - Pantalla de detalle con **selector de temporadas** (`Temporada 1`, `Temporada 2`, ...).
- **Resolvers nativos integrados (sin WebView):**
  - Decodificador JWT local para `embedshortener.co/e/<JWT>`.
  - `Mixdrop` (unpacker puro en Kotlin → MP4 directo verificado en vivo).
  - `Voe` (H.264 720p HLS), `StreamTape` (MP4), `Uqload` (MP4) y `MP4Upload` (AV1 MP4).
- **Reproductor Media3 / ExoPlayer:**
  - Fallback automático de decodificadores y salto automático de servidor en tiempo real si falla o la TV no soporta el códec.
  - Selector rápido de idioma (`AUTO`, `KO/SUB`, `LAT`, `CAST`, `JP/SUB`, `SUB`) y servidor.
  - Modo ultra ligero (`≤ 1 GB RAM` con `RGB_565` y buffers reducidos) + caché acotada de portadas (15 / 25 / 50 MB).

## Compilar
```bash
gradle assembleDebug
# Release minificado (APK más ligero):
gradle assembleRelease
```

## Instalar en Android TV / Fire TV por ADB
```bash
adb connect <IP_DE_TU_TV>:5555
adb install -r app/build/outputs/apk/release/app-release.apk
```
