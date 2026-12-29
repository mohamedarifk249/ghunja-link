-- Replies: a message may answer another one. A heart is a message too: its text is the heart, and [re] says on what.
alter table app.messages add column re uuid;

create function public.tell(p_token uuid, p_cid uuid, p_body text, p_re uuid default null) returns jsonb
language plpgsql security definer set search_path = '' as $$
declare m app.members; v app.messages; v_channel text;
begin
  m := app.member(p_token);
  if m.token is null then return '{"error":"no_session"}'; end if;
  if btrim(coalesce(p_body, '')) = '' then return '{"error":"empty"}'; end if;
  insert into app.messages (session_id, slot, cid, body, re) values (m.session_id, m.slot, p_cid, left(btrim(p_body), 1000), p_re)
    on conflict (session_id, cid) do nothing returning * into v;
  if v.id is null then -- a retry of a message that did arrive
    select * into v from app.messages where session_id = m.session_id and cid = p_cid;
    return jsonb_build_object('id', v.id);
  end if;
  update app.sessions set touched_at = now() where id = m.session_id returning channel into v_channel;
  begin
    perform realtime.send(jsonb_build_object('id', v.id, 'slot', v.slot, 'cid', v.cid, 'body', v.body, 're', v.re, 'at', app.ms(v.at)),
      'chat', v_channel, false);
  exception when others then raise warning 'broadcast failed: %', sqlerrm;
  end;
  return jsonb_build_object('id', v.id);
end $$;

create or replace function public.beat(p_token uuid, p_since bigint default 0) returns jsonb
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
  select coalesce(jsonb_agg(jsonb_build_object('id', id, 'slot', slot, 'cid', cid, 'body', body, 're', re, 'at', app.ms(at)) order by id), '[]')
    into v_msgs from (select * from app.messages where session_id = m.session_id and id > p_since order by id limit 200) q;
  return jsonb_build_object('state', app.snapshot(m.session_id, true), 'messages', v_msgs);
end $$;

-- What to watch next. A list outlives sessions; whoever knows its random id may read and change it.
-- Two phones start with a list each, and the first session they share makes them one.
create table app.wishes (
  id         uuid primary key,
  list       uuid not null,
  who        text not null,
  title      text not null,
  ref        text,
  done_at    timestamptz,
  created_at timestamptz not null default clock_timestamp()
);
create index wishes_list on app.wishes (list, created_at);
alter table app.wishes enable row level security;
alter table app.sessions add column list uuid;

create function app.wishes_of(p_list uuid) returns jsonb language sql stable set search_path = '' as $$
  select jsonb_build_object('list', p_list, 'items', coalesce(jsonb_agg(jsonb_build_object(
    'id', id, 'who', who, 'title', title, 'ref', ref, 'done', done_at is not null) order by created_at desc), '[]'::jsonb))
  from app.wishes where list = p_list
$$;
revoke all on function app.wishes_of(uuid) from public;

create function public.wish_list(p_list uuid) returns jsonb
language sql stable security definer set search_path = '' as $$ select app.wishes_of(p_list) $$;

create function public.wish_add(p_list uuid, p_id uuid, p_who text, p_title text, p_ref text default null) returns jsonb
language plpgsql security definer set search_path = '' as $$
begin
  if p_list is null or p_id is null or btrim(coalesce(p_title, '')) = '' then return '{"error":"empty"}'; end if;
  perform pg_advisory_xact_lock(hashtextextended(p_list::text, 0));
  if (select count(*) from app.wishes where list = p_list) >= 300 then return '{"error":"full"}'; end if;
  insert into app.wishes (id, list, who, title, ref)
    values (p_id, p_list, app.clean_name(p_who), left(btrim(p_title), 120), left(p_ref, 500)) on conflict (id) do nothing;
  return app.wishes_of(p_list);
end $$;

create function public.wish_done(p_list uuid, p_id uuid, p_on boolean) returns jsonb
language plpgsql security definer set search_path = '' as $$
begin
  update app.wishes set done_at = case when p_on then clock_timestamp() end where id = p_id and list = p_list;
  return app.wishes_of(p_list);
end $$;

create function public.wish_drop(p_list uuid, p_id uuid) returns jsonb
language plpgsql security definer set search_path = '' as $$
begin
  delete from app.wishes where id = p_id and list = p_list;
  return app.wishes_of(p_list);
end $$;

-- Both phones call this on entering a session. The first list wins, and the other one's lines move into it.
create function public.wish_share(p_token uuid, p_list uuid) returns jsonb
language plpgsql security definer set search_path = '' as $$
declare m app.members; v_list uuid;
begin
  m := app.member(p_token);
  if m.token is null then return '{"error":"no_session"}'; end if;
  update app.sessions set list = coalesce(list, p_list) where id = m.session_id returning list into v_list;
  if v_list is distinct from p_list then update app.wishes set list = v_list where list = p_list; end if;
  return app.wishes_of(v_list);
end $$;

revoke all on function public.tell(uuid, uuid, text, uuid), public.wish_list(uuid), public.wish_add(uuid, uuid, text, text, text),
  public.wish_done(uuid, uuid, boolean), public.wish_drop(uuid, uuid), public.wish_share(uuid, uuid) from public, anon, authenticated;
grant execute on function public.tell(uuid, uuid, text, uuid), public.wish_list(uuid), public.wish_add(uuid, uuid, text, text, text),
  public.wish_done(uuid, uuid, boolean), public.wish_drop(uuid, uuid), public.wish_share(uuid, uuid) to anon;
