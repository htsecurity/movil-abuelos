# RUN.md: compilar y probar AbueloOS

Todo se ejecuta desde la carpeta raíz. Lo que hay que instalar antes está en `AGENTS.md`, paso 1.

## Compilar

```bash
bash android/build.sh        # acaba con BUILT …/android/abueloos.apk
```

La primera vez crea la clave de firma en `android/keystore/` y su contraseña en `.env`. Para una prueba en una copia
de la carpeta, `ABUELOOS_KS_PASS=una-de-usar-y-tirar bash android/build.sh` crea una clave que se puede borrar.

## Pruebas en el ordenador

Después de compilar (algunas usan lo que genera `build.sh`):

```bash
for t in android/tools/*_selftest.sh; do bash "$t" || break; done
```

Cada una acaba con una línea de resumen; si algo falla, lo dice con `FAIL` y termina con error.
`stranger_text_selftest.sh` da a la app textos raros escritos por otros (nombres, mensajes, noticias, webs).

## Antes de publicar cada versión: los patrones en Android

Android no tiene el mismo motor de expresiones regulares que el ordenador: un patrón que aquí vale puede cerrar la app
allí. Por eso, **antes de cada versión**, con un emulador en marcha:

```bash
bash android/build.sh && bash android/tools/android_engine_check.sh emulator-5554
```

Carga en Android todas las clases de la app que tienen un patrón y pasa allí la misma prueba de los textos raros.
Tarda unos diez minutos, no instala nada, no toca los datos del emulador y no acepta un móvil de verdad. Está bien si
acaba con la línea `a stranger's text: …`. No forma parte de las pruebas normales porque necesita el emulador.
