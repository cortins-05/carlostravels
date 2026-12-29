# Carlos Travels

Cuaderno de viajes para una familia o un grupo: diario con fotos, notas y lugares; mapa del recorrido; gastos con reparto y liquidación; lectura de tickets en el propio móvil y recuerdo del viaje en PDF. Hay una app nativa para Android (Kotlin y Jetpack Compose) y otra para iPhone (Swift y SwiftUI), en español.

## Estado

En desarrollo (versión 0.3.0). Conviene saberlo antes de usarla:

- **Grupos independientes:** la familia, unos amigos… cada uno con sus viajes. **Se comparten entre móviles si el grupo elige dónde:** su Google Drive o un servidor propio, en *Grupos → el grupo → Conexión*. Sin elegirlo, cada móvil tiene sus propios datos. ([cómo funcionan los grupos](docs/grupos.md)) La app funciona sin red y sincroniza después.
- La sincronización está probada con el servidor de `server/` y con un Drive simulado. Con cuentas reales de Google todavía no.
- La lectura de tickets depende del móvil: con IA en los que la tienen y con un lector de texto en los demás. Hay que revisar siempre lo leído.
- La app de iPhone compila y pasa sus pruebas en el simulador, pero todavía no se ha probado en ningún iPhone.

## Qué hay en el repositorio

| Carpeta | Contenido |
|---|---|
| `android/` | App de Android |
| `ios/` | App de iPhone; `ios/Core` es un paquete Swift sin interfaz |
| `web/` | Página a la que llevan los enlaces de invitación |
| `docs/` | [Arquitectura y formato de sincronización](docs/arquitectura.md), [conexión](docs/conexion.md), [guía de Google Drive](docs/google-drive.md), [animaciones](docs/animaciones.md), diseño y [vectores de prueba compartidos](docs/vectores/README.md) |

## Compilar Android

Hace falta un JDK 17 o posterior y el SDK de Android (plataforma 37.1). La ruta del SDK se indica en `ANDROID_HOME` o en `android/local.properties` (`sdk.dir=...`).

```sh
cd android
./gradlew testDebugUnitTest   # pruebas
./gradlew assembleDebug       # app/build/outputs/apk/debug/app-debug.apk
```

Para una APK de distribución, crea `android/keystore.properties` (no se sube a git) con `storeFile`, `storePassword`, `keyAlias` y `keyPassword`, y ejecuta `./gradlew assembleRelease`. Sin ese archivo, la APK de `release` sale sin firmar y no se puede instalar.

Guarda el almacén de claves y sus contraseñas en un lugar seguro: sin ellos no se puede actualizar una app ya instalada.

## Instalar la APK

Requiere Android 10 o posterior.

1. Pasa el archivo `.apk` al móvil (cable, Drive, correo).
2. Ábrelo desde el gestor de archivos.
3. Android pedirá permiso para instalar apps desconocidas: concédelo a la app desde la que la abres y vuelve atrás.
4. Pulsa **Instalar**.

Con el móvil conectado y la depuración USB activada también sirve `adb install -r ruta/a/la.apk`.

Para actualizar, instala la nueva encima. **No desinstales la anterior: se borran los viajes.** Una APK firmada con otra clave (por ejemplo, `debug` sobre `release`) no se instala encima.

## Compilar iPhone

Requiere iOS 26 o posterior, un Mac con Xcode 26.6 y [XcodeGen](https://github.com/yonaskolb/XcodeGen) 2.49.1.

```sh
cd ios
swift test --package-path Core   # pruebas del núcleo, también en Linux
xcodegen generate
open CarlosTravels.xcodeproj
```

En Xcode, elige tu equipo en *Signing & Capabilities* y ejecuta en el iPhone. Con una cuenta de Apple gratuita la app caduca a los 7 días y hay que volver a instalarla encima (sin borrarla, para no perder los datos).

Sin Mac, el flujo manual **iOS** de GitHub Actions compila, prueba y deja un IPA **sin firmar**. Se firma e instala como explica [esta guía](docs/instalar-iphone.md).

## Privacidad

- **Los datos están en el móvil.** No hay cuentas, publicidad ni analítica propias.
- En Android la app queda fuera de las copias de seguridad del sistema: al desinstalarla o perder el móvil, los viajes se pierden. En iPhone entran en la copia de seguridad del dispositivo, si la tienes activada.
- Las fotos hechas con la cámara de la app se copian también a la galería o fototeca del móvil, que puede tener su propia copia en la nube.
- **Android usa ML Kit** (lectura de tickets) y servicios de Google Play (lector de QR). Los tickets se leen en el móvil, pero ML Kit envía a Google métricas de uso y no ofrece una forma documentada de desactivarlo.
- La ubicación del móvil se pide solo al añadir un lugar, para proponer el punto; nunca en segundo plano. Se guarda como el punto de ese lugar y se comparte solo con el grupo del viaje.
- Al compartir, los datos y las fotos van al Drive o al servidor que elija cada grupo, y nunca a otro.
- El cambio de moneda se consulta en [Frankfurter](https://frankfurter.dev), que recibe solo las monedas y la fecha.
- El mapa se descarga de [OpenFreeMap](https://openfreemap.org), que ve qué zonas se consultan.
- Los botones para abrir un sitio en Google Maps o Apple Maps envían sus coordenadas a ese servicio.
- El enlace de invitación contiene el nombre del grupo. Compártelo solo con quien deba unirse.

## Servidor propio (opcional)

En `server/` hay un servicio pequeño con Docker para sincronizar sin depender de Google Drive. Instalación paso a paso en [docs/servidor.md](docs/servidor.md).
