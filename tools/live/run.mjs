// node run.mjs watch CODE | node run.mjs host     Runs peer.html in Chrome and prints what it reports.
// Lines that start with "ready for", and "code" and "take a picture" are what phone-check.sh waits for.
import http from 'node:http';
import { readFileSync, writeFileSync, mkdtempSync } from 'node:fs';
import { spawn } from 'node:child_process';
import { tmpdir } from 'node:os';
import { join, dirname } from 'node:path';
import { fileURLToPath } from 'node:url';

const [role, code = ''] = process.argv.slice(2);
const page = readFileSync(join(dirname(fileURLToPath(import.meta.url)), 'peer.html'));
let chrome;
const stop = n => { chrome?.kill(); setTimeout(() => process.exit(n), 500); };
const server = http.createServer((req, res) => {
  if (req.url !== '/log') { res.setHeader('Content-Type', 'text/html; charset=utf-8'); return res.end(page); }
  let body = '';
  req.on('data', d => body += d).on('end', () => {
    res.end();
    const { what, ...data } = JSON.parse(body);
    if (what === 'picture') { writeFileSync(`shots/${process.env.PREFIX || ''}${data.name}.jpg`, Buffer.from(data.data.split(',')[1], 'base64')); return; }
    console.log(`${what} ${JSON.stringify(data)}`);
    if (what === 'done') stop(0);
  });
}).listen(0, '127.0.0.1', () => {
  chrome = spawn(process.env.CHROME || 'google-chrome', [
    '--headless=new', '--no-sandbox', '--disable-gpu', '--autoplay-policy=no-user-gesture-required',
    '--disable-features=WebRtcHideLocalIpsWithMdns', `--user-data-dir=${mkdtempSync(join(tmpdir(), 'peer-'))}`,
    `http://127.0.0.1:${server.address().port}/?role=${role}&code=${code}${process.env.API ? '&api=' + process.env.API : ''}`,
  ], { stdio: 'ignore' });
  chrome.on('error', e => { console.log('chrome did not start ' + e.message); stop(1); });
});
setTimeout(() => { console.log('gave up after 6 minutes'); stop(1); }, 360_000);
