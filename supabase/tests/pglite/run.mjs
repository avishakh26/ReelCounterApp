// Applies every migration to an in-process Postgres (PGlite) with Supabase stubs, then checks
// constraints and row level security as real API roles. Exit code 1 on any failure.
//
//   cd supabase/tests/pglite && npm ci && npm test

import { PGlite } from '@electric-sql/pglite';
import { readdirSync, readFileSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';

const here = dirname(fileURLToPath(import.meta.url));
const migrationsDir = join(here, '..', '..', 'migrations');

const ALICE = '00000000-0000-4000-8000-00000000000a';
const BOB = '00000000-0000-4000-8000-00000000000b';

const db = new PGlite();
let failures = 0;
let passes = 0;

function report(ok, name, detail = '') {
  if (ok) {
    passes++;
    console.log(`  ok    ${name}`);
  } else {
    failures++;
    console.log(`  FAIL  ${name}${detail ? ` — ${detail}` : ''}`);
  }
}

/** Runs [fn] as an API role. userId = null means the anon role. */
async function as(userId, fn) {
  if (userId) {
    const claims = JSON.stringify({ sub: userId, role: 'authenticated' });
    await db.query(`select set_config('request.jwt.claims', $1, false)`, [claims]);
    await db.exec('set role authenticated');
  } else {
    await db.query(`select set_config('request.jwt.claims', '', false)`);
    await db.exec('set role anon');
  }
  try {
    return await fn();
  } finally {
    await db.exec('reset role');
  }
}

async function expectRows(name, userId, sql, params, expected) {
  try {
    const { rows } = await as(userId, () => db.query(sql, params));
    report(rows.length === expected, name, `expected ${expected} row(s), got ${rows.length}`);
    return rows;
  } catch (e) {
    report(false, name, `unexpected error ${e.code}: ${e.message}`);
    return [];
  }
}

async function expectError(name, userId, sql, params, code) {
  try {
    await as(userId, () => db.query(sql, params));
    report(false, name, `expected error ${code}, but it succeeded`);
  } catch (e) {
    report(e.code === code, name, `expected ${code}, got ${e.code}: ${e.message}`);
  }
}

async function expectValue(name, userId, sql, params, expected) {
  try {
    const { rows } = await as(userId, () => db.query(sql, params));
    const actual = rows[0] ? Object.values(rows[0])[0] : undefined;
    report(actual === expected, name, `expected ${JSON.stringify(expected)}, got ${JSON.stringify(actual)}`);
  } catch (e) {
    report(false, name, `unexpected error ${e.code}: ${e.message}`);
  }
}

// ── Setup ──────────────────────────────────────────────────────────────
await db.exec(readFileSync(join(here, 'supabase_stubs.sql'), 'utf8'));
const migrations = readdirSync(migrationsDir).filter((f) => f.endsWith('.sql')).sort();
for (const file of migrations) {
  await db.exec(readFileSync(join(migrationsDir, file), 'utf8'));
  console.log(`applied ${file}`);
}
await db.query(`insert into auth.users (id, email) values ($1, 'alice@example.com'), ($2, 'bob@example.com')`, [ALICE, BOB]);

// ── New users ──────────────────────────────────────────────────────────
console.log('\nnew users');
{
  const { rows } = await db.query('select count(*)::int as n from public.profiles');
  report(rows[0].n === 2, 'trigger creates a profile per user');
  const settings = await db.query('select count(*)::int as n from public.user_privacy_settings');
  report(settings.rows[0].n === 2, 'trigger creates privacy settings per user');
}

// ── Profiles: visibility and ownership ────────────────────────────────
console.log('\nprofiles');
await expectRows('profile cards are visible to every signed-in user (alice and bob)', ALICE, 'select id from public.profiles', [], 2);
await expectError('anon cannot read profiles', null, 'select id from public.profiles', [], '42501');
await expectRows('user can set their own username', ALICE,
  `update public.profiles set username = 'alice', display_name = 'Alice' where id = $1 returning id`, [ALICE], 1);
await expectRows("user can't update someone else's profile", ALICE,
  `update public.profiles set username = 'mallory' where id = $1 returning id`, [BOB], 0);
await expectError("user can't change their profile id", ALICE,
  `update public.profiles set id = gen_random_uuid() where id = $1`, [ALICE], '42501');
await expectError("user can't change timestamps", ALICE,
  `update public.profiles set created_at = now() where id = $1`, [ALICE], '42501');
await expectError("user can't insert profiles", ALICE,
  `insert into public.profiles (id) values (gen_random_uuid())`, [], '42501');
await expectError("user can't delete profiles", ALICE,
  `delete from public.profiles where id = $1`, [ALICE], '42501');

// ── Username rules ────────────────────────────────────────────────────
console.log('\nusername rules');
await expectError('uppercase is rejected', ALICE, `update public.profiles set username = 'Alice' where id = $1`, [ALICE], '23514');
await expectError('too short is rejected', ALICE, `update public.profiles set username = 'al' where id = $1`, [ALICE], '23514');
await expectError('consecutive periods are rejected', ALICE, `update public.profiles set username = 'a..b' where id = $1`, [ALICE], '23514');
await expectError('leading underscore is rejected', ALICE, `update public.profiles set username = '_alice' where id = $1`, [ALICE], '23514');
await expectError('reserved name is rejected with RC001', ALICE, `update public.profiles set username = 'admin' where id = $1`, [ALICE], 'RC001');
await expectError('taken name is rejected with 23505', BOB, `update public.profiles set username = 'alice' where id = $1`, [BOB], '23505');
await expectRows('valid name with period and underscore is accepted', BOB,
  `update public.profiles set username = 'bob.the_builder' where id = $1 returning id`, [BOB], 1);

// ── check_username RPC ────────────────────────────────────────────────
console.log('\ncheck_username');
await expectValue("someone else's username is taken", BOB, `select public.check_username('alice')`, [], 'taken');
await expectValue('your own username is available to you', ALICE, `select public.check_username('alice')`, [], 'available');
await expectValue('reserved names are reported', ALICE, `select public.check_username('support')`, [], 'reserved');
await expectValue('free names are available', ALICE, `select public.check_username('carol_99')`, [], 'available');
await expectValue('malformed names are invalid', ALICE, `select public.check_username('Carol')`, [], 'invalid');
await expectError('anon cannot call check_username', null, `select public.check_username('alice')`, [], '42501');

// ── Other profile fields ──────────────────────────────────────────────
console.log('\nprofile fields');
await expectRows('avatar in your own folder is accepted', ALICE,
  `update public.profiles set avatar_path = $1 || '/a.webp' where id = $1 returning id`, [ALICE], 1);
await expectError("avatar in someone else's folder is rejected", ALICE,
  `update public.profiles set avatar_path = $2 || '/a.webp' where id = $1`, [ALICE, BOB], '23514');
await expectError('display name with surrounding spaces is rejected', ALICE,
  `update public.profiles set display_name = ' Alice ' where id = $1`, [ALICE], '23514');
await expectError('display name over 50 chars is rejected', ALICE,
  `update public.profiles set display_name = repeat('a', 51) where id = $1`, [ALICE], '23514');
await expectError('bio over 160 chars is rejected', ALICE,
  `update public.profiles set bio = repeat('b', 161) where id = $1`, [ALICE], '23514');
await expectRows('bio of 160 chars is accepted', ALICE,
  `update public.profiles set bio = repeat('b', 160) where id = $1 returning id`, [ALICE], 1);

// ── Privacy settings ──────────────────────────────────────────────────
console.log('\nprivacy settings');
await expectRows('user sees only their own settings', ALICE, 'select user_id from public.user_privacy_settings', [], 1);
await expectRows('user can update their own settings', ALICE,
  `update public.user_privacy_settings set stealth_mode = true where user_id = $1 returning user_id`, [ALICE], 1);
await expectRows("user can't update someone else's settings", ALICE,
  `update public.user_privacy_settings set stealth_mode = true where user_id = $1 returning user_id`, [BOB], 0);
await expectError("user can't insert settings rows", ALICE,
  `insert into public.user_privacy_settings (user_id) values ($1)`, [ALICE], '42501');
await expectError("user can't read the reserved-name list", ALICE,
  'select name from private.reserved_usernames', [], '42501');

// ── Avatar storage ────────────────────────────────────────────────────
console.log('\navatar storage');
await expectRows('upload into your own folder is allowed', ALICE,
  `insert into storage.objects (bucket_id, name) values ('avatars', $1 || '/x.webp') returning id`, [ALICE], 1);
await expectError("upload into someone else's folder is denied", ALICE,
  `insert into storage.objects (bucket_id, name) values ('avatars', $1 || '/x.webp')`, [BOB], '42501');
await expectRows("user can't delete someone else's avatar", BOB,
  `delete from storage.objects where bucket_id = 'avatars' and name = $1 || '/x.webp' returning id`, [ALICE], 0);
await expectRows('user can delete their own avatar', ALICE,
  `delete from storage.objects where bucket_id = 'avatars' and name = $1 || '/x.webp' returning id`, [ALICE], 1);

// ── Phase 5: devices and activity uploads ─────────────────────────────
// Fresh users so earlier tests (e.g. Alice's stealth mode) don't interfere.
const CAROL = '00000000-0000-4000-8000-00000000000c';
const DAVE = '00000000-0000-4000-8000-00000000000d';
const ERIN = '00000000-0000-4000-8000-00000000000e';
const CAROL_PHONE = '10000000-0000-4000-8000-00000000000c';
const DAVE_PHONE = '10000000-0000-4000-8000-00000000000d';
await db.query(
  `insert into auth.users (id, email) values ($1, 'carol@example.com'), ($2, 'dave@example.com'), ($3, 'erin@example.com')`,
  [CAROL, DAVE, ERIN],
);

const today = new Date().toISOString().slice(0, 10);
const upsert = `
  insert into public.daily_activity_summaries
    (user_id, device_id, platform_id, activity_date, tz_id, foreground_ms, session_count,
     estimated_reels, estimated_reels_low, estimated_reels_high, quality, source, estimation_version, revision)
  values ($1, $2, $3, $4::date, 'Europe/Berlin', $5, 3, $6, $7, $8, $9::public.metric_quality, $10::public.activity_source, 1, $11)
  on conflict (user_id, device_id, platform_id, activity_date)
  do update set foreground_ms = excluded.foreground_ms, estimated_reels = excluded.estimated_reels,
                estimated_reels_low = excluded.estimated_reels_low, estimated_reels_high = excluded.estimated_reels_high,
                revision = excluded.revision
  returning id`;
const row = (user, device, { platform = 'tiktok', date = today, ms = 600000, est = 27, low = 14, high = 48, quality = 'ESTIMATED', source = 'usage_stats', revision = 1 } = {}) =>
  [user, device, platform, date, ms, est, low, high, quality, source, revision];

console.log('\ndevices');
await expectRows('a user registers their own device', CAROL,
  `insert into public.devices (id, user_id) values ($1, $2) returning id`, [CAROL_PHONE, CAROL], 1);
await expectRows('another user registers theirs', DAVE,
  `insert into public.devices (id, user_id) values ($1, $2) returning id`, [DAVE_PHONE, DAVE], 1);
await expectError("a device can't be registered for someone else", CAROL,
  `insert into public.devices (id, user_id) values (gen_random_uuid(), $1)`, [DAVE], '42501');
await expectError("a device can't be handed to another user", CAROL,
  `update public.devices set user_id = $2 where id = $1`, [CAROL_PHONE, DAVE], '42501');
await expectRows("users can't see each other's devices", DAVE, 'select id from public.devices', [], 1);

console.log('\nactivity uploads');
await expectRows('own estimated row from own device is accepted', CAROL, upsert, row(CAROL, CAROL_PHONE), 1);
await expectError("uploading from someone else's device is denied", CAROL, upsert, row(CAROL, DAVE_PHONE, { platform: 'instagram' }), '42501');
await expectError("uploading as someone else is denied", CAROL, upsert, row(DAVE, DAVE_PHONE), '42501');
await expectError('clients cannot claim VERIFIED', CAROL, upsert,
  row(CAROL, CAROL_PHONE, { platform: 'youtube', quality: 'VERIFIED', est: null, low: null, high: null }), '42501');
await expectError('clients cannot write data-portability rows', CAROL, upsert,
  row(CAROL, CAROL_PHONE, { platform: 'facebook', source: 'data_portability' }), '42501');
await expectError('ESTIMATED without its range is rejected', CAROL, upsert,
  row(CAROL, CAROL_PHONE, { platform: 'instagram', low: null }), '23514');
await expectError('more than 25 hours in a day is rejected', CAROL, upsert,
  row(CAROL, CAROL_PHONE, { platform: 'instagram', ms: 25 * 3600000 + 1 }), '23514');
await expectError('an implausible date is rejected', CAROL, upsert,
  row(CAROL, CAROL_PHONE, { platform: 'instagram', date: '2019-12-31' }), '23514');

await expectRows('a newer revision updates the row', CAROL, upsert, row(CAROL, CAROL_PHONE, { ms: 900000, est: 41, low: 21, high: 72, revision: 2 }), 1);
await as(CAROL, () => db.query(upsert, row(CAROL, CAROL_PHONE, { ms: 1, est: 0, low: 0, high: 0, revision: 1 })));
await expectValue('a stale revision is silently ignored', CAROL,
  `select foreground_ms::int from public.daily_activity_summaries where user_id = $1 and platform_id = 'tiktok'`, [CAROL], 900000);
await expectError('key columns are immutable', CAROL,
  `update public.daily_activity_summaries set activity_date = activity_date - 1, revision = 99 where user_id = $1`, [CAROL], '23514');

// ── Phase 5: who can see what ─────────────────────────────────────────
console.log('\nvisibility');
const carolActivity = `select id from public.daily_activity_summaries where user_id = '${CAROL}'`;
const carolProfile = `select id from public.profiles where id = '${CAROL}'`;
await expectRows('a stranger sees no activity', DAVE, carolActivity, [], 0);
await expectRows('a stranger sees the profile card (only content is gated)', DAVE, carolProfile, [], 1);

await db.query(
  `insert into public.friendships (user_low, user_high, requested_by, status)
   values (least($1::uuid, $2::uuid), greatest($1::uuid, $2::uuid), $1, 'accepted')`, [CAROL, DAVE]);
await expectRows('an accepted friend sees activity', DAVE, carolActivity, [], 1);
await expectRows('an accepted friend sees the profile', DAVE, carolProfile, [], 1);
await expectRows('an accepted friend sees per-user totals', DAVE,
  `select user_id from public.daily_activity_totals where user_id = '${CAROL}'`, [], 1);
await expectRows('a third person still sees nothing', ERIN, carolActivity, [], 0);

await as(CAROL, () => db.query(
  `insert into public.user_platform_settings (user_id, platform_id, visibility) values ($1, 'tiktok', 'private')`, [CAROL]));
await expectRows('a private platform is hidden even from friends', DAVE, carolActivity, [], 0);
await as(CAROL, () => db.query(`update public.user_platform_settings set visibility = 'friends' where user_id = $1`, [CAROL]));
await expectRows('making it friends-only again shows it', DAVE, carolActivity, [], 1);

await as(CAROL, () => db.query(`update public.user_privacy_settings set activity_visibility = 'private' where user_id = $1`, [CAROL]));
await expectRows('private account-level activity hides everything', DAVE, carolActivity, [], 0);
await as(CAROL, () => db.query(`update public.user_privacy_settings set activity_visibility = 'friends', stealth_mode = true where user_id = $1`, [CAROL]));
await expectRows('stealth mode hides activity from friends', DAVE, carolActivity, [], 0);
await expectRows("friends can't read whether stealth is on", DAVE,
  `select user_id from public.user_privacy_settings where user_id = '${CAROL}'`, [], 0);

await as(CAROL, () => db.query(
  `update public.user_privacy_settings set stealth_mode = false, activity_visibility = 'public', profile_visibility = 'public' where user_id = $1`, [CAROL]));
await as(CAROL, () => db.query(`update public.user_platform_settings set visibility = 'public' where user_id = $1`, [CAROL]));
await expectRows('public activity is visible to strangers', ERIN, carolActivity, [], 1);
await expectRows('a public profile is visible to strangers', ERIN, carolProfile, [], 1);

await db.query(`insert into public.user_blocks (blocker_id, blocked_id) values ($1, $2)`, [CAROL, ERIN]);
await expectRows('a blocked user sees nothing, even public activity', ERIN, carolActivity, [], 0);
await expectRows('a blocked user cannot see the profile', ERIN, carolProfile, [], 0);
await expectRows("the blocked user can't see the block", ERIN, 'select blocker_id from public.user_blocks', [], 0);
await expectRows('the blocker sees their block', CAROL, 'select blocked_id from public.user_blocks', [], 1);

console.log('\nsocial graph and settings');
await expectRows('both friends see their friendship', CAROL, 'select id from public.friendships', [], 1);
await expectRows('outsiders do not', ERIN, 'select id from public.friendships', [], 0);
await expectError("friendships can't be created directly (Phase 6 RPCs only)", ERIN,
  `insert into public.friendships (user_low, user_high, requested_by) values (least($1::uuid, $2::uuid), greatest($1::uuid, $2::uuid), $1)`,
  [ERIN, DAVE], '42501');
await db.query(
  `insert into public.friendships (user_low, user_high, requested_by) values (least($1::uuid, $2::uuid), greatest($1::uuid, $2::uuid), $1)`,
  [ERIN, DAVE]);
await expectRows('a pending request reveals the profile to its counterpart', ERIN,
  `select id from public.profiles where id = '${DAVE}'`, [], 1);
await expectRows('but not their activity', ERIN, `select id from public.daily_activity_summaries where user_id = '${DAVE}'`, [], 0);
await expectRows("platform settings are private to their owner", DAVE,
  `select platform_id from public.user_platform_settings where user_id = '${CAROL}'`, [], 0);
await expectRows('reference platforms are readable', ERIN, 'select id from public.platforms', [], 4);
await expectError('reference data is read-only', ERIN,
  `insert into public.platforms (id, display_name, android_packages, default_quality) values ('x', 'X', '{}', 'ESTIMATED')`, [], '42501');
await expectError('anon cannot read activity', null, 'select id from public.daily_activity_summaries', [], '42501');

// ── Phase 6: search, friend requests, blocks, presence ────────────────
const FRAN = '00000000-0000-4000-8000-0000000000f1';
const GABE = '00000000-0000-4000-8000-0000000000f2';
const HANA = '00000000-0000-4000-8000-0000000000f3';
const IVAN = '00000000-0000-4000-8000-0000000000f4';
await db.query(
  `insert into auth.users (id, email) values ($1, 'fran@example.com'), ($2, 'gabe@example.com'), ($3, 'hana@example.com'), ($4, 'ivan@example.com')`,
  [FRAN, GABE, HANA, IVAN],
);
for (const [id, name] of [[FRAN, 'fran'], [GABE, 'gabe'], [HANA, 'hana_k'], [IVAN, 'ivan']]) {
  await as(id, () => db.query(`update public.profiles set username = $2 where id = $1`, [id, name]));
}
const rpc = async (user, sql, params = []) => (await as(user, () => db.query(sql, params))).rows;
const one = async (user, sql, params = []) => Object.values((await rpc(user, sql, params))[0])[0];

console.log('\nsearch');
{
  const results = await rpc(FRAN, `select * from public.search_profiles('ga')`);
  report(results.length === 1 && results[0].username === 'gabe', 'prefix search finds a user');
  report(
    Object.keys(results[0]).sort().join(',') === 'avatar_path,display_name,id,relationship,username',
    'search returns only public card fields and the relationship (no email, no settings)',
  );
}
await expectRows('one character is too short to search', FRAN, `select * from public.search_profiles('g')`, [], 0);
await expectRows('you never find yourself', FRAN, `select * from public.search_profiles('fra')`, [], 0);
await expectRows('LIKE wildcards are treated literally', FRAN, `select * from public.search_profiles('%a')`, [], 0);
await as(IVAN, () => db.query(`update public.user_privacy_settings set discoverable = false where user_id = $1`, [IVAN]));
await expectRows('people who turned off discoverability are not found', FRAN, `select * from public.search_profiles('iv')`, [], 0);
await expectError('anon cannot search', null, `select * from public.search_profiles('ga')`, [], '42501');

console.log('\nfriend requests');
await expectValue('a request is sent', FRAN, `select public.send_friend_request($1)`, [GABE], 'requested');
await expectValue('sending twice is reported, not duplicated', FRAN, `select public.send_friend_request($1)`, [GABE], 'already_requested');
await expectValue('search shows it as outgoing', FRAN, `select relationship from public.search_profiles('gabe')`, [], 'outgoing');
await expectValue('and as incoming for the recipient', GABE, `select relationship from public.search_profiles('fran')`, [], 'incoming');
await expectValue("the sender can't accept their own request", FRAN, `select public.respond_friend_request($1, true)`, [GABE], 'not_found');
await expectValue("a third person can't accept it", HANA, `select public.respond_friend_request($1, true)`, [FRAN], 'not_found');
await expectValue('the recipient accepts', GABE, `select public.respond_friend_request($1, true)`, [FRAN], 'accepted');
await expectValue('they are now friends', FRAN, `select public.send_friend_request($1)`, [GABE], 'already_friends');
{
  const mine = await rpc(FRAN, `select * from public.my_connections()`);
  report(mine.length === 1 && mine[0].username === 'gabe' && mine[0].status === 'friend', 'my_connections lists the friendship');
  report(!('email' in mine[0]), 'my_connections exposes no email');
}

await expectValue('a second request is sent', HANA, `select public.send_friend_request($1)`, [FRAN], 'requested');
await expectValue('asking someone who already asked you makes you friends at once', FRAN, `select public.send_friend_request($1)`, [HANA], 'accepted');
await expectValue('either friend can remove the friendship', HANA, `select public.remove_friend($1)`, [FRAN], 'removed');

await expectValue('a declined request is deleted', HANA, `select public.send_friend_request($1)`, [GABE], 'requested');
await expectValue('the recipient declines', GABE, `select public.respond_friend_request($1, false)`, [HANA], 'declined');
await expectRows("the sender isn't told about the decline (no row left)", HANA, `select * from public.my_connections()`, [], 0);

await expectValue('only the sender can cancel', HANA, `select public.send_friend_request($1)`, [GABE], 'requested');
await expectValue("the recipient can't cancel someone else's request", GABE, `select public.cancel_friend_request($1)`, [HANA], 'not_found');
await expectValue('the sender cancels', HANA, `select public.cancel_friend_request($1)`, [GABE], 'cancelled');

await as(HANA, () => db.query(`update public.user_privacy_settings set accept_friend_requests = false where user_id = $1`, [HANA]));
await expectValue('people who turned off requests can opt out', IVAN, `select public.send_friend_request($1)`, [HANA], 'not_accepting');
await as(HANA, () => db.query(`update public.user_privacy_settings set accept_friend_requests = true where user_id = $1`, [HANA]));
await expectValue('requests to yourself are refused', FRAN, `select public.send_friend_request($1)`, [FRAN], 'not_found');
await expectValue('requests to unknown ids are refused', FRAN, `select public.send_friend_request(gen_random_uuid())`, [], 'not_found');

console.log('\nblocks');
await expectValue('blocking ends the friendship', GABE, `select public.block_user($1)`, [FRAN], 'blocked');
await expectRows('the friendship is gone for both', FRAN, `select * from public.my_connections()`, [], 0);
await expectValue("the blocked user can't send a request (and isn't told why)", FRAN, `select public.send_friend_request($1)`, [GABE], 'not_found');
await expectRows('blocked users disappear from search, both ways', FRAN, `select * from public.search_profiles('gabe')`, [], 0);
await expectRows('and the blocker cannot find the blocked user', GABE, `select * from public.search_profiles('fran')`, [], 0);
await expectRows('the blocker can list whom they blocked', GABE, `select * from public.my_blocked_users()`, [], 1);
await expectRows('the blocked person cannot', FRAN, `select * from public.my_blocked_users()`, [], 0);
await expectValue('unblocking works', GABE, `select public.unblock_user($1)`, [FRAN], 'unblocked');
await expectValue("but doesn't restore the friendship", FRAN, `select public.send_friend_request($1)`, [GABE], 'requested');

console.log('\nrate limits');
{
  let code = null;
  for (let i = 0; i < 61 && !code; i++) {
    try {
      await as(HANA, () => db.query(`select * from public.search_profiles('fr')`));
    } catch (e) {
      code = e.code;
    }
  }
  report(code === 'RC002', 'the 61st search within a minute is refused with RC002', `got ${code}`);
}

console.log('\npresence');
await expectValue('only the recipient can answer the new request', FRAN, `select public.respond_friend_request($1, true)`, [GABE], 'not_found');
await expectValue('the recipient accepts it', GABE, `select public.respond_friend_request($1, true)`, [FRAN], 'accepted');
await db.query(`insert into realtime.messages (topic, extension) values ($1, 'presence')`, [`presence:${FRAN}`]);
async function joinsPresenceOf(viewer, owner) {
  await db.query(`select set_config('realtime.topic', $1, false)`, [`presence:${owner}`]);
  try {
    const { rows } = await as(viewer, () => db.query(`select id from realtime.messages where extension = 'presence'`));
    return rows.length > 0;
  } finally {
    await db.query(`select set_config('realtime.topic', '', false)`);
  }
}
report(!(await joinsPresenceOf(GABE, FRAN)), 'presence is off by default, even for friends');
await as(FRAN, () => db.query(`update public.user_privacy_settings set share_presence = true where user_id = $1`, [FRAN]));
report(await joinsPresenceOf(GABE, FRAN), 'a friend sees presence once the owner opts in');
report(!(await joinsPresenceOf(HANA, FRAN)), 'a non-friend never does');
report(await joinsPresenceOf(FRAN, FRAN), 'the owner can join their own channel');
await as(FRAN, () => db.query(`update public.user_privacy_settings set stealth_mode = true where user_id = $1`, [FRAN]));
report(!(await joinsPresenceOf(GABE, FRAN)), 'stealth mode hides presence');
await as(FRAN, () => db.query(`update public.user_privacy_settings set stealth_mode = false where user_id = $1`, [FRAN]));
await db.query(`select set_config('realtime.topic', $1, false)`, [`presence:${FRAN}`]);
await expectRows('the owner can share presence on their own channel', FRAN,
  `insert into realtime.messages (topic, extension) values ('x', 'presence') returning id`, [], 1);
await expectError("nobody can share presence on someone else's channel", GABE,
  `insert into realtime.messages (topic, extension) values ('x', 'presence')`, [], '42501');
await db.query(`select set_config('realtime.topic', 'presence:not-a-uuid', false)`);
report(!(await joinsPresenceOf(GABE, 'not-a-uuid')), 'malformed channel names are refused');

console.log('\nlive friendship updates');
async function broadcastsTo(topic) {
  const { rows } = await db.query(`select count(*)::int as n from realtime.messages where extension = 'broadcast' and topic = $1`, [topic]);
  return rows[0].n;
}
await db.query(`delete from realtime.messages where extension = 'broadcast'`);
await rpc(HANA, `select public.send_friend_request($1)`, [GABE]);
report(
  (await broadcastsTo(`friendships:${HANA}`)) === 1 && (await broadcastsTo(`friendships:${GABE}`)) === 1,
  'a request notifies both people',
);
report((await broadcastsTo(`friendships:${FRAN}`)) === 0, 'and nobody else');
await rpc(GABE, `select public.respond_friend_request($1, false)`, [HANA]);
report((await broadcastsTo(`friendships:${HANA}`)) === 2, 'a deleted request notifies the sender too');
{
  const { rows } = await db.query(`select distinct payload::text as p, event from realtime.messages where extension = 'broadcast'`);
  report(rows.length === 1 && rows[0].p === '{}' && rows[0].event === 'changed', 'updates carry no data, only "changed"');
}
async function receivesOn(viewer, topic) {
  await db.query(`select set_config('realtime.topic', $1, false)`, [topic]);
  try {
    const { rows } = await as(viewer, () => db.query(`select id from realtime.messages where extension = 'broadcast'`));
    return rows.length > 0;
  } finally {
    await db.query(`select set_config('realtime.topic', '', false)`);
  }
}
report(await receivesOn(GABE, `friendships:${GABE}`), 'a user receives their own friendship updates');
report(!(await receivesOn(GABE, `friendships:${HANA}`)), "but not someone else's");
await db.query(`select set_config('realtime.topic', $1, false)`, [`friendships:${HANA}`]);
await expectError("nobody can send fake updates to someone's channel", GABE,
  `insert into realtime.messages (topic, extension, event) values ('x', 'broadcast', 'changed')`, [], '42501');
await db.query(`select set_config('realtime.topic', '', false)`);

// ── Account deletion cascades ─────────────────────────────────────────
console.log('\naccount deletion');
await db.query('delete from auth.users where id = $1', [CAROL]);
{
  const devices = await db.query('select count(*)::int as n from public.devices where user_id = $1', [CAROL]);
  const activity = await db.query('select count(*)::int as n from public.daily_activity_summaries where user_id = $1', [CAROL]);
  const graph = await db.query('select count(*)::int as n from public.friendships where $1 in (user_low, user_high)', [CAROL]);
  report(devices.rows[0].n === 0 && activity.rows[0].n === 0 && graph.rows[0].n === 0,
    'deleting a user removes their devices, activity and friendships');
}
await db.query('delete from auth.users where id = $1', [ALICE]);
{
  const p = await db.query('select count(*)::int as n from public.profiles where id = $1', [ALICE]);
  const s = await db.query('select count(*)::int as n from public.user_privacy_settings where user_id = $1', [ALICE]);
  report(p.rows[0].n === 0 && s.rows[0].n === 0, 'deleting the auth user removes profile and settings');
}

// ── Privacy changes reach friends live ────────────────────────────────
console.log('\nprivacy change notifications');
const KAI = '00000000-0000-4000-8000-0000000000b1';
const LEA = '00000000-0000-4000-8000-0000000000b2';
await db.query(`insert into auth.users (id, email) values ($1, 'kai@example.com'), ($2, 'lea@example.com')`, [KAI, LEA]);
await db.query(`update public.profiles set username = case id when $1::uuid then 'kai' else 'lea' end where id in ($1, $2)`, [KAI, LEA]);
await rpc(KAI, `select public.send_friend_request($1)`, [LEA]);
await rpc(LEA, `select public.respond_friend_request($1, true)`, [KAI]);
await db.query(`delete from realtime.messages where extension = 'broadcast'`);
await as(KAI, () => db.query(`update public.user_privacy_settings set activity_visibility = 'private' where user_id = $1`, [KAI]));
{
  const { rows } = await db.query(
    `select event, payload->>'user_id' as owner from realtime.messages where extension = 'broadcast' and topic = $1`,
    [`friendships:${LEA}`],
  );
  report(rows.length === 1 && rows[0].event === 'activity' && rows[0].owner === KAI,
    'hiding your figures tells each friend whose figures changed');
}
await db.query(`delete from realtime.messages where extension = 'broadcast'`);
await as(KAI, () => db.query(`update public.user_privacy_settings set discoverable = false where user_id = $1`, [KAI]));
report((await broadcastsTo(`friendships:${LEA}`)) === 0, 'other privacy settings send nothing');

// ── Deleting your own account from the app ────────────────────────────
console.log('\ndelete_my_account');
const JUNO = '00000000-0000-4000-8000-0000000000a7';
await db.query(`insert into auth.users (id, email) values ($1, 'juno@example.com')`, [JUNO]);
await expectError('signed-out callers cannot delete accounts', null, 'select public.delete_my_account()', [], '42501');
{
  const before = await db.query('select count(*)::int as n from auth.users');
  try {
    await as(JUNO, () => db.query('select public.delete_my_account()'));
    report(true, 'a signed-in user can delete their account');
  } catch (e) {
    report(false, 'a signed-in user can delete their account', `${e.code}: ${e.message}`);
  }
  const after = await db.query('select count(*)::int as n from auth.users');
  const juno = await db.query('select count(*)::int as n from auth.users where id = $1', [JUNO]);
  const profile = await db.query('select count(*)::int as n from public.profiles where id = $1', [JUNO]);
  report(juno.rows[0].n === 0 && profile.rows[0].n === 0, 'their auth user and profile are gone');
  report(after.rows[0].n === before.rows[0].n - 1, 'and nobody else was deleted');
}

// ── Follow graph ──────────────────────────────────────────────────────
console.log('\nfollow graph');
const PUB = '00000000-0000-4000-8000-00000f0110f1';   // public creator
const PRV = '00000000-0000-4000-8000-00000f0110f2';   // private creator
const FAN = '00000000-0000-4000-8000-00000f0110f3';   // follower / non-friend
const FAN2 = '00000000-0000-4000-8000-00000f0110f4';
const BLK = '00000000-0000-4000-8000-00000f0110f5';   // will block FAN
for (const [id, n] of [[PUB, 'pub'], [PRV, 'prv'], [FAN, 'fan'], [FAN2, 'fan2'], [BLK, 'blk']]) {
  await db.query(`insert into auth.users (id, email) values ($1, $2)`, [id, `${n}@example.com`]);
  await db.query(`update public.profiles set username = $2, display_name = $2 where id = $1`, [id, `u_${n}`]);
}
await db.query(`update public.user_privacy_settings set account_private = true where user_id = $1`, [PRV]);
const counts = async (id) =>
  (await db.query('select follower_count f, following_count g from public.profiles where id = $1', [id])).rows[0];

// public account: follow takes effect at once
await expectValue('following a public account is immediate', FAN, `select public.follow_user($1)`, [PUB], 'following');
await expectValue('following twice is idempotent', FAN, `select public.follow_user($1)`, [PUB], 'following');
{
  const c = await counts(PUB), d = await counts(FAN);
  report(c.f === 1 && d.g === 1, 'counters: one follower and one following, no double count');
}
await expectValue('you cannot follow yourself', FAN, `select public.follow_user($1)`, [FAN], 'not_found');
await expectValue('unknown accounts are not found', FAN, `select public.follow_user(gen_random_uuid())`, [], 'not_found');
await expectError('signed-out callers cannot follow', null, `select public.follow_user($1)`, [PUB], '42501');
await expectError('follows cannot be inserted directly', FAN,
  `insert into public.follows (follower_id, followee_id) values ($1, $2)`, [FAN, FAN2], '42501');
await expectError("profile counters cannot be edited by users", FAN,
  `update public.profiles set follower_count = 999 where id = $1`, [FAN], '42501');

// private account: request, accept, reject
await expectValue('following a private account sends a request', FAN, `select public.follow_user($1)`, [PRV], 'requested');
await expectValue('a pending request does not count as a follower', FAN, `select follower_count::text from public.profiles where id = '${PRV}'`, [], '0');
await expectRows('the owner sees the request', PRV, 'select * from public.my_follow_requests()', [], 1);
await expectRows('others do not see it', FAN2, 'select * from public.my_follow_requests()', [], 0);
await expectRows("a pending requester cannot see the private account's followers", FAN, `select * from public.list_followers('${PRV}')`, [], 0);
await expectValue('a stranger cannot accept someone else\'s request', FAN2, `select public.respond_follow_request($1, true)`, [FAN], 'not_found');
await expectValue('the owner accepts', PRV, `select public.respond_follow_request($1, true)`, [FAN], 'accepted');
{
  const c = await counts(PRV);
  report(c.f === 1, 'accepting adds one follower');
}
await expectRows('an accepted follower can list the private followers', FAN, `select * from public.list_followers('${PRV}')`, [], 1);
await expectValue('a second request is rejected by the owner', FAN2, `select public.follow_user($1)`, [PRV], 'requested');
await expectValue('rejecting removes the request', PRV, `select public.respond_follow_request($1, false)`, [FAN2], 'rejected');
await expectRows('and nothing is left', PRV, 'select * from public.my_follow_requests()', [], 0);
await expectValue('a requester can cancel their request', FAN2, `select public.follow_user($1)`, [PRV], 'requested');
await expectValue('cancel returns unfollowed', FAN2, `select public.unfollow_user($1)`, [PRV], 'unfollowed');
await expectValue('unfollowing again is not_found', FAN2, `select public.unfollow_user($1)`, [PRV], 'not_found');

// content rule for later features
await expectValue('public content is viewable by non-followers', FAN2, `select private.can_view_content($1)`, [PUB], true);
await expectValue('private content is hidden from non-followers', FAN2, `select private.can_view_content($1)`, [PRV], false);
await expectValue('private content is visible to accepted followers', FAN, `select private.can_view_content($1)`, [PRV], true);
await expectValue('your own content is always visible', PRV, `select private.can_view_content($1)`, [PRV], true);
await expectError('signed-out callers cannot use the content rule', null, `select private.can_view_content($1)`, [PUB], '42501');

// switching private -> public accepts waiting requests
await expectValue('a new request to the private account', FAN2, `select public.follow_user($1)`, [PRV], 'requested');
await db.query(`update public.user_privacy_settings set account_private = false where user_id = $1`, [PRV]);
await expectValue('going public accepts pending requests', FAN2, `select status::text from public.follows where follower_id = '${FAN2}' and followee_id = '${PRV}'`, [], 'accepted');
{
  const c = await counts(PRV);
  report(c.f === 2, 'and they are counted');
}
await db.query(`update public.user_privacy_settings set account_private = true where user_id = $1`, [PRV]);

// relationship, mutual follows, lists
await expectValue('relationship: i follow', FAN, `select i_follow from public.relationship($1)`, [PUB], 'following');
await expectValue('relationship: none', FAN2, `select i_follow from public.relationship($1)`, [PUB], 'none');
await expectValue('follow back makes it mutual', PUB, `select public.follow_user($1)`, [FAN], 'following');
await expectValue('relationship: follows me', PUB, `select follows_me from public.relationship($1)`, [FAN], true);
await expectValue('list_following shows mutual flag', FAN, `select follows_me from public.list_following('${FAN}') where user_id = '${PUB}'`, [], true);
await expectValue('remove_follower removes them', PUB, `select public.remove_follower($1)`, [FAN], 'removed');
await expectValue('and the count follows', PUB, `select follower_count::text from public.profiles where id = '${PUB}'`, [], '0');
await expectValue('remove_follower of a non-follower is not_found', PUB, `select public.remove_follower($1)`, [FAN2], 'not_found');

// paging
for (let i = 0; i < 3; i++) {
  const id = `00000000-0000-4000-8000-00000f0110e${i}`;
  await db.query(`insert into auth.users (id, email) values ($1, $2)`, [id, `p${i}@example.com`]);
  await as(id, () => db.query(`select public.follow_user($1)`, [PUB]));
}
{
  const first = (await as(FAN, () => db.query(`select * from public.list_followers($1, 2)`, [PUB]))).rows;
  const last = first[first.length - 1];
  const next = (await as(FAN, () => db.query(`select * from public.list_followers($1, 2, $2, $3)`, [PUB, last.followed_at, last.user_id]))).rows;
  const ids = new Set([...first, ...next].map((r) => r.user_id));
  report(first.length === 2 && next.length === 1 && ids.size === 3, 'keyset paging returns each follower once');
}

// blocks
await as(FAN, () => db.query(`select public.follow_user($1)`, [BLK]));
await as(BLK, () => db.query(`select public.follow_user($1)`, [FAN]));
await expectValue('blocking works', BLK, `select public.block_user($1)`, [FAN], 'blocked');
await expectRows('blocking removes follows both ways', BLK, `select 1 from public.follows where (follower_id = '${BLK}' and followee_id = '${FAN}') or (follower_id = '${FAN}' and followee_id = '${BLK}')`, [], 0);
await expectValue('the blocked user cannot follow the blocker', FAN, `select public.follow_user($1)`, [BLK], 'not_found');
await expectValue('the blocker cannot follow the blocked user', BLK, `select public.follow_user($1)`, [FAN], 'not_found');
await expectRows('the blocked user cannot see the blocker\'s profile', FAN, `select id from public.profiles where id = '${BLK}'`, [], 0);
await expectValue('the block is invisible in relationship()', FAN, `select blocked_by_me::text from public.relationship($1)`, [BLK], 'false');
await expectValue('the blocker sees blocked_by_me', BLK, `select blocked_by_me::text from public.relationship($1)`, [FAN], 'true');
await expectValue("blocked users can't view the blocker's content", FAN, `select count(*)::text from public.list_followers('${BLK}')`, [], '0');

// deleting an account cleans up follows and counters
await db.query(`delete from auth.users where id = $1`, [FAN]);
await expectValue('deleting a follower updates counters', PRV, `select follower_count::text from public.profiles where id = '${PRV}'`, [], '1');

// ── Posts, media and storage ──────────────────────────────────────────
console.log('\nposts and media');
const AUTH = '00000000-0000-4000-8000-00000f0120a1';   // public author
const PRIV = '00000000-0000-4000-8000-00000f0120a2';   // private author
const FOL = '00000000-0000-4000-8000-00000f0120a3';    // accepted follower of PRIV
const STR = '00000000-0000-4000-8000-00000f0120a4';    // stranger
const BAD = '00000000-0000-4000-8000-00000f0120a5';    // blocked by AUTH
for (const [id, n] of [[AUTH, 'author'], [PRIV, 'private'], [FOL, 'follower'], [STR, 'stranger'], [BAD, 'blocked']]) {
  await db.query(`insert into auth.users (id, email) values ($1, $2)`, [id, `${n}@posts.example.com`]);
  await db.query(`update public.profiles set username = $2, display_name = $2 where id = $1`, [id, `p_${n}`]);
}
await db.query(`update public.user_privacy_settings set account_private = true where user_id = $1`, [PRIV]);
await as(FOL, () => db.query(`select public.follow_user($1)`, [PRIV]));
await as(PRIV, () => db.query(`select public.respond_follow_request($1, true)`, [FOL]));
await as(AUTH, () => db.query(`select public.block_user($1)`, [BAD]));

const uid = (n) => `00000000-0000-4000-8000-00000f0130${String(n).padStart(2, '0')}`;
const upload = (user, path) => as(user, () => db.query(`insert into storage.objects (bucket_id, name) values ('posts', $1)`, [path]));
const img = (path, extra = {}) => ({ path, type: 'image', width: 1080, height: 1350, size_bytes: 250000, ...extra });
const vid = (path, ms = 20000) => ({ path, type: 'video', width: 1080, height: 1920, duration_ms: ms, size_bytes: 5000000, thumbnail_path: path.replace('.mp4', '.jpg') });
const createPost = (user, id, kind, caption, media) =>
  as(user, () => db.query(`select public.create_post($1, $2::public.post_kind, $3, null, $4::jsonb) as id`, [id, kind, caption, JSON.stringify(media)]));
async function expectRpc(name, user, id, kind, caption, media, message) {
  try {
    await createPost(user, id, kind, caption, media);
    report(false, name, `expected ${message}, but it succeeded`);
  } catch (e) {
    report(e.code === 'RC003' && e.message === message, name, `expected RC003 ${message}, got ${e.code} ${e.message}`);
  }
}
const profileCounts = async (id) =>
  (await db.query('select post_count p, reel_count r from public.profiles where id = $1', [id])).rows[0];

// publishing a photo post with two images and hashtags
const P1 = uid(1);
await upload(AUTH, `${AUTH}/${P1}/1.jpg`);
await upload(AUTH, `${AUTH}/${P1}/2.jpg`);
await createPost(AUTH, P1, 'photo', 'Sunset #Sunset #beach #sunset', [img(`${AUTH}/${P1}/1.jpg`), img(`${AUTH}/${P1}/2.jpg`)]);
await expectValue('the post is saved', AUTH, `select kind::text from public.posts where id = '${P1}'`, [], 'photo');
await expectValue('media keep their order', AUTH, `select string_agg(position::text, ',' order by position) from public.post_media where post_id = '${P1}'`, [], '0,1');
await expectValue('hashtags are parsed, lower-cased and de-duplicated', AUTH,
  `select string_agg(h.tag, ',' order by h.tag) from public.post_hashtags ph join public.hashtags h on h.id = ph.hashtag_id where ph.post_id = '${P1}'`, [], 'beach,sunset');
{
  const c = await profileCounts(AUTH);
  report(c.p === 1 && c.r === 0, 'the profile post count goes up');
}

// validation
await expectRpc('files that were never uploaded are refused', AUTH, uid(2), 'photo', 'x', [img(`${AUTH}/${uid(2)}/1.jpg`)], 'upload_missing');
await upload(AUTH, `${AUTH}/${uid(3)}/1.jpg`);
await expectRpc("a path for a different post id is refused", AUTH, uid(4), 'photo', 'x', [img(`${AUTH}/${uid(3)}/1.jpg`)], 'invalid_media');
await upload(STR, `${STR}/${uid(5)}/1.jpg`);
await expectRpc("someone else's folder is refused", AUTH, uid(5), 'photo', 'x', [img(`${STR}/${uid(5)}/1.jpg`)], 'invalid_media');
await expectRpc('path tricks are refused', AUTH, uid(6), 'photo', 'x', [img(`${AUTH}/${uid(6)}/../x.jpg`)], 'invalid_media');
await expectRpc('no media is refused', AUTH, uid(7), 'photo', 'x', [], 'invalid_media');
await expectRpc('more than 10 files are refused', AUTH, uid(8), 'photo', 'x', Array.from({ length: 11 }, (_, i) => img(`${AUTH}/${uid(8)}/${i}.jpg`)), 'invalid_media');
await upload(AUTH, `${AUTH}/${uid(9)}/1.jpg`);
await upload(AUTH, `${AUTH}/${uid(9)}/2.mp4`);
await expectRpc('a photo post cannot hold a video', AUTH, uid(9), 'photo', 'x', [img(`${AUTH}/${uid(9)}/1.jpg`), vid(`${AUTH}/${uid(9)}/2.mp4`)], 'invalid_kind');
await expectRpc('a reel cannot be an image', AUTH, uid(9), 'reel', 'x', [img(`${AUTH}/${uid(9)}/1.jpg`)], 'invalid_kind');
await upload(AUTH, `${AUTH}/${uid(10)}/a.mp4`);
await upload(AUTH, `${AUTH}/${uid(10)}/b.mp4`);
await expectRpc('a video post holds exactly one video', AUTH, uid(10), 'video', 'x', [vid(`${AUTH}/${uid(10)}/a.mp4`), vid(`${AUTH}/${uid(10)}/b.mp4`)], 'invalid_kind');
await expectRpc('a reel over 90 seconds is refused', AUTH, uid(10), 'reel', 'x', [vid(`${AUTH}/${uid(10)}/a.mp4`, 91000)], 'too_long');
await expectRpc('captions over 2200 characters are refused', AUTH, uid(10), 'video', 'a'.repeat(2201), [vid(`${AUTH}/${uid(10)}/a.mp4`)], 'too_long');
await expectError('signed-out callers cannot publish', null,
  `select public.create_post($1, 'photo', 'x', null, '[]'::jsonb)`, [uid(11)], '42501');
await expectError('posts cannot be inserted directly', AUTH,
  `insert into public.posts (author_id, kind) values ($1, 'photo')`, [AUTH], '42501');
await expectError('posts cannot be edited directly', AUTH, `update public.posts set caption = 'hacked' where id = '${P1}'`, [], '42501');
await expectError('media cannot be inserted directly', AUTH,
  `insert into public.post_media (post_id, position, media_type, storage_path, size_bytes) values ('${P1}', 5, 'image', 'x/y/z.jpg', 1)`, [], '42501');

// a video post and a reel
const P2 = uid(12), P3 = uid(13);
await upload(AUTH, `${AUTH}/${P2}/v.mp4`);
await upload(AUTH, `${AUTH}/${P3}/r.mp4`);
await createPost(AUTH, P2, 'video', 'A video', [vid(`${AUTH}/${P2}/v.mp4`)]);
await createPost(AUTH, P3, 'reel', 'A reel #dance', [vid(`${AUTH}/${P3}/r.mp4`, 45000)]);
{
  const c = await profileCounts(AUTH);
  report(c.p === 2 && c.r === 1, 'reels count separately from posts');
}
await expectError('the same post id cannot be published twice', AUTH, `select public.create_post($1, 'video', 'x', null, $2::jsonb)`, [P2, JSON.stringify([vid(`${AUTH}/${P2}/v.mp4`)])], '23505');

// a private author's post
const P4 = uid(14);
await upload(PRIV, `${PRIV}/${P4}/1.jpg`);
await createPost(PRIV, P4, 'photo', 'Only for followers', [img(`${PRIV}/${P4}/1.jpg`)]);

// visibility
await expectRows('the author sees their posts', AUTH, `select id from public.posts where author_id = '${AUTH}'`, [], 3);
await expectRows("a stranger sees a public account's posts", STR, `select id from public.posts where author_id = '${AUTH}'`, [], 3);
await expectRows("a stranger sees a public post's media", STR, `select id from public.post_media where post_id = '${P1}'`, [], 2);
await expectRows("a stranger sees a public post's hashtags", STR, `select post_id from public.post_hashtags where post_id = '${P1}'`, [], 2);
await expectRows("a stranger can't see a private account's post", STR, `select id from public.posts where id = '${P4}'`, [], 0);
await expectRows("a stranger can't see a private post's media", STR, `select id from public.post_media where post_id = '${P4}'`, [], 0);
await expectRows('an accepted follower sees the private post', FOL, `select id from public.posts where id = '${P4}'`, [], 1);
await expectRows('the private author sees their own post', PRIV, `select id from public.posts where id = '${P4}'`, [], 1);
await expectRows("a blocked user can't see the blocker's posts", BAD, `select id from public.posts where author_id = '${AUTH}'`, [], 0);
await expectError('anon cannot read posts', null, 'select id from public.posts', [], '42501');
await expectRows('hashtag names are readable by anyone signed in', STR, `select tag from public.hashtags where tag = 'beach'`, [], 1);

// storage reads follow visibility
await expectRows("a stranger can read a public author's files", STR, `select id from storage.objects where bucket_id = 'posts' and name = '${AUTH}/${P1}/1.jpg'`, [], 1);
await expectRows("a stranger can't read a private author's files", STR, `select id from storage.objects where bucket_id = 'posts' and name = '${PRIV}/${P4}/1.jpg'`, [], 0);
await expectRows('a follower can read them', FOL, `select id from storage.objects where bucket_id = 'posts' and name = '${PRIV}/${P4}/1.jpg'`, [], 1);
await expectRows("a blocked user can't read the blocker's files", BAD, `select id from storage.objects where bucket_id = 'posts' and name = '${AUTH}/${P1}/1.jpg'`, [], 0);
await expectError("uploads into someone else's folder are denied", STR,
  `insert into storage.objects (bucket_id, name) values ('posts', $1)`, [`${AUTH}/${uid(20)}/x.jpg`], '42501');
await expectRows("others can't delete your files", STR, `delete from storage.objects where bucket_id = 'posts' and name = '${AUTH}/${P1}/1.jpg' returning id`, [], 0);

// editing
await expectValue('the author can edit the caption', AUTH, `select public.update_post($1, 'Edited #newtag', 'Dhaka')`, [P1], 'updated');
await expectValue('and the hashtags follow the new caption', AUTH,
  `select string_agg(h.tag, ',') from public.post_hashtags ph join public.hashtags h on h.id = ph.hashtag_id where ph.post_id = '${P1}'`, [], 'newtag');
await expectValue('the location is saved', AUTH, `select location from public.posts where id = '${P1}'`, [], 'Dhaka');
await expectValue("others can't edit your post", STR, `select public.update_post($1, 'hacked', null)`, [P1], 'not_found');
await expectError('an edited caption is length checked', AUTH, `select public.update_post($1, $2, null)`, [P1, 'a'.repeat(2201)], 'RC003');

// deleting
await expectRows("others can't delete your post", STR, `select * from public.delete_post('${P1}')`, [], 0);
{
  const rows = (await as(AUTH, () => db.query(`select * from public.delete_post($1)`, [P2]))).rows;
  report(rows.length === 2 && rows.some((r) => r.delete_post.endsWith('v.mp4')) && rows.some((r) => r.delete_post.endsWith('v.jpg')),
    'deleting returns the files to remove (video and thumbnail)');
}
await expectRows('the deleted post is gone', AUTH, `select id from public.posts where id = '${P2}'`, [], 0);
await expectValue('its media rows are gone too', AUTH, `select count(*)::text from public.post_media where post_id = '${P2}'`, [], '0');
{
  await as(AUTH, () => db.query(`select * from public.delete_post($1)`, [P3]));
  const c = await profileCounts(AUTH);
  report(c.p === 1 && c.r === 0, 'deleting updates post and reel counts');
}
await expectRows('deleting a post that does not exist returns nothing', AUTH, `select * from public.delete_post(gen_random_uuid())`, [], 0);

// account deletion removes everything
await db.query(`delete from auth.users where id = $1`, [PRIV]);
await expectValue("deleting an account removes its posts", AUTH, `select count(*)::text from public.posts where author_id = '${PRIV}'`, [], '0');

// ── Engagement: likes, saves, shares, comments ────────────────────────
console.log('\nengagement');
const eu = (n) => `00000000-0000-4000-8000-00000f0140${String(n).padStart(2, '0')}`;
const EA = eu(1);   // public author
const EB = eu(2);   // fan
const EC = eu(3);   // another fan
const EP = eu(4);   // private author
const EF = eu(5);   // accepted follower of EP
const ES = eu(6);   // stranger to EP
const EX = eu(7);   // blocked by EA after commenting
for (const [id, n] of [[EA, 'ea'], [EB, 'eb'], [EC, 'ec'], [EP, 'ep'], [EF, 'ef'], [ES, 'es'], [EX, 'ex']]) {
  await db.query(`insert into auth.users (id, email) values ($1, $2)`, [id, `${n}@eng.example.com`]);
  await db.query(`update public.profiles set username = $2, display_name = $2 where id = $1`, [id, `e_${n}`]);
}
await db.query(`update public.user_privacy_settings set account_private = true where user_id = $1`, [EP]);
await as(EF, () => db.query(`select public.follow_user($1)`, [EP]));
await as(EP, () => db.query(`select public.respond_follow_request($1, true)`, [EF]));

const EPOST = eu(10), EPOST2 = eu(11), PPOST = eu(12);
for (const [pid, author] of [[EPOST, EA], [EPOST2, EA], [PPOST, EP]]) {
  await db.query(`insert into public.posts (id, author_id, kind) values ($1, $2, 'photo')`, [pid, author]);
}
const eng = async (pid) => (await db.query('select like_count l, comment_count c, share_count s, save_count v from public.posts where id = $1', [pid])).rows[0];
async function expectMsg(name, user, sql, params, message) {
  try {
    await as(user, () => db.query(sql, params));
    report(false, name, `expected ${message}, but it succeeded`);
  } catch (e) {
    report(e.code === 'RC003' && e.message === message, name, `expected RC003 ${message}, got ${e.code} ${e.message}`);
  }
}

// likes
await expectValue('liking returns the new count', EB, `select public.like_post($1)`, [EPOST], 1);
await expectValue('liking twice does not double count', EB, `select public.like_post($1)`, [EPOST], 1);
await expectValue('a second person raises it', EC, `select public.like_post($1)`, [EPOST], 2);
await expectValue('the post row carries the count', EA, `select like_count from public.posts where id = $1`, [EPOST], 2);
await expectValue('post_engagement shows my like', EB, `select liked_by_me from public.post_engagement(array[$1::uuid])`, [EPOST], true);
await expectValue('post_engagement shows no like for the author', EA, `select liked_by_me from public.post_engagement(array[$1::uuid])`, [EPOST], false);
await expectValue('unliking lowers it', EB, `select public.unlike_post($1)`, [EPOST], 1);
await expectValue('unliking twice is harmless', EB, `select public.unlike_post($1)`, [EPOST], 1);
await expectMsg('liking a missing post is refused', EB, `select public.like_post(gen_random_uuid())`, [], 'post_not_found');
await expectError('likes cannot be written directly', EB, `insert into public.post_likes (post_id, user_id) values ($1, $2)`, [EPOST, EB], '42501');
await expectRows('you only read your own likes', EB, `select * from public.post_likes`, [], 0);
await expectRows('your own like is readable', EC, `select * from public.post_likes`, [], 1);
await expectError('anon cannot like', null, `select public.like_post($1)`, [EPOST], '42501');

// saves
await as(EB, () => db.query(`select public.save_post($1)`, [EPOST]));
await as(EB, () => db.query(`select public.save_post($1)`, [EPOST]));
await expectValue('saving counts once', EA, `select save_count from public.posts where id = $1`, [EPOST], 1);
await expectValue('post_engagement shows my save', EB, `select saved_by_me from public.post_engagement(array[$1::uuid])`, [EPOST], true);
await expectRows("the author cannot see who saved", EA, `select * from public.post_saves`, [], 0);
await as(EB, () => db.query(`select public.unsave_post($1)`, [EPOST]));
await expectValue('unsaving lowers it', EA, `select save_count from public.posts where id = $1`, [EPOST], 0);
await expectMsg('saving a missing post is refused', EB, `select public.save_post(gen_random_uuid())`, [], 'post_not_found');

// shares
await expectValue('sharing returns the count', EB, `select public.share_post($1)`, [EPOST], 1);
await expectValue('each share counts', EB, `select public.share_post($1)`, [EPOST], 2);
await expectRows('shares are not readable', EB, `select * from public.post_shares`, [], 0);

// comments
const c1 = await one(EB, `select public.add_comment($1, '  Nice one!  ')`, [EPOST]);
await expectValue('a comment is stored trimmed', EA, `select body from public.comments where id = $1`, [c1], 'Nice one!');
await expectValue('the post counts comments', EA, `select comment_count from public.posts where id = $1`, [EPOST], 1);
await expectMsg('an empty comment is refused', EB, `select public.add_comment($1, '   ')`, [EPOST], 'invalid_body');
await expectMsg('a too long comment is refused', EB, `select public.add_comment($1, $2)`, [EPOST, 'x'.repeat(1001)], 'invalid_body');
await expectError('comments cannot be written directly', EB, `insert into public.comments (post_id, author_id, body) values ($1, $2, 'x')`, [EPOST, EB], '42501');
const r1 = await one(EC, `select public.add_comment($1, 'Agreed', $2)`, [EPOST, c1]);
await expectValue('a reply raises the parent reply count', EA, `select reply_count from public.comments where id = $1`, [c1], 1);
await expectValue('replies count towards the post', EA, `select comment_count from public.posts where id = $1`, [EPOST], 2);
await expectMsg('a reply to a reply is refused', EB, `select public.add_comment($1, 'deep', $2)`, [EPOST, r1], 'invalid_parent');
await expectMsg('a parent from another post is refused', EB, `select public.add_comment($1, 'wrong', $2)`, [EPOST2, c1], 'invalid_parent');
await expectMsg('a missing parent is refused', EB, `select public.add_comment($1, 'wrong', gen_random_uuid())`, [EPOST], 'invalid_parent');

const c2 = await one(EC, `select public.add_comment($1, 'Second')`, [EPOST]);
await db.query(`update public.comments set created_at = now() + interval '1 minute' where id = $1`, [c2]);
{
  const rows = await rpc(EA, `select * from public.list_comments($1)`, [EPOST]);
  report(rows.length === 2 && rows[0].id === c2 && rows[1].id === c1, 'top-level comments list newest first, without replies');
  report(rows[1].reply_count === 1 && rows[1].username === 'e_eb', 'rows carry reply count and author');
}
{
  const first = await rpc(EA, `select * from public.list_comments($1, null, 1)`, [EPOST]);
  const next = await rpc(EA, `select * from public.list_comments($1, null, 1, $2, $3)`, [EPOST, first[0].created_at, first[0].id]);
  report(first.length === 1 && next.length === 1 && next[0].id === c1, 'keyset paging continues after the cursor');
}
await expectRows('replies list under their parent', EA, `select * from public.list_comments('${EPOST}', '${c1}')`, [], 1);

// comment likes
await expectValue('liking a comment returns the count', EC, `select public.like_comment($1)`, [c1], 1);
await expectValue('liking a comment twice is idempotent', EC, `select public.like_comment($1)`, [c1], 1);
await expectValue('the list shows my comment like', EC, `select liked_by_me from public.list_comments($1) where id = $2`, [EPOST, c1], true);
await expectValue('the list shows others no like', EB, `select liked_by_me from public.list_comments($1) where id = $2`, [EPOST, c1], false);
await expectValue('unliking a comment lowers it', EC, `select public.unlike_comment($1)`, [c1], 0);
await expectMsg('liking a missing comment is refused', EC, `select public.like_comment(gen_random_uuid())`, [], 'comment_not_found');

// deleting comments
await as(ES, () => db.query(`select public.delete_comment($1)`, [c2]));
await expectRows("a stranger cannot delete someone's comment", EA, `select id from public.comments where id = '${c2}'`, [], 1);
await as(EA, () => db.query(`select public.delete_comment($1)`, [c2]));
await expectRows("the post's author can delete a comment", EA, `select id from public.comments where id = '${c2}'`, [], 0);
await as(EB, () => db.query(`select public.delete_comment($1)`, [c1]));
await expectRows('deleting a comment removes its replies', EA, `select id from public.comments where post_id = '${EPOST}'`, [], 0);
{
  const c = await eng(EPOST);
  report(c.c === 0 && c.l === 1 && c.s === 2, 'counters follow deletes and keep the rest', JSON.stringify(c));
}

// private account
await expectMsg("a stranger cannot like a private account's post", ES, `select public.like_post($1)`, [PPOST], 'post_not_found');
await expectMsg('a stranger cannot comment', ES, `select public.add_comment($1, 'hi')`, [PPOST], 'post_not_found');
await expectMsg('a stranger cannot save', ES, `select public.save_post($1)`, [PPOST], 'post_not_found');
await expectMsg('a stranger cannot share', ES, `select public.share_post($1)`, [PPOST], 'post_not_found');
await expectRows('a stranger gets no engagement rows', ES, `select * from public.post_engagement(array['${PPOST}'::uuid])`, [], 0);
await expectValue('a follower can like', EF, `select public.like_post($1)`, [PPOST], 1);
const pc = await one(EF, `select public.add_comment($1, 'From a follower')`, [PPOST]);
await expectRows('the owner sees the follower comment', EP, `select * from public.list_comments('${PPOST}')`, [], 1);
await expectRows('a stranger lists no comments', ES, `select * from public.list_comments('${PPOST}')`, [], 0);
await expectRows('a stranger cannot read comment rows', ES, `select * from public.comments where post_id = '${PPOST}'`, [], 0);
await expectMsg('a stranger cannot like a comment there', ES, `select public.like_comment($1)`, [pc], 'comment_not_found');
await as(EF, () => db.query(`select public.unfollow_user($1)`, [EP]));
await expectMsg('after unfollowing, liking is refused again', EF, `select public.like_post($1)`, [PPOST], 'post_not_found');
await expectRows('after unfollowing, the comments are closed', EF, `select * from public.list_comments('${PPOST}')`, [], 0);

// blocks
const xc = await one(EX, `select public.add_comment($1, 'before the block')`, [EPOST2]);
await expectRows('before blocking, the comment is listed', EA, `select * from public.list_comments('${EPOST2}')`, [], 1);
await as(EA, () => db.query(`select public.block_user($1)`, [EX]));
await expectRows("a blocked person's comment is hidden from the blocker", EA, `select * from public.list_comments('${EPOST2}')`, [], 0);
await expectRows('other people still see that comment', EB, `select * from public.list_comments('${EPOST2}')`, [], 1);
await expectMsg('a blocked person cannot like', EX, `select public.like_post($1)`, [EPOST2], 'post_not_found');
await expectMsg('a blocked person cannot comment', EX, `select public.add_comment($1, 'again')`, [EPOST2], 'post_not_found');
await expectRows('a blocked person lists nothing', EX, `select * from public.list_comments('${EPOST2}')`, [], 0);

// cascades
await as(EB, () => db.query(`select public.like_post($1)`, [EPOST2]));
await db.query(`delete from auth.users where id = $1`, [EB]);
await expectValue("deleting an account removes its likes from the count", EA, `select like_count from public.posts where id = $1`, [EPOST2], 0);
await db.query(`delete from public.posts where id = $1`, [EPOST]);
await expectValue('deleting a post removes its comments', EA, `select count(*)::text from public.comments where post_id = '${EPOST}'`, [], '0');


// ── Home feed ─────────────────────────────────────────────────────────
console.log('\nhome feed');
const fu = (n) => `00000000-0000-4000-8000-00000f0150${String(n).padStart(2, '0')}`;
const FM = fu(1);    // the reader
const FA = fu(2);    // public, followed
const FB = fu(3);    // public, not followed
const FP = fu(4);    // private, followed (accepted)
const FQ = fu(5);    // private, request still pending
const FX = fu(6);    // followed, then blocked
const FY = fu(7);    // blocks the reader
for (const [id, n] of [[FM, 'fm'], [FA, 'fa'], [FB, 'fb'], [FP, 'fp'], [FQ, 'fq'], [FX, 'fx'], [FY, 'fy']]) {
  await db.query(`insert into auth.users (id, email) values ($1, $2)`, [id, `${n}@feed.example.com`]);
  await db.query(`update public.profiles set username = $2, display_name = $2 where id = $1`, [id, `f_${n}`]);
}
for (const id of [FP, FQ]) await db.query(`update public.user_privacy_settings set account_private = true where user_id = $1`, [id]);
for (const id of [FA, FP, FQ, FX, FY]) await as(FM, () => db.query(`select public.follow_user($1)`, [id]));
await as(FP, () => db.query(`select public.respond_follow_request($1, true)`, [FM]));
await as(FY, () => db.query(`select public.block_user($1)`, [FM]));

let tick = 0;
const fpost = async (id, author, caption = '') => {
  tick++;
  await db.query(`insert into public.posts (id, author_id, kind, caption, created_at) values ($1, $2, 'photo', $3, now() - ($4 || ' minutes')::interval)`,
    [id, author, caption, String(100 - tick)]);
};
const F1 = fu(11), F2 = fu(12), F3 = fu(13), F4 = fu(14), F5 = fu(15), F6 = fu(16), F7 = fu(17), F8 = fu(18);
await fpost(F1, FA, 'a1');
await fpost(F2, FB, 'b1');
await fpost(F3, FP, 'p1');
await fpost(F4, FQ, 'q1');
await fpost(F5, FM, 'mine');
await fpost(F6, FX, 'x1');
await fpost(F7, FY, 'y1');
await fpost(F8, FA, 'a2');
await db.query(`insert into public.post_media (post_id, position, media_type, storage_path, width, height, size_bytes) values
  ('${F8}', 1, 'image', 'b.jpg', 10, 10, 5), ('${F8}', 0, 'image', 'a.jpg', 10, 10, 5)`);

const feedFor = async (user, ...args) => rpc(user, `select * from public.home_feed(${args.map((_, i) => `$${i + 1}`).join(', ')})`, args);
{
  const ids = (await feedFor(FM)).map((r) => r.id);
  report(ids.includes(F1) && ids.includes(F8), "a followed account's posts are in the feed");
  report(ids.includes(F5), 'my own posts are in the feed');
  report(ids.includes(F3), "an accepted follower sees a private account's posts");
  report(!ids.includes(F2), "accounts I don't follow are left out");
  report(!ids.includes(F4), 'a pending follow request shows nothing yet');
  report(!ids.includes(F7), 'an account that blocked me is left out');
  report(ids.indexOf(F8) < ids.indexOf(F1), 'newest posts come first');
}
{
  const rows = await feedFor(FM);
  const withMedia = rows.find((r) => r.id === F8);
  report(withMedia.media.length === 2 && withMedia.media[0].path === 'a.jpg' && withMedia.media[1].path === 'b.jpg', 'media come in display order');
  report(rows.find((r) => r.id === F1).media.length === 0, 'a post without media has an empty list');
  report(withMedia.username === 'f_fa' && withMedia.kind === 'photo', 'rows carry the author and kind');
}
// paging
{
  const first = await feedFor(FM, 2);
  const second = await feedFor(FM, 2, first[1].created_at, first[1].id);
  const all = (await feedFor(FM)).map((r) => r.id);
  report(first.length === 2 && second.length === 2, 'page size is respected');
  report(JSON.stringify([...first, ...second].map((r) => r.id)) === JSON.stringify(all.slice(0, 4)), 'keyset paging continues without gaps or repeats');
  report((await feedFor(FM, 1000)).length === all.length, 'a huge page size is capped, not an error');
}
// own state
await as(FM, () => db.query(`select public.like_post($1)`, [F1]));
await as(FM, () => db.query(`select public.save_post($1)`, [F1]));
{
  const r = (await feedFor(FM)).find((x) => x.id === F1);
  report(r.liked_by_me === true && r.saved_by_me === true && r.like_count === 1 && r.save_count === 1, 'rows show my like and save and the counts');
  report((await feedFor(FM)).find((x) => x.id === F8).liked_by_me === false, 'others show no like');
}
// the graph changes the feed at once
await as(FM, () => db.query(`select public.unfollow_user($1)`, [FA]));
report(!(await feedFor(FM)).some((r) => r.author_id === FA), 'unfollowing removes their posts from the feed');
await as(FM, () => db.query(`select public.follow_user($1)`, [FB]));
report((await feedFor(FM)).some((r) => r.id === F2), 'following someone adds their posts');
await as(FM, () => db.query(`select public.block_user($1)`, [FX]));
report(!(await feedFor(FM)).some((r) => r.id === F6), 'blocking someone removes their posts from my feed');
await as(FP, () => db.query(`select public.remove_follower($1)`, [FM]));
report(!(await feedFor(FM)).some((r) => r.id === F3), 'being removed as a follower closes a private account again');
await expectError('anon cannot read the feed', null, `select * from public.home_feed()`, [], '42501');

// ── Profile overview and grid ─────────────────────────────────────────
console.log('\nprofile pages');
const pu = (n) => `00000000-0000-4000-8000-00000f0160${String(n).padStart(2, '0')}`;
const PM = pu(1), PA = pu(2), PP = pu(3), PB = pu(4), PN = pu(5);
for (const [id, n] of [[PM, 'pm'], [PA, 'pa'], [PP, 'pp'], [PB, 'pb'], [PN, 'pn']]) {
  await db.query(`insert into auth.users (id, email) values ($1, $2)`, [id, `${n}@prof.example.com`]);
  await db.query(`update public.profiles set username = $2, display_name = $2, bio = 'bio ' || $2 where id = $1`, [id, `p_${n}`]);
}
await db.query(`update public.user_privacy_settings set account_private = true where user_id = $1`, [PP]);
await as(PM, () => db.query(`select public.follow_user($1)`, [PA]));
await as(PB, () => db.query(`select public.block_user($1)`, [PM]));
const ppost = (id, author, mins, likes = 0) => db.query(
  `insert into public.posts (id, author_id, kind, caption, like_count, created_at) values ($1, $2, 'photo', '', $3, now() - ($4 || ' minutes')::interval)`,
  [id, author, likes, String(mins)]);
const PX = (n) => `00000000-0000-4000-8000-00000f0161${String(n).padStart(2, '0')}`;
await ppost(PX(1), PA, 30, 3);
await ppost(PX(2), PA, 20, 4);
await ppost(PX(3), PA, 10, 0);
await ppost(PX(4), PP, 5, 9);
await db.query(`insert into public.post_media (post_id, position, media_type, storage_path, width, height, size_bytes) values
  ('${PX(3)}', 1, 'image', 'two.jpg', 10, 20, 5), ('${PX(3)}', 0, 'image', 'one.jpg', 10, 20, 5)`);
const overview = async (user, target) => rpc(user, `select * from public.profile_overview($1)`, [target]);
const grid = async (user, target, ...args) => rpc(user, `select * from public.profile_posts(${[target, ...args].map((_, i) => `$${i + 1}`).join(', ')})`, [target, ...args]);
{
  const [o] = await overview(PM, PA);
  report(o.username === 'p_pa' && o.bio === 'bio p_pa', 'overview carries the card');
  report(o.follower_count === 1 && o.following_count === 0, 'overview carries follower and following counts');
  report(o.post_count === 3 && Number(o.total_likes) === 7, 'a public account shows its post count and total likes');
  report(o.is_private === false && o.can_view_content === true, 'a public account is viewable');
  const [self] = await overview(PM, PM);
  report(self.post_count === 0 && Number(self.total_likes) === 0 && self.can_view_content === true, 'my own profile has zero posts, not null');
}
{
  const [o] = await overview(PM, PP);
  report(o.is_private === true && o.can_view_content === false, 'a private account is flagged and closed to non-followers');
  report(o.post_count === null && o.total_likes === null, 'a private account hides its counts from non-followers');
  report(o.username === 'p_pp', 'a private account still shows its card');
  report((await grid(PM, PP)).length === 0, 'a private account shows no posts to non-followers');
}
report((await overview(PM, PB)).length === 0, 'someone who blocked me has no profile for me');
report((await overview(PB, PM)).length === 0, 'someone I blocked has no profile for me');
report((await overview(PM, '00000000-0000-4000-8000-00000f016099')).length === 0, 'a missing account has no profile');
report((await overview(PM, PN)).length === 1, 'an account is found even with no posts');
await as(PM, () => db.query(`select public.follow_user($1)`, [PP]));
await as(PP, () => db.query(`select public.respond_follow_request($1, true)`, [PM]));
{
  const [o] = await overview(PM, PP);
  report(o.can_view_content === true && o.post_count === 1, "an accepted follower sees a private account's count");
  report((await grid(PM, PP)).length === 1, 'an accepted follower sees its posts');
}
{
  const rows = await grid(PM, PA);
  report(rows.map((r) => r.id).join() === [PX(3), PX(2), PX(1)].join(), 'grid is newest first');
  const withMedia = rows.find((r) => r.id === PX(3));
  report(withMedia.media_count === 2 && withMedia.media_path === 'one.jpg' && withMedia.media_type === 'image', 'grid tile uses the first media file and counts them');
  const bare = rows.find((r) => r.id === PX(1));
  report(bare.media_path === null && bare.media_count === 0, 'a post without media still has a tile row');
  const first = await grid(PM, PA, 2);
  const second = await grid(PM, PA, 2, first[1].created_at, first[1].id);
  report(first.length === 2 && second.length === 1 && second[0].id === PX(1), 'grid pages by keyset without gaps');
  report((await grid(PM, PA, 1000)).length === 3, 'a huge page size is capped, not an error');
}
await expectError('anon cannot read a profile', null, `select * from public.profile_overview($1)`, [PA], '42501');
await expectError('anon cannot read a grid', null, `select * from public.profile_posts($1)`, [PA], '42501');

// ── Reels feed and views ──────────────────────────────────────────────
console.log('\nreels');
const ru = (n) => `00000000-0000-4000-8000-00000f0170${String(n).padStart(2, '0')}`;
const RM = ru(1), RA = ru(2), RP = ru(3), RF = ru(4), RB = ru(5);
for (const [id, n] of [[RM, 'rm'], [RA, 'ra'], [RP, 'rp'], [RF, 'rf'], [RB, 'rb']]) {
  await db.query(`insert into auth.users (id, email) values ($1, $2)`, [id, `${n}@reels.example.com`]);
  await db.query(`update public.profiles set username = $2 where id = $1`, [id, `r_${n}`]);
}
for (const id of [RP, RF]) await db.query(`update public.user_privacy_settings set account_private = true where user_id = $1`, [id]);
await as(RM, () => db.query(`select public.follow_user($1)`, [RF]));
await as(RF, () => db.query(`select public.respond_follow_request($1, true)`, [RM]));
await as(RB, () => db.query(`select public.block_user($1)`, [RM]));
const RX = (n) => `00000000-0000-4000-8000-00000f0171${String(n).padStart(2, '0')}`;
const reel = async (id, author, mins, kind = 'reel', withVideo = true) => {
  await db.query(`insert into public.posts (id, author_id, kind, caption, created_at) values ($1, $2, $3, 'c', now() - ($4 || ' minutes')::interval)`,
    [id, author, kind, String(mins)]);
  if (withVideo) {
    await db.query(`insert into public.post_media (post_id, position, media_type, storage_path, thumbnail_path, width, height, duration_ms, size_bytes)
      values ($1, 0, 'video', $2, $3, 1080, 1920, 15000, 5)`, [id, `${id}.mp4`, `${id}.jpg`]);
  }
};
await reel(RX(1), RA, 50);             // public account
await reel(RX(2), RP, 40);             // private, not followed
await reel(RX(3), RF, 30);             // private, followed
await reel(RX(4), RB, 20);             // blocked me
await reel(RX(5), RM, 10);             // mine
await reel(RX(6), RA, 5, 'video');     // a plain video post, not a reel
await reel(RX(7), RA, 4, 'reel', false); // a reel row without its video file
const reels = async (user, ...args) => rpc(user, `select * from public.reels_feed(${args.map((_, i) => `$${i + 1}`).join(', ')})`, args);
{
  const ids = (await reels(RM)).map((r) => r.id);
  report(ids.includes(RX(1)), "a public account's reel is in the reels feed without following");
  report(ids.includes(RX(3)), 'a followed private account\'s reel is in');
  report(ids.includes(RX(5)), 'my own reels are in');
  report(!ids.includes(RX(2)), "a private account I don't follow is left out");
  report(!ids.includes(RX(4)), 'an account that blocked me is left out');
  report(!ids.includes(RX(6)), 'plain video posts are not reels');
  report(!ids.includes(RX(7)), 'a reel without a video file is skipped');
  report(ids.join() === [RX(5), RX(3), RX(1)].join(), 'reels come newest first');
}
{
  const r = (await reels(RM)).find((x) => x.id === RX(1));
  report(r.video_path === `${RX(1)}.mp4` && r.thumbnail_path === `${RX(1)}.jpg` && r.duration_ms === 15000 && r.height === 1920, 'rows carry the video file and its shape');
  report(r.following_author === false && r.username === 'r_ra', 'rows carry the author and my follow state');
  report((await reels(RM)).find((x) => x.id === RX(3)).following_author === true, 'a followed author is marked');
  const first = await reels(RM, 2);
  const second = await reels(RM, 2, first[1].created_at, first[1].id);
  report(first.length === 2 && second.length === 1 && second[0].id === RX(1), 'reels page by keyset');
}
// views
{
  const v1 = await rpc(RM, `select public.record_view($1) as n`, [RX(1)]);
  const v2 = await rpc(RM, `select public.record_view($1) as n`, [RX(1)]);
  report(v1[0].n === 1 && v2[0].n === 1, 'a viewer is counted once per reel');
  const v3 = await rpc(RF, `select public.record_view($1) as n`, [RX(1)]);
  report(v3[0].n === 2, 'another viewer adds to the count');
  const own = await rpc(RM, `select public.record_view($1) as n`, [RX(5)]);
  report(own[0].n === 0, "an author's own views are not counted");
  report((await reels(RM)).find((x) => x.id === RX(1)).view_count === 2, 'the feed shows the view count');
}
await expectError('a hidden reel cannot be viewed', RM, `select public.record_view($1)`, [RX(2)], 'RC003');
await expectError("a blocked account's reel cannot be viewed", RM, `select public.record_view($1)`, [RX(4)], 'RC003');
await expectError('views are not readable directly', RM, `select * from public.post_views`, [], '42501');
await expectError('anon cannot read reels', null, `select * from public.reels_feed()`, [], '42501');
console.log(`\n${passes} passed, ${failures} failed`);
await db.close();
process.exit(failures === 0 ? 0 : 1);
