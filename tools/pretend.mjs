// A pretend second person for the phone check: joins with the code, talks, answers, sends a heart, and stays a minute.
import { readFileSync } from 'node:fs';
const gradle = readFileSync(new URL('../app/build.gradle.kts', import.meta.url), 'utf8');
const url = process.env.SB_URL || gradle.match(/https:\/\/[a-z]+\.supabase\.co/)[0];
const key = process.env.SB_KEY || gradle.match(/sb_publishable_[\w-]+/)[0];
const rpc = async (f, a) => (await fetch(`${url}/rest/v1/rpc/${f}`, { method: 'POST', headers: { apikey: key, 'Content-Type': 'application/json' }, body: JSON.stringify(a) })).json();
const sleep = ms => new Promise(r => setTimeout(r, ms));
const s = await rpc('join_session', { p_code: process.argv[2], p_name: 'محمد' });
if (!s.token) { console.log('pretend: could not join', process.argv[2], JSON.stringify(s)); process.exit(0); }
const say = async (body, re) => { const cid = crypto.randomUUID(); await rpc('tell', { p_token: s.token, p_cid: cid, p_body: body, p_re: re ?? null }); return cid; };
const first = await say('أهلاً، القهوة جاهزة؟');
await say('نحضر الفلم القلتي عليه أمبارح، ولا الحلقة الجديدة الأول؟');
await say('ولو جعانة في إندومي', first);
await say('\u2764\uFE0F', first);
await say('\u2764\uFE0F');
for (let i = 0; i < 25; i++) { await rpc('beat', { p_token: s.token, p_since: 0 }); await sleep(3000); }
await rpc('leave_session', { p_token: s.token });
