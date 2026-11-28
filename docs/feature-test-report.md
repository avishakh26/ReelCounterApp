# Feature test report (2026-11-28)

Each feature was checked the same way: read the code, write tests for its normal path, invalid and
empty input, limits, errors, duplicate taps, loading states and live updates, run them, fix any
failure, run the suite again, then commit. The results below come from the JUnit result files of
the final full run, not from memory.

## Summary

| Check | Result |
|---|---|
| `./gradlew assembleDebug testDebugUnitTest :core:model:test :app:lintDebug -PwarningsAsErrors=true` | BUILD OK |
| Android unit tests | **223 / 223 pass** (44 new this round) |
| Android lint | 0 issues |
| Database tests (`supabase/tests/pglite/run.mjs`: migrations, constraints, RLS) | **144 / 144 pass** |
| `hosted-update.sql` applies on a `hosted-setup.sql` database | PASS |

## Feature checklist

| Feature | Code inspected | Tests | Result | Commit |
|---|---|---|---|---|
| Sign in, sign up, email code | yes | existing 13 | PASS | (existing) |
| Forgot password / set new password | yes | 11 new | PASS | `db5d082` |
| Friends list, search, requests, suggestions | yes | existing 12 | PASS | (existing) |
| Friend detail (week chart, live updates, refresh, unfriended) | yes | 9 new | PASS after fix | `758fdef` |
| Day totals (`summarize`): no data stays null, ranges, estimate flag | yes | 6 new | PASS | `db5d082` |
| Settings: sign out, delete account, in-flight and double-tap | yes | 6 new | PASS | `758fdef`, `5e124c9` |
| Tracking settings: pause, per-app toggles, estimate overrides, reset | yes | 7 new | PASS | `db5d082` |
| Tracking setup (disclosure, usage access, counting step) | yes | existing 10 | PASS | (existing) |
| Today | yes | existing 6 | PASS | (existing) |
| Insights: weeks, sorting, app-time-only, day rollover | yes | 2 existing + 4 new | PASS | `5e124c9` |
| Privacy | yes | existing 8 | PASS | (existing) |
| Profile editor | yes | existing 7 | PASS | (existing) |
| Background sync (`lastSyncMs`, periodic sync work) | yes | 1 new | PASS | `db5d082` |
| Usage ingest, reel counting, account data guard | yes | existing 23 | PASS | (existing) |
| Domain rules (credentials, estimator, swipe detector, sessions) | yes | existing 48 | PASS | (existing) |

## Problems found and fixed

1. **The debug build failed** (`mergeLibDexDebug`: "different roots"). Build output still held
   paths from the project's old folder (`C:\Users\USER\Desktop\...`). Fixed with `./gradlew clean`.
   This was an environment problem, not a code problem.
2. **`FriendDetailViewModel` couldn't be unit tested.** It read its argument with `toRoute()`,
   which needs `android.os.Bundle`. It now reads `userId` from `SavedStateHandle` by the route's
   field name. Navigation stores the value under that same key, so app behaviour is unchanged.
3. **A test bug in `SettingsViewModelTest`.** The view model was created before the test
   dispatcher was installed, so its coroutines never ran. It is now created lazily.

The tests found no behaviour bugs in the features.

## Limitations (not verified)

- These are JVM unit tests with fakes for the server and Android services. Nothing was run on the
  emulator or on a phone in this round: no Compose UI tests, no end-to-end tests against Supabase.
  The `FriendDetailViewModel` argument change should get one manual check: open a friend from the
  Friends tab.
- `ActivitySyncWorker` and the new periodic sync in `TrackingWork` compile, but WorkManager
  scheduling isn't unit tested (that needs `work-testing` or a device).
- `ActivitySync.lastSyncMs` is tested but isn't shown anywhere in the app yet.
- Each row below is one automated test. The steps and preconditions are in that test's code; the
  test name states the scenario and the expected result.

## Test cases

### Data layer (auth, profile, friends, sync, ingest, counting) (`core/data`): 62/62 pass

| ID | Test class | Scenario / expected result | Result |
|---|---|---|---|
| DATA-01 | DefaultAuthRepositoryTest | signing out offline still signs out and clears a pending reset | PASS |
| DATA-02 | DefaultAuthRepositoryTest | signing in moves to SignedIn | PASS |
| DATA-03 | DefaultAuthRepositoryTest | an unconfigured build reports NotConfigured and makes no calls | PASS |
| DATA-04 | DefaultAuthRepositoryTest | sign-up records the age gate and reports whether verification is needed | PASS |
| DATA-05 | DefaultAuthRepositoryTest | a wrong reset code clears the pending flag and maps the error | PASS |
| DATA-06 | DefaultAuthRepositoryTest | a failed deletion offline keeps the user signed in and reports it | PASS |
| DATA-07 | DefaultAuthRepositoryTest | deleting the account signs out | PASS |
| DATA-08 | DefaultAuthRepositoryTest | a reset code signs in into PasswordResetPending until the new password is saved | PASS |
| DATA-09 | RemoteErrorMappingTest | database codes from the migration map to profile errors | PASS |
| DATA-10 | RemoteErrorMappingTest | weak password keeps the server's reasons | PASS |
| DATA-11 | RemoteErrorMappingTest | connectivity problems are network errors | PASS |
| DATA-12 | RemoteErrorMappingTest | auth error codes map to domain errors | PASS |
| DATA-13 | DefaultProfileRepositoryTest | a new avatar is uploaded to the user's folder and the old one deleted | PASS |
| DATA-14 | DefaultProfileRepositoryTest | loads the profile when signed in and clears it on sign-out | PASS |
| DATA-15 | DefaultProfileRepositoryTest | a failed load is reported, and refresh retries | PASS |
| DATA-16 | DefaultProfileRepositoryTest | if saving fails after upload, the uploaded file is removed and the old one kept | PASS |
| DATA-17 | DefaultProfileRepositoryTest | invalid input is rejected before any network call | PASS |
| DATA-18 | DefaultProfileRepositoryTest | username checks skip the server for malformed names | PASS |
| DATA-19 | DefaultFriendsRepositoryTest | a successful action refreshes the lists, a failed one doesn't | PASS |
| DATA-20 | DefaultFriendsRepositoryTest | connections are split into friends, incoming and outgoing on sign-in | PASS |
| DATA-21 | DefaultFriendsRepositoryTest | nothing is sent when the backend isn't configured | PASS |
| DATA-22 | DefaultFriendsRepositoryTest | server answers map to request results | PASS |
| DATA-23 | DefaultFriendsRepositoryTest | search results carry the relationship | PASS |
| DATA-24 | DefaultFriendsRepositoryTest | signing out forgets the lists | PASS |
| DATA-25 | DefaultFriendsRepositoryTest | a failed refresh keeps the last list, and fails only with nothing to show | PASS |
| DATA-26 | DefaultFriendsRepositoryTest | errors map to what the user can act on | PASS |
| DATA-27 | FriendActivityMappingTest | app time without a count stays app time only, never a zero count | PASS |
| DATA-28 | FriendActivityMappingTest | a day with nothing measured is unavailable | PASS |
| DATA-29 | FriendActivityMappingTest | a verified count wins over an estimate from another device | PASS |
| DATA-30 | FriendActivityMappingTest | an estimate keeps its count, range and app time | PASS |
| DATA-31 | AccountDataGuardTest | the same account signing in again keeps its data | PASS |
| DATA-32 | AccountDataGuardTest | another account erases the previous account's data and consent | PASS |
| DATA-33 | AccountDataGuardTest | the first account adopts what is already recorded | PASS |
| DATA-34 | AccountDataGuardTest | after a reinstall the account gets the same device id again | PASS |
| DATA-35 | ActivitySyncerTest | registers the device once, uploads absolute rows and marks them synced | PASS |
| DATA-36 | ActivitySyncerTest | one invalid row is parked and the rest still go up | PASS |
| DATA-37 | ActivitySyncerTest | read-back days already on the server from an earlier install aren't uploaded twice | PASS |
| DATA-38 | ActivitySyncerTest | a row changed during upload stays dirty for the next sync | PASS |
| DATA-39 | ActivitySyncerTest | offline leaves everything dirty and asks to retry | PASS |
| DATA-40 | ActivitySyncerTest | data still owned by another account is never uploaded | PASS |
| DATA-41 | ActivitySyncerTest | nothing is uploaded when signed out or without upload consent | PASS |
| DATA-42 | ActivitySyncerTest (new) | last sync time is set only by a successful sync | PASS |
| DATA-43 | ActivitySyncerTest | days since this install began are always uploaded | PASS |
| DATA-44 | DefaultReelCountingRecorderTest | a rebind after a tracked app was used in the gap restarts the run | PASS |
| DATA-45 | DefaultReelCountingRecorderTest | while stopped, counting isn't active | PASS |
| DATA-46 | DefaultReelCountingRecorderTest | a rebind with no tracked app used in between keeps the counting run | PASS |
| DATA-47 | DefaultReelCountingRecorderTest | counted reels are stored per day and app | PASS |
| DATA-48 | UsageIngestorTest | when the log expired between reads, the missing days are a gap, not zero | PASS |
| DATA-49 | UsageIngestorTest | apps that aren't installed get no row, unless they were used | PASS |
| DATA-50 | UsageIngestorTest | untracked platforms are neither read into sessions nor given rows | PASS |
| DATA-51 | UsageIngestorTest | changing estimation settings keeps counted days counted | PASS |
| DATA-52 | UsageIngestorTest | reading again changes nothing, so overlapping reads can't double count | PASS |
| DATA-53 | UsageIngestorTest | nothing is read without consent or usage access | PASS |
| DATA-54 | UsageIngestorTest | counting turned on after the day's use began falls back to the estimate | PASS |
| DATA-55 | UsageIngestorTest | time spent while paused is never recorded | PASS |
| DATA-56 | UsageIngestorTest | first read backfills yesterday and records today, estimating TikTok and YouTube | PASS |
| DATA-57 | UsageIngestorTest | revisions keep growing even if the clock is turned back | PASS |
| DATA-58 | UsageIngestorTest | changing estimation settings recomputes recent days only | PASS |
| DATA-59 | UsageIngestorTest | a session across midnight counts on both days | PASS |
| DATA-60 | UsageIngestorTest | days older than two days are frozen and never recomputed | PASS |
| DATA-61 | UsageIngestorTest | an app still open is extended by the next read | PASS |
| DATA-62 | UsageIngestorTest | with counting on before the day's use, the day shows the counted reels | PASS |

### Domain rules (credentials, profile, estimator, swipe detector, sessions) (`core/domain`): 48/48 pass

| ID | Test class | Scenario / expected result | Result |
|---|---|---|---|
| DOMA-01 | CredentialRulesTest | password length is the only rule | PASS |
| DOMA-02 | CredentialRulesTest | password limit counts bytes, as bcrypt does | PASS |
| DOMA-03 | CredentialRulesTest | blank and malformed emails are rejected | PASS |
| DOMA-04 | CredentialRulesTest | valid emails pass, after trimming | PASS |
| DOMA-05 | CredentialRulesTest | otp input keeps digits only, capped at six | PASS |
| DOMA-06 | ProfileRulesTest | display names are trimmed with whitespace collapsed, and blank becomes null | PASS |
| DOMA-07 | ProfileRulesTest | valid usernames pass | PASS |
| DOMA-08 | ProfileRulesTest | invalid usernames report the specific problem | PASS |
| DOMA-09 | ProfileRulesTest | usernames are normalized to trimmed lowercase | PASS |
| DOMA-10 | ProfileRulesTest | display name and bio limits match the database | PASS |
| DOMA-11 | ProfileRulesTest | bio keeps inner line breaks but drops surrounding blank space | PASS |
| DOMA-12 | DayBucketerTest | the zone timeline applies each change from its time onward | PASS |
| DOMA-13 | DayBucketerTest | travel dates sessions in the zone where they happened | PASS |
| DOMA-14 | DayBucketerTest | the spring DST day is 23 hours long | PASS |
| DOMA-15 | DayBucketerTest | the autumn DST day is 25 hours long | PASS |
| DOMA-16 | DayBucketerTest | before the first recorded zone, the first recorded zone applies | PASS |
| DOMA-17 | DayBucketerTest | the same instant can fall on different dates in different zones | PASS |
| DOMA-18 | DayBucketerTest | a session across midnight is split between the two days | PASS |
| DOMA-19 | EstimatorTest | out-of-range overrides are clamped | PASS |
| DOMA-20 | EstimatorTest | the range always contains the estimate | PASS |
| DOMA-21 | EstimatorTest | sessions shorter than the minimum are ignored when aggregating | PASS |
| DOMA-22 | EstimatorTest | user overrides narrow the range around the user's own values | PASS |
| DOMA-23 | EstimatorTest | no app time means zero reels | PASS |
| DOMA-24 | EstimatorTest | defaults alone are not user-adjusted | PASS |
| DOMA-25 | EstimatorTest | defaults give app time times share over seconds per reel | PASS |
| DOMA-26 | ReelSwipeDetectorTest | one swipe's burst of scroll events counts once, after the feed is still | PASS |
| DOMA-27 | ReelSwipeDetectorTest | coming back after a long break counts the video on screen again | PASS |
| DOMA-28 | ReelSwipeDetectorTest | leaving a video that reached the threshold counts it, even between screen checks | PASS |
| DOMA-29 | ReelSwipeDetectorTest | leaving the feed too soon drops the video | PASS |
| DOMA-30 | ReelSwipeDetectorTest | apps are counted separately | PASS |
| DOMA-31 | ReelSwipeDetectorTest | a video counts only once it has been on screen for three seconds | PASS |
| DOMA-32 | ReelSwipeDetectorTest | swiping back to a video counts it again, staying put doesn't | PASS |
| DOMA-33 | ReelSwipeDetectorTest | watching twenty videos for four seconds each counts twenty | PASS |
| DOMA-34 | ReelSwipeDetectorTest | with no threshold a video counts as soon as it fills the screen | PASS |
| DOMA-35 | ReelSwipeDetectorTest | leaving the feed after watching long enough counts the video once | PASS |
| DOMA-36 | ReelSwipeDetectorTest | quick swipes past videos don't count them | PASS |
| DOMA-37 | ReelSwipeDetectorTest | staying on one video for a minute counts it once | PASS |
| DOMA-38 | SessionBuilderTest | a pause without a matching resume is ignored, as at the start of a re-read window | PASS |
| DOMA-39 | SessionBuilderTest | apps still in the foreground get an open session up to the window end | PASS |
| DOMA-40 | SessionBuilderTest | events are processed in time order whatever order they arrive in | PASS |
| DOMA-41 | SessionBuilderTest | moving between two screens of one app stays one session | PASS |
| DOMA-42 | SessionBuilderTest | a longer gap starts a new session | PASS |
| DOMA-43 | SessionBuilderTest | resume then pause is one session | PASS |
| DOMA-44 | SessionBuilderTest | shutdown ends sessions, and a startup without shutdown ends them at the last event | PASS |
| DOMA-45 | SessionBuilderTest | two apps in split screen are tracked independently | PASS |
| DOMA-46 | SessionBuilderTest | untracked apps are ignored | PASS |
| DOMA-47 | SessionBuilderTest | a quick pause-resume of the same app is merged | PASS |
| DOMA-48 | SessionBuilderTest | screen off and lock screen end sessions and are never merged across | PASS |

### Metric model (`core/model`): 4/4 pass

| ID | Test class | Scenario / expected result | Result |
|---|---|---|---|
| MODE-01 | PlatformMetricTest | estimate outside its range is rejected | PASS |
| MODE-02 | PlatformMetricTest | negative values are rejected | PASS |
| MODE-03 | PlatformMetricTest | declaration order is precedence, strongest first | PASS |
| MODE-04 | PlatformMetricTest | each metric reports its own quality | PASS |

### Shared metric formatting & day summaries (`core/ui`): 14/14 pass

| ID | Test class | Scenario / expected result | Result |
|---|---|---|---|
| UI-01 | AppTimeFormatTest | a 25 hour DST day still formats | PASS |
| UI-02 | AppTimeFormatTest | no use at all is zero minutes | PASS |
| UI-03 | AppTimeFormatTest | whole hours have zero minutes | PASS |
| UI-04 | AppTimeFormatTest | a few seconds of use is under one minute, not zero | PASS |
| UI-05 | AppTimeFormatTest | splits hours and minutes, truncating seconds | PASS |
| UI-06 | DaySummaryTest (new) | app time alone has data but no count | PASS |
| UI-07 | DaySummaryTest (new) | counted and verified figures are exact and mix with estimates | PASS |
| UI-08 | DaySummaryTest (new) | no platforms means no data, not zero | PASS |
| UI-09 | DaySummaryTest (new) | estimates add up their ranges and are marked as estimates | PASS |
| UI-10 | DaySummaryTest (new) | counted only is not an estimate | PASS |
| UI-11 | DaySummaryTest (new) | unavailable platforms are skipped | PASS |
| UI-12 | DaysForAverageTest | today alone is used when no earlier day has data | PASS |
| UI-13 | DaysForAverageTest | today is left out while it is still in progress | PASS |
| UI-14 | DaysForAverageTest | no data at all gives no days | PASS |

### Auth (sign-in, sign-up, codes, password reset) (`feature/auth`): 24/24 pass

| ID | Test class | Scenario / expected result | Result |
|---|---|---|---|
| AUTH-01 | CodeVerificationViewModelTest | the reset-code variant verifies a recovery code | PASS |
| AUTH-02 | CodeVerificationViewModelTest | resending waits for the cooldown, then restarts it | PASS |
| AUTH-03 | CodeVerificationViewModelTest | six digits verify automatically, including pasted codes with spaces | PASS |
| AUTH-04 | CodeVerificationViewModelTest | a wrong code shows an error and clears the field | PASS |
| AUTH-05 | ForgotPasswordViewModelTest (new) | a server failure shows the error and does not navigate | PASS |
| AUTH-06 | ForgotPasswordViewModelTest (new) | an invalid email is flagged without calling the server | PASS |
| AUTH-07 | ForgotPasswordViewModelTest (new) | email typed on the sign-in screen is prefilled | PASS |
| AUTH-08 | ForgotPasswordViewModelTest (new) | sending the code trims the email and reports where it went | PASS |
| AUTH-09 | ForgotPasswordViewModelTest (new) | typing clears the email issue and error | PASS |
| AUTH-10 | SetNewPasswordViewModelTest (new) | a server failure is shown | PASS |
| AUTH-11 | SetNewPasswordViewModelTest (new) | a short password is rejected before the server | PASS |
| AUTH-12 | SetNewPasswordViewModelTest (new) | cancel signs out | PASS |
| AUTH-13 | SetNewPasswordViewModelTest (new) | a password over 72 bytes is rejected | PASS |
| AUTH-14 | SetNewPasswordViewModelTest (new) | a valid matching password completes the reset | PASS |
| AUTH-15 | SetNewPasswordViewModelTest (new) | a mismatched confirmation is flagged and cleared by typing | PASS |
| AUTH-16 | SignInViewModelTest | wrong credentials show an error | PASS |
| AUTH-17 | SignInViewModelTest | successful sign-in trims the email and forgets the password | PASS |
| AUTH-18 | SignInViewModelTest | missing input is flagged without calling the server | PASS |
| AUTH-19 | SignInViewModelTest | an unconfirmed email gets a fresh code and goes to verification | PASS |
| AUTH-20 | SignUpViewModelTest | an auto-confirmed project needs no navigation | PASS |
| AUTH-21 | SignUpViewModelTest | server errors are shown | PASS |
| AUTH-22 | SignUpViewModelTest | a pending verification navigates to the code screen | PASS |
| AUTH-23 | SignUpViewModelTest | the age confirmation is required | PASS |
| AUTH-24 | SignUpViewModelTest | short passwords are rejected before calling the server | PASS |

### Friends & friend detail (`feature/friends`): 21/21 pass

| ID | Test class | Scenario / expected result | Result |
|---|---|---|---|
| FRIE-01 | FriendsViewModelTest | suggestions load and follow changes to the friend list | PASS |
| FRIE-02 | FriendsViewModelTest | a failed search shows the error | PASS |
| FRIE-03 | FriendsViewModelTest | search waits for two characters and a pause in typing | PASS |
| FRIE-04 | FriendsViewModelTest | blocking confirms, and failures are reported | PASS |
| FRIE-05 | FriendsViewModelTest | a user with an action in flight is busy and can't be acted on twice | PASS |
| FRIE-06 | FriendsViewModelTest | sending a request reports the result and refreshes the search | PASS |
| FRIE-07 | FriendsViewModelTest | an answer for an old query is ignored | PASS |
| FRIE-08 | FriendsViewModelTest | a friend's new figures appear live | PASS |
| FRIE-09 | FriendsViewModelTest | fast typing searches only the final query | PASS |
| FRIE-10 | FriendsViewModelTest | each action reaches the repository | PASS |
| FRIE-11 | FriendsViewModelTest | friends show what they share today, and nothing is shown as zero | PASS |
| FRIE-12 | FriendsViewModelTest | shows the user's own visibility and which friends are online | PASS |
| FRIE-13 | FriendDetailViewModelTest (new) | someone who is not a friend is not shown | PASS |
| FRIE-14 | FriendDetailViewModelTest (new) | refresh and pull-to-refresh reload and the spinner stops | PASS |
| FRIE-15 | FriendDetailViewModelTest (new) | a live change from this friend reloads, others are ignored | PASS |
| FRIE-16 | FriendDetailViewModelTest (new) | loading connections shows the loading state | PASS |
| FRIE-17 | FriendDetailViewModelTest (new) | online status follows presence | PASS |
| FRIE-18 | FriendDetailViewModelTest (new) | a new day moves the week forward | PASS |
| FRIE-19 | FriendDetailViewModelTest (new) | a friend's week is shown oldest first, with missing days as no data | PASS |
| FRIE-20 | FriendDetailViewModelTest (new) | a friend sharing nothing is loaded but shares nothing | PASS |
| FRIE-21 | FriendDetailViewModelTest (new) | being unfriended while open switches to not friends | PASS |

### Insights (`feature/insights`): 6/6 pass

| ID | Test class | Scenario / expected result | Result |
|---|---|---|---|
| INSI-01 | InsightsViewModelTest | new figures and a new day update the charts | PASS |
| INSI-02 | InsightsViewModelTest | platforms are sorted by count, then by app time | PASS |
| INSI-03 | InsightsViewModelTest | weeks are split into the last seven days and the seven before | PASS |
| INSI-04 | InsightsViewModelTest | nothing is shown before the first read | PASS |
| INSI-05 | InsightsViewModelTest | a period with app time only has no counts | PASS |
| INSI-06 | InsightsViewModelTest | a period without any recorded data is empty, not a chart of zeros | PASS |

### Privacy (`feature/privacy`): 8/8 pass

| ID | Test class | Scenario / expected result | Result |
|---|---|---|---|
| PRIV-01 | PrivacyViewModelTest | retry reloads both settings and the blocked list | PASS |
| PRIV-02 | PrivacyViewModelTest | nothing is saved before the settings have loaded | PASS |
| PRIV-03 | PrivacyViewModelTest | a failed save goes back to the saved value and says so | PASS |
| PRIV-04 | PrivacyViewModelTest | defaults are friends-only activity with online status off | PASS |
| PRIV-05 | PrivacyViewModelTest | blocked accounts load and can be unblocked | PASS |
| PRIV-06 | PrivacyViewModelTest | a failed unblock keeps the account listed | PASS |
| PRIV-07 | PrivacyViewModelTest | quick successive changes are all kept | PASS |
| PRIV-08 | PrivacyViewModelTest | a choice shows straight away and is saved | PASS |

### Profile editor (`feature/profile`): 7/7 pass

| ID | Test class | Scenario / expected result | Result |
|---|---|---|---|
| PROF-01 | ProfileEditorViewModelTest | an existing username counts as unchanged and is saveable | PASS |
| PROF-02 | ProfileEditorViewModelTest | a name taken between check and save is reported on the field | PASS |
| PROF-03 | ProfileEditorViewModelTest | a valid username is checked after a pause in typing | PASS |
| PROF-04 | ProfileEditorViewModelTest | malformed names are flagged locally, without a server check | PASS |
| PROF-05 | ProfileEditorViewModelTest | a new user starts with an empty form that can't be saved | PASS |
| PROF-06 | ProfileEditorViewModelTest | saving normalizes optional fields and includes a picked avatar | PASS |
| PROF-07 | ProfileEditorViewModelTest | taken names block saving | PASS |

### Settings & account deletion (`feature/settings`): 6/6 pass

| ID | Test class | Scenario / expected result | Result |
|---|---|---|---|
| SETT-01 | SettingsViewModelTest (new) | dismissing without an error changes nothing | PASS |
| SETT-02 | SettingsViewModelTest (new) | deleting the account signs out and stays idle | PASS |
| SETT-03 | SettingsViewModelTest (new) | deletion shows progress and a second tap is ignored | PASS |
| SETT-04 | SettingsViewModelTest (new) | sign out ends the session | PASS |
| SETT-05 | SettingsViewModelTest (new) | shows the loaded profile and nothing while none is loaded | PASS |
| SETT-06 | SettingsViewModelTest (new) | a failed deletion is shown, keeps the session, and can be dismissed | PASS |

### Today (`feature/today`): 6/6 pass

| ID | Test class | Scenario / expected result | Result |
|---|---|---|---|
| TODA-01 | TodayViewModelTest | tracking that was never set up asks for setup | PASS |
| TODA-02 | TodayViewModelTest | refresh reads the usage log | PASS |
| TODA-03 | TodayViewModelTest | at midnight the screen switches to the new day | PASS |
| TODA-04 | TodayViewModelTest | figures recorded before access was revoked are still shown | PASS |
| TODA-05 | TodayViewModelTest | the week covers seven days and days without data stay empty, not zero | PASS |
| TODA-06 | TodayViewModelTest | duration-only days have app time but no count | PASS |

### Tracking setup & settings (`feature/tracking`): 17/17 pass

| ID | Test class | Scenario / expected result | Result |
|---|---|---|---|
| TRAC-01 | TrackingSettingsViewModelTest (new) | pausing is passed on | PASS |
| TRAC-02 | TrackingSettingsViewModelTest (new) | tracking and estimation toggles change only that platform | PASS |
| TRAC-03 | TrackingSettingsViewModelTest (new) | state combines status, platforms and counting | PASS |
| TRAC-04 | TrackingSettingsViewModelTest (new) | reset clears both overrides | PASS |
| TRAC-05 | TrackingSettingsViewModelTest (new) | an unknown platform is ignored | PASS |
| TRAC-06 | TrackingSettingsViewModelTest (new) | counting being switched on shows up | PASS |
| TRAC-07 | TrackingSettingsViewModelTest (new) | changing one estimate setting keeps the other | PASS |
| TRAC-08 | TrackingSetupViewModelTest | setup starts with the disclosure and pre-selects installed apps only | PASS |
| TRAC-09 | TrackingSetupViewModelTest | returning after revoking access resumes at the permission step | PASS |
| TRAC-10 | TrackingSetupViewModelTest | confirmed choices are saved, then usage access is requested | PASS |
| TRAC-11 | TrackingSetupViewModelTest | without reel counting, setup offers to turn it on after usage access | PASS |
| TRAC-12 | TrackingSetupViewModelTest | granting usage access in settings finishes setup with a first read | PASS |
| TRAC-13 | TrackingSetupViewModelTest | a build without the counting service finishes right after usage access | PASS |
| TRAC-14 | TrackingSetupViewModelTest | re-accepting an updated disclosure with access already granted finishes straight away | PASS |
| TRAC-15 | TrackingSetupViewModelTest | nothing is accepted until the user taps agree | PASS |
| TRAC-16 | TrackingSetupViewModelTest | at least one app must be chosen | PASS |
| TRAC-17 | TrackingSetupViewModelTest | reel counting can be skipped, keeping estimates | PASS |
