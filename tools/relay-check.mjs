// Does the relay work? Tries each of its addresses on its own, with every direct way forbidden. Prints addresses and results, never the login.
import http from 'node:http';
import { readFileSync, mkdtempSync } from 'node:fs';
import { spawn } from 'node:child_process';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
const gradle = readFileSync(new URL('../app/build.gradle.kts', import.meta.url), 'utf8');
const URL_ = gradle.match(/https:\/\/[a-z]+\.supabase\.co/)[0], KEY = gradle.match(/sb_publishable_[\w-]+/)[0];
const rpc = async (f, a) => (await fetch(`${URL_}/rest/v1/rpc/${f}`, { method: 'POST', headers: { apikey: KEY, 'Content-Type': 'application/json' }, body: JSON.stringify(a) })).json();
const me = await rpc('create_session', { p_name: 'relay' });
const { servers } = await rpc('ice_servers', { p_token: me.token });
await rpc('leave_session', { p_token: me.token });
const list = servers.flatMap(s => [s.urls].flat().filter(u => u.startsWith('turn')).map(urls => ({ urls, username: s.username, credential: s.credential })));
if (!list.length) { console.log('relay: none set'); process.exit(0); }
const page = `<script>(async()=>{for(const s of ${JSON.stringify(list)}){const t=performance.now(),c={iceServers:[s],iceTransportPolicy:'relay'},a=new RTCPeerConnection(c),b=new RTCPeerConnection(c);let err='';
a.onicecandidateerror=e=>err=e.errorCode+' '+e.errorText;a.onicecandidate=e=>e.candidate&&b.addIceCandidate(e.candidate);b.onicecandidate=e=>e.candidate&&a.addIceCandidate(e.candidate);
const d=a.createDataChannel('x'),open=new Promise(r=>d.onopen=()=>r(true));await a.setLocalDescription();await b.setRemoteDescription(a.localDescription);await b.setLocalDescription();await a.setRemoteDescription(b.localDescription);
const ok=await Promise.race([open,new Promise(r=>setTimeout(()=>r(false),12000))]);await fetch('/log',{method:'POST',body:(ok?'ok   ':'FAIL ')+s.urls+' '+Math.round(performance.now()-t)+' ms '+(ok?'':err)});a.close();b.close()}await fetch('/log',{method:'POST',body:'done'})})()</script>`;
let chrome;
const server = http.createServer((q, r) => {
  if (q.url !== '/log') { r.setHeader('Content-Type', 'text/html'); return r.end(page); }
  let b = ''; q.on('data', d => b += d).on('end', () => { r.end(); console.log('relay: ' + b); if (b === 'done') { chrome.kill(); process.exit(0); } });
}).listen(0, '127.0.0.1', () => {
  chrome = spawn('google-chrome', ['--headless=new', '--no-sandbox', '--disable-gpu', `--user-data-dir=${mkdtempSync(join(tmpdir(), 'relay-'))}`, `http://127.0.0.1:${server.address().port}/`], { stdio: 'ignore' });
});
setTimeout(() => { console.log('relay: gave up'); process.exit(0); }, 150_000);
