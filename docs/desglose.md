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
- La diferencia (impuestos aparte, propina, redondeo) se reparte entre los participantes del gasto en proporción a lo que suma cada uno. Si nadie suma nada, a partes iguales. Solo se redondea una vez, al final (ver abajo).
- Las líneas dudosas se marcan para revisar. Todas se pueden editar, borrar y añadir a mano.
- Si el desglose falla, el gasto se guarda igual solo con el total.
- La lectura delegada funciona igual: el móvil con IA manda también las líneas.

## Cálculo exacto

Los vectores de [`vectores/desglose.json`](vectores/desglose.json) fijan estas reglas.

### Cuándo hay desglose

- `items` es una lista de **1 a 200 líneas**. Cada una necesita `id` y `name` (texto) y `amountMinor` (entero, como máximo 10^15 en valor absoluto); `quantity` y `category`, si están, son texto, y `participantIds`, una lista de textos. Los opcionales a `null` cuentan como ausentes y los campos desconocidos se ignoran.
- Si **una sola línea** no lo cumple, o hay más de 200, **se ignora el desglose entero** y el gasto se lee igual, solo con su total.
- También se ignora al repartir si el `amountMinor` del gasto pasa de 10^15.
- En `receiptReading`, `participantIds` no se usa. Una categoría desconocida se conserva y cuenta como `other`.

### Participantes de una línea

Los de la línea que también estén en `participantIds` del gasto; **los demás se ignoran**. Si no queda ninguno, todos los del gasto. Un gasto sin participantes no cuenta, tenga o no desglose.

### 1. Peso de cada persona, exacto y en la moneda del gasto

No se redondea nada en este paso: son fracciones exactas. El denominador común de muchas líneas no cabe en 128 bits, así que hacen falta **enteros sin límite** (`BigInteger` o equivalente).

- El subtotal de cada persona es la suma, en todas sus líneas, de `importe / número de participantes de la línea`.
- "Sin desglosar" es `amountMinor` menos la suma de las líneas. Puede ser positivo, negativo o cero.
- Se reparte entre quienes tienen subtotal **mayor que cero**, en proporción exacta a él: `diferencia × subtotal / suma de los subtotales positivos`. Quien suma cero o menos no recibe nada de ella.
- Si nadie suma más de cero, la diferencia va a partes iguales entre todos los participantes del gasto.
- El peso es subtotal más parte de la diferencia. Los pesos suman exactamente `amountMinor`.

### 2. Un solo redondeo sobre el total convertido

Primero se convierte el total a la moneda base (como siempre) y después se reparte según los pesos por **mayor resto**: con `T` el total convertido y `W = amountMinor`, a cada uno `floor(T × peso / W)` (hacia menos infinito) y las unidades que falten, de una en una, a los de mayor resto fraccionario; en empate, por identificador. Así las partes suman siempre `T`.

Casos límite:

- **Peso negativo** (solo descuentos, por ejemplo): se aplica la misma fórmula y su parte es negativa; las demás suman de más y el total cuadra.
- **Pesos que suman cero** (`W = 0`, y entonces `T = 0`), incluido que todos sean cero: todas las partes son cero.
- **Alguna parte pasa de 10^15** en valor absoluto (cifras absurdas de otro móvil): se ignora el desglose y `T` se reparte a partes iguales.

### Por categoría y por persona

El mismo reparto de `T` usando como pesos la suma de las líneas de cada categoría (sin categoría, la del gasto) y sumando "Sin desglosar" a la categoría del gasto; empates por nombre de categoría. Si alguna parte pasa de 10^15, `T` entero va a la categoría del gasto. Un gasto sin desglose va entero a su categoría. Así las categorías suman exactamente el total.

**Por persona** es lo que le toca a cada uno (lo consumido), no lo que pagó. Los saldos son lo pagado menos lo consumido y siguen sumando cero.

**"X por persona"** solo se muestra si todos los gastos se reparten entre todo el grupo y ninguna línea restringe quién (sus participantes son todos los del gasto).

## Lectura de las líneas

Reglas para proponer líneas a partir de un ticket, iguales en las dos apps:

- Se piden aparte, después de los campos principales, y solo si se ha leído el total. Si fallan, la lectura se guarda sin ellas.
- Se miran como máximo las **40 primeras** líneas que devuelve el modelo.
- El nombre se recorta de espacios y a 80 caracteres. Sin nombre, la línea se descarta.
- **Nombres filtrados**: sin distinguir mayúsculas ni tildes y sin contar los signos de puntuación ni los espacios que rodean el nombre (`TOTAL:` cuenta como `total`), se descarta la línea si su nombre es, o empieza seguido de un espacio por, `total`, `subtotal`, `iva`, `base imponible`, `efectivo`, `tarjeta` o `cambio`.
- Un importe con `-` delante o detrás es negativo. Si su valor (sin signo) no aparece escrito en el texto reconocido del ticket, o no se entiende, **se deja en cero**.
- Una línea con importe cero se marca como **"Revisar"**. No hay campo aparte para las dudosas.
- La cantidad se recorta a 12 caracteres; una categoría que no esté en la lista se omite.
- Al cambiar la moneda de un gasto, las líneas conservan las cifras escritas (se ajusta el número de decimales).

## Pantalla

- Al confirmar: total primero y, debajo, "Ver desglose".
- En cada línea se puede tocar para elegir quién la consumió. Por defecto, todos.
- En Gastos: total por categoría y por persona.
