# Cambios

Las notas completas de cada versión están en [Releases](https://github.com/htsecurity/movil-abuelos/releases).

## v3.4.6 · Silencio en iglesias y correcciones

- **Opcional y desactivado de inicio.** El teléfono consulta dos mapas de España guardados en el móvil. A 300 m de una iglesia registrada silencia el timbre, los avisos y el altavoz multimedia. Al salir recupera el 100 % salvo que haya otro silencio, una orden de volumen pendiente o una salida de audio externa. Respeta las alarmas y «No molestar».
- **Familia 2.3 → Estado** permite cambiar el ajuste en un móvil vinculado. La ubicación precisa se acepta en el propio teléfono. También funciona sin vincular desde **FAMILIA**. [Guía, permisos y fuentes](docs/IGLESIAS.md).
- **Inicio → Activar sonido** permite volver a oírlo durante esa visita. El aviso de ubicación y el botón para dejar de compartir siguen visibles.
- Esta entrega incluye juntos los arreglos preparados tras la 3.4.3. No hace falta instalar ninguna versión intermedia.
- En Android 9 a 13, al leer una cita en voz alta se podía cerrar la aplicación. Ahora se leen tanto las fechas como el resto del texto.
- AbueloOS descarta los avisos de WhatsApp con títulos desmesurados que podían dejar el teléfono ocupado o confundirse con un número. Los mensajes siguen en WhatsApp.

### PREGUNTAR vuelve a escuchar

- **PREGUNTAR se rendía al momento en algunos móviles con Android 10 u 11** ([#20](https://github.com/htsecurity/movil-abuelos/issues/20)).
  Si falta el paquete de voz en español, hay versiones de la aplicación de Google que lo dicen con un código que AbueloOS no
  conocía, y no probaba por internet. Ahora prueba una vez por internet siempre que el primer intento acabe sin haber escuchado.
  Lo mismo en la búsqueda por voz de INTERNET. No hace falta una cuenta de Google.
- Ese segundo intento espera un momento a que el micrófono quede libre. En el emulador, sin la espera, a veces no oía nada.
- Si no hay internet ni paquete de voz, dice «Ahora no puedo oírte» en vez de «No te he oído bien»: repetirlo más alto no servía.
  La segunda vez seguida ofrece llamar a la primera persona de la lista o al 112.
- Como antes, primero escucha sin internet. Si el móvil tiene el paquete de voz, el audio no sale de él por este cambio.

### Llamar a quien ha dicho

- **PREGUNTAR podía llamar a otra persona** ([#21](https://github.com/htsecurity/movil-abuelos/issues/21), gracias a
  [@RBalles](https://github.com/RBalles), que encontró la causa). Con «Antonio» y «José Antonio» en la lista, «llama a José Antonio»
  llamaba a Antonio. Ahora cuenta todas las palabras del nombre y, si queda alguna duda, enseña una tecla con cada nombre y espera.
- «No llames a mi hija» no llama. Si en la misma frase dice «no» y nombra a otra persona, enseña la tecla en vez de llamar.
- **Entiende muchas más maneras de pedir ayuda**, en español y en italiano, y enseña el 112 y a la familia. PREGUNTAR no llama solo al 112.
- **Si no la entiende dos veces seguidas**, ofrece llamar a la primera persona de la lista o al 112. El 112 lleva cuenta atrás y **NO LLAMAR**.
- **Medicinas de noche.** Una toma de las 23:30 contestada después de medianoche se apuntaba en el día siguiente, y esa noche ya no se
  pedía. Ahora cada toma es del día de su hora.
- **En un móvil lento ya no se pierden toques.** Cuenta lo que ha durado el dedo, no lo que tarda el móvil en enterarse.
- **En Videollamadas un roce ya no llama, no contesta ni cuelga.** Sus teclas piden ahora la misma pulsación que las demás.
- **«VOLVER A LA LLAMADA»** abre la llamada aunque la tenga otra aplicación, como WhatsApp o la del propio móvil al llamar al 112.
  Si hay más de una aplicación de llamadas instalada, no puede saber cuál es: dice que toque el botón de la suya.
- Al marcar durante una llamada, cada número suena entero.
- **Móviles pequeños y letra grande.** Los nombres de la lista y los números de MARCAR ya no salen cortados, y los del teclado durante
  una llamada se leen bien. Un nombre muy largo acaba en puntos suspensivos. **En algunos móviles pequeños la lista de LLAMAR pasa de
  cuatro a tres personas por página**, así que alguien puede haber cambiado de sitio: miradlo con ella la primera vez.
- **Mensajes con enlaces.** El enlace se quita entero de lo que se ve y de lo que se oye. Si alguien de la familia solo manda un
  enlace, dice quién ha escrito: «Te ha mandado un enlace.»
- La hora, el día y el tiempo son los del móvil: en Canarias decía los de la península. Con la protección completa, la 3.4.3 podía
  dejar el móvil en la hora de la península: si sigue así después de actualizar, poned su zona una vez en Ajustes.
- Un nombre con un espacio raro al principio, pegado de una web o de un chat, cerraba la pantalla de inicio. Ya no, y ningún
  nombre, mensaje o titular puede cerrarla ni dejarla parada.
- La orden de abrir una aplicación desde Familia responde «Ahora está atendiendo un aviso» también mientras tiene delante la tecla
  del 112.
- Contestar una llamada con un dedo apoyado en otra tecla cerraba la aplicación. Ya no.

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
