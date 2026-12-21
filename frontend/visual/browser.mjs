// A headless Edge or Chrome driven over the DevTools protocol. Set BROWSER to use another binary.
import {spawn} from 'node:child_process'
import {existsSync} from 'node:fs'
import {mkdtemp, readFile, rm} from 'node:fs/promises'
import {tmpdir} from 'node:os'
import {join} from 'node:path'

const CANDIDATES = [
    process.env.BROWSER,
    'C:/Program Files (x86)/Microsoft/Edge/Application/msedge.exe',
    'C:/Program Files/Google/Chrome/Application/chrome.exe',
    '/usr/bin/chromium',
    '/Applications/Google Chrome.app/Contents/MacOS/Google Chrome'
]

export const sleep = ms => new Promise(resolve => setTimeout(resolve, ms))

async function debuggerPort(profile) {
    for (let attempt = 0; attempt < 100; attempt++) {
        try {
            const text = await readFile(join(profile, 'DevToolsActivePort'), 'utf8')
            if (text.includes('\n')) return Number(text.split('\n')[0])
        } catch {
            // Not written yet.
        }
        await sleep(100)
    }
    throw new Error('The browser did not open its DevTools port')
}

export async function startBrowser() {
    const binary = CANDIDATES.find(path => path && existsSync(path))
    if (!binary) throw new Error('No Edge or Chrome found; set BROWSER')
    const profile = await mkdtemp(join(tmpdir(), 'latent-visual-'))
    const child = spawn(binary, ['--headless=new', '--remote-debugging-port=0', `--user-data-dir=${profile}`,
        '--no-first-run', '--hide-scrollbars', '--force-device-scale-factor=1', 'about:blank'], {stdio: 'ignore'})

    // A run that fails must not leave its browser behind.
    const kill = () => child.kill()
    process.once('exit', kill)
    const port = await debuggerPort(profile)
    const targets = await (await fetch(`http://127.0.0.1:${port}/json/list`)).json()
    const socket = new WebSocket(targets.find(t => t.type === 'page').webSocketDebuggerUrl)
    await new Promise((resolve, reject) => {
        socket.onopen = resolve
        socket.onerror = reject
    })

    let nextId = 0
    const pending = new Map()
    socket.onmessage = ({data}) => {
        const message = JSON.parse(data)
        const waiting = pending.get(message.id)
        if (!waiting) return
        pending.delete(message.id)
        if (message.error) waiting.reject(new Error(`${waiting.method}: ${message.error.message}`))
        else waiting.resolve(message.result)
    }
    // A browser that stops answering must fail the run, not hang it.
    const send = (method, params = {}, timeout = 30000) => new Promise((resolve, reject) => {
        const id = ++nextId
        const timer = setTimeout(() => {
            pending.delete(id)
            reject(new Error(`${method}: no answer`))
        }, timeout)
        const settle = done => value => {
            clearTimeout(timer)
            done(value)
        }
        pending.set(id, {method, resolve: settle(resolve), reject: settle(reject)})
        socket.send(JSON.stringify({id, method, params}))
    })

    const evaluate = async (fn, ...args) => {
        const {result, exceptionDetails} = await send('Runtime.evaluate', {
            expression: `(${fn})(...${JSON.stringify(args)})`, returnByValue: true, awaitPromise: true
        })
        if (exceptionDetails) throw new Error(exceptionDetails.exception?.description ?? exceptionDetails.text)
        return result.value
    }

    const close = async () => {
        const exited = new Promise(resolve => child.exitCode === null ? child.once('exit', resolve) : resolve())
        await send('Browser.close', {}, 5000).catch(() => {})
        const timer = setTimeout(() => child.kill(), 5000)
        await exited
        clearTimeout(timer)
        process.off('exit', kill)
        socket.close()
        // The browser's other processes can hold the profile a little longer; a leftover is harmless.
        await rm(profile, {recursive: true, force: true, maxRetries: 10, retryDelay: 200}).catch(() => {})
    }

    await send('Page.enable')
    await send('DOM.enable')
    await send('CSS.enable')
    await send('Emulation.setDeviceMetricsOverride', {width: 1600, height: 1000, deviceScaleFactor: 1, mobile: false})
    return {send, evaluate, close}
}
