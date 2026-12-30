<p align="center">
  <img src="assets/app-icon-dark.svg" alt="ShotenSauce app icon" width="96" />
</p>

<h1 align="center">ShotenSauce</h1>

<p align="center">
  A manga, webtoon and novel reader for Android, built with Material 3 Expressive.
</p>

<p align="center">
  <a href="https://github.com/ShotenLabs/ShotenSauce/releases/latest"><img alt="Release" src="https://img.shields.io/github/v/release/ShotenLabs/ShotenSauce?label=release&color=6750A4"></a>
  <a href="https://github.com/ShotenLabs/ShotenSauce/releases"><img alt="Downloads" src="https://img.shields.io/github/downloads/ShotenLabs/ShotenSauce/total?label=downloads&color=6750A4"></a>
  <a href="https://github.com/ShotenLabs/ShotenSauce/actions/workflows/quality.yml"><img alt="Code Quality" src="https://github.com/ShotenLabs/ShotenSauce/actions/workflows/quality.yml/badge.svg"></a>
  <a href="LICENSE"><img alt="License: GPL v3" src="https://img.shields.io/badge/license-GPLv3-FF4F87.svg"></a>
  <img alt="Android 8.0+" src="https://img.shields.io/badge/Android-8.0%2B-3DDC84?logo=android&logoColor=white">
  <img alt="Kotlin" src="https://img.shields.io/badge/Kotlin-7F52FF?logo=kotlin&logoColor=white">
  <img alt="Jetpack Compose" src="https://img.shields.io/badge/Jetpack%20Compose-4285F4?logo=jetpackcompose&logoColor=white">
</p>

<p align="center">
  <a href="https://github.com/ShotenLabs/ShotenSauce/releases/latest"><strong>Download</strong></a>
  &nbsp;·&nbsp;
  <a href="CHANGELOG.md"><strong>Changelog</strong></a>
  &nbsp;·&nbsp;
  <a href="https://github.com/HuzaifaKhalid1311/DropSauce"><strong>Upstream</strong></a>
</p>

<p align="center">
  <a href="#about">About</a> ·
  <a href="#features">Features</a> ·
  <a href="#install">Install</a> ·
  <a href="#faq">FAQ</a> ·
  <a href="#building-from-source">Build</a> ·
  <a href="#project-structure">Structure</a> ·
  <a href="#translations">Translations</a> ·
  <a href="#credits">Credits</a>
</p>

---

## About

ShotenSauce is a free, open-source reader for manga, webtoons and novels on Android. It reads from Mihon, Tsundoku and LNReader sources you add yourself, translates manga on the phone and keeps your trackers in step with what you read.

It is a personal fork of [DropSauce](https://github.com/HuzaifaKhalid1311/DropSauce), built for my own use and shared as is. It takes no issues or pull requests, and comes with no support, no guarantees and no promise of updates or fixes.

> [!NOTE]
> This app's code is written with help from AI (Claude). If you are not comfortable with that, this project may not be for you.

## Features

- **Reader:** manga, webtoons and novels, with guided reading, text-to-speech and offline EPUB and PDF import.
- **Sources:** native sources, LNReader JS plugins, and Mihon and Tsundoku APK extensions.
- **Manga translation:** pages are read on the phone, translated by the provider you choose and painted back.
- **Tracking:** AniList, MyAnimeList, Kitsu, Shikimori and MangaBaka, with auto-track and smart categories.
- **Library:** categories, history, bookmarks, statistics, Shoten Wrapped and a secret space.
- **Downloads and backups:** a reorderable queue, mass migration between sources, and local, scheduled and Telegram backups.

<p align="center">
  <img src="assets/main_favorites-preview.webp" alt="ShotenSauce favorites screen" width="31%" />
  <img src="assets/feed-preview.webp" alt="ShotenSauce feed screen" width="31%" />
  <img src="assets/settings-preview.webp" alt="ShotenSauce settings screen" width="31%" />
  <img src="assets/explore-preview.webp" alt="ShotenSauce explore screen" width="31%" />
  <img src="assets/manga_details_page-preview.webp" alt="ShotenSauce details screen" width="31%" />
  <img src="assets/chapters_list-preview.webp" alt="ShotenSauce chapter list" width="31%" />
  <img src="assets/paged_reading_ui-preview.webp" alt="ShotenSauce manga reading screen" width="31%" />
  <img src="assets/reading_ui-preview.webp" alt="ShotenSauce manhwa reading screen" width="31%" />
  <img src="assets/novel_reading_ui-preview.webp" alt="ShotenSauce novel reading screen" width="31%" />
</p>

<details>
<summary><strong>All features</strong></summary>

### Reading

- Configurable reader behaviour, haptics and zoom gestures.
- Hold a speech bubble to zoom, or use guided reading.
- Novel text-to-speech that can start from any sentence.
- Offline EPUB import, and PDF import that turns PDFs into CBZ chapters.
- Custom fonts (`.ttf` or `.otf`).

### Translation

- The whole chapter in one tap, or only what is on the screen.
- Text is found and read on the device.
- Translation by Gemini, OpenAI, DeepL, your own endpoint, Google Translate with no key, or Google ML Kit on the phone.
- Translated pages are kept on the phone with a size limit, and you can switch back to the original.
- Models download on first use. You can letter translations in your own font.

### Library

- Favourites with categories and a manga or novel filter.
- History, bookmarks with colour labels, reading statistics and a find-duplicates tool.
- Shoten Wrapped, a recap of your reading year that you can share or save as a video.
- Secret space behind a PIN or fingerprint, and app lock.
- Blurred covers for 18+ titles and genres you pick.

### Tracking

- Auto-track for favourites, with uncertain matches held for your review.
- Smart categories that follow a title's status on a tracker.
- Tracker import that fills covers, titles, descriptions and genres field by field.
- Discord status through the Discord app on your phone.

### Downloads, migration and backups

- Active and History tabs, drag to reorder, parallel pages and chapters, charging-only mode, smart retries and download-ahead.
- Mass migration with matches scored by title and author, downloaded chapters that move with the title, and undo.
- Local, scheduled and Telegram backups, and Kotatsu and Mihon backup restore.

### App

- Material 3 Expressive, with colours taken from the cover on the details page.
- Home screen widgets and tablet layouts.
- In-app updates.

</details>

The full list of changes is in the [changelog](CHANGELOG.md). Features on `main` can be newer than the latest release.

## Install

1. Open the [latest release](https://github.com/ShotenLabs/ShotenSauce/releases/latest).
2. Download the APK that matches your device.
3. Install it on a device running Android 8.0 or newer.
4. Add a source or extension repository, then start reading.

| APK | For |
| --- | --- |
| `arm64-v8a` | Most phones and tablets |
| `armeabi-v7a` | Older 32-bit ARM devices |
| `x86_64` | 64-bit x86 devices and emulators |
| `x86` | 32-bit x86 devices and emulators |
| `universal` | All four architectures, larger download |

Android may ask you to allow installs from your browser or file manager. That is normal for APKs downloaded outside the Play Store.

## FAQ

<details>
<summary><strong>Does ShotenSauce include manga or novels?</strong></summary>

No. There is no built-in content. Sources come from external libraries, JS plugins or repositories that you add yourself.

</details>

<details>
<summary><strong>Is it free?</strong></summary>

Yes. ShotenSauce is free and open source under the GPLv3 license.

</details>

<details>
<summary><strong>How do updates work?</strong></summary>

Update from inside the app, or install the latest APK from the Releases page.

</details>

<details>
<summary><strong>Can I move over from Kotatsu, DropSauce or Mihon?</strong></summary>

Yes. Restore a Kotatsu or Mihon backup from the Backup screen.

</details>

## Building from source

You need JDK 25 and the Android SDK with the NDK version set in `app/build.gradle`. The JPEG XL decoder builds from the libjxl submodule, so fetch it first:

```sh
bash .github/scripts/setup-native.sh
./gradlew testGithubDebugUnitTest
./gradlew assembleGithubDebug
```

Add `-PabiOnly=arm64-v8a` to build a single architecture.

## Project structure

```plaintext
app/src/main/
├── kotlin/org/koitharu/kotatsu/
│   ├── core/          # Database, network, parser, preferences, UI and utilities
│   ├── main/          # App entry points and main screens
│   ├── reader/        # Manga and novel reader
│   ├── details/       # Title details, chapters and metadata
│   ├── explore/       # Browse and discovery
│   ├── search/        # Search, with a Manga/Novel toggle
│   ├── favourites/    # Favourites, categories and duplicates
│   ├── bookmarks/     # Bookmarks and colour labels
│   ├── history/       # Reading history and progress
│   ├── download/      # Offline downloads and queue
│   ├── extensions/    # Extension browsing, JS plugins, APK extensions
│   ├── lnreader/      # LNReader JS plugin integration
│   ├── mihon/         # Mihon and Tsundoku extension integration
│   ├── backup/        # Backup and restore
│   ├── scrobbling/    # Tracker services, auto-track and smart categories
│   ├── tracker/       # New chapter checks
│   ├── stats/         # Reading statistics
│   ├── secret/        # Secret space
│   ├── widget/        # Home screen widgets
│   └── settings/      # Settings screens
└── res/
    ├── drawable*/     # Icons and backgrounds
    ├── layout*/       # XML layouts
    ├── values*/       # Strings, colors, themes and translations
    └── xml/           # Android XML configuration
```

## Translations

ShotenSauce is available in English and 22 other languages. To improve a translation, edit `strings.xml` in the matching `app/src/main/res/values-*` folder.

## Star history

<a href="https://www.star-history.com/?repos=shotenlabs%2Fshotensauce&type=date&releases=&legend=bottom-right">
 <picture>
   <source media="(prefers-color-scheme: dark)" srcset="https://api.star-history.com/chart?repos=shotenlabs/shotensauce&type=date&theme=dark&legend=bottom-right" />
   <source media="(prefers-color-scheme: light)" srcset="https://api.star-history.com/chart?repos=shotenlabs/shotensauce&type=date&legend=bottom-right" />
   <img alt="ShotenSauce star history chart" src="https://api.star-history.com/chart?repos=shotenlabs/shotensauce&type=date&legend=bottom-right" />
 </picture>
</a>

## Credits

ShotenSauce is a fork of [DropSauce](https://github.com/HuzaifaKhalid1311/DropSauce) by HuzaifaKhalid1311, and exists because of the open-source Android manga reader community. Thanks to the developers of [Kotatsu](https://github.com/KotatsuApp/Kotatsu), [LNReader](https://github.com/LNReader/lnreader) and [Mihon](https://github.com/mihonapp/mihon) for the ideas, code and source ecosystem behind it.

These projects also inspired features. They were written for this app, and their code is not copied from them.

- [Hyoukan](https://github.com/PineappleTwilight/hyoukan): smart categories bound to tracker status, bookmark colours with a colour filter, Find duplicates, and the database integrity check with rolling snapshots
- [AniZen](https://github.com/salmanbappi/AniZen): a sturdier downloader, with no retries on dead links, retry jitter and a free-space check

The manga translation engine is a port of [Lemon MTL](https://github.com/finnuen/LemonMTL) by finnuen (Apache-2.0), itself a fork of [Koharu](https://github.com/mayocream/koharu). Its code is included here with its notices; see [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md), which also lists the models and their licences.

## License

[![GNU GPLv3 Image](https://www.gnu.org/graphics/gplv3-127x51.png)](http://www.gnu.org/licenses/gpl-3.0.en.html)

All programs from the ShotenSauce project (a fork of DropSauce) are free, open-source programs under the GPL license. You may copy, distribute and modify the software as long as you keep track of changes and dates in the source files. Any modification of the software, including code licensed under the GPL (via a compiler), must also be provided under the GPL license.

Some of the code comes from other projects and stays under their own licenses. The full texts are in [`app/src/main/assets/licenses`](app/src/main/assets/licenses) and in the app under settings > about > licenses.

**[Mihon](https://github.com/mihonapp/mihon)**, [Apache License 2.0](app/src/main/assets/licenses/apache-2.0.txt)

Copyright © 2015 Javier Tomás<br>
Copyright © 2024 Mihon Open Source Project

This covers [`eu/kanade/tachiyomi`](app/src/main/kotlin/eu/kanade/tachiyomi), [`tachiyomi`](app/src/main/kotlin/tachiyomi), the [Shizuku installer](app/src/main/kotlin/org/koitharu/kotatsu/extensions/install/shizuku) (which also has MIT code, Copyright © 2024 Zachary Wander) and parts of [`MihonExtensionLoader.kt`](app/src/main/kotlin/org/koitharu/kotatsu/mihon/MihonExtensionLoader.kt). Files changed for DropSauce say so at the top.

**Others:** [LNReader](app/src/main/assets/licenses/lnreader.txt) (MIT), [novel plugin libraries](app/src/main/assets/licenses/lnreader-libs.txt) (MIT, BSD, ISC), [libjxl](app/src/main/assets/licenses/libjxl.txt) (BSD, MIT), [Google Sans Flex](app/src/main/assets/licenses/google-sans-flex.txt) (OFL 1.1), [Material Symbols](app/src/main/assets/licenses/google.txt) (Apache 2.0).

## Disclaimer

The developers of this application have no affiliation with the content providers available through it. Any content comes from external libraries added or imported by users; the application itself includes no built-in content.
