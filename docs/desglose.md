# Desglose de tickets

Estado: en desarrollo. Va en la versión siguiente a la 0.1.0.

Además del total, un gasto puede llevar las líneas del ticket.

## Datos

`receiptReading` y `expense` ganan un campo opcional `items`. Las versiones que no lo conocen lo ignoran.

| Campo | Significado |
|---|---|
| `id` | UUID de la línea |
| `name` | Nombre tal como aparece en el ticket |
| `quantity?` | Cantidad, decimal en texto |
| `amountMinor` | Importe total de la línea, en unidades menores de la moneda del gasto. Puede ser negativo (descuentos) |
| `category?` | Las mismas categorías que el gasto |
| `participantIds?` | Solo en `expense`: entre quiénes se reparte esa línea. Sin él, los del gasto |

## Reglas

- **El total manda.** El desglose nunca cambia `amountMinor` del gasto.
- La suma de las líneas la hace la app, no la IA. Si no coincide con el total, se muestra la diferencia como "Sin desglosar" y se puede corregir. No se inventan líneas para que cuadre.
- La diferencia (impuestos aparte, propina, redondeo) se reparte entre los participantes del gasto en proporción a lo que suma cada uno; las unidades sobrantes, como en `docs/arquitectura.md`. Si nadie suma nada, a partes iguales.
- Las líneas dudosas se marcan para revisar. Todas se pueden editar, borrar y añadir a mano.
- Si el desglose falla, el gasto se guarda igual solo con el total.
- La lectura delegada funciona igual: el móvil con IA manda también las líneas.

## Cálculo exacto

Los vectores de [`vectores/desglose.json`](vectores/desglose.json) fijan estas reglas.

**Cuándo hay desglose.** `items` es una lista de 1 a 200 líneas. Cada una necesita `id` y `name` (texto) y `amountMinor` (entero, como máximo 10^15 en valor absoluto); `quantity` y `category`, si están, son texto, y `participantIds`, una lista de textos. Los opcionales a `null` cuentan como ausentes y los campos desconocidos se ignoran. Si algo no se cumple, **se ignora el desglose entero** y el gasto se lee igual, solo con su total. También se ignora al repartir si el `amountMinor` del gasto pasa de 10^15. En `receiptReading`, `participantIds` no se usa. Una categoría desconocida se conserva y cuenta como `other`.

**Participantes de una línea.** Los de la línea que también estén en `participantIds` del gasto; si no queda ninguno, todos los del gasto. Un gasto sin participantes no cuenta, tenga o no desglose.

**1. Peso de cada persona, en la moneda del gasto.**

- Cada línea se reparte a partes iguales entre sus participantes (unidades sobrantes por identificador, también si es negativa). La suma de lo que le toca a cada persona es su subtotal.
- "Sin desglosar" es `amountMinor` menos la suma de las líneas. Puede ser positivo, negativo o cero.
- Se reparte entre quienes tienen subtotal **mayor que cero**, en proporción a él: a cada uno, la parte entera (truncando hacia cero) de `diferencia × subtotal / suma de esos subtotales`; las unidades que falten, de una en una por identificador y con el signo de la diferencia. Quien suma cero o menos no recibe nada de ella.
- Si nadie suma más de cero, la diferencia va a partes iguales entre todos los participantes del gasto.
- El peso es subtotal más parte de la diferencia. Los pesos suman `amountMinor` y alguno puede ser negativo.

**2. Reparto del total convertido.** Primero se convierte el total a la moneda base (como siempre) y después se reparte según los pesos, por **mayor resto**: con `T` el total convertido y `W = amountMinor`, a cada uno `floor(T × peso / W)` (redondeo hacia menos infinito) y las unidades que falten, de una en una, a los de mayor resto; en empate, por identificador. Si `W` es cero, todos cero. En la moneda base el resultado son los propios pesos. Hacen falta enteros de 128 bits.

**Por categoría.** Se hace el mismo reparto de `T` usando como pesos la suma de las líneas de cada categoría (sin categoría, la del gasto) y sumando "Sin desglosar" a la categoría del gasto; empates por nombre de categoría. Un gasto sin desglose va entero a su categoría. Así las categorías suman exactamente el total.

**Por persona** es lo que le toca a cada uno (lo consumido), no lo que pagó. Los saldos son lo pagado menos lo consumido y siguen sumando cero.

**"X por persona"** solo se muestra si todos los gastos se reparten entre todo el grupo y ninguna línea restringe quién (sus participantes son todos los del gasto).

## Pantalla

- Al confirmar: total primero y, debajo, "Ver desglose".
- En cada línea se puede tocar para elegir quién la consumió. Por defecto, todos.
- En Gastos: total por categoría y por persona.
