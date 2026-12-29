# ping-metro

Un móvil Android envía su posición y su batería cada pocos minutos a un pequeño servicio en PHP.
Uno o varios móviles más las leen y dan avisos. Móvil que envía: [DEVICE_INFO.md](DEVICE_INFO.md);
móvil que recibe y de desarrollo: [DEVICE_INFO_MOTO_G55.md](DEVICE_INFO_MOTO_G55.md). La app está en
`android/`.

## Envío

`POST https://ekult.co.uk/ping/ping.php`, cabecera `X-Ping-Token: <clave de envío>`, cuerpo JSON.
La clave es la propia del móvil (ver «Instalar en un móvil, sin cable»), válida solo para su `device`,
o la compartida `PING_TOKEN`.

| Campo | Obligatorio | Valor |
|---|---|---|
| `device` | sí | 1-32 caracteres de `a-z 0-9 -` |
| `id` | sí | único por informe, 8-64 caracteres de `A-Z a-z 0-9 -` (un UUID); se repite el mismo al reintentar |
| `at` | sí | cuándo se midió, hora Unix en segundos |
| `lat`, `lon` | no | grados, los dos o ninguno; se repiten mientras el móvil está quieto |
| `accuracy` | no | metros |
| `battery` | no | 0-100 |
| `charging` | no | `true` / `false` |
| `steps` | no | valor del contador de pasos |
| `plugged` | no | `true` mientras está enchufado |
| `moved` | no | `true` si el móvil se ha movido desde el informe anterior |
| `unlocks` | no | veces que se ha desbloqueado desde el informe anterior |
| `screen_secs` | no | segundos de uso (pantalla encendida y desbloqueada) desde el informe anterior |
| `version` | no | código de versión de la app |
| `knock`, `knock_at` | no | golpe fuerte seguido de quietud (en pruebas): máximo en milésimas de g, y cuándo; los dos o ninguno |
| `motion_secs`, `motion_avg`, `motion_peak`, `jolts` | no | movimiento desde el informe anterior, para calibrar los golpes: segundos medidos con el acelerómetro, movimiento medio (0 es quieto) y máximo (1000 es quieto) en milésimas de g, y veces que pasó de 3 g; los cuatro o ninguno. Faltan si nadie llevaba el móvil |

`200` significa guardado (`duplicate: true` si ya lo estaba). Con `400`, `401` y `413` no sirve
reintentar; con `500` y `503` puede que sí.

Los informes van a `ping-data/ping.sqlite`, junto a `public_html`, así que no se puede llegar a ellos
desde la web. **Los informes de más de 7 días se borran**, posiciones incluidas: en cada envío, en cada
lectura y una vez al día con `.github/workflows/cleanup.yml`, por si todos los móviles se quedan
callados. No hay copia de seguridad.

## Lectura

`GET https://ekult.co.uk/ping/reports.php`, cabecera `X-Ping-Token: <PING_READ_TOKEN>` (con la clave
de envío responde `401`, así que el móvil que envía no puede leer posiciones).

- Sin parámetros: `{"now": …, "latest": [{"device", "report", "position", "knock", "knocks", "usual_shake"}], "setup": […]}`,
  con una entrada por móvil en `latest`.
  - `report` es el último informe.
  - `position` es el último informe con posición (o `null`).
  - `knock` es el último golpe de las últimas 24 horas, `{"at", "mg"}`, o `null`. Solo cuenta si supera lo
    habitual de ese móvil: la sacudida que solo 1 de cada 20 informes supera en los últimos 7 días. Los de más de 3,9 g cuentan siempre. Con
    menos de 5 días medidos cuentan todos.
  - `knocks` son todos los golpes de esas 24 horas y `usual_shake` esa sacudida habitual (o `null`): desde
    la 0.12 elige la app, con el límite puesto en «avisos» para cada móvil.
  - `setup` son los móviles que se están instalando y aún no han enviado nada: `{"device", "step", "at"}`.
- `?device=a13&from=…&to=…` (segundos Unix, `to` sin incluir, 32 días como máximo):
  `{"now": …, "reports": […]}`, primero los más antiguos.

## Móvil que recibe

Es la misma app, con «Ver la ubicación de otro» y `PING_READ_TOKEN`. Páginas: «ahora» (el último
informe, y el último golpe fuerte durante 24 horas o hasta quitarlo), «día» (recorrido, paradas,
actividad, movimiento y golpes, y un botón que calcula el movimiento normal de ese móvil con los
últimos 7 días) y «avisos».

Puede haber avisos de varios móviles a la vez. Cada móvil tiene su propio interruptor, sus límites y
hasta dos casas, que se añaden mientras ese móvil está allí. Todo eso se guarda en el móvil que recibe,
así que cada uno configura lo suyo. Comprueba cada 15 minutos y avisa cuando un móvil:

- lleva más de 30 minutos sin enviar nada (se puede cambiar, de 20 minutos a 4 horas)
- tiene menos del 20 % de batería y no está enchufado
- no está en ninguna de sus casas (se puede desactivar)
- no se ha usado ni movido por la mañana (a las 10:30) o durante 5 horas a lo largo del día; los dos
  límites se pueden cambiar
- está fuera de casa y nadie lo usa ni lo mueve desde hace 45 minutos (en pruebas)
- ha recibido un golpe más fuerte de lo normal en ese móvil y después se ha quedado quieto (en pruebas);
  a partir de 4 g avisa siempre, y ese límite se puede cambiar

También avisa si él mismo no consigue conectar con el servidor. Los golpes solo se detectan mientras
alguien lleva el móvil encima; que se caiga el móvil también cuenta, y una caída suave no.
**No es un sistema de emergencias.**

## Registro

`log.php` guarda durante 7 días el registro de la propia app: arranques y cómo terminó la última vez,
red, envíos fallidos, permisos y límites de batería, y errores. Nunca posiciones, claves ni el uso del
móvil. La app envía las líneas nuevas al arrancar, una vez por hora y cuando vuelve la conexión. Para
leerlo: `bash server/log.sh <device>` (pide `PING_READ_TOKEN`).

## Instalar en un móvil, sin cable

1. Una sola vez: `bash android/new-signing-key.sh`, y guardar copia de los dos archivos que indica.
2. Publicar la app: subir `versionCode` y `versionName`, después
   `cd android && ./gradlew assembleRelease`, copiar el APK como `ping.apk` y
   `gh release create v<versionName> ping.apk`. La página ofrece siempre la última versión.
3. `bash server/invite.sh <device> <nombre>` da un enlace para enviar. Vale 7 días y para un solo
   móvil. Un enlace nuevo anula el anterior.

La página (`instalar.html`) instala la app y la abre con el código de un solo uso. La app dice qué
comparte y con quién; al aceptar, crea su propia clave y la registra con el código (`claim.php`, que
solo guarda el hash). Después pide los permisos, dice a `setup.php` cuál falta y empieza a enviar. Para
actualizar, se abre otra vez cualquiera de estos enlaces y se toca «Instalar»: la clave y los ajustes
se conservan.

Otro móvil que reciba no necesita invitación: se abre `https://ekult.co.uk/ping/instalar.html` en él, se
toca «Instalar» (no «Conectar»), se abre la app, se elige «Ver la ubicación de otro» y se escribe
`PING_READ_TOKEN`.

`PING_READ_TOKEN` enseña todos los móviles. Para que otra persona vea solo uno,
`bash server/guest.sh <device>` crea una clave de invitado, que se escribe en el mismo sitio. No ve los
demás móviles ni el registro. Solo hay una: crear otra anula la anterior, y
`bash server/guest.sh --cancel` la quita.

Para anular la clave de un móvil, se crea un enlace nuevo para el mismo `device` y se usa.

## Pruebas

`bash server/tests/smoke.sh` (necesita `php-cli`, `php-sqlite3` y `jq`).

App: `cd android && ./gradlew testDebugUnitTest lintDebug assembleDebug`.

## Despliegue

`.github/workflows/deploy.yml` prueba y despliega `server/public/` con cada push a `main` que toque
`server/`, o a mano con `gh workflow run deploy.yml`.

- Secretos: `SSH_HOST`, `SSH_PORT`, `SSH_USER`, `SSH_KEY`, `PING_READ_TOKEN`, `PING_TOKEN` (opcional:
  sin él solo pueden enviar los móviles con clave propia), `PING_INVITE` (lo escribe `server/invite.sh`),
  `PING_GUEST` (opcional, lo escribe `server/guest.sh`)
- Variables: `SSH_HOST_FP`, `DEPLOY_PATH` (tiene que acabar en `/public_html/ping`; el despliegue borra
  cualquier otra cosa que haya en esa carpeta)

Para cambiar una de estas claves, se guarda de nuevo su secreto, se lanza el workflow y se actualiza el
móvil que la usa.
