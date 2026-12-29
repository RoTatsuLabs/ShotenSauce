<p align="center">
  <img src="assets/app-icon-dark.svg" alt="ShotenSauce app icon" width="96" />
</p>

<h1 align="center">ShotenSauce</h1>

<p align="center">
  A fast, modern manga and novel reader for Android, built with Material 3 Expressive.<br>
  Works with Mihon and LNReader extensions.
</p>

<p align="center">
  <a href="https://github.com/RoTatsuLabs/ShotenSauce/releases/latest"><img alt="Latest release" src="https://img.shields.io/github/v/release/RoTatsuLabs/ShotenSauce?style=for-the-badge&logo=github&label=latest"></a>
  <a href="https://github.com/RoTatsuLabs/ShotenSauce/releases"><img alt="Total downloads" src="https://img.shields.io/github/downloads/RoTatsuLabs/ShotenSauce/total?style=for-the-badge&logo=github&label=downloads"></a>
  <a href="LICENSE"><img alt="GPLv3 license" src="https://img.shields.io/github/license/RoTatsuLabs/ShotenSauce?style=for-the-badge"></a>
</p>

<p align="center">
  <a href="https://developer.android.com/"><img alt="Android 8.0+" src="https://img.shields.io/badge/Android-8.0%2B-3DDC84?style=for-the-badge&logo=android&logoColor=white"></a>
  <a href="https://kotlinlang.org/"><img alt="Kotlin" src="https://img.shields.io/github/languages/top/RoTatsuLabs/ShotenSauce?style=for-the-badge&logo=kotlin&logoColor=white"></a>
  <a href="https://developer.android.com/compose"><img alt="Jetpack Compose" src="https://img.shields.io/badge/Jetpack%20Compose-4285F4?style=for-the-badge&logo=jetpackcompose&logoColor=white"></a>
  <a href="https://m3.material.io/"><img alt="Material 3 Expressive" src="https://img.shields.io/badge/Material%203-Expressive-6750A4?style=for-the-badge&logo=materialdesign&logoColor=white"></a>
</p>

<p align="center">
  <a href="https://github.com/RoTatsuLabs/ShotenSauce/releases/latest"><strong>Download</strong></a>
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
  <a href="#project-structure">Structure</a> ·
  <a href="#credits">Credits</a>
</p>

---

## About

ShotenSauce is a free, open-source reader for manga, webtoons and novels on Android. It aims to feel quick and clean while still packing in a lot of features.

It is a personal fork of [DropSauce](https://github.com/HuzaifaKhalid1311/DropSauce), built for my own use and shared as is. It takes no issues or pull requests, and comes with no support, no guarantees and no promise of updates or fixes.

> [!NOTE]
> This app code is mostly written with AI assistance (Claude), directed and reviewed by me. If you are not comfortable with that, this project may not be for you.

## Highlights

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
<summary><strong>Features</strong></summary>

- Manga, webtoon and novel reader with configurable behavior, haptics and zoom gestures.
- Offline EPUB import, and PDF import that turns PDFs into readable CBZ chapters.
- Native sources, LNReader JS plugins, and Mihon and Tsundoku APK extensions.
- Favourites with categories, history, bookmarks with colour labels, reading stats, and a find-duplicates tool.
- Tracking with Shikimori, AniList, MyAnimeList, Kitsu and MangaBaka, with tracker import to fill a title's covers, titles, descriptions and genres field by field.
- Auto-track: favourites are tracked on every tracker you use together with your reading progress. Uncertain matches wait for your review.
- Smart categories: when a title's status changes on a tracker, it moves to the category you bound to that status.
- Downloads with Active and History tabs, drag to reorder, parallel pages and chapters, charging-only mode, smart retries, and download-ahead while you read.
- Mass migration between sources: matches scored by title and author, copy or replace, downloaded chapters that move with the title, review with undo, retry and saved presets.
- Local and scheduled backups, Telegram backups with selectable contents, and Kotatsu and Mihon backup restore. Every backup and restore runs with a progress notification and a cancel button.
- Material 3 Expressive details page with colours taken from the cover, custom fonts (`.ttf` or `.otf`), and home screen widgets.
- Secret space (hidden library, history, bookmarks and downloads behind a PIN or fingerprint) and app lock.
- Manga translation on the phone: a reader dock button translates the chapter or the current page in the background, with a progress line on the reader dock, and each page is swapped in as soon as it is ready. Text is found and read on the device, translated by the provider you choose (Gemini, OpenAI, DeepL, your own endpoint, Google Translate with no key, or Google ML Kit on the phone) and painted back over cleaned pages. Translated pages are kept on the phone with a size limit; and the original can be shown again. Models download on first use, and you can letter translations in your own TTF or OTF font.
- Blurred 18+ titles and genres you pick, everywhere. Hold a cover to peek.
- In-app updates, with APKs also published on GitHub Releases.

</details>

The full list of changes is in the [changelog](CHANGELOG.md).

## Install

1. Open the [latest release](https://github.com/RoTatsuLabs/ShotenSauce/releases/latest).
2. Download the newest `ShotenSauce` APK.
3. Install it on a device running Android 8.0 or newer.
4. Add a source or extension repository, then start reading.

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

## Star history

<a href="https://www.star-history.com/?repos=rotatsulabs%2Fshotensauce&type=date&releases=&legend=bottom-right">
 <picture>
   <source media="(prefers-color-scheme: dark)" srcset="https://api.star-history.com/chart?repos=rotatsulabs/shotensauce&type=date&theme=dark&legend=bottom-right" />
   <source media="(prefers-color-scheme: light)" srcset="https://api.star-history.com/chart?repos=rotatsulabs/shotensauce&type=date&legend=bottom-right" />
   <img alt="Star History Chart" src="https://api.star-history.com/chart?repos=rotatsulabs/shotensauce&type=date&legend=bottom-right" />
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
