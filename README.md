# Plexoh

Aplicacion Android para navegar, detectar y descargar contenido multimedia, y
administrar una biblioteca local.

## Funcionalidades

- Navegador integrado con filtros Shield y captura de enlaces compartidos.
- Extraccion de metadatos y medios con yt-dlp y NewPipeExtractor.
- Descargas en segundo plano con WorkManager y persistencia local con Room.
- Deteccion de flujos multimedia, incluyendo manifiestos HLS y DASH.
- Reproduccion de audio con Media3 y video con LibVLC.
- Biblioteca, descargas por lotes, copias de seguridad y gestion de cookies.

La proyeccion a TV (screencast) **no esta implementada**. La app la muestra
como proxima funcionalidad y el proveedor activo esta deshabilitado. No se
simula descubrimiento ni reproduccion en dispositivos.

## Estructura

```text
app/src/main/java/com/cdgapp/plexoh/
  capture/       Captura de enlaces y servicio de captura
  data/          Room, preferencias, motores, descargas y reproduccion
  di/            Modulos de inyeccion Hilt
  domain/        Modelos y contratos
  security/      Autenticacion biometrica
  ui/            Navegacion, pantallas y componentes Compose
app/src/test/    Pruebas unitarias JVM/Robolectric
```

La app tiene un unico modulo Gradle (`:app`). Los repositorios y motores reales
se conectan en `di/EngineModule.kt`. El unico proveedor stub conectado en
ejecucion es `StubScreencastProvider`; `StubShieldFilterProvider` se usa como
dependencia de pruebas. Los stubs antiguos no conectados se han retirado.

## Requisitos

- JDK 21.
- Android SDK con API 35.
- `app/google-services.json` para la configuracion de Firebase incluida en el
  proyecto.

`local.properties` lo genera Android Studio para cada equipo y no debe
versionarse.

## Compilar y probar

```bash
./gradlew testDebugUnitTest
./gradlew assembleDebug
./gradlew lintDebug detekt ktlintCheck
```

La APK Debug se genera en
`app/build/outputs/apk/debug/`. Actualmente solo se empaqueta `arm64-v8a`, sin
APK universal. El tamano medido ronda 108 MB; las principales contribuciones
son LibVLC, FFmpeg/Python de yt-dlp y sus dependencias nativas. Reducirlo de
forma sustancial requeriria retirar o sustituir alguno de esos motores.

`lintDebug` tiene hallazgos pendientes. Detekt y ktlint estan configurados para
no fallar el build cuando detectan problemas; una ejecucion exitosa no implica
que esos analisis esten limpios.

La configuracion `release` aun no define firma de distribucion ni minificacion.
El workflow de GitHub Actions compila y publica como artefacto una APK Debug;
no constituye un proceso de release.

## Versiones principales

Las versiones se centralizan en `gradle/libs.versions.toml`. El proyecto usa
Kotlin, Jetpack Compose, Hilt, Room, DataStore, WorkManager, Media3, LibVLC,
yt-dlp-android/FFmpeg, NewPipeExtractor, OkHttp, Coil y Firebase Analytics.
