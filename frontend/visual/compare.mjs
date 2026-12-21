// Checks that a CSS change leaves the app looking the same, which component tests cannot see.
//   npm run build && node visual/compare.mjs capture <before-dir>
//   (change the CSS)
//   npm run build && node visual/compare.mjs capture <after-dir>
//   node visual/compare.mjs diff <before-dir> <after-dir>
// `npm run visual -- capture <dir>` does the same as the node command. A button width off by a
// fraction of a pixel or a higher overlay z-index can be chance: capture again before trusting it.
// A capture holds the computed style and box of every element in the screens of scenes.mjs, also
// with :hover, :active and :focus forced, plus a screenshot. States not listed there are not seen.
import {mkdir, readFile, readdir, writeFile} from 'node:fs/promises'
import {join} from 'node:path'
import {startBackend} from './fake-backend.mjs'
import {startBrowser} from './browser.mjs'
import {capture} from './capture.mjs'
import {INTERACTIVE, scenes} from './scenes.mjs'

const OVERRIDES = new URL('../src/assets/css/components/primevue-overrides.css', import.meta.url)

const WORKERS = 4

/** The selectors of the override file without their states, to report which rules no screen uses. */
async function overrideSelectors() {
    const css = (await readFile(OVERRIDES, 'utf8')).replace(/\/\*[\s\S]*?\*\//g, '')
    // Each rule's selector list, split at the commas that are not inside :has() or :not().
    return [...css.matchAll(/(?<![^{}])([^{}]+)\{/g)].flatMap(match => match[1].match(/(?:[^,()]|\([^()]*\))+/g))
        .map(s => s.trim())
        .map(s => s.replace(/::?(before|after|hover|focus-visible|focus|active|enabled)(?![\w-])/g, '').replace(/:(not|has)\(\s*\)/g, '') || '*')
}

async function runCapture(directory) {
    await mkdir(directory, {recursive: true})
    const unused = new Set(await overrideSelectors())
    const queue = [...scenes]
    // One browser and one backend each, as scenes change what the backend answers.
    const worker = async () => {
        const backend = await startBackend()
        let browser = await startBrowser()
        // Headless browsers now and then stop answering; the screen gets one more go in a new one.
        const attempt = async scene => {
            const take = () => capture(browser, backend.origin, scene, INTERACTIVE, [...unused])
            try {
                return await take()
            } catch (error) {
                console.warn(`${scene.name}: ${error.message}, trying again`)
                await browser.close()
                browser = await startBrowser()
                return take()
            }
        }
        try {
            for (let scene = queue.shift(); scene; scene = queue.shift()) {
                backend.state.failPatch = Boolean(scene.failPatch)
                const {snapshot, screenshot, used} = await attempt(scene)
                used.forEach(selector => unused.delete(selector))
                await writeFile(join(directory, `${scene.name}.json`), JSON.stringify(snapshot))
                await writeFile(join(directory, `${scene.name}.png`), screenshot)
                console.log(`captured ${scene.name}: ${Object.keys(snapshot.elements).length} entries`)
            }
        } finally {
            await browser.close()
            backend.close()
        }
    }
    await Promise.all(Array.from({length: WORKERS}, worker))
    console.log(`\nOverride selectors that no screen uses (changes to them are NOT checked):`)
    console.log([...unused].map(s => `  ${s}`).join('\n') || '  none')
}

const load = async file => JSON.parse(await readFile(file, 'utf8'))

/** Lines describing how two snapshots of one screen differ. */
function differences(before, after) {
    const lines = []
    const keys = new Set([...Object.keys(before.elements), ...Object.keys(after.elements)])
    for (const key of keys) {
        const [a, b] = [before.elements[key], after.elements[key]]
        if (a === undefined || b === undefined) {
            lines.push(`${a === undefined ? 'added' : 'removed'}: ${key}`)
        } else {
            // Each index points into its own snapshot's table: only the styles can be compared.
            const [x, y] = [before.styles[a], after.styles[b]]
            const changed = Object.keys({...x, ...y}).filter(p => x[p] !== y[p])
            const describe = p => `${p}: ${x[p]} -> ${y[p]}`
            if (changed.length) lines.push(`${key}\n      ${changed.map(describe).join('\n      ')}`)
        }
    }
    return lines
}

async function runDiff(first, second, limit = 8) {
    const names = (await readdir(first)).filter(f => f.endsWith('.json'))
    let failed = 0
    for (const file of names) {
        const lines = differences(await load(join(first, file)), await load(join(second, file)))
        if (!lines.length) continue
        failed++
        console.log(`\n${file}: ${lines.length} differences`)
        console.log(lines.slice(0, limit).map(line => `  ${line}`).join('\n'))
    }
    console.log(`\n${names.length - failed} of ${names.length} screens are identical`)
    process.exitCode = failed || !names.length ? 1 : 0
}

const [command, first, second] = process.argv.slice(2)
if (command === 'capture' && first) await runCapture(first)
else if (command === 'diff' && first && second) await runDiff(first, second)
else {
    console.error('usage: compare.mjs capture <dir> | diff <before-dir> <after-dir>')
    process.exitCode = 2
}
