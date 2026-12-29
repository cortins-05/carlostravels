# Arquitectura

App privada y nativa para viajes en grupo. Android en Kotlin y Jetpack Compose; iOS en Swift y SwiftUI.
Este documento es el contrato entre las dos apps: si cambia el formato de sincronización, cambia aquí primero.

## Principios

1. **Primero en local.** Todo se guarda en el móvil y funciona sin internet. Sincronizar es un añadido.
2. **El buzón lo elige la familia:** ninguno, su Google Drive o su propio servidor (`docs/conexion.md`). `SyncTransport` es la interfaz; la lógica de sincronización es una sola.
3. **La IA propone, la persona confirma.** Ningún gasto leído de una factura se guarda sin confirmación.
4. **Nada se pierde.** Borrar es una marca, no una eliminación física.
   Si el móvil encuentra dañada su base de datos, no la borra: la aparta con otro nombre, empieza una vacía y avisa a la persona.

## Sincronización con Google Drive

- Todos los móviles entran con la **misma cuenta de Google de la familia**. Permiso: únicamente `drive.file`.
- La identidad de cada persona (nombre y color) se elige en la app y no depende de la cuenta de Google.
- **Por verificar con dispositivos reales:** que los clientes OAuth de Android y de iOS, dentro del mismo proyecto de Google Cloud, vean los mismos archivos con `drive.file`.

Estructura:

```
CarlosTravels/
  trips/<tripId>/
    events/<deviceId>-<seq de 8 cifras>.json   lote inmutable de eventos
    media/<mediaId>.jpg                        foto o ticket, versión reducida
    originals/<mediaId>.<ext>                  foto original, sin recomprimir
```

- Cada dispositivo escribe solo sus propios lotes y nunca modifica uno ya subido. Así no hay conflictos de escritura.
- Todo archivo y carpeta lleva `appProperties`, para buscar sin recorrer carpetas:

  | Qué | `appProperties` además de `app=carlostravels` y `familyId` |
  |---|---|
  | Carpetas | `kind=folder`, `folder` = `root`, `trips`, `trip`, `events`, `media` u `originals`; `tripId` en las de un viaje |
  | Lote | `kind=batch`, `tripId`, `deviceId`, `seq` |
  | Versión reducida | `kind=media`, `tripId`, `mediaId` |
  | Original | `kind=original`, `tripId`, `mediaId` |

- La carpeta raíz guarda el nombre de la familia en `description`, para recuperarla en un móvil nuevo.
- Si dos móviles crean a la vez la misma carpeta, todos se quedan con la más antigua. Lo que esté en la papelera no cuenta.
- Drive admite carpetas y archivos con el mismo nombre: se debe tolerar que existan duplicados. Se busca por `appProperties`, no por ruta, y volver a aplicar un lote no cambia nada.

### Lote de eventos

```json
{
  "v": 1,
  "deviceId": "uuid",
  "seq": 12,
  "events": [
    {
      "id": "uuid",
      "entity": "expense",
      "entityId": "uuid",
      "tripId": "uuid",
      "op": "put",
      "hlc": "001767225600000-0003-<deviceId>",
      "data": {}
    }
  ]
}
```

- `entity`: `trip`, `member`, `photo`, `note`, `place`, `expense`, `receipt`, `receiptReading`, `category`.
- `op`: `put` (estado completo de la entidad) o `delete`.
- `hlc`: reloj lógico híbrido: milisegundos UTC con 15 cifras, contador con 4 cifras y `deviceId`. Se compara como texto. Gana el mayor, por entidad completa.
- Un `v` desconocido no se aplica ni se descarta: se avisa de que hay que actualizar la app.
- Los campos desconocidos se ignoran.

Sellos que no se aceptan:

- El formato es estricto: 15 cifras ASCII, guion, 4 cifras, guion y un `deviceId` de 1 a 64 caracteres entre `A-Z`, `a-z`, `0-9` y `-`. Un evento con un sello mal formado se ignora.
- Un evento de otro móvil fechado **más de 24 horas por delante** del reloj local no se aplica ni adelanta el reloj local. El lote queda sin marcar como aplicado y se vuelve a leer en la siguiente sincronización, así que no se pierde.

Descargas:

- Todo archivo descargado se escribe en un temporal (`.part`), se comprueba y solo entonces se mueve de forma atómica a su nombre. Al arrancar se borran los temporales que hayan quedado.
- De la versión reducida no hay resumen: se descarta si está vacía o si empieza como un JPEG y le falta el final.

### Entidades (`data`)

Instantes en milisegundos UTC. Fechas de calendario como `AAAA-MM-DD`. Los identificadores son UUID en minúsculas.

| Entidad | Campos |
|---|---|
| `trip` | `name`, `startDate`, `endDate`, `baseCurrency`, `closedAt?` |
| `member` | `name`, `color` |
| `photo` | `mediaId`, `authorId`, `takenAt`, `day`, `lat?`, `lng?`, `caption?`, `width`, `height`, `original?`, `placeId?` |
| `note` | `authorId`, `text`, `createdAt`, `day` |
| `place` | `authorId`, `name`, `lat`, `lng`, `visitedAt`, `day`, `comment?` |
| `expense` | `authorId`, `payerId`, `title`, `amountMinor`, `currency`, `rateToBase`, `category`, `day`, `participantIds`, `receiptMediaId?` |
| `receipt` | `mediaId`, `authorId`, `createdAt`, `day` |
| `receiptReading` | `receiptId`, `readerDeviceId`, `readAt`, `ok`, `merchant?`, `date?`, `amountMinor?`, `currency?`, `category?` |
| `category` | `name`, `icon`, `color`, `replacedBy?`. Se identifica por viaje e id, porque las seis de siempre tienen el mismo id en todos los viajes. Ver `docs/categorias.md` |

Aclaraciones:

- `category`: id de una categoría: `food`, `transport`, `lodging`, `activities`, `shopping`, `other` o una creada en el viaje. Un valor desconocido se muestra como `other`. Ver `docs/categorias.md`.
- `authorId`, `payerId` y `participantIds` son identificadores de `member`.
- `width` y `height` son los de la versión reducida.
- Primero se convierte el importe a moneda base y después se reparte.
- Al hacer la foto de un ticket se crea siempre un `receipt`, también en móviles con IA.

## Familia y emparejamiento

Desde la 0.3.0 un móvil puede estar en varios grupos, cada uno con su buzón: [docs/grupos.md](grupos.md) manda donde esta sección hable de una sola familia.

Los móviles se agrupan en una familia: `familyId` (UUID) y `name`. El primer móvil la crea y los demás se unen con un código QR o con un enlace. El QR contiene ese mismo enlace:

```
https://cortins-05.github.io/carlostravels/unirse/#v=1&f=<familyId>&n=<nombre codificado con porcentajes, UTF-8>
```

Si la familia usa Google Drive, se añade `&t=drive`: la app propone entrar con la cuenta de la familia. No lleva ningún secreto y quien no lo conozca lo ignora.

Si usa su propio servidor, el enlace es de la versión 2:

```
.../unirse/#v=2&f=<familyId>&n=<nombre>&s=<https://dominio[:puerto] codificado>&c=<código>
```

- `s`: dirección en forma canónica (`https`, dominio en minúsculas, puerto solo si no es 443; sin usuario, ruta, consulta ni fragmento, y nunca una dirección IP).
- `c`: código de emparejamiento, 32 caracteres `A-Z2-7`, de un solo uso y con caducidad.
- Antes de unirse, la app muestra el servidor en grande y pregunta: un enlace ajeno podría hacer que el móvil copiara todo a otro sitio.

Junto a `t=drive` puede ir `&i=<ID de cliente de iOS>`, para no teclearlo en cada iPhone. Android lo ignora al unirse; debería guardarlo y repetirlo en sus invitaciones (`docs/vectores/invitaciones-ios.json`).

- La página web solo ofrece abrir la app con `carlostravels://unirse?` y los mismos parámetros, y explica qué hacer si no se abre. Los datos van en el fragmento (`#`), que el navegador no envía al servidor. Sin analítica ni recursos externos.
- La app admite las tres vías: escanear el QR, abrir el enlace y pegarlo.
- **La invitación de versión 1 no es una llave.** Dice a qué familia unirse; no contiene contraseñas ni permisos. El acceso a los datos lo da iniciar sesión con la cuenta de Google de la familia. La de versión 2 sí da acceso al servidor, una vez y durante unos minutos.
- Todo lo que llega en un enlace es dato no fiable: `v` debe ser 1 o 2, `f` un UUID válido y `n` texto de 1 a 40 caracteres sin caracteres de control. Lo que no cumpla se rechaza con un mensaje claro. Un parámetro repetido también se rechaza; los desconocidos se ignoran.
- Nunca se une nadie sin confirmar en pantalla, donde se ve el nombre de la familia. Si el móvil ya tiene viajes o pertenece a otra familia, se explica que sus viajes pasarán a compartirse con la nueva; no se borra nada.
- Unirse a la familia en la que ya se está no cambia nada.
- Las reglas exactas de validación y los casos de prueba están en `docs/vectores/` (`README.md`, `invitaciones.json` e `invitaciones-v2.json`).
- La pantalla de familia dice siempre la verdad sobre dónde están los viajes: solo en este móvil, o compartidos con Drive o con el servidor, y cuánto falta por subir.

## Fotos

Cada foto tiene dos versiones:

- **Reducida:** JPEG de 2560 px de lado máximo como mucho. Es la que se ve en la app y la que descargan todos los móviles.
- **Original:** los bytes exactos que entrega el sistema, en su formato (JPEG, HEIC...), sin recomprimir ni girar. `original` es `{ "ext", "mime", "bytes", "sha256" }`.

Reglas:

- El original se copia al almacenamiento privado al añadir la foto y se conserva **hasta confirmar que está subido** y que su tamaño y su resumen coinciden. Después se puede liberar.
- Si el proceso muere entre copiar los archivos de una foto y anotarla, esos archivos quedan sin dueño. Al arrancar se borran solo los que cumplen todo esto: su nombre es un identificador de la app, ese identificador no aparece en ningún evento del registro (tampoco en los de fotos borradas o cambiadas), llevan más de un día, el registro no está vacío y nunca se ha apartado una base de datos dañada en ese móvil.
- Primero se suben los eventos y las versiones reducidas; los originales van después y, por defecto, solo por wifi.
- Los demás móviles descargan el original solo cuando alguien pulsa "Ver en calidad original" o "Guardar original". Se comprueba `sha256` al descargar.
- Si no hay original (o aún no se ha subido), la app lo dice; nunca presenta la reducida como si fuera el original.
- Las fotos hechas con la cámara de la app se guardan además en la galería del móvil.
- Los tickets solo guardan la versión reducida.
- **Fotos de un lugar.** Son fotos normales que además llevan `placeId` (se omite si no hay; una app antigua lo ignora). Se anotan después de guardar el lugar, toman su día y, solo si no traen posición propia, sus coordenadas. El diario las enseña bajo la tarjeta del lugar y no en el collage del día; si el lugar ya no existe o la foto está en otro día, se ven como las demás. Al cambiar de día un lugar, sus fotos van con él.
- **Fecha fuera del viaje** (más de un día antes del inicio o después del final). La foto se guarda primero en el día que se está viendo, conservando la hora, y después la app pregunta qué día fue: un día del viaje, otra fecha o la de la propia foto, todas a la vez o una a una. Cerrar la pregunta la deja donde está. No se pregunta por las fotos sin fecha, las de un lugar ni las recién hechas con la cámara; ni mientras haya un formulario abierto o una importación en marcha.
- En el formulario de un lugar, una foto de cámara va a la galería nada más hacerse: descartar el formulario no la pierde.

## Dinero

- Importes en **unidades menores enteras** según los decimales ISO 4217 de la moneda. Nunca coma flotante.
- `rateToBase` es un decimal en texto (unidades de moneda base por unidad de moneda original); `"1"` si coinciden.
- Conversión a moneda base: redondeo medio hacia arriba a la unidad menor.
- Al escribir un importe, los separadores de millares deben agrupar de tres en tres. Un tipo de cambio se escribe como decimal simple, sin signo ni exponente.
- Un gasto recibido con un `rateToBase` no válido (o cuyo resultado se sale de rango) no entra en totales ni saldos y se muestra como "sin cambio válido"; no interrumpe nada.
- La moneda base de un viaje no cambia una vez que hay gastos o tickets.
- Reparto a partes iguales. Las unidades sobrantes van de una en una a los participantes ordenados por identificador, para que todos los móviles den lo mismo.
- Los saldos suman siempre cero. Para saldar: el mayor deudor paga al mayor acreedor y se repite; en empate, por identificador.

## Facturas

`ReceiptReader` devuelve comercio, fecha, importe, moneda y categoría, todos opcionales.

- Android: Gemini Nano mediante ML Kit GenAI Prompt si está disponible. El OCR con reglas queda como ayuda cuando ningún móvil del grupo tiene IA.
- iOS: texto con Vision (chino, japonés y latino) y, si el dispositivo lo admite, Foundation Models sobre ese texto. Sin IA, el formulario se rellena con el texto y el ticket queda pendiente para otro móvil.
- Dispositivos sin IA (por ejemplo, iPhone 14): no leen el ticket, lo delegan en otro móvil del grupo.
- Los datos dudosos quedan vacíos; no se inventan.

### Lectura delegada

1. Un móvil sin IA, o cuya lectura falla, guarda la foto y crea un `receipt`. Se sincroniza como lo demás.
2. Al abrir la app en un móvil con IA, este lee los `receipt` pendientes que aún no tengan una lectura correcta y crea un `receiptReading` por cada uno. Solo trabaja con la app en primer plano.
3. La propuesta vuelve al sincronizar. La confirma quien subió el ticket o cualquier otro miembro, y entonces se crea el `expense` con `receiptMediaId`.

- **Pendiente:** el `receipt` no está borrado y ningún `expense` vigente tiene su `mediaId` en `receiptMediaId`. El estado se deduce; no se guarda, para que dos móviles no se pisen.
- Un mismo móvil no reintenta más de 2 veces un ticket con `ok: false`.
- Si hay varias lecturas correctas, se propone la de `hlc` mayor.
- Los tickets pendientes **no suman** en los totales; se muestra cuántos quedan.
- En cualquier momento se puede completar a mano sin esperar a otro móvil.
- Si dos personas confirman a la vez el mismo ticket, se avisa del posible duplicado; no se borra nada solo.

## Mapas

MapLibre Native con las teselas de OpenFreeMap (esquema OpenMapTiles) y un estilo propio, "El mapa plegado", compartido por las dos apps. Hay que mostrar siempre la atribución a OpenFreeMap, OpenMapTiles y OpenStreetMap. La descarga de zonas respeta los límites de OpenFreeMap.

- `docs/mapa/estilo.py` genera `claro.json` y `noche.json` (las mismas capas, dos paletas). Se edita el script, no los JSON. La fuente de las teselas está en un solo sitio, separada de las capas.
- `docs/mapa/glifos.py` genera los glifos desde las tipografías de la app, con Noto Sans para otros alfabetos; el CJK lo dibuja el sistema. Van los 256 bloques, también los vacíos: si falta uno, la tesela se queda sin nombres.
- Android añade `docs/mapa/assets` a sus assets e iOS copia la carpeta `mapa` en el bundle: no hay copias que puedan divergir.
- Las reglas de la ruta curva, el encuadre y la agrupación de paradas están dos veces (`MapGeometry` en Kotlin y en CarlosCore) con pruebas equivalentes.
- Sin conexión quedan el papel del fondo, las paradas y la ruta, con un aviso.

## Diseño

Propuesta A, "Cuaderno". Colores: `#EAF2EE` fondo, `#16302B` texto, `#0B5D53` principal, `#B01E52` acción, `#F4D35E` notas, `#CDE5F0` gastos.
Tipografías: Bricolage Grotesque (títulos), Nunito Sans (texto) y Caveat (detalles manuscritos).
Zonas táctiles de 48 dp como mínimo y soporte de letra grande del sistema.

## Repositorio

```
android/   app de Android
ios/       app de iPhone
docs/      documentación
```

Trabajo directo en `main` con Conventional Commits. Ningún secreto, clave de firma ni token en el repositorio.

## Tipos de cambio

Cuando un gasto está en otra moneda que la del viaje, las apps piden `GET https://api.frankfurter.dev/v2/rates?date=AAAA-MM-DD&base=CNY&quotes=EUR` (sin clave; una lista de `{date, base, quote, rate}`, y una fecha anterior a la pedida es normal). Solo se envían las dos monedas y el día. El cambio se guarda en `rateToBase` del gasto, así que las cuentas no cambian solas después; el que escribe una persona nunca se sustituye. Sin red se propone el último conocido del par, con su fecha, o se deja para escribirlo.
