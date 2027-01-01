# Silencio en iglesias

Si al entrar en misa se te olvida silenciar el teléfono o al salir se te olvida volver a subirlo, AbueloOS puede hacerlo por ti. En España, al detectar que estás a **300 metros o menos** de una iglesia del mapa, silencia el timbre, los avisos y los vídeos del altavoz. El móvil puede vibrar. **Viene desactivado.**

[Ver el ejemplo en 40 segundos, con subtítulos](https://github.com/htsecurity/movil-abuelos/releases/download/v3.4.6/AbueloOS-Silencio-en-iglesias.mp4) · [Descargar las aplicaciones](https://github.com/htsecurity/movil-abuelos/releases/tag/v3.4.6)

## Cómo activarlo

1. Actualiza el teléfono a **AbueloOS 3.4.6**. Para abrir **FAMILIA** en el teléfono, mantén pulsada la fecha, a la derecha del reloj, durante cuatro segundos.
2. En **Ubicación**, la persona que usa el teléfono decide si quiere aceptar. Android debe permitir la ubicación **precisa**. Si el móvil está conectado a Familia, aceptar también permite compartir su última posición con quienes tengan acceso a esa nube, incluso con la pantalla apagada. La pantalla lo explica antes de aceptar.
3. En el mismo panel pulsa **Activar silencio en iglesias**. Si lo haces desde el teléfono, el mapa funciona sin configurar Familia ni contratar ningún servicio.

### También desde otro móvil

Con **AbueloOS Familia 2.3**, abre **Estado**, elige a la persona y busca **Silencio en iglesias**. Pulsa **Activar** y espera la respuesta del móvil. Para apagarlo usa **Desactivar**.

Los dos móviles tienen que estar vinculados y conectarse a la nube que ha configurado esa familia para recibir y confirmar el cambio. Si se pide el ajuste sin tener permiso, aparece **En pausa**. La app a distancia no puede dar ese permiso. Si la tarjeta no aparece, comprueba la conexión, la vinculación y las versiones de ambas apps. Para iPhone se incluye el código fuente del proyecto de Familia.

## Si vives cerca de una iglesia

La zona es un círculo. También puede abarcar tu casa, una plaza o una calle por la que pasas. Si quieres que el móvil suene ahora, toca **Activar sonido** en Inicio y confirma. Sonará durante esa visita. Tras salir de la zona se prepara para la siguiente. Puedes desactivar la función por completo en **FAMILIA** o desde **Estado**.

Para retirar el permiso en cualquier momento, usa **Dejar de compartir** o **Dejar de usar** en Inicio o en **FAMILIA → Ubicación**. Si cambias de persona o de nube, hay que volver a aceptar y a elegir el ajuste.

## Al entrar y al salir

- El móvil compara su posición con dos mapas de España guardados en la aplicación. La consulta puede funcionar **sin datos móviles**. Activar el ajuste a distancia sí requiere conexión.
- Cuando detecta que has salido de todas las zonas cercanas, el timbre y el altavoz vuelven al **100 %**. Se respetan «No molestar», otros silencios activos y los cambios de volumen pendientes que haya enviado Familia. Si hay auriculares, espera a que vuelva el altavoz. El ajuste no sube el volumen de los auriculares ni modifica el de las alarmas.
- El GPS puede tardar. Una iglesia pequeña puede faltar en el mapa o un edificio haber cambiado de uso. Si necesitas silencio con total seguridad, comprueba que en Inicio ponga **En silencio** o usa el silencio manual de una hora. Las alarmas y los recordatorios de medicación pueden sonar.
- Solo se usan lecturas recientes con una precisión indicada de hasta 50 m. Cerca del límite, una salida dudosa necesita otra lectura. Si se pierde la señal en el interior, mantiene el silencio hasta 30 minutos desde la última detección fiable. La búsqueda precisa puede gastar más batería.

## Privacidad y mapa

El ajuste comunicado a Familia puede estar activado, desactivado o en pausa. No indica si estás en una iglesia. El teléfono no guarda una lista de iglesias visitadas. Si compartes la ubicación con tu familia, se sigue aplicando la [configuración de ubicación](https://htsecurity.github.io/movil-abuelos/privacidad.html#ubicacion).

El mapa de esta edición contiene 41.594 referencias de OpenStreetMap y 13.210 del Instituto Geográfico Nacional. Hay referencias en las 50 provincias, Ceuta y Melilla. Un edificio puede aparecer en las dos fuentes. Puedes consultar los [datos y sus licencias](../android/tools/voice_assets/iglesias/FUENTES.txt) y [cómo se prepararon](../android/tools/iglesias/README.md).

- © [Colaboradores de OpenStreetMap](https://www.openstreetmap.org/copyright). Extractos de España y Canarias de Geofabrik. Base derivada bajo [ODbL 1.0](https://opendatacommons.org/licenses/odbl/1-0/).
- Obra derivada de NGBE CC-BY 4.0 ign.es. Instituto Geográfico Nacional, [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/).
