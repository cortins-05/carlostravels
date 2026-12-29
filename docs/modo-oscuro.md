# Modo oscuro: "El cuaderno de noche"

El mismo cuaderno con la luz de la mesilla. No es la app clara con los colores invertidos.

## Ajuste

No hay una pantalla de Ajustes aparte: todo está en **Grupos**, con una sola entrada desde la lista de viajes. Debajo de los grupos está el apartado **En este móvil** (no se comparte): tu nombre y color, **Apariencia**, dónde están los datos, versión y atribuciones. Lo propio de cada [grupo](grupos.md), incluido «originales solo por wifi», está en su página.

**Apariencia** ofrece `Automático (como el móvil)`, `Claro` y `Oscuro`.

- Por defecto, Automático. Se aplica al momento, sin reiniciar ni perder lo que se está escribiendo.
- Es una preferencia de cada móvil: no se sincroniza.
- La app abre ya con el tema elegido, sin destello blanco. Barras del sistema y teclado acordes.
- Nada de botones que no hagan nada: lo que aún no exista no se muestra.

## Colores

Las pantallas usan nombres con significado, nunca un color suelto. "Blanco de tarjeta" y "blanco de texto sobre un botón" son colores distintos.

| Nombre | Claro | Oscuro |
|---|---|---|
| `paper` (fondo) | `#EAF2EE` | `#0F1F1C` |
| `card` | `#FFFFFF` | `#1B302C` |
| `cardRaised` (hojas, diálogos) | `#FFFFFF` | `#24403A` |
| `ink` (texto) | `#16302B` | `#EAF2EE` |
| `muted` (texto secundario) | `#455F59` | `#A9C2BA` |
| `teal` (relleno, con texto blanco) | `#0B5D53` | `#0B5D53` |
| `tealAccent` (texto, iconos, bordes) | `#0B5D53` | `#6CC7B5` |
| `berry` (relleno, con texto blanco) | `#B01E52` | `#B01E52` |
| `berryAccent` (texto, líneas, ruta) | `#B01E52` | `#FF8FB3` |
| `sun` (notas y cinta) | `#F4D35E` | `#E3C04A` |
| `onSun` | `#16302B` | `#16302B` |
| `onSunMuted` (secundario sobre notas) | `#455F59` | `#35504A` |
| `sunOnTeal` (letra a mano sobre verde) | `#F4D35E` | `#F4D35E` |
| `tabIdle` | `#CFE0D9` | `#1B302C` |
| `dotted` | `#B9CCC5` | `#3F5C55` |
| `sky` (gastos) | `#CDE5F0` | `#1D3D4C` |
| `photoFrame` | `#FFFFFF` | `#E6E9E4` |
| `onPhotoFrame` | `#16302B` | `#16302B` |
| `line` (separadores) | `#C5D8D0` | `#35504A` |
| `controlBorder` | `#455F59` | `#6F8F86` |

## Reglas

- Las fotos no se oscurecen ni se tiñen. Las polaroids, las notas amarillas y la cinta siguen siendo de papel, con texto oscuro encima.
- Las sombras casi no se ven en oscuro: la profundidad la dan `card` y `cardRaised`.
- Los colores de las personas se mantienen. Si se usan como texto o punto sobre fondo oscuro, llevan borde claro o su inicial en blanco. Los círculos con inicial usan blanco puro.
- Los rellenos `teal` y `berry` se distinguen poco del fondo oscuro: la pestaña elegida lleva un borde claro y las líneas finas usan el color de acento.
- Contraste mínimo 4,5:1 en texto y 3:1 en iconos y bordes de controles. Hay una prueba que lo calcula.
- El mapa tiene su versión de noche: tierra verde muy oscura, agua azul profunda, calles gris verdoso claras y nombres legibles.
- El PDF del recuerdo sale siempre en claro, porque es para imprimir y compartir.
- La cámara y el visor de fotos, sobre negro en los dos modos.
