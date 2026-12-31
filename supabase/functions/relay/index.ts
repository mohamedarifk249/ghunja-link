// Copies the relay's address and login from the RELAY secret to where phones in a session can ask for it.
// RELAY is the "ICE servers" text as the provider's page gives it. Nothing secret is ever sent back:
// the answer only says which kinds of address were found.
import { createClient } from "jsr:@supabase/supabase-js@2";

const db = createClient(
  Deno.env.get("SUPABASE_URL")!,
  Deno.env.get("SUPABASE_SERVICE_ROLE_KEY")!,
  { auth: { persistSession: false } },
);
const STUN = [{ urls: "stun:stun.cloudflare.com:3478" }, { urls: "stun:stun.l.google.com:19302" }];

type Server = { urls: string | string[]; username?: string; credential?: string };

/** Reads JSON, or the same thing written the JavaScript way, with or without the words around it. */
function read(text: string): Server[] {
  const out: Server[] = [];
  for (const block of text.match(/\{[^{}]*\}/g) ?? []) {
    const field = (k: string) => block.match(new RegExp(`["']?${k}["']?\\s*:\\s*["']([^"']+)["']`))?.[1];
    const urls = [...block.matchAll(/(?:stun|turns?):[^"'\s,\]}]+/g)].map((m) => m[0]);
    if (urls.length) out.push({ urls, username: field("username"), credential: field("credential") });
  }
  return out;
}

Deno.serve(async () => {
  const reply = (b: unknown) => new Response(JSON.stringify(b), { headers: { "Content-Type": "application/json" } });
  const text = Deno.env.get("RELAY") ?? "";
  if (!text.trim()) return reply({ relay: "missing" });
  const all = read(text).filter((s) => [s.urls].flat().some((u) => u.startsWith("turn")) && s.username && s.credential);
  if (all.some((s) => /[<>]|password/i.test(s.credential!))) return reply({ relay: "the text still says <PASSWORD> instead of the real one" });
  if (all.length === 0) return reply({ relay: "unreadable", length: text.length, blocks: (text.match(/\{/g) ?? []).length });
  const { error } = await db.rpc("ice_set", { p_value: [...STUN, ...all] });
  if (error) { console.error(error); return reply({ relay: "not saved" }); }
  return reply({ relay: "ready", urls: all.flatMap((s) => [s.urls].flat()) });
});
