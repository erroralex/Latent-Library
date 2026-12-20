// Plays one scene and records what the browser computed for it.
import {sleep} from './browser.mjs'

const SETTLE_MS = 450

/** Runs in the page: the middle of the first visible element matching the step. */
function locate(selector, text) {
    const element = [...document.querySelectorAll(selector)]
        .find(e => e.getClientRects().length && (!text || e.textContent.trim().includes(text)))
    if (!element) return null
    element.scrollIntoView({block: 'nearest'})
    const box = element.getBoundingClientRect()
    return {x: box.x + box.width / 2, y: box.y + box.height / 2}
}

/** Runs in the page: stops movement, so that two captures can be equal. */
function freeze() {
    for (const animation of document.getAnimations()) {
        animation.pause()
        animation.currentTime = animation.effect.getTiming().iterations === Infinity ? 0
            : animation.effect.getComputedTiming().endTime
    }
}

/** Runs in the page: style and box of `root` and everything under it, keyed by position. */
function styles(rootSelector, prefix) {
    const result = {}
    const keyOf = element => {
        const parts = []
        for (let node = element; node && node !== document.documentElement; node = node.parentElement) {
            parts.unshift(`${node.tagName.toLowerCase()}:${[...node.parentElement.children].indexOf(node)}`)
        }
        const classes = element.getAttribute('class')
        const suffix = classes ? ` [${classes}]` : ''
        return `${prefix}${parts.join('>')}${suffix}`
    }
    const read = (element, pseudo) => {
        const computed = getComputedStyle(element, pseudo)
        if (pseudo && computed.content === 'none') return
        const style = {}
        for (const name of computed) if (!name.startsWith('--')) style[name] = computed.getPropertyValue(name)
        if (!pseudo) {
            const {x, y, width, height} = element.getBoundingClientRect()
            style['(box)'] = [x, y, width, height].map(Math.round).join(' ')
        }
        result[keyOf(element) + (pseudo ?? '')] = style
    }
    for (const root of document.querySelectorAll(rootSelector)) {
        for (const element of [root, ...root.querySelectorAll('*')]) {
            if (element.closest('svg') && element.tagName !== 'svg') continue
            for (const pseudo of [null, '::before', '::after']) read(element, pseudo)
        }
    }
    return result
}

/** Runs in the page: marks two elements of each kind, to force states on. */
function markInteractive(selector) {
    const seen = new Map()
    let count = 0
    for (const element of document.querySelectorAll(selector)) {
        const kind = `${element.tagName} ${element.getAttribute('class')}`
        seen.set(kind, (seen.get(kind) ?? 0) + 1)
        if (seen.get(kind) <= 2 && element.getClientRects().length) element.dataset.visual = count++
    }
    return count
}

/** Waits for the page to stop changing on its own. The browser view ends with the indexing status. */
async function ready(evaluate, path) {
    await sleep(900)
    if (path !== '/') return
    let attempts = 0
    while (!await evaluate(() => document.body.textContent.includes('Indexed:'))) {
        if (attempts++ > 100) throw new Error('the indexing status did not appear')
        await sleep(100)
    }
    await sleep(SETTLE_MS)
}

async function play(browser, step) {
    const {send, evaluate} = browser
    if (step.do === 'toast') {
        return evaluate(severity => document.querySelector('#app').__vue_app__.config.globalProperties.$toast
            .add({severity, summary: 'Notice', detail: 'Something happened'}), step.severity)
    }
    if (step.do === 'type') return send('Input.insertText', {text: step.text})
    if (step.do === 'key') {
        await send('Input.dispatchKeyEvent', {type: 'keyDown', key: step.key, code: step.key})
        return send('Input.dispatchKeyEvent', {type: 'keyUp', key: step.key, code: step.key})
    }
    let point = null
    let settled = false
    for (let attempt = 0; !settled && attempt < 50; attempt++) {
        const next = await evaluate(locate, step.selector, step.text ?? null)
        settled = Boolean(next) && next.x === point?.x && next.y === point?.y
        point = next
        if (!settled) await sleep(100)
    }
    if (!settled) throw new Error(`nothing matches ${step.selector} ${step.text ?? ''}`)
    const mouse = (type, button = 'none') => send('Input.dispatchMouseEvent', {type, ...point, button, clickCount: 1})
    await mouse('mouseMoved')
    if (step.do === 'hover') return sleep(900)
    const button = step.do === 'context' ? 'right' : 'left'
    await mouse('mousePressed', button)
    await mouse('mouseReleased', button)
}

export async function capture(browser, origin, scene, interactive, selectors) {
    const {send, evaluate} = browser
    // Away from anything that reacts to hovering, before the next page appears under it.
    await send('Input.dispatchMouseEvent', {type: 'mouseMoved', x: 1599, y: 999})
    await send('Page.navigate', {url: 'about:blank'})
    await send('Page.navigate', {url: origin + scene.path})
    await ready(evaluate, scene.path)
    for (const step of scene.steps) {
        await play(browser, step)
        await sleep(SETTLE_MS)
    }
    await evaluate(freeze)
    if (!await evaluate(selector => Boolean(document.querySelector(selector)), scene.shows)) {
        throw new Error(`${scene.name}: ${scene.shows} is not on the screen`)
    }

    const snapshot = {elements: {}, styles: []}
    const indexOf = new Map()
    const add = entries => {
        for (const [key, style] of Object.entries(entries)) {
            const text = JSON.stringify(style)
            if (!indexOf.has(text)) indexOf.set(text, snapshot.styles.push(style) - 1)
            snapshot.elements[key] = indexOf.get(text)
        }
    }
    add(await evaluate(styles, 'body', ''))
    const used = await evaluate(list => list.filter(s => document.querySelector(s)), selectors)
    const screenshot = Buffer.from((await send('Page.captureScreenshot')).data, 'base64')

    const count = await evaluate(markInteractive, interactive)
    const {root} = await send('DOM.getDocument', {depth: 0})
    for (let n = 0; n < count; n++) {
        const selector = `[data-visual="${n}"]`
        const {nodeId} = await send('DOM.querySelector', {nodeId: root.nodeId, selector})
        if (!nodeId) continue
        for (const state of [['hover'], ['active'], ['focus', 'focus-visible', 'focus-within']]) {
            await send('CSS.forcePseudoState', {nodeId, forcedPseudoClasses: state})
            await evaluate(freeze)
            await sleep(20)
            await evaluate(freeze)
            add(await evaluate(styles, selector, `${state[0]} `))
        }
        await send('CSS.forcePseudoState', {nodeId, forcedPseudoClasses: []})
        await evaluate(freeze)
    }
    return {snapshot, screenshot, used}
}
