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
