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
