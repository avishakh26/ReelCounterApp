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
