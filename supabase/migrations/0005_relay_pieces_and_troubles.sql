-- Waiting, said honestly. 'stuck' = the video will not open on that phone. [skip] names a source the others no longer wait on:
-- its phone catches up when it can, and is waited for again from then on.
alter table app.members drop constraint members_wait_check;
alter table app.members add constraint members_wait_check check (wait in ('load', 'buffer', 'stuck', 'offline'));
alter table app.members add column skip text;

create or replace function app.running(s app.sessions) returns boolean language sql stable set search_path = '' as
$$ select s.playing and s.src is not null and not exists (
     select 1 from app.members m where m.session_id = s.id and not m.gone and m.wait is not null
       and m.skip is distinct from s.src->>'id') $$;

create or replace function app.snapshot(p_id uuid, p_key boolean) returns jsonb language plpgsql set search_path = '' as $$
declare s app.sessions; v_members jsonb; v_film jsonb;
begin
  select * into s from app.sessions where id = p_id;
  select jsonb_agg(jsonb_build_object('slot', slot, 'name', name, 'wait', wait, 'gone', gone,
      'skip', coalesce(skip = s.src->>'id', false)) order by slot)
    into v_members from app.members where session_id = p_id;
  select jsonb_build_object('id', id, 'slot', slot, 'name', name, 'size', size, 'part_size', part_size,
      'parts', parts, 'sent', sent, 'got', got) || case when p_key then jsonb_build_object('key', key) else '{}'::jsonb end
    into v_film from app.films where session_id = p_id order by created_at desc limit 1;
  return jsonb_build_object('now', app.ms(clock_timestamp()), 'rev', s.rev, 'code', s.code, 'src', s.src,
    'playing', s.playing, 'running', app.running(s), 'pos', s.pos, 'pos_at', app.ms(s.pos_at),
    'members', v_members, 'film', v_film);
end $$;

-- A wait used to be dropped after a minute, which made the video start for a moment and stop again.
-- Phones repeat what they need, so nothing has to be dropped: it ends when the phone is ready, skipped or gone.
create or replace function public.beat(p_token uuid, p_since bigint default 0) returns jsonb
language plpgsql security definer set search_path = '' as $$
declare m app.members; v_changed boolean; v_msgs jsonb;
begin
  m := app.member(p_token);
  if m.token is null then return '{"error":"no_session"}'; end if;
  v_changed := m.gone or m.wait = 'offline'
    or exists (select 1 from app.members o where o.session_id = m.session_id and o.slot <> m.slot and not o.gone
               and o.wait is distinct from 'offline' and o.seen < clock_timestamp() - interval '14 seconds');
  v_changed := coalesce(v_changed, false);
  if v_changed then perform app.settle(m.session_id); end if;
  update app.members set seen = clock_timestamp(), gone = false, wait = case when wait = 'offline' then null else wait end
    where token = p_token;
  if v_changed then
    update app.members set wait = 'offline', wait_at = clock_timestamp()
      where session_id = m.session_id and slot <> m.slot and not gone
        and wait is distinct from 'offline' and seen < clock_timestamp() - interval '14 seconds';
    perform app.push(m.session_id);
  end if;
  select coalesce(jsonb_agg(jsonb_build_object('id', id, 'slot', slot, 'cid', cid, 'body', body, 're', re, 'at', app.ms(at)) order by id), '[]')
    into v_msgs from (select * from app.messages where session_id = m.session_id and id > p_since order by id limit 200) q;
  return jsonb_build_object('state', app.snapshot(m.session_id, true), 'messages', v_msgs);
end $$;

-- "My video is ready" (null), "is loading" (buffer) or "will not open here" (stuck).
create function public.wait_say(p_token uuid, p_src uuid, p_wait text default null) returns jsonb
language plpgsql security definer set search_path = '' as $$
declare m app.members; s app.sessions;
begin
  m := app.member(p_token);
  if m.token is null then return '{"error":"no_session"}'; end if;
  if p_wait is not null and p_wait not in ('buffer', 'stuck') then return '{"error":"bad_wait"}'; end if;
  select * into s from app.sessions where id = m.session_id;
  if s.src->>'id' is not distinct from p_src::text and (m.wait is distinct from p_wait or (p_wait is null and m.skip is not null)) then
    perform app.settle(m.session_id);
    update app.members set wait = p_wait, wait_at = clock_timestamp(), skip = case when p_wait is null then null else skip end where token = p_token;
    select * into s from app.sessions where id = m.session_id;
    if p_wait is null and app.running(s) and not s.src ? 'started' then
      update app.sessions set src = src || '{"started":true}', pos_at = clock_timestamp() + interval '0.5 seconds' where id = m.session_id;
    end if;
    perform app.push(m.session_id);
  end if;
  return jsonb_build_object('state', app.snapshot(m.session_id, true));
end $$;

-- "Start, and let the other one catch up."
create function public.start_now(p_token uuid) returns jsonb
language plpgsql security definer set search_path = '' as $$
declare m app.members; s app.sessions;
begin
  m := app.member(p_token);
  if m.token is null then return '{"error":"no_session"}'; end if;
  perform app.settle(m.session_id);
  select * into s from app.sessions where id = m.session_id;
  if s.src is not null then
    update app.members set skip = s.src->>'id' where session_id = m.session_id and slot <> m.slot and wait in ('load', 'buffer', 'stuck');
    update app.sessions set playing = true where id = m.session_id;
    perform app.push(m.session_id);
  end if;
  return jsonb_build_object('state', app.snapshot(m.session_id, true));
end $$;

-- What went wrong on a phone, in technical words only: never titles, names or messages.
create table app.troubles (
  id         bigint generated always as identity primary key,
  session_id uuid not null references app.sessions on delete cascade,
  slot       smallint not null,
  what       text not null,
  detail     text not null default '',
  app        text not null default '',
  at         timestamptz not null default clock_timestamp()
);
create index troubles_session on app.troubles (session_id, id);
alter table app.troubles enable row level security;

create function public.trouble(p_token uuid, p_what text, p_detail text default '', p_app text default '') returns jsonb
language plpgsql security definer set search_path = '' as $$
declare m app.members;
begin
  m := app.member(p_token);
  if m.token is null then return '{"error":"no_session"}'; end if;
  if (select count(*) from app.troubles where session_id = m.session_id) < 300 then
    insert into app.troubles (session_id, slot, what, detail, app)
      values (m.session_id, m.slot, left(coalesce(p_what, ''), 40), left(coalesce(p_detail, ''), 500), left(coalesce(p_app, ''), 20));
  end if;
  return '{}';
end $$;

-- A film sent in short pieces while it plays, for when the phones cannot reach each other. The pieces lie in the "films" store.
create table app.pieces (
  src        uuid not null,
  session_id uuid not null references app.sessions on delete cascade,
  i          integer not null check (i between 0 and 20000),
  at         timestamptz not null default clock_timestamp(),
  primary key (src, i)
);
create index pieces_session on app.pieces (session_id);
alter table app.pieces enable row level security;

-- For the edge function only. May this phone put or get pieces of this source, and which are there?
create function public.piece_step(p_token uuid, p_src uuid, p_done integer default null, p_from integer default 0, p_n integer default 0) returns jsonb
language plpgsql security definer set search_path = '' as $$
declare m app.members; s app.sessions; v_have jsonb;
begin
  m := app.member(p_token);
  if m.token is null then return '{"error":"no_session"}'; end if;
  select * into s from app.sessions where id = m.session_id;
  if s.src->>'id' is distinct from p_src::text then return '{"error":"no_film"}'; end if;
  if p_done is not null and (s.src->>'by')::int = m.slot then
    insert into app.pieces (src, session_id, i) values (p_src, m.session_id, p_done) on conflict (src, i) do update set at = clock_timestamp();
  end if;
  select coalesce(jsonb_agg(i order by i), '[]') into v_have from app.pieces
    where src = p_src and i >= p_from and i < p_from + least(greatest(p_n, 0), 50);
  return jsonb_build_object('owner', (s.src->>'by')::int = m.slot, 'have', v_have,
    'count', (select count(*) from app.pieces where session_id = m.session_id));
end $$;

-- Forgets pieces and says which, so their files can go too. Without a list: all of that source.
create function public.piece_drop(p_token uuid, p_src uuid, p_list integer[] default null) returns jsonb
language plpgsql security definer set search_path = '' as $$
declare m app.members; v jsonb;
begin
  m := app.member(p_token);
  if m.token is null then return '{"error":"no_session"}'; end if;
  with gone as (delete from app.pieces where src = p_src and session_id = m.session_id and (p_list is null or i = any(p_list)) returning i)
    select coalesce(jsonb_agg(i), '[]') into v from gone;
  return jsonb_build_object('gone', v);
end $$;

create function public.piece_sweep() returns jsonb
language plpgsql security definer set search_path = '' as $$
declare v jsonb;
begin
  with gone as (delete from app.pieces where (src, i) in (select src, i from app.pieces where at < now() - interval '1 day' limit 1000) returning src, i)
    select coalesce(jsonb_agg(src || '/p' || i), '[]') into v from gone;
  return v;
end $$;

-- The relay's address and login, handed to members through ice_servers. Written by the "relay" function from a secret.
create function public.ice_set(p_value jsonb) returns void
language sql security definer set search_path = '' as $$
  insert into app.config values ('ice', p_value) on conflict (name) do update set value = excluded.value $$;

revoke all on function public.wait_say(uuid, uuid, text), public.start_now(uuid), public.trouble(uuid, text, text, text),
  public.piece_step(uuid, uuid, integer, integer, integer), public.piece_drop(uuid, uuid, integer[]), public.piece_sweep(), public.ice_set(jsonb)
  from public, anon, authenticated;
grant execute on function public.wait_say(uuid, uuid, text), public.start_now(uuid), public.trouble(uuid, text, text, text) to anon;
grant execute on function public.piece_step(uuid, uuid, integer, integer, integer), public.piece_drop(uuid, uuid, integer[]),
  public.piece_sweep(), public.ice_set(jsonb) to service_role;
