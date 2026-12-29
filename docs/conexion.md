# Conexión: dónde se comparten los viajes

Cada [grupo](grupos.md) (la familia, unos amigos…) elige una opción en **Grupos → el grupo → Conexión**. Las dos apps ofrecen las mismas. Todo lo de esta página vale para cada grupo por separado: destino, cuenta, credenciales, pendientes y errores. Se sincronizan uno tras otro y el fallo de uno no para a los demás.

| Opción | Qué necesita |
|---|---|
| **Solo en este móvil** | Nada. Es la opción inicial; no comparte ni hace copia. |
| **Google Drive** | La cuenta de Google del grupo y un proyecto de Google Cloud |
| **Servidor propio** | La dirección del servidor y un código de emparejamiento |

La lógica de sincronización es una sola. Cambia únicamente la implementación de `SyncTransport`.

## Reglas comunes

- **Un asistente paso a paso** para cada opción, con textos sencillos, enlaces directos y una comprobación al final de cada paso.
- **Botón "Probar conexión"** que dice qué falla y cómo arreglarlo: sin internet, dirección errónea, certificado no válido, código caducado, permiso denegado, sin espacio.
- La configuración la hace una persona. Los demás la reciben **con el QR o el enlace** y solo confirman, además de iniciar sesión si es Drive.
- Las credenciales de cada móvil se guardan en Android Keystore o en el Llavero de iOS. Nunca en los registros, las copias ni el repositorio.
- El estado siempre es visible: última sincronización, elementos pendientes, espacio usado y último error.
- **Cambiar de opción no pierde nada.** Antes de cambiar se explica qué pasará; después, cada móvil vuelve a subir al sitio nuevo todo lo que tiene en local, incluidos los originales. Lo guardado en el sitio anterior no se borra.
- Si en el sitio anterior hay originales que este móvil no tiene, se ofrece descargarlos antes de cambiar.

## Progreso de la sincronización

Sirve para saber si ya se puede apagar el wifi o el móvil.

- **Aviso pequeño** en la lista de viajes y dentro del viaje, solo mientras hay algo en marcha o pendiente: "Subiendo 12 de 48". Al tocarlo se abre la pantalla. No tapa nada ni bloquea.
- **Pantalla "Sincronización"**, también desde Conexión: las fotos pasan de este móvil al cuaderno común, con una barra de progreso real y lo que falta por tipo (cambios, fotos, originales) y en MB, subiendo y bajando por separado.
- Arriba, una frase que responde a la pregunta:
  - "No apagues el wifi todavía: faltan 36 fotos (180 MB)."
  - "Ya puedes desconectar. Todo está subido."
  - "Puedes desconectar: lo que falta seguirá cuando vuelva la red."  (si solo quedan originales, dice cuántos)
  - "Esperando wifi para 20 originales."
- Con varios grupos la frase habla del que va peor y lo nombra: "Ya puedes desconectar" exige que todos los que comparten estén al día. Desde la página de un grupo se ve solo el suyo.
- "Ya puedes desconectar" solo aparece con todo confirmado por el destino y sin bajadas pendientes conocidas.
- Desconectar a medias nunca estropea nada, y la pantalla lo dice.
- El progreso no retrocede ni inventa tiempos restantes. Si no se conoce el total, no se muestra porcentaje.

## Google Drive

Permiso `drive.file`. No se usa ninguna clave de API ni secreto de cliente.

- Android: cada grupo guarda qué cuenta usa y los permisos se piden siempre para esa, nunca para otra. Al conectar un grupo, Google pregunta cuál.
- Android: se autoriza con el proyecto de Google Cloud en el que se han registrado el nombre del paquete y el SHA-1 de la firma. La app muestra ambos datos con un botón para copiarlos.
- iOS: se introduce el **ID de cliente de iOS**, que no es secreto. Se inicia sesión en el navegador del sistema con PKCE. La app muestra su identificador de paquete real, que puede cambiar al firmarla con una cuenta gratuita.
- El ID de cliente de iOS viajará en la invitación para no tener que escribirlo en cada iPhone (parámetro `i`, ver `docs/arquitectura.md`).
- La guía paso a paso para hacerlo desde un ordenador está en `docs/google-drive.md`.

## Servidor propio

- Dirección con **dominio y puerto**, por ejemplo `https://viajes.example.com:8443`. Sin puerto se usa el 443.
- **Solo HTTPS**, con certificado válido. No se ofrece ignorar errores de certificado.
- Al escribirla se normaliza y se valida: sin usuario, contraseña, consulta ni fragmento.
- El primer móvil usa un código de un solo uso que da el servidor. Los demás se unen con una invitación de un solo uso y con caducidad.
- Desde la app se ven los móviles conectados y se puede quitar el acceso a uno.
- En el servidor, el dominio y los puertos se eligen en el archivo `.env` o con un instalador interactivo.

La instalación del servidor se explica en `docs/servidor.md`.

## Cómo sincroniza Android

- Al abrir la app, cuando vuelve la red con la app abierta, unos segundos después de cada cambio y, cada pocas horas, en segundo plano (WorkManager, con condición de red). También con «Sincronizar ahora».
- Sin red todo funciona igual; los cambios esperan y se ve cuántos faltan.
- Las versiones reducidas van por cualquier red. Los originales, solo por wifi salvo que se cambie en la página del grupo.
- Nada se da por subido hasta que el destino lo confirma. Lo interrumpido continúa donde iba.
- Si el destino cambia, si cambia el `historyId` del servidor o si desaparece la carpeta de Drive, se vuelve a subir todo lo que el móvil tiene.
- Los permisos se guardan cifrados con Android Keystore y quedan fuera de las copias de seguridad.

- La pantalla «Sincronización» lee `ConnectionManager.progress` (también cuando sincroniza WorkManager). Los totales no bajan durante una pasada y un archivo reanudado empieza donde el destino dijo.

## Cómo sincroniza iPhone

- Al abrir la app, cuando vuelve la red o el wifi con la app abierta, unos segundos después de cada cambio, con «Sincronizar ahora» y en el rato que iOS concede al salir de la app.
- Con la app cerrada solo cuando iOS decide despertarla (`BGAppRefreshTask`, unos 30 segundos). **iOS no garantiza cuándo ni si lo hará**: no lo hace con la «Actualización en segundo plano» desactivada, en modo de bajo consumo ni si se cierra la app desde el selector. No se usa `URLSession` en segundo plano.
- Lo cortado continúa donde iba la siguiente vez, también los originales grandes.
- Los permisos se guardan en el llavero, solo en ese dispositivo.
- La pantalla «Sincronización», el aviso pequeño y sus frases son los mismos que en Android.
