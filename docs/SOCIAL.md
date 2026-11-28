# Origin social: friends, chat, parties, players online

Will, 2026-10-12: "make an active players on the right side [of the launcher] ... updates every 5 minutes
showing the active players playing Origin, and come up with a friends aspect: you can add people, chat with
them and join their server, also add them to a party so in any server you can have a party aspect even if the
server doesn't have parties."

His choices:
- Friends live in BOTH the launcher and the game.
- Add friends by Minecraft username → friend request → accept. Both must use Origin. "Appear offline" option.
- Party: all of A party chat, B party names highlighted + marker through walls, C party HUD (health, distance,
  direction), D party on minimap + locator bar, E "join party" (one click puts the party on the leader's
  server), F share a ping/waypoint with the party.
- Cloudflare FREE plan → no WebSockets/Durable Objects: clients poll one endpoint (`/v1/sync`) every few
  seconds while something live is happening, slowly otherwise (budget below).
- "Players online" counts anyone with the launcher OR the game open, on Origin.

This file is the CONTRACT between the three parts. Change it only together with every side.

## Where it runs
The existing Worker `services/cosmetics` (live: https://origin-cosmetics.will-f11.workers.dev, D1 database
`origin-cosmetics`, deployed from `main` by .github/workflows/cosmetics-service.yml, which applies migrations
first). Social tables arrive in a new migration. Same base URL for every client; the mod already resolves it
(`-Dorigin.cosmetics.api=<url>` overrides it in dev); the launcher gets one constant next to its other URLs.

## Identity v2 (2026-10-12): Mojang-signed proofs, verified offline — no Mojang call from the service
v1 (Mojang hasJoined from the Worker) never worked live: Mojang answers every request from Cloudflare Workers
with 403 (proven by /v1/diag/mojang after deploy). The api.mojang.com name lookup is blocked the same way.
So the client brings two things Mojang already signs for every player, and the Worker checks Mojang's
signatures itself with Mojang's published keys. Still no Microsoft/Mojang token ever reaches Origin.

The client (launcher and game, every version) fetches, with the player's own Minecraft access token:
1. its PLAYER CERTIFICATE — `POST https://api.minecraftservices.com/player/certificates` (Bearer <MC access
   token>, empty body) → `{ keyPair: { privateKey, publicKey }, publicKeySignatureV2, expiresAt, ... }`.
   privateKey is PKCS#8 and publicKey is X.509 SubjectPublicKeyInfo, both base64 inside "-----BEGIN RSA ...
   KEY-----" PEM headers (Minecraft's own Crypt strips the headers the same way). The private key never
   leaves the client. Cache it until `refreshedAfter`/`expiresAt`.
2. its SIGNED PROFILE — `GET https://sessionserver.mojang.com/session/minecraft/profile/<uuid>?unsigned=false`
   → `properties[name=="textures"] { value, signature }` (value = base64 JSON with profileId, profileName,
   timestamp).
Then it signs `origin-auth|<uuid undashed>|<client>|<now ms>` (UTF-8) with the certificate's private key,
RSASSA-PKCS1-v1_5 + SHA-256, and sends:

    POST /v1/auth   { client: "game"|"launcher", uuid, name, at: <ms used in the signed string>,
                      sig: <base64>, publicKey: <base64 SPKI DER>, keyExpiresAt: <ms from certificate>,
                      keySignature: <base64 publicKeySignatureV2>,
                      textures: { value, signature } }
    200 { token, uuid, name, expiresAt }      // token valid 24 h, as before
    401 { error }                             // a check failed (player-facing sentence, no internals)
    400 { error }                             // malformed body: "Please update Origin and try again."
    503 { error }                             // the service holds no Mojang keys yet: try again later

The service verifies, all offline:
- the certificate: Mojang's `publicKeySignatureV2` (RSASSA-PKCS1-v1_5 + SHA-1) over the bytes
  uuid-most-significant-64 ‖ uuid-least-significant-64 ‖ keyExpiresAt (int64 big-endian) ‖ publicKey DER,
  against any of Mojang's `playerCertificateKeys`; keyExpiresAt in the future;
- possession: `sig` over the signed string with that publicKey; `at` within ±5 min of now; each sig used once
  (reuse the `joins` table keyed by the sig's hash);
- the name: Mojang's `textures.signature` (RSASSA-PKCS1-v1_5 + SHA-1) over the raw `textures.value` string,
  against any of Mojang's `profilePropertyKeys`; decoded profileId == uuid; profileName == name (exact);
  timestamp no older than 24 h.
Mojang's public keys come from https://api.minecraftservices.com/publickeys, fetched by GitHub Actions (not
the Worker — blocked) on every deploy and by a weekly scheduled workflow, and stored where the Worker reads them
(D1 `meta`). Accounts that can't get a certificate (multiplayer disabled on the Microsoft account) get "Your
Microsoft account doesn't allow online play, so friends can't be used."

Every social call sends `Authorization: Bearer <token>`; a 401 → re-run /v1/auth once, then retry. Tokens
stored hashed. Offline accounts (and OfflineTestMode) get no social features — the UI says so.
Friend requests by name look the name up in Origin's own `names` table (only verified Origin players, kept
current by every /v1/auth) — never api.mojang.com. `/v1/equip` (cosmetics) takes the same Bearer token instead
of its old serverId proof (the old body is refused with an "update Origin" sentence).

## Players online (no auth)
    GET /v1/stats/online     200 { online: <int>, at: <ms> }
Distinct accounts with a sync from the launcher or the game in the last 5 minutes (invisible ones counted:
it's an anonymous number). Cached ~60 s server side. The launcher calls it on start and every 5 minutes.

## The one polling call
    POST /v1/sync
    { since: <cursor or 0>,
      friendsEtag: "<last friendsEtag>" | absent,         // optional (2026-10-12): skip an unchanged friends list
      wait: <ms> | absent,                               // optional (2026-10-18): hold this sync until chat arrives,
                                                         // at most 20 000 ms ("Held sync" below)
      presence: { client: "game"|"launcher",
                  activity: "menu" | "singleplayer" | "server",
                  server: "host[:port]" | null,          // only when activity == "server"
                  version: "1.21.1" },                   // Minecraft version being played / selected
      partyState: null | { server, dim: "minecraft:overworld", x, y, z, health, maxHealth },  // game only, only in a party,
                                                         // only while the last answer said wantState: true
      stateServer: "host[:port]" | absent,               // optional: where partyState WOULD be shared while held back
      readsSince: <readsAt> | 0 | absent }               // optional (2026-11-05): read markers changed after this ("Read markers")
    200 {
      cursor,                                            // pass back as `since`
      me: { uuid, name, appearOffline },
      friendsEtag: "<string>",                           // always; send back as `friendsEtag`
      friends: [ { uuid, name, online, client, activity, server, version, lastSeen } ],   // full list, online first
      requests: { incoming: [ { uuid, name, at } ], outgoing: [ { uuid, name, at } ] },
      blocked: [ { uuid, name } ],
                                   // friends, requests and blocked are OMITTED when the sent friendsEtag is current:
                                   // keep the copy you have. Clients that never send friendsEtag always get them.
      wantState: true | false,     // true only when you're in a party and another online member is on your server
      messages: [ { id, from, to, text, at } ],          // DMs to/from me newer than `since`
      party: null | { id, leader, members: [ { uuid, name, online, state, stateAt } ] },   // state as partyState
      partyMessages: [ { id, from, name, text, at } ],   // newer than `since`
      pings: [ { id, from, name, server, dim, x, y, z, label, at, expiresAt } ],          // still active
      partyInvites: [ { partyId, from, name, at } ],
      warp: null | { server, version, at, from },        // leader asked the party to join them (last 2 min)
      held: <ms>,                                        // only when `wait` was sent: how long the service held it
      reads: { "<friend uuid>" | "party": <chat id> },   // only when `readsSince` was sent: markers changed since then
      readsAt: <int>,                                    // ...and the value to send as the next `readsSince`
      slow: 1..8                                         // poll this many times slower ("Store reserve"); 1 = normal
    }
- Presence is per (account, client): launcher and game both open = one online account. Online = synced in
  the last 150 s. A friend who set appearOffline shows `online:false`, no activity, to friends (the game sends
  no party state or server while appearOffline is on: see Privacy under the fair-play guard).
- `server` is only shown to friends (never to strangers), and `activity/server` are null while appearOffline.
- Party member `state` is returned only to members of that party, and only for members whose `partyState.server`
  equals the caller's own current server (positions are meaningless across servers).
- `wantState` (free-plan saving): the game sends `partyState` only while the previous sync answered
  `wantState: true`; while it is false it sends `stateServer` instead (the same normalised key it would put in
  `partyState.server`, e.g. the LAN world's address) so the service can tell it when someone joined. Every party
  member must use the identical key for the same world. A `partyState` sent anyway is still accepted.
- `friendsEtag` (free-plan saving): opaque string; it changes whenever anything in `friends`, `requests` or
  `blocked` changes, and at least every 10 minutes. With it, a friend going offline shows after 150–210 s (the
  service notices on its once-a-minute sweep) instead of exactly 150 s.

## Held sync (2026-10-18): party chat in a few seconds on the free plan
Will, 2026-10-18: "make it so the /originpc messages load faster there pretty slow right now". Party chat was only
picked up by the receiver's next poll, every 20 s in a party, so a line took 0-20 s (measured: mean 9.8-12.4 s,
worst 17.8-19.9 s). Polling faster costs requests the free plan doesn't have, so a sync can be HELD instead:
- The client sends `wait: <ms>` (the game sends 20 000; capped at 20 000). The service first writes the presence /
  partyState the request carries, stamped with the request's own time, so friends never see a stale server. Then,
  while no chat is new for the caller, it keeps the request open and re-checks every 3 s with one indexed query
  (`newsQuery`: a DM to you, or a line in your party, including your own from another client). The moment one
  lands it answers with an ordinary, fresh sync (reads only; nothing is written again); a quiet hold answers after
  the full wait. Waiting costs no Worker CPU time; 20 s / 3 s = at most 8 checks, under the free plan's 50 D1
  queries per request.
- Only chat ends a hold. Friends-list changes, party changes, invites, warps and pings come with the hold's answer
  (≤ 20 s later), exactly as with 20 s polling.
- Answered at once (`held: 0`): only chat newer than `since` already waiting. `since: 0` is held too (a cursor that
  is still 0 because no chat is stored yet must not turn holds off).
- A stale or missing `friendsEtag` is held like any other sync (2026-10-18, second pass). The answer's `friendsEtag`
  and whether it carries `friends` / `requests` / `blocked` come from `friends_rev` read INSIDE the answer's one D1
  batch, never from the session lookup made before the wait: the batch reads the rev, and the four list queries carry
  the same test in SQL (`COALESCE(friends_rev, 0) IS NOT <the rev the sent etag is current for>`; a batch can't
  branch), so the lists are present exactly when that in-batch etag differs from the one sent, and a change made
  during the hold arrives with that same answer. The test is the index seek key itself (`WHERE f.a = (SELECT ?1
  WHERE <test>)`: my uuid, or NULL, which seeks nothing), not an `AND` term: SQLite checks an `AND` term per row, so
  a current etag would still step through every friend / request / block entry on each hold. The etag string is
  built in one place (`friendsEtagOf`, social-shared.js).
- Friends churn: every visible friend change (a friend changing server, coming online) bumps your friends list. It
  no longer ends or shortens a hold: the change rides along with the hold's answer (≤ 20 s), whose etag is current,
  so churn costs no extra requests (measured below). Until this pass a stale etag was answered at once and the game
  held again 2 s later, one extra request per change per party member.
- One hold per account per Worker machine (`activeHolds`, in memory): a newer hold ends the older one at once with a
  bare `{ held, stopped: true }` (no D1 reads; its client already dropped that request), so one client can't stack
  open requests. Only clients that send `wait` can get it; the game ignores it (nothing to apply, 20 s cadence).
  Known limits (not fixed): "newer" is by arrival order on that machine, and holds are keyed by account only, so two
  game windows on ONE account end each other's holds (each falls back to ~20 s polling for that cycle); two Worker
  machines can each hold one request for the same account.
- `held` is in the answer only when `wait` was sent; that is how a client knows the service holds. An older
  service ignores `wait` and answers at once without `held`, and the client simply keeps its old cadence.
- The game holds ONLY in a party, when it would otherwise poll every 20 s (or 60 s unfocused): never while the
  Friends window is open, `wantState` is true (positions need the 4 s cadence) or a DM/invite just arrived; those
  poll every 4 s as before. After a quiet hold it holds again straight away (the period stays ~20 s). After an early
  answer that brought chat or a different party it holds again no sooner than 2 s after the previous one started,
  so a busy chat can't become a request storm; any other answer (a refreshed friends list, nothing at all) keeps
  the 20 s cadence. The held request waits off the social worker (the sendAsync future, cancelled to abort it;
  on Java 8 a hold thread whose connection is closed, on that pool, to abort it, and a hold dropped before it sent
  is never sent), so actions never queue behind it. Any action,
  the Friends window opening, or the player changing server / world / version drops it for a fresh sync; a dropped
  hold's late answer is ignored (generation counter).
- Delay a party line now takes to show: designed worst ~4-5 s (3 s check + the ≤1 s re-arm gap + round trips),
  typical ~1-2 s. Measured on a local harness (the real Worker code over local HTTP, SQLite D1 shim, a receiver that
  follows the game's rules; MEMORY.md 2026-10-18), 15 lines each: before (20 s polls) mean 12.4 s, median 13.8 s,
  max 19.8 s; now mean 1.26 s, median 1.22 s, max 2.57 s. Real Cloudflare round trips add on top. The launcher does
  not send `wait` (unchanged: 4 s while the drawer is open or for 2 minutes after a DM/invite/party line, else
  20/30 s).
- Friends churn, measured on the same harness (2026-10-18, a friend of the receiver changing server every 30 s):
  with no chat for 5 minutes, before this pass 4.36 requests a minute, now 2.73 (one per 20 s hold). With 15 party
  lines (two runs each): before 6.10 / 6.38 a minute (in the second run 7 holds were ended early by the etag alone),
  now 4.25 / 4.59 (none), level with the same chat and no churn (4.60 / 4.74 before, 5.13 / 4.63 now; the spread is
  the random line timing). Line delay within the run-to-run spread: before mean 1.39 / 1.38 s, max 2.59 / 2.35 s;
  now mean 1.72 / 1.51 s, max 2.86 / 2.45 s.

## Actions (all POST, all Bearer, JSON body, 200 → { ok: true, ... } unless noted)
    /v1/settings              { appearOffline: bool }
    /v1/friends/request       { name }        // Origin's own names table, any case; 404 "not on Origin" if nobody of that name signed in;
                                              // an opposite pending request auto-accepts; blocked → same 404
    /v1/friends/respond       { uuid, accept }
    /v1/friends/remove        { uuid }
    /v1/friends/block         { uuid }        // also removes friendship/requests/party invites, and splits a shared
                                              // party: they're removed if you lead it, else you leave; /v1/friends/unblock { uuid }
    /v1/messages/send         { to, text }    // friends only, 1..256 chars, max 1 per second per sender; marks the chat read
    /v1/messages/read         { with, upTo }  // with = friend uuid | "party": read up to chat id upTo ("Read markers")
    /v1/messages/history      { with, before? }  → { messages, more }: up to 50 DMs of that chat older than `before`
    /v1/party/create          {}              → { party }        // you lead; max 8 members
    /v1/party/invite          { uuid }        // friends only, leader or member
    /v1/party/accept          { partyId }     // leaves your old party first
    /v1/party/decline         { partyId }
    /v1/party/leave           {}              // leader leaving promotes the longest member; last one out deletes it
    /v1/party/kick            { uuid }        // leader only
    /v1/party/promote         { uuid }        // leader only
    /v1/party/chat            { text }        // 1..256 chars, 1/s
    /v1/party/ping            { server, dim, x, y, z, label }   // label optional ≤ 32; lives 60 s
    /v1/party/warp            { server, version }               // leader only; members get `warp` for 2 min
Errors: `{ error: "<player-facing sentence>" }` with 400/401/403/404/429. Clients show the sentence as is.

Retention: DMs and party chat kept 30 days (so are read markers), pings 60 s, joins/sessions pruned by the existing cron.

## Read markers and history (2026-11-05, KS-1/2/4)
Before this, neither client remembered what it had read, so a DM sent while you were offline never showed as new,
and a chat read in the game stayed unread in the launcher. Now the service keeps, per account and conversation (a
friend's uuid, or `"party"`), the newest chat id read there (`chat_read`, migrations/0008_reads.sql):
- A client marks a chat read with `/v1/messages/read { with, upTo }` while it shows that chat (on opening it, and
  when a line arrives in it). Sending a DM or a party line marks that chat read too (you answered it). Markers only
  move forward; a repeated or older one writes nothing; `upTo` is capped at the newest chat id. Up to 5 at once,
  then one a second per account (429; `allowBurst`, so two chats opened together, or the launcher and the game marking
  the same chat, all count: N92-4), and only for a conversation that exists or the party you are in (else 404).
- `/v1/sync` with `readsSince` returns `reads` (the markers changed since then) and `readsAt` (send it back as the
  next `readsSince`; 0 on start = all of them). `readsAt` rises strictly per account, so nothing is skipped or
  repeated. Usually 0 rows: one index seek per sync. Clients that don't send `readsSince` get no `reads`.
- Unread = lines from the other player newer than the marker. On the first sync after start that includes history,
  so what arrived while you were away is unread: one summary toast ("Alex · 3 new messages", or "4 new messages from
  Alex, Sam and 1 more"; it opens the newest sender's chat). A service without markers (no `readsAt` in the answer)
  keeps the old rule: first-sync history is never unread.
- The game shows party chat in vanilla chat, so it keeps no party unread; the launcher's party unread follows the
  `"party"` marker (sending a party line from the game clears it).
- Migration 0008 marks every DM received before it as read, once (INSERT OR IGNORE), so updating doesn't flag 30 days
  of old messages as new.

History: the first sync brings the newest 50 DMs of EACH friend's conversation (at most 2,000 in all, the most recently
active conversations first), so a quiet friend's chat is never pushed out by a busy one. It reads them per friend
through the `chat_pair` index (two seeks of at most 50 entries each), never the account's whole 30 days. It used to be the newest 100 DMs
across all conversations. `/v1/messages/history { with, before? }` returns up to 50 older lines of one conversation
(oldest first) and `more`; both clients call it once per session when a chat opens with no lines at all.

## Rate limits (2026-11-03)
Signed-in calls: one DM / party line / ping / invite / friend request a second per account (`allow()`).
The routes anyone can call without signing in are limited per caller network (IPv4 address, or IPv6 /64) by Cloudflare's own rate limiter
(wrangler.toml `[[ratelimits]]`, services/cosmetics/src/index.js `LIMITED`), answering 429 "Too many tries
from your network. Wait a minute and try again." with `Retry-After: 60`:
- 10 a minute: `/v1/store/checkout`, `/v1/plus/checkout`, `/v1/store/redeem`, `/v1/admin/codes`;
- 120 a minute: `GET /v1/players/<uuid>`, `POST /v1/players/equipped` (a game asks in batches of ≤100, cached 5 min;
  a refused batch is retried after 60 s with the old looks kept);
- 20 a minute: `/v1/auth` (a client signs in about once a day);
- 120 a minute: `GET` and `POST /v1/downloads` (an open website tab asks twice a minute), `GET /v1/diag/keys`.
`POST /v1/equip` is limited per account instead, 60 a minute, with "That was a lot of changes. Wait a minute and try
again."; saving a look that is already saved writes nothing. (The mods for versions
before 1.20 show their own "Couldn't save. Try again." instead of that sentence.)
Never limited: the Stripe webhook (a test keeps it out of `LIMITED`), `/v1/stats/online` (cached), `/v1/store/catalog`. The limiter counts per
Cloudflare location and lets a call through if it fails, so it stops floods, not single extra calls. A limited
call still counts as a Worker request; what it saves is D1 reads and Stripe's API limit.

Public `origin` flag (`POST /v1/players/equipped`, the Origin name badge): a player with appearOffline on is never
reported as in game, so nobody can poll it to see when an invisible player plays. Blocks can't apply there (the
caller is anonymous); appearOffline is the way to hide from everyone.

## Store reserve (2026-11-05, KS-6)
The free plan's 100,000 requests a day are for the whole Cloudflare ACCOUNT: every Worker on it shares them, so moving
the store and the Stripe webhook to a Worker of their own would not protect them. Once the quota is used up Cloudflare
refuses every request until UTC midnight: checkout, code redeem, Stripe's webhook (Stripe retries for 3 days, so
purchases arrive late, not never), cosmetics and Friends. So Friends polling, the one thing that grows with players,
keeps inside its own share:
- `L.SOCIAL_DAY_BUDGET` = 80,000 a day for social; the other 20,000 stay for the store, the webhook and cosmetics
  lookups (all tiny next to polling).
- Every 5th minute the cron (`socialBudget`, social.js) counts the players online (the same 5-minute count as
  players-online), adds their requests since the last run to today's estimate (3 a minute each at the normal cadence,
  an overestimate: ~2.2 measured; divided by the `slow` they were told to use), and works out `slow`: how many times
  slower clients must poll so the rest of today's share lasts until UTC midnight (1 when it does; at most 8). One
  presence count and one `meta` write (`social_budget`) per run, 288 a day.
- Every `/v1/sync` answer carries `slow` (re-read from `meta` at most once a minute per Worker machine). The launcher
  multiplies every cadence by it (SyncSchedule), the game too (interval, held-sync re-arm). Older clients ignore it.
- The Stripe webhook is never rate-limited, and nothing here can refuse it; only social clients slow down.
The real fix for growth is still Workers Paid ($5): no daily cap at all.

## Request budget (Cloudflare free plan, per day: 100,000 Worker requests, D1 5,000,000 rows read, 100,000 rows written)
Clients poll `/v1/sync` adaptively:
- every 4 s while: a chat/friends window is open, the last sync said `wantState: true`, or a DM/invite arrived
  < 2 min ago;
- every 20 s while in a party otherwise — in the game as a HELD sync (above): the same ~20 s period, but party chat
  and DMs end the hold and show within a few seconds;
- every 30 s otherwise (game and launcher alike); every 60 s once the game window has been unfocused > 5 min.
(Will chose the free plan to stay free; the 2026-10-12 cadence revision above cuts party polling 4-5x.)
Writes: presence is written at most once per 60 s per (account, client) even if synced faster (a change of
server/activity/version still writes after 5 s); "online" = seen in the last 150 s. A moving party position at
most every 5 s (only in LAN worlds, see Fair-play guard).

Measured cost per call (D1's own rows_read / rows_written on a local D1, re-measured 2026-10-12 with the 60 s /
150 s rules; D1 counts each index entry touched, so a write is usually 2+ rows):

| call | rows read | rows written |
|---|---|---|
| sync, friendsEtag current, not in a party | 12 | 0 |
| ...plus the 60 s presence heartbeat | +0 | +2 |
| sync with the full list (no/old etag), 20 friends | ~80 | 0 |
| a visible presence change (online, server switch): every friend's etag bumped | ~5 per friend | 1 per friend |
| sync in a party of 4 | ~46 | 0 |
| ...plus a moved position | +1 | +1 |
| DM / party chat line | 8 / 12 | 9 |
| /v1/stats/online (recount once a minute, else cached) | ~19 + online players / 1 | 2 / 0 |
| cron each minute (offline sweep) | ~4 + 5 per friend of anyone who went offline | same per friend |

**N idle players, ~20 friends each, one client open all day (30 s polls + the launcher's 5-minute count):**
- requests: 2,880 syncs + 288 counts ≈ 3,170 per player → **~31 players** fill the free plan (the tightest limit);
- rows read: 2,880 × 12 + full-list refreshes (every 10 min: 144 × 80; friends' changes: ~80 × 80) ≈ 53,000
  per player → ~94 players (it was ~230,000 per player, ~21 players, before friendsEtag);
- rows written: a heartbeat every 60 s, 1,440 × 2 + own visible changes ≈ 3,000 per player → ~33 players
  (it was ~5,800, ~17 players, with the 30 s heartbeat).
- Unfocused game (60 s polls): ~1,440 + 288 requests, the same ~3,000 rows written.

**A party of 4 on an ordinary multiplayer server all day, no chat window open (wantState false):**
Before 2026-10-18 (20 s polls; a party line took 0-20 s to show):
- requests: 4 × 4,320 = **~17,300** (17% of the free plan);
- rows read: 4 × 4,320 × ~46 ≈ **~800,000** (16%);
- rows written: positions 0 (Will's rule: positions never leave the game on multiplayer servers), heartbeats
  4 × 2,880 ≈ **~11,500** (12%).
Now (held syncs, a party line shows in a few seconds):
- requests: a quiet hold lasts 20 s, so still ≤ 4,320 per member (**~17,300**, 17%), plus at most one extra per
  party line per other member (a line ends their hold early and their 20 s period restarts): 500 lines a day in the
  party ≈ +1,500 (**~18,800**, 19%). Friend-list changes add nothing (they don't end holds, and since the second
  pass a stale etag doesn't either). Measured on the local
  harness: a quiet party 2.9 requests a minute holding vs 3.2 polling; 4.9 a minute during a dense test chat
  (15 lines in under 4 minutes).
- rows read: each held sync is the presence write's 2 reads, up to 8 checks of ~3 index entries (chat_to,
  party_members PK, chat_party; EXPLAIN QUERY PLAN: all index searches), and the answer's reads (~44, plus one
  `names` PK seek each for the in-batch `friends_rev` and the four guarded list queries) ≈ **~75 per 20 s** (was
  ~46). With a current etag the guarded list queries visit no friend / request / block entry at all (200 of each:
  a visit-counting probe on SQLite 3.53 saw 0, and SQLite 3.49's VM instruction count stayed flat from 0 to 200
  rows; the earlier `AND`-term form visited all 200 and returned none); with a stale one they read the lists as an
  ordinary sync does → 4,320 × ~75 ≈ 320,000 per member a day, **~1.3 M** for the party (26%, was 16%). So all-day
  party players are capped by rows read at ~15 (5 M / 320,000; ~25 before) and by requests at ~23. Idle players
  outside a party never hold and cost the same as before. The check's rows are an estimate from the query plan,
  not a D1 measurement: after deploy read real `rows_read` in Cloudflare's D1 analytics (D1 → origin-cosmetics →
  Metrics) and, if it is higher, raise `L.HOLD_CHECK_MS` (the one knob) or move to Workers Paid.
- rows written: unchanged, **~11,500** (12%): a hold writes its presence once, at the start, under the same
  60 s / 5 s rules.

**A party of 4 in one LAN world, moving all day (wantState true, so 4 s polls):**
- requests: 4 × 21,600 = **86,400** — almost the whole free plan on its own;
- rows read: 4 × 21,600 × ~46 ≈ **4.0 M** (80%);
- rows written: positions 4 × 17,280 (every 5 s) ≈ 69,000 + heartbeats ≈ 11,500 → **~80,500** (81%).
  This is the extreme case; a few LAN hours a day cost a few hours' share of it.

For scale: ~25 players idle all day plus one 4-player server party all day ≈ 96,000 requests, ~2.1 M rows read
(~2.6 M with held syncs), ~87,000 rows written. Players who play a few hours a day cost that fraction, so the daily-active count the free
plan carries is several times the all-day figures.

So the free plan carries a few dozen all-day players (more who play a few hours), not a big community: the $5 Workers Paid plan (10 M requests and
50 M rows written per month, 25 B rows read) removes every ceiling above with no code change.

## Clients
### Launcher (src/OriginLauncher.App)
- Home: the status pill ("Ready", "Sign in to play", ...) moves to the LEFT; a matching pill on the RIGHT shows
  "<n> playing Origin" (green dot), refreshed every 5 minutes (/v1/stats/online; hidden if it fails).
- Friends: a floating corner control opens a Friends drawer in the launcher's look: online/offline lists with
  status lines ("Playing on hypixel.net · 1.21.1", "In the launcher", "Offline"), requests (accept/decline),
  "Add friend" by username, a chat pane per friend, Invite to party, Remove, Block; Party section (members,
  leave, kick/promote, party chat); "Appear offline" toggle. Toast for new messages / requests / invites.
- Join: on a friend playing a server → Launch that friend's Minecraft version (if Origin supports it) straight
  into their server (quick-play multiplayer argument where the version supports it, else --server/--port).
  `warp` from the party leader → a prompt "Join <leader> on <server>" with a Join button.
- Presence: client "launcher", activity "menu" (the game's own sync takes over while it runs).

### Game (Origin mod, every shipped version)
- A Friends window (gui/OriginWindow) opened from a FRIENDS tab in the mod menu header and a button in the
  Right Shift centre group; same content as the launcher drawer (list, requests, add, chat, party, appear offline).
- Toasts (Origin style) for DMs, friend requests, party invites, warps; click opens the Friends window.
- 2026-10-18 redesign (Friends redesign live on every shipped module (2026-10-18)): one search-or-add box (typing filters; no match and a valid
  name -> an "Add <name>" row, Enter sends), one list ordered REQUESTS (friend requests + party invites, labelled
  ACCEPT / JOIN / DECLINE), PARTY (one row), ONLINE, OFFLINE, SENT, BLOCKED. Rows carry their job: JOIN (friend on a server) always
  visible, INVITE on hover. The friend pane has JOIN / INVITE TO PARTY and a "..." menu (Remove / Block, each confirms); chats
  are grouped by sender with times and day breaks; the party pane has member tiles (click = message / make leader / remove),
  WARP / INVITE FRIEND / LEAVE. Request and party-invite toasts carry ACCEPT / JOIN. Ctrl+F searches, Up/Down walk the list,
  Esc clears the search then closes. UI only: nothing here changes what is sent or how often.
- Party chat: shown in vanilla chat as "[Party] <name>: <text>" (client-side only, the server never sees it);
  sent from the Friends window or the client-only command `/originpc <text>` (Will, 2026-10-12: a name no
  server uses — `/pc` and `/p` belong to server plugins). Other members see it within a few seconds (held sync; measured mean 1.3 s, max 2.6 s).
  DMs are sent from the Friends window only.
- B: party members' nametags tinted + a marker (diamond + name + distance) visible through walls, C: a movable
  Party HUD element (name, health, distance, direction arrow), D: party members on the minimap and locator bar,
  F: a "Ping party" key (unbound by default, set in Controls) that pings the looked-at block for the party
  (marker for 60 s), E: leader's "Warp party here" button; members get a toast
  with Join (connects if same Minecraft version, or on Hypixel from any version since Hypixel takes 1.8+;
  otherwise it says to pick that version in the launcher). The Friends window's Join reads "Needs <version>" then.
- Fair-play guard (Will, 2026-10-12: "ban them overall on all multiplayer as a good baseline"): everything
  that reveals where a party member is or how they're doing — B markers/tinted nametags, C's health/distance/
  direction, D minimap/locator dots, F pings — works ONLY in a world hosted by a party member's own game
  (singleplayer opened to LAN, the host and players joined over a private LAN address: 10.x, 172.16-31.x,
  192.168.x, 127.x, or the integrated server). On every other multiplayer server none of it is sent
  (`partyState` is null) or drawn; the Party HUD shows names + online status only. One central check in the mod
  (`social/FairPlay`). Party chat, warp, friends, DMs and join still work everywhere.
- Privacy (security audit F3, 2026-11-12): while you appear offline, while the Friends & Party mod is off, and
  before the first sync has said which you chose, the game sends NO server field at all: `presence.server`
  is null and `partyState` / `stateServer` are left out (so LAN party positions pause too). Party ping and
  warp, the two actions that carry a server, refuse while you appear offline and say so. One check in the
  mod (`Social.shareWhereabouts`, `SocialClient.knownVisible`); `tools/social-privacy-check` guards it in CI.

## Service notes (what the Worker actually does; services/cosmetics/src/social.js + party.js)
Everything here is additive to the contract above; client authors rely on these details. Limits live in one
place: `L` in services/cosmetics/src/social-shared.js. Schema: migrations/0002_social.sql.

**Types.** uuids are 32 lowercase hex, no dashes (requests accept dashed/any case). Every time (`at`, `lastSeen`,
`expiresAt`, `stateAt`) is ms since epoch (JSON number). Ids (`message.id`, `ping.id`) are integers; `partyId` is a
hex string. `server` values come back normalised: lower case, no trailing dot, `:25565` dropped
(`Play.Hypixel.net:25565` → `play.hypixel.net`); compare servers in that form. Positions are rounded to 0.1 block,
health to half a heart.

**Status codes.** 200 success · 400 bad input or a rule ("You're already in a party.") · 401 no/expired/unknown token
(re-run /v1/auth once, retry) or a failed/reused proof on /v1/auth · 403 not allowed (not friends, not the
leader) · 404 not found (not on Origin / invite gone / not in your party) · 405 GET on a POST route ·
429 more than one per second · 503 only /v1/auth while the service holds no Mojang keys yet ("try again in a few
minutes"). Every error body is `{ error: "<sentence>" }`; show it as is. 500 = server bug.

**Auth.** The token is 64 hex characters; send exactly `Authorization: Bearer <token>` (social calls and /v1/equip).
The `name` returned is the Mojang-signed `profileName`. Byte-exact v2 formats: "Identity v2: exact formats" below.

**Cursor.** `cursor` is an integer; treat it as opaque and send it back as `since`. `since: 0` (first sync after start)
returns recent history: the newest 50 DMs of each conversation (at most 2,000 in all) and the newest 50 party lines
since you joined the party, oldest first.
After that each sync returns everything newer than `since`, oldest first, at most 200 DMs and 200 party lines; if a
page is cut short the cursor stops at the last line returned and the next sync continues from there. DMs and party
chat share one id sequence, so one cursor covers both; nothing is skipped or repeated, and `at` never goes
backwards in id order. A new party member never sees party chat from before they joined. `friends`, `requests`,
`party`, `pings`, `partyInvites` and `warp` are full current state on every sync, not deltas.

**Sync extras.** `blocked: [ { uuid, name } ]` (players you blocked, for an Unblock list) and `warp.name` (the leader's
name) are added. `friendsEtag` is a string like `"12.2933568"`: compare it only for equality, never parse it. When
it matches, the `friends`, `requests` and `blocked` keys are absent (not empty): keep your copy. `wantState` is
always a boolean; the caller's server for it is `partyState.server`, else `stateServer`, else `presence.server`. `presence` and `partyState` may be null/omitted (pure poll, no write). A malformed `partyState` or
presence field is ignored, never an error. The caller's own server (for party positions and pings) is
`partyState.server`, else `stateServer`, else `presence.server` when `activity == "server"`; the launcher therefore
never gets positions.
Party member `state` is also dropped once it is older than 90 s. Pings are filtered the same way as positions: only
pings on the caller's current server are returned.

**Writes.** Presence is rewritten every 60 s per (account, client), or after 5 s when activity/server/version
changed; "online" = seen in the last 150 s. A party position is rewritten after 5 s when it changed, at once when the server changed, else every 30 s.

**Actions.** Responses: `/v1/friends/request` → `{ ok, uuid, name, friends }` (`friends: true` = an opposite request
was waiting and you are now friends; repeating a pending request is a harmless 200). `/v1/friends/respond` →
`{ ok, friends }`. `/v1/messages/send` → `{ ok, message: { id, from, to, text, at } }`. `/v1/party/create|invite|accept|
kick|promote` → `{ ok, party }` (positions left out: `state` null). `/v1/party/chat` → `{ ok, message: { id, from, name,
text, at } }`. `/v1/party/ping` → `{ ok, ping }`. `/v1/settings` → `{ ok, appearOffline }`.
Rules beyond the list above:
- Text (DMs, party chat, ping labels) is cleaned before the length check: line breaks become spaces; control
  characters, `§` colour codes and invisible direction marks are removed; length counts UTF-16 units (Java/C#
  `String.length`). The text in the response is the cleaned text.
- One per second per account applies to DMs, party chat, pings, party invites and friend requests (each its own
  counter).
- Friend requests: the name is looked up in `names` case-insensitively (no Mojang call); if a renamed player's old
  name was taken by someone else, the account that signed in with it most recently wins. Anyone who never signed in
  to Origin gets `404 "<name as typed> isn't on Origin yet."`. Someone who blocked you gets the same 404; requesting someone you blocked is a
  400 ("Unblock them first"). At most 200 friends and 50 pending outgoing requests. `/v1/friends/remove` also cancels a
  pending request either way (use it for "Cancel request").
- `/v1/party/create` while in a party is a 400. `/v1/party/invite` while not in a party starts one (you lead), so
  "Invite to party" works straight from the friends list. Party invites expire after 10 minutes. Re-inviting refreshes
  the invite. The leader can't kick or promote themself (400).
- The cron (every 10 minutes) also takes anyone who has been seen by neither launcher nor game for an hour out of
  their party (leader passes on as with /v1/party/leave).

**Identity v2: exact formats (services/cosmetics/src/mojang.js; tests: test/mojang.mjs signs like Mojang).**
- Body field types: `client` "game"|"launcher"; `uuid` 32 hex, dashes and case optional (normalised to lowercase,
  no dashes); `name` 1–16 of `[A-Za-z0-9_]`, exactly Mojang's spelling; `at` and `keyExpiresAt` JSON integers (ms
  since epoch, not strings); `sig`, `publicKey`, `keySignature`, `textures.value`, `textures.signature` strings.
  Anything missing or of the wrong type (including a v1 `{ name, serverId, client }` body) → 400 "Couldn't sign in
  to Origin. Please update Origin and try again."
- Base64: every binary field accepts standard (`+/`) or URL-safe (`-_`) alphabet, with or without `=` padding, line
  breaks ignored. Send standard base64 as Mojang gives it.
- `publicKey`: X.509 SubjectPublicKeyInfo DER, as base64 or as Mojang's PEM exactly as received
  (`-----BEGIN RSA PUBLIC KEY-----` ... `-----END RSA PUBLIC KEY-----` with `\n` line breaks; any BEGIN/END label is
  stripped). The decoded bytes are used as-is in the certificate check, so never re-encode the key (no PKCS#1
  conversion): send the bytes Mojang signed.
- `keyExpiresAt`: the certificate's `expiresAt` (ISO-8601, often with microseconds, e.g.
  `2026-10-14T09:12:33.123456Z`) as epoch ms TRUNCATED, exactly Java's `Instant.toEpochMilli()` (C#:
  `DateTimeOffset.Parse(s).ToUnixTimeMilliseconds()`; Java: `Instant.parse(s).toEpochMilli()`). Rounding up breaks
  the check.
- `keySignature`: the certificate's `publicKeySignatureV2` (NOT the older `publicKeySignature`). The service checks
  SHA1withRSA over 16 bytes of uuid (the 32 hex digits as raw bytes = msb then lsb, big-endian) ‖ keyExpiresAt as
  8-byte big-endian signed int ‖ the decoded publicKey bytes, against any `playerCertificateKeys` entry.
- `sig`: SHA256withRSA (RSASSA-PKCS1-v1_5; Java `Signature.getInstance("SHA256withRSA")`, C#
  `RSA.SignData(data, HashAlgorithmName.SHA256, RSASignaturePadding.Pkcs1)`) with the certificate's private key over
  the UTF-8 bytes of `origin-auth|<uuid>|<client>|<at>`: uuid 32 lowercase hex without dashes (whatever form the body
  uses), client exactly as in the body, at = the same integer as the body's `at` in plain decimal (no exponent,
  no padding). `at` must be within ±5 minutes of the service's clock (401 "...your computer's clock looks wrong...").
  Each `sig` works once (401 "That sign-in check was already used..."): sign afresh for every /v1/auth.
- `textures`: the `textures` property of `GET https://sessionserver.mojang.com/session/minecraft/profile/<uuid>
  ?unsigned=false`, `value` and `signature` copied byte for byte (do not decode/re-encode `value`: the signature
  covers that exact string). The service checks SHA1withRSA over the UTF-8 bytes of `value` against any
  `profilePropertyKeys` entry, then base64-decodes it: `profileId` must equal the uuid (dashes/case ignored),
  `profileName` must equal `name` exactly, `timestamp` (ms) must be at most 24 h old and at most 5 min in the
  future. Mojang rate-limits this endpoint: fetch it once per sign-in (not per retry loop).
- Checks run in this order: body shape (400) → keys present (503) → `at` window → certificate signature → key not
  expired (`keyExpiresAt` > now; 401 "Your Minecraft sign-in ran out...": fetch a new certificate) → `sig` → textures
  → single use. 401 sentences never name the failing check beyond that; for a failing build, compare against
  test/mojang.mjs `authBody()`, which is the reference encoder.
- Mojang's keys live in D1 `meta` row `mojang_keys` = `{ profilePropertyKeys: [base64 SPKI], playerCertificateKeys:
  [base64 SPKI], at: <ms fetched> }`, written by services/cosmetics/scripts/store-mojang-keys.sh (every deploy +
  weekly .github/workflows/mojang-keys.yml), re-read by each Worker machine every 10 minutes.
  `GET /v1/diag/keys` → `{ profile: <usable keys>, certificate: <usable keys>, at }` (counts only; checked by the
  post-deploy smoke test). /v1/diag/mojang is gone: the Worker never calls Mojang.
- `/v1/equip`: `Authorization: Bearer <token>` + `{ cape, head }` (item id or null each). A body containing
  `serverId` → 400 "Please update Origin to change cosmetics."; no/expired token → 401 (sign in again, retry once).
  GET /v1/players/<uuid> and POST /v1/players/equipped are unchanged (no auth).
