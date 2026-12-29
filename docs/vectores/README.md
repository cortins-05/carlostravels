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
| `desglose.json` | Tickets con líneas; las reglas están en `docs/desglose.md`. `codec`: datos de un `expense` o `receiptReading` y las líneas que se deben leer (`items`, o `null` si no hay o se ignoran). `cases`: gastos y resultado. `unitemized` y `shares` van en el orden de `expenses` (`null` si no hay desglose o si el gasto no cuenta); `consumed` es el total por persona y `byCategory`, por categoría. En `paid`, `consumed`, `balances` y `byCategory`, un cero puede figurar o no. |
| `invitaciones.json` | Enlaces de emparejamiento. `valid`: enlace y la familia que da. `invalid`: enlace y motivo de rechazo. `build`: familia y los dos enlaces que se deben generar, carácter a carácter. |

Las listas `balances` y `paid` se comparan tal cual: un saldo cero puede figurar como `0` o no figurar.

Los identificadores se comparan byte a byte. Dos eventos distintos no pueden tener el mismo `hlc`, así que no hay caso de empate.

## Invitaciones

Reglas exactas, en este orden. El primer fallo da el motivo.

1. `not_invitation`: se quitan los espacios, tabuladores y saltos de línea de los extremos. El resto debe medir 2048 caracteres como máximo, usar solo ASCII visible (de `!` a `~`), empezar exactamente (distinguiendo mayúsculas) por `https://cortins-05.github.io/carlostravels/unirse/#` o por `carlostravels://unirse?` y no tener ningún `#` después.
2. `encoding`: los parámetros se separan por `&` (los trozos vacíos se ignoran) y cada uno por su primer `=` (sin `=`, el valor es vacío). Clave y valor se descodifican con porcentajes; el resultado debe ser UTF-8 estricto. `+` es un signo más, no un espacio.
3. `duplicate`: ninguna clave descodificada puede repetirse, aunque no se conozca.
4. `version`: `v` es exactamente `1`.
5. `family_id`: `f` es un UUID con guiones (8-4-4-4-12). Se aceptan mayúsculas y se guarda en minúsculas.
6. `name`: `n` tiene de 1 a 40 puntos de código Unicode; no son todos espacios (categoría Zs) y no contiene caracteres de control (categoría Cc), controles bidireccionales (propiedad `Bidi_Control`) ni U+2028 o U+2029. No se recorta.

Los parámetros desconocidos se ignoran. Al generar un enlace se escribe `v`, `f`, `n` en ese orden y en `n` se codifica todo salvo `A-Z a-z 0-9 - . _ ~`, con las cifras hexadecimales en mayúsculas. El QR lleva el enlace `https`.
