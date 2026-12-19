-- ReelCounter: social platform migrations for the HOSTED project. Paste once into Supabase SQL Editor and Run.

-- ===== 20261204120000_follow_graph =====
-- Follow graph for the social platform (docs/social-platform-plan.md, feature 1).
--
--  * follows: one directional row per (follower, followee). Public accounts accept at once,
--    private accounts keep the row 'pending' until the owner responds.
--  * Mutual follows are the new "friends". Existing accepted friendships are copied over.
--  * profiles.follower_count / following_count are kept by triggers, so counts never drift.
--  * private.can_view_content(owner) is the single rule later features (posts, reels, stories)
--    use: owner, or a public account, or an accepted follower; never across a block.
--  * All writes go through RPCs; blocks hide the other person ("not_found").

-- ── Account privacy ──────────────────────────────────────────────────
alter table public.user_privacy_settings
  add column account_private boolean not null default false;
grant update (account_private) on public.user_privacy_settings to authenticated;

alter table public.profiles
  add column follower_count  int not null default 0 check (follower_count >= 0),
  add column following_count int not null default 0 check (following_count >= 0);

-- ── Follows ──────────────────────────────────────────────────────────
create type public.follow_status as enum ('pending', 'accepted');

create table public.follows (
  follower_id  uuid not null references public.profiles (id) on delete cascade,
  followee_id  uuid not null references public.profiles (id) on delete cascade,
  status       public.follow_status not null default 'accepted',
  created_at   timestamptz not null default now(),
  responded_at timestamptz,
  primary key (follower_id, followee_id),
  constraint no_self_follow check (follower_id <> followee_id)
);
create index follows_followee on public.follows (followee_id, status, created_at desc);
create index follows_follower on public.follows (follower_id, status, created_at desc);

alter table public.follows enable row level security;
revoke all on public.follows from anon;
revoke insert, update, delete, truncate on public.follows from authenticated;
create policy follows_select on public.follows for select to authenticated
  using ((select auth.uid()) in (follower_id, followee_id));

-- Counters: only accepted rows count.
create function private.follows_count_change() returns trigger
language plpgsql
security definer
set search_path = ''
as $$
begin
  if tg_op in ('INSERT', 'UPDATE') and new.status = 'accepted'
     and (tg_op = 'INSERT' or old.status <> 'accepted') then
    update public.profiles set follower_count = follower_count + 1 where id = new.followee_id;
    update public.profiles set following_count = following_count + 1 where id = new.follower_id;
  end if;
  if tg_op = 'DELETE' and old.status = 'accepted' then
    update public.profiles set follower_count = greatest(follower_count - 1, 0) where id = old.followee_id;
    update public.profiles set following_count = greatest(following_count - 1, 0) where id = old.follower_id;
  end if;
  return null;
end;
$$;

create trigger follows_count_change
  after insert or update or delete on public.follows
  for each row execute function private.follows_count_change();

-- Switching an account from private to public accepts everyone waiting.
create function private.accept_pending_on_public() returns trigger
language plpgsql
security definer
set search_path = ''
as $$
begin
  if old.account_private and not new.account_private then
    update public.follows
       set status = 'accepted', responded_at = now()
     where followee_id = new.user_id and status = 'pending';
  end if;
  return null;
end;
$$;

create trigger accept_pending_on_public
  after update of account_private on public.user_privacy_settings
  for each row execute function private.accept_pending_on_public();

-- ── Authorization helpers ────────────────────────────────────────────
create function private.is_following(follower uuid, followee uuid) returns boolean
language sql stable security definer set search_path = '' as $$
  select exists (
    select 1 from public.follows f
    where f.follower_id = follower and f.followee_id = followee and f.status = 'accepted'
  );
$$;

-- Content (posts, reels, stories) of [owner] is visible to the caller: themselves, anyone for a
-- public account, accepted followers for a private one. Never across a block.
create function private.can_view_content(owner uuid) returns boolean
language sql stable security definer set search_path = '' as $$
  select (select auth.uid()) is not null
     and (
       owner = (select auth.uid())
       or (
         not private.is_blocked_between(owner, (select auth.uid()))
         and (
           not coalesce((select s.account_private from public.user_privacy_settings s where s.user_id = owner), true)
           or private.is_following((select auth.uid()), owner)
         )
       )
     );
$$;

-- A profile card (name, avatar, bio, counts) is public to every signed-in user, as on any social
-- network; private accounts only hide their content. Blocks still hide it in both directions.
create or replace function private.can_view_profile(owner uuid) returns boolean
language sql stable security definer set search_path = '' as $$
  select (select auth.uid()) is not null
     and (owner = (select auth.uid()) or not private.is_blocked_between(owner, (select auth.uid())));
$$;

revoke execute on function private.follows_count_change(), private.accept_pending_on_public(),
  private.is_following(uuid, uuid), private.can_view_content(uuid) from public, anon;
grant execute on function private.is_following(uuid, uuid), private.can_view_content(uuid) to authenticated;

-- ── RPCs ─────────────────────────────────────────────────────────────
-- Returns 'following', 'requested' (private account) or 'not_found' (missing, yourself, or blocked
-- either way; the caller can't tell a block from a missing account).
create function public.follow_user(target uuid) returns text
language plpgsql
security definer
set search_path = ''
as $$
declare
  me uuid := private.require_user();
  current public.follow_status;
  is_private boolean;
begin
  perform private.consume_rate_limit('follow', 100, interval '1 hour');
  if target is null or target = me
     or not exists (select 1 from public.profiles p where p.id = target)
     or private.is_blocked_between(me, target) then
    return 'not_found';
  end if;

  select f.status into current from public.follows f where f.follower_id = me and f.followee_id = target;
  if found then
    return case current when 'accepted' then 'following' else 'requested' end;
  end if;

  select coalesce(s.account_private, false) into is_private
    from public.user_privacy_settings s where s.user_id = target;
  insert into public.follows (follower_id, followee_id, status, responded_at)
  values (me, target, case when is_private then 'pending'::public.follow_status else 'accepted'::public.follow_status end,
          case when is_private then null else now() end);
  return case when is_private then 'requested' else 'following' end;
end;
$$;

-- Unfollows, or cancels a pending request. Returns 'unfollowed' or 'not_found'.
create function public.unfollow_user(target uuid) returns text
language plpgsql
security definer
set search_path = ''
as $$
declare
  me uuid := private.require_user();
begin
  delete from public.follows f where f.follower_id = me and f.followee_id = target;
  return case when found then 'unfollowed' else 'not_found' end;
end;
$$;

-- The owner of a private account answers a request. Returns 'accepted', 'rejected' or 'not_found'.
create function public.respond_follow_request(requester uuid, accept boolean) returns text
language plpgsql
security definer
set search_path = ''
as $$
declare
  me uuid := private.require_user();
begin
  if accept then
    update public.follows f set status = 'accepted', responded_at = now()
     where f.follower_id = requester and f.followee_id = me and f.status = 'pending';
    return case when found then 'accepted' else 'not_found' end;
  end if;
  delete from public.follows f
   where f.follower_id = requester and f.followee_id = me and f.status = 'pending';
  return case when found then 'rejected' else 'not_found' end;
end;
$$;

-- Removes someone who follows you. Returns 'removed' or 'not_found'.
create function public.remove_follower(follower uuid) returns text
language plpgsql
security definer
set search_path = ''
as $$
declare
  me uuid := private.require_user();
begin
  delete from public.follows f
   where f.follower_id = follower and f.followee_id = me and f.status = 'accepted';
  return case when found then 'removed' else 'not_found' end;
end;
$$;

-- How the caller and [target] are connected. i_follow: 'none' | 'requested' | 'following'.
create function public.relationship(target uuid)
returns table (i_follow text, follows_me boolean, blocked_by_me boolean)
language plpgsql
stable
security definer
set search_path = ''
as $$
declare
  me uuid := private.require_user();
begin
  if private.is_blocked_between(me, target)
     and not exists (select 1 from public.user_blocks b where b.blocker_id = me and b.blocked_id = target) then
    return query select 'none'::text, false, false;   -- they blocked you: indistinguishable from nothing
    return;
  end if;
  return query
    select coalesce((select case f.status when 'accepted' then 'following' else 'requested' end
                       from public.follows f where f.follower_id = me and f.followee_id = target), 'none'),
           private.is_following(target, me),
           exists (select 1 from public.user_blocks b where b.blocker_id = me and b.blocked_id = target);
end;
$$;

-- Incoming follow requests for the caller's private account, newest first.
create function public.my_follow_requests()
returns table (user_id uuid, username text, display_name text, avatar_path text, requested_at timestamptz)
language plpgsql
stable
security definer
set search_path = ''
as $$
declare
  me uuid := private.require_user();
begin
  return query
    select p.id, p.username, p.display_name, p.avatar_path, f.created_at
      from public.follows f
      join public.profiles p on p.id = f.follower_id
     where f.followee_id = me and f.status = 'pending'
       and not private.is_blocked_between(me, p.id)
     order by f.created_at desc, p.id desc;
end;
$$;

-- Followers of [target], newest first, 50 per page at most. Keyset paging: pass the last row's
-- followed_at and user_id as after_at / after_id. Empty if the caller can't see the target's content.
create function public.list_followers(target uuid, page_size int default 30,
                                      after_at timestamptz default null, after_id uuid default null)
returns table (user_id uuid, username text, display_name text, avatar_path text, followed_at timestamptz,
               i_follow text, follows_me boolean)
language plpgsql
stable
security definer
set search_path = ''
as $$
declare
  me uuid := private.require_user();
begin
  if not private.can_view_content(target) then
    return;
  end if;
  return query
    select p.id, p.username, p.display_name, p.avatar_path, f.created_at,
           coalesce((select case m.status when 'accepted' then 'following' else 'requested' end
                       from public.follows m where m.follower_id = me and m.followee_id = p.id), 'none'),
           private.is_following(p.id, me)
      from public.follows f
      join public.profiles p on p.id = f.follower_id
     where f.followee_id = target and f.status = 'accepted'
       and not private.is_blocked_between(me, p.id)
       and (after_at is null or (f.created_at, p.id) < (after_at, after_id))
     order by f.created_at desc, p.id desc
     limit least(greatest(page_size, 1), 50);
end;
$$;

create function public.list_following(target uuid, page_size int default 30,
                                      after_at timestamptz default null, after_id uuid default null)
returns table (user_id uuid, username text, display_name text, avatar_path text, followed_at timestamptz,
               i_follow text, follows_me boolean)
language plpgsql
stable
security definer
set search_path = ''
as $$
declare
  me uuid := private.require_user();
begin
  if not private.can_view_content(target) then
    return;
  end if;
  return query
    select p.id, p.username, p.display_name, p.avatar_path, f.created_at,
           coalesce((select case m.status when 'accepted' then 'following' else 'requested' end
                       from public.follows m where m.follower_id = me and m.followee_id = p.id), 'none'),
           private.is_following(p.id, me)
      from public.follows f
      join public.profiles p on p.id = f.followee_id
     where f.follower_id = target and f.status = 'accepted'
       and not private.is_blocked_between(me, p.id)
       and (after_at is null or (f.created_at, p.id) < (after_at, after_id))
     order by f.created_at desc, p.id desc
     limit least(greatest(page_size, 1), 50);
end;
$$;

revoke execute on function
  public.follow_user(uuid), public.unfollow_user(uuid), public.respond_follow_request(uuid, boolean),
  public.remove_follower(uuid), public.relationship(uuid), public.my_follow_requests(),
  public.list_followers(uuid, int, timestamptz, uuid), public.list_following(uuid, int, timestamptz, uuid)
  from public, anon;
grant execute on function
  public.follow_user(uuid), public.unfollow_user(uuid), public.respond_follow_request(uuid, boolean),
  public.remove_follower(uuid), public.relationship(uuid), public.my_follow_requests(),
  public.list_followers(uuid, int, timestamptz, uuid), public.list_following(uuid, int, timestamptz, uuid)
  to authenticated;

-- Blocking also removes follows in both directions (and pending requests).
create or replace function public.block_user(target uuid) returns text
language plpgsql
security definer
set search_path = ''
as $$
declare
  me uuid := private.require_user();
begin
  if target is null or target = me or not exists (select 1 from public.profiles p where p.id = target) then
    return 'not_found';
  end if;
  insert into public.user_blocks (blocker_id, blocked_id) values (me, target) on conflict do nothing;
  delete from public.friendships f where f.user_low = least(me, target) and f.user_high = greatest(me, target);
  delete from public.follows f
   where (f.follower_id = me and f.followee_id = target) or (f.follower_id = target and f.followee_id = me);
  return 'blocked';
end;
$$;

-- ── Existing friends become mutual follows ───────────────────────────
insert into public.follows (follower_id, followee_id, status, created_at, responded_at)
select f.user_low, f.user_high, 'accepted'::public.follow_status, coalesce(f.responded_at, f.created_at), f.responded_at
  from public.friendships f where f.status = 'accepted'
union all
select f.user_high, f.user_low, 'accepted'::public.follow_status, coalesce(f.responded_at, f.created_at), f.responded_at
  from public.friendships f where f.status = 'accepted'
on conflict do nothing;

-- ===== 20261205120000_posts_and_media =====
-- Posts, media and hashtags (docs/social-platform-plan.md, feature 2).
--
--  * One `posts` table for photo posts, video posts and Reels (`kind`), so feeds, likes, comments
--    and saves work on a single id.
--  * Media files live in the private `posts` Storage bucket under <author>/<post>/<file>; rows
--    only keep paths and dimensions. Storage reads follow private.can_view_content(author), so a
--    private account's files can't be fetched by non-followers even with the path.
--  * Writes go through RPCs (create_post, update_post, delete_post) that validate everything;
--    clients cannot insert or edit these tables directly.
--  * profiles.post_count / reel_count are kept by triggers.

create type public.post_kind as enum ('photo', 'video', 'reel');
create type public.media_type as enum ('image', 'video');

alter table public.profiles
  add column post_count int not null default 0 check (post_count >= 0),
  add column reel_count int not null default 0 check (reel_count >= 0);

create table public.posts (
  id            uuid primary key default gen_random_uuid(),
  author_id     uuid not null references public.profiles (id) on delete cascade,
  kind          public.post_kind not null,
  caption       text not null default '' check (char_length(caption) <= 2200),
  location      text check (char_length(location) between 1 and 100),
  like_count    int not null default 0 check (like_count >= 0),
  comment_count int not null default 0 check (comment_count >= 0),
  share_count   int not null default 0 check (share_count >= 0),
  save_count    int not null default 0 check (save_count >= 0),
  view_count    int not null default 0 check (view_count >= 0),
  created_at    timestamptz not null default now(),
  updated_at    timestamptz not null default now()
);
create index posts_author_created on public.posts (author_id, created_at desc, id desc);
create index posts_kind_created on public.posts (kind, created_at desc, id desc);

create trigger posts_set_updated_at
  before update on public.posts
  for each row execute function private.set_updated_at();

create table public.post_media (
  id             uuid primary key default gen_random_uuid(),
  post_id        uuid not null references public.posts (id) on delete cascade,
  position       smallint not null check (position between 0 and 9),
  media_type     public.media_type not null,
  storage_path   text not null check (char_length(storage_path) between 3 and 300),
  thumbnail_path text check (char_length(thumbnail_path) between 3 and 300),
  width          int check (width between 1 and 10000),
  height         int check (height between 1 and 10000),
  duration_ms    int check (duration_ms between 1 and 600000),
  size_bytes     bigint not null check (size_bytes between 1 and 104857600),
  constraint post_media_position unique (post_id, position),
  constraint video_has_duration check (media_type <> 'video' or duration_ms is not null),
  constraint image_has_no_duration check (media_type <> 'image' or duration_ms is null)
);

create table public.hashtags (
  id  bigint generated always as identity primary key,
  tag text not null unique check (tag ~ '^[a-z0-9_]{1,50}$')
);

create table public.post_hashtags (
  post_id    uuid not null references public.posts (id) on delete cascade,
  hashtag_id bigint not null references public.hashtags (id) on delete cascade,
  primary key (post_id, hashtag_id)
);
create index post_hashtags_tag on public.post_hashtags (hashtag_id, post_id);

-- ── Row level security ───────────────────────────────────────────────
alter table public.posts enable row level security;
alter table public.post_media enable row level security;
alter table public.hashtags enable row level security;
alter table public.post_hashtags enable row level security;

revoke all on public.posts, public.post_media, public.hashtags, public.post_hashtags from anon;
revoke insert, update, delete, truncate on public.posts, public.post_media, public.hashtags,
  public.post_hashtags from authenticated;

-- A post, its files and its tags are visible exactly when its author's content is.
create policy posts_select on public.posts for select to authenticated
  using (private.can_view_content(author_id));

create policy post_media_select on public.post_media for select to authenticated
  using (private.can_view_content((select p.author_id from public.posts p where p.id = post_id)));

create policy post_hashtags_select on public.post_hashtags for select to authenticated
  using (private.can_view_content((select p.author_id from public.posts p where p.id = post_id)));

-- Tag names themselves carry no private data.
create policy hashtags_select on public.hashtags for select to authenticated using (true);

-- ── Counters on profiles ─────────────────────────────────────────────
create function private.posts_count_change() returns trigger
language plpgsql
security definer
set search_path = ''
as $$
begin
  if tg_op = 'INSERT' then
    update public.profiles
       set post_count = post_count + case when new.kind <> 'reel' then 1 else 0 end,
           reel_count = reel_count + case when new.kind = 'reel' then 1 else 0 end
     where id = new.author_id;
  else
    update public.profiles
       set post_count = greatest(post_count - case when old.kind <> 'reel' then 1 else 0 end, 0),
           reel_count = greatest(reel_count - case when old.kind = 'reel' then 1 else 0 end, 0)
     where id = old.author_id;
  end if;
  return null;
end;
$$;

create trigger posts_count_change
  after insert or delete on public.posts
  for each row execute function private.posts_count_change();

revoke execute on function private.posts_count_change() from public, anon;

-- ── Media storage ────────────────────────────────────────────────────
-- Private bucket: files are fetched with signed URLs. Path: <author id>/<post id>/<file>.
-- Writes only into your own folder; reads follow the author's content visibility.
insert into storage.buckets (id, name, public, file_size_limit, allowed_mime_types)
values ('posts', 'posts', false, 104857600,
        array['image/jpeg', 'image/png', 'image/webp', 'video/mp4', 'video/quicktime', 'video/webm'])
on conflict (id) do nothing;

create policy posts_objects_select on storage.objects
  for select to authenticated
  using (
    bucket_id = 'posts'
    and (storage.foldername(name))[1] ~ '^[0-9a-f-]{36}$'
    and private.can_view_content(((storage.foldername(name))[1])::uuid)
  );

create policy posts_objects_insert on storage.objects
  for insert to authenticated
  with check (bucket_id = 'posts' and (storage.foldername(name))[1] = (select auth.uid())::text);

create policy posts_objects_update on storage.objects
  for update to authenticated
  using (bucket_id = 'posts' and (storage.foldername(name))[1] = (select auth.uid())::text)
  with check (bucket_id = 'posts' and (storage.foldername(name))[1] = (select auth.uid())::text);

create policy posts_objects_delete on storage.objects
  for delete to authenticated
  using (bucket_id = 'posts' and (storage.foldername(name))[1] = (select auth.uid())::text);

-- ── Helpers ──────────────────────────────────────────────────────────
-- Replaces a post's hashtags with those written in [caption] (#word, ASCII, case-insensitive,
-- at most 30 distinct tags).
create function private.sync_post_hashtags(target uuid, caption text) returns void
language plpgsql
security definer
set search_path = ''
as $$
declare
  tags text[];
begin
  select coalesce(array_agg(distinct m[1]), '{}') into tags
    from regexp_matches(lower(caption), '#([a-z0-9_]{1,50})', 'g') as m;
  tags := tags[1:30];

  insert into public.hashtags (tag)
  select unnest(tags) on conflict (tag) do nothing;

  delete from public.post_hashtags where post_id = target;
  insert into public.post_hashtags (post_id, hashtag_id)
  select target, h.id from public.hashtags h where h.tag = any (tags);
end;
$$;

revoke execute on function private.sync_post_hashtags(uuid, text) from public, anon, authenticated;

-- ── RPCs ─────────────────────────────────────────────────────────────
-- Publishes a post whose files are already uploaded to the `posts` bucket.
--
--   new_id  : id chosen by the app, used in the file paths (<me>/<new_id>/<file>)
--   media   : JSON array, in display order, of
--             {path, type: "image"|"video", width, height, duration_ms, size_bytes, thumbnail_path}
--
-- Rules: photo = 1–10 images; video = exactly 1 video; reel = exactly 1 video of at most 90 s.
-- Every path must be in the caller's folder for this post and already exist in Storage.
-- Errors (SQLSTATE RC003): invalid_kind, invalid_media, too_long, upload_missing.
create function public.create_post(new_id uuid, kind public.post_kind, caption text, location text, media jsonb)
returns uuid
language plpgsql
security definer
set search_path = ''
as $$
declare
  me uuid := private.require_user();
  item jsonb;
  idx int := 0;
  n int;
  images int := 0;
  videos int := 0;
  prefix text;
  p text;
  mtype public.media_type;
begin
  perform private.consume_rate_limit('create_post', 60, interval '1 hour');
  if new_id is null or kind is null or jsonb_typeof(media) is distinct from 'array' then
    raise exception using errcode = 'RC003', message = 'invalid_media';
  end if;
  if char_length(coalesce(caption, '')) > 2200 or char_length(coalesce(location, '')) > 100 then
    raise exception using errcode = 'RC003', message = 'too_long';
  end if;
  n := jsonb_array_length(media);
  if n < 1 or n > 10 then
    raise exception using errcode = 'RC003', message = 'invalid_media';
  end if;

  prefix := me::text || '/' || new_id::text || '/';

  for item in select * from jsonb_array_elements(media) loop
    if jsonb_typeof(item) <> 'object' or (item ->> 'type') not in ('image', 'video') then
      raise exception using errcode = 'RC003', message = 'invalid_media';
    end if;
    mtype := (item ->> 'type')::public.media_type;
    p := item ->> 'path';
    if p is null or left(p, char_length(prefix)) <> prefix or position('..' in p) > 0 then
      raise exception using errcode = 'RC003', message = 'invalid_media';
    end if;
    if not exists (select 1 from storage.objects o where o.bucket_id = 'posts' and o.name = p) then
      raise exception using errcode = 'RC003', message = 'upload_missing';
    end if;
    if item ->> 'thumbnail_path' is not null and
       (left(item ->> 'thumbnail_path', char_length(prefix)) <> prefix
        or position('..' in item ->> 'thumbnail_path') > 0) then
      raise exception using errcode = 'RC003', message = 'invalid_media';
    end if;
    if mtype = 'image' then images := images + 1; else videos := videos + 1; end if;
  end loop;

  if kind = 'photo' and (videos > 0 or images < 1) then
    raise exception using errcode = 'RC003', message = 'invalid_kind';
  end if;
  if kind in ('video', 'reel') and (images > 0 or videos <> 1) then
    raise exception using errcode = 'RC003', message = 'invalid_kind';
  end if;
  if kind = 'reel' and coalesce((media -> 0 ->> 'duration_ms')::int, 0) > 90000 then
    raise exception using errcode = 'RC003', message = 'too_long';
  end if;

  insert into public.posts (id, author_id, kind, caption, location)
  values (new_id, me, kind, coalesce(caption, ''), nullif(btrim(location), ''));

  for item in select * from jsonb_array_elements(media) loop
    insert into public.post_media
      (post_id, position, media_type, storage_path, thumbnail_path, width, height, duration_ms, size_bytes)
    values (
      new_id, idx, (item ->> 'type')::public.media_type, item ->> 'path', item ->> 'thumbnail_path',
      (item ->> 'width')::int, (item ->> 'height')::int, (item ->> 'duration_ms')::int,
      (item ->> 'size_bytes')::bigint
    );
    idx := idx + 1;
  end loop;

  perform private.sync_post_hashtags(new_id, coalesce(caption, ''));
  return new_id;
end;
$$;

-- Edits the caption and location of your own post. Returns 'updated' or 'not_found'.
create function public.update_post(target uuid, new_caption text, new_location text) returns text
language plpgsql
security definer
set search_path = ''
as $$
declare
  me uuid := private.require_user();
begin
  if char_length(coalesce(new_caption, '')) > 2200 or char_length(coalesce(new_location, '')) > 100 then
    raise exception using errcode = 'RC003', message = 'too_long';
  end if;
  update public.posts p
     set caption = coalesce(new_caption, ''), location = nullif(btrim(new_location), '')
   where p.id = target and p.author_id = me;
  if not found then
    return 'not_found';
  end if;
  perform private.sync_post_hashtags(target, coalesce(new_caption, ''));
  return 'updated';
end;
$$;

-- Deletes your own post and returns the Storage paths the app must now remove from the `posts`
-- bucket (rows in storage.objects don't delete the files themselves). Empty if not found.
create function public.delete_post(target uuid) returns setof text
language plpgsql
security definer
set search_path = ''
as $$
declare
  me uuid := private.require_user();
begin
  if not exists (select 1 from public.posts p where p.id = target and p.author_id = me) then
    return;
  end if;
  return query
    select m.storage_path from public.post_media m where m.post_id = target
    union
    select m.thumbnail_path from public.post_media m where m.post_id = target and m.thumbnail_path is not null;
  delete from public.posts p where p.id = target and p.author_id = me;
end;
$$;

revoke execute on function
  public.create_post(uuid, public.post_kind, text, text, jsonb),
  public.update_post(uuid, text, text),
  public.delete_post(uuid)
  from public, anon;
grant execute on function
  public.create_post(uuid, public.post_kind, text, text, jsonb),
  public.update_post(uuid, text, text),
  public.delete_post(uuid)
  to authenticated;

-- ===== 20261206120000_engagement =====
-- Engagement: likes, saves, shares, comments (one level of replies) and comment likes.
--
-- Everything is written through RPCs that check the same visibility rule as the post itself
-- (private.can_view_content): you can only react to what you can see, blocks cut both ways, and
-- private accounts' posts stay closed to non-followers. Counters on posts/comments are kept by
-- triggers, so they can't drift. Errors use SQLSTATE RC003 with messages post_not_found,
-- comment_not_found, invalid_body, invalid_parent.

create table public.post_likes (
  post_id    uuid not null references public.posts (id) on delete cascade,
  user_id    uuid not null references public.profiles (id) on delete cascade,
  created_at timestamptz not null default now(),
  primary key (post_id, user_id)
);
create index post_likes_user on public.post_likes (user_id, created_at desc);

create table public.post_saves (
  post_id    uuid not null references public.posts (id) on delete cascade,
  user_id    uuid not null references public.profiles (id) on delete cascade,
  created_at timestamptz not null default now(),
  primary key (post_id, user_id)
);
create index post_saves_user on public.post_saves (user_id, created_at desc, post_id desc);

-- One row per share action (sending a post on). Only the count is shown.
create table public.post_shares (
  id         uuid primary key default gen_random_uuid(),
  post_id    uuid not null references public.posts (id) on delete cascade,
  user_id    uuid not null references public.profiles (id) on delete cascade,
  created_at timestamptz not null default now()
);
create index post_shares_post on public.post_shares (post_id);

create table public.comments (
  id          uuid primary key default gen_random_uuid(),
  post_id     uuid not null references public.posts (id) on delete cascade,
  author_id   uuid not null references public.profiles (id) on delete cascade,
  parent_id   uuid references public.comments (id) on delete cascade,
  body        text not null check (char_length(body) between 1 and 1000),
  like_count  int not null default 0 check (like_count >= 0),
  reply_count int not null default 0 check (reply_count >= 0),
  created_at  timestamptz not null default now()
);
create index comments_post_top on public.comments (post_id, created_at desc, id desc) where parent_id is null;
create index comments_parent on public.comments (parent_id, created_at, id) where parent_id is not null;
create index comments_author on public.comments (author_id);

create table public.comment_likes (
  comment_id uuid not null references public.comments (id) on delete cascade,
  user_id    uuid not null references public.profiles (id) on delete cascade,
  created_at timestamptz not null default now(),
  primary key (comment_id, user_id)
);
create index comment_likes_user on public.comment_likes (user_id);

alter table public.post_likes enable row level security;
alter table public.post_saves enable row level security;
alter table public.post_shares enable row level security;
alter table public.comments enable row level security;
alter table public.comment_likes enable row level security;

revoke all on public.post_likes, public.post_saves, public.post_shares, public.comments, public.comment_likes from anon;
revoke insert, update, delete, truncate on public.post_likes, public.post_saves, public.post_shares,
  public.comments, public.comment_likes from authenticated;

-- Your own likes and saves (to show filled hearts / bookmarks). Saves are private to you.
create policy post_likes_select_own on public.post_likes for select to authenticated using (user_id = (select auth.uid()));
create policy post_saves_select_own on public.post_saves for select to authenticated using (user_id = (select auth.uid()));
create policy comment_likes_select_own on public.comment_likes for select to authenticated using (user_id = (select auth.uid()));
-- Shares are never read directly.

-- ── Visibility helpers ───────────────────────────────────────────────
-- The author of a post the caller may see, else null.
create function private.visible_post_author(target uuid) returns uuid
language sql stable security definer set search_path = '' as $$
  select p.author_id from public.posts p where p.id = target and private.can_view_content(p.author_id);
$$;

create policy comments_select on public.comments for select to authenticated
  using (
    private.visible_post_author(post_id) is not null
    and not private.is_blocked_between(author_id, (select auth.uid()))
  );

-- ── Counter triggers ─────────────────────────────────────────────────
create function private.bump_post_counter() returns trigger
language plpgsql security definer set search_path = '' as $$
declare
  delta int := case tg_op when 'INSERT' then 1 else -1 end;
  pid uuid := case tg_op when 'INSERT' then new.post_id else old.post_id end;
begin
  if tg_table_name = 'post_likes' then
    update public.posts set like_count = greatest(like_count + delta, 0) where id = pid;
  elsif tg_table_name = 'post_saves' then
    update public.posts set save_count = greatest(save_count + delta, 0) where id = pid;
  elsif tg_table_name = 'post_shares' then
    update public.posts set share_count = greatest(share_count + delta, 0) where id = pid;
  elsif tg_table_name = 'comments' then
    update public.posts set comment_count = greatest(comment_count + delta, 0) where id = pid;
    if (case tg_op when 'INSERT' then new.parent_id else old.parent_id end) is not null then
      update public.comments set reply_count = greatest(reply_count + delta, 0)
       where id = case tg_op when 'INSERT' then new.parent_id else old.parent_id end;
    end if;
  end if;
  return null;
end;
$$;

create function private.bump_comment_likes() returns trigger
language plpgsql security definer set search_path = '' as $$
begin
  update public.comments
     set like_count = greatest(like_count + case tg_op when 'INSERT' then 1 else -1 end, 0)
   where id = case tg_op when 'INSERT' then new.comment_id else old.comment_id end;
  return null;
end;
$$;

create trigger post_likes_count after insert or delete on public.post_likes
  for each row execute function private.bump_post_counter();
create trigger post_saves_count after insert or delete on public.post_saves
  for each row execute function private.bump_post_counter();
create trigger post_shares_count after insert or delete on public.post_shares
  for each row execute function private.bump_post_counter();
create trigger comments_count after insert or delete on public.comments
  for each row execute function private.bump_post_counter();
create trigger comment_likes_count after insert or delete on public.comment_likes
  for each row execute function private.bump_comment_likes();

revoke execute on function private.bump_post_counter(), private.bump_comment_likes() from public, anon, authenticated;
-- Used by the comments RLS policy, so signed-in users need it (like private.can_view_content).
revoke execute on function private.visible_post_author(uuid) from public, anon;
grant execute on function private.visible_post_author(uuid) to authenticated;

-- ── RPCs ─────────────────────────────────────────────────────────────
-- Likes and saves are idempotent. like_post/unlike_post return the post's new like_count.
create function public.like_post(target uuid) returns int
language plpgsql security definer set search_path = '' as $$
declare me uuid := private.require_user();
begin
  if private.visible_post_author(target) is null then
    raise exception using errcode = 'RC003', message = 'post_not_found';
  end if;
  perform private.consume_rate_limit('like', 600, interval '1 hour');
  insert into public.post_likes (post_id, user_id) values (target, me) on conflict do nothing;
  return (select like_count from public.posts where id = target);
end;
$$;

create function public.unlike_post(target uuid) returns int
language plpgsql security definer set search_path = '' as $$
declare me uuid := private.require_user();
begin
  delete from public.post_likes where post_id = target and user_id = me;
  return coalesce((select p.like_count from public.posts p
                    where p.id = target and private.can_view_content(p.author_id)), 0);
end;
$$;

create function public.save_post(target uuid) returns void
language plpgsql security definer set search_path = '' as $$
declare me uuid := private.require_user();
begin
  if private.visible_post_author(target) is null then
    raise exception using errcode = 'RC003', message = 'post_not_found';
  end if;
  perform private.consume_rate_limit('save', 600, interval '1 hour');
  insert into public.post_saves (post_id, user_id) values (target, me) on conflict do nothing;
end;
$$;

create function public.unsave_post(target uuid) returns void
language plpgsql security definer set search_path = '' as $$
declare me uuid := private.require_user();
begin
  delete from public.post_saves where post_id = target and user_id = me;
end;
$$;

-- Records that the caller sent the post on; returns the new share_count.
create function public.share_post(target uuid) returns int
language plpgsql security definer set search_path = '' as $$
declare me uuid := private.require_user();
begin
  if private.visible_post_author(target) is null then
    raise exception using errcode = 'RC003', message = 'post_not_found';
  end if;
  perform private.consume_rate_limit('share', 120, interval '1 hour');
  insert into public.post_shares (post_id, user_id) values (target, me);
  return (select share_count from public.posts where id = target);
end;
$$;

-- Adds a comment (parent null) or a reply to a top-level comment of the same post.
create function public.add_comment(target uuid, body text, parent uuid default null) returns uuid
language plpgsql security definer set search_path = '' as $$
declare
  me uuid := private.require_user();
  author uuid := private.visible_post_author(target);
  clean text := btrim(coalesce(body, ''));
  parent_row public.comments;
  new_id uuid;
begin
  if author is null then
    raise exception using errcode = 'RC003', message = 'post_not_found';
  end if;
  if clean = '' or char_length(clean) > 1000 then
    raise exception using errcode = 'RC003', message = 'invalid_body';
  end if;
  if parent is not null then
    select * into parent_row from public.comments c where c.id = parent;
    -- Replies go under a top-level comment of this post, from someone not blocked with its author.
    if not found or parent_row.post_id <> target or parent_row.parent_id is not null
       or private.is_blocked_between(parent_row.author_id, me) then
      raise exception using errcode = 'RC003', message = 'invalid_parent';
    end if;
  end if;
  perform private.consume_rate_limit('comment', 120, interval '1 hour');
  insert into public.comments (post_id, author_id, parent_id, body)
  values (target, me, parent, clean) returning id into new_id;
  return new_id;
end;
$$;

-- The comment's author, or the post's author, may delete it (replies go with it).
create function public.delete_comment(target uuid) returns void
language plpgsql security definer set search_path = '' as $$
declare me uuid := private.require_user();
begin
  delete from public.comments c
   where c.id = target
     and (c.author_id = me or exists (select 1 from public.posts p where p.id = c.post_id and p.author_id = me));
end;
$$;

create function public.like_comment(target uuid) returns int
language plpgsql security definer set search_path = '' as $$
declare
  me uuid := private.require_user();
  c public.comments;
begin
  select * into c from public.comments x where x.id = target;
  if not found or private.visible_post_author(c.post_id) is null
     or private.is_blocked_between(c.author_id, me) then
    raise exception using errcode = 'RC003', message = 'comment_not_found';
  end if;
  perform private.consume_rate_limit('like', 600, interval '1 hour');
  insert into public.comment_likes (comment_id, user_id) values (target, me) on conflict do nothing;
  return (select like_count from public.comments where id = target);
end;
$$;

create function public.unlike_comment(target uuid) returns int
language plpgsql security definer set search_path = '' as $$
declare me uuid := private.require_user();
begin
  delete from public.comment_likes where comment_id = target and user_id = me;
  return coalesce((select c.like_count from public.comments c
                    where c.id = target and private.visible_post_author(c.post_id) is not null), 0);
end;
$$;

-- Comments of a post (parent null: top-level, newest first) or replies to one comment (oldest
-- first). Keyset paging: pass the last row's created_at / id as after_at / after_id.
-- Empty if the caller can't see the post. Comments by people blocked with the caller are hidden.
create function public.list_comments(target uuid, parent uuid default null, page_size int default 20,
                                     after_at timestamptz default null, after_id uuid default null)
returns table (id uuid, post_id uuid, author_id uuid, username text, display_name text, avatar_path text,
               parent_id uuid, body text, like_count int, reply_count int, liked_by_me boolean,
               created_at timestamptz)
language plpgsql stable security definer set search_path = '' as $$
declare
  me uuid := private.require_user();
  lim int := least(greatest(page_size, 1), 50);
begin
  if private.visible_post_author(target) is null then
    return;
  end if;
  if parent is null then
    return query
      select c.id, c.post_id, c.author_id, p.username, p.display_name, p.avatar_path, c.parent_id, c.body,
             c.like_count, c.reply_count,
             exists (select 1 from public.comment_likes l where l.comment_id = c.id and l.user_id = me),
             c.created_at
        from public.comments c join public.profiles p on p.id = c.author_id
       where c.post_id = target and c.parent_id is null
         and not private.is_blocked_between(c.author_id, me)
         and (after_at is null or (c.created_at, c.id) < (after_at, after_id))
       order by c.created_at desc, c.id desc
       limit lim;
  else
    return query
      select c.id, c.post_id, c.author_id, p.username, p.display_name, p.avatar_path, c.parent_id, c.body,
             c.like_count, c.reply_count,
             exists (select 1 from public.comment_likes l where l.comment_id = c.id and l.user_id = me),
             c.created_at
        from public.comments c join public.profiles p on p.id = c.author_id
       where c.post_id = target and c.parent_id = parent
         and not private.is_blocked_between(c.author_id, me)
         and (after_at is null or (c.created_at, c.id) > (after_at, after_id))
       order by c.created_at, c.id
       limit lim;
  end if;
end;
$$;

-- Counts and the caller's own state for several posts at once (for feeds and grids).
-- Posts the caller can't see are left out.
create function public.post_engagement(post_ids uuid[])
returns table (post_id uuid, like_count int, comment_count int, share_count int, save_count int,
               liked_by_me boolean, saved_by_me boolean)
language plpgsql stable security definer set search_path = '' as $$
declare me uuid := private.require_user();
begin
  return query
    select p.id, p.like_count, p.comment_count, p.share_count, p.save_count,
           exists (select 1 from public.post_likes l where l.post_id = p.id and l.user_id = me),
           exists (select 1 from public.post_saves s where s.post_id = p.id and s.user_id = me)
      from public.posts p
     where p.id = any (post_ids[1:100]) and private.can_view_content(p.author_id);
end;
$$;

revoke execute on function
  public.like_post(uuid), public.unlike_post(uuid), public.save_post(uuid), public.unsave_post(uuid),
  public.share_post(uuid), public.add_comment(uuid, text, uuid), public.delete_comment(uuid),
  public.like_comment(uuid), public.unlike_comment(uuid),
  public.list_comments(uuid, uuid, int, timestamptz, uuid), public.post_engagement(uuid[])
  from public, anon;
grant execute on function
  public.like_post(uuid), public.unlike_post(uuid), public.save_post(uuid), public.unsave_post(uuid),
  public.share_post(uuid), public.add_comment(uuid, text, uuid), public.delete_comment(uuid),
  public.like_comment(uuid), public.unlike_comment(uuid),
  public.list_comments(uuid, uuid, int, timestamptz, uuid), public.post_engagement(uuid[])
  to authenticated;

-- ===== 20261207120000_home_feed =====
-- Home feed: the caller's own posts plus posts of accounts they follow (accepted follows only),
-- newest first, keyset paged. Visibility goes through private.can_view_content, so blocks and
-- private accounts are respected; an unfollowed or blocked account's posts disappear at once.
--
-- media is a JSON array in display order of
--   {path, thumbnail_path, type: "image"|"video", width, height, duration_ms}
-- Files live in the private `posts` bucket: the app turns the paths into signed URLs.
-- Paging: pass the last row's created_at / id as after_at / after_id.

create function public.home_feed(page_size int default 10, after_at timestamptz default null, after_id uuid default null)
returns table (id uuid, author_id uuid, username text, display_name text, avatar_path text, kind text,
               caption text, location text, like_count int, comment_count int, share_count int, save_count int,
               liked_by_me boolean, saved_by_me boolean, created_at timestamptz, media jsonb)
language plpgsql
stable
security definer
set search_path = ''
as $$
declare
  me uuid := private.require_user();
begin
  return query
    select p.id, p.author_id, a.username, a.display_name, a.avatar_path, p.kind::text,
           p.caption, p.location, p.like_count, p.comment_count, p.share_count, p.save_count,
           exists (select 1 from public.post_likes l where l.post_id = p.id and l.user_id = me),
           exists (select 1 from public.post_saves s where s.post_id = p.id and s.user_id = me),
           p.created_at,
           coalesce((
             select jsonb_agg(jsonb_build_object(
                      'path', m.storage_path, 'thumbnail_path', m.thumbnail_path, 'type', m.media_type::text,
                      'width', m.width, 'height', m.height, 'duration_ms', m.duration_ms)
                    order by m.position)
               from public.post_media m where m.post_id = p.id), '[]'::jsonb)
      from public.posts p
      join public.profiles a on a.id = p.author_id
     where (p.author_id = me or private.is_following(me, p.author_id))
       and private.can_view_content(p.author_id)
       and (after_at is null or (p.created_at, p.id) < (after_at, after_id))
     order by p.created_at desc, p.id desc
     limit least(greatest(page_size, 1), 30);
end;
$$;

revoke execute on function public.home_feed(int, timestamptz, uuid) from public, anon;
grant execute on function public.home_feed(int, timestamptz, uuid) to authenticated;

-- ===== 20261208120000_profile_overview =====
-- Profile pages (feature 6): one call for a profile's header and stats, one paged call for its
-- post grid. Content rules go through private.can_view_content, so a private account shows its
-- card and counts of followers but no posts and no post count to people who don't follow it.
--
-- profile_overview(target): no row when the account doesn't exist or a block hides it either way.
-- post_count and total_likes are null when the content isn't visible to the caller.
--
-- profile_posts(target, ...): grid items, newest first, keyset paged (after_at / after_id).
-- Each item carries the first media file (for the tile) and how many files the post has.

create function public.profile_overview(target uuid)
returns table (id uuid, username text, display_name text, bio text, avatar_path text,
               follower_count int, following_count int, post_count int, total_likes bigint,
               is_private boolean, can_view_content boolean)
language plpgsql
stable
security definer
set search_path = ''
as $$
declare
  me uuid := private.require_user();
  viewable boolean;
begin
  if not private.can_view_profile(target) then
    return;
  end if;
  viewable := private.can_view_content(target);
  return query
    select p.id, p.username, p.display_name, p.bio, p.avatar_path,
           p.follower_count, p.following_count,
           case when viewable then (select count(*)::int from public.posts x where x.author_id = p.id) end,
           case when viewable then (select coalesce(sum(x.like_count), 0) from public.posts x where x.author_id = p.id) end,
           coalesce((select s.account_private from public.user_privacy_settings s where s.user_id = p.id), true),
           viewable
      from public.profiles p
     where p.id = target and p.username is not null;
end;
$$;

create function public.profile_posts(target uuid, page_size int default 18,
                                     after_at timestamptz default null, after_id uuid default null)
returns table (id uuid, kind text, like_count int, comment_count int, created_at timestamptz,
               media_count int, media_path text, thumbnail_path text, media_type text,
               width int, height int)
language plpgsql
stable
security definer
set search_path = ''
as $$
declare
  me uuid := private.require_user();
begin
  if not private.can_view_content(target) then
    return;
  end if;
  return query
    select p.id, p.kind::text, p.like_count, p.comment_count, p.created_at,
           (select count(*)::int from public.post_media m where m.post_id = p.id),
           f.storage_path, f.thumbnail_path, f.media_type::text, f.width, f.height
      from public.posts p
      left join lateral (select m.storage_path, m.thumbnail_path, m.media_type, m.width, m.height
                           from public.post_media m where m.post_id = p.id
                          order by m.position limit 1) f on true
     where p.author_id = target
       and (after_at is null or (p.created_at, p.id) < (after_at, after_id))
     order by p.created_at desc, p.id desc
     limit least(greatest(page_size, 1), 60);
end;
$$;

revoke execute on function public.profile_overview(uuid), public.profile_posts(uuid, int, timestamptz, uuid) from public, anon;
grant execute on function public.profile_overview(uuid), public.profile_posts(uuid, int, timestamptz, uuid) to authenticated;

-- ===== 20261209120000_reels =====
-- Reels (feature 7): a full-screen feed of short videos, and view counting.
--
-- reels_feed: reels (posts of kind 'reel') the caller may see: their own, public accounts, and
-- private accounts they follow; never across a block. Newest first, keyset paged. Rows carry what
-- the player overlay needs: author, counts, the caller's like/save/follow state, the video file.
--
-- post_views: one row per (post, viewer). record_view counts a viewer once, so replays and
-- scrolling back don't inflate posts.view_count. Authors' own views are not counted.

create table public.post_views (
  post_id   uuid not null references public.posts (id) on delete cascade,
  user_id   uuid not null references public.profiles (id) on delete cascade,
  viewed_at timestamptz not null default now(),
  primary key (post_id, user_id)
);
alter table public.post_views enable row level security;
revoke all on public.post_views from anon, authenticated;
-- No policies: written and read only through the functions below.

create function public.record_view(target uuid) returns int
language plpgsql security definer set search_path = '' as $$
declare
  me uuid := private.require_user();
  author uuid := private.visible_post_author(target);
  inserted int;
begin
  if author is null then
    raise exception using errcode = 'RC003', message = 'post_not_found';
  end if;
  if author <> me then
    perform private.consume_rate_limit('view', 3000, interval '1 hour');
    insert into public.post_views (post_id, user_id) values (target, me) on conflict do nothing;
    get diagnostics inserted = row_count;
    if inserted > 0 then
      update public.posts set view_count = view_count + 1 where id = target;
    end if;
  end if;
  return (select view_count from public.posts where id = target);
end;
$$;

create function public.reels_feed(page_size int default 8, after_at timestamptz default null, after_id uuid default null)
returns table (id uuid, author_id uuid, username text, display_name text, avatar_path text,
               caption text, like_count int, comment_count int, share_count int, save_count int, view_count int,
               liked_by_me boolean, saved_by_me boolean, following_author boolean, created_at timestamptz,
               video_path text, thumbnail_path text, width int, height int, duration_ms int)
language plpgsql
stable
security definer
set search_path = ''
as $$
declare
  me uuid := private.require_user();
begin
  return query
    select p.id, p.author_id, a.username, a.display_name, a.avatar_path,
           p.caption, p.like_count, p.comment_count, p.share_count, p.save_count, p.view_count,
           exists (select 1 from public.post_likes l where l.post_id = p.id and l.user_id = me),
           exists (select 1 from public.post_saves s where s.post_id = p.id and s.user_id = me),
           private.is_following(me, p.author_id),
           p.created_at,
           m.storage_path, m.thumbnail_path, m.width, m.height, m.duration_ms
      from public.posts p
      join public.profiles a on a.id = p.author_id
      join lateral (select x.storage_path, x.thumbnail_path, x.width, x.height, x.duration_ms
                      from public.post_media x
                     where x.post_id = p.id and x.media_type = 'video'
                     order by x.position limit 1) m on true
     where p.kind = 'reel'
       and private.can_view_content(p.author_id)
       and (after_at is null or (p.created_at, p.id) < (after_at, after_id))
     order by p.created_at desc, p.id desc
     limit least(greatest(page_size, 1), 20);
end;
$$;

revoke execute on function public.record_view(uuid), public.reels_feed(int, timestamptz, uuid) from public, anon;
grant execute on function public.record_view(uuid), public.reels_feed(int, timestamptz, uuid) to authenticated;
