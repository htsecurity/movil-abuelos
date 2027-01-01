# Control a distancia: contrato entre las apps de la familia, la nube y su móvil

Este documento manda para el móvil del mayor (AbueloOS), las apps de la familia (Android e iPhone)
y la base de datos (Supabase). Si algo no cuadra con el código, manda este documento.

Desde la app de la familia se le puede abrir una app en su móvil, ocultarla o volver a mostrarla,
ponerle o quitarle botones en la pantalla de inicio (de una app o de un enlace web), pedir al móvil
que vuelva a enviar su lista de apps y elegir el volumen mínimo de su móvil. El móvil solo hace órdenes **firmadas** con el código de
vinculación que enseña su propia pantalla.

## 1. Tablas

Se crean con las migraciones de `backend/supabase/migrations/`, ejecutadas en orden:
`009_family_alerts.sql`, `010_remote_orders.sql` y `013_remote_volume.sql` (añade `set_volume` a los
tipos de orden permitidos). Todas se pueden volver a ejecutar sin romper nada. Una nube sin la `013`
rechaza las órdenes `set_volume` al crearlas (HTTP 400, código `23514`).

### `elder_commands`: órdenes de la familia para el móvil

| columna | tipo | notas |
|---|---|---|
| id | uuid pk | lo genera la app de la familia (UUID v4, minúsculas) |
| elder_id | text | el id de su fila en `elders` (por ejemplo `carmen`) |
| kind | text | ver §3 |
| target | text | paquete Android, URL https para botones web o `item_id` (ver §3); `''` si no aplica |
| label | text | texto del botón (máximo 18 caracteres); `''` si no aplica |
| args | text | **JSON como texto** (se firma tal cual, byte a byte). `'{}'` si no hay nada |
| issued_at | bigint | epoch en milisegundos del momento de firmar, en la app de la familia |
| sig | text | firma HMAC (ver §2) |
| status | text | `pending` → `running` → `done` / `failed` / `rejected`; o `cancelled` (la familia, solo si seguía `pending`) |
| result | text | frase en español para la familia («Abierta WhatsApp en su móvil», «No se pudo: …») |
| created_by | text | nombre del familiar o del dispositivo (informativo, no se firma) |
| created_at, updated_at | timestamptz | `updated_at` lo pone un trigger |

**Reglas de acceso** (clave `anon`, solo la familia de la migración `002`):
- Leer, crear y actualizar. Una orden nueva siempre empieza en `pending`.
- El trigger `elder_commands_guard` (función `elder_command_guard`) solo deja pasar
  `pending` → `running` o `cancelled` y `running` → `done`, `failed` o `rejected`. Una orden terminada
  nunca vuelve a `pending`, y las columnas firmadas (`id`, `elder_id`, `kind`, `target`, `label`,
  `args`, `issued_at`, `sig`, `created_by`, `created_at`) no se pueden cambiar. Si se intenta, la
  base de datos responde con el código `42501`.
- Quien tenga la clave `anon` puede crear filas, pero el móvil solo ejecuta las que llevan una firma
  válida (§2). La clave `anon` es como una contraseña de la familia.

### `elder_apps`: lo que el móvil informa

Clave primaria `(elder_id, item_id)`. `item_id` = nombre del paquete, o `web:<uuid>` para un botón web.

Columnas: `kind` (`app` | `web`), `label`, `package_name`, `url`, `version_name`, `is_system`,
`hidden`, `approved` (la familia la permitió: el quiosco puede abrirla), `on_home` (tiene botón en
inicio), `button_label`, `icon_png` (PNG en base64, 96 px, opcional), `updated_at`.

El móvil es el único que escribe aquí: hace upsert de sus filas y borra las que ya no existen.
Las apps de la familia solo leen.

### `elder_alerts` y `elder_alert_raise`: avisos a la familia

`elder_alerts` (`id`, `elder_id`, `kind` ∈ `caida | salud | perdido | estafa | otro`, `message`,
`created_at`, `seen_at`). Las apps de la familia leen los avisos y los marcan como vistos
(`seen_at`, la única columna que la clave `anon` puede cambiar). Con esa clave no se pueden crear filas directamente.

El móvil crea avisos solo con la función
`elder_alert_raise(p_elder_id text, p_kind text, p_serious boolean default false)`
(`POST /rest/v1/rpc/elder_alert_raise`). Envía solo el tipo, **nunca lo que ha dicho**, y la base
de datos guarda una de estas frases fijas:

| p_kind | p_serious | frase |
|---|---|---|
| `caida` | sí | Ha dicho en su móvil que se ha caído y no puede levantarse. |
| `caida` | no | Ha dicho en su móvil que se ha caído. |
| `salud` | sí | Ha dicho en su móvil que se encuentra muy mal. |
| `salud` | no | Ha dicho en su móvil que se encuentra mal. |
| `perdido` | | Ha dicho en su móvil que se ha perdido. |
| `estafa` | | Ha dicho en su móvil que alguien le pide dinero o códigos. |

Devuelve `true` si escribió el aviso y `false` si esa misma frase ya se escribió para ese mayor en
los últimos 10 minutos. Un tipo desconocido da el error `22023`; un mayor de otra familia, `42501`.
Como mucho, 6 frases fijas por mayor cada 10 minutos.

## 2. Firma de las órdenes

**Código de vinculación** (lo genera el móvil en la pantalla FAMILIA › «Vincular la app de la familia»):
16 caracteres del alfabeto `ABCDEFGHJKLMNPQRSTUVWXYZ23456789` (sin I, O, 0 ni 1; 80 bits), que se
enseña como `ABCD-EFGH-JKLM-NPQR`. **Normalizar**: pasar a mayúsculas y quitar espacios y guiones;
si no quedan exactamente 16 caracteres del alfabeto, el código no vale.

**Clave HMAC** = los bytes UTF-8 del código normalizado (16 bytes).

**Texto firmado** (UTF-8, separador `\n`, sin `\n` al final):

```
v1
<id>
<elder_id>
<kind>
<target>
<label>
<args>
<issued_at en decimal>
```

**sig** = Base64 estándar (con relleno `=`, sin saltos de línea) de HMAC-SHA256(clave, texto).

`args` se firma tal cual llega: si una app escribe las claves del JSON en otro orden, la firma cambia.
Por eso la app que firma guarda en `args` exactamente el texto que ha firmado.

Vectores de prueba (código `ABCD-EFGH-JKLM-NPQR`):

| id | elder_id | kind | target | label | args | issued_at | sig |
|---|---|---|---|---|---|---|---|
| `3f2b8c1e-5d6a-4b7c-9e8f-0a1b2c3d4e5f` | `demo` | `open_app` | `com.google.android.youtube` | `` | `{}` | `1765200000000` | `oxCsDrJwBaMuhI6K35nyYlPWWMcVPuKwtBUYRSP1SGE=` |
| `9a8b7c6d-1111-2222-3333-444455556666` | `demo` | `add_button` | `https://www.rtve.es/play/radio/` | `RADIO NACIONAL` | `{"emoji":"📻"}` | `1765200000000` | `5nyvQizqQy54zEgYYU5UlOwuxwWd7TJVPy4uiCv4qnI=` |

Implementación de referencia: `scripts/remote_order.py` (firma, envía y lista órdenes; §5).

## 3. Tipos de orden

| kind | target | label | args | qué hace el móvil |
|---|---|---|---|---|
| `open_app` | paquete | | | Enciende la pantalla y abre la app (y la permite en el quiosco). Nunca durante una llamada ni la cuenta atrás de URGENCIA, ni mientras tiene delante el botón de llamar al 112 en PREGUNTAR (dos minutos como mucho), ni mientras suena una medicina o se le dice una cita: entonces responde `failed` y «Ahora está atendiendo un aviso. Prueba en un minuto.» |
| `hide_app` | paquete | | | La oculta (`setApplicationHidden(true)`), le quita el botón y el permiso |
| `show_app` | paquete | | | La vuelve a mostrar (o la recupera si es del sistema) y la permite |
| `add_button` | paquete **o** URL `https://` | texto del botón | `{"emoji": "📻"}` opcional | Botón propio en inicio. Paquete: abre la app (y la permite). URL: abre la web a pantalla completa con un botón gigante VOLVER AL INICIO. Como mucho 4 botones propios |
| `remove_button` | `item_id` (paquete o `web:<uuid>`) | | | Quita ese botón |
| `refresh_apps` | | | | Vuelve a enviar su lista a `elder_apps` |
| `refresh_apps` | `sound:churches` | vacío | `{"enabled":true}` o `{"enabled":false}` | Activa o desactiva el ajuste de iglesias |
| `set_volume` | `''` | `''` | `{"ring":R,"call":C,"media":M}` (ver abajo) | Guarda el volumen mínimo de la familia y lo pone en su móvil |

Cualquier otro `kind` se responde con `rejected` y «Orden desconocida: este móvil no sabe hacer eso.».
Así responden también los móviles con una versión anterior a `set_volume`.

### Silencio en iglesias (AbueloOS 3.4.6 y Familia 2.3)

Se reutilizan las tablas existentes. La orden lleva un valor absoluto y exige el mismo vínculo, destino, firma, plazo y control de repetición que las demás. El móvil admite únicamente las dos cadenas literales anteriores. El ajuste nunca crea un consentimiento ni concede un permiso de Android.

El móvil informa del ajuste en la fila de `elder_apps` con `item_id=button:churches`. Su `version_name` vale `off`, `on` o `paused` (seleccionado sin ubicación precisa disponible). No representa una aplicación instalable ni un botón de inicio. Si la fila falta o el estado no se reconoce, Familia no muestra el interruptor. La confirmación requiere la respuesta del móvil y el estado actualizado. La fila carece de posición e identificador de edificio. El campo general `in_quiet_mode` conserva su significado anterior de temporizador o zona manual.

### `set_volume`: volumen mínimo

`target` y `label` van vacíos (`''`); si traen algo, la orden se rechaza. `args` es **exactamente** este
texto: las tres claves en este orden, sin espacios, con números enteros sin ceros delante:

```
{"ring":70,"call":100,"media":60}
```

| clave | grupo en su móvil | qué suena | mínimo | máximo |
|---|---|---|---|---|
| `ring` | **Timbre y avisos** (timbre, notificaciones, sonidos del sistema y teclado del teléfono) | cuando la llaman y los avisos | 30 | 100 |
| `call` | **Llamadas** | lo que oye al hablar por teléfono | 30 | 100 |
| `media` | **Radio y voz** | la radio, la voz del móvil y los vídeos | 10 | 100 |

Cada número va de 10 en 10. Las apps de la familia escriben este texto con un formato fijo (nunca con
un conversor de JSON, que puede cambiar el orden de las claves) y firman ese mismo texto. Cualquier
otra cosa (otro orden, espacios, claves de más o de menos, decimales, fuera de rango o que no vaya de
10 en 10) se responde con `rejected` y una frase que empieza por «Volumen no válido: …».

Qué hace el móvil:
- **La alarma** (los recordatorios de medicinas, también la frase que el móvil dice en voz alta con el
  recordatorio) sigue siempre al máximo; esta orden no la toca. El resto de lo que dice el móvil en voz
  alta (quién la llama, los mensajes que lee, las respuestas) va con **Radio y voz**.
- **Es un mínimo.** Al llegar la orden, el móvil guarda los tres valores y pone cada grupo exactamente
  en su nivel. Después solo lo **sube** si alguien lo baja: si ella lo sube con los botones del lateral,
  se queda más alto, pero nunca baja del nivel de la familia. Sin ninguna orden (o tras reinstalar)
  todo está al 100 %, como siempre.
- **Botones del lateral**: en todas las pantallas del móvil, el de subir sube lo que está sonando en ese
  momento (la llamada, el timbre, la radio) sin enseñar la barra de volumen de Android; el de bajar no
  hace nada. En silencio (vibración) tampoco suben nada.
- **Por qué es un mínimo y no un valor exacto**: Android guarda un volumen distinto para cada salida
  (auricular del teléfono, altavoz, auriculares Bluetooth). La orden pone el nivel exacto en la salida
  activa al llegar; las demás solo se suben si están por debajo, así que pueden quedarse más altas.
  Además, en muchos móviles el timbre, los avisos, los sonidos del sistema y el teclado del teléfono van
  unidos y con pasos distintos: el timbre puede quedar un paso por encima. Nunca queda por debajo.
- **Porcentaje a nivel de Android**: `ceil(porcentaje × máximo / 100)`, sin bajar del mínimo que permite
  Android para ese sonido. El timbre y los avisos nunca se ponen a 0 (pondría el móvil en silencio).
- **En silencio** (silencio de 1 hora o zona de iglesia o médico, el móvil vibra): la orden se guarda y el
  volumen se pone solo cuando deja de estar en silencio.

Respuestas (`done`):
- «Volumen puesto: timbre 70 %, llamadas 100 %, radio y voz 60 %.»
- «Volumen guardado: se pondrá cuando su móvil deje de estar en silencio.»
- «Volumen guardado: se pondrá en cuanto su móvil pueda.» (no se pudo poner en ese momento; lo
  reintenta solo)

La app de la familia enseña como «Último volumen puesto» el `args` de la última orden `set_volume` con
estado `done` (100/100/100 si no hay ninguna). Es el último que se puso, no lo que suena ahora.

**Paquete válido**: `^[a-zA-Z][a-zA-Z0-9_]*(\.[a-zA-Z0-9_]+)+$`, como mucho 150 caracteres.

**Paquetes protegidos** (nunca se ocultan): el propio AbueloOS, `com.android.vending`,
`com.google.android.gms`, `com.google.android.gsf`, `com.android.phone`, `com.android.server.telecom`,
cualquier marcador (`com.google.android.dialer`, `com.android.dialer` y el que tenga el móvil),
`com.android.settings`, `com.android.systemui`, `com.google.android.permissioncontroller`,
`com.android.permissioncontroller`, `com.google.android.tts`, `com.android.providers.*`,
`com.google.android.providers.*` y la pantalla de inicio de fábrica.

**Nunca en el quiosco** (no se abren, no se permiten y no llevan botón a distancia, porque la
sacarían de su pantalla): `com.android.settings`, `com.android.vending`, `com.android.systemui` y la
pantalla de inicio de fábrica.

Ocultar y mostrar apps necesita que AbueloOS sea el propietario del dispositivo (Device Owner,
lo deja así el script que prepara el móvil por USB). Si no lo es, la orden acaba en `failed`.

## 4. Cómo recoge y responde el móvil

- **Sondeo**: `GET /rest/v1/elder_commands?elder_id=eq.<id>&status=eq.pending&order=created_at.asc&limit=10`
  cada **15 s** con la pantalla encendida y cada **60 s** con la pantalla apagada, y también en cada
  sincronización. Si la nube responde 404 (aún no tiene las tablas de §1), el móvil deja de
  preguntar durante 30 minutos y lo apunta una sola vez en el registro.
- **Reclamar** (atómico): `PATCH /rest/v1/elder_commands?id=eq.<id>&status=eq.pending` con
  `{"status":"running"}` y `Prefer: return=representation`. Solo sigue si vuelve **exactamente 1 fila**;
  si no, otra petición (o la familia, cancelando) llegó antes.
- **Comprobar, en este orden** (si algo falla → `rejected` con la razón):
  1. Tiene código de vinculación guardado («Este móvil aún no está vinculado con la app de la familia.»).
  2. `elder_id` es el suyo («Esta orden es para otro móvil.»).
  3. La firma coincide, comparada en tiempo constante («La firma no coincide. Vuelve a vincular la app con el código del móvil.»).
  4. `issued_at` está entre ahora − 48 h y ahora + 10 min («La orden está caducada o tiene la hora mal. Envíala otra vez.»).
  5. El `id` no se ha ejecutado antes; el móvil guarda cada `id` mientras la orden pueda pasar el
     punto 4, más una hora de margen («Esta orden ya se hizo antes; no se repite.»).
  6. Las reglas del tipo de orden y los paquetes protegidos (§3).
- **Responder**: `PATCH …?id=eq.<id>&status=eq.running` con `{"status": "done"|"failed"|"rejected", "result": "<frase>"}`.
- **Reintentar**: las órdenes se hacen de una en una. Si la respuesta no llega a la nube, el móvil la
  guarda, no reclama ninguna otra y la vuelve a enviar en el siguiente sondeo. Si el móvil se apagó
  mientras hacía una orden, la responde como `failed` («El móvil se reinició mientras lo hacía…»).
- **Inventario**: después de cada orden, con `refresh_apps` y en la sincronización de cada 3 minutos si
  algo cambió: upsert `POST /rest/v1/elder_apps?on_conflict=elder_id,item_id`
  (`Prefer: resolution=merge-duplicates,return=minimal`) y borrado de los `item_id` que ya no existen.
  Iconos solo de apps con icono de lanzador, de 96 px, y solo cuando la fila es nueva o cambió.
- **Lista del quiosco**: las apps de siempre, más las permitidas por la familia y las de los botones propios.

## 5. Desarrollo local

- Nube local: una base de Supabase en tu ordenador (por ejemplo con la CLI de Supabase, `supabase start`)
  con todas las migraciones de `backend/supabase/migrations/` aplicadas en orden.
- Compilación de desarrollo: poner `DEV_LOCAL=1` delante del `build.sh` del lanzador permite HTTP sin
  cifrar **solo** a `10.0.2.2`, `127.0.0.1` y `localhost`. La compilación normal no lo permite.
- El receptor `org.abueloos.os/.RemoteConfigReceiver` está protegido con
  `android.permission.DUMP`, así que solo `adb shell` le puede enviar algo:
  - Vincular por cable: `adb shell am broadcast -n org.abueloos.os/.RemoteConfigReceiver -a org.abueloos.os.SET_PAIRING --es code ABCD-EFGH-JKLM-NPQR`
  - Orden sin nube (pasa por la **misma** comprobación y ejecución):
    `adb shell am broadcast -n org.abueloos.os/.RemoteConfigReceiver -a org.abueloos.os.TEST_ORDER --es json '<fila de elder_commands en JSON>'`
    (la fila la imprime `python3 scripts/remote_order.py sign …`).
  - Probar PREGUNTAR sin micrófono (solo compilación `DEV_LOCAL`):
    `adb shell am broadcast -n org.abueloos.os/.RemoteConfigReceiver -a org.abueloos.os.DEV --es ask_text "qué hora es"`
- `scripts/remote_order.py` (Python 3, sin dependencias). Lee la URL, la clave `anon` y el id del mayor
  de `.env` (las mismas líneas que `scripts/connect_cloud.sh`; lo que falte en el fichero lo toma del
  entorno) y nunca imprime la clave:
  - `python3 scripts/remote_order.py selftest`: comprueba los vectores de §2.
  - `python3 scripts/remote_order.py sign open_app com.whatsapp --code XXXX-XXXX-XXXX-XXXX`: imprime la fila firmada.
  - `python3 scripts/remote_order.py send add_button https://www.rtve.es/play/radio/ --label "RADIO NACIONAL" --args '{"emoji":"📻"}' --code XXXX-XXXX-XXXX-XXXX`:
    la envía y espera la respuesta del móvil.
  - `python3 scripts/remote_order.py send set_volume --args '{"ring":70,"call":100,"media":60}' --code XXXX-XXXX-XXXX-XXXX`:
    cambia el volumen mínimo (`target` y `label` vacíos).
  - `python3 scripts/remote_order.py list`: las 10 últimas órdenes.
