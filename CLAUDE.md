# CLAUDE.md: context for AI assistants

Read this first. It records what was set up, decided and built across earlier sessions, and
what is still in progress, so a new session can continue without re-discovering it.
Engineering docs for each phase are in `docs/` (start with `docs/README.md`).

## 0. When the user types "continue"

Start the **next pending feature** of the social platform transformation (section 13): today that
is **feature 8, Create reel polish**. Don't ask first; the user has approved every feature so far
with "Yes, start feature N". Follow the working rules in 13.1 (small steps, test, commit, push each)
and end with the same kind of report as before (what it does, what was checked on the emulator and
what wasn't, test counts, commit table with hashes and push status, the next feature as a question).

## 1. The project

ReelCounter: an Android app (Kotlin, Jetpack Compose, Material 3, Hilt, Room, WorkManager) that
shows how much short-form video someone watches in TikTok, Instagram, YouTube and Facebook, and
lets friends compare. Backend: Supabase (Postgres + RLS, Auth, Realtime).

- **Counting is time-based, not per video.** Android's Usage Access (`UsageStatsManager`) gives
  foreground app time; reels = app time × short-form share ÷ seconds per reel
  (`core/domain/.../tracking/Estimator.kt`). There is no AccessibilityService and no overlay.
  Every figure is labeled Verified / Estimated / App time only / Not tracked.
- **Honesty rules (keep them):** estimates always show "≈" and a likely range; days with no
  data are null and shown as "No data", never as 0, and are left out of averages; app time is
  never called "reels time".
- Modules: `app`, `core/{common,data,database,datastore,designsystem,domain,model,network,preview,testing,tracking,ui,work}`,
  `feature/{auth,friends,insights,privacy,profile,settings,today,tracking}`. Features never depend on each other;
  navigation between them is wired in `app/.../navigation/ReelCounterNavHost.kt`.
- Package `com.reelcounter.app`; debug builds add `.debug`.


## 2. The user

- Builds this app and tests it themselves; not deeply familiar with Android tooling, so give
  step-by-step instructions (Windows 11, PowerShell/Git Bash).
- Wants to use the app on their own phone (realme 9 5G Speed Edition, Android 11+) via an APK.
  USB debugging never worked on their cable/port ("Device Descriptor Request Failed").
- Earlier asked for a QA checklist with the rule "don't modify code"; that rule applied to that
  task only. Later explicitly asked for a full UI redesign and new features.

## 3. Local environment (this PC)

- Project: now at `D:\Reel-Counter-main` (earlier `C:\Users\USER\Desktop\...` and OneDrive), a git repo pushed to
  https://github.com/avishakh26/ReelCounterApp (public, branch `main`). `.gitignore` keeps out
  `secrets.properties`, `local.properties`, `*.apk`, `bin/` and `*.local.txt` (demo password).
- JDK 19 on PATH (Gradle needs 17+). JDK tools: `C:\Program Files\Java\jdk-19\bin`.
- Android SDK installed by CLI at `%LOCALAPPDATA%\Android\Sdk` (platform-tools, emulator,
  `platforms;android-37.0`, `build-tools;37.0.0`, `system-images;android-36;google_apis_playstore;x86_64`).
  `local.properties` points at it. Android Studio is NOT installed.
- Emulator AVD: `ReelCounter_API36` (Pixel 7). Start:
  `"$LOCALAPPDATA/Android/Sdk/emulator/emulator.exe" -avd ReelCounter_API36 -gpu auto -no-boot-anim` (run in background).
- **`COMPILE_SDK` must be 37** in `build-logic/convention/src/main/kotlin/com/reelcounter/buildlogic/KotlinAndroid.kt`.
  Another tool on this PC once changed it to 36 and broke the build (AndroidX deps require 37).
  The comment above it ("Highest platform available…") was added by that tool.
- Git Bash quirks: set `MSYS_NO_PATHCONV=1` for `adb shell` paths like `/sdcard/...`; Windows
  Python needs `cygpath -w` paths; complex Python inside bash heredocs can break: write the
  script to a file and run it.



## 4. Backends and `secrets.properties`

`secrets.properties` (git-ignored, repo root) sets `SUPABASE_URL` and `SUPABASE_PUBLISHABLE_KEY`.
The build refuses secret/service_role keys and allows plain http only for localhost,
127.0.0.1 and 10.0.2.2.

- **Hosted project (current setting, used by the phone APK):** `https://gsdzfjylnwbtxatmfglf.supabase.co`.
  The publishable key is in `secrets.properties`. Auth: Email provider ON, "Confirm email" OFF
  (found under Authentication → Sign In / Providers → **User Signups**, not inside the Email panel),
  so sign-up logs straight in. The first 3 migrations were applied by pasting `hosted-setup.sql`.
  The user pasted their **secret** key in chat once; they were told to delete/rotate it. Never use or store it.
- **Local Docker backend:** `npx supabase start` (from repo root). API `http://127.0.0.1:54321`,
  Studio `:54323`, Mailpit (catches all emails/codes) `:54324`. Local publishable key:
  `npx supabase status -o json`. For the emulator or a USB/Wi-Fi-debugging phone use
  `SUPABASE_URL=http://127.0.0.1:54321` plus `adb reverse tcp:54321 tcp:54321` (re-run after adb restarts).
  Apply new migrations locally with `npx supabase migration up`.
- Local test accounts exist (`qa.redesign@example.test` with username `qa_tester`, `demo@reelcounter.test`,
  `friend.one@example.test` = `maya.reels`, `stranger.two@example.test` = `leo_watch`). The demo login is in
  `demo-login.local.txt`. Local data: qa_tester and maya.reels are friends; maya has a week of
  estimated activity rows. Don't print passwords in chat.

## 5. Build, test, install

```bash
./gradlew assembleDebug testDebugUnitTest :core:model:test :app:lintDebug
```
Last full run: build OK, 105/105 unit tests pass, lint 0 issues (before the friends work below).
APK: `app/build/outputs/apk/debug/app-debug.apk`; the copy given to the user is `ReelCounter.apk`
(built against the hosted project).
**Build the user's APK with `./gradlew assembleDebug -PreelCounting=false`.** That merges
`app/src/withoutCounting/AndroidManifest.xml`, which removes the reel-counting accessibility service:
the user's phone (Play Protect) refused to install the APK that declares it. `ReelCountingStatus.isAvailable`
is then false and the app skips the CountReels setup step, the disclosure bullet and the Reel counting card,
falling back to estimates. Verify with `aapt2 dump xmltree <apk> --file AndroidManifest.xml | grep -ci accessibility` → 0. Install: `adb -s emulator-5554 install -r <apk>`.
Screenshots: `adb exec-out screencap -p > file.png`. Tap by text: `uiautomator dump` then parse bounds.

**Release APK (2026-11-04):** `./gradlew assembleRelease -PreelCounting=false` → ~3.3 MB (R8 + resource
shrinking; debug is ~27 MB). Verified on the emulator: sign-in, profile setup and all tabs work after R8.
Signing reads git-ignored `keystore.properties` (+ `*.jks`); without it, release is signed with the debug
key (warning printed). Steps for the user: `docs/building-release-apk.md`. Release = `com.reelcounter.app`,
a separate app from debug `.debug`. Release blocks plain http, so testing it on the local backend needs a
temporary `app/src/release/` copy of the debug network config (delete afterwards).
- The project now lives in `C:\Users\USER\OneDrive\Desktop\Reel-Counter-main`. Local Supabase containers made
  at the old path fail (kong mount error, port 54321 dead): `npx supabase stop` then `npx supabase start` fixes it (data kept).
- Navigation: bottom bar on narrow windows, side rail from 600 dp wide (landscape/tablets), in `ReelCounterApp.kt`.
  Content widths: `Spacing.contentMaxWidth` (640) and `Spacing.formMaxWidth` (560).

## 6. UI redesign (done)

Design system in `core/designsystem` (all screens use it; no hard-coded colors or sizes):
- Colors (`theme/Color.kt`): neutral background `#F6F6F8`, cards `surfaceContainerLowest` (white;
  raised in dark), hairline `outlineVariant` borders, one accent `#5B4CDB` (dark `#A99FFF`).
  Dynamic color is OFF by default. Metric category colors in `theme/MetricColors.kt`.
- Type (`theme/Type.kt`): **all letterSpacing in `em`.** Mixing `sp` and `em` crashes text-field
  label animation ("Cannot perform operation for Sp and Em").
- `Spacing` (4 dp grid, `screen` = 20 dp), `Shape` (buttons 12, cards 18, dialogs 24).
- Components: `RcButton/RcOutlinedButton/RcTonalButton/RcTextButton` (sizes Regular/Small),
  `RcCard`, `RcListCard`, `RcListRow`, `RcSwitchRow`, `RcRadioRow`, `RcDivider`, `RcSectionHeader`,
  `RcIconTile`, `RcBanner`, `RcStatusPill` (`RcTone`), `RcBarChart`/`RcBar`, `RcProgressBar`,
  `RcSegmentedControl`, `RcScreenHeader` (large title for top-level tabs), `RcTopAppBar` (nested screens),
  state views, skeletons. Icons only via `icon/RcIcons.kt`.
- `core/ui`: `DaySummary` + `summarize()` (null = no data), `PlatformActivityRow`/`Card`,
  `PlatformMonogram`, `formatAppTime`, `formatCompactAppTime`, `formatCount`.
- Today: greeting + avatar (opens Settings tab), hero (≈ reels, range hidden when low == high,
  app time, yesterday's total), 7-day chart, by-app list. `TodayViewModel` takes `ProfileRepository`.
- Insights: real data from the last 14 days via `TrackingRepository.observeDay` (`InsightsViewModel`, tests added).
- Backup of all sources before the redesign:
  `C:\Users\USER\AppData\Local\Temp\claude\...\scratchpad\backup-before-redesign.tar` (session temp; may be gone).

## 7. Friends feature (DONE, 2026-10-29)

- Migration `supabase/migrations/20261029120000_friend_activity_and_suggestions.sql` (applied locally; the
  user was asked to paste it into the hosted SQL Editor once): statement-level triggers send event
  `activity` `{"user_id"}` on each friend's `friendships:<id>` channel; `suggest_friends()`;
  `friends_sharing_presence()`.
- App: `FriendActivityRemoteDataSource` (reads view `daily_activity_totals`), `FriendActivityRepository`
  (`DefaultFriendActivityRepository`, fake in core:testing), `RealtimeRemoteDataSource.friendsChannel`
  (one channel, two events), `RealtimeCoordinator` passes activity events on.
- **Presence bug fixed:** joining a friend's presence channel without permission made supabase-kt retry
  forever and drop the whole websocket every ~37 s (killing live updates). The coordinator now joins only
  ids from `friends_sharing_presence()`.
- UI: Friends tab = search + segmented Friends | Requests | Suggestions; friend rows show today's ≈ reels;
  tap → `FriendDetailScreen` (hero, 7-day chart, by app, live). Friends is a nested graph `FriendsGraph`.
- YouTube/Facebook now estimate by default (decision D1 revised; `PlatformCatalog.estimateByDefault = true`).
- Testing note: `uiautomator dump` on the emulator can send a stray Back and jump to the Today tab; don't
  mistake that for an app bug. Reinstalling over a running app restores old nav state (can look broken).

## 8. Real per-video reel counting (BUILT 2026-10-29; not yet verified on real apps)

- `ReelAccessibilityService` (core:tracking/counting) + config `res/xml/core_tracking_reel_counter_accessibility.xml`
  (only the 8 platform packages; reads view ids, bounds, list positions, scroll direction; never text).
  Feeds: YouTube `reel_recycler` (+1 s polling), Instagram `clips_viewer_view_pager`, TikTok `viewpager`,
  Facebook = generic full-screen vertical pager. Logic in pure `ReelSwipeDetector` (core:domain, tested).
  **Minimum watch time (2026-11-03):** a video counts only after 3 s on screen (`DEFAULT_MIN_WATCH_MS`);
  the service calls `commitDue` on its 1 s poll and `onFeedHidden` when the feed/app leaves the screen
  (too-brief videos are dropped). User chose to keep estimates as the labeled fallback where counting
  can't run (their phone APK without the service, days before counting was on).
- `ReelCountingRecorder` (domain) → `DefaultReelCountingRecorder` (core:data, also an AppInitializer):
  stores counts in Room `reel_counts` (DB v3), keeps `countingSinceMs`/`countingStoppedAtMs` in
  TrackingPreferences. A rebind gap with no tracked-app use keeps the run. `ReelCountingStatus` reads
  Settings.Secure enabled services.
- `UsageIngestor`: platform-day is COUNTED only if counting ran since before that day's first use
  (`activeCountingSinceMs`), else the estimate. New `MetricQuality.COUNTED` / `PlatformMetric.Counted`
  (plain number, no badge). Server migration `20261029130000_counted_reels.sql` (enum value + view column
  `counted_reels`) applied locally, NOT on hosted yet.
- UI: setup step `CountReels` (restricted-settings help for Android 13+ sideloads), Tracking & apps
  "Reel counting" card, disclosure v3 (bullet about counting), platform logos via `PlatformLogo`: bundled vector tiles `core/ui/res/drawable/core_ui_logo_*.xml` (Simple Icons glyphs, CC0), always shown, even if the app isn't installed.
- Emulator limits: its YouTube (19.17) is outdated and can't load Shorts; other apps not installed.
  `uiautomator dump` unbinds accessibility services: never use it while testing counting.

## 9. iPhone app: REMOVED (2026-11-05)

A SwiftUI iPhone app was built in `ios/` on branch `ios-app` (2026-10-29..31); the user asked to remove
all iOS work, so `ios/` and `.github/workflows/ios.yml` were deleted (still in git history before that
commit). Don't re-add iOS unless asked. Android work done on the same branch stays:
- `gradlew` marked executable (Android CI on `main` failed with exit 126 without it).
- Android **Delete account** (Settings → Account; `AuthRepository.deleteAccount`; Google Play requires it),
  backed by migration `20261029140000_delete_account.sql` (`delete_my_account()`). DB tests in
  `supabase/tests/pglite/run.mjs`.

## 10. Bug-hunt fixes (2026-10-30, branch `ios-app`)

QA on the emulator (local backend, two accounts) plus probing the hosted project found 10 bugs; all fixed:
- **Hosted Supabase was missing migrations 20261029120000/130000/140000** (+ new 20261030120000). One paste
  file `hosted-update.sql` (generated from those migrations; `supabase/tests/pglite/hosted-update-check.mjs`
  checks it applies in one go on a hosted-setup.sql database). The user still has to run it.
- App now degrades on an outdated server: friends' totals retry without `counted_reels` on SQLSTATE 42703
  (`SupabaseFriendActivityRemoteDataSource`); PGRST202/42883/42703 map to `SocialError.ServerOutdated` /
  `AuthError.ServerOutdated` with "needs its latest database update" messages.
- Delete account: delete_my_account first, then remove avatar files (session still accepted). Verified the
  photo can be removed after the user row is gone.
- New migration `20261030120000_privacy_change_notify.sql`: changing activity_visibility/stealth_mode sends
  `activity` to friends, so open friend pages update live. FriendDetail has working pull-to-refresh again.
- Daily averages leave out today until it's over (`daysForAverage` in core/ui), unless today is the only day.
- Profile editor asks "Discard changes?" when leaving with edits (`hasUnsavedChanges`).
- `UsageIngestor` takes `InstalledApps`: no zero rows for tracked apps that aren't installed (shown as
  "App isn't installed" instead of "≈ 0"); time recorded before uninstalling is kept.
- No reel-counting promises in builds without the service (Today setup card, disclosure); sign-up subtitle no
  longer promises an emailed code; "about 1 reel" plurals in chart labels.
- Android: 170 unit tests pass with -PwarningsAsErrors=true; DB tests 144 pass.

## 11. History and week charts (2026-10-31, branch `ios-app`)

User: previous days' reels weren't visible (only today, "1 of 7 days with data"). Causes and fixes:
- `UsageIngestor.BACKFILL_DAYS` 1 → 6: a first read (fresh install) reads the past week of Android usage
  history. Disclosure text says "past week"; `CURRENT_DISCLOSURE_VERSION` 3 → 4 (everyone re-accepts).
- Stable device id per phone + account: `DeviceIdProvider` (core:domain) → `AndroidDeviceIdProvider`
  (core:tracking): UUID.nameUUIDFromBytes("reelcounter-device:" + ANDROID_ID + ":" + userId), random if no
  ANDROID_ID. A reinstall upserts over its earlier rows instead of adding a second device (friends saw sums).
  `SyncPreferencesStore.adoptOwner/switchOwner(userId, deviceId, coverageStartDate)`.
- `SyncState.coverageStartDate` (day this install began): `ActivitySyncer` skips uploading read-back days
  (before it) that the server already has from another device id (`daysFromOtherDevices`), so rows from
  installs before this change aren't doubled. Days since the install are always uploaded.
- `AccountHistory` (core:data): own `daily_activity_totals` for 14 days, refreshed with
  `TrackingRepository.refresh()`; `observeDay` shows them for days with no local rows (local always wins).
- `RcBarChart`: a number over every bar with data; `selectedIndex`/`onBarClick`. `DayDetail` (core/ui)
  shows a picked day's reels/range/app time under the chart on Today, Insights and friend pages. Today's
  "By app" switches to the picked day ("By app on Thursday"; `TodayUiState.Content.weekActivities`).
- Emulator note: with Docker + Gradle running the AVD ran out of RAM (heavy swap) and showed spurious
  "isn't responding" dialogs on 15–20 s cold starts; `adb reboot` fixed it. Not an app bug.
- 173 unit tests pass with -PwarningsAsErrors=true.

## 12. Other files made for the user

- `MANUAL_TEST_CHECKLIST.md`: 67 manual QA cases (written before the redesign; screens changed since).
- `hosted-setup.sql`: the first 3 migrations combined for the hosted SQL Editor.
- `hosted-update.sql`: every later migration combined, to paste once on the hosted project.
- `demo-login.local.txt`: local-only demo login.

## 13. Social platform transformation (IN PROGRESS, started 2026-12-04, branch `main`)

The user asked to turn ReelCounter into an Instagram-style app: 5 tabs (Home, Reels, Create+, Explore,
Profile), photo/video/reel posts, 24 h stories, follow/requests/blocking/reporting, likes, comments,
replies, saves, shares, notifications, explore/search, profile stats; privacy enforced in the backend;
no mock data. Plan, decisions and build order: `docs/social-platform-plan.md` (section 4 = 13 features).
At the very end: a final report (audit, architecture, features, screenshots, test results, bugs, build
results, performance, DB/API changes, commit history with hashes and push confirmation).

### 13.1 Working rules (user's standing order, also in auto-memory)
- Per small step: implement, test, fix, re-test, check `git diff`, commit, push to `origin main`, check
  `git status -sb` shows no "ahead". Stage only relevant files. One task per commit; per feature at least
  a `feat:` commit and a `test:` (or `fix:`) commit, pushed each time. No empty commits, no force-push.
  Commit-message trailer: the attribution line the session's system reminder gives.
- Keep a commit table (hash, message, pushed) in each report.
- Build check: `./gradlew testDebugUnitTest :core:model:test :app:assembleDebug :app:lintDebug -PwarningsAsErrors=true`
  (takes ~3-5 min: run it with a log file, e.g. `> scratchpad/full.log 2>&1`, then grep `BUILD|^e:|FAILED`).
  Count tests from `build/test-results/**/TEST-*.xml`. Stale incremental errors: `./gradlew --stop` and clean the module.
- DB tests: `cd supabase/tests/pglite && node run.mjs` (370 checks after feature 7). New checks go in a
  scratch file inserted before the line `console.log(`\n${passes} passed...` with `sed -i "<line-1>r file" run.mjs`.
  Helpers there: `as(user, fn)`, `rpc(user, sql, args)`, `report(ok, name)`, `expectError(name, user, sql, args, code)`.
  Give each section its own uuid prefix (used so far: ...0f0150xx feed, 0f0160/61 profile, 0f0170/71 reels).
- Apply a new migration locally: `docker exec -i supabase_db_reelcounter psql -U postgres -v ON_ERROR_STOP=1 < file.sql`
  and register it: `insert into supabase_migrations.schema_migrations (version, name) values (...)`.
- Emulator check after each feature (local backend, `adb reverse tcp:54321 tcp:54321`, account demo_user,
  login in `demo-login.local.txt`). adb is `/c/Users/USER/AppData/Local/Android/Sdk/platform-tools/adb.exe`
  (not on PATH). Cold start can take ~15 s: screenshot before tapping. A test video can be made with
  `adb shell screenrecord --time-limit 6 --size 720x1280 /sdcard/Movies/x.mp4` plus a MEDIA_SCANNER_SCAN_FILE
  broadcast (reel1.mp4 already exists; it shows the app's splash screen, which looks confusing in screenshots).
- A Bash safety check sometimes blocks long heredoc commands as a possible `rm`: resend in smaller
  pieces or write files with the Write tool.

### 13.2 Done (all pushed)
| # | Feature | Key pieces | Commits |
|---|---|---|---|
| 1 | Social graph | migration `20261204120000_follow_graph.sql` (follows, requests, `account_private`, counters, `private.can_view_content`), FollowRepository, follow lists/requests UI | before 423f408 |
| 2 | Content schema and storage | `20261205120000_posts_and_media.sql` (posts, post_media, hashtags, private `posts` bucket), PostRepository upload pipeline | before 423f408 |
| 3 | Create post | `feature/create` (Photos/Video/Reel, picker, reorder, caption, progress, View post) | 423f408 5d95879 746350d |
| 4 | Engagement | `20261206120000_engagement.sql` (likes, saves, shares, comments+replies, comment likes, `post_engagement`), EngagementRepository, `core/ui/post/EngagementBar`, `feature/post` (post detail = actions + comments; no media shown yet) | 95e03e8 3712215 9def5dd 1a404d1 3f59efd 2c17ea2 |
| 5 | Home feed | `20261207120000_home_feed.sql`, FeedRepository (signed URLs via `FeedRemoteDataSource.signedUrls`, cached), `feature/feed` (Feed tab = start screen, pager, like/save, pull to refresh, paging) | 57001ff d9ec1b7 2af2b70 5853166 b9b3143 162092e |
| 6 | Profile and stats | `20261208120000_profile_overview.sql` (`profile_overview`, `profile_posts`), ProfilePageRepository, `feature/profile/page` (stats, follow button, private lock, 3-column grid; route `ProfilePageRoute(userId?)`, opened from the Feed header icon and post authors) | dd2ffa7 2b413b1 4a3ed75 fe89d6b e7d974c e38471d |
| 7 | Reels | `20261209120000_reels.sql` (`reels_feed`, `post_views`, `record_view`), ReelsRepository, `feature/reels` (Reels tab, Media3 1.11.1 PlayerView, one player, double-tap like, save, mute, follow, views); `MediaColors` in designsystem | f0583c0 b1ac11f df7cf88 fbbe932 0adac50 2ce615d |

State after feature 7: 406 unit tests, 0 failures; lint clean; 370 DB checks pass.
Bottom bar is temporary: Feed, Reels, Today, Insights, Friends, Settings (6 tabs) plus an interim "+"
FAB for Create (hidden on Reels). Feature 13 turns this into the planned 5 tabs.

### 13.3 Next (in order)
8. **Create reel polish** (next): preview the picked video, check length (90 s) and size before upload,
   pick/confirm the cover frame (thumbnail), hashtags shown; reels currently publish through the Reel tab
   of `feature/create` and get an auto thumbnail from `AndroidMediaProcessor`.
9. Stories (24 h, viewers, reactions, replies) · 10. Notifications (in-app center, unread badge; no FCM yet)
· 11. Explore and search · 12. Settings and account (blocked list, notification prefs, delete content)
· 13. 5-tab shell, polish, performance · then the final report.

Known follow-ups to fold in: post detail should show the media, caption and author; a share button once
posts have a link; follow-list rows should open profiles; the Followers list opened from a profile
highlights the Friends tab; video playback in the home feed (now thumbnail + badge only).

### 13.4 Hosted backend and phone APK
- Hosted Supabase still lacks migrations 20261204120000, 20261205120000, 20261206120000, 20261207120000,
  20261208120000 and 20261209120000. Before the next phone APK: regenerate a combined paste file
  (like `hosted-update.sql`), have the user paste it, and check it applies in one go.
- `secrets.properties` currently points at the **local** backend; restore the hosted URL and key
  before building a phone APK (`./gradlew assembleDebug -PreelCounting=false` or the release build).
