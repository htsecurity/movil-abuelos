<p align="center">
  <a href="README.md">Español</a> |
  <strong>English</strong>
</p>

<p align="center">
  <img src="docs/banner.png" alt="AbueloOS: a phone your grandparents can actually use. Android for them, iPhone or Android for the family. Free and open source." width="100%">
</p>

<p align="center">
  <strong>Turn any Android 9+ phone into a simple phone your grandparents can actually use, free and open source.</strong>
</p>

<p align="center">
  <a href="https://github.com/htsecurity/movil-abuelos/stargazers"><img alt="Stars" src="https://img.shields.io/github/stars/htsecurity/movil-abuelos?style=for-the-badge&label=stars&color=ca8a04"></a>
  <a href="LICENSE"><img alt="MIT license" src="https://img.shields.io/github/license/htsecurity/movil-abuelos?style=for-the-badge&label=license&color=15803d"></a>
  <a href="https://github.com/htsecurity/movil-abuelos/releases/latest"><img alt="Latest release" src="https://img.shields.io/github/v/release/htsecurity/movil-abuelos?style=for-the-badge&label=release&color=1d4ed8"></a>
</p>

<p align="center">
  <a href="#build"><img alt="Their phone: Android 9 or newer" src="https://img.shields.io/badge/their%20phone-Android%209%2B-15803d?style=for-the-badge"></a>
  <a href="#build"><img alt="Family: iPhone on iOS 17, or Android 8" src="https://img.shields.io/badge/family-iPhone%20or%20Android-0369a1?style=for-the-badge"></a>
</p>

![AbueloOS on Android and AbueloOS Familia on iPhone](docs/capturas.jpg)

https://github.com/user-attachments/assets/cc6efa2a-49cb-4e83-a5f3-008a96c46759

<sub>One minute on how it works, with real screens and sample data. Original music. If it does not play: [download the video](docs/abueloos-promo.mp4).</sub>

AbueloOS turns an ordinary Android phone into a simple phone for an older person:
huge buttons with pictures, the family's faces along the top, and nothing they can break or reconfigure.
AbueloOS Familia (iPhone or Android) lets children and grandchildren see how they are and change settings from afar.

We built it, two brothers, and we released it free under the MIT license.

**Want it ready to hand over?** If you would rather not set it up yourself, join the
[waitlist for a phone we prepare](https://htsecurity.github.io/movil-abuelos/#lista) with your email or your phone number.
You pay nothing now. We contact you when it is ready, and you decide then. **Stuck setting it up?** Open an
[issue](https://github.com/htsecurity/movil-abuelos/issues/new/choose) and we will help. Issues are public:
do not put your email, your phone number, or your family's details in them.

The phone and both family apps are in Spanish. This file is the English guide.

## What it does

**On their phone (Android, AbueloOS)**

- A home screen with 3 family faces (one tap to call) and large buttons.
  On screen they read LLAMAR (call), FOTOS (photos), CÁMARA (camera), RADIO, WHATSAPP (if it is installed) and, if a slot is left, AYUDA (help: calls the first contact).
- A press that ignores a light brush: a button responds only to a real press (≥ 95 ms), with a click and a vibration.
- A full-screen phone with giant type; speakerphone when a call is answered.
- If a family member marked «answer by itself» calls, the phone announces them out loud and picks up.
- Optional blocking of unknown and hidden numbers, with «wait for the doctor» (3 hours with blocking off).
- Full-screen medicine reminders («¿Te la has tomado ya?» — have you taken it yet?), with a gentle reminder after a call.
- A two-button camera, with a 3× magnifier and a flashlight for small print.
- A four-station radio, one tap each.
- Automatic silence in places you mark (church, the doctor) and sound again on the way out.
- As device owner, it stops anyone changing the language, turning on airplane mode, uninstalling apps, or factory-resetting from Settings.

**On the family's phone (AbueloOS Familia, iPhone or Android)**

- Battery, whether they have already used the phone today and, if the phone allows it, where it is.
- Contacts and the order of the speed-dial faces.
- Medicines and the time of each one.
- The buttons on their home screen (radio, bank, WhatsApp), with a live preview.
- Calls: speakerphone, blocking unknown numbers, «wait for the doctor», and a secret word against scams.

Changes made in the family app reach their phone on the next sync (every 3 minutes).

![AbueloOS Familia on Android: status, contacts, medicines, and a live preview of their screen](docs/familia-android.jpg)

## Not a developer?

You can set it up with help from [freevibe](https://github.com/htsecurity/freevibe), an AI agent for the terminal
that runs on free models, with no account, no API key, and no card. Open it in this project's folder and ask, for example,
"help me build AbueloOS and set up my grandmother's phone". By default it asks permission before changing files or running commands.

freevibe is still in development and needs a lot of work. The idea is that programming with AI should be within reach for everyone,
so feedback is welcome: on its [issues](https://github.com/htsecurity/freevibe/issues) or on this project's.

## Layout

| Folder | What is in it |
| --- | --- |
| `android/` | AbueloOS (Java, no Gradle). `build.sh` compiles with aapt2/javac/d8 in seconds. |
| `ios/` | AbueloOS Familia for iPhone (SwiftUI, iOS 17). The Xcode project is generated with XcodeGen. |
| `familia-android/` | AbueloOS Familia for Android 8 or newer (Java, no Gradle, same approach as `android/`). |
| `backend/supabase/migrations/` | Database schema (Supabase / Postgres). |
| `scripts/` | Prepare a phone over USB (`provision_phone.sh`) and connect it to the cloud (`connect_cloud.sh`). |
| `docs/` | The project website (GitHub Pages), with the waitlist and the promo material. |
| `backend/waitlist/` | The waitlist database, separate from the family's. See its `README.md`. |

## Build

**Android** (macOS with Homebrew):

```bash
brew install openjdk python pillow
brew install --cask android-commandlinetools android-platform-tools
export JAVA_HOME="$(brew --prefix openjdk)/libexec/openjdk.jdk/Contents/Home"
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

## Set up the phone

1. On a freshly reset phone, finish the welcome **without** a Google account (there must be 0 accounts).
2. Turn on developer options and USB debugging.
3. Plug it in over USB and run `bash scripts/provision_phone.sh`.

The script installs AbueloOS, makes it device owner, the default launcher, and the default phone, and grants the permissions.
If you leave the official WhatsApp APK at `vendor/WhatsApp.apk`, it installs that too (check first that WhatsApp signed it).
AbueloOS blocks a factory reset from Settings. To remove it, factory-reset the phone from recovery mode.

## Connect the cloud

1. Create a project on [Supabase](https://supabase.com) and run the migrations in `backend/supabase/migrations/` in order.
2. Add the lines from `.env.example` to `.env` and fill in the URL, the `anon` key, and the grandparent's id (for example `carmen`).
   If `.env` already exists, do not replace it: it holds your signing-key password.
3. With the phone on USB: `bash scripts/connect_cloud.sh`.
4. In the family app (iPhone or Android), tap the cloud at the top right and paste the same URL and key.

⚠️ Migration `002` is for **a single family**: anyone who has the `anon` key can read **and change** that family's data.
They can see the phone's last location, change contacts (including «answer by itself»), medicines, the secret word,
or turn off unknown-number blocking. Treat the key like a password and do not put it on any website. Before using this with more than one family,
those rules have to be replaced with rules based on Supabase Auth.

Can't link the family app to their phone? Check that both use the same URL and the same key, and that
the phone has internet. If it still fails, open an [issue](https://github.com/htsecurity/movil-abuelos/issues/new/choose)
saying which phones you use and what you see on screen (do not paste the key, emails, or phone numbers).

## Privacy

- Family data goes only to the Supabase project you configure. There is no analytics.
  (The radio and WhatsApp do connect, of course, to their own servers.)
- Maps in the family app come from Apple Maps (iPhone) or OpenStreetMap (Android): when you look at them,
  that service learns which area of the map you are viewing. "Open in Maps" hands the position to your phone's maps app.
- Location is sent only if the phone has location permission; it refreshes every 10 minutes.
- `.env`, the signing keys, and the family's photos are in `.gitignore`.

## FAQ

### Is there an APK yet?

Not yet. The [latest release](https://github.com/htsecurity/movil-abuelos/releases/latest) (v0.1.0) is source only: no APK is attached. Today you build it on a computer, as described in [Build](#build). A ready-to-install APK is **coming soon**. If you would rather not set the phone up yourself, join the [waitlist for a phone we prepare](https://htsecurity.github.io/movil-abuelos/#lista). You pay nothing now, and you decide when we contact you.

It is not on Google Play or the App Store.

### Which phones does it support?

- **Theirs:** any Android 9 or newer, any brand. It does not run on iPhone. Setting it up means a factory reset, then finishing the welcome **without** a Google account.
- **The family's:** an iPhone with iOS 17 or newer, or Android 8 or newer. Internet is required to see their phone and change its settings.

### Is it free?

The software is. It is MIT licensed: you can use it, change it, and share it without paying. Building it yourself costs nothing. A phone we prepare, once that exists, will have a price. The waitlist charges nothing and commits you to nothing.

### How does the family manage it remotely?

With **AbueloOS Familia** (iPhone or Android). You connect their phone to a Supabase project of your own and, in the app, tap the cloud at the top right and paste the same URL and the same key. Changes arrive on the next sync, every 3 minutes: contacts and the order of the faces, medicines and their times, the buttons on their screen (radio, bank, WhatsApp) with a live preview, speakerphone, unknown-number blocking, «wait for the doctor», and the secret word.

The app shows the battery, whether they have already used the phone today and, if the phone has location permission, where it is. Location refreshes every 10 minutes. Several siblings can open the app at the same time, with that same URL and key. With no cloud, the app shows a sample family and does not change their phone.

The current database rules (migration `002`) cover **one family**. Anyone with the key can read and change that family's data, including the last location. Treat it like a password.

### Do I need to know how to program?

No. The steps in this README are written for a Mac with Homebrew. If you don't program, [freevibe](https://github.com/htsecurity/freevibe) can walk you through it in the terminal, or open an [issue](https://github.com/htsecurity/movil-abuelos/issues/new/choose) and we will help.

### Is the phone's screen in English?

No. Their phone and both family apps are in Spanish. This guide is the English translation of the README.

### Does WhatsApp come included?

The button shows up if WhatsApp is installed. While preparing the phone, the script can install it if you leave the official APK at `vendor/WhatsApp.apk`. We don't ship it: it belongs to WhatsApp, and you should check that they signed it.

### Can it be removed from their phone?

Not from Settings: AbueloOS blocks the factory reset there. Remove it by factory-resetting the phone from recovery mode.

### Where does the data go?

Only to the Supabase project you configure. There is no analytics. The radio and WhatsApp talk to their own servers. See [Privacy](#privacy) for the rest.

## Support the project

If AbueloOS is useful to you, or if you want another family to find it:

- **Star** the [repository](https://github.com/htsecurity/movil-abuelos/stargazers).
- **Follow us on X:** [@htsecuritydev](https://x.com/htsecuritydev).
- **Open an issue or a discussion.** The public place to ask, report a problem, or suggest a change today is an [issue](https://github.com/htsecurity/movil-abuelos/issues/new/choose). GitHub Discussions are not enabled on this repository yet. Issues are public: do not put your email, your phone number, or your family's details in one.

## License

MIT. See [LICENSE](LICENSE). The button artwork (`android/res_nano/`, `ios/Resources/`, `familia-android/res/`) is included under the same license.
The radio stations' logos are not included: they are their owners' trademarks, and the button shows the station's name.
