# AGENTS.md: instalar AbueloOS con ayuda de un agente de programación

Este archivo es para agentes de programación (Claude Code, freevibe, Codex y similares) que una persona
ha abierto en esta carpeta para instalar AbueloOS en el móvil Android de un familiar mayor.
Contesta siempre a la persona **en su idioma** y con palabras sencillas: puede que no sepa programar.

## Qué vas a hacer y qué no

- Vas a compilar AbueloOS en este ordenador y a instalarlo en **un** móvil Android conectado por USB,
  que la persona ha reseteado de fábrica y preparado ella misma.
- AbueloOS se convierte en el propietario del dispositivo (Device Owner): pantalla de inicio,
  teléfono y quiosco. Para quitarlo después se libera desde su pantalla FAMILIA (ver «Cómo deshacerlo»);
  si eso no funciona, queda resetear el móvil de fábrica.
- Sé honesto con los tiempos: no prometas «unos minutos». La primera vez hay que descargar
  herramientas grandes y preparar el móvil a mano; depende del ordenador, de la conexión y del móvil.
- El quiosco completo solo funciona en un móvil **sin cuenta de Google**. Si el móvil tiene alguna
  cuenta, Android no deja hacer a AbueloOS propietario del dispositivo, y no debes intentar
  saltártelo.

## Reglas de seguridad (no negociables)

1. **Nunca** resetees de fábrica un móvil, ni lo pidas por ADB. Eso lo hace la persona, si quiere.
2. **Nunca** desinstales ni borres apps, fotos ni datos de la persona.
3. **Nunca** ejecutes `scripts/provision_phone.sh` en un móvil que la persona no te haya confirmado
   con su número de serie («sí, es el `XXXXXXXX`»).
4. Si hay más de un dispositivo conectado, pregunta cuál es y usa siempre `-s SERIAL` (o
   `export ANDROID_SERIAL=SERIAL`) en **todos** los comandos `adb`.
5. Antes de preparar el móvil, comprueba que tiene **0 cuentas**. Si tiene alguna, para y explícaselo.
6. No crees cuentas (Google, Supabase, Apple…) en nombre de la persona, no aceptes licencias ni
   condiciones por ella y no escribas contraseñas. Pídele que lo haga ella.
7. No subas a ningún sitio `.env` ni las carpetas `android/keystore/` y `familia-android/keystore/`,
   y no las borres: son las claves de firma de las actualizaciones.
8. Antes de ejecutar un script, léelo y cuéntale a la persona en dos líneas qué va a hacer.

## Paso 1. Comprobar e instalar lo necesario en el ordenador

Solo se ha probado en macOS. En Linux (Debian o Ubuntu) y en Windows con WSL2 deberían servir los mismos
pasos, pero no están probados: díselo a la persona. En Windows, usa WSL2 (Ubuntu) y sigue los pasos de Linux;
el USB del móvil hay que pasarlo a WSL (por ejemplo con `usbipd-win`).

Comprueba primero qué hay (no instales lo que ya esté):

```bash
java -version          # Java 17 o superior
python3 -c "import PIL; print('pillow ok')"
adb version
sdkmanager --version
```

**macOS (Homebrew):**

Si no hay `brew` (`brew --version` falla), no lo instales tú: pídele a la persona que instale Homebrew ella
desde https://brew.sh (le pedirá la contraseña del ordenador) y que te avise cuando acabe. Tú no escribes
contraseñas.

```bash
brew install openjdk python pillow
brew install --cask android-commandlinetools android-platform-tools
export JAVA_HOME="$(brew --prefix openjdk)/libexec/openjdk.jdk/Contents/Home"
sdkmanager "platforms;android-36" "build-tools;35.0.0"
```

**Linux (Debian/Ubuntu, apt):**

Este comando pide la contraseña del ordenador: pídele a la persona que lo ejecute ella en su terminal
y que te avise cuando acabe (tú no escribes contraseñas).

```bash
sudo apt install openjdk-17-jdk python3 python3-pil adb zip unzip openssl
```

Las herramientas de línea de comandos de Android no están en apt: se descargan de la web oficial de
Android (developer.android.com, «Command line tools only»). Pide permiso a la persona antes de
descargarlas. Descomprímelas en `$HOME/Android/Sdk/cmdline-tools/latest/` y luego:

```bash
export ANDROID_SDK_ROOT="$HOME/Android/Sdk"
export PATH="$ANDROID_SDK_ROOT/cmdline-tools/latest/bin:$PATH"
sdkmanager --sdk_root="$ANDROID_SDK_ROOT" "platforms;android-36" "build-tools;35.0.0"
```

En Linux, `android/build.sh` busca el SDK en `ANDROID_SDK_ROOT` (o `ANDROID_HOME`): déjala exportada en
la misma terminal donde compiles.

`sdkmanager` pide aceptar las licencias del SDK de Android, y esa pregunta es interactiva: pídele a la
persona que ejecute ella `sdkmanager --licenses` en su terminal (en Linux,
`sdkmanager --sdk_root="$ANDROID_SDK_ROOT" --licenses`), que las lea y las acepte, y que te avise.
Después ya puedes ejecutar tú el `sdkmanager` de arriba.

## Paso 2. Compilar AbueloOS

```bash
bash android/build.sh
```

Tiene que acabar con una línea `BUILT …/android/abueloos.apk`.

La primera vez crea la clave de firma de la persona en `android/keystore/abueloos.jks` y guarda su
contraseña en `.env` (`ABUELOOS_KS_PASS`). Explícale que **tiene que guardar las dos cosas** (por ejemplo,
una copia en un disco o en su gestor de contraseñas): las actualizaciones de AbueloOS tienen que
firmarse con la misma clave, o habría que resetear el móvil para instalarlas. Si `.env` ya existe,
no lo sustituyas.

## Paso 3. Lo que solo puede hacer la persona (pídeselo y espera)

Pídele estos pasos de uno en uno y espera a que te diga que los ha hecho:

1. Un móvil Android 9 o superior **recién reseteado de fábrica**. Si hay que resetearlo, lo hace ella
   desde Ajustes o desde el modo recovery; avísale de que se borra todo lo que tenga el móvil.
2. Completar la bienvenida del móvil **sin añadir ninguna cuenta de Google** (saltar ese paso). Puede
   saltarse también el wifi.
3. Activar las opciones de desarrollador: Ajustes › Información del teléfono › tocar 7 veces
   «Número de compilación» (el nombre cambia un poco según la marca).
4. Activar «Depuración por USB» en Ajustes › Sistema › Opciones para desarrolladores.
5. Conectar el móvil por cable a este ordenador y, en el móvil, aceptar el aviso «¿Permitir depuración
   USB?» marcando «Permitir siempre desde este ordenador».

## Paso 4. Comprobaciones antes de tocar el móvil

```bash
adb devices -l
```

- Si sale `unauthorized`, falta aceptar el aviso del paso 3.5 en el móvil.
- Si hay más de un dispositivo, pregunta cuál es (enséñale el modelo y el número de serie) y, desde
  ahora, usa `export ANDROID_SERIAL=SERIAL` y `adb -s SERIAL`.
- Confirma con la persona que **ese** es el móvil que quiere preparar.

Comprueba que no tiene cuentas:

```bash
adb -s SERIAL shell dumpsys account | grep -i "Accounts:"
```

Tiene que decir `Accounts: 0`. Si dice otro número, **para**: explícale que hay que quitar las cuentas
o resetear el móvil y completar la bienvenida sin cuenta de Google (lo hace ella).
Si esa línea no sale o no la entiendes, mira la salida completa de `adb -s SERIAL shell dumpsys account`
y **no sigas** hasta ver con claridad que hay 0 cuentas; si dudas, pregúntale a la persona qué cuentas
ve en Ajustes › Contraseñas y cuentas (o «Cuentas»).

## Paso 5. Preparar el móvil

Lee `scripts/provision_phone.sh` antes de ejecutarlo. Ese script usa `adb` sin `-s`, así que fija el
móvil con `ANDROID_SERIAL`:

```bash
export ANDROID_SERIAL=SERIAL
bash scripts/provision_phone.sh
```

Cuéntale a la persona lo que hace y **no lo ejecutes hasta que te diga que sí**:
- instala AbueloOS y lo hace propietario del dispositivo, pantalla de inicio, teléfono y filtro de llamadas;
- da los permisos que necesita, menos el de ubicación, y lo deja fuera del ahorro de batería;
- **quita la pantalla de bloqueo** y cambia ajustes del sistema (tiempo de pantalla, brillo, animaciones);
- silencia avisos de algunas apps de fábrica;
- si existe `vendor/WhatsApp.apk`, comprueba que lo firma WhatsApp y lo instala (no lo descargues tú sin
  permiso de la persona);
- si `.env` ya tiene los datos de la nube, conecta el móvil a ella.

Recuérdale que quita la pantalla de bloqueo y que, para quitar AbueloOS después, hay que liberarlo desde
su pantalla FAMILIA o resetear el móvil.

## Paso 6. Comprobar que ha funcionado

```bash
adb -s SERIAL shell dumpsys device_policy | grep -A3 "Device Owner"
```

Tiene que salir una línea `admin=ComponentInfo{org.abueloos.os/…}` debajo de `Device Owner`. Si no sale,
no ha funcionado: no lo des por bueno. Pídele a la persona que mire el móvil: tiene que verse la pantalla
de inicio de AbueloOS, con botones grandes. La pantalla FAMILIA se abre manteniendo pulsada 4 segundos la
parte derecha de la franja de la hora.

## Paso 7. Opcional

- **App de la familia en Android** (en el móvil del familiar, no en el del mayor):
  `bash familia-android/build.sh` y `adb -s SERIAL_DEL_FAMILIAR install familia-android/familia.apk`.
  Su clave de firma queda en `familia-android/keystore/`: hay que guardarla igual.
  Ese móvil también necesita la depuración USB y aceptar el aviso del ordenador (lo hace la persona);
  confirma su número de serie con ella antes de instalar.
- **App de la familia en iPhone**: necesita un Mac con Xcode. `brew install xcodegen` y
  `cd ios && xcodegen generate && open AbueloOSFamilia.xcodeproj`. Para instalarla en un iPhone hay que
  iniciar sesión en Xcode con la cuenta de Apple de la persona (lo hace ella); con una cuenta gratuita
  la app caduca a los 7 días.
- **La nube (Supabase)**, para que la familia vea su batería y le cambie contactos y medicinas a distancia:
  sigue la sección «Conectar la nube» del `README.md`. La cuenta y el proyecto de Supabase los crea la
  persona. Las migraciones de `backend/supabase/migrations/` se ejecutan todas, en orden. Después,
  `bash scripts/connect_cloud.sh` con el móvil conectado (otra vez con `ANDROID_SERIAL`). La clave `anon`
  es como una contraseña de la familia: no la imprimas ni la pegues en ningún sitio público.
- **Control a distancia** (necesita la nube del punto anterior, con la misma URL y clave en la app de la
  familia): en el móvil, pantalla FAMILIA › «Vincular la app de la familia» enseña un código; la persona lo
  escribe en la app de la familia. Detalles: `docs/REMOTE_ORDERS.md`.
- **Ubicación**: está apagada, también con la protección completa. No la actives tú ni des ese permiso por `adb`.
  Dile a la persona que pregunte a quien va a usar el móvil y que, si está de acuerdo, lo acepte ella en el móvil:
  FAMILIA › Ubicación. Se quita ahí o con «Dejar de compartir» en la pantalla de inicio.

## Cómo deshacerlo

Sin borrar el móvil: en la pantalla FAMILIA (si la familia puso un número secreto, hay que escribirlo antes),
la persona toca «Quitar la protección (liberar Device Owner)», escribe LIBERAR y toca «Quitar la protección». Eso quita las restricciones y deja de ser el propietario del dispositivo; después puede
desinstalar AbueloOS como cualquier app (Ajustes › Aplicaciones) y volver a poner su bloqueo de pantalla.
Explícaselo, pero no lo hagas tú.

Si eso no funciona, AbueloOS bloquea el reseteo desde Ajustes: queda resetear el móvil de fábrica desde el
modo recovery (lo hace la persona; se borra todo lo del móvil). No lo hagas tú.

---

## English summary

This file tells a coding agent how to install AbueloOS on an Android phone for an elderly relative,
from a computer. Only tested on macOS; Linux and Windows (WSL2) are untested: tell the human.
Always answer the human in their own language.

1. Check and install the prerequisites: Java 17+, Python 3 with Pillow, the Android command-line
   tools and platform tools, then `sdkmanager "platforms;android-36" "build-tools;35.0.0"`. On Linux,
   export `ANDROID_SDK_ROOT`. The human runs `sudo apt install …` and `sdkmanager --licenses`
   in their own terminal (passwords and licences are theirs). On a Mac without `brew`, the human installs
   Homebrew from https://brew.sh (it asks for the computer's password) and you wait.
2. Build with `bash android/build.sh`. The first build creates the signing key
   (`android/keystore/abueloos.jks`, password in `.env`): the human must keep both.
3. Ask the human, and wait, to factory-reset the phone, finish setup **without a Google account**, enable
   developer options and USB debugging, and accept the computer's RSA prompt.
4. Safety: list devices; with more than one, ask which and always pass `-s SERIAL` / `ANDROID_SERIAL`;
   require a clear `Accounts: 0` from `adb shell dumpsys account`, otherwise stop (no line = stop). Never factory-reset a phone,
   never uninstall the user's apps, never provision a phone the human did not confirm, never create
   accounts or accept terms for them.
5. Read `scripts/provision_phone.sh`, tell the human what it changes (device owner, lock screen removed,
   system settings), wait for a yes, then run it with `ANDROID_SERIAL` set.
6. Verify: `dumpsys device_policy | grep -A3 "Device Owner"` shows
   `admin=ComponentInfo{org.abueloos.os/…}` and the home screen shows.
7. Optional: the family app (Android or iPhone) and the Supabase cloud, as in `README.md`.
8. Before the human hands the phone over, tell them the README's «Antes de dárselo» steps: connect the Wi-Fi
   and remove the SIM PIN in Android Settings (FAMILIA screen › «Abrir Ajustes de Android (wifi, cuentas)»), then
   protect the phone again. These steps are the human's; you do not run them.
9. Location stays off, even as device owner. Never turn it on or grant it over `adb`: the human asks the person who
   will use the phone and accepts it on the phone (FAMILIA › «Ubicación»).

No promise of minutes: the full kiosk needs a phone with no Google account. To undo it, the human taps
«Quitar la protección (liberar Device Owner)» on the FAMILIA screen, types LIBERAR, confirms with
«Quitar la protección» and then uninstalls the app; if that fails, a factory reset
from recovery mode (the human does it).
