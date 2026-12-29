# Preparar Google Drive para un grupo

El proyecto de Google Cloud se prepara **una sola vez** y sirve para todos los grupos, con calma (unos 15 minutos). Después, en cada móvil solo hay que entrar con la cuenta. La app guía los mismos pasos en **Grupos → el grupo → Conexión → Google Drive**; esta guía sirve para hacerlos desde un ordenador.

Las páginas de Google pueden salir en inglés, y Google cambia a veces los nombres de los botones.

## Antes de empezar

- **Una cuenta de Google para cada grupo.** Todos sus móviles entrarán con la misma. Vale una que ya tengáis o una nueva solo para los viajes; en un grupo de amigos, mejor una nueva. Un móvil puede usar a la vez las cuentas de sus distintos grupos. El proyecto se prepara con una de ellas.
- **Dos datos de la app**, que se ven en el móvil en el paso «Presenta esta app a Google», con un botón para copiarlos:
  - Nombre del paquete: `com.cortins.carlostravels`
  - Huella SHA-1 de la firma. Depende de con qué clave se firmó la app instalada: cópiala de vuestro móvil, no de otra parte. Si tenéis el archivo APK, también sale con `apksigner verify --print-certs app.apk`.

No se necesita ninguna clave de API ni ningún secreto, y no hay que copiar nada del ordenador al móvil.

## 1. Crear el proyecto

1. Abre <https://console.cloud.google.com/projectcreate>.
2. En «Project name» escribe `Carlos Travels` y pulsa **Create**.
3. En los pasos siguientes comprueba que arriba aparece ese proyecto.

## 2. Activar la API de Drive

1. Abre <https://console.cloud.google.com/apis/enableflow;apiid=drive.googleapis.com>.
2. Comprueba el proyecto, pulsa **Next** y **Enable**.

## 3. Rellenar la pantalla de permiso

1. Abre <https://console.developers.google.com/auth/branding> y pulsa **Get Started**.
2. Nombre de la app: `Carlos Travels`. Correo de ayuda: el de la familia.
3. En «Audience» elige **External**.
4. Correo de contacto, acepta las condiciones y pulsa **Create**.

## 4. Publicarla «en producción»

1. Abre <https://console.developers.google.com/auth/audience>.
2. Pulsa **Publish app** y confirma. Debe quedar en **In production**.

Este paso importa: mientras está en **Testing**, el permiso caduca a los 7 días y los móviles dejan de sincronizar.

La app solo pide `drive.file` (ver y gestionar los archivos que ella misma crea), que Google no considera un permiso delicado.

## 5. Presentar la app a Google

1. Abre <https://console.developers.google.com/auth/clients> y pulsa **Create client**.
2. Tipo: **Android**.
3. Pega el nombre del paquete y la huella SHA-1.
4. Pulsa **Create**.

Si algún móvil tiene la app firmada con otra clave (otra huella SHA-1), crea otro cliente Android con esa huella en el mismo proyecto.

## 5 bis. Si hay algún iPhone

El iPhone necesita su propio cliente, **en el mismo proyecto** (si se creara otro proyecto, cada plataforma vería solo sus archivos).

1. En el iPhone: **Grupos → el grupo → Conexión → Google Drive → No, hay que prepararlo** (o **Sí, pero solo para Android**) hasta «Presenta esta app a Google», y copia el identificador que muestra la app.
2. En <https://console.developers.google.com/auth/clients>: **Create client**, tipo **iOS**, pega el identificador en «Bundle ID» y pulsa **Create**.
3. Copia el **Client ID** (termina en `.apps.googleusercontent.com`; no es secreto) y pégalo en la app, en el paso siguiente.

El ID se escribe una vez: las invitaciones que se envían desde ese iPhone lo llevan (`i`) y los demás iPhone no tienen que teclearlo. También se puede pegar en un móvil Android, en **Grupos → el grupo → Conexión → Para invitar iPhone**, y sus invitaciones lo llevan.

Si la app se firma de otra manera (por ejemplo, con otra cuenta gratuita) y su identificador cambia, crea otro cliente iOS con el nuevo.

## 6. En cada móvil

1. En la app: **Grupos → Crear un grupo**, en el primer móvil.
2. **Conexión → Google Drive → Sí, ya está preparado → Entrar con Google**, con la cuenta del grupo. Si el proyecto es nuevo y el grupo usa otra cuenta, el proyecto sigue valiendo.
3. Si Google avisa de que no ha verificado la app, es vuestro propio proyecto: **Advanced** y continuar.

A los demás móviles es más cómodo enviarles la invitación desde **Grupos → el grupo → Invitar**: dice a qué grupo unirse y que se usa Drive. No lleva contraseñas.

## Si algo falla

| Lo que dice la app | Qué revisar |
|---|---|
| Google no reconoce esta app | El cliente Android: nombre del paquete y SHA-1 exactos, en el mismo proyecto. Un cambio puede tardar unos minutos en valer. |
| La API de Drive no está activada | El paso 2, y esperar unos minutos. |
| Hay que volver a entrar | Pulsa entrar. Si pasa cada semana, falta el paso 4. |
| No hay permiso | Entra con la cuenta del grupo y acepta el acceso. |
| No queda espacio | El Drive de esa cuenta está lleno. |
| (iPhone) Google no reconoce esta app, o la página de Google da error al entrar | El cliente iOS: mismo proyecto y el identificador que muestra ahora la app; revisa el Client ID pegado. |

**No borres ni muevas a mano** la carpeta `CarlosTravels` del Drive. Si se borra, los móviles vuelven a subir lo que tengan, pero lo que solo estaba allí se pierde.
