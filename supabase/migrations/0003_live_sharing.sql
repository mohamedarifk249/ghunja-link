-- Live sharing: a source may now be "live" (a film, Instagram or the screen, sent straight from one phone to the other).
create or replace function public.set_src(p_token uuid, p_src jsonb, p_pos double precision default 0) returns jsonb
language plpgsql security definer set search_path = '' as $$
declare m app.members; v_kind text := p_src->>'kind';
begin
  m := app.member(p_token);
  if m.token is null then return '{"error":"no_session"}'; end if;
  if v_kind is null or v_kind not in ('youtube', 'reel', 'link', 'film', 'live') or length(p_src::text) > 6000 then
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

-- Which helpers the two phones use to find each other. Kept here so a relay can be added without a new app version.
create table app.config (name text primary key, value jsonb not null);
alter table app.config enable row level security;
insert into app.config values ('ice', '[{"urls":"stun:stun.cloudflare.com:3478"},{"urls":"stun:stun.l.google.com:19302"}]');

create function public.ice_servers(p_token uuid) returns jsonb
language sql stable security definer set search_path = '' as $$
  select jsonb_build_object('servers', coalesce(
    (select value from app.config where name = 'ice' and exists (select 1 from app.members where token = p_token)), '[]'::jsonb))
$$;
revoke all on function public.ice_servers(uuid) from public, anon, authenticated;
grant execute on function public.ice_servers(uuid) to anon;
