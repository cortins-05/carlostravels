# Vectores de prueba compartidos

Casos en JSON, independientes de la plataforma, que las dos apps deben cumplir. iOS los ejecuta desde `ios/Core/Tests/CarlosCoreTests/VectorTests.swift`; Android debe leer los mismos archivos.
Si cambia una regla, cambia primero `docs/arquitectura.md` y después estos archivos.

| Archivo | Contenido y reglas |
|---|---|
| `hlc.json` | `format`: partes y texto equivalente. `invalid`: textos que no son un HLC. `ascending`: orden esperado. `clock`: pasos sobre un reloj nuevo; `tick` es la hora del sistema en ms y `observe` un HLC leído (si está mal formado, no mueve el reloj). `ahead`: si un sello leído está demasiado adelantado (más de 24 h sobre `now`) para aplicarlo todavía. |
| `merge.json` | `cases`: eventos y estado final (incluidas las marcas de borrado). El resultado debe ser el mismo en cualquier orden y repitiendo eventos. `batches`: texto de un lote y si se lee (`ok`), pide actualizar (`needsUpdate`) o no es válido (`invalid`). |
| `money.json` | Decimales ISO 4217, lectura de importes y cambios escritos a mano, conversión (redondeo medio hacia arriba) y reparto. |
| `settlement.json` | `expenses` son datos de `expense`. Cada gasto se convierte primero a la moneda base y después se reparte. Los gastos sin participantes no cuentan. `perPersonMinor` solo existe si todos los gastos se reparten entre todo el grupo. |
| `receipts.json` | Pendientes deducidos de `receipts`, `readings` y `expenses` vigentes. Estado `ready` si hay alguna lectura correcta, `failed` si solo hay fallidas y `waiting` si no hay ninguna. `next` es el ticket que `deviceId` debe leer ahora. |
| `tickets.json` | Texto reconocido de tickets inventados (una línea por elemento) y lo que las reglas deben sacar de él. Solo se comparan las claves presentes en `expected`; `null` es «no leído». |
| `desglose.json` | Tickets con líneas; las reglas están en `docs/desglose.md`. `codec`: datos de un `expense` o `receiptReading` y las líneas que se deben leer (`items`, o `null` si no hay o se ignoran). `cases`: gastos y resultado. `unitemized` y `shares` van en el orden de `expenses` (`null` si no hay desglose o si el gasto no cuenta); `consumed` es el total por persona y `byCategory`, por categoría. En `paid`, `consumed`, `balances` y `byCategory`, un cero puede figurar o no. |
| `categorias.json` | Categorías editables; las reglas están en `docs/categorias.md` y más abajo, en «Categorías». |
| `invitaciones.json` | Enlaces de emparejamiento. `valid`: enlace y la familia que da. `invalid`: enlace y motivo de rechazo. `build`: familia y los dos enlaces que se deben generar, carácter a carácter. |
| `invitaciones-v2.json` | Lo mismo para la versión 2 (servidor propio): además `server`, `code` y los motivos `server` y `code`. |
| `invitaciones-ios.json` | El parámetro `i` (ID de cliente de iOS) de las invitaciones con `t=drive`. |
| `invitaciones-grupos.json` | El parámetro `k` (tipo de grupo). `kind` es `family` o `friends`. |

Las listas `balances` y `paid` se comparan tal cual: un saldo cero puede figurar como `0` o no figurar.

Los identificadores se comparan byte a byte. Dos eventos distintos no pueden tener el mismo `hlc`, así que no hay caso de empate.

## Invitaciones

Reglas exactas, en este orden. El primer fallo da el motivo.

1. `not_invitation`: se quitan los espacios, tabuladores y saltos de línea de los extremos. El resto debe medir 2048 caracteres como máximo, usar solo ASCII visible (de `!` a `~`), empezar exactamente (distinguiendo mayúsculas) por `https://cortins-05.github.io/carlostravels/unirse/#` o por `carlostravels://unirse?` y no tener ningún `#` después.
2. `encoding`: los parámetros se separan por `&` (los trozos vacíos se ignoran) y cada uno por su primer `=` (sin `=`, el valor es vacío). Clave y valor se descodifican con porcentajes; el resultado debe ser UTF-8 estricto. `+` es un signo más, no un espacio.
3. `duplicate`: ninguna clave descodificada puede repetirse, aunque no se conozca.
4. `version`: `v` es exactamente `1` o `2`.
5. `family_id`: `f` es un UUID con guiones (8-4-4-4-12). Se aceptan mayúsculas y se guarda en minúsculas.
6. `name`: `n` tiene de 1 a 40 puntos de código Unicode; no son todos espacios (categoría Zs) y no contiene caracteres de control (categoría Cc), controles bidireccionales (propiedad `Bidi_Control`) ni U+2028 o U+2029. No se recorta.

Solo con `v=2`, después del nombre:

7. `server`: `s` es una dirección canónica: `https://`, un dominio en minúsculas de al menos dos etiquetas (la última con alguna letra) y `:puerto` solo si no es 443. Nada más.
8. `code`: `c` son exactamente 32 caracteres `A-Z2-7`.

Con `v=1`, `t=drive` indica que la familia usa Google Drive; `s` y `c` se ignoran.

Con `t=drive`, `i` es el ID de cliente OAuth de iOS. No es secreto. Es válido si mide 128 bytes como máximo y es `<1 a 30 cifras>-<1 a 64 caracteres a-z0-9>.apps.googleusercontent.com`. Uno mal formado, o sin `t=drive`, **se ignora** sin rechazar la invitación; repetido, se rechaza como cualquier clave. Al generar va detrás de `t=drive`.

`k` es el tipo de grupo (`docs/grupos.md`). `k=friends` es un grupo de amigos; sin `k`, o con cualquier otro valor, es una familia; repetido, se rechaza como cualquier clave. Solo se escribe `k=friends`, siempre al final del enlace. `f` y `n` son el id y el nombre del grupo.

Los parámetros desconocidos se ignoran. Al generar un enlace se escribe `v`, `f`, `n` en ese orden, seguidos de `t=drive` o de `s` y `c`, y en `n` y `s` se codifica todo salvo `A-Z a-z 0-9 - . _ ~`, con las cifras hexadecimales en mayúsculas. El QR lleva el enlace `https`.

## Categorías

`stored` son las entidades `category` vivas de un viaje: un objeto de id a `data`. A ellas se suman siempre las seis de siempre (`builtIn`) que no estén guardadas.

Identidad y lectura:

- La identidad de una `category` es **el par (`tripId`, id)**: `food` de un viaje y `food` de otro son entidades distintas.
- Se lee si `name`, `icon` y `color` son textos, `replacedBy` falta, es nulo o es texto, y `name` cumple las reglas del nombre de una invitación con un máximo de 24 puntos de código. No se recorta. `icon` y `color` se conservan sean cuales sean. Una entidad que no se lee es como si no existiera (si es una de siempre, vale la original).
- `other` está siempre activa: su `replacedBy` se ignora.
- Un evento `delete` sobre una categoría la quita; si era una de siempre, vuelve la original. Las apps borran con `replacedBy`, no con `delete`.

Reglas:

- **Resolver:** se sigue `replacedBy`. Id desconocido, ciclo o más de 40 pasos (40 sí valen): `other`.
- **Activas** (`active`): las de siempre en su orden y después las demás por id. `canCreate` si son menos de 40.
- **Limpiar un nombre** (`clean`), en este orden: los controles (Cc), U+2028 y U+2029 pasan a ser un espacio y se quitan los controles bidireccionales; se recortan los espacios (Zs) de los lados; se toman los 24 primeros puntos de código y se recortan otra vez. Vacío: no hay nombre. Los espacios interiores no se juntan.
- **Nombres iguales** (`duplicates`): se limpia el candidato y se comparan las claves: minúsculas sin idioma, descomposición NFD, fuera U+0300–U+036F y recorte de espacios. Así `ñ` y `n` son iguales. `match` es la primera activa (en el orden de `active`) con la misma clave; `excluding` es la que se está renombrando.
- **Propuestas** (`suggestions`): primero el campo principal y luego las líneas. Si `suggestedCategory`, limpia, no es vacía ni `null` (sin distinguir mayúsculas), manda sobre `category`: si coincide con una activa es esa (`id`); si no, es nueva (`new`). Como mucho tres nuevas distintas por ticket, y nunca más de las que faltan para llegar a 40 activas (se comparan por clave y vale la primera grafía); a partir de ahí, nada. Sin propuesta, `category` resuelta si es un id conocido, y si no, nada (`null`): la línea usa la del gasto y en el gasto decide la persona.
- **Viaje nuevo** (`newTrip`): parte de las `stored` del viaje más reciente. Se escriben las activas propias, con el id nuevo de `newIds`; las de siempre guardadas, con su id; y las de siempre borradas, con `replacedBy` igual al destino ya resuelto (con su id nuevo si es propia). Las propias borradas no se copian.
- **Unión** (`merge`): la de siempre (gana el `hlc` mayor, por entidad completa), con la identidad por viaje.
- **Totales** (`totals`): cada categoría, del gasto o de una línea, se resuelve **antes** de agrupar y redondear; el resto es como en `docs/desglose.md`.
- En `receiptReading`, `suggestedCategory?` va junto a `category` y en cada línea. Si no es texto se ignora, sin descartar nada más. En `expense` no se guarda.
