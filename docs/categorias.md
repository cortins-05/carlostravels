# Categorías de gasto

Cada viaje tiene sus categorías, y cualquiera del viaje puede crearlas, cambiarlas y borrarlas. Se sincronizan como el resto de datos.

## Datos

Entidad nueva `category`, dentro del viaje:

| Campo | Significado |
|---|---|
| `name` | De 1 a 24 puntos de código, con las mismas reglas de caracteres que `name` en las invitaciones |
| `icon` | Código de un icono de la lista común. Uno desconocido se dibuja como `label` |
| `color` | `#RRGGBB` de la paleta común |
| `replacedBy?` | Id de la categoría que la sustituye. Con este campo, está borrada |

- `expense.category`, `items[].category` y `receiptReading.category` siguen siendo un texto con el id.
- Las seis de siempre (`food`, `transport`, `lodging`, `activities`, `shopping`, `other`) existen sin necesidad de guardarlas. Para cambiar una se guarda una entidad con ese mismo id. Las nuevas usan un UUID.
- Los gastos de versiones anteriores no cambian ni se reescriben.
- Máximo 40 activas por viaje. Lo que llegue de otro móvil por encima de ese número se muestra igual.

## Resolver una categoría

Se sigue `replacedBy` hasta una activa. Si el id no existe, hay un ciclo o la cadena pasa de 40 pasos, es `other`. Los totales se agrupan por la categoría ya resuelta.

## Crear, cambiar y borrar

- **Crear:** nombre, icono y color. No se admite un nombre igual a otro activo sin contar mayúsculas, tildes ni espacios de los lados. Si dos móviles sin conexión crean la misma, salen las dos y se pueden unir borrando una.
- **Cambiar:** afecta a todos los gastos del viaje, porque guardan el id y no el nombre.
- **Borrar:** si tiene gastos o líneas, la app dice cuántos y pide a qué categoría pasan; propone Otros. No se borra ningún gasto. Se puede deshacer justo después.
- `other` se puede renombrar, pero no borrar.
- Un viaje nuevo empieza con las categorías activas del viaje más reciente de ese móvil, copiadas con ids nuevos (las seis de siempre conservan el suyo).

## Categorías propuestas por la IA

- La IA recibe las categorías activas y elige una. Solo si ninguna encaja propone un nombre nuevo, corto y en español, en `suggestedCategory?` (en `receiptReading` y en cada línea).
- La app limpia el nombre con las reglas de arriba. Si coincide con una que existe, usa esa.
- En la confirmación sale ya elegida como **"Nueva: Farmacia"**, con icono y color puestos por la app. La persona la acepta, le cambia el nombre o elige otra.
- **Se crea al guardar el gasto, nunca antes.** Un ticket descartado no deja categorías sueltas.
- Como mucho tres propuestas por ticket; las demás líneas usan la categoría del gasto.
- Las reglas sin IA (OCR) no proponen categorías nuevas.

## Pantalla

- "Categorías", desde Gastos ("Por categoría") y con "Nueva" al final de las opciones al elegir una.
- Con la estética del cuaderno: etiquetas de papel con su icono y color.
- El color nunca es la única pista: siempre va con nombre.

## Listas comunes

- Iconos: `food`, `coffee`, `drink`, `groceries`, `transport`, `car`, `fuel`, `plane`, `boat`, `lodging`, `activities`, `museum`, `beach`, `sport`, `shopping`, `gift`, `health`, `phone`, `pet`, `child`, `money`, `label`.
- Colores: los mismos ocho de las personas (ver `docs/arquitectura.md` y el tema de cada app).
