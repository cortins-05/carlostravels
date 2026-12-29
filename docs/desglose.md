# Desglose de tickets

Estado: **definido, sin implementar**. Va en la versión siguiente a la 0.1.0.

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

## Pantalla

- Al confirmar: total primero y, debajo, "Ver desglose".
- En cada línea se puede tocar para elegir quién la consumió. Por defecto, todos.
- En Gastos: total por categoría y por persona.
