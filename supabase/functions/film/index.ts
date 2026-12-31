// Hands out short-lived storage links for film parts, to members of the session only.
// Callers prove who they are with the member token; no JWT is involved.
import { createClient } from "jsr:@supabase/supabase-js@2";

const db = createClient(
  Deno.env.get("SUPABASE_URL")!,
  Deno.env.get("SUPABASE_SERVICE_ROLE_KEY")!,
  { auth: { persistSession: false } },
);
const films = db.storage.from("films");

const BATCH = 4;
const MAX_WAITING = 400; // parts stored but not yet downloaded (400 x 2 MB = 800 MB of the free 1 GB)

const reply = (body: unknown, status = 200) =>
  new Response(JSON.stringify(body), { status, headers: { "Content-Type": "application/json" } });

async function call(fn: string, args: Record<string, unknown> = {}) {
  const { data, error } = await db.rpc(fn, args);
  if (error) throw new Error(`${fn}: ${error.message}`);
  return data;
}

async function removeParts(film: string, from: number, to: number) {
  for (let i = from; i < to; i += 100) {
    const paths = Array.from({ length: Math.min(100, to - i) }, (_, k) => `${film}/${i + k}`);
    const { error } = await films.remove(paths);
    if (error) throw new Error(`remove: ${error.message}`);
  }
}

const int = (v: unknown) => (Number.isInteger(v) && (v as number) >= 0 ? (v as number) : 0);

Deno.serve(async (req) => {
  try {
    if (req.method !== "POST") return reply({ error: "method" }, 405);
    const b = await req.json();

    if (b.op === "sweep") {
      const old = await call("sweep_list");
      for (const f of old) {
        await removeParts(f.id, 0, f.parts);
        await call("sweep_done", { p_film: f.id });
      }
      const pieces: string[] = await call("piece_sweep");
      for (let i = 0; i < pieces.length; i += 100) await films.remove(pieces.slice(i, i + 100));
      return reply({ swept: old.length, pieces: pieces.length });
    }

    if (b.op === "drop") {
      const f = await call("film_drop", { p_token: b.token, p_film: b.film });
      if (f.error) return reply(f, 404);
      await removeParts(b.film, 0, f.parts);
      return reply({});
    }

    // A film sent in short pieces while it plays. "pput" also reports the piece that has just arrived in [done].
    if (b.op === "pput" || b.op === "pget") {
      const put = b.op === "pput";
      const f = await call("piece_step", {
        p_token: b.token, p_src: b.src, p_done: put && Number.isInteger(b.done) ? b.done : null,
        p_from: put ? 0 : int(b.from), p_n: put ? 0 : int(b.n),
      });
      if (f.error) return reply(f, 404);
      if (f.owner !== put) return reply({ error: "side" }, 403);
      if (put) {
        if (!Number.isInteger(b.i)) return reply({});
        if (f.count > 200) return reply({ error: "full" }, 409);
        const { data, error } = await films.createSignedUploadUrl(`${b.src}/p${int(b.i)}`, { upsert: true });
        if (error) throw new Error(`sign: ${error.message}`);
        return reply({ url: data.signedUrl });
      }
      if (f.have.length === 0) return reply({ urls: [] });
      const { data, error } = await films.createSignedUrls(f.have.map((i: number) => `${b.src}/p${i}`), 3600);
      if (error) throw new Error(`sign: ${error.message}`);
      return reply({ urls: data.map((d, k) => ({ part: f.have[k], url: d.signedUrl })).filter((u) => u.url) });
    }

    if (b.op === "pdrop") {
      const list = Array.isArray(b.list) ? b.list.filter((i: unknown) => Number.isInteger(i)) : null;
      const f = await call("piece_drop", { p_token: b.token, p_src: b.src, p_list: list });
      if (f.error) return reply(f, 404);
      const paths = f.gone.map((i: number) => `${b.src}/p${i}`);
      for (let i = 0; i < paths.length; i += 100) await films.remove(paths.slice(i, i + 100));
      return reply({ gone: paths.length });
    }

    if (b.op !== "put" && b.op !== "get") return reply({ error: "op" }, 400);
    const put = b.op === "put";
    const f = await call("film_step", {
      p_token: b.token, p_film: b.film,
      p_sent: put ? int(b.done) : 0, p_got: put ? 0 : int(b.done),
    });
    if (f.error) return reply(f, 404);
    if (f.owner !== put) return reply({ error: "side" }, 403);

    const from = put ? f.sent : f.got;
    const end = put ? Math.min(f.parts, f.got + MAX_WAITING) : f.sent;
    const to = Math.min(end, from + BATCH);
    const urls: { part: number; url: string }[] = [];

    if (put) {
      for (let i = from; i < to; i++) {
        const { data, error } = await films.createSignedUploadUrl(`${b.film}/${i}`, { upsert: true });
        if (error) throw new Error(`sign: ${error.message}`);
        urls.push({ part: i, url: data.signedUrl });
      }
    } else {
      if (f.got > f.was_got) await removeParts(b.film, f.was_got, f.got);
      if (to > from) {
        const paths = Array.from({ length: to - from }, (_, k) => `${b.film}/${from + k}`);
        const { data, error } = await films.createSignedUrls(paths, 7200);
        if (error) throw new Error(`sign: ${error.message}`);
        data.forEach((d, k) => d.signedUrl && urls.push({ part: from + k, url: d.signedUrl }));
      }
    }
    return reply({ parts: f.parts, sent: f.sent, got: f.got, urls });
  } catch (e) {
    console.error(e);
    return reply({ error: "server" }, 500);
  }
});

