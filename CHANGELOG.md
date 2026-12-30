# Cambios

Las notas completas de cada versión están en [Releases](https://github.com/htsecurity/movil-abuelos/releases).

## v3.4.3 · La ubicación, solo si se acepta

- **La ubicación ya no se activa sola.** Con la protección completa, AbueloOS se daba el permiso de ubicación y encendía
  la localización sin preguntar. Ahora no la usa ni la envía hasta que alguien lo acepta en el móvil, en
  **FAMILIA › Ubicación**. Se quita ahí o con «Dejar de compartir» en Inicio, sin número secreto.
- **Al actualizar queda apagada**, aunque antes se compartiera: si queréis seguir usándola, hay que aceptarla.
  Hasta entonces la familia no ve dónde está el móvil y no funcionan «¿dónde estoy?» ni el silencio automático en misa o en el médico.
- **«¿Qué tiempo hace?» también espera a ese sí**, salvo que la familia haya puesto su casa en la nube: entonces usa la de casa.
- En los móviles que se actualizan, el permiso de Android sigue dado, pero AbueloOS no lo usa. Se puede quitar en Ajustes.
- **Un aviso ya no corta URGENCIA.** Si durante su cuenta atrás de tres segundos sonaba una medicina, llamaban por
  videollamada desde Familia o se abría otra pantalla, la llamada no salía y el móvil decía «Vale, no llamo». Ahora las
  medicinas, los avisos y lo que llega desde Familia esperan a que acabe la llamada. Si otra cosa la corta, lo dice:
  «No he llamado. Toca otra vez URGENCIA.»
  Vale también para las llamadas que se piden en PREGUNTAR.
- Mientras tanto, la orden de abrir una aplicación desde Familia responde «Ahora está atendiendo un aviso. Prueba en un minuto.»
- Compartir o no la ubicación no cambia las llamadas ni los avisos de ayuda.
- «¿Dónde estoy?» ya no dice que la familia ve dónde está si no se comparte.

## v3.4.2 · Avisos de WhatsApp en voz alta

- **WhatsApp ya no llega en silencio** ([#14](https://github.com/htsecurity/movil-abuelos/issues/14)). Con la protección completa,
  Android quita el sonido a las notificaciones de todas las aplicaciones. AbueloOS crea ahora su propio aviso, igual que con los SMS:
  campanilla, frase en voz alta y tarjeta amarilla con quién escribe. Vale para WhatsApp y WhatsApp Business, en chats y grupos.
- La tarjeta tiene el botón **ABRIR WHATSAPP**. Si escribe alguien que no está en sus contactos, avisa de que no lo conoce y
  ofrece llamar a la familia en lugar de abrir el chat.
- No cansa: si llegan varios mensajes seguidos habla una vez, y no repite el mismo chat hasta pasados 2 minutos (30 en los grupos).
  De 22:00 a 7:00 solo deja la tarjeta. No corta un recordatorio de medicinas. Los chats silenciados en WhatsApp no avisan.
- **Hay que darle permiso una vez.** En su móvil: Familia → Funciones → **Avisar en voz alta de los WhatsApp**. En un móvil con la
  protección completa, el instalador web lo concede al instalar o actualizar. `scripts/provision_phone.sh` también.
- Reconoce a quien esté en los contactos de AbueloOS o tenga nombre en WhatsApp.
- Privacidad: solo mira las notificaciones de WhatsApp y, de ellas, quién escribe y a qué hora. No lee, guarda ni envía el mensaje.
- **Arranque en móviles lentos** ([#12](https://github.com/htsecurity/movil-abuelos/issues/12)). Al reiniciar, si la pantalla de inicio
  tardaba más de 10 segundos en dibujarse, Android cerraba la app y empezaba de nuevo, en blanco. Ya no.
- En el instalador web, la protección completa ya no se bloquea si el móvil no dice cuántas cuentas tiene
  ([#20](https://github.com/htsecurity/movil-abuelos/issues/20)): lo decide Android, que la rechaza si encuentra alguna.

Se actualiza encima de la 3.4 o la 3.4.1 sin perder datos.

## v3.4.1 · En español y en italiano

La app de la persona mayor está también en italiano. [Notas de la versión](https://github.com/htsecurity/movil-abuelos/releases/tag/v3.4.1).

## v3.4.0 · AbueloOS 3.4 y Familia 2.2 para Android

[Instalar o actualizar por USB](https://htsecurity.github.io/abueloos-instalador/) · [Guía de Familia](https://github.com/htsecurity/movil-abuelos/blob/v3.4.0/familia-android/README.md)

Esta versión reúne el nuevo diseño de Inicio, pictogramas opcionales, más páginas de accesos y videollamadas familiares. Conserva PREGUNTAR, el asistente de comandos sencillos.

- **En el móvil de la persona mayor**, mantén pulsada la fecha cuatro segundos y abre **Familia → Funciones → Inicio con pictogramas y minúsculas** si prefieres ese diseño. En **Más cosas** encontrarás más accesos.
- **En el móvil del familiar**, instala Familia 2.2. Puedes añadir una foto al preparar recordatorios y configurar las videollamadas con una clave distinta por persona.
- Las videollamadas requieren dos Android vinculados, una nube familiar HTTPS con Supabase Realtime y WebView actualizado. Prueba antes el timbre. La recepción y la conexión dependen de la red, los permisos y el modelo.

### Instalación y actualización

Elige **Conservar mis datos** en el instalador web. En un teléfono que ya tiene la app, elige **Actualizar y conservar mis datos**. La protección completa es opcional y tiene requisitos adicionales. Haz copia de lo importante antes de empezar. Si la firma no coincide, conserva la instalación existente y usa su clave original para actualizar.

Descarga **AbueloOS-3.4.apk** para el teléfono de la persona mayor (Android 9 o superior) y **Familia-2.2.apk** para el otro teléfono (Android 8 o superior). Instalar un APK directamente no activa por sí solo la administración del dispositivo. El fichero **SHA256SUMS** contiene las huellas de ambos APK.

La etiqueta v3.4.0 adopta la numeración de la aplicación Android. El APK del instalador anterior se identificaba en Android como 2.0, código 2. El nuevo es 3.4, código 7, con el mismo certificado. No hace falta instalar ninguna versión intermedia.

Se comprobó la actualización en un emulador Android 10. Tras reiniciar, si Android pregunta qué aplicación usar como inicio, selecciona AbueloOS y pulsa **Siempre** si quieres dejarlo como pantalla principal. Antes de entregar el teléfono, comprueba los accesos, el sonido y los avisos. La prueba en emulador no cubre todos los modelos ni una conexión USB física.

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
