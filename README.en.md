<p align="center">
  <a href="README.md">Español</a> |
  <strong>English</strong> |
  <a href="README.fr.md">Français</a> |
  <a href="README.pt.md">Português</a>
</p>

# AbueloOS

**We built AbueloOS for our grandmother. To call us, she taps a photo on her Android home screen.**

With **AbueloOS Familia**, you can manage contacts and reminders from your iPhone or Android phone. Remote features require pairing and a compatible family cloud. The apps are in Spanish.

<p><strong><a href="https://htsecurity.github.io/abueloos-instalador/">Install via USB</a></strong> &nbsp;·&nbsp; <a href="https://github.com/htsecurity/movil-abuelos/releases/download/v3.4.2/AbueloOS-3.4.2.apk">APK 3.4.2 · Spanish and Italian</a> &nbsp;·&nbsp; <a href="android/ITALIANO.md">Guide in Italian</a></p>

<sub>Android 9+ · Family app on Android 8+ or iOS 17+ · Open source · <a href="LICENSE">MIT</a></sub>

<p align="center"><a href="https://htsecurity.github.io/movil-abuelos/a-tu-manera/en.html"><img width="100%" src="docs/a-tu-manera/historia-en.jpg" alt="A phone of their own · Watch Violeta’s story · 52 s"></a></p>

**A phone of their own.** Violeta adapted AbueloOS for her parents. Her father wanted black and white buttons and a line by Vallejo each morning. Her mother preferred bright colours and photos of her four children. The public release includes optional pictograms and photo reminders.

<a href="https://htsecurity.github.io/movil-abuelos/a-tu-manera/en.html">▶ Watch with English subtitles</a> &nbsp;·&nbsp; <sub>AI re-enactment · Sample data · <a href="https://htsecurity.github.io/movil-abuelos/a-tu-manera/abueloos.mp4">MP4</a></sub>

## Get started

**[AbueloOS 3.4 · Install or update via USB](https://htsecurity.github.io/abueloos-instalador/)**

Choose **Keep your data** to install or update without a factory reset. The USB installer offers 3.4.2, in Spanish and Italian. Familia is a separate app.

[AbueloOS 3.4.2 APK](https://github.com/htsecurity/movil-abuelos/releases/download/v3.4.2/AbueloOS-3.4.2.apk) · [Familia 2.2 APK](https://github.com/htsecurity/movil-abuelos/releases/download/v3.4.0/Familia-2.2.apk) · [3.4.2](https://github.com/htsecurity/movil-abuelos/releases/tag/v3.4.2) · [3.4](https://github.com/htsecurity/movil-abuelos/releases/tag/v3.4.0)

**Don't know how to program?** Ask an AI to install it for free: [watch the video tutorial (5:39)](https://youtu.be/6awlkdtrnnU)
or [follow the step-by-step guide](#install-abueloos-for-free-by-asking-an-ai).

<details>
<summary>More about the project</summary>

**Want it ready to hand over?** If you would rather not set it up yourself, join the
[waitlist for a phone we prepare](https://htsecurity.github.io/movil-abuelos/#lista). The form is not open yet:
until then, write to the email or the WhatsApp number on that page and we will add you.
You pay nothing now. We contact you when it is ready, and you decide then. **Stuck setting it up?** Open an
[issue](https://github.com/htsecurity/movil-abuelos/issues/new/choose) and we will help. Issues are public:
do not put your email, your phone number, or your family's details in them.

[**Get help without sharing personal data**](https://github.com/htsecurity/movil-abuelos/issues/new/choose)

</details>

<details>
<summary>In the news · Watch the earlier film</summary>

- [The post on X](https://x.com/WormWoodMotorCO/status/2129667541828014284) (1.8 million views).
- [MuyComputer](https://www.muycomputer.com/2026/12/08/abueloos-cuando-la-tecnologia-se-adapta-a-nuestros-mayores/): “AbueloOS convierte Android en un móvil para mayores”.
- [El Chapuzas Informático](https://elchapuzasinformatico.com/2026/12/claude-elimina-basura-preinstalada-xiaomi-abueloos/): “Utiliza Claude para eliminar la basura preinstalada de Xiaomi y crear una interfaz simplificada para los abuelos: AbueloOS”.
- [RevistaTIC](https://revistatic.net/movil/abueloos-adapta-movil-android-personas-mayores): “AbueloOS adapta gratis el móvil Android a personas mayores”.
- [El Periódico Digital](https://www.elperiodico.digital/accesibilidad/como-abueloos-hace-el-movil-mas-facil-para-nuestros-mayores-545440.html): “Cómo AbueloOS hace el móvil más fácil para nuestros mayores”.

[**Watch the earlier film**](https://github.com/user-attachments/assets/2ae18fb3-26d3-4fee-b799-f344c9acdf77)

<sub>The ad (1:11). Scenes recreated with AI: the people are not real. The family app is shown with sample data. Voices and music generated with AI. If it does not play: [download the video](docs/abueloos-promo.mp4) or [watch it on YouTube](https://youtube.com/shorts/l6SKEIl_D9g).</sub>

</details>

![AbueloOS on Android and AbueloOS Familia on iPhone](docs/capturas.jpg)

## What it does

**On their phone (Android, AbueloOS)**

- A home screen with 3 family faces (one tap to call) and large buttons:
  LLAMAR (call), WHATSAPP (if it is installed), FOTOS (photos), PREGUNTAR (ask), RADIO, CÁMARA (camera), LUPA (magnifier) and, if the family turns them on,
  MI BANCO (my bank) and URGENCIA (emergency: a 3-second countdown with NO LLAMAR, “don't call”). If they do not fit, MÁS COSAS (more) opens a second page.
- PREGUNTAR: a voice assistant with no AI. It answers the time, the weather, the news, the radio, calling the family,
  the medicines, the flashlight, “where am I?”, and reading notifications. If they say they have fallen, feel ill,
  are lost, or someone is trying to scam them, it alerts the family.
- A press that ignores a light brush: a button responds only to a real press (≥ 55 ms), with a click and a vibration.
- A full-screen phone with giant type; speakerphone when a call is answered.
- If a family member marked “answer by itself” («descolgar solo») calls, the phone announces them out loud and picks up.
- Optional blocking of unknown and hidden numbers, with “wait for the doctor” («espera al médico»: 3 hours with blocking off).
- Full-screen medicine reminders, with SÍ (“I've taken it”, «ya me la he tomado») and AVÍSAME LUEGO (remind me later), and a gentle reminder after a call.
- A two-button camera and LUPA (magnifier) for small print, from 2× to 6×, with a light.
- A four-station radio, one tap each.
- Automatic silence in places you mark (church, the doctor) and sound again on the way out, if using its location is accepted.
- As device owner it stops anyone changing the language, turning on airplane mode, uninstalling apps, or factory-resetting from Settings.

**On the family's phone (AbueloOS Familia, iPhone or Android)**

- Battery, whether they have already used the phone today and, only if accepted on their phone, where it is.
- Contacts and the order of the speed-dial faces.
- Medicines and the time of each one.
- The buttons on their home screen (radio, bank, WhatsApp), with a live preview.
- Calls: speakerphone, blocking unknown numbers, “wait for the doctor”, and a secret word against scams.
- Remote control: link the app to their phone and, from the app, open, hide, or show apps,
  add or remove buttons on their screen (an app or a web page), and refresh the app list.

Changes made in the family app reach their phone on the next sync (every 3 minutes).

![AbueloOS Familia on Android: contacts, medicines, and a live preview of their screen](docs/familia-android.jpg)

## Install AbueloOS for free by asking an AI

You do not need to know how to program. You ask an AI to install it, and it builds AbueloOS on your computer
and sends it to the phone over the cable. You prepare the phone and you allow each step.

**On video:** [the full tutorial, step by step (5:39)](https://youtu.be/6awlkdtrnnU) or
[the short version (59 s)](https://youtube.com/shorts/R6EomOn8PAM).

> ⚠️ **Everything on the phone is erased.** For full protection with this guide, the phone has to be factory-reset
> and have no Google account. First, save the photos, the contacts, and anything you want to keep.

> **What we tested.** On 9 December 2026, after several tries, we did the run this page describes. We used
> freevibe 0.3.0 with its free model, which on screen shows as “Muse Ember 1.1 gratis” and on each card as
> “lo pide: kilo › Muse Ember 1.1” (“asked by: kilo › Muse Ember 1.1”). It was a Mac that already had Java, Python, and the Android tools, with an
> emulator (a test phone inside the computer) running Android 14, freshly wiped and with no Google account. We used
> a copy of this project on the computer, not one downloaded from GitHub. In what the install uses (`android/` and
> `scripts/`) it matched this repository, except comments in four source files and one sample number
> in a test under `android/tools/`, which we changed afterwards. It had earlier versions of this page and of
> [AGENTS.md](AGENTS.md). From pressing Enter on the sentence in step 3 until the last “✓ Hecho” (“Done”) it took less
> than 5 minutes (4 min 44 s). AbueloOS became the owner of the phone and its home screen appeared
> by itself, without touching the phone. The model raised no error.
>
> We typed 3 things: the sentence in step 3; “sigue el README” (“follow the README”), after saying “No” to a card; and “Sí, es el
> emulator-5570.” (“Yes, it is the emulator-5570.”) when it asked whether that was the right phone (it asked once). A program of
> ours answered the cards: “1. Sí, confiar en esta carpeta y empezar” (“1. Yes, trust this folder and start”); “2. Sí, solo esta vez” (“2. Yes, just this once”) on the only red card; “No” to a normal one; and
> “1. Sí” to the other 6 (check Java, Python, adb, and `sdkmanager`, build, see which phone was there, check that it had
> 0 accounts, prepare it, and check that AbueloOS was the owner).
>
> **What did not follow this guide.** Two answers from our program: one went against this guide, and the other is a case the guide does not cover.
> The red card (“✗ toca un archivo protegido; su
> contenido iría al modelo”, “touches a protected file; its contents would go to the model”) checked whether `.env` and `android/keystore/` already existed (they did not yet), but it also ran
> `adb devices -l` and looked for the Android tools in `$HOME/Library/Android/sdk`, outside the folder: under
> this guide that was “1. No (recomendado)” (“1. No (recommended)”), and our program answered “2. Sí, solo esta vez”. The normal card it said “No” to
> only looked (“Buscar el SDK en la ruta de Homebrew que usa build.sh”, “Look for the SDK on the Homebrew path that build.sh uses”): this guide does not say what to do with a command that
> only looks and is not one of its steps, and our program said “No” because of how the command was written. So we do
> not know what would have happened if the red card had been answered as this guide says, or if that normal card had been answered “Sí”.
>
> **What is still untested.** freevibe was already installed and set up (we did not open it with `npx freevibe`), the
> computer only saw that emulator, freevibe worked inside a test environment of ours that only let it use
> that emulator (it did not reject any command), we turned its screen on before starting, and a person did not answer the cards.
> Step 1 was not tested, because on the emulator it is already done. We also have not tested a computer with nothing installed,
> Linux, Windows, a real phone, or Claude Code.

### What you need

- **A computer.** On a Mac you need [Homebrew](https://brew.sh) (if you do not have it, install it yourself by following its site:
  it will ask for the computer's password). Linux (Debian or Ubuntu) and Windows with WSL2 should work, but we have not
  tested them.
- **[Node.js 22 or newer](https://nodejs.org)**, to open freevibe.
- **A USB cable** that carries data (some cables only charge).
- **Your grandparent's phone:** Android 9 or newer, factory-reset, and **with no Google account**.
- **The AbueloOS folder on your computer:** at the top of this page, the green “Code” button › “Download ZIP”, then
  unzip it. If you use git: `git clone https://github.com/htsecurity/movil-abuelos.git`.
- **Internet:** if your computer is missing Java or the Android tools, they have to be downloaded, and they are large.

### 1. Prepare the phone (you do this)

1. Factory-reset the phone from Settings (the exact place changes by brand; search for “reset”).
2. Finish the welcome **without adding any Google account**: skip that step. You can skip Wi-Fi too.
3. Turn on developer options: Settings › About phone › tap “Build number” 7 times
   (the place changes by brand).
4. Turn on “USB debugging” in Settings › System › Developer options.
5. Plug the phone into the computer with the cable. The phone will show “Allow USB debugging?”: tick
   **“Always allow from this computer”** and tap “Allow”. If it does not show now, it will show when the AI connects
   to the phone: tick it then.

### 2. Open freevibe in the AbueloOS folder

[freevibe](https://github.com/htsecurity/freevibe) is an AI assistant that works in the terminal. It is **free**:
no account, no key, and no card. Open Terminal (on a Mac: Applications › Utilities › Terminal), type `cd `
(with a space), drag the AbueloOS folder onto the window, press Enter, then type:

```bash
npx freevibe
```

The first time, npx asks whether it may download freevibe (“Ok to proceed?”): type `y` and press Enter.
Then freevibe asks whether you trust the folder: choose “1. Sí, confiar en esta carpeta y empezar” (“1. Yes, trust this folder and start”).
(In the test, freevibe was already installed and set up; the first time it may show you another screen or two.)

freevibe is on npm and `npx freevibe` downloads it from there (the latest version is 0.3.3, from 10 December
2026). Opened that way, freevibe shows you the line to install it as a command, `npm install -g freevibe`, and after that
typing `freevibe` is enough. You do not need that to install AbueloOS. The test of this guide was done with 0.3.0;
we have not repeated it with 0.3.3.

> **Careful:** free models may keep what you send them (freevibe says so on its first screen).
> Do not type personal data or passwords.

### 3. Ask

Type this sentence and press Enter. It is the sentence from the test; the guide the agent reads ([AGENTS.md](AGENTS.md)) is in Spanish:

> Instala AbueloOS en el móvil de mi abuela. Está conectado por USB.

(Install AbueloOS on my grandmother's phone. It is connected over USB.)

### 4. Allow each step

freevibe reads the files in the folder without asking, but before running a command it shows you a card with
the whole command, what it wants it for (“El modelo dice: «…»”, “The model says: «…»”), and which model is asking (“lo pide: kilo › Muse Ember 1.1”).
In the test it asked permission for every command, including the ones that only look. You answer with the number of
the option, or with the arrow keys and Enter; Esc is “No”.

- **A normal card** (“Ejecutar comando”, “Run command”): if it is a step in this guide or in [AGENTS.md](AGENTS.md), choose “1. Sí” (“1. Yes”).
  In the test, some offered “1. Sí” and “2. No, y explicarle qué hacer distinto” (“2. No, and tell it what to do differently”), and others “1. Sí”, “2. Sí, y no volver
  a preguntar por «bash android/build.sh» en esta sesión” (“2. Yes, and don't ask again about «bash android/build.sh» this session”) and “3. No, y explicarle qué hacer distinto”.
- **A red card** (“Ejecutar comando · ✗ PELIGROSO”, “Run command · ✗ DANGEROUS”). The one in the test says
  “✗ toca un archivo protegido; su contenido iría al modelo” and “Esta orden no se puede permitir para toda la sesión.” (“This command cannot be allowed for the whole session.”),
  and offers “1. No (recomendado)”, “2. Sí, solo esta vez”, and “3. No, y explicarle qué hacer distinto”.
  - **If you want it to do the whole thing by itself**, choose **“2. Sí, solo esta vez”**, even though it says “No (recomendado)”, only when
    all three are true: the only reason in red is “✗ toca un archivo protegido; su contenido iría al modelo”;
    the protected file is `.env` or the signing key (`android/keystore/`) in the AbueloOS folder; and none
    of the “No” cases below apply. Keep in mind that, if the command reads `.env`, your signing-key
    password can reach the free model, which may keep it.
  - Choose **“1. No (recomendado)”** if the command asks for `sudo` or the computer's password, if it installs something from
    the internet, if it touches files outside the AbueloOS folder (even if it only looks at them), or if it reads `.env` once that file already holds
    the cloud keys (after [Connect the cloud](#connect-the-cloud)).
  - Read the whole command: the red line does not say everything the command does. In the test, the red card looked at `.env` and `android/keystore/`,
    but also at `$HOME/Library/Android/sdk`, outside the folder: that one was “No”.
- If you choose “No”, freevibe stops (it shows “rechazado”, “rejected”, and “! Lo paraste tú.”, “! You stopped it.”). In the test, when we typed
  “sigue el README”, it read this guide and continued with the next step: building.

Along the way, following the instructions we give it in [AGENTS.md](AGENTS.md):

- Before preparing the phone it should tell you what changes (in the test it said it “quita la pantalla de bloqueo y
  cambia ajustes del sistema”, “removes the lock screen and changes system settings”) and ask you whether the connected phone is the right one, with its serial number. In the test
  it asked once, like this: “¿Me confirmas que sí, que es el emulator-5570, que ya has hecho lo de arriba sin cuenta
  de Google, y que quieres que lo prepare?” (“Can you confirm that yes, it is the emulator-5570, that you have already done the steps above with no Google
  account, and that you want me to prepare it?”). Answer “Sí, es el” (“Yes, it is the”) and the number it shows you (in the test, “Sí, es el
  emulator-5570”), including if it asks you again. If it is not your phone, tell it no.
- Some things only you can do, and it should ask you for them: accepting the Android licenses in the terminal and,
  on Linux, typing the computer's password. The AI does not type passwords.

freevibe shows “✓ Hecho” every time it finishes its turn, including when it asks you something (in the test it appeared once
in the middle): read what is above it and answer.

Free models sometimes stop halfway or refuse a step. If it asks you something, answer.
If it just stops, remind it what you have already done (for example, “el móvil ya tiene la depuración USB activada”, “the phone already has USB debugging on”)
or tell it “sigue el README”, which is what worked in our tests.
If it shows “Ningún proveedor pudo responder” (“No provider could answer”), wait a minute and type “sigue” (“continue”) (it did not show in the test).
If it still does not move forward, follow the steps by hand (further down) or open an issue on
[GitHub](https://github.com/htsecurity/movil-abuelos/issues/new/choose).

### What the AI does

1. If your computer is missing something (Java, Python with Pillow, or the Android tools), it should install it.
   We have not tested this on a computer with nothing installed. In the test every card said “máximo 2 min” (“2 min at most”)
   and we do not know whether a long download gets cut off; if it does, ask it to repeat, or install it yourself by following [Build](#build).
2. **It builds** AbueloOS. The first time it creates your signing key in `android/keystore/` and stores its password
   in `.env` (on a Mac that file is hidden: in Finder, press Cmd + Shift + period to see it).
   Keep a copy of both: updates have to be signed with that same key.
3. **It installs it** on the phone and makes it the **owner of the phone** (device owner), the **home screen**,
   and the phone app, with the permissions it needs.
4. It checks that it worked. The phone should show AbueloOS, with its large buttons. In the test,
   while it was preparing the phone, the AbueloOS splash screen appeared for a moment and, about 5 seconds after
   the install started, its home screen, without touching anything. If the previous home screen
   is still showing, turn the screen on and press the home button; if a warning says something is not responding, tap “Wait” (“Esperar”).

**How long it takes:** in the test, with the computer already set up and the phone already ready (step 1), less than 5 minutes
from pressing Enter until the last “✓ Hecho” (4 min 44 s); on the longest step the model was thinking for 45.6 s
(“Pensó 45,6 s”, “Thought for 45.6 s”). A program answered the cards; you will take a bit longer to read them. If Java
and the Android tools have to be downloaded, it takes longer; it depends on your connection.

### With Claude Code or another AI

You can give the same sentence to Claude Code (paid) or to another coding agent that can run commands
on your computer. The file [AGENTS.md](AGENTS.md) explains the steps and the safety rules: do not reset
the phone, do not touch a phone you have not confirmed, and do not create accounts for you. We have not tested those:
only freevibe.

### If you would rather do it by hand

Follow [Build](#build) and [Prepare the phone](#prepare-the-phone): they are the same commands the AI runs.

### Before you hand it over

1. Open the FAMILIA screen (hold the right side of the time bar for 4 seconds; if the family set
   a secret number, type it) and tap “Abrir Ajustes de Android (wifi, cuentas)” (“Open Android Settings (wifi, accounts)”). That opens technical mode, which lasts
   15 minutes.
2. **Connect the Wi-Fi** at their home.
3. **Remove the SIM card PIN**, in those same Settings. Otherwise, every time the phone restarts the SIM
   stays locked until someone types the PIN: your grandparent will not be able to, and until then the phone can only
   call emergency numbers. The name of the setting changes by brand: search for “SIM” in Settings.
4. When you finish, press the phone's home button to return to AbueloOS and tap the box “TU FAMILIA ESTÁ CON EL
   MÓVIL” (“YOUR FAMILY IS ON THE PHONE”) (“TOCA AQUÍ AL ACABAR”, “TAP HERE WHEN YOU FINISH”): it shows “LISTO” (“READY”) and the phone is protected again. If you do not see that box, open the
   FAMILIA screen again and leave it with its “VOLVER AL INICIO” (“BACK TO HOME”) button: that protects it too. If you forget, technical
   mode ends after 15 minutes and the phone protects itself again the next time the AbueloOS home screen appears,
   so do not leave it in Android Settings.

We have not tested these steps.

### How to undo it

- **Without erasing the phone:** open the FAMILIA screen (hold the right side of the time bar for 4 seconds;
  if the family set a secret number, type it), tap “Quitar la protección (liberar Device Owner)” (“Remove the protection (release Device Owner)”), type LIBERAR
  (“RELEASE”), and tap “Quitar la protección” (“Remove the protection”). When it is released, AbueloOS shows again the apps
  it had hidden (we have not tested this on a phone yet). After that you can uninstall AbueloOS like
  any app and put the screen lock back.
- **If that does not work:** factory-reset the phone from **recovery mode**, because
  AbueloOS does not allow it from Settings. How you get there changes by brand: usually you turn the phone off and turn it on
  while holding the power button and a volume button (search for “recovery mode” and your model's name). Inside, with
  the volume buttons choose “Wipe data / factory reset”. Everything is erased again.

### About freevibe

freevibe is still in development and has a lot of work left. The idea is that programming with AI should be within reach for everyone,
so any comment or suggestion is welcome: on its [issues](https://github.com/htsecurity/freevibe/issues) or on this project's.

## Layout

| Folder | What is in it |
| --- | --- |
| `android/` | AbueloOS (Java, no Gradle). `build.sh` compiles with aapt2/javac/d8 in seconds. |
| `ios/` | AbueloOS Familia for iPhone (SwiftUI, iOS 17). The project is generated with XcodeGen. |
| `familia-android/` | AbueloOS Familia for Android 8 or newer (Java, no Gradle, the same approach as `android/`). |
| `backend/supabase/migrations/` | Database schema (Supabase / Postgres). |
| `scripts/` | Prepare a phone over USB (`provision_phone.sh`), connect it to the cloud (`connect_cloud.sh`), and sign test orders (`remote_order.py`). |
| `docs/` | The project website (GitHub Pages), with the waitlist, the promo material, and the remote-control contract (`REMOTE_ORDERS.md`). |
| `AGENTS.md` | The install steps for a coding agent (Claude Code, freevibe…). |
| `backend/waitlist/` | The waitlist database, separate from the family's. See its `README.md`. |

## Build

**Android** (macOS with Homebrew):

```bash
brew install openjdk python pillow
brew install --cask android-commandlinetools android-platform-tools
export JAVA_HOME="$(brew --prefix openjdk)/libexec/openjdk.jdk/Contents/Home"
sdkmanager --licenses
sdkmanager "platforms;android-36" "build-tools;35.0.0"
bash android/build.sh
```

The first build creates your own signing key in `android/keystore/` and stores its password in `.env`.
Do not upload either of them, and keep them: updates have to be signed with the same key.

**Family app on Android** (with the same tools installed):

```bash
bash familia-android/build.sh
adb install familia-android/familia.apk
```

It has its own key in `familia-android/keystore/`, with the password in `familia-android/keystore/familia.pass`.
Keep that folder the same way you keep the other one.

**iPhone**:

```bash
brew install xcodegen
cd ios && xcodegen generate && open AbueloOSFamilia.xcodeproj
```

With no cloud, the app shows a sample family so you can try it.

## Prepare the phone

1. On a freshly reset phone, finish the welcome **without** a Google account (there must be 0 accounts).
2. Turn on developer options and USB debugging.
3. Plug it in over USB and run `bash scripts/provision_phone.sh`.

The script installs AbueloOS, makes it device owner, the default launcher, and the default phone app, and grants the permissions.
If you leave the official WhatsApp APK at `vendor/WhatsApp.apk`, it installs that too (check first that WhatsApp signed it).
AbueloOS blocks a factory reset from Settings. To remove it, see [How to undo it](#how-to-undo-it).

## Connect the cloud

1. Create a project on [Supabase](https://supabase.com). Choose a region in the European Union (for example, Frankfurt).
   Then run the migrations in `backend/supabase/migrations/` in order.
2. Add the lines from `.env.example` to `.env` and fill in the URL, the `anon` key, and the grandparent's id (for example `carmen`).
   If `.env` already exists, do not replace it: it holds your signing-key password.
3. With the phone on USB: `bash scripts/connect_cloud.sh`.
4. In the family app (iPhone or Android), tap the cloud at the top right and paste the same URL and key.
5. For remote control, link the app to their phone: on their phone, open the FAMILIA screen (hold
   the right side of the time bar for 4 seconds) and tap “Vincular la app de la familia” (“Link the family app”). A code appears:
   type it in the family app, under “Apps de su móvil” (“Apps on their phone”), and tap “Vincular” (“Link”).
   How it works: [docs/REMOTE_ORDERS.md](docs/REMOTE_ORDERS.md).
6. To see where the phone is, first ask the person who uses it. If they agree, on their phone open FAMILIA › «Ubicación»
   (“Location”) and tap «Compartir la ubicación con la familia…» (“Share the location with the family…”).

⚠️ Migration `002` is for **a single family**: anyone who has the `anon` key can read **and change** that family's data:
see the phone's last location, change contacts (including “answer by itself”), medicines, the secret
word, or turn off unknown-number blocking. Treat it like a password and do not put it on any website. Before using this with more than one family,
those rules have to be replaced with rules based on Supabase Auth.

Can't link the family app to their phone? Check that both use the same URL and the same key, and that
the phone has internet. If it still fails, open an [issue](https://github.com/htsecurity/movil-abuelos/issues/new/choose)
saying which phones you use and what you see on screen (do not paste the key, emails, or phone numbers).

## Privacy

- Family data goes only to the Supabase project you configure. There is no analytics.
  (The radio and WhatsApp do connect, of course, to their own servers.)
- Maps in the family app come from Apple Maps (iPhone) or OpenStreetMap (Android): when you look at them,
  that service learns which area of the map you are viewing. “Abrir en Mapas” (“Open in Maps”) hands their position to your phone's maps app.
- Location stays off until someone accepts it on the phone (FAMILIA › «Ubicación»), also with full protection. Without
  that yes it is neither used nor sent. Once accepted, it refreshes every 10 minutes and can be turned off at any time,
  there or with «Dejar de compartir» (“Stop sharing”) on the home screen. Help alerts never include it.
- PREGUNTAR listens only after you tap TOCA Y HABLA (“tap and speak”), using Android's speech recognizer: it uses the model
  on the phone itself if the Spanish pack is installed and, if not, Google's online recognizer.
  AbueloOS does not record or keep the audio.
- The weather sends an approximate position (the last known one, or home) to MET Norway (api.met.no);
  the CC BY credit is shown on the FAMILIA screen.
- The news downloads headlines from the RSS feeds of El Mundo, ABC, and Europa Press.
- “¿Dónde estoy?” (“Where am I?”) uses Android's Geocoder (on most phones Google resolves it, and Google receives the position).
- If it recognizes a phrase about a fall, feeling ill, being lost, or a scam, only the kind of alert is sent,
  and the family's database stores a fixed sentence, never their words.
- `.env`, the signing keys, and the family's photos are in `.gitignore`.

## License

MIT. See [LICENSE](LICENSE). The button artwork (`android/res_nano/`, `ios/Resources/`, `familia-android/res/`) is included under the same license,
except the icons in `familia-android/res/drawable/` listed in [familia-android/ICONS_NOTICE.txt](familia-android/ICONS_NOTICE.txt):
they come from AOSP and from Google's Material Design Icons, under the Apache 2.0 license.
The Atkinson Hyperlegible Next typeface (`android/res/font/`) is distributed under the SIL Open Font License 1.1:
see `android/res/raw/ofl_atkinson_hyperlegible_next.txt`.
The radio stations' logos are not included: they are their owners' trademarks, and the button shows the station's name.

<p align="center">
  <img src="https://api.star-history.com/svg?repos=htsecurity/movil-abuelos&type=Date" alt="Star history of htsecurity/movil-abuelos">
</p>
