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
