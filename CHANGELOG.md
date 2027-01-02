# Changelog

## Unreleased

### Added
- The Advanced animation now curls manga pages in horizontal, vertical and two-page modes (Settings > Reading > Page animation, choose Default to turn it off)
- Install all button for recommended extensions in manage extensions

### Changed
- Redesigned settings search and legacy navigation bar, and a new glide-and-fade back animation across screens
- Auto-update extensions can now be turned off (settings > extensions, on by default on GitHub)
- Bookmarked pages are saved on the device so the bookmarks page works offline and opening one shows the page right away
- Translating removes lettering more cleanly: only the strokes are erased, and plain white balloons are filled white (adapted from Yugen)
- Names imported from a tracker are listed in the Alternative titles card and have their own field in the editor, instead of sitting at the end of the description. Names the title already has are skipped
- A rating or type that a source writes into the description now shows in the rating badge and the type label instead

### Fixed
- Restoring an older backup before syncing with Google Drive overwriting newer progress (GitHub version only)
- Novel text getting clipped at the side in justified mode on some phones
- The Wrapped card on the About page cutting off its text

## 1.3.0 (2026-12-29)

TL;DR: Shoten Wrapped, your reading year in bold colour cards, translating only what is on the screen with a tap to flip between the translation and the original, updates that look after themselves, guided reading and a calmer tracker import.

### Added
- A Coverage needed slider under Remove combined text boxes: lower values remove more borderline combined boxes on the next detection
- An info button on Translation, Tracking, Secret space and Import from tracker
- Shoten Wrapped: a recap of your reading year in bold colour cards (time, counted up with remarks, chapters, your top title revealed out of a wall of covers, the chapter you reopened most, genres, comics against novels, daily rhythm, your best day and your reader type). Pull the About page down to open it, or tap the card on Explore through December. Hold any card to share it or save it as an image, and save the whole story as a video from the last card
- Search by hand in the Migrate extensions review: tap a title, also one with nothing found, and look it up under another name
- A ShotenSauce Discord invite in About, next to the DropSauce one
- Updates that look after themselves (GitHub version only): the app updates silently on Wi-Fi when you are not using it and extensions do too, with a redesigned update screen that shows live download progress and a What's new page after every update
- A Random button in Favourites that picks an unfinished title from your current tab (3-dot menu)
- Hold speech bubbles to zoom or try Guided reading from the reader menu. Floating controls for autoscroll, TTS and guided reading collapse with a swipe sideways, and autoscroll stays enabled but starts paused
- A Translate on screen button for the reader bar (turn it on in the bar settings) that translates only what is in view, so a webtoon does not have to be translated whole. Balloons cut by the screen's edge wait until you ask again
- Novel TTS can start reading from any sentence (reader menu), and its pill has a tap-to-jump button to change the reading position
- Blank page between chapters in the reader, plus a clearer chapter popup (settings > reader)
- Option to use your device's system font (settings > appearance > font)
- Open manga and novel links straight in the app (paste text with a link in search, share it, or tap it)
- Page swipe friction and new dock buttons in the reader (settings > reader)
- Alternative titles from extensions, shown in details and used in search
- A manga/novel filter in Favourites and History, and an option to remember filters after closing the app (settings > appearance)
- Licenses page in About, with the notices for the code the app uses
- Migrating a title takes its downloaded chapters to the new source, readable there right away
- A Chapters at once option for downloads (settings > downloads > speed and retries)
- Import your own TTF or OTF font for translations (settings > translation)
- Google Translate with no API key as a translation provider
- A small Japanese reader, Manga OCR CharSpot nano (7 MB, non-commercial licence), in the translation text recognition choices

### Changed
- The app lock and screenshot settings moved from Appearance to Privacy & Security
- Import from tracker files titles by release status (Ongoing, Completed, Hiatus, Canceled, Upcoming) or by type (Manga, Manhwa, Manhua, Novel), and you can pick the category for each
- The novel reader menu remembers the last tab you opened
- Redesigned chapters, pages and bookmarks sheet, with reversing also applying to Pages
- Redesigned downloads, bookmarks and storage pages, with Active and History tabs, continuing cancelled downloads and instant pause (6-title queue, 2 per extension)
- Discord status now goes through the Discord app on your phone, with no sign-in or account token (settings > services > Discord Rich Presence, needs an up-to-date Discord app). Activity name, elapsed time and two buttons with placeholders are on their own Discord page inside Services
- Novel plugins show chapter dates, support more filters and site logins, and refresh long chapter lists faster
- Crop pages removes borders more reliably, black ones too
- Marking a title completed on a tracker sets chapters read to the total
- Tablet and landscape layouts, with smoother side menu resizing and wide images filling two-page mode
- Translating is more accurate: the Translate button translates the whole chapter in one tap (tap again to stop) with a progress ring, tapping it switches the page between the translation and the original, holding it translates again, and only the balloons being translated shimmer. Text follows the real outline of round bubbles, trims to its box, splits a long word with a hyphen instead of shrinking, and stops at the balloon edge. Tall pages like a Webtoon are read in several parts, multi-line balloons are read in full, and white text on a dark balloon is found
- Full translations for all 22 languages
- Faster and lighter all round: jump anywhere in favourites, history and the feed, and recent chapters reopen without waiting
- Downloaded files keep spaces, symbols and non-English letters in their names
- Extension manager and stores redesigned with store icons, select all, a quick language dropdown, and failed extensions listed in global search
- Favourites and history show chapters read in compact mode, and the status in detailed mode
- Peeking mode shows the chapter name next to a Peeking badge in the reader
- Reversing the chapters now also reverses the Pages tab
- Tracker sync, tracker priority and title language moved from Services into Tracking options, and the trackers on the details page are grouped under a Tracking heading
- Importing from a tracker now also moves your reading progress to the chapter the tracker has, offers titles that could not be linked again on the next scan, picks the result you tap in "Search in sources" (a long press opens it first, and a title without chapters is refused), and can skip a title for good. "Search manually" searches every source right on the import screen, with the chapter count of each result
- The description no longer shows a white ripple, and a long press on it selects text with the usual handles and Copy menu instead of copying all of it
- Scrollbars only move when dragged instead of jumping on edge taps
- Eye health reminders include quick rest tips at the bottom
- The mascot is back on the empty Downloads, Bulk track and library search screens
- The alternative titles card on the details page folds like the description
- Translations are lettered in free comic fonts (Comic Neue and Patrick Hand SC) in place of the system font
- Redesigned categories, alternatives, settings search, the genre picker and the tracker link sheet, with matching top bars, menus and bottom sheets everywhere
- Android's backup to your Google account no longer includes tracker logins or the app lock (sign in again after restoring)
- Restoring a new backup turns off password-protected proxies (set up again in settings > storage & network > proxy)

### Removed
- Wide covers on the details page: every cover uses the same portrait frame
- The old downloads page with its per-page progress and speed, the download summary notification and the page it offered from 1DM, replaced by the redesigned one
- The Discord login and Smart Account Status, replaced by the status through the Discord app
- The "Pre-release versions" update option in About. Test builds from the Releases page are installed by hand
- The glossary and the Edit text option of the Translate menu; holding Translate no longer opens a menu

### Fixed
- Import from tracker keeps a title you searched for and picked yourself, also from a single source's full results and when you leave before it has loaded
- Migrating a title keeps its reading statistics, so Shoten Wrapped and Statistics no longer start over for it
- Downloading the first few chapters saving the whole title
- Chapters asking you to refresh the manga after an extension update
- "Add store" links on extension store websites not opening the app
- Going back from a search in the extension manager freezing the app
- Novels with # or % in the file name not opening
- Chapters hanging on mobile data, or when your DNS over HTTPS provider is down
- Cloudflare checks being slow, failing for no reason or closing the app
- Covers showing the on-device badge when no chapters are actually downloaded
- Extensions no longer fail to load on some builds with a "TypeReference" error
- Tracking a title on AniList no longer adds a "null" note to it, and notes an earlier version already filled with "null" are cleared the next time the title syncs
- The app no longer crashes when a home screen widget updates while you are in the secret space
- Favourites tabs no longer flash the default font for a moment when you switch tabs with a custom app font
- "Blur sensitive covers" now also blurs covers in the library, history, explore, search, updates feed, downloads picker, duplicates and the other lists that still showed them sharp
- The Static app icon is no longer larger in dark mode and now matches the size of the other icons
- Opening Extensions settings no longer crashes when a setting was saved with the wrong type, for example after restoring a backup
- Novel reader crashing when dragging the text selection handles
- Buggy extensions crashing the whole app, like during global search
- Downloads failing on captchas even after solving them, with no way to solve from there
- RTL layout glitches across Manage Extensions, toolbars and lists
- Swiping entries in Feed accidentally triggering pull-to-refresh
- One failed title or chapter no longer stops a whole bulk download
- The app lock is no longer skipped when quickly reopening the app or returning from recents
- The TTS pill is no longer missing in landscape and on tablets
- Notifications show the ShotenSauce logo instead of the DropSauce one
- The keyboard staying open after searching a source or Local storage
- Selected favourites getting deselected when rotating or resizing
- Kitsu sign-in details could open in another app
- Losing the whole CBZ if deleting a chapter failed
- Wrong pages or broken bookmarks after adding chapters to a single CBZ (if pages are already mixed up, delete the download and download it again)
- Downloaded novels showing the wrong text or chapter order after new chapters were inserted
- Incomplete backup files restoring only part of your library without telling you
- Linking a title to the wrong entry when switching trackers
- Titles missing from a tracker's list when it didn't answer (settings > services > your tracker)
- Guided reading buttons missing when opening a chapter you already loaded
- App closing on start when Android's WebView is turned off
- Web view going blank after unfolding the phone or switching theme
- Selection handles and highlight taps missing the word in novels
- Other small bug fixes

## 1.2.3 (2026-12-08)

TL;DR: Translate manga on the phone from the reader, a secret space that backs itself up, a Privacy & Security category, redesigned search, novel bookmarks and notes, and faster tracker import.

### Added
- Translate manga on the phone: a Translate button in the reader dock (turn it on in Reader dock settings) translates the page or the chapter in the background with a progress line on the reader dock, and each page is swapped in as soon as it is ready. Text is found and read on the device (the manga's language is detected for you) and translated by Gemini, OpenAI, DeepL, your own endpoint, or on the phone with Google ML Kit, which needs no key; names stay consistent through a glossary per manga and the previous page's lines. Translated pages are kept on the phone with a size limit, can be switched back to the original, corrected line by line, or started automatically when a chapter opens; sound effects can stay as drawn, and tall webtoon pages are cut and stitched back. Models download on first use, and text detection can use the AnimeText models
- A Privacy & Security settings category can hide the app in the recent apps list, show the app name instead of titles and covers in notifications, and clear history that has not been read for a chosen number of days
- The secret space can back itself up on its own every day, week or month into a folder you pick, locked with the password you set; it runs quietly when the app starts, with no notification, keeps the newest five and is set in the secret space settings
- Novels can bookmark a place inside a chapter from the reader's top bar; it is listed with the highlights and opens right there
- A highlight in a novel can carry a note, written from the selection menu or by tapping the highlight, and shown in the bookmarks list
- A novel can keep its own text size, line spacing and font, with an "Only for this novel" switch in the reader settings
- The chapter count in a tracker's sheet can be typed in by hand, up or down, by tapping it
- Turn a PDF into an EPUB to read it like a book, without pages
- Pick the title language for tracker results, defaulting to English
- Filter installed extensions by manga or novel
- Hold a favourite category tab to check that tab for new chapters
- Start over button in Link your library to cancel and reset a run

### Changed
- Mass migration scores each match by title and author, can copy instead of replace, choose what to carry over, search deeper, skip unsure matches, migrate or hide single entries in the review, save its setup as a preset, and keeps a report with retry and undo
- Downloads can wait while the battery is low and go on once it recovers, set in the download settings
- Fonts can be set per section (titles, body text, menus and buttons, the details title and description, the novel reader), each from your added fonts or the app font, in the font settings
- Import from trackers scans and adds in the background with a progress notification, and keeps the results to pick from after the app is closed
- Import from trackers can send each type (manga, manhwa, manhua, novel) to a category of its own, or create one named after the type
- Each author or studio name under a title can be tapped on its own to search for it
- Redesigned search and search results, with live search progress and swipeable manga/novels, and searching only favourites or history
- Faster app startup and lower background battery and CPU usage
- Faster reader page loading
- Faster library loading, downloads and backups
- Faster extension updates and catalog browsing
- Better novel formatting, with fewer unwanted jumps and your saved positions and highlights preserved
- Novel TTS button turns into a mini player with play, pause and skip
- Redesigned theme switcher with Black built in, plus faster, smoother switching
- Lighter, smoother scrolling across favourites, history, feed and explore
- Feed has one category popup, a manga/novel filter and an on-device filter
- Bolder, sharper header font on top bars, details, stats and hero screens
- Better touch feedback across covers, menus and buttons
- Bottom bar blur fades out cleanly at the end of lists
- Static app icon set as the default for everyone
- F-Droid build explains why Google sync is GitHub-only

### Fixed
- The Discord login is now stored encrypted and is no longer included in Android backups or device transfers. Presence that cannot start is shown in the Discord settings
- Send progress again no longer sends titles whose tracker is already up to date
- SFW only mode still showing titles from Mixed extensions
- Reader and pages list getting stuck reloading on short chapters between long ones
- Bulk tracking sometimes picking an unrelated title over exact matches
- Tapping a distant category tab in favourites skipping the swipe animation
- The app closing when a web view runs out of memory while solving a Cloudflare check or loading a page
- Filter chips in the chapters list using the wrong colors
- Top bar icons in settings taking a moment to update when switching screens

### Other
- Static app icon set as the default for everyone

## 1.2.2 (2026-12-02)

### Added
- Statistics can be filtered to comics or novels
- A novel chapter that won't load is read from another novel favourite with the same title, like comics already did
- The reading time left for a novel uses your own novel reading pace, and a longer default until you have some, instead of the comic average
- The secret space can delete itself without any notice after 5, 10 or 15 wrong PINs (off by default), set in the secret space settings
- A duress PIN opens an empty secret space and deletes the real one in the background, set in the secret space settings
- The secret space settings list the wrong PINs that were entered, and entering the space shows them first
- Inside the secret space you can switch the way in back to holding Incognito instead of the code in the search bar
- The secret space can be exported to one file locked with a password and imported back, for example on a new phone
- The secret space opens with a secret code typed in the search bar instead of holding Incognito; set it up by holding the app logo in About for two seconds until it plays the launch animation, then sending any search
- The secret space settings can change the secret code
- Import from trackers adds the titles of your AniList, MyAnimeList, Shikimori and Kitsu lists to favourites, laid out like Link your library: pick trackers, statuses and where they go, scan, tick, add; scanning again retries every title that is not in favourites yet

### Changed
- The PIN is typed on an on-screen keypad instead of the system keyboard
- Link your library matches titles the way Track untracked favourites did: alternative titles, look-alike spellings and a check that the type fits, with the closest entry first when nothing is clear, and it shares the tracker rate limit with the rest of the app

### Changed
- The secret space unlocks with the fingerprint by default when the device has one
- The secret space PIN is stored with PBKDF2 and a random salt, wrong tries lock the check for a growing time, and the PIN dialogs block screenshots; older PINs upgrade on the next correct entry
- Track untracked favourites in the tracking options is replaced by Link your library; "Send progress again" keeps the pass that sends every favourite's progress once more

### Fixed
- Bulk linking a large library sometimes hitting tracker rate limits
- Asking before a status changes now shows one dialog for all your trackers instead of one per tracker, so no tracker is left a chapter behind
- The secret space no longer asks you to create a PIN every time you enter; the PIN was lost because the app restarted before it was saved

## 1.2.1 (2026-12-02)

### Added

### Changed
- Redesigned favourites, with pinned titles, category counts you can hide, filter chips and drag to move
- Refreshed history to match favourites, with compact sections, a fold-all option and a simple date sort

### Fixed
- Covers blowing up for a moment when switching to a list layout
- The tracking sheet sometimes jumping to full screen when opened

## 1.2.0 (2026-11-27)


### Added
- Link your whole library to a tracker in one go, instead of one title at a time
- Unlinking a tracker can also remove the title from your list on its website
- Sync between trackers, shown once you are signed in to two or more: drag them into a priority order, and chapters, rating and status from the highest one that has them are copied to the other trackers a title is linked to when you open it; chapters only move forward
- Source lists have a "Hide read" switch next to "Hide duplicates" that leaves out titles you have already started reading
- Release calendar, opened from the Feed menu: a week of new chapters from your favourites, by the day each went up
- Source lists have a "Hide duplicates" switch, in the display sheet and in appearance settings, that leaves out titles already favourited from another source
- A chapter that will not load is read from another source with the same favourited title and chapter number; the switch is in reader settings
- Favourites: pull a category down to check all of its titles for new chapters
- Personal notes on a title, on their own screen: Markdown like Discord and Telegram (bold, italic, underline, strikethrough, spoilers, code, quotes, lists, checklists), `@ch12` mentions that open the reader, and a compact toolbar
- Title details show the type (Manga, Manhwa, Manhua, Webtoon...) in an info grid with rating, language and last update, and a card lists every alternative title
- Track untracked favourites can be run again any time: also search titles that need review again, or send progress for every favourite again
- Links in PDFs work: web links open in your browser and contents or footnote links jump to the right page
- Long-press text in a PDF to copy it, look it up in the dictionary or highlight it, and your highlights show up in your bookmarks (Android 15, or 12 to 14 with recent system updates)
- PDFs with a table of contents now show their real chapters, and you keep your place
- Search a PDF's text with the search button at the top of the reader, and the matches get marked on the page
- Track your reading on Comick, sign in from the services settings
- Hold a suggestion on Explore to make sure it never gets suggested again
- Fresh new Explore page: bigger shaped buttons, taller suggestions that loop around endlessly with the title on the cover, a new Manga/Novels switcher, pinned extensions up top, and a button right next to Manage to switch between chips, grid and list
- New Erza theme, a deep garnet red, at the end of the colour scheme list
- History got a refresh: tidier date sections (today, yesterday, this week, then by month) with how many you read in each, tap a section to fold it away and the app remembers (or open them all again from the ⋮ menu), and hold one to select everything in it

### Changed
- Tracker search results show the type, year and chapter count, so the right one's easy to spot
- Redesigned the updates feed, with last updated time, source filters and clearing read entries
- Pop-up messages always show above the nav bar now, and you can swipe them down to dismiss
- History's date sections are more compact, and you can fold them all at once too
- Migrating extensions keeps manga and novels apart, picks the match with most chapters and shows chapter differences
- Tracker covers on the title page and in the tracker sheet are blurred together with the title's own cover when "Blur sensitive covers" is on
- The duplicate icon on cards is white instead of orange
- Title details: the progress card shows when a title usually updates (a weekday or every few days, worked out from its latest chapter dates) on one line with the time left
- About has a "Pre-release versions" switch so the update check can also offer beta builds
- Linking a tracker by hand puts the entry that clearly matches the title first in the results
- Title details: tapping the release schedule on the progress card lists the newest chapters with their dates
- Tapping the duplicate chip on a grid card opens the favourite it matches; titles with different accents (e.g. é and e) now count as the same
- The duplicate chip on grid cards sits right above the title wherever the title is, so a long progress chip no longer pushes it down
- Title details: reading progress and the type share one card, with the type as a chip beside the chapter
- Tracker search tries look-alike spellings when a title finds nothing: curly quotes, backticks and fancy dashes become plain ones, then apostrophes are dropped, then every symbol becomes a space
- Google Drive sync is removed, with its settings entry, sign-in step in the welcome screen and Google Play Services dependency
- Import from tracker shows what each field is now against what the tracker has, preselects only real changes, applies them all one way (replace, append or fill), and lets you pick the cover quality
- Smart reading status has its own screen: choose when titles start, resume or re-read, and how finishing works, with an optional prompt before any change; "Sync progress from tracking services" moved to Services
- Title details redesigned: cover and title on top with the Favourite button under them, a progress card beside chapters and last update, genres inside the description card, and the Tracking card at the bottom
- Tracking options: the running "Track untracked favourites" pass has a Cancel button
- Import from tracker takes the largest cover the tracker has (AniList, Kitsu, Shikimori, MangaBaka, and Comick through its linked page) instead of a small one
- Descriptions you edit or import from a tracker show bold, italic, underline, strikethrough and links written in Markdown, the same styles an HTML description can show
- Import from tracker with Comick now brings alternative names, status, year, score and type, and also genres, authors and the adult flag through the MangaBaka or AniList page Comick links to; matching uses its other names
- Downloads stop retrying dead or forbidden links, spread retries out with a little randomness and check for free space before starting a chapter
- Bookmarks can be labelled with a colour and filtered by it
- Smart categories in Tracking options: bind each tracker status to a category and favourites move there when the status changes
- The library database is checked at start; a damaged one is set aside and replaced by the newest of the last three daily snapshots, with a notification
- Find duplicates in the Favourites menu lists titles you saved more than once and keeps the copy you choose
- Every backup and restore (local, Mihon import and export, scheduled, Telegram, onboarding) now runs in the background with a progress notification, a cancel button and a result notification; progress and cancel also show on the Backup screen, and only one runs at a time
- Title details: the chapter list button sits left of Continue in the bottom bar
- Title details: wide (panorama) covers keep their shape beside the title instead of being cropped to portrait; can be turned off in Appearance
- Title details take their accent colour from the cover (Appearance, Colours from the cover)
- New Time format setting in Appearance: follow the system, or force 12 or 24 hours (reader clock, statistics)
- Restoring a Mihon backup runs in the background with a progress notification and bar, and keeps going when you leave the screen; exporting to Mihon no longer stops either
- Tracking untracked favourites shows a progress bar on its screen, a visible notification and a result notification
- Telegram backups have their own frequency, separate from the device backup
- Needs review: a summary with the count and what to do, tracker filter chips, readable source names and tidier rows
- The app id is now com.rotatsulabs.shotensauce so it installs next to DropSauce; move your library with a backup and restore. The F-Droid build is gone
- The type of a tracked title also comes from AniList, MyAnimeList and Kitsu (country of origin or format), which is more reliable than a source's genres
- Chapter volumes from extensions ("Vol.2 Ch.10") are recognised, so the chapter list groups them by volume when every chapter names one
- Titles that an extension marks as fetch-once are no longer re-checked for new chapters, like in Mihon
- Extension titles keep their alternative titles, which also helps duplicate detection, search and tracker matching
- The type is no longer mixed into the genre chips
- Tracking settings moved to their own "Tracking options" screen with Progress and Actions sections, and Pause stale titles shows its number of days on the same row
- The tracker sync report is removed, since progress already follows your reading and refreshes
- Needs review is a full screen list with covers and full titles, grouped by tracker
- The chapters popup on a manga's page is a lighter colour and opens right under the cover or progress card
- PDFs stay sharp however far you zoom in
- Searching a book's text shows the results right in the search popup, with your words highlighted
- More sensitive tags like self-harm or nudity get the orange warning colour, and harmless ones like sister or scar don't anymore
- New Static app icon that never changes colour, for launchers that glitch with the themed ones
- MangaBaka's icon shows in colour in the trackers menu instead of a blank silhouette
- Option pickers across settings and the reader got the new expressive look, the picked one turns into a pill with a checkmark, and so do the filter chips in history
- The Expressive theme is now called Dynamic

### Fixed
- SFW only mode still showing titles from 18+ extensions in favourites, history, feed and suggestions
- Getting new chapter notifications way more often than the check frequency you picked
- Copy details on the crash popup copying nothing or crashing the app
- Other small bug fixes
- With the status bar hidden, bottom sheets no longer start at the top of the screen before sliding down
- Title details: the disc behind the pull-to-refresh indicator takes the colours of the page instead of the theme default
- Title details: the pull-to-refresh indicator follows the cover colour and slides back out of sight when you drag back up before letting go
- Check for updates reads the version from the release tag, so a release named "ShotenSauce 1.2.0" is no longer treated as older than 1.1.5
- Newer Keiyoushi extensions like MangaFire failing on a manga's page
- Wrong tracker ratings and statuses after restoring a Mihon backup
- Opening a chapter sometimes opening the one next to it
- Black text and icons in the Dynamic theme on some phones
- The crash report popping up on every start
- Up to four suggestion notifications at once
- Other small bug fixes

## 1.1.5 (2026-11-20)


### Added
- Smart reading status: a tracker title moves to Reading when you read it, comes back from On hold or Dropped, becomes Re-reading when you restart it and Completed at the last chapter (switch in Services)
- Tracker start and finish dates for AniList, MyAnimeList, Kitsu and MangaBaka
- Pause stale titles: Reading titles you have not opened for 30 to 180 days move to On hold (off by default)
- Tracker sync report in Services, with Sync all
- "Link all to nearest entry" in Needs review
- Blur sensitive covers: 18+ titles and the genres you pick are blurred, and holding a cover lets you peek
- Downloads redesign: Active, Failed and Completed tabs, filters, sorting, a menu on every row, queue reordering and a storage card
- Downloads can wait for the charger, retry failed pages with growing delays and use a speed per source
- Pick your own font (.ttf or .otf) in Settings > Appearance > Font
- Pick your app icon: default, mono, or one that matches your theme (settings > appearance)
- Search several genres at once, and add your own genre chips
- Up to 6 sections in the bottom bar
- Show only manga or only novels in Explore (just hold the tab)
- Sleep timer for text to speech
- Retry all failed downloads in one go
- Refreshing a comic also sends your progress to trackers that are behind
- The tracker sheet shows the score in the tracker's own scale next to the stars, and you can tap it to type an exact score

### Changed
- The app is now called ShotenSauce, and the Themed and Mono icons use the new logo
- Titles already in your favourites under another source get a duplicate icon and that source's logo on the cover
- Download settings are regrouped into Storage, Network and speed, and Speed and retries
- Frosted glass is removed
- More of the app is translated to Indonesian
- Synced with DropSauce 1.1.5
- PDFs open instantly, even huge ones, and don't take up extra space
- Genre search gives much better results, the same way Mihon does it
- Migrate any extension, not just broken ones, and choose where to look
- Alternatives finds a lot more matches
- Better on tablets and in landscape: chapters sit next to the details, and the continue button shows everywhere
- The favorite button is back to one simple tap

### Fixed
- Secret space no longer adds manga shortcuts to the launcher
- Restoring a Mihon backup no longer crashes
- Auto-track finds titles with quotes, backticks and other symbols
- Tracker messages in Services show in a dialog instead of a snackbar
- Kotatsu backups restore properly from around 90 sources like MangaDex, Webtoons and Asura
- Deleting one chapter of an imported folder no longer deletes the whole thing
- Folders with both comics and EPUBs now import both
- Search suggestions are back
- Plenty of download, reader and other small fixes

## 1.1.4 (2026-11-15)

This is a small update you can skip: it is mainly there to get the app onto F-Droid, with some small UI changes.

### Changed
- Redesigned the display options menu and the reader options menu for manga and novels
- Two page layout options moved to settings > reader, and now on by default
- Backups now include pinned sources, extension settings, saved filters, novel plugin settings and every manga's reader mode

### Fixed
- Bookmarking a page again after removing its bookmark failing with an error
- Random crash when the app was reopened in the background
- Backups missing source settings and chapters, and restores stopping early on a damaged entry
- Backups no longer carry device-only settings like storage folders or the Discord login

## 1.1.3 (2026-11-13)


### Added
- JPEG XL image support (fixes sources that use it, like Kagane)
- Quick add to default category button on the details page (hold it to change or disable)
- Option to split wide pages manually with a button instead of automatically (settings > reader > fit wide pages)
- Extensions per row option (settings > extensions)

### Changed
- Refreshed settings design with visual previews for theme, list layout, and reader mode
- Smooth fade transition when switching between light and dark theme
- Faster, lower-memory loading for AVIF and JPEG XL pages
- Pull to refresh in extensions now fully reloads the list
- Sort order and chapter sort menus are now submenus
- Smoother description expand and collapse animation on the details page
- Outlined popups

### Fixed
- Excluded genres showing up in suggestions
- OLED dark mode backgrounds
- EPUB dictionary popup not expanding or scrolling properly
- Other small bug fixes
