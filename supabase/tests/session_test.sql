-- Runs in one transaction and rolls back. Any failed assert stops it.
begin;
do $$
declare h jsonb; g jsonb; r jsonb; ht uuid; gt uuid; src uuid; c uuid := gen_random_uuid(); f uuid := gen_random_uuid(); p0 float8; sid uuid;
begin
  h := public.create_session('  نور  '); ht := (h->>'token')::uuid;
  assert length(h->'state'->>'code') = 4, 'code';
  assert h->'state'->'members'->0->>'name' = 'نور', 'name trimmed';
  assert public.join_session('0000', 'x')->>'error' = 'no_session', 'wrong code';

  g := public.join_session(lower(h->'state'->>'code'), 'جود'); gt := (g->>'token')::uuid;
  assert g->>'channel' = h->>'channel', 'same channel';
  assert public.join_session(h->'state'->>'code', 'third')->>'error' = 'full', 'only two';

  -- a new video holds until both are ready
  r := public.set_src(ht, '{"kind":"youtube","ref":"dQw4w9WgXcQ","title":"t"}')->'state'; src := (r->'src'->>'id')::uuid;
  assert (r->>'playing')::bool and not (r->>'running')::bool, 'held while loading';
  r := public.set_wait(ht, src, false)->'state';
  assert not (r->>'running')::bool, 'still held for guest';
  r := public.set_wait(gt, src, false)->'state';
  assert (r->>'running')::bool, 'runs when both ready';
  assert (r->>'pos_at')::bigint > (r->>'now')::bigint, 'short lead before first start';

  perform pg_sleep(1.0);
  r := public.act(gt, src, 'pause')->'state'; p0 := (r->>'pos')::float8;
  assert p0 between 0.4 and 0.8, 'position counted from the lead: ' || p0;
  perform pg_sleep(0.3);
  r := public.act(ht, src, 'seek', 100)->'state';
  assert (r->>'pos')::float8 = 100 and not (r->>'running')::bool, 'seek while paused';
  r := public.act(ht, src, 'play')->'state';
  perform pg_sleep(0.5);
  r := public.set_wait(gt, src, true)->'state';
  assert (r->>'pos')::float8 between 100.4 and 100.8 and not (r->>'running')::bool, 'buffering holds both: ' || (r->>'pos');
  perform pg_sleep(0.3);
  r := public.set_wait(gt, src, false)->'state';
  assert (r->>'pos')::float8 between 100.4 and 100.8 and (r->>'running')::bool, 'no time passes while held';
  r := public.act(ht, gen_random_uuid(), 'pause')->'state';
  assert (r->>'playing')::bool, 'a tap for an old video is ignored';

  -- guest drops off the network
  select session_id into sid from app.members where token = ht;
  update app.members set seen = clock_timestamp() - interval '20 seconds' where token = gt;
  r := public.beat(ht)->'state';
  assert r->'members'->1->>'wait' = 'offline' and not (r->>'running')::bool, 'offline guest holds';
  r := public.go_alone(ht)->'state';
  assert (r->>'running')::bool, 'host may go on alone';
  r := public.beat(gt)->'state';
  assert not (r->'members'->1->>'gone')::bool and (r->>'running')::bool, 'guest is back by itself';

  -- chat: retry does not duplicate, and beat returns what was missed
  perform public.say(gt, c, ' هلا '); perform public.say(gt, c, ' هلا ');
  r := public.beat(ht, 0);
  assert jsonb_array_length(r->'messages') = 1 and r->'messages'->0->>'body' = 'هلا', 'one message';
  assert jsonb_array_length(public.beat(ht, (r->'messages'->0->>'id')::bigint)->'messages') = 0, 'nothing new';

  -- reels get a countdown
  r := public.set_src(gt, '{"kind":"reel","ref":"https://www.instagram.com/reel/abc/"}')->'state'; src := (r->'src'->>'id')::uuid;
  perform public.set_wait(ht, src, false);
  r := public.set_wait(gt, src, false)->'state';
  assert (r->>'pos_at')::bigint - (r->>'now')::bigint between 3000 and 3500, 'countdown';
  assert public.set_src(ht, '{"kind":"nope"}')->>'error' = 'bad_src', 'unknown kind';

  -- film progress
  assert public.film_new(ht, f, 'film', 5000001, 2000000, 2, 'k')->>'error' = 'bad_film', 'parts must match size';
  r := public.film_new(ht, f, 'film', 5000001, 2000000, 3, 'k')->'state';
  assert r->'film'->>'key' = 'k' and not (app.snapshot(sid, false)->'film' ? 'key'), 'key only in direct replies';
  r := public.film_step(gt, f, null, 2);  assert (r->>'got')::int = 0, 'cannot get what was not sent';
  r := public.film_step(gt, f, 3, null);  assert (r->>'sent')::int = 0 and not (r->>'owner')::bool, 'guest cannot mark sent';
  r := public.film_step(ht, f, 2, null);  assert (r->>'sent')::int = 2, 'sent';
  r := public.film_step(gt, f, null, 1);  assert (r->>'got')::int = 1 and (r->>'was_got')::int = 0, 'got';
  assert (public.film_drop(gt, f)->>'parts')::int = 3, 'either side can cancel';

  -- leaving frees the seat
  perform public.leave_session(gt);
  g := public.join_session(h->'state'->>'code', 'جود');
  assert g ? 'token', 'seat is free again';
  assert public.beat(gt)->>'error' = 'no_session', 'old token is dead';
  raise notice 'ALL SESSION TESTS PASSED';
end $$;
rollback;
