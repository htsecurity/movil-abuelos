# Seguridad

AbueloOS controla el móvil de una persona mayor como propietario del dispositivo, y AbueloOS Familia
cambia a distancia sus contactos, medicinas, citas y botones. Un fallo aquí afecta a gente vulnerable,
así que los avisos de seguridad van antes que cualquier otra cosa.

## Cómo avisar de una vulnerabilidad

**No abras una incidencia pública.** Las incidencias las ve todo el mundo.

Avísanos en privado desde GitHub:
[Security → Report a vulnerability](https://github.com/htsecurity/movil-abuelos/security/advisories/new).
Solo lo vemos tú y nosotros hasta que esté arreglado.

Cuéntanos:

- La versión de AbueloOS o de AbueloOS Familia que tienes instalada.
- El móvil y la versión de Android o iOS.
- Los pasos para reproducirlo y qué consigue quien lo aprovecha.

Somos dos hermanos y lo mantenemos en nuestro tiempo libre: te contestaremos en cuanto podamos.
Cuando esté arreglado, publicaremos el aviso.

## Qué nos interesa especialmente

- Saltarse el modo quiosco o el bloqueo de propietario del dispositivo (idioma, modo avión, desinstalar apps).
- Que alguien de fuera de la familia cambie contactos, medicinas, citas o botones de su pantalla.
- Ver la ubicación, la batería o los datos de la persona sin estar vinculado.
- Saltarse las protecciones contra estafas: el bloqueo de webs que imitan a un banco, el de la web
  del banco durante una llamada o la palabra secreta.
- Claves, tokens o datos personales expuestos en el código, en las releases o en el backend (`backend/`).

## Versiones con arreglos

Solo la última versión publicada en [Releases](https://github.com/htsecurity/movil-abuelos/releases).

## English

Please do not open public issues for security problems. Report them privately through
[GitHub private vulnerability reporting](https://github.com/htsecurity/movil-abuelos/security/advisories/new).
Include the app version, the device and OS version, steps to reproduce and the impact.
We are most interested in kiosk or device-owner bypasses, unauthorized changes from outside the paired
family, exposure of location or personal data, bypasses of the anti-scam protections, and leaked secrets.
Only the latest release receives fixes.
