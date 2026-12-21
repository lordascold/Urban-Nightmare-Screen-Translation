<div align="center">
  <img src="docs/assets/urban_nightmare_icon.jpg" width="160" height="160" alt="Urban Nightmare" />

# Urban Nightmare

**_Limbus Company_ story translations on Android, drawn right over the game's own text.**

<sub>**English** · [Русский](README.ru.md) · [Español](README.es.md) · [简体中文](README.zh-CN.md)</sub>

[Download the APK](../../releases/latest) · [Installation](#installation) · [What gets translated](#what-gets-translated)
</div>

Urban Nightmare reads the game screen and paints the translation over the English text, in the same place, colour and nearly the same size, so it looks like a built-in localization. It works with any community localization pack from the shared catalog (Russian, Spanish, Chinese, French and others). The game files are never touched; no root and no modified client.

## What gets translated

- **Story:** Cantos, Intervallos and Identity stories — dialogue, narration, speaker names, their titles and location captions.
- **Canto 10 RPG section:** the bottom dialogue window and speech bubbles over the map.
- **Dante's Notes:** the topic list and the note pages.
- **Story log.**

Main menu, battle, skills, items, event screens and lines with numbers are left as the game shows them.

## How it works

1. An accessibility service (Android 11+) captures the game window. Screenshots never leave the phone.
2. ML Kit recognises the English text on the device.
3. Each line is matched against the game's English text; its place in the localization files gives the translated line from the installed pack.
4. The English is covered with a patch matching the background, and the translation is drawn on top.

New chapters need no app update:
- the English reference refreshes itself from GitHub every 6 hours;
- a new version of the active translation pack is installed automatically.

## Installation

1. Download `UrbanNightmare-<version>.apk` from [Releases](../../releases/latest) and install it. If Play Protect warns you, tap "More details" → "Install anyway".
2. Open **Urban Nightmare** → **Library** → pick a pack in your language → **Install** → **Set active**.
3. Tap **"Play translated"**. The first time, the app asks you to turn on the **Urban Nightmare** service under Accessibility.
   - If the switch is greyed out: Android Settings → Apps → **Urban Nightmare** → ⋮ → "Allow restricted settings".
4. Tap "Play translated" again; the game starts. On the first run the service needs about a minute to prepare the English reference.

Requirements: Android 11 or newer, arm64. Works best on Android 14+; on 11–13 the translation blinks briefly while the screen is re-read.

## Building

JDK 21 and the Android SDK (platform 36.1, build-tools 36.1.0).

```bash
./gradlew assembleDebug testDebugUnitTest
# release signing comes from the environment
KEYSTORE_FILE=... KEYSTORE_PASSWORD=... KEY_ALIAS=... KEY_PASSWORD=... ./gradlew assembleRelease
```

The in-place translation lives in `app/src/main/java/com/kimght/limbusscreentranslator/seamless/`. The bundled English reference is built by `scripts/build_en_reference.py`.

## Credits and licenses

- Based on [kimght/LimbusScreenTranslator](https://github.com/kimght/LimbusScreenTranslator) (GPL-3.0). This is a derivative work and is distributed under the same GPL-3.0 license (see [LICENSE](LICENSE)). The original README is kept in [docs/readme/upstream_en.md](docs/readme/upstream_en.md).
- Translations are not bundled. They are downloaded from community packs through the [Limbus Localization Manager](https://github.com/kimght/LimbusLocalizationManager) catalog and belong to their authors under their own licenses (for example [kimght/LimbusCompanyRuMTL](https://github.com/kimght/LimbusCompanyRuMTL), CC BY-NC-SA 4.0).
- English reference: [x1bViolet/Limbus-Localization-Files](https://github.com/x1bViolet/Limbus-Localization-Files), branch English. It is only used to recognise the line on screen and is never shown to the player.
- *Limbus Company* and its text are © Project Moon. This is an unofficial fan project, not affiliated with Project Moon.
- Text recognition: Google ML Kit.

---

<sub>Made with some help from an AI (Claude by Anthropic).</sub>
