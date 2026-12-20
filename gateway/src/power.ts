// Power for the PC the watch talks to: lock its screen, shut it down.
//
// The gateway runs where the wearer sits, so it can use each platform's own call, made as that logged-in user:
//
//   Windows (WSL)  rundll32.exe user32.dll,LockWorkStation        (the API behind Win+L, no administrator rights)
//                  shutdown.exe /s /t 0                          (the interactive user holds SeShutdownPrivilege)
//   macOS          CGSession -suspend                             (the login window, as the user menu does)
//                  osascript: tell System Events to shut down    (each app asked to save, as the Apple menu does)
//   Linux          loginctl lock-sessions                         (the session's own locker)
//                  systemctl poweroff                            (polkit decides; the seat usually may)
//
// Deliberately no countdown on Windows: `shutdown /?` says a timeout above 0 turns /f on by itself, which closes
// programs without letting them ask about unsaved work. The deliberate second step is the watch's own confirmation
// screen; every platform is then left free to ask each program to save.
import { existsSync } from "node:fs"

const WIN_DIR = process.env.OCW_WIN_DIR || "/mnt/c/Windows/System32"
// Detection is by what is on the machine (a WSL distro has the Windows drive mounted; plain Linux and macOS do not).
// OCW_POWER_PLATFORM pins it, for a system where detection is wrong or for testing a branch elsewhere.
const PIN = (process.env.OCW_POWER_PLATFORM ?? "").toLowerCase()
const WINDOWS = PIN ? PIN === "windows" : existsSync(`${WIN_DIR}/shutdown.exe`)
const MAC = PIN ? PIN === "macos" : process.platform === "darwin"
const LOCK_EXE = `${WIN_DIR}/rundll32.exe`
const SHUTDOWN_EXE = `${WIN_DIR}/shutdown.exe`
// The user menu's own "Lock Screen" helper (present since 10.6 and still on current macOS).
const CG_SESSION = "/System/Library/CoreServices/Menu Extras/User.menu/Contents/Resources/CGSession"

const json = (body: unknown, status = 200) => new Response(JSON.stringify(body), { status, headers: { "content-type": "application/json; charset=utf-8", "cache-control": "no-store" } })

async function run(cmd: string[], timeoutMs = 10_000): Promise<{ ok: boolean; out: string; code: number; timedOut?: boolean }> {
  try {
    const p = Bun.spawn(cmd, { stdout: "pipe", stderr: "pipe", stdin: "ignore" })
    let timedOut = false
    const timer = setTimeout(() => { timedOut = true; p.kill() }, timeoutMs)
    const [out, err] = await Promise.all([new Response(p.stdout).text(), new Response(p.stderr).text()])
    const code = await p.exited
    clearTimeout(timer)
    return { ok: code === 0 && !timedOut, out: (out + err).trim(), code, timedOut }
  } catch (err) {
    return { ok: false, out: String(err), code: -1 }
  }
}

function platform(): "windows" | "macos" | "linux" {
  return WINDOWS ? "windows" : MAC ? "macos" : "linux"
}

/** What this machine can do: the platform, and whether the program that does it is there. */
function capability() {
  if (WINDOWS) return { platform: platform(), lock: existsSync(LOCK_EXE), shutdown: existsSync(SHUTDOWN_EXE) }
  if (MAC) {
    const osascript = !!Bun.which("osascript")
    // Without CGSession (stripped systems) the AppleScript route can still lock, so either one will do.
    return { platform: platform(), lock: existsSync(CG_SESSION) || osascript, shutdown: osascript }
  }
  return { platform: platform(), lock: !!Bun.which("loginctl") || !!Bun.which("xdg-screensaver"), shutdown: !!Bun.which("systemctl") }
}

function clipped(text: string) {
  const one = text.replace(/\s+/g, " ").trim()
  return one.length > 400 ? one.slice(0, 400) + "…" : one
}

/** The AppleScript that presses the Apple menu's items: the same paths the person at the desk would take. */
function appleScript(key: string) {
  return run(["osascript", "-e", `tell application "System Events" to ${key}`], 15_000)
}

async function act(action: string): Promise<{ ok: boolean; out: string }> {
  if (action === "lock") {
    if (WINDOWS) {
      const r = await run([LOCK_EXE, "user32.dll,LockWorkStation"])
      return { ok: r.ok, out: clipped(r.out) }
    }
    if (MAC) {
      // CGSession needs no permission and goes straight to the login window; the keystroke needs Accessibility.
      if (existsSync(CG_SESSION)) {
        const r = await run([CG_SESSION, "-suspend"])
        if (r.ok) return { ok: true, out: "" }
      }
      const r = await run(["osascript", "-e", `tell application "System Events" to keystroke "q" using {control down, command down}`], 10_000)
      return { ok: r.ok, out: clipped(r.out) }
    }
    // A desktop session's own locker; xdg-screensaver covers the ones logind does not know about.
    const r = await run(["loginctl", "lock-sessions"])
    if (r.ok || !Bun.which("xdg-screensaver")) return { ok: r.ok, out: clipped(r.out) }
    const x = await run(["xdg-screensaver", "lock"])
    return { ok: x.ok, out: clipped(x.out || r.out) }
  }
  if (action === "shutdown") {
    if (WINDOWS) {
      const r = await run([SHUTDOWN_EXE, "/s", "/t", "0"], 15_000)
      return { ok: r.ok, out: clipped(r.out) }
    }
    if (MAC) {
      // "Shut down" from System Events: apps are asked to quit and may show their save sheets. "shutdown -h now"
      // through sudo would be silent and would not ask; it is only the fallback when macOS has no such permission.
      const r = await appleScript("shut down")
      if (r.ok) return { ok: true, out: "" }
      if (/not allowed|assistive|authoris|authoriz/i.test(r.out)) {
        const s = await run(["sudo", "-n", "/sbin/shutdown", "-h", "now"], 15_000)
        return { ok: s.ok, out: clipped(s.out || r.out) }
      }
      return { ok: false, out: clipped(r.out) }
    }
    const r = await run(["systemctl", "poweroff"], 15_000)
    return { ok: r.ok, out: clipped(r.out) }
  }
  // Taking a shutdown back: only Windows schedules one with a countdown, so only there is there anything to cancel.
  if (action === "cancel") {
    if (!WINDOWS) return { ok: false, out: "nothing scheduled by this gateway" }
    const r = await run([SHUTDOWN_EXE, "/a"], 10_000)
    return { ok: r.ok, out: clipped(r.out) }
  }
  return { ok: false, out: "unknown action" }
}

/**
 * /watch/power: GET says what this PC can do; POST { action: "lock" | "shutdown" | "cancel" } does it. Reached only
 * with an approved device (the caller sits behind that check in main.ts), so no extra guard is needed here.
 */
export async function powerRoute(path: string, req: Request): Promise<Response | undefined> {
  if (path !== "/watch/power") return undefined
  if (req.method === "GET") return json({ ...capability(), host: process.env.WSL_DISTRO_NAME ? "wsl" : platform() })
  if (req.method !== "POST") return json({ error: "method_not_allowed" }, 405)
  let body: any
  try {
    body = await req.json()
  } catch {
    return json({ error: "invalid" }, 400)
  }
  const action = String(body?.action ?? "")
  if (!["lock", "shutdown", "cancel"].includes(action)) return json({ error: "invalid_action" }, 400)
  const cap = capability()
  if ((action === "lock" && !cap.lock) || (action === "shutdown" && !cap.shutdown)) return json({ error: "unsupported" }, 501)
  const started = Date.now()
  const r = await act(action)
  console.log(new Date().toISOString(), "power from watch", { action, platform: cap.platform, ok: r.ok, ms: Date.now() - started })
  return json({ action, ok: r.ok, detail: r.out }, r.ok ? 200 : 502)
}
