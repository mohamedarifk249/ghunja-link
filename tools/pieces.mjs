// A pretend second person for the film-through-the-server way.
//   node pieces.mjs watch CODE       joins, says the direct line is blocked, then fetches and opens the pieces the phone makes
//   node pieces.mjs host FILM.mp4    opens a session (prints "code XXXX") and serves FILM in pieces for the phone to play
import { readFileSync, writeFileSync } from 'node:fs';
import { execFileSync } from 'node:child_process';
import { createCipheriv, createDecipheriv, createHash } from 'node:crypto';
const gradle = readFileSync(new URL('../app/build.gradle.kts', import.meta.url), 'utf8');
const URL_ = gradle.match(/https:\/\/[a-z]+\.supabase\.co/)[0], KEY = gradle.match(/sb_publishable_[\w-]+/)[0];
const LONG = 12, [role, arg] = process.argv.slice(2), sleep = ms => new Promise(r => setTimeout(r, ms));
const post = async (path, body) => { const r = await fetch(URL_ + path, { method: 'POST', headers: { apikey: KEY, 'Content-Type': 'application/json' }, body: JSON.stringify(body) }); return r.json(); };
const rpc = (f, a) => post('/rest/v1/rpc/' + f, a), film = a => post('/functions/v1/film', a);
const t0 = Date.now(), say = (...x) => console.log(((Date.now() - t0) / 1000).toFixed(1) + 's', ...x);
const iv = i => { const b = Buffer.alloc(12); b.writeUInt32BE(i, 8); return b; };
const keyOf = (channel, src) => createHash('sha256').update(`${channel}/${src}`).digest();
const probe = f => execFileSync('ffprobe', ['-v', 'error', '-show_entries', 'stream=codec_name,width,height:format=duration', '-of', 'csv=p=0', f]).toString().trim().replace(/\n/g, ' | ');
setTimeout(() => { say('gave up'); process.exit(0); }, 300_000);

let me;
const beat = async () => (await rpc('beat', { p_token: me.token, p_since: 0 })).state;
if (role === 'watch') {
  me = await rpc('join_session', { p_code: arg, p_name: 'محمد' });
  if (!me.token) { say('could not join', JSON.stringify(me)); process.exit(0); }
  const ws = new WebSocket(`${URL_.replace('https', 'wss')}/realtime/v1/websocket?vsn=1.0.0&apikey=${KEY}`), topic = 'realtime:' + me.channel;
  const send = (event, payload) => ws.send(JSON.stringify({ topic, event, payload, ref: '1', join_ref: '1' }));
  ws.onopen = () => send('phx_join', { config: { broadcast: { ack: false, self: false }, presence: { enabled: false }, private: false } });
  let s;
  do { await sleep(1000); s = await beat(); } while (s.src?.kind !== 'live');
  say('live film seen', s.src.ref);
  while (!s.src?.ref?.includes('"pieces"')) { send('broadcast', { type: 'broadcast', event: 'hey', payload: { t: 'blocked', s: s.src.id } }); await sleep(1500); s = await beat(); }
  say('phone switched to pieces');
  const key = keyOf(me.channel, s.src.id), get = async i => {
    for (let k = 0; k < 90; k++) {
      const r = await film({ op: 'pget', token: me.token, src: s.src.id, from: i, n: 1 });
      if (r.error) say('pget', JSON.stringify(r));
      if (r.urls?.length) {
        const b = Buffer.from(await (await fetch(r.urls[0].url)).arrayBuffer()), d = createDecipheriv('aes-256-gcm', key, iv(i));
        d.setAuthTag(b.subarray(b.length - 16));
        writeFileSync(`/tmp/p${i}.mp4`, Buffer.concat([d.update(b.subarray(0, b.length - 16)), d.final()]));
        return say(`piece ${i} ok`, b.length, 'bytes', probe(`/tmp/p${i}.mp4`));
      }
      await sleep(1000); if (k % 4 === 0) await beat();
    }
    say(`piece ${i} never came`);
  };
  for (const i of [0, 1, 2]) await get(i);
  await rpc('wait_say', { p_token: me.token, p_src: s.src.id });
  await sleep(4000); s = await beat(); say('both ready, running:', s.running);
  await rpc('act', { p_token: me.token, p_src: s.src.id, p_act: 'seek', p_pos: 100 });
  say('jumped to 1:40'); await get(8);
  await rpc('leave_session', { p_token: me.token });
} else {
  me = await rpc('create_session', { p_name: 'محمد' });
  say('code', me.state.code);
  let s; do { await sleep(1500); s = await beat(); } while (s.members.length < 2);
  s = (await rpc('set_src', { p_token: me.token, p_src: { kind: 'live', ref: JSON.stringify({ m: 'pieces', k: 'x', d: 120 }), title: 'فلم التجربة' }, p_pos: 0 })).state;
  await rpc('wait_say', { p_token: me.token, p_src: s.src.id });
  const key = keyOf(me.channel, s.src.id);
  for (let i = 0; i < 5; i++) {
    execFileSync('ffmpeg', ['-y', '-loglevel', 'error', '-ss', String(i * LONG), '-t', String(LONG), '-i', arg, '-vf', 'scale=-2:360', '-c:v', 'libx264', '-preset', 'veryfast', '-pix_fmt', 'yuv420p', '-c:a', 'aac', `/tmp/s${i}.mp4`]);
    const c = createCipheriv('aes-256-gcm', key, iv(i)), sealed = Buffer.concat([c.update(readFileSync(`/tmp/s${i}.mp4`)), c.final(), c.getAuthTag()]);
    const { url } = await film({ op: 'pput', token: me.token, src: s.src.id, i });
    const r = await fetch(url, { method: 'PUT', headers: { 'Content-Type': 'application/octet-stream', 'x-upsert': 'true' }, body: sealed });
    await film({ op: 'pput', token: me.token, src: s.src.id, done: i });
    say(`piece ${i} up`, r.status);
  }
  for (let k = 0; k < 14; k++) { await sleep(3000); s = await beat(); say('phone wait:', s.members[1].wait, 'running:', s.running, 'pos:', s.pos.toFixed(1)); }
  say('pdrop', JSON.stringify(await film({ op: 'pdrop', token: me.token, src: s.src.id })));
  await rpc('leave_session', { p_token: me.token });
}
process.exit(0);
