# Social platform transformation: audit and plan

Written 2026-12-04. This is the working plan for turning ReelCounter into an Instagram-style
social platform. Each feature below is built with two commits: `feat:` (implementation) then
`test:`/`fix:` (tests run, bugs fixed). Every commit is pushed straight away.

## 1. Audit of what exists

| Area | Today | Reusable? |
|---|---|---|
| Stack | Kotlin, Compose, Material 3, Hilt, Room, WorkManager, Coil 3, supabase-kt 3.8 (auth, postgrest, realtime, storage) | Yes, kept |
| Modules | `app`, `core/*` (13), `feature/*` (8); features never depend on each other, `app` wires navigation | Yes, same pattern for new features |
| Design system | `core/designsystem` (tokens, `Rc*` components, light/dark) | Yes, restyled to the flatter Instagram-like look |
| Auth, profiles | `profiles` (username, display name, avatar path, bio), `user_privacy_settings`, avatar bucket, delete account | Yes, extended (website, private flag, counters) |
| Social graph | `friendships` (mutual, request/accept), `user_blocks`, search, suggestions, presence | Partly: a directional `follows` table is added; friends become mutual follows |
| Content | None. The only "reels" are time-based counts from usage stats | New |
| Media | Avatars only (public bucket). No video player (no Media3), no upload pipeline | New |
| Notifications | None (only realtime activity events to friends) | New |
| Tracking (usage, reel counting, insights) | Whole feature set | Kept, moved under Profile → "Your watch time" |
| Backend | Hosted Supabase (Postgres + RLS, Auth, Realtime, Storage). 7 migrations. DB tests in PGlite (`supabase/tests/pglite`), run in CI | Yes, extended with new migrations |
| Tests | 223 JVM unit tests, 144 DB tests, lint clean | Kept green |

Gaps to fill: posts, post media, reels, stories, comments, likes, follows, follow requests,
saves, shares, hashtags, notifications, media storage and upload, video playback, discovery.

## 2. Decisions

1. **Extend Supabase, don't replace it.** New migrations only. Hosted project needs each new
   migration pasted once into the SQL Editor (a combined `hosted-update.sql` is regenerated).
2. **Privacy is enforced in Postgres (RLS and security-definer functions), never only in the UI.**
   Public content is readable by everyone signed in; private accounts' content only by accepted
   followers and the owner; blocks hide both directions everywhere.
3. **Media in Storage, not in rows.** Buckets `posts`, `reels`, `stories` are private; objects are
   served through short-lived signed URLs, and storage policies check the owning post's visibility.
   Rows hold only paths, sizes and dimensions. Size and mime-type limits are set on the buckets.
4. **Counters are server truth.** Like, comment, follower and view counts are maintained by
   triggers (no count drift, no duplicate likes: unique constraints). The client updates
   optimistically and reconciles with the server value.
5. **Video:** AndroidX Media3 (ExoPlayer) with one pooled player per visible Reel, released when
   off-screen; disk cache via Media3 `SimpleCache`.
6. **Feed paging:** keyset (cursor) pagination through RPCs, never whole tables.
7. **Friends = mutual follows.** Existing accepted friendships are converted to mutual follows by
   migration; the old Friends tab is replaced by Followers / Following / Requests.
8. **No fake data anywhere.** Empty states instead of placeholders. A screen ships only when it is
   wired to the backend.

## 3. Navigation

Bottom bar: **Home · Reels · Create (+) · Explore · Profile**. Create opens a chooser
(Post, Reel, Story). Notifications, Search, Settings, Followers lists and the old Insights /
Tracking screens are reached from Home's top bar and Profile. Rail layout from 600 dp stays.

## 4. Build order (each = feat commit + test/fix commit)

| # | Feature | Backend | Client |
|---|---|---|---|
| 1 | Social graph | `follows`, follow requests, `account_private`, block enforcement, counters, friends→follows migration | follow/unfollow, requests, followers/following lists |
| 2 | Content schema and storage | `posts`, `post_media`, `hashtags`, `post_hashtags`, buckets and storage policies | media upload pipeline (WorkManager, progress, retry) |
| 3 | Create post (photo, multi-image, video) | validation, RPC `create_post` | picker, reorder, caption, publish |
| 4 | Engagement | `likes`, `comments` (nested), `comment_likes`, `saves`, `shares`, counter triggers | like/comment/save/share UI, optimistic updates |
| 5 | Home feed | `home_feed` RPC (cursor) | feed, skeletons, pull-to-refresh, paging |
| 6 | Profile and stats | `profile_stats` RPC (owner vs public), `profile_visits` | profile, grid tabs, edit profile |
| 7 | Reels | `reels`, views, `reels_feed` RPC | Media3 vertical pager, mute, follow, counters |
| 8 | Create reel | validation (length, size) | upload, thumbnail, hashtags |
| 9 | Stories | `stories`, `story_views`, `story_reactions`, `story_replies`, 24 h expiry | carousel, viewer, create, viewers list |
| 10 | Notifications | `notifications` + triggers, read state | center, unread badge |
| 11 | Explore and search | `explore_feed`, `search_users`, `search_hashtags`, recent searches | grid, search, suggested creators |
| 12 | Settings and account | notification prefs, password change | settings, blocked list, delete content |
| 13 | Shell, polish, performance | indexes, query review | 5-tab nav, dark mode, memory/battery pass |

Test matrix for each feature (DB tests in PGlite, unit tests, then emulator): two friends
(mutual), two non-friends, follower and creator, public and private account, blocked user vs
blocker.

## 5. Constraints and risks

- The hosted Supabase project must receive each new migration by hand (SQL Editor) and the
  Storage buckets come with them. Until then the app works against the local Docker backend.
- Push notifications (FCM) need a Firebase project and a server key; not available yet. The
  in-app notification center is built first; push is a documented follow-up.
- Emulator checks use the local backend (`npx supabase start`) with two or more accounts.
- The Play Protect problem with the accessibility service is unchanged; reel *counting* stays
  optional and independent of the social features.
