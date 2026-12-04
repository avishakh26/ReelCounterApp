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
