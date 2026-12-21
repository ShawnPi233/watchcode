// Starting OpenCode on the PC from the watch.
//
// The gateway sits in front of `opencode serve`, so when that server is not running the watch is left with a gateway
// that answers and nothing behind it. This gives the workbench one button: it says whether OpenCode runs (and which
// version), and starts it with the same command the desktop would use — `opencode serve --service` — which registers
// itself in `service.json`, so everything else (the gateway's own upstream lookup, a later `opencode` in a terminal)
// finds it exactly as if it had been started by hand.
//
// Started detached on purpose: the gateway is a child of nothing that outlives the request, and OpenCode must still be
// there when this response has been read.
import { closeSync, existsSync, mkdirSync, openSync, readFileSync } from "node:fs"
import { homedir } from "node:os"
import { dirname, join } from "node:path"

const HOME = process.env.HOME ?? homedir()
// Where `opencode serve --service` leaves the port and password the gateway reads (main.ts uses the same path).
const CONFIG_JSON = process.env.OCW_OPENCODE_SERVICE ?? join(HOME, ".config/opencode/service.json")
// OpenCode 2.x also registers the running service here (url, pid, password). OCW_OPENCODE_REG points elsewhere, and an
// empty value reads no registration at all (a PC whose server runs outside this account's state folder).
const REG_JSON = process.env.OCW_OPENCODE_REG !== undefined
  ? String(process.env.OCW_OPENCODE_REG)
  : join(process.env.XDG_STATE_HOME ?? join(HOME, ".local/state"), "opencode/service.json")
// The port `serve --service` uses when nothing says otherwise; OCW_OPENCODE_PORT for a server someone runs elsewhere.
const DEFAULT_PORT = Number(process.env.OCW_OPENCODE_PORT ?? 0) || 49374
const START_TIMEOUT_MS = 30_000

const json = (body: unknown, status = 200) => new Response(JSON.stringify(body), { status, headers: { "content-type": "application/json; charset=utf-8", "cache-control": "no-store" } })

/** Localhost URLs to try, in the order they are most likely to be the live server. */
function candidates(): { url: string; password: string }[] {
  const out: { url: string; password: string }[] = []
  const add = (url: unknown, password: unknown) => {
    const u = String(url ?? "").replace(/\/+$/, "")
    if (!u || out.some((c) => c.url === u)) return
    out.push({ url: u, password: String(password ?? "") })
  }
  try {
    const cfg = JSON.parse(readFileSync(CONFIG_JSON, "utf8"))
    if (cfg?.port) add(`http://127.0.0.1:${Number(cfg.port)}`, cfg.password)
  } catch {}
  if (REG_JSON) try {
    const reg = JSON.parse(readFileSync(REG_JSON, "utf8"))
    if (reg?.url) add(reg.url, reg.password)
  } catch {}
  add(`http://127.0.0.1:${DEFAULT_PORT}`, "")
  return out
}

function authHeaders(password: string): Record<string, string> {
  if (!password) return {}
  return { authorization: "Basic " + Buffer.from(`opencode:${password}`).toString("base64") }
}

/** The running server's info, or null: a live port that is not OpenCode answers nothing usable here. */
async function info(): Promise<{ version: string; pid: number; url: string } | null> {
  for (const c of candidates()) {
    try {
      const res = await fetch(`${c.url}/api/info`, { headers: authHeaders(c.password), signal: AbortSignal.timeout(1500) })
      if (!res.ok) continue
      const body = (await res.json()) as any
      if (typeof body?.version !== "string" || typeof body?.pid !== "number") continue
      return { version: body.version, pid: body.pid, url: c.url }
    } catch {}
  }
  return null
}

/** The OpenCode program to start: what the installer would have found (the same order as scripts/install-pc.sh). */
function findOpencode(): string | undefined {
  const pinned = process.env.OCW_OPENCODE_BIN
  if (pinned && existsSync(pinned)) return pinned
  const which = Bun.which("opencode")
  if (which) return which
  for (const p of [join(HOME, ".local/bin/opencode"), join(HOME, ".opencode/bin/opencode")]) if (existsSync(p)) return p
  return undefined
}

/** Runs it the way a person at the desk would, with the gateway's own environment, and outlives this request. */
function spawnService(bin: string): { ok: boolean; detail: string } {
  const log = join(process.env.XDG_STATE_HOME ?? join(HOME, ".local/state"), "opencode-watch", "opencode-serve.log")
  try {
    // The gateway's own state folder usually exists already; a fresh install may not have it yet.
    mkdirSync(dirname(log), { recursive: true, mode: 0o700 })
    const fd = openSync(log, "a")
    // Spawned straight (no shell in between, so nothing of its quoting can go wrong), in a session of its own
    // (`setsid`): a server started from a watch must not be taken down with the gateway or a closed terminal.
    let p
    try {
      p = Bun.spawn(["setsid", bin, "serve", "--service"], { stdout: fd, stderr: fd, stdin: "ignore", cwd: HOME })
    } catch {
      // No setsid (a small system): the child still gets no controlling terminal through this spawn.
      p = Bun.spawn([bin, "serve", "--service"], { stdout: fd, stderr: fd, stdin: "ignore", cwd: HOME })
    }
    try { closeSync(fd) } catch {}
    p.unref()
    console.log(new Date().toISOString(), "opencode serve started", { bin, pid: p.pid })
    return { ok: true, detail: "" }
  } catch (err) {
    return { ok: false, detail: String(err) }
  }
}

async function waitUntilUp(): Promise<{ up: boolean; waited: number; version: string }> {
  const started = Date.now()
  while (Date.now() - started < START_TIMEOUT_MS) {
    const i = await info()
    if (i) return { up: true, waited: Date.now() - started, version: i.version }
    await Bun.sleep(500)
  }
  return { up: false, waited: Date.now() - started, version: "" }
}

/**
 * /watch/opencode: GET says whether OpenCode runs; POST { action: "start" } starts it and waits for it to answer.
 * Behind the approved-device check in main.ts, as the rest of /watch/*.
 */
export async function opencodeRoute(path: string, req: Request): Promise<Response | undefined> {
  if (path !== "/watch/opencode") return undefined
  const bin = findOpencode()
  if (req.method === "GET") {
    const i = await info()
    return json({ running: i !== null, version: i?.version ?? "", pid: i?.pid ?? 0, url: i?.url ?? "", startable: !!bin, bin: bin ?? "" })
  }
  if (req.method !== "POST") return json({ error: "method_not_allowed" }, 405)
  let body: any
  try {
    body = await req.json()
  } catch {
    return json({ error: "invalid" }, 400)
  }
  const action = String(body?.action ?? "")
  if (action !== "start") return json({ error: "invalid_action" }, 400)
  const already = await info()
  if (already) return json({ started: false, already: true, running: true, version: already.version, pid: already.pid, waited: 0 })
  if (!bin) return json({ started: false, running: false, waited: 0, detail: "OpenCode is not installed on this PC" }, 501)
  const spawn = spawnService(bin)
  if (!spawn.ok) return json({ started: false, running: false, waited: 0, detail: spawn.detail }, 502)
  const waited = await waitUntilUp()
  const now = waited.up ? await info() : null
  console.log(new Date().toISOString(), "opencode start from watch", { ok: waited.up, ms: waited.waited, bin })
  if (!waited.up) return json({ started: true, running: false, waited: waited.waited, detail: "OpenCode was started but did not answer in time" }, 502)
  return json({ started: true, running: true, version: now?.version ?? waited.version, pid: now?.pid ?? 0, waited: waited.waited })
}
