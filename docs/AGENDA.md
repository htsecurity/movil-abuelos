# Su agenda: contrato entre las apps de la familia, la nube y su móvil

Este documento manda para el móvil del mayor, las dos apps de la familia (Android e iPhone) y la
base de datos. Si algo no cuadra con el código, manda este documento.

La familia apunta en la pestaña «Agenda» una cita, un cumpleaños o una visita. Su móvil le avisa la
víspera y el mismo día con una tarjeta amarilla bajo el reloj y en voz alta, y le cuenta lo que tiene
cuando toca el reloj o pregunta en PREGUNTAR. El móvil solo enseña, programa y dice citas **firmadas**
con el código de vinculación que enseña su propia pantalla (el mismo que las órdenes a distancia,
`docs/REMOTE_ORDERS.md` §2).

## 1. Piezas

| pieza | dónde |
|---|---|
| tablas, reglas y límites | `backend/supabase/migrations/014_elder_events.sql` |
| prueba de las reglas (se deshace sola) | `backend/supabase/tests/elder_events_check.sql` → `AGENDA RULES OK` |
| firma de referencia | `scripts/remote_order.py sign-event` (y sus vectores en `selftest`) |
| móvil: reglas puras | `EventText`, `EventSigning`, `EventRules`, `EventSayings`, `EventRefusals` + `tools/event_rules_selftest.sh` |
| móvil: almacén, avisos, voz, nube | `EventStore`, `EventScheduler`, `EventVoice`, `EventSync` |

## 2. Tablas (014)

### `elder_events`: lo que apunta la familia

| columna | tipo | notas |
|---|---|---|
| id | uuid pk | lo genera la app: un UUID aleatorio atado a su mayor (§3, «Identificador de una cita»), en minúsculas |
| elder_id | text | su fila en `elders`; no cambia nunca |
| title | text | 1 a 40 caracteres (§5) |
| place | text | 0 a 40 caracteres, `''` si no hay (§5) |
| event_date | date | su fecha de pared, **sin zona** |
| event_time | time | `HH:MM` sin segundos, antes de `24:00`; `null` = todo el día. PostgREST lo devuelve como `10:00:00` |
| repeat | text | `none`, `weekly` o `yearly` (un 29 de febrero cae el 28 en los años sin él) |
| remind_day_before | bool | aviso la víspera (por defecto `true`) |
| remind_same_day | bool | aviso el mismo día (por defecto `true`) |
| lead_minutes | smallint | antelación del aviso del día: 15, 30, 60, 120 o 180 |
| sig | text | firma (§3): 44 caracteres Base64 |
| signed_at | bigint | epoch en ms del momento de firmar; nunca baja y como mucho 1 día por delante del reloj de la base |
| active | bool | borrar = `false` con una firma de borrado (§3); **no se puede volver a `true`**; una fila nueva nunca llega con `false` |
| schedule_changed_at | timestamptz | la pone la base al cambiar fecha, hora o repeat |
| created_at, updated_at | timestamptz | los pone la base |

Las horas son **su reloj de pared**, como en un calendario de papel: «el 17 a las 10:00» es a las
10:00 en la zona en la que esté su móvil ese día.

Guardas (valen para cualquiera con la clave):

- `id`, `elder_id` y `created_at` no cambian (mover a otro mayor: `42501`).
- El `id` tiene que estar atado a su `elder_id` (§3, «Identificador de una cita»): si no, `23514`. Así
  ningún id de una cita de un mayor cabe bajo otro, ni siquiera después de que su fila se vaya.
- Una fila nueva con `active = false`: `22023`.
- **Todo cambio firmado** (un campo firmado, `sig` o `signed_at`) necesita un `signed_at`
  **estrictamente mayor** que el de la fila y una `sig` distinta (`22023`: «una versión más vieja» o
  «vuelve a firmarla»). Con la clave anónima, mandar la fila igual que está (un eco) no cambia nada, ni
  siquiera `updated_at`, así que el `PATCH` condicionado de otra app de la familia sigue casando.
- **Borrar** (de activa a borrada) es un cambio firmado más: `signed_at` mayor y la firma de borrado
  (§3). La base copia el contenido de la versión activa en la fila borrada (nadie lo puede cambiar
  después) y deja `schedule_changed_at`, así que los acks se quedan. Una fila borrada **nunca vuelve**
  a activa (con la clave se ignora sin error). Mandar otra vez la misma `sig` y `signed_at` a una fila
  borrada no cambia nada; un borrado firmado de nuevo (otra `sig`, `signed_at` mayor) se acepta, con
  el contenido intacto, y vuelve a empezar sus 30 días. Esa fila se va a los 30 días, o antes si hay
  600 borradas y se crea una nueva (ver el tope); desde entonces alguien con la clave puede volver a
  insertar una copia de una versión firmada con el mismo id. Lo que la para entonces es la memoria del
  móvil (§6.3) y la de las apps de la familia (§4.3: la ven «Versión anterior…» o «Ha vuelto a la
  nube…»).
- `signed_at` no puede ir más de **1 día por delante** del reloj de la base (`22023`, también al crear). Así nadie
  bloquea una cita con un `signed_at` enorme y la app no se desborda al sumar 1. Si es el reloj del
  móvil de la familia el que va adelantado, las apps lo dicen («la hora de este móvil va adelantada»,
  leyendo el `message` de PostgREST): guardar otra vez no lo arregla hasta ponerlo en hora. Las apps
  no guardan el `signed_at` de un guardado que la nube rechazó (§4), así que, con el reloj ya en hora,
  el siguiente guardado firma con la hora buena.
- `event_time` antes de `24:00` (PostgREST aceptaría `24:00:00`).
- Como mucho **300 activas** por mayor: `54000`. Un upsert de una que ya existe pasa aunque esté en el
  tope. Las borradas no bloquean: cuando hay 600 o más borradas, al crear una nueva se quitan las
  borradas más viejas. El total de filas no tiene tope durante esos 30 días; las activas sí.
- Se borran solas: las borradas a los 30 días; las de un solo día cuando su fecha pasó hace 60 días
  **y** su horario no cambió en los últimos 60 días (una cita vieja cambiada a otra fecha no se va de
  golpe).

### `elder_event_acks`: lo que hizo su móvil (solo lo escribe el móvil)

Una fila por cita y día (`event_id`, `occurrence_date`): `day_before_at` (aviso de la víspera),
`same_day_at` (aviso del día), `spoken_at` (la voz terminó la frase), `seen_at` (ella abrió la
tarjeta), `event_version` (el `schedule_changed_at` que vio el móvil) y `phone_zone` (zona del
móvil, p. ej. `Europe/Madrid`).

- `elder_id` lo copia la base de la cita. Las horas nunca van por delante del reloj de la base y,
  una vez escritas, no cambian (gana la primera). Una hora anterior a las 20:00 de la víspera (en la
  zona más adelantada, UTC+14) se tira: ningún aviso de ese día puede salir antes. Es una defensa
  mínima: quien tenga la clave puede escribir acks y refusals falsos dentro de esos márgenes (la base
  no puede comprobar que vienen del móvil), así que la app de la familia los toma como indicio.
- Solo días que de verdad son de la cita, de hace 7 días a dentro de 2. Una fila de un horario
  antiguo, de una cita que no existe o de un día que no toca **se salta sin error** (el lote del
  móvil nunca falla por una fila vieja).
- Al cambiar fecha, hora o repeat, la base borra los acks de esa cita desde ayer; el móvil vuelve a
  mandar los de los avisos que ya dio y siguen valiendo (§6.4).

### `elder_event_refusals`: citas que su móvil no quiso enseñar

Una fila por cita: `sig` (la firma rechazada), `reason` y `refused_at`. **Solo cuenta mientras
`refusal.sig = event.sig`** (y `sig` no está vacía): al guardar la cita otra vez (firma nueva) deja de
contar sin que nadie la borre. Si su móvil acepta después **la misma** versión que rechazó (se vuelve a
vincular y la firma cuadra), la limpia él: manda la misma fila con `sig = ''`, que no coincide con
ninguna firma (§6.4). Además, en cada sincronización lee los refusals de su mayor y limpia cualquiera
cuya `sig` sea la de una cita que acaba de verificar, aunque no tenga nota de él (uno escrito por otro
con la clave, o una nota perdida al reinstalar): no se queda ninguno colgado en la app de la familia más
de una sincronización. La 014 no cambia: con la clave se insertan, leen y cambian refusals, nunca se
borran. Cualquiera con la clave puede todavía escribir uno falso (dura hasta la siguiente sincronización)
o esconder uno de verdad con `sig = ''` (vuelve con el reenvío de cada día, §6.4); cerrarlo del todo pide
una clave o RPC solo del móvil (pendiente del dueño).

| reason | qué pasó | texto en la app de la familia |
|---|---|---|
| `signature` | la firma no cuadra con su código (una versión más vieja es `older` o `deleted`) | «Su móvil no lo aceptó (firma no válida). Vuelve a guardarla.» |
| `unpaired` | su móvil no tiene código de vinculación | (propuesta) «Su móvil no está vinculado. Vincúlalo y vuelve a guardarla.» |
| `invalid` | datos que el móvil no sabe leer (texto, fecha, antelación) | (propuesta) «Su móvil no pudo leerla. Vuelve a guardarla.» |
| `older` | la firma cuadra, pero el móvil ya vio una versión más nueva | «Su móvil ya vio una versión más nueva y no aceptó esta. Si esta es la buena, vuelve a guardarla; si no, bórrala.» |
| `deleted` | la firma cuadra, pero el móvil tiene un borrado verificado de esa cita no más viejo | «Su móvil no la aceptó porque ya la tenía borrada. Bórrala de aquí, o guárdala otra vez si quieres que se la recuerde.» |
| `deletion` | una fila borrada de una cita que el móvil tiene, cuyo borrado no cuadra con su código o no es más nuevo que lo que tiene | «Su móvil no aceptó el borrado» (§4.3) |

## 3. Firma de las citas

Misma construcción que las órdenes (`docs/REMOTE_ORDERS.md` §2): clave HMAC = bytes UTF-8 del código
normalizado (mayúsculas, sin espacios ni guiones, 16 caracteres del alfabeto); `sig` = Base64
estándar con relleno de HMAC-SHA256(clave, texto).

**Texto firmado** (UTF-8, separador `\n`, sin `\n` al final). La primera línea `agenda-v1` impide que
una firma de cita valga como orden:

```
agenda-v1
<elder_id>
<id>
<title>
<place>              ('' si no hay)
<event_date>         YYYY-MM-DD
<event_time>         HH:MM, o línea vacía si es de todo el día (nunca «10:00:00»)
<repeat>             none | weekly | yearly
<remind_day_before>  true | false
<remind_same_day>    true | false
<lead_minutes>       en decimal
<signed_at>          epoch ms en decimal
```

Título y lugar se firman **tal cual se guardan** (ni recortes ni limpiezas): el móvil verifica el
texto crudo que le llega y enseña exactamente eso. El borrado se firma aparte (abajo, «Firma de un
borrado»): sin el código nadie puede crear, cambiar ni borrar una cita que su móvil acepte.

El móvil recuerda, por cita, el `signed_at` más nuevo que vio y si fue un borrado verificado (§6.3),
durante 400 días (como mucho 2000 citas; las que tiene en uso nunca se olvidan). Una copia vieja de una
fila firmada que alguien vuelva a insertar no se acepta (`older`, o `deleted` si la tenía borrada):
hace falta una versión más nueva, que solo puede firmar la familia. Una cita que **desaparece** de la
nube no cuenta como borrada: el móvil se la queda y la vuelve a subir tal cual (§6.4).

**Firma de un borrado.** Mismo HMAC y misma clave, sobre 4 líneas (`\n` entre ellas, sin `\n` al final):

```
agenda-delete-v1
<elder_id>
<id>
<signed_at>          epoch ms en decimal
```

La fila borrada lleva esa `sig` y ese `signed_at`; su contenido es el de la última versión activa, que
ya no cubre ninguna firma: ninguna app decide nada por él (solo se enseña como «En la nube pone: …»).
Una firma de cita nunca vale como borrado ni al revés (primera línea y número de líneas distintos).

| # | elder | id | signed_at | sig |
|---|---|---|---|---|
| D-1 | `demo` | `6f1d2c3b-4a5e-4f60-8a7b-9c0d1e2f3a4b` | `1765986400000` | `oi9jftDnaqK2sbSbdrjg9giQ6qaaqUQry3sQ1Hi8IO4=` |
| D-2 | `demo` | `a1b2c3d4-e5f6-4a7b-8c9d-0e1f2a3b4c5d` | `1765912345679` | `Cy3Q2W8svJylKwPGS7TKGMt16RUYKN6OK4GGwAVzY8M=` |

Negativos en cada implementación: la `sig` del vector 1 no verifica como borrado de (demo, su id,
`1765900000000`), y D-1 no verifica como texto de cita ni bajo otro mayor.

**Identificador de una cita.** Para un id `x` (UUID en minúsculas, 36 caracteres) y un mayor `e`:
`rest` = los 17 últimos caracteres de `x`; `h` = sha256 en hexadecimal de `e + "/" + rest`; el id atado
es `h[0:8]-h[8:12]-h[12:16]` seguido de los 18 últimos caracteres de `x`. Atar dos veces da lo mismo.
Cada cita nueva usa un UUID aleatorio atado a su mayor; la 014 lo exige en cada escritura (§2). Nada
mira la versión del UUID.

| # | elder | id de partida | id atado |
|---|---|---|---|
| ID-1 | `demo` | `6f1d2c3b-4a5e-4f60-8a7b-9c0d1e2f3a4b` | `0cd7ffc5-0190-744d-8a7b-9c0d1e2f3a4b` |
| ID-2 | `casa_prueba` | `eeeeeeee-0000-4000-8000-000000000001` | `c18cbc37-c5da-5f7f-8000-000000000001` |
| ID-3 | `demo2` | `6f1d2c3b-4a5e-4f60-8a7b-9c0d1e2f3a4b` | `b62422c6-b00e-3c2c-8a7b-9c0d1e2f3a4b` |

Vectores de prueba (código `ABCD-EFGH-JKLM-NPQR`, elder `demo`):

| id | title | place | date | time | repeat | víspera | día | lead | signed_at | sig |
|---|---|---|---|---|---|---|---|---|---|---|
| `6f1d2c3b-4a5e-4f60-8a7b-9c0d1e2f3a4b` | `Médico de cabecera` | `Centro de salud` | `2026-12-17` | `10:00` | `none` | true | true | 60 | `1765900000000` | `fiyaEPctYPNNdludFdz5J6Yc18FSaqSYo08e2JqA6CA=` |
| `0b9e8d7c-6a5f-4e3d-9c2b-1a0f9e8d7c6b` | `Cumpleaños de Pilar 🎂` | `` | `1948-02-29` | (vacía) | `yearly` | true | false | 60 | `1765900000000` | `6EO47rpVOwxAbaWEmguOlmcaVj4xmBnfw+zBNY3Vp4k=` |
| `a1b2c3d4-e5f6-4a7b-8c9d-0e1f2a3b4c5d` | `Peluquería` | `Calle Mayor 12, 2.º` | `2026-12-15` | `07:30` | `weekly` | false | true | 180 | `1765912345678` | `XmI8PQnw+ScSfMs4Gj43k5y57qNOW1D/fEGAx1s30Ds=` |

El primero, completo:

```
agenda-v1
demo
6f1d2c3b-4a5e-4f60-8a7b-9c0d1e2f3a4b
Médico de cabecera
Centro de salud
2026-12-17
10:00
none
true
true
60
1765900000000
```

El segundo lleva dos líneas vacías (lugar y hora) y el emoji en UTF-8 (4 bytes). Comprobar:

```
python3 scripts/remote_order.py selftest
python3 scripts/remote_order.py sign-event --code ABCD-EFGH-JKLM-NPQR --elder demo \
    --id 6f1d2c3b-4a5e-4f60-8a7b-9c0d1e2f3a4b --title "Médico de cabecera" --place "Centro de salud" \
    --date 2026-12-17 --time 10:00 --signed-at 1765900000000
```

## 4. Lo que hacen las apps de la familia

- **Sin vincular no hay agenda**: sin código de vinculación guardado, la pestaña «Agenda» no deja
  añadir ni cambiar citas y explica cómo vincular (FAMILIA › «Vincular la app de la familia» en su
  móvil).
- **Crear**: `POST elder_events?on_conflict=id` con todas las columnas de la tabla de §2 menos `active`
  y las que pone la base, y `Prefer: resolution=ignore-duplicates,return=representation`: si la cita ya
  existe (se mandó antes y la respuesta se perdió) la base no la pisa y devuelve `[]`; la app la da por
  guardada y vuelve a leer. `signed_at` = ahora en ms.
- **Cambiar**: se firma la **fila completa ya fusionada** (todos los campos, también los que no
  cambian) con `signed_at = max(ahora, anterior + 1)`, donde «anterior» es el mayor de los `signed_at`
  conocidos de esa cita: la versión de la nube (la abierta y la última leída), el cambio que espera sin
  red (pudo llegar y perderse la respuesta) y la última verificada. El móvil y la base rechazan una
  versión con `signed_at` menor, y el reloj de otro móvil de la familia puede ir adelantado (aunque sea
  más de un día, si el de este va atrasado). **Nunca** cuenta el de un guardado que falló (rechazado,
  p. ej. `22023` con el reloj adelantado, o en conflicto): la app ni lo guarda, para que el siguiente
  guardado no salga también adelantado. La base deja todo `signed_at` a menos de un día de su reloj, así
  que el `+ 1` no se desborda (y se satura por si acaso).
  `PATCH elder_events?id=eq.<id>&updated_at=eq.<updated_at leído>` con
  `Prefer: return=representation` (el `+` de la zona va como `%2B`). **Cero filas = la fila de la nube
  cambió antes**: recargar, enseñar la versión de la nube y dejar que la persona decida; nunca pisarla
  sin mirar. Si la versión que hay es **la misma** que se mandó (misma `sig`: la respuesta anterior se
  perdió), no es un conflicto: está guardada.
- **Borrar**: `PATCH elder_events?id=eq.<id>&updated_at=eq.<leído>` con
  `{"active":false,"sig":"<firma de borrado>","signed_at":t}` (§3), `t` como al cambiar (cuenta también
  un borrado verificado). Solo con el móvil vinculado. **Llegó** solo si vuelve exactamente una fila,
  borrada y con la `sig` mandada: entonces la app recuerda el borrado. Cualquier otra respuesta (cero
  filas, o la fila borrada que firmó otro, que la base devuelve sin tocar) va por el camino del
  conflicto: se recarga y, si la fila borrada lleva la `sig` mandada, llegó; si no, ««…» cambió en la
  nube antes de que llegara tu borrado. Mírala y bórrala otra vez si quieres.». Sin red, el borrado se
  firma al pulsar «Borrar» y se manda tal cual después.
- **Leer**: por cada mayor, una consulta de sus activas sin filtro de fecha
  (`elder_id=eq.<id>&active=is.true&order=event_date.asc,id.asc&limit=301`), una de sus refusals
  (`order=refused_at.desc&limit=1000`) y, solo si esta app está vinculada con su móvil, una de sus
  borradas (`active=is.false&order=updated_at.desc,id.asc&limit=1000`); después los acks. PostgREST
  corta cada respuesta en 1000 filas, así que una consulta por mayor impide que las filas de otro
  escondan las suyas. 301 activas, o 1000 refusals o borradas, es una respuesta incompleta: la app lo
  dice («La nube tiene más citas de las que esta app puede leer») y no decide nada por una ausencia. Si
  la lectura de un mayor falla, se queda con lo que tenía de él.
- **«Para revisar»** (primera sección): una cita de un día de hace más de 7 días, o con una fecha que no
  se puede leer, solo se esconde si esta app la verifica (o no puede comprobarla) y su móvil no la
  rechazó; si no, va aquí, con la fecha que usa («Fecha en la nube: …»). Aquí van también las borradas
  que hay que mirar (§4.3).
- **Sin red**: el cambio se guarda en el móvil de la familia y se manda al volver la red, con la misma
  condición de `updated_at`; si choca, como arriba.
- **Estado de cada cita**: leer `elder_event_acks` (avisos dados, dicha en voz alta, vista) y
  `elder_event_refusals` (solo si `sig` = la de la cita y no está vacía; texto de §2). Así un refusal
  de una versión anterior, o uno que su móvil ya limpió, no se enseña.
- **Al borrar la nube** (reinicio de la app): vaciar también lo guardado de la agenda.
- Antes de mandar, aplicar la regla de texto de §5 y decirlo en la pantalla; la base la vuelve a
  aplicar.
- **Confianza** (§4.3): la app nunca enseña como de la familia, ni firma, una fila cuya firma no
  reconoce, y dice solo lo que puede comprobar: nunca quién cambió o quitó una fila ni qué hará su móvil.

### 4.1 App de la familia en Android (`familia-android/`)

| pieza | qué hace |
|---|---|
| `AgendaRules` (Java puro) | texto firmado y firma (§3), regla de texto (§5), horas de los avisos (§7), etiqueta de estado, respuestas de la nube |
| `AgendaStore` | versión de la nube de cada cita (con su `updated_at` tal cual), cambios pendientes, cambios retenidos, acks y refusals; va en la copia local de `FamilyStore` |
| `AgendaPreview` (Java puro) | la frase del editor bajo «Avisarle»: solo los avisos que aún vienen o cuya tarjeta sigue en pie («en cuanto se conecte», salvo que la versión guardada ya lo tuviera a esa hora y, el de la víspera, con la misma hora de la cita, §6.4); nunca uno ya pasado |
| `AgendaScreen`, `AgendaEditor` | pestaña «Agenda» (la 4.ª de 5) y su editor |
| `tools/agenda_rules_selftest.sh` | los vectores de §3, las muestras de §5, los casos de hora del móvil y la frase del editor |

- **Envío**: cada cambio se firma al guardarlo y sale en el siguiente `refresh()` de `FamilyStore`,
  antes de leer nada. Nueva: `POST ?on_conflict=id` con `resolution=ignore-duplicates,return=representation`;
  si vuelve `[]` (el id ya estaba), se decide después de leer: si la versión de la nube tiene su misma
  `sig`, está guardada; si tiene otra, el cambio se queda retenido como un conflicto; si la cita ya no
  existe, se avisa y se olvida. Cambio: `PATCH` solo
  de los campos cambiados más `sig` y `signed_at`, con `updated_at=eq.<versión sobre la que se hizo>`.
  Borrar: el `PATCH` firmado de §4. La fila que devuelve la nube pasa a ser la nueva base.
- **Sin red** (o 401, 408, 429, 5xx): el cambio se queda pendiente, se guarda en el móvil y se avisa
  una sola vez. La fila dice «Pendiente de subir».
- **Cero filas**: la fila de la nube cambió antes. El cambio no se manda: se queda retenido en la fila
  («Cambió en la nube antes que tu cambio. Toca para revisarlo.»), con la versión sobre la que se hizo.
  Al tocarla se abre con tu cambio y enseña «En la nube ahora: …»; al guardar, **solo tus campos
  cambiados** se ponen sobre la versión nueva (lo demás se queda como está en la nube), y si tu cambio
  y la nube cambian el mismo campo lo dice. Solo se olvida cuando la lectura de las borradas de esa
  recarga la encontró borrada («… ya no está activa en la nube. Tu cambio no se guardó: mírala en la
  lista.») o, con todas las lecturas de ese mayor completas, no hay ninguna fila suya («… ya no está en
  la nube. Tu cambio no se guardó.»). Si la versión de la nube es la que mandaste (misma `sig`), no
  hay conflicto.
- **Rechazada por la nube** (código `22…`, `23…`, `42501`, `54000`, o HTTP 400/403/409/422): sale de
  pendientes, se avisa con el motivo (`54000`: «su agenda está llena (300 cosas)») y se queda retenida
  para corregirla, **sin su `signed_at`** (tampoco el de un conflicto: solo su `sig`, para reconocerla
  si llegó). Nunca se reintenta sola.
- **Sin la 014** (404 `PGRST205`): tarjeta «La agenda necesita la migración 014 en la nube…»; lo
  pendiente se queda para cuando esté.
- **Etiqueta de cada fila**, la primera que toque: pendiente; retenida; firmada con un código
  anterior; refusal del móvil con la misma `sig` («Su móvil no lo aceptó. Vuelve a guardarla; si sigue
  sin aceptarlo, vuelve a vincular…» si esta app la verifica; si no, «Su móvil no lo aceptó (firma no válida). Vuelve a guardarla.», también cuando la
  fila se cambió fuera de la app); cambiada fuera de la app (aún sin refusal); visto; avisado (con voz o en silencio); avisado la víspera (solo hasta que
  toca el aviso del día: después, si ese no llegó, se dice); «Le avisará…»; «Esperando a su móvil…» si
  no se conecta desde antes del aviso; «No le llegó» 2 h después (16 h si aún no se sabe la zona de su
  móvil: puede ir hasta 14 h por detrás); «Sin aviso». Las horas se calculan en la zona del móvil
  (`phone_zone` del último ack), y la antelación se cuenta en el reloj real desde la hora de la cita
  (como el móvil, §7). Un aviso cuya tarjeta ya había acabado antes de `schedule_changed_at` no cuenta
  (el móvil no lo da nunca); si la tarjeta seguía en pie, cuenta desde `schedule_changed_at` (el móvil
  lo da al ponerse al día).
- **«Vuelve a guardarla»**: guardar sin cambiar nada vuelve a firmar y manda solo `sig` y `signed_at`
  si su móvil rechazó esa firma o si la firma ya no cuadra con el código guardado; si no, no manda nada.
- Cambiar de nube o volver a los datos de ejemplo vacía la agenda guardada. Desconectar y volver a
  conectar **la misma** nube la conserva, con lo pendiente.
- Los campos del editor dicen a TalkBack su valor («Día, jueves 17 de diciembre»), y las etiquetas de
  las pestañas se cortan con «…» si no caben.

### 4.2 App de la familia en iPhone (`ios/`)

| pieza | qué hace |
|---|---|
| `AgendaRules.swift` | texto firmado y firma (§3), regla de texto (§5), horas de los avisos (§7) |
| `AgendaModels.swift` | filas de la 014, confianza (§4.3), cambios sin red, etiqueta de estado de cada cita |
| `Agenda.swift` | leer (con cada actualización), mandar lo que esperaba sin red, guardar y borrar |
| `AgendaTab.swift`, `AgendaEditor.swift` | pestaña «Agenda» (la 4.ª de 5, entre «Medicinas» y «Su móvil») y su editor |
| `Tests/AgendaRulesTests.swift`, `Tests/AgendaStoreTests.swift` | los vectores de §3, las muestras de §5, los casos de hora del móvil y los envíos contra una nube simulada |

- **Firma**: con el código de vinculación guardado en el llavero del iPhone para ese mayor (el mismo
  de las órdenes a distancia), leído en el momento de firmar. Sin código, la pestaña enseña la
  sección «Vincular con su móvil» y no deja añadir, cambiar ni borrar.
- **Guardar**: nueva, `POST ?on_conflict=id` con `resolution=ignore-duplicates,return=representation`
  (`[]` = el id ya estaba: se vuelve a leer; con la misma `sig` está guardada, con la `sig` de una versión
  anterior de este mismo cambio que esperaba sin red se manda encima con `PATCH`, y con otra es un
  conflicto, como abajo); conocida, `PATCH` de los campos cambiados
  (comparando el texto carácter a carácter, sin normalizar) más `sig` y `signed_at`, con
  `updated_at=eq.<el de la versión que se abrió>`; todas las columnas firmadas si la fila de la nube no
  es de la familia (§4.3). Cada «Guardar» firma otra vez, aunque no cambie nada: así se quita un
  refusal. La fila que devuelve la nube pasa a ser la nueva base. Borrar: el `PATCH` firmado de §4.
- **Sin red** (o 401, 404, 408, 429, 5xx): el cambio firmado se guarda en el iPhone (con la versión
  sobre la que se hizo), la fila dice «Pendiente de subir» y se manda al principio de la siguiente
  actualización con la misma condición de `updated_at`. Un segundo cambio de la misma cita sustituye
  al primero; borrar una cita que nunca llegó a la nube solo la quita de la cola. Si la nube lo
  rechaza (400, 403, 409, 422), se queda en su fila con el motivo, sin su `signed_at`, y no se
  reintenta solo: se corrige y se guarda otra vez, o se borra. Cambiar de nube o volver a los datos de ejemplo
  vacía la cola sin mandarla.
- **Diferencia con Android**, **cero filas**: no se guarda el cambio escrito para fusionarlo. Se recarga
  la agenda, la fila enseña «Cambió en la nube antes que tu cambio. Toca para revisarlo.» y, al
  abrirla, sale la versión de la nube para cambiarla otra vez si hace falta. Si la versión de la nube es la misma que se mandó
  (misma `sig`), está guardada.
- **Etiqueta**, la primera que toque: pendiente de subir; firmada con un código anterior; refusal del
  móvil con la misma `sig` («Su móvil no lo aceptó. Vuelve a guardarla; si sigue sin aceptarlo,
  vuelve a vincular…» si este iPhone la verifica; si no, su texto,
  también cuando la fila se cambió fuera de la app); cambiada fuera de la app (aún sin refusal); visto; avisado (con voz o en silencio); avisado la víspera (hasta que
  toca el del día); «Le avisará…»; «Esperando a su móvil…»; «No le llegó» 2 h después (16 h sin zona
  conocida); «Aviso de las …: esperando a su móvil»; «Sin aviso». Horas en la zona del móvil
  (`phone_zone` del último ack); la antelación en el reloj real. Cuenta desde `schedule_changed_at` el
  aviso que se guardó con su tarjeta todavía en pie, y no cuentan los que ya se habían quitado (§7).
  Fechas a más de una semana con el mes («el mié 16 dic»), y con el año si no es este.
- La pestaña vuelve a calcular las etiquetas cada minuto y al volver a la app.
- Las versiones verificadas y la cola se guardan en el iPhone (`UserDefaults`); lo demás leído de la
  agenda vive solo en memoria. Cambiar de nube o volver a los datos de ejemplo lo vacía todo.
- Pruebas: `cd ios && xcodegen generate && xcodebuild test -project AbueloOSFamilia.xcodeproj
  -scheme AbueloOSFamilia -destination 'platform=iOS Simulator,name=iPhone 17'`.

### 4.3 Confianza: filas que la familia no firmó

Quien tenga la clave anónima puede escribir cualquier cosa en `elder_events` con una firma inventada.
Su móvil no la enseña (§6.3), pero la app de la familia tampoco debe tratarla como suya ni firmarla
sin querer. Cada app recuerda, por cita, la **última versión que verificó** con el código de
vinculación (guardada con lo demás de la agenda) y clasifica la fila de la nube:

| caso | condición | etiqueta |
|---|---|---|
| sin saber | esta app no está vinculada | (la normal: no se puede comprobar) |
| ha vuelto | verifica, pero esta app verificó un borrado suyo más nuevo | «Ha vuelto a la nube después de que esta app la viera borrada. Bórrala otra vez.» |
| anterior | verifica, pero esta app verificó una versión suya más nueva | «Versión anterior a la última que conoce esta app» |
| bien | verifica con el código de ahora | (la normal) |
| código anterior | no verifica, pero es **byte a byte** la última verificada (se firmó antes de volver a vincular) | «Firmada con un código anterior. Vuelve a guardarla.» |
| firma desconocida | ninguna de las anteriores | «Con una firma que esta app no reconoce»; cuando su móvil la rechaza (refusal con esa `sig`), el texto de su refusal (§2) |

Una fila que verifica nunca sale con «firma desconocida» y se abre tal cual (también «ha vuelto», en
las dos apps). Un refusal `signature` de una fila que esta app verifica («bien», «anterior» o «ha
vuelto») dice «Su móvil no lo aceptó. Vuelve a guardarla; si sigue sin
aceptarlo, vuelve a vincular esta app con su móvil.».

Las **borradas** (solo con esta app vinculada) se clasifican así; ninguna se puede cambiar, y su hoja
dice lo que se sabe y ofrece solo «Borrar de su agenda» (firma el borrado otra vez):

| caso | condición | en «Para revisar» |
|---|---|---|
| borrado más antiguo | el borrado verifica, pero esta app verificó una versión más nueva | «Quitada con un borrado más antiguo que la última versión que conoce esta app» |
| borrada | el borrado verifica y su móvil no lo rechazó | no sale |
| borrado rechazado | el borrado verifica y su móvil lo rechazó (`deletion` con esa `sig`) | «Su móvil no aceptó el borrado» |
| sin confirmar | el borrado no verifica, y esta app recuerda la cita (una versión o un borrado verificados aquí) o su móvil lo rechazó | «Quitada sin una firma que esta app reconozca» |
| — | cualquier otra | no sale |

La hoja de «sin confirmar» dice «Su móvil no aceptó que se quitara: la tiene todavía y se la seguirá
recordando hasta que se borre desde una app de la familia vinculada con su móvil.» solo si hay un
refusal `deletion` de su móvil con esa `sig`; si no, «Si su móvil la tenía, se la seguirá recordando
hasta que…». Las dos terminan en «Bórrala desde aquí.». En «Para revisar» la primera línea es solo el
título; la de debajo dice qué fecha es y de quién es la palabra («Fecha en la nube: …», «La última
versión que conoce esta app: …», «En la nube pone: …»). Un borrado que la nube rechaza dice «No se pudo
borrar «…»: … Vuelve a borrarla.» (nunca «guardarla»).

- Al abrir una fila **cambiada**, el editor parte de la última versión verificada aquí y lo explica
  («Esta app no reconoce la firma de lo que hay en la nube: pudo escribirlo alguien sin la app de la
  familia, o un familiar con un código de vinculación que esta app no tiene. Aquí tienes la última
  versión que conoce esta app…»). La memoria de versiones es **de cada app** (se pierde al reinstalar y
  no se comparte con los demás familiares), así que la app nunca dice quién la escribió ni si su móvil
  la usa: otro familiar que volvió a vincular pudo firmarla con un código más nuevo y su móvil usarla.
  La lista de frases prohibidas está en `familia-android/tools/agenda_forbidden_phrases.txt` y la prueba
  de la app de Android la busca en las fuentes de la agenda de las dos apps. Si
  esta app no tiene ninguna versión, el formulario sale vacío con el mismo id (nunca con lo de la nube)
  y dice «Esta app no tiene ninguna versión de la familia. Por eso no puede comprobar quién la escribió…
  Antes de borrarla, pregunta a los demás familiares o vuelve a vincular esta app con su móvil.», y
  debajo, solo para leer, lo que hay en la nube («En la nube pone: «Visita del técnico», Vie 18 dic ·
  10:00.», el título cortado a 40). «Borrar de la agenda» pregunta con el título del formulario o, si
  está vacío, con el de la nube («¿Borrar «Visita del técnico» de su agenda?»; «¿Borrar esta cita de su
  agenda?» si no hay ninguno). Si su móvil rechazó por la firma otra cita de ese mayor que esta app sí
  verifica (pista de que el código de esta app es el viejo), el aviso es «Puede que esta app tenga un
  código antiguo… Vuelve a vincular esta app con su móvil antes de cambiar o borrar esta cita». Al
  guardar se mandan **todas** las columnas firmadas, para que no quede nada de lo que escribió otro.
- Un refusal `signature` de una fila que esta app verifica quiere decir, casi siempre, que su móvil
  tiene otro código (una versión más vieja sale como `older` o `deleted`): se arregla vinculando otra
  vez.
- Cada app recuerda, por cita, **un solo registro**: la última versión activa verificada o el último
  borrado verificado, el más nuevo de los dos (un borrado sustituye a una versión solo con un
  `signed_at` mayor, y al revés). Se queda **también cuando sale de la descarga**: una de un día hasta
  60 días después de su fecha, como mucho 2000 (primero las que se repiten y las de fecha más
  reciente). Un borrado lleva la fecha y el repeat de la última versión activa verificada aquí (si no
  hay, la de hoy), nunca los de la fila borrada. Así una versión más vieja puesta otra vez en la nube
  sale «anterior» o «ha vuelto», no como de la familia.

## 5. Regla de texto

Una segunda capa bajo la firma. La aplican la base (`agenda_text_ok`, `agenda_has_phone`), el móvil
(`EventText`) y deben aplicarla las apps antes de mandar:

- título de 1 a 40 caracteres (sin contar espacios de los extremos para el mínimo), lugar de 0 a 40;
- sin caracteres de control, invisibles ni dígitos que no sean 0-9 (de ancho completo, en círculo,
  volados…);
- sin enlaces: un esquema (`x://`), `www.` (también `www .x`), un dominio con ruta (`t.me/x`), un final
  conocido (`.es`, `.eu`, `.gd`, `.support`, `.help`…). Cuentan como punto también `。`, `．` y `｡`, y
  como espacio el normal, U+00A0 y U+202F:
  - pegado al punto (`bbva.es`) o con espacios antes del punto (`caixabank .es`) no pasa nunca;
  - con espacios después del punto, no pasa si es uno de los finales fuertes (`com`, `es`, `net`…:
    `bbva. es`) o si detrás no viene una palabra (fin del texto, `/`, una cifra…); así `Dra. Martín`,
    `Médico. Es a las 10` y `Sr. De la Fuente` pasan;
- sin números con forma de teléfono: 9 o más cifras unidas por cualquier cosa que no sea una letra o
  una cifra (espacios, puntos, comas, guiones, rayas, paréntesis, barras, `·`, `_`…), en el título y el
  lugar **juntos** (un número partido entre los dos también cuenta). Antes se quitan las **fechas**
  (`17/12`, `17.12.2026`, `2026-12-17`) y luego las **horas** (`10:30`, `9.30`, `10h30`); una fecha u
  hora que tenga cifras a 1-3 caracteres por delante, o 3 cifras seguidas a 1-3 caracteres por detrás,
  no se quita. Cada carácter cuenta como uno (también un emoji), igual en las cuatro implementaciones.

El móvil **no limpia**: si una cita no pasa la regla la rechaza (`invalid`) y no la enseña.

Muestras compartidas (las mismas en `elder_events_check.sql` T21 y `EventRulesSelfTest`):

| pasa | no pasa |
|---|---|
| `Médico de cabecera`, `Dra. Martín`, `Dra.Martín`, `Cumple 80 años`, `Misa 12:00` | `timo.com/x`, `Mira www.timo`, `HTTPS://x`, `correos.es`, `Fiesta.Es el día` |
| `Cita 2026-12-17`, `Cita 17/12`, `Ñandú & Cía.`, `Revisión ojos (planta 2)` | `Escriba a t.me/ayudabanco`, `Verifique en caixa-seguridad.eu`, `is.gd/abc123`, `caixabank. com` |
| `Cita 2026-12-17 10:00`, `ITV 17.12.2026 10.30`, `Análisis 9.30 h, sala 612` | `Banco 900 123 456`, `Llama 612345678`, `Llame al 612 - 345 - 678`, `612/345/678` |
| `Calle Mayor 12, 28001`, `Cumpleaños 🎂`, `Rehabilitación 9.30 10.30 12.00` | `612.12.11.78`, `Llame 12:30 612 34 56 78`, dígitos de ancho completo, U+202E, tabulador, U+0085, `①` |
| `Médico. Es a las 10`, `Sr. De la Fuente`, `Comida. Me recoge Paco`, `Revisión 12 345 678` | `bbva. es`, `caixabank .es`, `caixa-ayuda.support`, `santander.help`, `bbva。com`, `bbva．es`, `www .bbva` |
| `Calle Alcalá 125, 3.º 2.ª, 28009`, `Tarta 🎂 de 7 velas, 17/12/2026` | teléfonos con U+00A0, comas, paréntesis, raya, `·` o `_`; `Llame 612 345  10:30  678`; `Llame 612,12.11.78` |

## 6. Su móvil

### 6.1 Cuándo mira

`EventScheduler.rescheduleAll` es barato y se llama al arrancar, al actualizar la app, al cambiar la
hora o la zona (`TIME_SET`, `TIMEZONE_CHANGED`, en el manifiesto y registrados en marcha), al
encender la pantalla, cuando suena su alarma y en cada sincronización **antes de la red** (un aviso
depende del reloj, no de la conexión). Programa **una** alarma exacta (`setAlarmClock`; si el sistema
no la deja, `setExactAndAllowWhileIdle`) para el próximo aviso o la próxima voz.

### 6.2 Qué baja

En cada sincronización, después de lo demás:

```
GET elder_events?select=id,title,place,event_date,event_time,repeat,remind_day_before,remind_same_day,
    lead_minutes,schedule_changed_at,sig,signed_at
    &elder_id=eq.<id>&active=is.true&order=event_date.asc,id.asc&limit=301
```

Sin filtro de fecha, para que la consulta no dependa de que la fecha del móvil esté bien. El móvil
decide qué usa por **la versión que tiene**, nunca por lo que dice la fila de la nube de sí misma:
usa las que se repiten y las de un día desde ayer; las de antes solo las recuerda. La 014 deja como
mucho 300 activas, así que la descarga no crece sin límite. Si llegaran 301 filas, ninguna ausencia
cuenta.

Después, por id (como mucho 2 consultas de 50 ids por sincronización; primero las que faltan en esta
descarga, luego las que hace más que no mira):

```
GET elder_events?select=<las de arriba>,active&elder_id=eq.<id>&id=in.(<ids>)
```

para las citas que tiene en uso y que no vinieron en la descarga completa. Si la fila está borrada y
su borrado verifica con su código y es más nuevo que lo que tiene, la quita (y sus tarjetas); si no,
se la queda y manda un refusal `deletion`. Si la fila **ya no está** (2xx sin fila), no es un
borrado: se la queda y la vuelve a subir (§6.4). Si la consulta falla, no cambia nada.

Una nube sin la 014 (404 `PGRST205`): no vuelve a mirar en 1 h. Cualquier otro error: se queda con lo
que tenía.

### 6.3 Qué acepta

Cada fila se comprueba entera: forma (UUID, fecha, hora sin segundos, repeat, antelación, firma de
44 caracteres), regla de texto (§5), firma con **su** código de ahora y el suelo de esa cita: el mayor
`signed_at` entre lo que tiene y lo que recuerda (400 días). Tras un borrado verificado hace falta un
`signed_at` **mayor** que el del borrado (si no, `deleted`); si no, no menor que el suelo (si no,
`older`). Si no pasa: refusal (§2, una vez por cita y firma, otra vez cada día mientras siga rechazada,
y en seguida si la nube perdió la fila) y, si tenía una versión que sigue en uso y verificando, se
queda con esa, diga lo que diga la fila rechazada de su fecha. Cuando una cita que rechazó pasa
después (una versión nueva, o la misma con el código bueno), limpia su refusal (§2, §6.4). Las aceptadas se vuelven a
comprobar en cada `rescheduleAll`: si se genera un código nuevo, las firmadas con el viejo dejan de
avisar y sus tarjetas se quitan. Si cambia el mayor del móvil, se borra todo lo de la agenda.

### 6.4 Lo que sube

- **Volver a subir**: una cita que tiene en uso y que desapareció de la nube se vuelve a subir tal cual
  la tiene firmada (`POST elder_events?on_conflict=id`, `Prefer: resolution=ignore-duplicates,return=minimal`,
  sin `active` ni las horas de la base): una fila por envío, como mucho 5 por sincronización, cada cita
  como mucho cada 10 min (también tras un fallo); un `42501` (el mayor ya no está en la nube) para todas
  1 h. Antes de quitar a un mayor de la nube, desvincular su móvil.
- **Acks**: cada fila con todas las claves (nulls explícitos) y `phone_zone`, en un upsert
  (`on_conflict=event_id,occurrence_date`, `Prefer: resolution=merge-duplicates,return=minimal`).
- **Refusals**: igual, `on_conflict=event_id`. Cuando el móvil acepta una cita que había rechazado
  (mandado o no), manda la misma fila con `sig = ''` y el mismo `reason`: la limpia para la familia.
  Tras cada descarga con el móvil vinculado lee `elder_event_refusals?select=event_id,sig,reason&elder_id=eq.<id>`
  y pone en cola esa misma limpieza para cada fila con la `sig` de una cita verificada en esa descarga
  (`EventRefusals.staleInCloud`; también las `sig` de los borrados verificados y recordados; una
  limpieza que ya espera no se repite, y una fila ya limpia nunca coincide). Tras una descarga completa
  limpia también la fila de cada cita que ni tiene ni ha rechazado en esa sincronización (un código de
  vinculación nuevo se la quitó, su fecha salió de la ventana, la fila basura que rechazaba se quitó), y
  olvida su nota si la nube no tiene fila (`EventHold.noLongerRefused`, `EventHold.notesNoLongerTrue`):
  un refusal dice que el móvil la tiene todavía, y eso ya no es verdad. Si una nota suya que no es
  una limpieza falta en la nube o tiene otra `sig`, la vuelve a poner en cola en seguida. Si guarda más
  de 900 notas, se olvida primero la más vieja ya mandada, nunca una que espera. Una
  limpieza que la nube tomó se olvida; si mientras tanto la vuelve a rechazar, ese refusal sale igual
  (`EventRefusals`: lo que se marca como mandado es exactamente la fila que se mandó).
- Si el lote falla con 400/409/422 se manda fila a fila. Una fila sale de la cola solo con 2xx, o con
  400/409/422 cuando otra fila del mismo envío pasó (el fallo es de esa fila). 401, 403, 404, 408,
  429, 5xx y sin red: todo se queda para la próxima. Tabla que no existe: 1 h sin intentarlo. Se
  guardan como mucho 200 acks; los de días de hace más de 7 se tiran (la base los saltaría).
- Si la nube trae un `schedule_changed_at` nuevo, los acks de avisos que el móvil ya dio y siguen
  valiendo para el nuevo horario (por ejemplo, solo cambió repeat) se vuelven a mandar con la nueva
  versión; los demás se olvidan. Un aviso sigue valiendo si el nuevo horario tiene ese mismo aviso
  (mismo día, tipo y hora de reloj; el de la víspera, además, la misma hora de la cita, porque es la
  que le dijo): una hora nueva quita el aviso del día ya dado y también el de la víspera ya dado.
  `spoken_at` y `seen_at` se olvidan si no queda ningún aviso o si son de después del primer aviso
  olvidado (eran de ese), así la familia no lee «Visto» de una tarjeta que ella aún no ha abierto.
- **Víspera después de un cambio**: si la familia cambia la fecha o la hora después de
  que el móvil diera el aviso de la víspera, ese aviso ya no vale (se olvidan su `day_before_at` y el
  «dicho» y «visto» de después, con la regla de arriba) y el móvil da un aviso de la víspera nuevo,
  con la hora nueva, si su tarjeta aún estaría en pantalla (antes de las 22:00 o del aviso del día).
  Si no, lo cubre el aviso del día. Ejemplo: avisado a las 20:00 de una cita a las 10:00; a las 20:30
  pasa a las 12:00 → aviso de la víspera nuevo «mañana a las 12:00»; a las 22:30 → ninguno, el del día
  sale a las 11:00. Cambiar solo repeat o la antelación no lo repite. Un aviso de la víspera olvidado
  deja también de contar como dado, así que si a las 20:45 vuelve a las 10:00 se avisa otra vez «a las
  10:00» (lo último que oyó fue «a las 12:00»). Lo mismo si cambia la fecha y vuelve: del 17 al 18 a las
  20:30 y otra vez al 17 a las 20:45, se avisa del 17 otra vez.
- Una cita que vuelve a la lista del móvil (un código de vinculación nuevo, o una fecha que vuelve de
  antes de ayer) pasa por la misma regla: sus acks de un horario anterior no se mandan tal cual.
- El móvil aplica cada descarga de una vez (acks, citas nuevas, avisos olvidados) sin que el programa
  de avisos la vea a medias, así que nunca repite la hora vieja entre medias.

## 7. Cuándo avisa

Dos avisos por día de la cita, cada uno con su tarjeta (la del día sustituye a la de la víspera):

| aviso | sale | la tarjeta dura hasta |
|---|---|---|
| víspera | 20:00 del día antes | 22:00 de ese día (o antes, si el aviso del día sale antes) |
| día, con hora | `lead_minutes` antes de la hora, contados en el reloj real (la noche del cambio de hora, 1 h antes de las 03:30 son las 01:30) | una hora después de la hora de la cita |
| día, todo el día | 10:00 | 13:00 |

- Una vez abierta, la tarjeta dura como mucho **30 min** más. Así el marco de fotos del cargador
  nunca queda bloqueado todo el día.
- **Noche (22:00 a 07:00)**:
  - Si el aviso del día de una cita **diurna** cae de noche (cita a las 08:00 con 3 h), sale a las
    07:00, o 5 min antes de la cita si eso es antes de las 07:00.
  - Una cita **nocturna** (un taxi a las 05:00) avisa de noche, pero como mucho 1 h antes si el aviso
    cayera de noche.
- **Apagado o sin cobertura**: al volver, da los avisos cuya tarjeta todavía estaría en pantalla. Si
  la víspera y el del día tocan a la vez, solo el del día.
- **Avisos que no se dan nunca** (documentado, no es un fallo):
  - el de la víspera si la cita se apunta, o el móvil se enciende, después de las 22:00 de la víspera;
  - el del día si se apunta o se enciende cuando ya pasó el fin de su tarjeta.
- Dos citas idénticas (dos familiares apuntaron la misma visita) son **una** tarjeta, y los acks van
  a las dos.
- Cambiar hora o título de una cita con su tarjeta en pantalla actualiza la tarjeta, en silencio y en
  cuanto llega el cambio (aunque el aviso nuevo, con su voz, salga unos minutos después): mejor la hora
  buena que la vieja. Borrarla, o quitar ese día, la quita.
- Cambiar la zona del móvil no repite avisos: un aviso dado se reconoce por su hora de pared (y el
  de la víspera también por la hora de la cita: si esta cambia, se repite mientras su tarjeta valga, §6.4).
- Si un cambio de horario quita los dos avisos dados de un día, también se olvidan su «visto» y su
  «dicho»: el aviso nuevo se da y se dice entero.

## 8. Noche y voz

- **Sin voz de 22:00 a 07:00**, salvo que el aviso mismo sea de noche (§7). Una voz pendiente de un
  aviso diurno se dice a las **07:00, encendiendo la pantalla**. Esto deja de lado, **solo para la
  agenda**, la regla de la voz de la batería (que solo habla con la pantalla ya encendida).
  - En la práctica pasa poco, porque las tarjetas de la víspera acaban a las 22:00 y los avisos del día
    se mueven a las 07:00.
  - Sí pasa si el reloj o la zona del móvil cambian.
- **Flujo de alarma** (`VoiceSpeaker.speakThenOnAlarm`): se oye aunque la familia haya bajado
  «Radio y voz». Las demás voces siguen ese nivel (`docs/REMOTE_ORDERS.md`).
- **Ocupada**: no habla mientras ocurre cualquiera de estas cosas. Lo vuelve a mirar cada 2 min, y
  esas esperas no cuentan.
  - una llamada, su cuenta atrás y su tarjeta final;
  - otra voz, o una voz esperando a que acabe una llamada;
  - un recordatorio de medicina en pantalla;
  - la pantalla AVISO;
  - el micrófono abierto (PREGUNTAR, o cualquier pantalla que grabe su voz).
- **Silencio** (iglesia, médico, la hora de silencio: el timbre no está en normal): enciende la
  pantalla sin sonido, vibra una vez y vuelve a mirar cada 10 min (permiso `TURN_SCREEN_ON`).
- Si no, enciende la pantalla y suena el aviso suave. Después dice **una sola frase para todos los
  avisos que tocan** («Tienes dos avisos. Aviso para hoy, a las diez de la mañana: Médico de cabecera.
  Lugar: Centro de salud. Falta una hora. … Toca la tarjeta amarilla.»), como mucho 3 avisos. Solo
  esos 3 cuentan como dichos; el resto queda en las tarjetas y se dice en otra frase 3 min después.
  Fechas y grupos de cifras del título o el lugar se leen como fechas («17 de diciembre de 2026») o con
  pausas, nunca como un número de teléfono. Con menos de 10 min dice los minutos exactos.
- Una frase cortada (o una voz que no llega a empezar) se intenta otra vez a los 3 min, como mucho 4
  veces; cada intento se guarda sobre la tarjeta tal como se leyó, así que un cambio de la familia en
  medio gana y el tope se cumple. Un aviso del día con hora que
  ella no ha abierto se repite **una vez** 10 min después, si la cita no ha empezado. Nunca se habla
  después de que acabe la tarjeta, ni después de abrirla.

## 9. Privacidad

Los títulos y lugares de las citas se leen con la clave anónima, igual que los recordatorios de
medicinas. Una especialidad médica en el título la puede leer quien tenga la app de la familia o la
clave. La firma impide crear, cambiar o borrar citas, no leerlas. Una fila borrada guarda su último
título y lugar 30 días, y más si alguien vuelve a firmar su borrado. Si un título es delicado, que la familia
escriba algo neutro («Cita de las 10»).

Con la misma clave también se leen los acks: **a qué hora abrió ella cada tarjeta** (`seen_at`), cuándo
se le dijo y **la zona de su móvil** (`phone_zone`, p. ej. `Atlantic/Canary`). Borrar una cita se firma
como guardarla (§3); quien tenga la clave puede hacer desaparecer una fila (no borrarla para su móvil:
la vuelve a subir), y la fila borrada se queda 30 días en la base.

## 10. Lo que ve y oye ella

- **Tarjeta** bajo el reloj (la misma ranura que llamadas perdidas y mensajes, sin cuadrado nuevo en el
  inicio): icono de calendario, «MAÑANA 10:00» / «HOY 10:00» / «ESTA NOCHE 00:30» (solo antes de las
  05:31, como dice la voz) / «HOY», y el título.
  Al tocarla, la pantalla AVISO enseña cuándo, qué (hasta 3 líneas) y dónde, sin botón de llamar, y la
  lee en voz alta.
- **Tocar el reloj**: hora y fecha, y luego «Hoy tienes: … Mañana: …» (como mucho 3 por día; nada si
  no hay).
- **PREGUNTAR**:
  - «¿qué tengo mañana?», «¿qué tengo pasado mañana?», «¿qué tengo el jueves?», «¿tengo médico
    mañana?», «¿a qué hora tengo el médico?», «¿cuándo es el dentista?», «¿tengo alguna cita?», «¿qué
    tengo apuntado?», «esta semana», «calendario», «cumpleaños» → la agenda de ese día (o de los
    próximos). «Mi cumpleaños» sin «cuándo» ni «cuántos» no es la agenda.
  - Nunca la agenda si habla de la batería («¿cuándo tengo que cargar el móvil?»), de una fiesta o
    festivo («¿cuándo es la fiesta?», que es la fecha), de dolor («doctor, tengo mucho dolor») o de
    estar mal, con fiebre, miedo o sola («tengo fiebre esta noche, ¿qué hago?», «¿qué tengo esta noche?
    Estoy sola y tengo miedo»): PREGUNTAR responde «Eso no lo sé hacer…». «Solo» suelto sí
    vale («¿solo tengo el médico mañana?»).
  - «agenda» sola no, porque su libreta de teléfonos también se llama así.
  - **Partes del día**: «¿qué tengo esta mañana?», «¿… esta tarde?», «¿… esta noche?», «¿… hoy por la
    tarde?», «¿… mañana por la mañana / tarde / noche?», «¿… el jueves por la noche?» → solo las citas de
    esa parte de ese día. Límites (hora de la cita, en su reloj de pared): **mañana** de 00:00 a 13:59,
    **tarde** de 14:00 a 20:59, **noche** de 21:00 a 23:59 y además la madrugada del día siguiente (antes
    de las **05:31**, el mismo límite que el «esta noche» de la tarjeta: desde las 05:31 la voz dice la hora
    «de la mañana»; así «esta noche» incluye la Misa del Gallo de las 00:30, que también sale en «mañana
    por la mañana»; mejor dicha dos veces que perdida). Preguntado de madrugada (antes de las 05:31),
    «esta noche» también tiene lo que queda de hoy hasta las 05:31 (a las 00:30, el taxi de la 01:00).
    Las de **todo el día** salen siempre, dichas «todo el día, …». Si no hay ninguna: «Mañana por la
    tarde no tienes nada apuntado.».
  - La parte solo cuenta dicha así: «esta / por la / a la / en la» + «mañana / tarde / noche».
    «Llegar tarde», «se me hace tarde», «es tarde», «toda la noche», una hora («me acuesto a las diez de
    la noche»), «buenas tardes» y «buenas noches» no son partes del día. Ante la duda, el día entero (mejor de más que «no tienes nada» con el médico
    apuntado): dos partes a la vez («esta mañana y esta tarde»), u hoy y otro día a la vez («esta noche y
    mañana», «hoy por la tarde y mañana» → todo mañana).
  - «¿Qué tengo hoy?» sin parte del día sigue siendo el resumen del día, que añade las citas de hoy.
  - «¿tengo algún aviso?» responde las llamadas y mensajes y añade las citas de hoy.

## 11. Pruebas

Desde la carpeta de la app del móvil (`tools/` está dentro de ella):

```
bash tools/event_rules_selftest.sh                    # firmas (también de borrado), regla de texto, horas, noche, voz, frases, EventHold
bash tools/event_hold_replay_selftest.sh              # el modelo contra el EventHold real (P1-P6) y 8 mutantes
bash tools/agenda_voice_selftest.sh                   # la voz guardada intento a intento, avisos juntos, silencio
bash tools/ask_selftest.sh                            # PREGUNTAR: preguntas de la agenda y partes del día
```

Desde la raíz:

```
bash familia-android/tools/agenda_rules_selftest.sh   # lo mismo en la app de la familia, confianza, borradas, frases prohibidas
python3 scripts/remote_order.py selftest              # vectores de §3
psql "$DB" -v ON_ERROR_STOP=1 -f backend/supabase/migrations/014_elder_events.sql   # dos veces
psql "$DB" -v ON_ERROR_STOP=1 -f backend/supabase/tests/elder_events_check.sql      # AGENDA RULES OK
```
