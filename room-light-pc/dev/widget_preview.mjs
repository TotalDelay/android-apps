// Shows the Modularity widget page outside the app, for testing.
// Serves the page the way the app does (/ui/block-page.js, /theme, /blocks/.../call,
// /shown, /events) and runs block.mjs with the app's real block kit.
//
//   node dev/widget_preview.mjs [--port 18790] [--helper-port 8766]
//   then open http://127.0.0.1:18790/blocks/dev/room-light/page/index.html
import http from "node:http";
import { spawn } from "node:child_process";
import { createInterface } from "node:readline";
import { readFileSync, existsSync } from "node:fs";
import { join, dirname, normalize, extname } from "node:path";
import { homedir } from "node:os";
import { fileURLToPath } from "node:url";

const args = process.argv.slice(2);
const arg = (name, def) => { const i = args.indexOf(name); return i >= 0 ? args[i + 1] : def; };
const PORT = Number(arg("--port", 18790));
const HELPER_PORT = Number(arg("--helper-port", 8766));
const APP = process.env.MODULARITY_APP || join(homedir(), "Modularity", "app");
const HERE = dirname(fileURLToPath(import.meta.url));
const WIDGET = join(HERE, "..", "modularity-widget");
const THEME = join(homedir(), ".local/state/omarchy/current/theme/colors.toml");

// ---- the block, run with the app's kit ----
const child = spawn(process.execPath, [join(WIDGET, "block.mjs")], {
  env: { ...process.env, MODULARITY_KIT: join(APP, "engine", "block-kit.mjs"),
         MODULARITY_SETTINGS: JSON.stringify({ helperPort: HELPER_PORT }),
         MODULARITY_BLOCK_DATA: "/tmp/room-light-preview", MODULARITY_ENV: "dev", MODULARITY_BLOCK: "room-light" },
  stdio: ["pipe", "pipe", "inherit"],
});
let n = 0;
const pending = new Map();
let lastShown = null;
const listeners = new Set();
createInterface({ input: child.stdout }).on("line", (line) => {
  let m; try { m = JSON.parse(line); } catch { return; }
  if (m.reply != null) { const w = pending.get(m.reply); pending.delete(m.reply); if (w) w(m); return; }
  if (m.type === "show") {
    lastShown = m.data;
    const ev = `data: ${JSON.stringify({ type: "block.show", env: "dev", module: "room-light", data: m.data })}\n\n`;
    for (const res of listeners) res.write(ev);
  } else if (m.type === "log") console.error("block log:", m.text);
});
const callBlock = (payload) => new Promise((res) => { const id = ++n; pending.set(id, res); child.stdin.write(JSON.stringify({ id, type: "call", payload }) + "\n"); });

function theme() {
  const out = {};
  if (!existsSync(THEME)) return out;
  for (const line of readFileSync(THEME, "utf8").split("\n")) {
    const m = /^\s*([a-z_]+)\s*=\s*"([^"]+)"/.exec(line);
    if (m) out[m[1]] = m[2];
  }
  return out;
}

const TYPES = { ".html": "text/html", ".js": "text/javascript", ".css": "text/css", ".woff2": "font/woff2", ".ttf": "font/ttf" };
function file(res, path) {
  if (!existsSync(path)) { res.writeHead(404); return res.end("not found"); }
  res.writeHead(200, { "content-type": TYPES[extname(path)] || "application/octet-stream" });
  res.end(readFileSync(path));
}

http.createServer((req, res) => {
  const url = new URL(req.url, "http://x");
  const p = url.pathname;
  if (p === "/" || p === "/frames") {
    // the page in a few widget-sized frames, like on an environment's screen
    const src = "/blocks/dev/room-light/page/index.html";
    res.writeHead(200, { "content-type": "text/html" });
    return res.end(`<!doctype html><body style="margin:0;background:#090909;display:flex;gap:24px;padding:24px;align-items:flex-start;font:12px sans-serif;color:#555">
      ${[[300, 250], [380, 270], [480, 300]].map(([w, h]) => `<div><div>${w} x ${h}</div><iframe src="${src}" style="width:${w}px;height:${h}px;border:1px solid #333"></iframe></div>`).join("")}</body>`);
  }
  if (p === "/theme") { res.writeHead(200, { "content-type": "application/json" }); return res.end(JSON.stringify(theme())); }
  if (p.startsWith("/ui/")) return file(res, join(APP, normalize(p).replace(/^\/+/, "")));
  if (p === "/events") {
    res.writeHead(200, { "content-type": "text/event-stream", "cache-control": "no-store" });
    listeners.add(res);
    req.on("close", () => listeners.delete(res));
    return;
  }
  const base = "/blocks/dev/room-light";
  if (p === `${base}/shown`) { res.writeHead(200, { "content-type": "application/json" }); return res.end(JSON.stringify({ data: lastShown })); }
  if (p === `${base}/call` && req.method === "POST") {
    let body = "";
    req.on("data", (c) => { body += c; });
    req.on("end", async () => {
      const m = await callBlock(JSON.parse(body || "{}").data);
      res.writeHead(m.error ? 500 : 200, { "content-type": "application/json" });
      res.end(JSON.stringify(m.error ? { error: m.error } : { result: m.result }));
    });
    return;
  }
  if (p.startsWith(`${base}/page/`)) {
    const rel = normalize(p.slice(`${base}/page/`.length)).replace(/^(\.\.[/\\])+/, "");
    return file(res, join(WIDGET, "widget", rel || "index.html"));
  }
  res.writeHead(404); res.end("not found");
}).listen(PORT, "127.0.0.1", () => console.error(`widget preview on http://127.0.0.1:${PORT}${"/blocks/dev/room-light/page/index.html"}`));
