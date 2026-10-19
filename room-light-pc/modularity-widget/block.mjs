const { on, show, log, settings } = await import(process.env.MODULARITY_KIT);

// Room Light: a self-made block whose page controls the Bluetooth room light.
// It forwards everything to the Room Light PC helper on this computer
// (127.0.0.1:8766), which talks to the Room Light app on the phone over Tailscale.
// While the page is open it asks the helper every few seconds and shows the state live.
import http from "node:http";

const PORT = Number(settings.helperPort) || 8766;
const HELPER_DOWN = "The Room Light helper on this PC is not running";
const POLL_MS = 3000;
const WATCH_MS = 20000;   // keeps polling this long after the page last asked

function helper(method, path, body, timeoutMs = 9000) {
  return new Promise((resolve) => {
    const data = body == null ? null : Buffer.from(JSON.stringify(body));
    const req = http.request({
      host: "127.0.0.1", port: PORT, path, method, timeout: timeoutMs,
      headers: data ? { "content-type": "application/json", "content-length": data.length } : {},
    }, (res) => {
      let raw = "";
      res.setEncoding("utf8");
      res.on("data", (c) => { raw += c; });
      res.on("end", () => {
        try { resolve(JSON.parse(raw)); } catch { resolve({ ok: false, error: HELPER_DOWN }); }
      });
    });
    req.on("timeout", () => req.destroy(new Error("timeout")));
    req.on("error", () => resolve({ ok: false, helperDown: true, error: HELPER_DOWN }));
    if (data) req.write(data);
    req.end();
  });
}

let watchUntil = 0;
let timer = null;
let last = null;

function publish(s) {
  if (!s || s.state === undefined && !s.helperDown && s.configured === undefined) return;
  last = { ok: !!s.ok, configured: !!s.configured, error: s.error ?? null, state: s.state ?? (last && last.state) ?? null,
           phone: s.phone ?? null, at: Date.now() };
  show(last);
}

async function tick() {
  timer = null;
  if (Date.now() > watchUntil) return;
  publish(await helper("GET", "/state?watch=1"));
  if (!timer) timer = setTimeout(tick, POLL_MS);
}

function watch() {
  watchUntil = Date.now() + WATCH_MS;
  if (!timer) timer = setTimeout(tick, POLL_MS);
}

const COMMANDS = {
  power: (p) => ["/power", { on: !!p.on }],
  brightness: (p) => ["/brightness", { level: Math.round(Number(p.level)) }],
  color: (p) => ["/color", { hex: String(p.hex || "") }],
  white: (p) => ["/white", { id: String(p.id || "") }],
};

on("call", async (payload) => {
  const p = payload && typeof payload === "object" ? payload : {};
  const what = String(p.do || "state");
  if (what === "state") {
    watch();
    const s = await helper("GET", "/state?watch=1");
    publish(s);
    return s;
  }
  if (what === "favorites") return helper("GET", "/favorites" + (p.fresh ? "?fresh=1" : ""));
  if (what === "setup-info") return helper("GET", "/setup");
  if (what === "setup") {
    const r = await helper("POST", "/setup", { address: p.address, code: p.code, name: p.name }, 20000);
    if (r.ok) { log("Room light: connected to the phone"); publish(r); }
    return r;
  }
  if (COMMANDS[what]) {
    watch();
    const [path, body] = COMMANDS[what](p);
    const r = await helper("POST", path, body, 12000);
    publish(r);
    return r;
  }
  return { ok: false, error: `Unknown request: ${what}` };
});
