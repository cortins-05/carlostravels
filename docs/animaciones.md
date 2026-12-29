# Animaciones

Idea única: **un cuaderno de papel**. Las cosas se pegan, se sellan, se pasan y se despliegan. Cada movimiento explica qué ha pasado; si no explica nada, sobra.

| Momento | Animación | Duración |
|---|---|---|
| Añadir una foto al diario | Cae sobre la página con un giro leve, y después aparece la cinta adhesiva | 450 ms |
| Añadir una nota | Se pega como un papel, con un rebote mínimo | 350 ms |
| Añadir un lugar | El sello se estampa: de grande a su tamaño, con una vibración corta | 300 ms |
| Añadir un gasto | El ticket sale de arriba abajo; el total cuenta hasta la nueva cifra | 400 ms |
| Cambiar de día | La página se desliza en la dirección del día elegido | 300 ms |
| Abrir una foto | Crece desde su sitio en la página y vuelve a él al cerrar | 350 ms |
| Abrir el mapa | La ruta se dibuja en orden y las fotos aparecen en cada parada; solo la primera vez que se abre en cada visita al viaje | 1200 ms como máximo |
| Elegir un día en el mapa | La cámara vuela hasta sus paradas | 700 ms |
| Leer un ticket con IA | Una línea recorre el ticket mientras se lee; los campos se rellenan uno tras otro | Mientras dure, 120 ms por campo |
| Confirmar un gasto | Sello de "hecho" | 300 ms |
| Abrir el recuerdo | Las fotos caen una a una sobre el collage; solo la primera vez en cada visita | 900 ms en total |
| Emparejar la familia | El QR aparece como una tarjeta; al unirse, se sella el nombre de la familia | 400 ms |
| Pestañas y botones | Respuesta inmediata al tocar, con una ligera presión | 100-200 ms |
| Borrar | El elemento se despega y los demás ocupan su sitio | 250 ms |

## Reglas

- **Nunca hacen esperar.** Se puede tocar, escribir y navegar durante cualquier animación. Tocar durante una entrada larga la completa.
- **Movimiento reducido.** Si el sistema lo pide (Android: escala de animación a 0; iOS: Reducir movimiento), se cambian por un fundido corto o por nada, y el contador muestra la cifra final.
- **Los importes son exactos.** El contador termina siempre en la cifra real, y el lector de pantalla solo oye esa cifra.
- **Fluidas en el iPhone 14 y el Pixel 10.** Se animan solo posición, escala, giro y opacidad. Sin desenfoques ni sombras animadas. No se decodifican imágenes durante la animación.
- **No se repiten** al girar el móvil, al volver a la pantalla ni al desplazarse por la lista: solo se anima lo recién añadido.
- **Sin animaciones en bucle**, salvo el progreso real de una tarea.
- Curvas de muelle con poco rebote, definidas en un solo sitio por app.
