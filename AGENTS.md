# AGENTS.md

The Android port of Knight Training, a chess training-habit app. Native Kotlin + Jetpack Compose,
started 2026-11-12.

## The spec is the iOS app

The iOS repo (`~/Desktop/oathbreaker`) is the source of truth for product behaviour. Its
`AGENTS.md` (product principles, data model, key behaviours, localization rules) and `docs/`
apply here unchanged unless this file says otherwise. When porting a rule, port its iOS tests
too: the Core test suite is the conformance spec, so both platforms agree on goal crediting, week
windows, the 48h first-week extension, time-control categories and the reminder policy.

**Last iOS commit ported: `ceaa131` (2026-12-15).** The next sync starts from
`git -C ~/Desktop/oathbreaker log ceaa131..HEAD`; update this line when it's done.

When the two apps disagree, follow iOS (maintainer, 2026-11-25: "treat iOS as the reference")
and say so, unless this file records a deliberate Android difference.

## Why native, not shared code

Chosen for stability (2026-11-12). Kotlin Multiplatform would mean rebuilding the iOS app's
foundation; Skip/Swift-on-Android depends on GRDB, which has no official Android support. Don't
re-propose either without a concrete reason.

## Modules

- **`core`**: plain Kotlin/JVM, no Android. Domain models and persistence, the counterpart of the
  iOS `Core` package. Its tests run on the JVM in seconds, no emulator. Keep it Android-free.
  - `model/`: pure domain types and rules (`WeeklyPlan`, `WeeklyGoal.creditCandidates`,
    `TimeControl`, `WeeklyTrainingStats`, the reminder/stretch policies, `PlanEstimator`).
  - `persistence/`: Room entities, DAOs (the SQL), `Mapping.kt` (entity ↔ domain).
  - `store/`: `TrainingStore`, the domain-level API the app calls, split by area like iOS's
    `AppDatabase+*.swift` (`TrainingStoreWeeks.kt`, `TrainingStoreSession.kt`, `WeeklySurface.kt`, …).
- **`app`**: Android app, Compose UI, platform services. Depends on `core`, never the reverse.

### Where the port differs from iOS on purpose

- **No translated text in `core`**: it has no Android resources. Rules that need words take them as
  arguments (`PlanTemplate.untitledName(base, numbered)`, `displayName(fallback)`), and
  `WeeklySurface.planName` is the raw stored name. Display strings (`displayTitle`,
  `targetDescription`, `progressDescription`, date ranges) live in the app.
- **Weeks are a `LocalDate` + a `WeekCalendar`** (zone and first weekday), passed explicitly; iOS
  freezes `weekStart` as an instant against `Calendar.current`. Local wall-clock weeks are the
  accepted difference if the zone changes mid-week.
- **Activity types and resource kinds resolve from `Presets` in memory**, never a join: the rows
  are seeded once and never change. Resources load in one batch per query (iOS does a query per
  goal).
- **`findOngoingActivityId` takes the most recently started**; iOS's has no `ORDER BY`.
- `WeeklyGoal.withProgress`/`addingProgress` weren't ported: no iOS caller, and they'd drop
  `goalTemplateId`/`isBonus`.
- Change events are `SharedFlow`s with no replay (iOS's `EventBroadcaster`); live data is
  `invalidationTracker.createFlow` + a re-read in one transaction (iOS's `ValueObservation`).

## Persistence (Room)

- Schema version 1 is the iOS schema's end state after its migration `v24`. Data never moves
  between platforms, so iOS's migrations aren't replayed. Every later change is a new version with
  a real Room migration in `persistence/Migrations.kt`, run by `MigrationTest` against the
  exported schema it starts from. Version 2 is iOS's `v25` (the coach's tip on `weekly_review`).
  Schemas are exported to `core/schemas/`; commit them.
- **Bundled SQLite** (`androidx.sqlite:sqlite-bundled`) on every device and in tests, configured
  once in `AppDatabase.configure()`. Android 9's system SQLite (3.22) lacks upserts and window
  functions, which iOS queries rely on.
- Encodings differ from iOS on purpose: UUIDs are TEXT (iOS stores 16-byte BLOBs), `Instant` is
  epoch milliseconds, `LocalDate` is ISO text. See `Converters.kt`.
- `activity_type`/`resource_kind` have no `title` or `icon` columns: names derive from `code` at
  display time (iOS AGENTS.md §14), and iOS's icons are SF Symbol names.
- Never `INSERT OR REPLACE` (or `OnConflictStrategy.REPLACE`) a row other tables reference: it's a
  delete, and fires their cascades. Use `@Upsert` or an explicit update.
- **`@Upsert` only on tables whose sole unique key is `id`.** Room answers *any* unique conflict
  with an update by id, so on `weekly_plan` (`weekStart`) a new id for a committed week silently
  did nothing, where iOS throws (found porting `ResaveKeepsChildRowsTests`). Tables with a second
  unique key get an explicit `INSERT … ON CONFLICT(id) DO UPDATE` instead (`WeekDao.upsertPlan`,
  `AccountDao.upsert`); `weekly_review`, `shared_course` and `catalog_course` will need the same.
- Every multi-step write is one transaction (`TrainingStore.write { }`); DAO calls inside it join
  it, pinned by `WeeklySurfaceTest.aFailedSessionWriteLeavesNothingBehind`.

## Design

**The closest native Android UX, not a copy of the iOS screens** (maintainer, 2026-11-12). The iOS
app defines *what* each screen does and says; Android decides *how* it looks and behaves, the way
a first-party Material 3 app would: system back and predictive back, edge-to-edge insets, bottom
sheets and dialogs where iOS uses sheets, a navigation bar for tabs, the system font, Material
motion. iOS's pixel-perfect-to-Figma rule doesn't apply here.

Brand carries over through color only. **The app follows the system's light/dark setting**, like
iOS since 2026-11-24 (maintainer, 2026-11-25: Android follows iOS here). Colors are iOS's
`Palette` (navy, royal blue, cyan, cream), token for token in `designsystem/Palette.kt`;
`Theme.kt` fills the Material 3 scheme from it for each mode. Call sites use the scheme, or
`Palette.*` for roles Material has no slot for (`success`, `rating`, `highlight`, the heatmap,
`accent` as a fill); never a hex value. iOS's `docs/color-migration.md` has the mapping and what was
deliberately left. The widgets' row fill and silhouette (the text color at 8%) and the Progress
chart's grid lines (the border color) have since moved off white overlays, as on iOS (2026-12). One deliberate difference: Material's `primary` is iOS's `accentText`, since
Material draws text buttons in `primary` and iOS's fill blue is 3.4:1 on navy. So dark mode's
filled buttons are a lighter blue with navy text, Material's own convention, where iOS fills
`0162E4` with white; the fill blue stays as `primaryContainer` (FABs) and `Palette.accent`
(progress, rings). Onboarding's knight page and the share-card images are pinned dark
(`KnightTrainingTheme(darkTheme = true)`), as on iOS; the other onboarding pages follow the system.

## App structure

- `navigation/`: one Navigation 3 back stack (`KnightTrainingApp`). The bottom bar shows on tab
  roots only; non-Home tabs sit on top of Home, so back returns Home first. Onboarding gates the
  whole app until finished, and the week-complete dialog listens app-wide.
- **Tabs keep their state** (iOS keeps every tab alive): `rememberTabKeepingStateDecorator`
  (`navigation/TabState.kt`) skips forgetting saveable state for entries marked `TabRootMetadata`,
  so search, filters and scroll survive a switch. ViewModels are still rebuilt; they only re-read
  the store. Re-tapping the current tab scrolls it to the top (`ScrollToTopOnReselect`). Pinned by
  `TabStateTest`.
- `feature/<area>/`: a screen and its ViewModel per area (`home`, `plan`, `session`, `training`,
  `onboarding`, `celebration`). ViewModels come from `appViewModel { … }`, built from
  `AppContainer` by hand.
- `ui/Labels.kt`: every code → display text/icon mapping. Strings live in `strings.xml`.
- **Training History** (`feature/history/`, iOS `TrainingHistoryScreen`), opened from Home's weekly
  activity and last week tiles: the commitment streak (from 2), five weeks of planned against
  actual minutes on a `Canvas` chart (press and drag to read a week), the last 36 days as iOS's
  4×9 grid (tap or hold a day), and three stats. Its queries are in
  `core/store/TrainingStoreHistory.kt`, ported with iOS's tests (`TrainingHistoryTest`). Time of
  day is bucketed in the store's calendar zone, where iOS's SQL uses SQLite's `localtime`. Also
  opened from the Last week card on Plan This Week (`LastWeekTile`, shared with Home; shown there
  only when last week's review named an obstacle, intent or focus, like iOS's `LastWeekContext`)
  and from the weekly review's card.
- **Onboarding** (`feature/onboarding/`) follows iOS's 2026-12 redesign: a knight splash, then
  welcome, plan, Lichess, resources and "Plan your first week now", in a `HorizontalPager` where
  every page carries its own header, footer and background, so a tapped button slides like a
  swipe. The knight page is pinned dark and hides the status bar while it shows (the others
  follow the system); its tile field is iOS's `OnboardingKnightField` maths on a `Canvas`, at
  most 24 fps, paused off the page, and its knight's navy halo and shadows are baked into
  `onboarding_knight.webp`, since Compose shadows don't follow an image's outline. Skip (plan
  page only) jumps to resources, past Lichess; Connect runs Profile's Custom Tab sign-in and moves
  on once the token is stored. The illustrations (`OnboardingExamples.kt`) are live views with
  made-up data: the first week is Home's own `GoalRow`, the rating chart draws itself each time
  its page shows. "Remove animations" rests the tiles and shows the chart complete. The last
  page's "Create a Training Plan" opens the builder over Home, committing this week; "Not now"
  lands on Home. Back steps to the previous page. Pinned by `OnboardingTest`.
- **Home's plan header** (iOS `TodayTasksHeader`): the week's tracked time at the trailing edge,
  "Well done!" once every counting goal is done, and a menu with Edit plan and Share my week.
  A session saved from the timer queues a one-time "Want a nudge?" sheet (`RemindersOfferSheet`,
  iOS `EnableRemindersSheet`), answered once either way; not if that session completed the week
  (the celebration has the moment), and no longer on committing a week (iOS 2026-12-11). Profile
  warns when reminders are on but notifications are blocked, with a link to fix it. Pinned by
  `PlanHeaderTest` and `CoreLoopTest`; tests reset the offer with `resetRemindersOffer()`.
- **Weekly review and week log**: the review lists each goal's result, shows last week's words
  and focus in a card that opens Training History, and folds notes past three. A finished
  week's log shows its saved reflection (with Edit) instead of only "Reflect on this week", and
  this week's sessions swipe to delete, confirmed first as on iOS (also a TalkBack action). The
  log re-reads on resume, since a saved reflection has no change event. Pinned by
  `ReviewAndLogTest`.
- **Tapping a goal on Home** opens `GoalDetailsSheet` (iOS `ActivityDetailsSheet`): title,
  resource, target and progress, and Start / Train again. Below them, the goal's own reminders,
  iOS's other half of that sheet (see Phase 5). Pinned by `GoalDetailsTest`.
- **Backgrounds**: every tab root sits on the flat background, drawn by the tab wrapper in
  `KnightTrainingApp` (iOS's tabs left the glow on 2026-11-24). Tab scaffolds are transparent and
  use `glowTopAppBarColors()`; their lists sit below the bar (padding, not `contentPadding`), so
  the clear bar never shows content through it. The brand glow (`GradientBackground`, iOS
  `NewBackgroundView`) is now the app icon's blue and violet (`GlowColors`), faint on cream, and
  backs the timer. `AnimatedLinearProgress` is 8dp and rounded like iOS's
  `ProgressBar`, filled with the accent.
- **The timer's background** (`feature/session/TimerBackground.kt`, `designsystem/Backgrounds.kt`):
  the glow with iOS's drifting mesh over it, the blob physics ported constant for constant. The
  blobs are the icon's blue, violet, sky blue and a smaller cyan, added onto navy in dark mode and
  painted as soft tints on cream; the clock's shadow is a halo in the background color.
  Same battery rules: first 10 running minutes only, frozen while paused, off under battery saver,
  and a notice that brings it back. Android adds one: off when system animations are removed.
  Blur needs API 31; below that the blobs are radial gradients. The frame loop uses
  `withInfiniteAnimationFrameNanos`, or UI tests never go idle.
- **The timer's controls** (`TimerControls.kt`) follow iOS's: a large ringed pause/play between an
  attach-a-resource button (resources can now be attached mid-session, as on iOS) and Stop, all
  icon buttons labelled for TalkBack, and a bottom study card whose bar turns green with a check on
  reaching a duration target. Pinned by `TimerScreenTest`.
- **No foreground service for the timer.** `PracticeSession` (core) derives elapsed time from
  timestamps and `SessionRepository` writes it to a file on every change, so the process can die
  mid-session and resume intact. The ongoing notification's clock is a system chronometer; Pause
  and Resume go through `SessionActionReceiver`, Stop opens the app on the review. Play also
  restricts foreground-service types, and a study timer fits none of them.
- **Default block names aren't stored.** A block without a typed or preset name is saved with
  `name = null` and titled from its activity at display time (`blockTitle`), where iOS stores the
  composed English text. Preset titles are stored, like a typed name.
- Build extended FABs with `LabeledFab`: the `icon`/`text` overload left the label out of the
  semantics tree, so TalkBack read an unlabelled button.
- Text outside a `Scaffold`/`Surface` defaults to black: wrap full-screen content in a `Surface`.
- **Haptics and sounds go through `feedback/Feedback.kt`** (iOS `FeedbackService`, same event
  names and rules: only deliberate taps, sound for accomplishments only, never from a timer tick).
  Call sites use `rememberFeedback()` and name the moment, never a `HapticFeedbackType`. Sounds are
  iOS's CAFs converted to WAV (`res/raw`), played on the sonification stream so silent mode mutes
  them. "Goal completed" is heard from the app-wide weekly-surface observer
  (`GoalCompletionSnapshot`); its "whole week" rule is the celebration's own (bonus goals don't
  count), where iOS counts every goal.
- **Motion** (`ui/Motion.kt`): progress bars animate to new values (`AnimatedLinearProgress`),
  changing numbers roll (`AnimatedValueText`, iOS's `numericText`), and Home's greeting eases in
  once (`RevealedTitle`). Lazy list items use `animateItem()`; cards that change size use
  `animateContentSize()`. Use these rather than a bare `LinearProgressIndicator` or `Text` for live
  values, except on share cards and the widget, which render a still frame.
- **The week-complete celebration** (`feature/celebration/`) is a full-screen dialog: iOS's sound
  with a vibration pattern on the same measured hits (`WeekCompleteSequence`, pinned to the WAV by
  `WeekCompleteSoundTest`), confetti ported count for count and held for the mating move, skipped
  under battery saver or with animations off. As on iOS, it's the one place that may ask for a store review
  (`review/StoreReview.kt`, Play's in-app review): at the 2-, 8- and 26-week streaks, once each,
  never twice in a version or within 90 days, after 90 s in the app, and only with the phone held
  still (`ReviewRequestPolicy`, pinned by `ReviewRequestPolicyTest`). **Off**, like iOS's
  `reviewRequests` flag: `FeatureFlag.REVIEW_REQUESTS`, default off; turn its default on together
  with iOS. Android has no paywall, so iOS's paywall gate is left out.
- **Profile › About** (iOS Settings › About): version, Thank you (`feature/about/`, names verbatim)
  and Open-source licenses. iOS keeps three MIT notices by hand; Android ships ~170 artifacts,
  mostly transitive Apache 2.0, so the AboutLibraries plugin generates the list with full texts from
  every dependency's POM at build time (`aboutlibraries.json`, release variant for release). Google's
  proprietary SDK terms (ML Kit, Play) come as links. Pinned by `AboutTest`.
- **Analytics** (iOS `AnalyticsService`): iOS's Fantasma project and event names, word for word
  (`core/analytics/`). Fantasma's Android SDK isn't on Maven and brings its own Room and kapt, so
  `Analytics` implements its ingest contract instead: a queue file in `noBackupFilesDir`, batches of
  100 to `POST /v1/events`, the SDK's status handling (401/422/409-pending-deletion block, the rest
  retry), flushed on each event and on every return to the foreground. Its install id is its own,
  apart from `InstallIdentity`'s, like iOS's. Silent in device tests. Event names only, no text; the
  Play Data safety form must declare app interactions and a device id before release. Pinned by
  `AnalyticsTest`.
- **Debug menu** (`debug/`, iOS `DebugMenuSheet`), debug builds only (`BuildEnvironment`: Android
  can't tell a Play testing track from production): shake the phone, or Profile › About. iOS's
  feature flags for ported features (`FeatureFlags`, overrides ignored in release), the seeders
  (`core/store/TrainingStoreDebug.kt`, which only ever replace their own rows), week-rollover and
  reminder tools, the coach on demand, and Send diagnostics. English only, like iOS's. Not ported:
  Bugsnag's test crash, iOS's one-off catalog-link repair, expiring Lichess's `study:read`. Pinned
  by `DebugMenuTest` and `DebugSeedTest`.
- **Cerberus** (`core/cerberus/`, iOS `DiagnosticsService` and `WeeklyTipCerberusReporter`): the
  maintainer's backend. Diagnostics send a `VACUUM INTO` snapshot, this process's logcat and a note;
  every coach run, approved or rejected, is reported. The key comes from `cerberus.apiKey` in
  `local.properties` into debug builds only (iOS commits it in Info.plist; here it stays out of git
  until the maintainer says otherwise). Pinned by `CerberusTest`.

## Build & test

JDK: Android Studio's bundled JBR. SDK: `~/Library/Android/sdk` (`local.properties`, gitignored).

```
export JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home"
./gradlew :core:test           # JVM unit tests, fast
./gradlew :app:assembleDebug   # debug APK
./gradlew :app:lintDebug       # must pass: no lint errors
./gradlew :app:bundleRelease   # the .aab for Play, signed from keystore.properties (see below)
# Device tests (CoreLoopTest); needs a running emulator. Keeping the app installed keeps the
# screenshots each step writes to /sdcard/Android/data/<package>/files/screenshots.
./gradlew :app:connectedDebugAndroidTest -Pandroid.injected.androidTest.leaveApksInstalledAfterRun=true
```

`compileSdk` is 37 (current AndroidX requires it); `targetSdk` 36, `minSdk` 28. Emulator AVD:
`KT_Pixel_API36`. Headless, start it with `-gpu swiftshader_indirect`, or screenshots come back
black. Its System UI is slow under software rendering and throws "isn't responding" dialogs;
they're the emulator's, not the app's.

**Release builds** are shrunk by R8 and signed with the upload key named in `keystore.properties`
at the repo root (`storeFile`, `storePassword`, `keyAlias`, `keyPassword`; gitignored, never
committed). Without that file they're left unsigned. Play App Signing holds the real key. Shrinking
broke the first release build (ML Kit's beta crashed at launch, 2026-11-26), so a release build
gets a random-tap run (`adb shell monkey`) before it goes to testers. When the coach leaves debug
builds, check ML Kit under R8 again: release builds don't touch it today.

UI tests act through the semantics tree (what TalkBack reads), never screen coordinates. The
maintainer confirms how interactions *feel* on a device themselves.

## Phases

0. Skeleton: Gradle, theme tokens, Room schema + seeding. **Done 2026-11-12.** Bugsnag waits
   for an Android project API key.
1. Port Core's domain rules, tests first. No UI. **Done 2026-11-12**: the pure rules, and the
   database operations the core loop needs (committing a week, `logSession`, the weekly surface
   and its observation, editing sessions and plans, streaks, archive, delete-all), with their iOS
   tests. Resources, Lichess, milestones, reviews and the plan suggester port in their own
   phases. The weekly review's queries and `applyCoachTarget` followed with the coach (Phase 6).
2. Core loop UI: onboarding, plan creation + presets, weekly commit, Home (fixed layout),
   practice timer (ongoing notification), log/edit sessions, history. **Built 2026-11-12**, pending
   the maintainer's device check. The weekly review screen and resource picking followed, as did
   switching away from a "Something else" stretch (asks which goal it counts toward when several
   fit, and a time control for games). "Add more" is on Home's completed goals and in the plan
   editor (iOS `EditTrainingPlanScreen`): raises and bonus goals are staged until Save, raises are
   week-only, and the editor lists the week's bonus goals. Once this week's plan is locked (two
   sessions), its blocks are dimmed and can't be edited or added to, as on iOS; only the name and
   "Add more" still save (`EditPlanAddMoreTest`).
3. Resources: library, detail screens, catalog sync, book lookup, link metadata. **Built
   2026-11-12**: the library tab, a shared kind-aware detail screen, add (link enrichment +
   catalog browser) and edit (cover photo picker), share-to-app, and resource links on plan
   blocks, bonus goals and the session review. The library follows iOS's polish: covers carry
   badges (Reading/Studying, Completed, automatically imported), the detail screen is washed in
   the cover's averaged color (`coverAccent`, iOS's normalization) over a blurred cover, videos
   are "watched" rather than "finished", each completion is numbered with the time that pass took,
   and the list has loading, empty and no-match states. iOS's load-error state has no Android
   counterpart: the library is a local Room flow. The Books, Courses and Lichess Studies headers
   open every resource of that kind, ignoring search and filters as iOS does
   (`ResourceShelfScreen`): covers three to a row on shelf ledges over the glow (iOS
   `BookShelfScreen`), or the full study list, which the library caps at four rows
   (`LibraryTest`). A shared Chessable/ChessMood course is remembered in `shared_course` (iOS
   `SharedCourse`: Chessable's id from the URL, ChessMood's from its cover image path, else the
   slug) and linked to its catalog row after each share and each new catalog, filling author and
   cover only where empty; sharing a course already in the library is skipped, any other link is
   always saved, as on iOS (`SharedCourseTest`). Badges and the finish sheet's stars use
   `Palette` tokens (iOS fc6c78b).

   **Adding follows iOS's rework (2026-12-15).** The "+" is a menu of kinds (Book, Course,
   Article, Video, Lichess study), each opening its own full-screen Add screen with a close
   action and a pinned "Add to Library"; saved resources are owned (`isOwned`). Book: Find a
   book (`BookSearchModel`: 3 characters, 400 ms pause, an ISBN goes to Google then Open
   Library, titles to Open Library's search; Google is skipped for 10 minutes after a 429), then
   the fields, the cover and the link last. Course: Browse courses opens the catalog in its own
   sheet, provider remembered in DataStore; a tap adds, a second undoes, and closing it after
   adding closes Add Course too. Article: link first, filling the rest. Video and Lichess study
   are core models (`VideoImportModel`, `StudyImportModel`, iOS's tests ported) with a preview,
   a playlist's videos picked inline, and a duplicate offering View in Library. Covers: Take
   Photo (`TakePicture` into `cache/captures`, no CAMERA permission), Choose from Library and
   Remove Image, downscaled to 1600 px at JPEG 85, a replaced cover's file deleted. Link a
   Resource (sessions, plan blocks) has kind chips for kinds present and In Progress / Not
   Started / Completed groups; a "None" row shows only when something is attached, where iOS
   has a "Currently attached" card. The YouTube Data API key is `youtube.apiKey` in
   `local.properties` (never committed), in every build type, sent with `X-Android-Package`
   and `X-Android-Cert` (the signing certificate's SHA-1, read at runtime, so Play App Signing's
   SHA-1 must be on the key). Without it, as iOS's `isConfigured = false`: single videos preview
   from page tags with no duration, playlists say they couldn't load, and playlist choice is
   hidden. Not yet: scanning a book's barcode (deferred by the maintainer, 2026-12-15).
4. Lichess: OAuth, Elo, activity sync (one request at a time, 60s after a 429), milestones.
   **Built 2026-11-12**:
   - Core: `core/lichess/` (payload models, `LichessClient` + `LichessRequestGate`, `LichessSync`).
   - Store: `TrainingStoreLichess.kt` and `TrainingStoreMilestones.kt`.
   - Sign-in: PKCE in a Custom Tab with no AppAuth dependency (`app/.../lichess/`). The token is
     encrypted with a Keystore key in `noBackupFilesDir` and never written to the database (the
     `account` token columns stay `NULL`).
   - Syncs run on every `MainActivity.onStart`, never two at once: activity at most every five
     minutes (a clock moved back allowed, iOS `shouldSync`), ratings and studies every two.
   - A detected batch merges into a pending one of the same account, kind and game category
     anchored on the same local day (the store calendar's zone; Streak by its `lastItemAt`), so a
     sitting spread over several syncs is one offer. Accepting re-reads the stored batch: what a
     merge added while the popup was open is logged too.
   - Home shows one banner: the offer in detail (dated when not today), or "N Lichess sessions
     detected" with Review, a list sheet (check one, dismiss one, Add all with each one's own
     time). Its X declines everything it stands for.
   - Automatic import (iOS 2026-12-13), off by default, from Profile's settings or either sheet:
     after each activity sync every pending offer but Streak's is logged with its own time, and
     Home shows "N Lichess sessions added" with Undo for 8 s (a Snackbar). The setting outlives a
     disconnect and "Delete all data", like iOS's. The debug menu seeds sample offers.
   - Home has the milestones card; Profile has the connect, ratings and disconnect card, whose
     copy says games and puzzles are tracked from now on (syncs never backfill).
   - Pinned by `LichessSyncTest`, `LichessBatchTest`, `MilestoneTest` and
     `LichessStreakDetectionTest` (core), plus `LichessProfileTest` and `LichessHomeTest`
     (instrumented).

   Profile's chart is iOS's `EloHistoryChart` (`feature/profile/RatingChart.kt`), restyled after
   onboarding's chart (iOS 2026-12-15): Rating and Time this week as headline numbers that count
   up (the rating through at least 100 points, `ProgressChart` in core), thin hour bars, the rating
   in gold in its own band over a fading shade with one dot on the latest value, dashed grid
   lines, at most five dates, leading empty weeks trimmed, one left-to-right wipe played once
   (not on a later visit or another rating chip); a rating-only line when nothing was ever logged
   or planned, and a note when there's nothing at all. Profile also shows the daily grid when its
   window has any training.

   Studies sync and Profile's rating chart followed: new studies join the library, matched by
   study id (`LichessSyncTest`), and each Profile rating chip picks the rating the 4-week chart
   draws over time studied (`LichessProfileTest`). "Delete all data" also signs out of Lichess.

   Not yet:
   - A real lichess.org sign-in, which needs the maintainer's account on a device.
5. Reminders, Glance widget, share-to-app intent. **Built 2026-11-12**: behind-only training
   reminders on picked days (one inexact alarm, re-armed on boot/clock change), iOS's "You crushed
   this week's goals" nudge two days after finishing everything (`StretchGoalNudge.kt`, armed from
   the weekly-surface observer, re-checked when it fires), the share target
   (Phase 3), and Home Screen widgets (`widget/`), all redrawn by the app on every weekly-surface
   change (they run in-process, so they read the database directly, no App Group snapshot):
   - `WeekWidget`, responsive: small is iOS's Weekly Progress ring, medium its Progress Report
     (what's left), large the full goal list with the continue line.
   - `DailyActivityWidget`, the last 36 days in 4 rows of 9 like Profile's grid, outlined cells,
     drawn as one bitmap; "No training yet" until any of them has time. Any tracked second colors a
     day, in every grid (`DailyTrainingIntensity.ofSeconds`, iOS 2026-12-14).
   - `StatWidget`, one chosen stat (iOS's Training Stat) over a chess piece converted from iOS's
     SVGs, picked in `StatWidgetConfigActivity`. Launchers reopen it only on Android 12+; before
     that, an unset widget's tap opens the chooser, and a set one is changed by re-adding it.
   - Glance has no determinate ring, so `WidgetStyle.ring` draws one into a bitmap.
   Layouts are pinned by `WeekWidgetTest`.
   Per-goal reminders (iOS `ActivityReminder`) followed: set on a goal's details sheet (days,
   time, paused), stored per block on `activity_reminder` (days in iOS's 1 = Sunday numbering) so
   they last across weeks and go with the block. Each holds one inexact alarm for its next
   occurrence (`reminders/ActivityReminders.kt`); the receiver reads the block when it fires, so the
   text is never stale (iOS bakes it in at scheduling). As on iOS, a deleted (archived) plan's
   reminders keep firing. Re-armed with the weekly reminder after a reboot or clock change, cancelled by
   "Delete all data". Pinned by `ActivityReminderTest` (core) and `GoalDetailsTest`.
6. Suggest a plan, weekly coach (Gemini Nano where available), customizable Home, share cards,
   translations converted from the iOS `.xcstrings`.
   - **Suggest a plan, built 2026-11-12.** `PlanSuggestionEngine`, `RatingScale` and
     `planSuggestionHistory` are ported with their iOS tests, plus the builder's sheet
     (`SuggestPlanTest`). The free-text note followed (iOS `FocusNoteInterpreter`, its
     instructions word for word, `FocusNoteInterpreterTest`), read by Gemini Nano and offered only
     where the coach may run, so debug builds on Nano phones for now.
     Strategy and Visualization (iOS 2026-12-15, ids 9 and A, timed only) are pickable but never
     offered as focus areas here or read from the note: `ActivityType.suggestableFocusCodes` keeps
     iOS's six, apart from `pickableCodes` (`ActivityCategoriesTest`).
   - **Translations, built 2026-11-12.** pt-PT, es, pt-BR, nl, it, de and fr, generated by
     `tools/l10n/` (see its README). 231 strings reuse the iOS catalog; the other ~160 were drafted
     against the iOS glossaries. All of it awaits native review, as on iOS. `locales_config`
     offers a per-app language in system Settings.
   - Lint is a gate: `lintDebug` has no errors (2026-11-25), so a new one fails the build. The
     remaining warnings are accepted: plural hints on strings that mirror iOS's, German "in Folge"
     (correct: "in a row"), attributes newer than `minSdk`, KTX suggestions, and the target SDK.
   - **Customizable Home, built 2026-11-12.** The plan card stays pinned; below it the user's tiles
     (`HomeTile`/`HomeLayout`, ids identical to iOS, saved in DataStore so "Delete all data" keeps
     them). Wide tiles take a row, small ones pair up. Edited in `EditHomeSheet` (drag handles,
     add/remove, reset), opened from Home's top bar and Profile. iOS's in-place jiggle mode isn't
     ported: Android has no such convention. Pinned by `HomeLayoutTest` and `EditHomeTest`;
     drag-reordering needs a device check.
   - **Share cards, built 2026-11-12.** "Share my week" (week log's top bar) and "Share my library"
     (Resources' top bar): `WeekShareSummary`/`LibraryShareSummary` in Core (`ShareSummaryTest`),
     the cards in `feature/share/`, rendered through a graphics layer to a PNG in
     `cache/shares/` and handed to the system share sheet via a `FileProvider`. Pinned by
     `ShareCardsTest`.
   - **Weekly coach, built 2026-11-12, debug builds only.** Gemini Nano via ML Kit's Prompt API
     (beta, `com.google.mlkit:genai-prompt`), only on Nano 3 or newer (`ModelGate`; the version
     is read from `getBaseModelName()`, whose format Google doesn't document, so an unreadable
     name keeps the coach off and is logged under `GeminiNano`).
     - `core/coach/` ports iOS's pipeline with the prompts word for word: context builder,
       deterministic backstops (blitz/bullet, coach mentions while the gate is closed, an echoed
       wish, another goal's number), the verifier pass, the coaching gate, puzzle weakness and
       target change.
     - JSON in the prompt replaces Apple's guided generation; ML Kit's structured output is
       still alpha.
     - `app/coach/` holds the Nano adapter (a system prompt where supported, temperature 0.2)
       and `WeeklyTipService` (30 s timeout, silent on any failure).
     - **The tip is shown where the week is planned, not on the review** (iOS, 2026-11-23). Saving
       the review starts `WeeklyCoachTipGenerator` in the app's scope and closes; the tip is stored
       on the reviewed week's review (`WeeklyReview.CoachTip`: text, focus, target and a status,
       `NULL` until asked, `unavailable` when there was nothing to show, never retried). Plan This
       Week shows it in `CoachTipCard` (`feature/coach/`), waiting for the same run or starting
       one. If the week was committed before the review showed, Home's Last week tile shows it
       instead, and accepting there goes through `applyCoachTarget`. On Plan This Week, accepting
       only remembers the target: **every commit of the week applies it** to the plan's goal for
       the same activity in the same units, template included (`createWeeklyPlan` reads
       `acceptedCoachTarget`). The prompt says "the coming week". Pinned by `CoachTipTest`.
     - Pinned by `WeeklyTipCoachTest`, `CoachSignalsTest`, `CoachStoreTest`, `ModelGateTest`
       and `WeeklyCoachTest`.
     - When the coach stays silent in a debug build, a toast says why ("Coach skipped: …"), from
       the background run, and the reason is logged under `WeeklyCoach`.
     - Each launch asks AICore for the model when it's downloadable, so the first review
       normally has it (where the coach is on only, to spare everyone else a multi-gigabyte
       download). The status is logged under `GeminiNano`.
     - Tip *quality* is unverified: no emulator runs Nano, so it needs a Pixel 9 or newer, in
       English and each shipped language, before it leaves debug builds.
