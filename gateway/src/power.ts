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
const PS_EXE = `${WIN_DIR}/WindowsPowerShell/v1.0/powershell.exe`
const powershell = () => (existsSync(PS_EXE) ? PS_EXE : Bun.which("powershell.exe"))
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
  if (WINDOWS) return { platform: platform(), lock: existsSync(LOCK_EXE), unlock: !!powershell(), shutdown: existsSync(SHUTDOWN_EXE) }
  if (MAC) {
    const osascript = !!Bun.which("osascript")
    // Without CGSession (stripped systems) the AppleScript route can still lock, so either one will do.
    return { platform: platform(), lock: existsSync(CG_SESSION) || osascript, unlock: !!Bun.which("caffeinate"), shutdown: osascript }
  }
  return { platform: platform(), lock: !!Bun.which("loginctl") || !!Bun.which("xdg-screensaver"), unlock: !!Bun.which("loginctl"), shutdown: !!Bun.which("systemctl") }
}

/** Whether the console screen is currently locked. Undefined when this platform cannot tell. */
async function isLocked(): Promise<boolean | undefined> {
  if (MAC) {
    const r = await run(["/usr/sbin/ioreg", "-n", "Root", "-d1"], 3000)
    if (r.ok && /"IOConsoleLocked"\s*=\s*Yes/.test(r.out)) return true
    if (r.ok && /"IOConsoleLocked"\s*=\s*No/.test(r.out)) return false
    return undefined
  }
  if (WINDOWS) {
    const ps = powershell()
    if (!ps) return undefined
    // LogonUI.exe runs while Windows shows the lock screen or sign-in screen.
    const r = await run([ps, "-NoProfile", "-NonInteractive", "-Command", "if (Get-Process LogonUI -ErrorAction SilentlyContinue) { 'yes' } else { 'no' }"], 5000)
    if (r.ok && /\byes\b/i.test(r.out)) return true
    if (r.ok && /\bno\b/i.test(r.out)) return false
    return undefined
  }
  // Linux: systemd-logind's LockedHint on the active user session (GNOME/KDE and other logind-aware lockers).
  if (!Bun.which("loginctl")) return undefined
  const ids: string[] = []
  if (process.env.XDG_SESSION_ID) ids.push(process.env.XDG_SESSION_ID)
  const list = await run(["loginctl", "list-sessions", "--no-legend"], 3000)
  if (list.ok) {
    for (const line of list.out.split("\n")) {
      const id = line.trim().split(/\s+/)[0]
      if (id && !ids.includes(id)) ids.push(id)
    }
  }
  let known = false
  for (const id of ids.slice(0, 12)) {
    const r = await run(["loginctl", "show-session", id, "-p", "LockedHint", "-p", "Active", "-p", "Class"], 2000)
    if (!r.ok) continue
    const prop = (k: string) => (r.out.match(new RegExp(`^${k}=(.*)$`, "m"))?.[1] ?? "").trim()
    if (prop("Class") !== "user" || prop("Active") !== "yes") continue
    const hint = prop("LockedHint")
    if (hint === "yes") return true
    if (hint === "no") known = true
  }
  return known ? false : undefined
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
      // macOS 15+ removed CGSession. With the lock delay set to "immediately", display sleep locks without any TCC permission.
      const sl = await run(["/usr/sbin/sysadminctl", "-screenLock", "status"])
      if (/screenLock delay is (immediate|0 seconds)/i.test(sl.out)) {
        const r = await run(["/usr/bin/pmset", "displaysleepnow"])
        if (r.ok) return { ok: true, out: "" }
      }
      const r = await run(["osascript", "-e", `tell application "System Events" to keystroke "q" using {control down, command down}`], 10_000)
      if (r.ok) return { ok: true, out: "" }
      return { ok: false, out: clipped(r.out || sl.out || "macOS lock failed: set Lock Screen > Require password to Immediately (or grant Accessibility to bun)") }
    }
    // A desktop session's own locker; xdg-screensaver covers the ones logind does not know about.
    const r = await run(["loginctl", "lock-sessions"])
    if (r.ok || !Bun.which("xdg-screensaver")) return { ok: r.ok, out: clipped(r.out) }
    const x = await run(["xdg-screensaver", "lock"])
    return { ok: x.ok, out: clipped(x.out || r.out) }
  }
  if (action === "unlock") {
    if (MAC) {
      // Wake the display to the lock screen / password prompt. macOS does not let a background process type the
      // login password without Accessibility; signing in stays on the Mac itself.
      const r = await run(["/usr/bin/caffeinate", "-u", "-t", "1"], 5000)
      return { ok: r.ok, out: r.ok ? "display woken; enter the password on the Mac" : clipped(r.out) }
    }
    if (WINDOWS) {
      // Wake the display to the Windows lock screen; Windows requires the user's PIN/password to sign in.
      const ps = powershell()
      if (!ps) return { ok: false, out: "PowerShell is not available" }
      const script = "Add-Type -Namespace Ocw -Name Native -MemberDefinition '[DllImport(\"user32.dll\")] public static extern uint SetThreadExecutionState(uint e);'; [Ocw.Native]::SetThreadExecutionState(2) | Out-Null; [Ocw.Native]::SetThreadExecutionState(0x80000000) | Out-Null"
      const r = await run([ps, "-NoProfile", "-NonInteractive", "-Command", script], 10_000)
      return { ok: r.ok, out: r.ok ? "display woken; sign in on the PC" : clipped(r.out) }
    }
    if (Bun.which("loginctl")) {
      // Linux sessions unlocked by logind (polkit decides whether this user may unlock).
      const r = process.env.XDG_SESSION_ID
        ? await run(["loginctl", "unlock-session", process.env.XDG_SESSION_ID], 10_000)
        : await run(["loginctl", "unlock-sessions"], 10_000)
      return { ok: r.ok, out: clipped(r.out) }
    }
    return { ok: false, out: "unlock is not supported on this platform" }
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
 * /watch/power: GET says what this PC can do and whether it is locked; POST { action: "lock" | "unlock" | "shutdown" | "cancel" } does it. Reached only
 * with an approved device (the caller sits behind that check in main.ts), so no extra guard is needed here.
 */
export async function powerRoute(path: string, req: Request): Promise<Response | undefined> {
  if (path !== "/watch/power") return undefined
  if (req.method === "GET") return json({ ...capability(), locked: (await isLocked()) ?? false, host: process.env.WSL_DISTRO_NAME ? "wsl" : platform() })
  if (req.method !== "POST") return json({ error: "method_not_allowed" }, 405)
  let body: any
  try {
    body = await req.json()
  } catch {
    return json({ error: "invalid" }, 400)
  }
  const action = String(body?.action ?? "")
  if (!["lock", "unlock", "shutdown", "cancel"].includes(action)) return json({ error: "invalid_action" }, 400)
  const cap = capability()
  if ((action === "lock" && !cap.lock) || (action === "unlock" && !cap.unlock) || (action === "shutdown" && !cap.shutdown)) return json({ error: "unsupported" }, 501)
  const started = Date.now()
  const r = await act(action)
  console.log(new Date().toISOString(), "power from watch", { action, platform: cap.platform, ok: r.ok, ms: Date.now() - started })
  return json({ action, ok: r.ok, detail: r.out }, r.ok ? 200 : 502)
}
