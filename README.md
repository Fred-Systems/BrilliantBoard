# BrilliantBoard

A fully-loaded Android chess intelligence and game review suite: dual-platform account
import (Chess.com + Lichess), opponent scouting, local Stockfish analysis, Chess.com-style
move classification, and an interactive Compose chessboard.

- **Package:** `com.fredsystems.brilliantboard`
- **License:** GPL-3.0
- **Stack:** Kotlin 2.1, Jetpack Compose / Material 3, Koin, Ktor + kotlinx.serialization, Room, Coroutines/StateFlow

## Features

### Usability
- Debounced smart username search while typing (local accounts, game history and live
  Chess.com/Lichess profile matches) for both importing and opponent scouting, with profile
  pictures where the platform provides one. Clicking a scout suggestion auto-builds the
  gameplan card using the exact account returned by search.
- Aetheris-derived board: 25 board colour themes and 42 Lichess piece sets selectable in
  Settings, with drag/tap moves, legal indicators, check glow, arrows and piece animation.
- Settings → Updates checks GitHub Releases, offers one-tap install of the signed APK and
  always allows saving the latest APK to device Downloads.

### Import & sync
- My Profile now uses every imported game and updates live as background sync adds games;
  results are stored from the user's perspective and all analytics honour the user's colour.
- Analysis can be run for every unanalysed game in the background, honours the saved depth/MultiPV,
  retries after failures, validates cached reports against the game PGN and can be cancelled.
- Scouting bypasses conditional GETs that could return empty results, reports errors instead of
  saving empty dossiers, keeps custom game counts, lists saved dossiers and shows a profile header.
- Chess.com games are keyed by their unique game URL rather than the constant `[Site "Chess.com"]`
  tag, so all imported games are retained and a repair migration restores databases affected by
  the earlier single-game collapse. Sync progress is visible in Home and Settings, and can be
  cancelled.
- Choose how many games to check when linking an account or scouting an opponent:
  50/100/200/300/400/500 (default)/1000/All or a custom number. "Sync all" defaults to the
  latest 50 games and is separately configurable. More games take longer, but sync and dossier
  generation run in WorkManager in the background so the app does not need to stay open;
  periodic sync keeps data current and dossiers can be cancelled or reopened later.
- Chess.com public API with custom `User-Agent`, ETag conditional requests (profile lookups
  bypass ETag so a just-found player is never misreported as missing), incremental monthly
  archive sync and a polite 300 ms rate limiter.
- Lichess public API with NDJSON streaming of the games export (`pgnInJson=true&clocks=true&evals=true&opening=true`),
  rating history and activity. Cloud evaluations in PGN comments are reused.
- Universal PGN parser: ECO, opening, Elo, time control, termination, `[%clk]` clocks,
  `[%eval]` scores and move-by-move FENs.

### My Profile
Unified rating curves, opening leak finder (WDL by ECO, collapse move), clock IQ
(seconds/move, time-trouble and berserk blunder rates, timeouts), phase mastery,
endgame conversion lab, tilt analytics and hourly/weekday performance heatmaps, and
tactical/style profiling.

### Opponent Scout
Search any player to build a **Gameplan Card**: worst openings by colour, most-played
first moves with exact frequencies, aggression / trade-happiness / flagging / tilt
psychology, and automatic head-to-head detection against your linked accounts.

### Board & analysis
60 fps Compose canvas board with piece slide animation, last-move highlights, legal-move
indicators, multi-coloured arrows, board themes, flip, FEN/PGN paste and Lichess Opening
Explorer overlays. Ratings and statistics charts are drawn on Compose Canvas.

### Game review
Embedded Stockfish (`arm64-v8a` and `x86_64`) over UCI on `Dispatchers.Default`, MultiPV 3,
depth 12–22, live win-probability bar and eval graph. Moves are classified as Book, Forced,
Best, Great `!`, Brilliant `!!`, Good, Inaccuracy `?!`, Mistake `?` or Blunder `??` using
the win-probability model:

```
win% = 50 + 50 * (2 / (1 + exp(-0.00368208 * cp)) - 1)
```

Overall accuracy and estimated performance Elo are computed for both sides, plus
opening/middlegame/endgame accuracy, centipawn-loss aware classification and a move-quality
breakdown. Every critical move exposes **Show best line** and **Retry mistake** drill actions.

The 10 newest games of every linked account are analysed automatically in the background and
refreshed as new games arrive. Every analysis is saved in Room; the Saved analyses list opens
any older review instantly, and any game can be re-analysed manually at full length.
Playback, flip, playthrough, best-line and drill controls sit directly under the board, above
the move list. Autoplay stops at the first critical moment: a colour-coded problem marker appears
on the board with Show problem / Retry / Correct line actions. The eval graph labels the current
point and marks critical moves in their badge colour; the eval bar is always White-oriented.

PGN import now handles compact move numbers, NAGs, annotation suffixes, pinned-piece
disambiguation and FEN-tag starts, so replay matches the real game. Scouting fetches opponent
games directly and never stores them as your own. Every analysis is deduplicated before display.
Reports (player, dossier and game review) can be printed or saved as PDF from each screen.
Settings add a wide app-density range, a wider board-size range, an engine toggle that is on by
default, MultiPV control and an engine-ready indicator. Diagnostics support a full history and
clear/delete actions. The sandbox opening book uses the Lichess masters database only and sits
directly under the board. Linked accounts can be removed at any time from Home; the review picker
can filter to analysed games and show live sync progress. The review picker can export the
filtered games as a multi-game PGN, saved analyses can be deleted, account removal asks for
confirmation, and legal-move/arrow visibility are configurable.

## Building

```bash
./gradlew testDebugUnitTest   # pure-logic unit tests
./gradlew assembleDebug       # debug APK
./gradlew downloadStockfish   # fetch native binaries (optional)
./gradlew assembleRelease     # signed release APK (needs signing env vars)
```

On machines with very little RAM, R8 may exhaust the heap. Use
`./gradlew assembleRelease -PskipMinify` for a local signed build; CI always runs the
fully minified release.

Java 17+ and Android SDK 35 are required. `local.properties` is gitignored; set
`sdk.dir` if Android Studio does not generate it.

### Stockfish binaries

Release builds download the official Android binaries via `app/src/main/jniLibs` setup:

```bash
./gradlew downloadStockfish
# or
bash scripts/setup-stockfish.sh
```

The Gradle task is fault tolerant: if the network is unavailable, it warns and continues,
so unit tests still compile and run. Place binaries at:

```
app/src/main/jniLibs/arm64-v8a/libstockfish.so
app/src/main/jniLibs/x86_64/libstockfish.so   # optional; no official x86_64 Android asset
```

`extractNativeLibs=true` and legacy JNI packaging are configured so `ProcessBuilder` can
execute the binary from `nativeLibraryDir`.

### Release signing

`app/build.gradle.kts` reads `KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS` and
`KEY_PASSWORD` from the environment. Secrets are never committed. Locally you may instead
provide a gitignored `keystore.properties` with `storeFile`, `storePassword`, `keyAlias`,
`keyPassword`.

Versioning: every future release increments only the last number (v1.0.2 → v1.0.3 → …)
together with `versionCode` in `app/build.gradle.kts`.

These four secrets are already configured on the GitHub repository (`Settings → Secrets →
Actions`), so future releases only require: bump versions, commit, then push a `vX.Y.Z` tag.
The release key is stored locally at `/home/simchar70/.brilliantboard/` (gitignored, outside
the repo) with full recovery details in `RELEASE_CREDENTIALS.txt`.

## CI/CD

`.github/workflows/release.yml` runs on `v*` tags or manual dispatch. It sets up JDK 17 and
the Android SDK, downloads and vendors the Stockfish binaries, decodes the signing keystore,
runs `./gradlew assembleRelease`, renames the APK to `BrilliantBoard-vX.Y.Z-release.apk`,
and attaches it to a GitHub Release in this repository.

## Project layout

```
app/src/main/java/com/fredsystems/brilliantboard/
├── data/        local (Room), remote (Ktor DTOs/APIs), scraper (PGN), repository, sync,
│                background WorkManager sync and auto-analysis workers
├── domain/      chess rules engine, models, review math, scouting analytics
├── engine/      UCI Stockfish controller, PGN-eval fallback evaluator
├── di/          Koin modules
└── ui/          theme, common Canvas charts, board, screens, ViewModels, navigation
```
