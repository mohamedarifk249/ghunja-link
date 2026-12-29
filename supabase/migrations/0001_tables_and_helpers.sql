-- Ghunja: two-person watch sessions.
-- Tables live in a private schema. The app only calls the functions at the bottom,
-- each authorised by a random member token that only that phone holds.

create schema if not exists app;
revoke all on schema app from public;

create table app.sessions (
  id         uuid primary key default gen_random_uuid(),
  code       text not null unique,
  channel    text not null default replace(gen_random_uuid()::text, '-', ''),
  src        jsonb,
  playing    boolean not null default false,
  pos        double precision not null default 0,
  pos_at     timestamptz not null default clock_timestamp(),
  rev        bigint not null default 0,
  created_at timestamptz not null default now(),
  touched_at timestamptz not null default now()
);

create table app.members (
  session_id uuid not null references app.sessions on delete cascade,
  slot       smallint not null check (slot in (0, 1)),
  name       text not null,
  token      uuid not null unique default gen_random_uuid(),
  seen       timestamptz not null default clock_timestamp(),
  wait       text check (wait in ('load', 'buffer', 'offline')),
  wait_at    timestamptz,
  gone       boolean not null default false,
  primary key (session_id, slot)
);

create table app.messages (
  id         bigint generated always as identity primary key,
  session_id uuid not null references app.sessions on delete cascade,
  slot       smallint not null,
  cid        uuid not null,
  body       text not null,
  at         timestamptz not null default clock_timestamp(),
  unique (session_id, cid)
);

create table app.films (
  id         uuid primary key,
  session_id uuid not null references app.sessions on delete cascade,
  slot       smallint not null,
  name       text not null,
  size       bigint not null check (size > 0),
  part_size  integer not null check (part_size between 65536 and 8388608),
  parts      integer not null check (parts between 1 and 20000),
  key        text not null,
  sent       integer not null default 0,
  got        integer not null default 0,
  created_at timestamptz not null default clock_timestamp(),
  touched_at timestamptz not null default clock_timestamp()
);
create index films_session on app.films (session_id, created_at desc);

create table app.hits (minute timestamptz primary key, n integer not null default 0);

alter table app.sessions enable row level security;
alter table app.members  enable row level security;
alter table app.messages enable row level security;
alter table app.films    enable row level security;
alter table app.hits     enable row level security;

-- helpers ------------------------------------------------------------

create function app.ms(t timestamptz) returns bigint language sql immutable set search_path = '' as
$$ select (extract(epoch from t) * 1000)::bigint $$;

create function app.running(s app.sessions) returns boolean language sql stable set search_path = '' as
$$ select s.playing and s.src is not null and not exists (
     select 1 from app.members m where m.session_id = s.id and not m.gone and m.wait is not null) $$;

-- Too many attempts in this minute? Counts one attempt.
create function app.too_many(p_limit integer) returns boolean language plpgsql set search_path = '' as $$
declare v integer;
begin
  insert into app.hits as h values (date_trunc('minute', clock_timestamp()), 1)
    on conflict (minute) do update set n = h.n + 1 returning n into v;
  return v > p_limit;
end $$;

-- Carry the position up to now. Call BEFORE changing playing, waits or members.
create function app.settle(p_id uuid) returns void language plpgsql set search_path = '' as $$
declare s app.sessions; t timestamptz := clock_timestamp();
begin
  select * into s from app.sessions where id = p_id for update;
  update app.sessions set
    pos = case when app.running(s) then s.pos + greatest(0, extract(epoch from t - s.pos_at)) else s.pos end,
    pos_at = t
  where id = p_id;
end $$;

create function app.snapshot(p_id uuid, p_key boolean) returns jsonb language plpgsql set search_path = '' as $$
declare s app.sessions; v_members jsonb; v_film jsonb;
begin
  select * into s from app.sessions where id = p_id;
  select jsonb_agg(jsonb_build_object('slot', slot, 'name', name, 'wait', wait, 'gone', gone) order by slot)
    into v_members from app.members where session_id = p_id;
  select jsonb_build_object('id', id, 'slot', slot, 'name', name, 'size', size, 'part_size', part_size,
      'parts', parts, 'sent', sent, 'got', got) || case when p_key then jsonb_build_object('key', key) else '{}'::jsonb end
    into v_film from app.films where session_id = p_id order by created_at desc limit 1;
  return jsonb_build_object('now', app.ms(clock_timestamp()), 'rev', s.rev, 'code', s.code, 'src', s.src,
    'playing', s.playing, 'running', app.running(s), 'pos', s.pos, 'pos_at', app.ms(s.pos_at),
    'members', v_members, 'film', v_film);
end $$;

-- Tell both phones. A failed broadcast never fails the command: phones also poll.
create function app.push(p_id uuid) returns void language plpgsql set search_path = '' as $$
declare v_channel text;
begin
  update app.sessions set rev = rev + 1, touched_at = now() where id = p_id returning channel into v_channel;
  begin
    perform realtime.send(app.snapshot(p_id, false), 'state', v_channel, false);
  exception when others then raise warning 'broadcast failed: %', sqlerrm;
  end;
end $$;

-- Resolve a token and lock its session, so commands from both phones run one at a time.
create function app.member(p_token uuid) returns app.members language plpgsql set search_path = '' as $$
declare m app.members;
begin
  select * into m from app.members where token = p_token;
  if found then
    perform 1 from app.sessions where id = m.session_id for update;
    select * into m from app.members where token = p_token;
  end if;
  return m;
end $$;

create function app.clean_name(p text) returns text language sql immutable set search_path = '' as
$$ select coalesce(nullif(left(btrim(regexp_replace(coalesce(p, ''), '\s+', ' ', 'g')), 16), ''), 'ضيف') $$;

revoke all on all functions in schema app from public;

insert into storage.buckets (id, name, public, file_size_limit) values ('films', 'films', false, 9000000)
  on conflict (id) do nothing;
