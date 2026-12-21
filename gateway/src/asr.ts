import { join } from 'node:path'
import { spawn } from 'node:child_process'
import { createInterface } from 'node:readline'

let busy = false
let worker: ReturnType<typeof start> | undefined

function start() {
  const child = spawn(process.env.OCW_PYTHON ?? '/usr/bin/python3', ['-I', join(import.meta.dir, 'asr.py')], { stdio: ['pipe', 'pipe', 'ignore'] })
  const lines = createInterface({ input: child.stdout })
  let idle: ReturnType<typeof setTimeout> | undefined
  let uses = 0
  let pending: ((text: string | null) => void) | undefined
  function stop() {
    clearTimeout(idle)
    if (worker?.stop === stop) worker = undefined
    if (child.exitCode === null && !child.killed) child.kill('SIGKILL')
    pending?.(null)
  }
  child.once('exit', stop)
  child.once('error', stop)
  child.stdin.on('error', stop)
  lines.on('line', line => {
    try {
      const text = JSON.parse(line)
      if (typeof text === 'string' && pending) return pending(text)
    } catch {}
    stop()
  })
  function run(pcm: ArrayBuffer) {
    clearTimeout(idle)
    return new Promise<string | null>(resolve => {
      const timeout = setTimeout(stop, 39000)
      pending = text => {
        pending = undefined
        clearTimeout(timeout)
        if (text !== null) idle = setTimeout(stop, ++uses === 1 ? 300_000 : 900_000)
        resolve(text)
      }
      const header = Buffer.alloc(4)
      header.writeUInt32LE(pcm.byteLength)
      try { child.stdin.write(Buffer.concat([header, Buffer.from(pcm)])) } catch { stop() }
    })
  }
  return { run, stop }
}

export async function transcribe(req: Request): Promise<Response> {
  if (busy) return new Response(null, { status: 429 })
  const size = Number(req.headers.get('content-length'))
  if (!Number.isInteger(size) || size < 9600 || size > 640000 || size % 2) return new Response(null, { status: 400 })
  const pcm = await req.arrayBuffer()
  if (pcm.byteLength !== size) return new Response(null, { status: 400 })
  if (!new Int16Array(pcm).some(sample => Math.abs(sample) >= 99)) return new Response('')
  if (busy) return new Response(null, { status: 429 })
  busy = true
  try {
    worker ??= start()
    const text = await worker.run(pcm)
    if (text === null) return new Response(null, { status: 503 })
    return new Response(text, { headers: { 'Cache-Control': 'no-store', 'Content-Type': 'text/plain; charset=utf-8' } })
  } finally { busy = false }
}
