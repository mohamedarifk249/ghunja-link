// Two pretend phones against the real server: session, live messages, sync, chat, and one film part.
const URL_ = 'https://zvgkcmhxrrzxnoeuoyyp.supabase.co', KEY = 'sb_publishable_abfJc4m-2FVVp2c3Hg3uQg_9w1H7B5I';
const sleep = ms => new Promise(r => setTimeout(r, ms));
const check = (ok, what) => { if (!ok) throw new Error('FAILED: ' + what); console.log('ok   ' + what); };
async function post(path, body) {
  const r = await fetch(URL_ + path, { method: 'POST', headers: { apikey: KEY, 'Content-Type': 'application/json' }, body: JSON.stringify(body) });
  const t = await r.text();
  if (r.status >= 500 || !t) throw new Error(`${path} ${r.status} ${t}`);
  return JSON.parse(t);
}
const rpc = (fn, args) => post('/rest/v1/rpc/' + fn, args);
const film = args => post('/functions/v1/film', args);

function listen(channel) {
  const got = [];
  const ws = new WebSocket(`${URL_.replace('https', 'wss')}/realtime/v1/websocket?vsn=1.0.0&apikey=${KEY}`);
  const ready = new Promise((ok, no) => {
    const t = setTimeout(() => no(new Error('live channel did not open')), 15000);
    ws.onopen = () => ws.send(JSON.stringify({ topic: 'realtime:' + channel, event: 'phx_join', ref: '1', join_ref: '1',
      payload: { config: { broadcast: { ack: false, self: false }, presence: { enabled: false }, private: false } } }));
    ws.onmessage = e => {
      const m = JSON.parse(e.data);
      if (m.event === 'phx_reply' && m.topic === 'realtime:' + channel) { clearTimeout(t); m.payload.status === 'ok' ? ok() : no(new Error(e.data)); }
      if (m.event === 'broadcast') got.push({ at: Date.now(), event: m.payload.event, data: m.payload.payload });
    };
    ws.onerror = e => no(new Error('live channel error ' + (e.message || '')));
  });
  const cast = (event, payload) => ws.send(JSON.stringify({ topic: 'realtime:' + channel, event: 'broadcast', ref: '2', join_ref: '1', payload: { type: 'broadcast', event, payload } }));
  return { got, ready, cast, close: () => ws.close() };
}

const a = await rpc('create_session', { p_name: 'نور' });
check(/^[2-9A-Z]{4}$/.test(a.state.code), 'session opens with a code');
const live = listen(a.channel);
await live.ready;
check(true, 'live channel opens');
const b = await rpc('join_session', { p_code: a.state.code, p_name: 'جود' });
check(b.state.members.length === 2, 'second phone joins');
check((await rpc('join_session', { p_code: a.state.code, p_name: 'x' })).error === 'full', 'third phone is refused');
await sleep(1500);
check(live.got.some(m => m.event === 'state' && m.data.members.length === 2), 'first phone hears about it live');

let s = (await rpc('set_src', { p_token: a.token, p_src: { kind: 'youtube', ref: 'dQw4w9WgXcQ', title: 't' }, p_pos: 0 })).state;
await rpc('set_wait', { p_token: a.token, p_src: s.src.id, p_on: false });
s = (await rpc('set_wait', { p_token: b.token, p_src: s.src.id, p_on: false })).state;
check(s.running, 'plays once both are ready');
live.got.length = 0;
const sent = Date.now();
await rpc('act', { p_token: b.token, p_src: s.src.id, p_act: 'pause', p_pos: 42 });
await sleep(1500);
const heard = live.got.find(m => m.event === 'state' && !m.data.playing);
check(heard && heard.data.pos === 42, 'a pause reaches the other phone');
console.log(`     in ${heard.at - sent} ms from this machine`);
const cid = crypto.randomUUID();
await rpc('tell', { p_token: b.token, p_cid: cid, p_body: 'هلا' });
await sleep(1000);
check(live.got.some(m => m.event === 'chat' && m.data.body === 'هلا'), 'chat arrives live');
check((await rpc('beat', { p_token: a.token, p_since: 0 })).messages.length === 1, 'chat is also there after a reconnect');
await rpc('tell', { p_token: a.token, p_cid: crypto.randomUUID(), p_body: 'أهلين', p_re: cid });
await sleep(1000);
check(live.got.some(m => m.event === 'chat' && m.data.re === cid), 'a reply says what it answers');

const la = crypto.randomUUID(), lb = crypto.randomUUID(), wa = crypto.randomUUID(), wb = crypto.randomUUID();
await rpc('wish_add', { p_list: la, p_id: wa, p_who: 'نور', p_title: 'فلم' });
await rpc('wish_add', { p_list: lb, p_id: wb, p_who: 'جود', p_title: 'مسلسل' });
await rpc('wish_share', { p_token: a.token, p_list: la });
let l = await rpc('wish_share', { p_token: b.token, p_list: lb });
check(l.list === la && l.items.length === 2, 'two lists become one');
l = await rpc('wish_done', { p_list: la, p_id: wb, p_on: true });
check(l.items.find(i => i.id === wb).done, 'a watched one is ticked');
await rpc('wish_drop', { p_list: la, p_id: wa });
check((await rpc('wish_drop', { p_list: la, p_id: wb })).items.length === 0, 'and the list empties again');

// Waiting is said honestly, and can be cut short.
await rpc('act', { p_token: b.token, p_src: s.src.id, p_act: 'play', p_pos: 0 });
s = (await rpc('wait_say', { p_token: b.token, p_src: s.src.id, p_wait: 'stuck' })).state;
check(!s.running && s.members[1].wait === 'stuck', 'a video that will not open holds the other phone, and says so');
s = (await rpc('start_now', { p_token: a.token })).state;
check(s.running && s.members[1].skip, 'the other one may start without waiting');
s = (await rpc('wait_say', { p_token: b.token, p_src: s.src.id })).state;
check(s.running && !s.members[1].skip && !s.members[1].wait, 'and is joined again once the late one is ready');
check(!(await rpc('trouble', { p_token: b.token, p_what: 'check', p_detail: 'from server-check' })).error, 'faults can be noted');

s = (await rpc('set_src', { p_token: a.token, p_src: { kind: 'live', ref: '{"m":"film","k":"x","d":60}', title: 'f' }, p_pos: 0 })).state;
check(s.src.kind === 'live' && s.src.by === 0, 'a live film can be put on');
check((await rpc('ice_servers', { p_token: b.token })).servers.length >= 2, 'phones are told how to find each other');
check((await rpc('ice_servers', { p_token: crypto.randomUUID() })).servers.length === 0, 'strangers are told nothing');
const second = listen(b.channel);
await second.ready;
live.got.length = 0;
second.cast('rtc', { s: s.src.id, k: '1', t: 'want' });
await sleep(1200);
check(live.got.some(m => m.event === 'rtc' && m.data.t === 'want'), 'a note goes straight from phone to phone');
second.close();

const piece = await film({ op: 'pput', token: a.token, src: s.src.id, i: 3 });
check(piece.url, 'a link for one piece of a film');
check((await fetch(piece.url, { method: 'PUT', headers: { 'Content-Type': 'application/octet-stream', 'x-upsert': 'true' }, body: new Uint8Array(1000) })).ok, 'the piece uploads');
await film({ op: 'pput', token: a.token, src: s.src.id, done: 3 });
const there = await film({ op: 'pget', token: b.token, src: s.src.id, from: 0, n: 10 });
check(there.urls?.length === 1 && there.urls[0].part === 3, 'the other phone finds it');
check((await film({ op: 'pput', token: b.token, src: s.src.id, i: 4 })).error === 'side', 'only the phone with the film may add pieces');
check((await film({ op: 'pdrop', token: a.token, src: s.src.id })).gone === 1, 'the piece is removed');

const id = crypto.randomUUID(), bytes = crypto.getRandomValues(new Uint8Array(60000)), size = 100000;
check((await rpc('film_new', { p_token: a.token, p_id: id, p_name: 'f', p_size: size, p_part_size: 65536, p_parts: 2, p_key: 'aa' })).state.film.key === 'aa', 'film is announced');
check((await film({ op: 'put', token: b.token, film: id, done: 0 })).error === 'side', 'only the owner may upload');
let r = await film({ op: 'put', token: a.token, film: id, done: 0 });
check(r.urls.length === 2, 'upload links');
for (const u of r.urls) {
  const p = await fetch(u.url, { method: 'PUT', headers: { 'Content-Type': 'application/octet-stream', 'x-upsert': 'true' }, body: bytes });
  check(p.ok, 'part ' + u.part + ' uploads ' + p.status);
}
await film({ op: 'put', token: a.token, film: id, done: 2 });
r = await film({ op: 'get', token: b.token, film: id, done: 0 });
check(r.sent === 2 && r.urls.length === 2, 'download links');
const back = new Uint8Array(await (await fetch(r.urls[1].url)).arrayBuffer());
check(back.length === bytes.length && back.every((v, i) => v === bytes[i]), 'the part comes back unchanged');
r = await film({ op: 'get', token: b.token, film: id, done: 2 });
check(r.got === 2 && r.urls.length === 0, 'film is complete');
await sleep(500);
check((await film({ op: 'drop', token: b.token, film: id })).error === undefined, 'film is removed');

await rpc('leave_session', { p_token: b.token });
await rpc('leave_session', { p_token: a.token });
live.close();
console.log('ALL SERVER CHECKS PASSED');
process.exit(0);
