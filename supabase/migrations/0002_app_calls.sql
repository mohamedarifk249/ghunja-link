-- What the app may call. Run after 0001.

-- app calls ----------------------------------------------------------

create function public.create_session(p_name text) returns jsonb
language plpgsql security definer set search_path = '' as $$
declare v_code text; v_id uuid; m app.members; v_channel text;
  abc constant text := '23456789ABCDEFGHJKMNPQRSTUVWXYZ';
begin
  if app.too_many(120) then return '{"error":"busy"}'; end if;
  for i in 1..20 loop
    select string_agg(substr(abc, 1 + floor(random() * length(abc))::int, 1), '') into v_code from generate_series(1, 4);
    insert into app.sessions (code) values (v_code) on conflict (code) do nothing returning id, channel into v_id, v_channel;
    exit when v_id is not null;
  end loop;
  if v_id is null then return '{"error":"busy"}'; end if;
  insert into app.members (session_id, slot, name) values (v_id, 0, app.clean_name(p_name)) returning * into m;
  return jsonb_build_object('token', m.token, 'slot', 0, 'channel', v_channel, 'state', app.snapshot(v_id, true));
end $$;

create function public.join_session(p_code text, p_name text) returns jsonb
language plpgsql security definer set search_path = '' as $$
declare s app.sessions; m app.members;
begin
  if app.too_many(120) then return '{"error":"busy"}'; end if;
  select * into s from app.sessions where code = upper(btrim(p_code)) and touched_at > now() - interval '1 day' for update;
  if not found then return '{"error":"no_session"}'; end if;
  if exists (select 1 from app.members where session_id = s.id and slot = 1 and not gone) then
    return '{"error":"full"}';
  end if;
  perform app.settle(s.id);
  delete from app.members where session_id = s.id and slot = 1;
  insert into app.members (session_id, slot, name, wait, wait_at)
    values (s.id, 1, app.clean_name(p_name), case when s.src is null then null else 'load' end, clock_timestamp())
    returning * into m;
  perform app.push(s.id);
  return jsonb_build_object('token', m.token, 'slot', 1, 'channel', s.channel, 'state', app.snapshot(s.id, true));
end $$;

-- Every few seconds from each phone: "I am here". Also returns everything missed.
create function public.beat(p_token uuid, p_since bigint default 0) returns jsonb
language plpgsql security definer set search_path = '' as $$
declare m app.members; v_changed boolean; v_msgs jsonb;
begin
  m := app.member(p_token);
  if m.token is null then return '{"error":"no_session"}'; end if;
  v_changed := m.gone or m.wait = 'offline'
    or (m.wait in ('load', 'buffer') and m.wait_at < clock_timestamp() - interval '60 seconds')
    or exists (select 1 from app.members o where o.session_id = m.session_id and o.slot <> m.slot and not o.gone
               and o.wait is distinct from 'offline' and o.seen < clock_timestamp() - interval '14 seconds');
  v_changed := coalesce(v_changed, false);
  if v_changed then perform app.settle(m.session_id); end if;
  update app.members set seen = clock_timestamp(), gone = false,
      wait = case when wait = 'offline' or wait_at < clock_timestamp() - interval '60 seconds' then null else wait end
    where token = p_token;
  if v_changed then
    update app.members set wait = 'offline', wait_at = clock_timestamp()
      where session_id = m.session_id and slot <> m.slot and not gone
        and wait is distinct from 'offline' and seen < clock_timestamp() - interval '14 seconds';
    perform app.push(m.session_id);
  end if;
  select coalesce(jsonb_agg(jsonb_build_object('id', id, 'slot', slot, 'cid', cid, 'body', body, 'at', app.ms(at)) order by id), '[]')
    into v_msgs from (select * from app.messages where session_id = m.session_id and id > p_since order by id limit 200) q;
  return jsonb_build_object('state', app.snapshot(m.session_id, true), 'messages', v_msgs);
end $$;

create function public.set_src(p_token uuid, p_src jsonb, p_pos double precision default 0) returns jsonb
language plpgsql security definer set search_path = '' as $$
declare m app.members; v_kind text := p_src->>'kind';
begin
  m := app.member(p_token);
  if m.token is null then return '{"error":"no_session"}'; end if;
  if v_kind is null or v_kind not in ('youtube', 'reel', 'link', 'film') or length(p_src::text) > 6000 then
    return '{"error":"bad_src"}';
  end if;
  update app.sessions set
    src = jsonb_build_object('id', gen_random_uuid(), 'kind', v_kind, 'ref', p_src->>'ref',
                             'title', left(coalesce(p_src->>'title', ''), 200), 'by', m.slot),
    playing = true, pos = greatest(0, coalesce(p_pos, 0)), pos_at = clock_timestamp()
  where id = m.session_id;
  update app.members set wait = 'load', wait_at = clock_timestamp()
    where session_id = m.session_id and not gone and wait is distinct from 'offline';
  perform app.push(m.session_id);
  return jsonb_build_object('state', app.snapshot(m.session_id, true));
end $$;

create function public.clear_src(p_token uuid) returns jsonb
language plpgsql security definer set search_path = '' as $$
declare m app.members;
begin
  m := app.member(p_token);
  if m.token is null then return '{"error":"no_session"}'; end if;
  update app.sessions set src = null, playing = false, pos = 0, pos_at = clock_timestamp() where id = m.session_id;
  update app.members set wait = null where session_id = m.session_id and wait in ('load', 'buffer');
  perform app.push(m.session_id);
  return jsonb_build_object('state', app.snapshot(m.session_id, true));
end $$;

-- p_act: play | pause | seek. p_src guards against a tap that belongs to the previous video.
create function public.act(p_token uuid, p_src uuid, p_act text, p_pos double precision default null) returns jsonb
language plpgsql security definer set search_path = '' as $$
declare m app.members; s app.sessions;
begin
  m := app.member(p_token);
  if m.token is null then return '{"error":"no_session"}'; end if;
  select * into s from app.sessions where id = m.session_id;
  if s.src->>'id' is distinct from p_src::text or p_act not in ('play', 'pause', 'seek') then
    return jsonb_build_object('state', app.snapshot(m.session_id, true));
  end if;
  perform app.settle(m.session_id);
  update app.sessions set
    pos = case when p_pos is null then pos else greatest(0, p_pos) end,
    playing = case p_act when 'play' then true when 'pause' then false else playing end
  where id = m.session_id;
  perform app.push(m.session_id);
  return jsonb_build_object('state', app.snapshot(m.session_id, true));
end $$;

-- "My video is (not) ready". Playback holds for both until everyone is ready.
create function public.set_wait(p_token uuid, p_src uuid, p_on boolean) returns jsonb
language plpgsql security definer set search_path = '' as $$
declare m app.members; s app.sessions;
begin
  m := app.member(p_token);
  if m.token is null then return '{"error":"no_session"}'; end if;
  select * into s from app.sessions where id = m.session_id;
  if s.src->>'id' is not distinct from p_src::text and (m.wait is not null) <> p_on then
    perform app.settle(m.session_id);
    update app.members set wait = case when p_on then 'buffer' end, wait_at = clock_timestamp() where token = p_token;
    select * into s from app.sessions where id = m.session_id;
    if not p_on and app.running(s) and not s.src ? 'started' then
      -- First start: a short lead so both phones begin together; reels get a visible 3-2-1.
      update app.sessions set src = src || '{"started":true}',
        pos_at = clock_timestamp() + case when s.src->>'kind' = 'reel' then interval '3.4 seconds' else interval '0.5 seconds' end
      where id = m.session_id;
    end if;
    perform app.push(m.session_id);
  end if;
  return jsonb_build_object('state', app.snapshot(m.session_id, true));
end $$;

create function public.say(p_token uuid, p_cid uuid, p_body text) returns jsonb
language plpgsql security definer set search_path = '' as $$
declare m app.members; v app.messages; v_channel text; v_out jsonb;
begin
  m := app.member(p_token);
  if m.token is null then return '{"error":"no_session"}'; end if;
  if btrim(coalesce(p_body, '')) = '' then return '{"error":"empty"}'; end if;
  insert into app.messages (session_id, slot, cid, body) values (m.session_id, m.slot, p_cid, left(btrim(p_body), 1000))
    on conflict (session_id, cid) do nothing returning * into v;
  if v.id is null then -- a retry of a message that did arrive
    select * into v from app.messages where session_id = m.session_id and cid = p_cid;
    return jsonb_build_object('id', v.id);
  end if;
  v_out := jsonb_build_object('id', v.id, 'slot', v.slot, 'cid', v.cid, 'body', v.body, 'at', app.ms(v.at));
  update app.sessions set touched_at = now() where id = m.session_id returning channel into v_channel;
  begin
    perform realtime.send(v_out, 'chat', v_channel, false);
  exception when others then raise warning 'broadcast failed: %', sqlerrm;
  end;
  return jsonb_build_object('id', v.id);
end $$;

create function public.leave_session(p_token uuid) returns jsonb
language plpgsql security definer set search_path = '' as $$
declare m app.members;
begin
  m := app.member(p_token);
  if m.token is null then return '{}'; end if;
  perform app.settle(m.session_id);
  update app.members set gone = true, wait = null where token = p_token;
  perform app.push(m.session_id);
  return '{}';
end $$;

-- The other phone is offline and I want to keep watching. It rejoins by itself on its next beat.
create function public.go_alone(p_token uuid) returns jsonb
language plpgsql security definer set search_path = '' as $$
declare m app.members;
begin
  m := app.member(p_token);
  if m.token is null then return '{"error":"no_session"}'; end if;
  perform app.settle(m.session_id);
  update app.members set gone = true, wait = null where session_id = m.session_id and slot <> m.slot and wait = 'offline';
  perform app.push(m.session_id);
  return jsonb_build_object('state', app.snapshot(m.session_id, true));
end $$;

create function public.film_new(p_token uuid, p_id uuid, p_name text, p_size bigint, p_part_size integer, p_parts integer, p_key text)
returns jsonb language plpgsql security definer set search_path = '' as $$
declare m app.members;
begin
  m := app.member(p_token);
  if m.token is null then return '{"error":"no_session"}'; end if;
  if p_parts <> ceil(p_size::numeric / p_part_size) or length(p_key) > 100 then return '{"error":"bad_film"}'; end if;
  insert into app.films (id, session_id, slot, name, size, part_size, parts, key)
    values (p_id, m.session_id, m.slot, left(p_name, 200), p_size, p_part_size, p_parts, p_key)
    on conflict (id) do nothing;
  perform app.push(m.session_id);
  return jsonb_build_object('state', app.snapshot(m.session_id, true));
end $$;

-- edge function only -------------------------------------------------

-- Who is asking about this film, and where does it stand? Optionally records progress first.
create function public.film_step(p_token uuid, p_film uuid, p_sent integer, p_got integer) returns jsonb
language plpgsql security definer set search_path = '' as $$
declare m app.members; f app.films; v_got integer;
begin
  m := app.member(p_token);
  select * into f from app.films where id = p_film and session_id = m.session_id;
  if m.token is null or f.id is null then return '{"error":"no_film"}'; end if;
  v_got := f.got;
  if m.slot = f.slot and p_sent > f.sent then
    update app.films set sent = least(p_sent, parts), touched_at = clock_timestamp() where id = p_film returning * into f;
    perform app.push(m.session_id);
  elsif m.slot <> f.slot and p_got > f.got then
    update app.films set got = least(p_got, sent), touched_at = clock_timestamp() where id = p_film returning * into f;
    perform app.push(m.session_id);
  end if;
  return jsonb_build_object('owner', m.slot = f.slot, 'parts', f.parts, 'sent', f.sent, 'got', f.got, 'was_got', v_got);
end $$;

create function public.film_drop(p_token uuid, p_film uuid) returns jsonb
language plpgsql security definer set search_path = '' as $$
declare m app.members; f app.films;
begin
  m := app.member(p_token);
  delete from app.films where id = p_film and session_id = m.session_id returning * into f;
  if f.id is null then return '{"error":"no_film"}'; end if;
  perform app.push(m.session_id);
  return jsonb_build_object('parts', f.parts);
end $$;

-- Films nobody touched for 3 days, and sessions idle for 30.
create function public.sweep_list() returns jsonb
language plpgsql security definer set search_path = '' as $$
declare v jsonb;
begin
  delete from app.hits where minute < now() - interval '1 day';
  delete from app.sessions s where s.touched_at < now() - interval '30 days'
    and not exists (select 1 from app.films f where f.session_id = s.id);
  select coalesce(jsonb_agg(jsonb_build_object('id', id, 'parts', parts, 'got', got)), '[]') into v
    from (select * from app.films where touched_at < now() - interval '3 days' limit 20) q;
  return v;
end $$;

create function public.sweep_done(p_film uuid) returns void
language sql security definer set search_path = '' as $$ delete from app.films where id = p_film $$;

-- grants: nobody by default, then exactly what each caller needs ------

revoke all on function
  public.create_session(text), public.join_session(text, text), public.beat(uuid, bigint),
  public.set_src(uuid, jsonb, double precision), public.clear_src(uuid),
  public.act(uuid, uuid, text, double precision), public.set_wait(uuid, uuid, boolean),
  public.say(uuid, uuid, text), public.leave_session(uuid), public.go_alone(uuid),
  public.film_new(uuid, uuid, text, bigint, integer, integer, text),
  public.film_step(uuid, uuid, integer, integer), public.film_drop(uuid, uuid),
  public.sweep_list(), public.sweep_done(uuid)
from public, anon, authenticated;

grant execute on function
  public.create_session(text), public.join_session(text, text), public.beat(uuid, bigint),
  public.set_src(uuid, jsonb, double precision), public.clear_src(uuid),
  public.act(uuid, uuid, text, double precision), public.set_wait(uuid, uuid, boolean),
  public.say(uuid, uuid, text), public.leave_session(uuid), public.go_alone(uuid),
  public.film_new(uuid, uuid, text, bigint, integer, integer, text)
to anon;

grant execute on function
  public.film_step(uuid, uuid, integer, integer), public.film_drop(uuid, uuid),
  public.sweep_list(), public.sweep_done(uuid)
to service_role;
