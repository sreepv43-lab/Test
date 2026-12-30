# CLAUDE.md

This file provides guidance for AI assistants (Claude and others) working in this repository.

## Project Overview

- **Repository:** sreepv43-lab/Test
- **App:** StreamHub, an Android TV + tablet app compatible with Stremio addons, with downloads to any connected drive
- **Stack:** Kotlin 2.0, Jetpack Compose (Material 3), Media3 ExoPlayer, OkHttp, kotlinx.serialization, Coil, libtorrent4j (built-in torrent engine)
- **Build:** Gradle (wrapper 8.11.1), AGP 8.7, compileSdk/targetSdk 35, minSdk 23, single `:app` module

## Repository Structure

```
/
├── CLAUDE.md
├── README.md
├── .github/workflows/android.yml   # CI: unit tests + debug/release APKs
└── app/src/
    ├── main/java/io/github/sreepv43/streamhub/
    │   ├── addon/      # Stremio protocol (pure Kotlin + AddonRepository), StreamRanking, Episodes, AddonCatalog
    │   ├── data/       # Settings, WatchHistory, Library (My List), IntroMemory, CrashReports, HomeCache, WatchNext (TV home screen row)
    │   ├── download/   # Downloader, DownloadService, DownloadStorage (SAF + volumes)
    │   ├── media/      # Media page's library: MediaNames (file name -> title), MediaScan, MediaCatalog (rows), MediaLibrary (scans + metadata)
    │   ├── player/     # PlayerActivity (Media3: up next, skip intro, subtitle options), SubtitleShift, SeekSteps (accelerated rewind/forward), AudioOutput (passthrough, FFmpeg audio)
    │   ├── sync/       # StremioImport (one-time account copy), ImdbImport + ImdbList (IMDb lists into My List), Trakt (device login + sync), SyncIds
    │   ├── torrent/    # TorrentEngine (libtorrent4j), TorrentHttpServer (local HTTP), TorrentLinks
    │   ├── update/     # UpdateCheck (pure) + Updater (GitHub releases -> APK install)
    │   └── ui/         # TvShell (side menu + TV focus), AppRoot (NavHost), screens, components
    └── test/           # JVM unit tests (protocol, URLs, file names, torrent engine end-to-end)
                        # + Robolectric Compose tests driving the UI with remote key presses (ui/)
server/                 # StreamHub Server (separate plain-JVM Gradle build: ./gradlew -p server test distZip)
    └── src/main/kotlin/…/server/  # Downloads (libtorrent jobs, resume, storage checks), Library (finished
                                   # downloads + scanned files, ReleaseName parsing), Api (pairing, JSON, /media
                                   # with byte ranges), StreamHubServer, Main/Natives (unpacks the platform's libtorrent)
desktop/                # StreamHub for Windows (separate Compose Multiplatform build: ./gradlew -p desktop test installDist)
    └── src/main/kotlin/  # android/ + androidx/ (stand-ins for the few Android classes the app uses),
                          # streamhub/ (Main, Mpv, PlayerDesktop + PlayerScreen, *Desktop.kt counterparts)
```

Conventions:
- Windows version: `desktop/` compiles the app's own sources (`../app/src/main/java`) except the files in `androidOnly` (its `build.gradle.kts`), each of which has a counterpart with the same package and names in `desktop/src/main/kotlin/streamhub/`. So shared files may only use Android classes that have a stand-in in `desktop/src/main/kotlin/android*`; when a shared file needs a new one, add the stand-in (or move the Android part to an excluded file), and run `./gradlew -p desktop compileKotlin` (works without the Android SDK, so it also checks shared code locally). `DEVICE` ("TV" / "PC") is for texts. The player is libmpv through JNA (`Mpv.kt`) drawing into a borderless window of its own (Compose's full screen keeps the title bar on Windows), with the shared `PlayerHud` in a see-through window on top (`PlayerScreen.kt`, `PlayerWindows`: a `ComposePanel` rendering through Swing that never takes the focus, keys are forwarded to it; both windows are reused, never disposed); `PlayerSession` mirrors `PlayerActivity`, so change player behaviour in both. mpv must be closed before its canvas goes away (`Mpv.close` waits). `-Dstreamhub.mpv="vo=x11 ao=null"` and `-Dskiko.renderApi=SOFTWARE` make it run under Xvfb. CI (`desktop-windows`) downloads a pinned libmpv (name + SHA-256 in the workflow), starts the program and plays `testfilm.mkv` (`packaging/check.ps1`, screenshots in the `streamhub-windows-check` artifact: look at them after player changes), then builds `streamhub-windows.exe` (per-user, fixed upgrade UUID) and installs it twice (`check-installer.ps1`). Data lives in `%LOCALAPPDATA%\StreamHub Data`, never in the install folder `%LOCALAPPDATA%\StreamHub`; `UpdaterDesktop.kt` updates from it.
- Keep `addon/Models.kt`, `AddonUrls.kt`, `StreamResolver.kt`, `StreamRanking.kt`, `StreamAudio.kt`, `StreamFacts.kt`, `Episodes.kt`, `AddonClient.kt`, `download/FileNames.kt`, `player/SubtitleShift.kt`, `player/SeekSteps.kt`, `sync/SyncIds.kt`, `sync/ImdbList.kt`, `download/CopyMatch.kt`, `addon/Ratings.kt`, `update/UpdateCheck.kt`, `media/MediaNames.kt`, `media/MediaScan.kt`, `media/MediaCatalog.kt` and everything in `torrent/` free of Android imports so they stay unit-testable on the JVM.
- Torrents are addressed inside the app by logical URLs `torrent:?src=<magnet or .torrent url>&file=<idx>` (stored in downloads, passed to the player); `AppContainer.playableUrl()` / `TorrentHttpServer.urlFor()` turn them into `http://127.0.0.1:<port>/stream?...` at use time because the port changes per launch.
- The torrent engine test needs the desktop libtorrent native library and `LD_PRELOAD=libjsig.so` (libtorrent installs signal handlers); `app/build.gradle.kts` sets both up for `Test` tasks.
- Every focusable UI element should use `Modifier.tvFocus()` (placed before `clickable`) so it is visible when navigating with a remote; it also lets `TvShell` remember and restore the selection per page. Elements in lazy lists pass a stable `key` (e.g. the meta or episode id, inside a `LocalFocusKeyScope` per row), because composite key hashes change with nested prefetch.
- Vertical pages of rows (Home, Search) provide `LocalBringIntoViewSpec provides TvScrolling.None` and move one row per press with `Modifier.alignRowOnFocus(listState, index)`; horizontal rows use `PosterRow` (edge scrolling + nested prefetch).
- Text input on remote-driven pages uses `TvTextField` (focuses like a button; OK opens an editor dialog with the keyboard) instead of `OutlinedTextField`, so moving past a field never pops the keyboard up. Settings are split into tabs (`SettingsTab`), each built only while showing.
- Never do slow work (disk/USB probing, starting the torrent session) while holding `TorrentEngine`'s `lock`: the UI thread and the player's reads take it too.
- Drives can stall on TVs (sleeping or slow USB hard disks behind Android's FUSE layer): `DownloadStorage.cacheVolumes()` checks drives in the background and returns the last result (it only waits, up to 20 s, for the very first check); every probe is time-limited (`bounded`). Never call it with a wait, or touch a drive, from the torrent engine's hot paths; "Internal storage" mode must not touch drives at all. Never call into libtorrent (synchronous calls such as `status()`, `havePiece()`) while holding `TorrentEngine`'s `lock`.
- Torrent piece scheduling: `torrent/PiecePlanner.kt` (pure, `PiecePlannerTest`) turns the readers of an open file (each HTTP request, limited to its byte range, plus the player's position reported via `TorrentEngine.reportPlayback`) into libtorrent priorities and deadlines: deadlines only for the next ~8 s, top priority for an adaptive 60–120 s read-ahead, normal ahead / low behind, or (default, like Stremio, `torrentDownloadWholeFile` off) nothing outside the windows. `TorrentEngine.replanLocked` applies it per file (never `clearPieceDeadlines`, which would hit other readers); readers that went quiet while a newer one exists (abandoned after a seek) stop steering, and the HTTP server drops requests whose client hung up. Played torrents keep their data with resume data (`<hash>` + `<hash>.resume`, which includes the torrent's info) and are re-added from it.
- Torrent cache location: `torrent/CacheStorage.kt` (`CachePolicy`, pure Kotlin, tested by `CachePolicyTest`) chooses it from `DownloadStorage.cacheVolumes()` and the `torrentCache*` settings (auto / internal / one USB drive by filesystem UUID). With a USB drive chosen, torrent data never goes anywhere else: `TorrentEngine` refuses to start (message via `problemFor`/`storageProblem`) and stops torrents whose drive is unplugged or full. Cleanup (`trimCache`, per cache dir `CacheRules`) only removes torrents with no readers and only inside cache dirs, never downloads.
- Remote navigation lives in `ui/TvShell.kt`: the side menu can only take focus after a fresh Left at a page's left edge; every NavHost destination must be wrapped in `TvPage` (AppRoot's `page(...)` helper does it); horizontal lists use `Modifier.tvRow()` so Left/Right don't leave them. `TvShellTest` covers these flows — extend it when changing navigation.
- Two interfaces (Settings → Theme → Interface, `settings.interfaceStyle`, read through `LocalCinema`): Classic and Cinema (from the user's StreamHub TV HTML demo). Cinema swaps only how pages are drawn (`TvShell(cinema = true)` labelled rail, `screens/CinemaHome.kt` banner + wide Continue watching cards) on top of the same ViewModels and data; the Midnight / Forest / Warm charcoal palettes come from the demo. `screens/CinemaDetail.kt` (`CinemaTitlePage`) is the movie / episode page: poster with title, facts, description and the cast beside it, then the buttons (Play suggested / Sources / Download, then My List / Trailer; Play suggested shows at once, is selected when the page opens, and an early press plays the best source when it arrives), then source cards with quality / language / sort filters built from `addon/StreamFacts.kt` (pure, `StreamFactsTest`: quality, source, HDR, codec, audio, languages from stream names). In Cinema, Downloads use `screens/CinemaDownloads.kt` (where new downloads go + free space, All / Active / Completed, cards) and Settings show the tabs Storage (`StorageCards` from `screens/CinemaStorage.kt` + the downloads and torrent settings) / Playback / Appearance / Import / About. Cinema Home has addon chips and Customize Home (`settings.hiddenHomeRows`, applied by `HomeViewModel` for both interfaces); Search offers genre chips (`AddonRepository.genreCatalogs`); cast and director names open `PersonScreen` (credits from Wikidata via `addon/PersonCredits.kt`, pure, `PersonCreditsTest`; its query keeps the name search first with `hint:optimizer "None"`, otherwise it takes up to a minute); with a saved download drive, Download on the Cinema movie page starts at once and Back within 8 s undoes it. In Cinema the player uses StreamHub's own controls (`player/CinemaPlayerHud.kt`: `PlayerHud` Compose overlay + `PlayerHudState`, driven by `PlayerActivity`'s `updateHud` / `dispatchHudKey` / `hudActions`; Media3's controller is off): header with status, info line, gold timeline, transport and Languages / Sources / Video / Info / More side panels, and messages for long buffering or errors; Classic keeps Media3's controls. Choosing Home in the menu while Home shows starts it over (`TvShell(restartOnReselect)`, `ScrollToStartOnRestart`).
- Home Server: `server/` is its own Gradle build (not included in settings.gradle.kts); CI tests it and publishes `streamhub-server.zip` with each release. Devices pair with a one-time 6-digit code (`/api/pair` → token, sent as `Authorization: Bearer` or `?token=`). A storage is only used while its folder holds the `.streamhub-storage` marker (an unmounted drive's empty mount point never receives downloads). Server tests run real torrents locally (`-PlibtorrentJar` / `-PlibtorrentNative` for offline runs). Its lists (jobs.json, library.json, config.json) are only written with `writeAtomically` (one writer per file, own temp file, previous version kept as `.bak`) and read with `readSaved` (falls back to `.bak`; an unreadable file is set aside as `.broken-<time>`, never written over), because the ticker, HTTP threads and finishing downloads save concurrently (`SavedFilesTest`). Library items carry `storageId` and `folder` (path inside the storage) for browsing. The server's control page (`src/main/resources/admin.html`, served at `/` and `/admin/api/*` by `Api.admin`) opens only from the server computer (or the LAN with `adminFromNetwork`), needs the `X-StreamHub: admin` header and an IP/localhost Host (CSRF / DNS rebinding); escape everything it renders. The installers bring JavaFX (`javafxLinux` / `javafxWindows`, compileOnly for the build) so the menu entry shows the page in its own window (`AppWindow.kt`, WebView; closing it keeps the server running; without JavaFX or a display it falls back to the browser); the .deb's dependencies come from `packaging/control` (alternatives for t64 renames), not jpackage's detection. A newer version started while an older one runs stops it and takes over. `Desktop.kt` handles the browser, start-at-login (XDG autostart, only in the installed program) and LAN addresses. CI's `linuxInstaller` task (jpackage, needs fakeroot) builds `streamhub-server-linux.deb` and the `server-windows` job (`windowsAppImage`, started once as a check, then `windowsInstaller` with WiX 3) builds `streamhub-server-windows.exe` (per-user install, fixed upgrade UUID; start-with-Windows is a Startup-folder shortcut), each with a trimmed Java runtime (`--add-modules`; adding `java.desktop` would pull distro-specific dependencies).
- App side of the Home Server: `download/HomeServer.kt` (pairing, `send`/`pause`/`resume`/`remove`, a poll loop: 2 s while server downloads run, else 15 s) keeps `DownloadItem`s whose `location.kind == SERVER` (`onServer`) in step with the server's jobs (`remoteId`, `detail`, `downloadRate`, `peers`, `seeds`); `Downloader` hands those to it and never downloads them on the TV (a server that can't be reached fails the item, it never falls back to the TV). Server storages appear in `StorageChooser`; pairing is `HomeServerSettings.kt`; finished server files play over HTTP with the bearer header (`StreamActions.playDownload`). TV entries whose job the server no longer lists are linked to their file in the server's library (same file name and size; `remoteId` becomes the library id, which `/media` also serves) instead of failing; Resume re-sends a lost unfinished download. Downloads has a "Home Server files" browser (`ui/components/ServerFiles.kt`: storages → folders → films, Back goes up, OK plays via `StreamActions.playServerFile`). `HomeServerTest` covers it against MockWebServer.
- Downloaded copies: `download/MediaAvailability.kt` (`container.availability`) lists every copy (TV and drive downloads, downloads in progress, the Home Server's library incl. files it found by name) as one `copies` flow; title pages show them with `ui/components/DownloadedCopies.kt` ("Downloaded" above the sources: Play downloaded / Resume per copy, never autoplay) and `MetaCard` / My List posters show `downloadBadge`. Posters look their badge up in `availability.badges` (`BadgeIndex`, prepared in the background when copies change): never compare a poster with every file while composing, posters are built while the page moves. Matching is `download/CopyMatch.kt` (pure, `CopyMatchTest`): catalogue ids when the file knows them, otherwise same normalized title plus same year (movies) or season/episode (series). Never scan drives when a page opens: TV files are re-checked (bounded) only when finished downloads change or `recheck()` is called.
- Media (`ui/screens/MediaScreen.kt`, menu section "Media"; "Open a link" is a button in it, `Routes.LINK` still serves links from other apps): the films on the connected drives, added folders and the Home Server as rows of posters. `media/MediaLibrary.kt` (`container.media`, saved in `filesDir/media.json`) scans shortly after start, when a drive appears, when the page opens after 10 min and on Scan now, never periodically; places come from `DownloadStorage.mediaPlaces()` (each platform its own), `settings.mediaFolders` / `mediaSkipped`. Titles are found through the installed addons' search from the parsed file name; hold OK → files, "Wrong title?" (`MediaLibrary.choose`). Videos without a title get an id starting with `file:` and are recorded `hidden`, so they stay out of Continue watching. The next episode of a stored one is taken from storage first (`MediaLibrary.nextFile`, used by both players). Media never deletes or changes the user's files. `MediaTest` (also run by `desktop/`) and `ScreensTest` cover it. `rememberFolderChooser` / `MediaAccessDialog` exist per platform (StorageChooser files).
- Big films from the Home Server: the player's memory buffer is limited to a third of the app's heap (`Throughput.bufferBytes`, `largeHeap` is on; Media3's default ran the app out of memory, reported as `ERROR_CODE_IO_UNSPECIFIED`), out-of-memory errors free the poster cache and retry twice, and `player/Throughput.kt` (pure, `ThroughputTest`) measures the receiving speed for the buffering message and Info. The server slows its torrents while a film was streamed in the last minute (`Downloads.slowWhileWatching`).
- Incomplete films on the Home Server: `server/GapCheck.kt` samples files for long runs of zeros (parts that never arrived), once per file version (`checks.json`), after scans and never while a film is watched; library items carry `incomplete`. `/api/library/<id>/check` checks now (the player asks after a read error), `/api/library/<id>/repair` re-adds the torrent without resume data so only missing parts are fetched. In the app such files are not playable copies: `HomeServer.repair` (falls back to sending the listed download's source again), "Download missing parts" on title pages, Media, Home Server files and in the player's error box, Resume in Downloads.
- Ratings: Rotten Tomatoes (🍅 critics, 🍿 audience) and Metacritic scores come from MDBList with the user's own key (`settings.ratingsKey`, Settings → Theme/Appearance → Ratings; never ship a key). `addon/Ratings.kt` (pure, `RatingsTest`) parses MDBList answers; `data/RatingsStore.kt` (`container.ratings`) batches `want(metaId)` calls ten IMDb ids per `POST /imdb/any/` (falls back to single lookups if the batch is refused), remembers scores for a week (empty answers 2 days), and stops on 401 / 429 with a message for Settings. The same answer carries the age rating (`TitleRatings.certification`: MDBList's `certification`, else `age_rating` → "18+"; `TitleRatings.version` makes entries cached before a new field fetch again). UI: `ui/components/Ratings.kt` (`rememberRatings`, `posterRating` for `MetaCard` captions, `ratingFacts` for title page headers, `AgeRatingBadge`). The Cinema source filters are three rows: quality; languages (one sideways-scrolling line with a › hint); sort plus the Atmos / DTS on-off sound filters (`StreamFacts.atmos` / `.dts`).
- Continue watching: removing a title (hold OK → menu, or the row's "Edit list" tile → `ContinueWatchingEditor`) only hides it (`WatchEntry.hidden`, `WatchHistory.hide`); it still resumes and returns when played again. Lists use `WatchEntry.inContinueWatching`.
- Dependencies are wired manually in `AppContainer` (`StreamHubApp.kt`); ViewModels are created with `appViewModel { container, savedState -> ... }`.
- New preferences go in `data/Settings.kt` as `Setting<T>` (`int`/`bool`/`string`/`float` helpers), read with `.flow`/`.value` and changed with `.set()`.
- UI tests: `TvShellTest` uses a fake app; `ScreensTest` runs real screens/components with `application = StreamHubApp::class` (the real `AppContainer`). Tests must not hit the network.
- Signing and API credentials only come from GitHub secrets / environment variables (`STREAMHUB_KEYSTORE` (base64 .jks), `STREAMHUB_KEYSTORE_PASSWORD`, optional `STREAMHUB_KEY_ALIAS`, `TRAKT_CLIENT_ID`, `TRAKT_CLIENT_SECRET`); never commit them. Without the keystore secrets, builds fall back to the debug key.
- `versionCode` is the CI run number (`GITHUB_RUN_NUMBER`); the in-app updater compares it with the `build-N` tag of the latest GitHub release.

## Development Workflow

### Branch Naming

Feature branches follow the pattern:

```
claude/<short-description>-<sessionId>
```

Example: `claude/add-claude-documentation-wrtGA`

- AI-driven branches always start with `claude/`
- Human feature branches: `feature/<description>` or `fix/<description>`
- Never push directly to `main` or `master` without explicit permission

### Committing

Use clear, descriptive commit messages with a conventional prefix where appropriate:

```
docs: add CLAUDE.md with project documentation
feat: add user authentication module
fix: resolve null pointer in payment processor
refactor: simplify database connection pooling
test: add unit tests for order service
```

### Pushing

Always set the upstream on first push:

```bash
git push -u origin <branch-name>
```

**Retry logic for network failures** (exponential backoff):

```bash
# Attempt 1: immediate
git push -u origin <branch>
# Attempt 2: wait 2s
# Attempt 3: wait 4s
# Attempt 4: wait 8s
# Attempt 5: wait 16s
```

Only retry on network errors, not on authentication (403) or permission failures.

### Pull Requests

- Fetch specific branches rather than all: `git fetch origin <branch-name>`
- Open PRs from your feature branch into `main` (or as specified)
- PRs require review before merge

## Key Conventions for AI Assistants

### General

- **Always read files before editing them** — never modify code you haven't seen
- **Prefer editing existing files** over creating new ones
- **Minimal changes** — only change what is directly requested; avoid refactoring surrounding code
- **No unnecessary comments or docstrings** on code you didn't change
- **Avoid over-engineering** — three similar lines is better than a premature abstraction

### Security

- Never introduce command injection, XSS, SQL injection, or other OWASP Top 10 vulnerabilities
- Only validate at system boundaries (user input, external APIs); trust internal code
- Never commit secrets, credentials, or `.env` files with real values

### Git Safety

- **Never force-push** to `main`/`master`
- **Never skip hooks** (`--no-verify`) unless explicitly instructed
- **Never amend published commits** — create new ones instead
- **Confirm before destructive operations**: `git reset --hard`, `git clean -f`, deleting branches
- Stage specific files by name rather than `git add -A` or `git add .`

### Working on This Repository

1. Develop on the designated branch specified in your task instructions
2. Commit incrementally with clear messages
3. Push to the designated branch when changes are complete
4. Never push to a different branch without explicit permission

## Environment Setup

Requires JDK 17 and the Android SDK (API 35).

```bash
./gradlew assembleDebug
```

## Running Tests

```bash
./gradlew testDebugUnitTest
```

## CI/CD

GitHub Actions (`.github/workflows/android.yml`) runs unit tests and builds debug + release APKs on every push; APKs are uploaded as the `streamhub-apks` artifact, and pushes to the default branch or the app branch publish the release APKs as a `build-N` GitHub Release (the in-app updater reads the latest one).

## Updating This File

When significant changes are made to the project (new tech stack, new conventions, new tooling), update the relevant sections of this file so future AI assistants have accurate context.
