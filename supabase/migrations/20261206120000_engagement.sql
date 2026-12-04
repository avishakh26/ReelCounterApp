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
