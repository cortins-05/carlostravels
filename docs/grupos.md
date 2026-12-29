# Grupos: familia y amigos

Un móvil puede estar en varios **grupos** independientes: la familia, unos amigos… Cada grupo tiene sus viajes, su gente, sus ajustes y su propio Drive o servidor. Sustituye a la idea de "una familia por móvil"; en el formato compartido, `familyId` y `familyName` son ahora los del grupo y **no cambian de nombre**.

## Reglas

- Un grupo es `id` (UUID), `name` (1 a 40 caracteres) y `kind`: `family` o `friends`. El tipo solo cambia textos e icono.
- **Primero el grupo, después su conexión.** Un grupo nuevo empieza en "Solo en este móvil" y ofrece configurar Drive o servidor; se puede dejar para después.
- **Cada viaje es de un solo grupo**, elegido al crearlo. Con un solo grupo se elige solo. En esta versión un viaje no cambia de grupo.
- Sin grupos se puede crear un viaje: queda "Sin grupo", solo en este móvil, y luego se puede pasar una vez a un grupo, con aviso de que lo verá todo el grupo.
- **Aislamiento.** Nada de un grupo llega a otro:
  - Cada grupo sincroniza solo los eventos, fotos y originales de sus viajes, con su propia posición de lectura, su `historyId` y sus credenciales.
  - Un cambio que llega por un grupo sobre un viaje que ya es de otro grupo (o que nunca fue de este) y ya existe en el móvil **se rechaza**. Es la defensa contra un grupo ajeno que conozca un `tripId`.
  - Un viaje nuevo copia las categorías del viaje más reciente **del mismo grupo**, nunca de otro.
  - Las invitaciones, los móviles conectados y los errores se ven solo en su grupo.
- **Un fallo en un grupo no para a los demás.** Se sincronizan uno tras otro.
- La relación viaje → grupo es local de cada móvil: no viaja en los eventos. Quien recibe un viaje por un grupo lo guarda en ese grupo.

## Conexión por grupo

- Todo lo de `docs/conexion.md` vale para cada grupo por separado: Drive, servidor, prueba, espacio, móviles, "originales solo por wifi" y último error.
- **Drive:** cada grupo entra con la cuenta de Google que quiera; el mismo móvil puede usar varias a la vez. Los permisos se piden y renuevan para la cuenta de ese grupo, nunca para otra. El proyecto de Google Cloud y el cliente (también el ID de iOS) son de la app y sirven para todos los grupos. Dos grupos pueden usar la misma cuenta: la carpeta se busca por `familyId`.
- Al configurar Drive en un grupo de amigos se avisa: todos entran con la misma cuenta, así que conviene crear una solo para ese grupo.
- **Servidor:** cada grupo tiene su dirección y su permiso. Un mismo servidor puede guardar varios grupos separados, con un código inicial para cada uno.

## Invitaciones

- El enlace no cambia. Se añade `&k=friends` si el grupo es de amigos; sin `k`, o con otro valor, es una familia. Quien no lo conozca lo ignora.
- Aceptar una invitación **añade** un grupo; no sustituye a ninguno ni mueve viajes. Si ya se está en él, no cambia nada salvo ofrecer la conexión que falte.

## Salir de un grupo

Se confirma con dos salidas: **conservar** los viajes en este móvil, "Sin grupo", o **quitarlos** de este móvil. Quitar solo se ofrece si está todo subido; si falta algo, se dice qué. Salir nunca borra nada del Drive, del servidor ni de los demás móviles, y borra las credenciales de ese grupo. Volver a entrar en él recupera los viajes; uno conservado sin grupo vuelve al suyo.

## Pantallas

Con el mismo cuaderno de siempre.

- **Grupos** sustituye a "Mi familia" en la lista de viajes: una tarjeta por grupo (nombre, tipo, dónde se comparte, estado) y botones **Crear un grupo** (Familia o Amigos) y **Unirme con una invitación**. Debajo, "En este móvil": tu nombre, color y apariencia.
- **La página del grupo** reúne sus ajustes: nombre y tipo, **Conexión**, **Invitar**, sincronización, originales por wifi, categorías si procede y **Salir del grupo**.
- **La lista de viajes** separa por grupo cuando hay más de uno, con su nombre como título. Dentro de un viaje se ve de qué grupo es.
- **Nuevo viaje** pregunta el grupo si hay más de uno.
- **Primer uso:** nombre, y después crear una familia o grupo, unirse a uno, o "Ahora no".
- **Sincronización** suma todos los grupos. "Ya puedes desconectar" exige que todos los que tienen conexión estén al día; si alguno falla o falta, dice cuál. Desde un grupo se ve solo el suyo.
- Los textos dicen "la familia" o "el grupo" según el tipo.

## Datos anteriores

No hay datos reales que conservar. Aun así, una instalación 0.2.0 debe abrirse sin errores: su familia, si existe, pasa a ser el primer grupo con sus viajes y su conexión; si no existe, los viajes quedan "Sin grupo".
