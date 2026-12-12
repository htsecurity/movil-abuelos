# Cambios

Las notas completas de cada versión están en [Releases](https://github.com/htsecurity/movil-abuelos/releases).

## v0.3.0

**En su móvil (Android):**

- INTERNET: un navegador sencillo con botones grandes, que busca por voz o escribiendo (en DuckDuckGo).
  Bloquea los servidores de anuncios y rastreo más conocidos y, en los avisos de cookies más comunes, dice que no.
- No abre webs que se hacen pasar por un banco o un servicio de pago y, durante una llamada y hasta 2 minutos
  después, no abre la web del banco (si ya la tenía abierta, la deja en blanco).
- INTERNET sale encendido en un móvil nuevo (si cabe en su pantalla de inicio); en uno que ya tenía AbueloOS se enciende en su pantalla FAMILIA.
- Su agenda: avisos de citas, cumpleaños y visitas la víspera y el mismo día, en pantalla y en voz alta.
  En PREGUNTAR responde a «¿qué tengo esta tarde?», «¿qué tengo mañana?» o «¿tengo alguna cita?».
- Solo acepta las citas firmadas con el código de vinculación, así que solo se cambian o borran desde la app de la familia.
- Mantiene el volumen mínimo que elige la familia (timbre y avisos, llamadas, radio y voz). Ella puede subirlo.
- Arreglos de lentitud: las comprobaciones del volumen, de las llamadas y de los bloqueos del móvil van en segundo plano.
- Por debajo de Android 13 ya no concede dos permisos que solo existen desde Android 13. En un Android 10
  esa petición podía dejar la pantalla en blanco al arrancar (#9). No lo hemos probado en un Android 10.

**En tu móvil (AbueloOS Familia, iPhone y Android):**

- Pestaña «Agenda»: citas, cumpleaños y visitas, una vez, cada semana o cada año, con su aviso.
- «Volumen de su móvil», en «Su móvil».
- Una medicina a varias horas (hasta 6 al día, con al menos 2 horas entre tomas) y «Copiar a otra hora».

**Nube:** migraciones `013_remote_volume.sql` y `014_elder_events.sql`, y el contrato de la agenda en
[docs/AGENDA.md](docs/AGENDA.md).

## v0.2.0

- Nueva pantalla de inicio con botones grandes, y MÁS COSAS cuando no caben.
- PREGUNTAR: un asistente por voz sin IA que solo escucha cuando pulsa TOCA Y HABLA.
- URGENCIA, que la familia activa desde su app, con cuenta atrás de 3 segundos y un botón NO LLAMAR.
- Llamadas perdidas y SMS en una tarjeta temporal; los SMS se leen en voz alta, con filtro antiestafa.
- AbueloOS Familia también para Android.
- Guía para instalarlo gratis pidiéndoselo a una IA.

## v0.1.0

- Primera versión open source (MIT): botones gigantes con las caras de la familia, avisos de medicinas en voz alta,
  radio con un toque, cámara con lupa y nada que se pueda desconfigurar; AbueloOS Familia para iPhone.
