# Agenda · Direcciones privadas

Agenda personal de direcciones con registro, inicio y cierre de sesión, edición de perfil y baja. Cada titular puede añadir, modificar, buscar y eliminar sus direcciones, guardar un complemento y marcar favoritas. Los filtros funcionan en el navegador y las consultas de la API se limitan a la cuenta autenticada.

## Arranque local

Necesitas JDK 21 con `JAVA_HOME` configurado. El wrapper oficial obtiene Maven 3.9.16 y comprueba su SHA-256. La primera compilación requiere conexión a Maven Central.

En PowerShell, abre la carpeta del proyecto y ejecuta

```powershell
.\mvnw.cmd verify
java -jar build/agenda-1.0.0.jar
```

En macOS o Linux, sustituye la primera línea por `sh ./mvnw verify`. Abre [Agenda en el puerto 8087](http://127.0.0.1:8087/) y pulsa **Crear cuenta**. Utiliza datos ficticios. El modo predeterminado crea una base H2 independiente y vacía en memoria. Al detener el proceso con `Ctrl+C` se descartan sus datos.

Para comprobar el aislamiento manualmente, añade una dirección en una cuenta y crea otra en una ventana privada. La segunda agenda empezará vacía. Cambiar los datos de la cuenta requiere la contraseña actual y obliga a iniciar sesión de nuevo en todos los dispositivos.

## Datos persistentes con MySQL

1. Prepara una base MySQL independiente con codificación `utf8mb4` y tablas InnoDB. Revisa y ejecuta [agenda.sql](src/main/resources/agenda.sql) una sola vez con una cuenta de administración del esquema.
2. Crea una cuenta para la aplicación con permisos `SELECT`, `INSERT`, `UPDATE` y `DELETE` únicamente sobre `agenda_cuenta` y `agenda_direccion`.
3. Define las variables en el entorno del proceso o en un gestor de secretos.

| Variable | Contenido |
| --- | --- |
| `DB_URL` | URL JDBC de la base MySQL sin credenciales. Para conexiones remotas con certificados de confianza, usa `sslMode=VERIFY_IDENTITY`. |
| `DB_USER` | Cuenta de la aplicación |
| `DB_PASSWORD` | Contraseña de esa cuenta |

Activa el perfil explícito para el proceso que utilizará MySQL.

```sh
java -jar build/agenda-1.0.0.jar --spring.profiles.active=mysql
```

La aplicación no inicializa tablas en ese perfil. El esquema nuevo mantiene separadas las cuentas y direcciones antiguas. No hay migración automática ni se reutilizan contraseñas anteriores. Si necesitas recuperar datos del ejercicio, verifica antes la titularidad, pide que se creen credenciales nuevas y migra únicamente las direcciones autorizadas.

## Protección de las cuentas

- Spring Security almacena una sesión por navegador con cookie HTTP-only, `SameSite=Strict` y caducidad de 15 minutos de inactividad. El acceso rota el identificador de sesión y el token CSRF.
- Las contraseñas admiten entre 12 y 128 caracteres. Se almacenan con PBKDF2-HMAC-SHA256, 600 000 iteraciones y una sal aleatoria de 16 bytes.
- El registro guarda nombre, apellidos opcionales, correo y credencial codificada. Se han retirado el listado general de personas y la recogida de NIF, edad y estado civil.
- El servidor determina el titular desde la sesión y utiliza consultas parametrizadas. La baja exige la contraseña actual y elimina solo las direcciones vinculadas a esa cuenta.
- La escucha predeterminada es local. Antes de publicar en una red, configura HTTPS, cookie segura y límites de intentos de acceso. Rota cualquier credencial que siga vigente en el historial del repositorio.

## API

Primero realiza `GET /api/sesion` y conserva la cookie. Envía el valor de `csrf` en la cabecera `X-CSRF-TOKEN` con cada escritura, incluido el acceso. Vuelve a obtenerlo al iniciar o cerrar sesión.

| Método y ruta | Función |
| --- | --- |
| `GET /api/sesion` | Estado de la cuenta, modo temporal y token CSRF |
| `POST /api/registro` | Alta con `nombre`, `apellidos`, `correo` y `clave` en JSON |
| `POST /api/acceso` | Formulario URL-encoded con `correo` y `clave` |
| `POST /api/salir` | Cierre de sesión |
| `PUT /api/cuenta` | Datos del titular, contraseña `actual` y nueva `clave` opcional |
| `DELETE /api/cuenta` | Baja con la contraseña `actual` en JSON |
| `GET /api/direcciones` | Fichas propias en orden de alta descendente |
| `POST /api/direcciones` | Alta con `linea`, `complemento` y `favorita` |
| `PUT /api/direcciones/{id}` | Edición de una dirección propia |
| `DELETE /api/direcciones/{id}` | Eliminación de una dirección propia |

## Estructura y pruebas

El código activo está en [src/agenda/java](src/agenda/java/es/agenda/) y la interfaz en [src/main/resources/static](src/main/resources/static/). Spring Boot 4.2.1 genera un JAR en `build/`. El código Java EE original en `src/main/java` y las páginas JSP de `WebContent` se conservan para consultar el ejercicio. Quedan fuera del código compilado y del JAR. No publiques esas carpetas ni ejecutes los servlet antiguos.

La copia estática para portfolio admite `globalThis.AGENDA_DEMO` con datos ficticios cargados antes de `agenda.js`. Esa copia oculta la gestión de cuentas y trabaja en memoria hasta recargar la página.

Ejecuta `.\mvnw.cmd test` en Windows o `sh ./mvnw test` en macOS y Linux. Las seis pruebas de integración con MockMvc y H2 cubren recursos estáticos, acceso y CSRF, validación, almacenamiento de contraseñas, aislamiento de dos titulares, revocación de sesiones y baja en cascada. El perfil MySQL requiere una validación aparte en una base preparada.
