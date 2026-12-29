# Vectores de prueba compartidos

Casos en JSON, independientes de la plataforma, que las dos apps deben cumplir. iOS los ejecuta desde `ios/Core/Tests/CarlosCoreTests/VectorTests.swift`; Android debe leer los mismos archivos.
Si cambia una regla, cambia primero `docs/arquitectura.md` y después estos archivos.

| Archivo | Contenido y reglas |
|---|---|
| `hlc.json` | `format`: partes y texto equivalente. `invalid`: textos que no son un HLC. `ascending`: orden esperado. `clock`: pasos sobre un reloj nuevo; `tick` es la hora del sistema en ms y `observe` un HLC leído. |
| `merge.json` | `cases`: eventos y estado final (incluidas las marcas de borrado). El resultado debe ser el mismo en cualquier orden y repitiendo eventos. `batches`: texto de un lote y si se lee (`ok`), pide actualizar (`needsUpdate`) o no es válido (`invalid`). |
| `money.json` | Decimales ISO 4217, lectura de importes y cambios escritos a mano, conversión (redondeo medio hacia arriba) y reparto. |
| `settlement.json` | `expenses` son datos de `expense`. Cada gasto se convierte primero a la moneda base y después se reparte. Los gastos sin participantes no cuentan. `perPersonMinor` solo existe si todos los gastos se reparten entre todo el grupo. |
| `receipts.json` | Pendientes deducidos de `receipts`, `readings` y `expenses` vigentes. Estado `ready` si hay alguna lectura correcta, `failed` si solo hay fallidas y `waiting` si no hay ninguna. `next` es el ticket que `deviceId` debe leer ahora. |

Las listas `balances` y `paid` se comparan tal cual: un saldo cero puede figurar como `0` o no figurar.

Los identificadores se comparan byte a byte. Dos eventos distintos no pueden tener el mismo `hlc`, así que no hay caso de empate.
