// Serves the built frontend with a fake API. All data is invented, so captures are repeatable.
import {createServer} from 'node:http'
import {readFile} from 'node:fs/promises'
import {extname, join} from 'node:path'
import {fileURLToPath} from 'node:url'

const DIST = fileURLToPath(new URL('../../backend/src/main/resources/static', import.meta.url))
const TYPES = {'.html': 'text/html', '.js': 'text/javascript', '.css': 'text/css', '.svg': 'image/svg+xml',
    '.woff2': 'font/woff2', '.woff': 'font/woff', '.ttf': 'font/ttf', '.png': 'image/png'}

const files = Array.from({length: 6}, (_, n) => ({
    path: `/lib/pictures/image-${n}.png`, modified: 1000 - n, rating: n % 6, model: n % 2 ? 'sdxl' : 'flux'
}))

const metadata = {
    id: 1, rating: 3, Prompt: 'a lighthouse at dusk', Negative: 'blurry', Model: 'sdxl', Sampler: 'euler',
    Steps: '30', CFG: '7', Seed: '42', Resolution: '1024x1024', FileSize: '1.5 MB',
    Loras: 'detail:0.8, grain:0.3', ai_tags: 'sea, tower, sky', user_notes: 'keep', Raw: '{"steps": 30}'
}

const image = hue => `<svg xmlns="http://www.w3.org/2000/svg" width="400" height="300">
<rect width="400" height="300" fill="hsl(${hue},40%,30%)"/><circle cx="200" cy="150" r="90" fill="hsl(${hue},60%,60%)"/></svg>`

const pairSide = n => ({path: files[n].path, rating: n, metadata})

/** The answer to one request. */
function answer(method, path) {
    if (path === '/system/last-folder') return {path: '/lib/pictures'}
    if (path === '/system/sort') return {sort: 'NEWEST'}
    if (path === '/system/theme') return {theme: 'neon'}
    if (path === '/system/version') return {version: '1.3.0'}
    if (path === '/library/scan') return {content: files, last: true, totalPages: 1}
    if (path === '/library/indexing-status') return {isIndexing: false, totalFiles: 6, processedFiles: 6}
    if (path === '/images/search') return {content: files.slice(0, 3), last: true}
    if (path === '/images/filters') return {models: ['flux', 'sdxl'], samplers: ['euler'], loras: ['grain']}
    if (path === '/images/metadata') return metadata
    if (path === '/collections' && method === 'GET') {
        return [{name: 'Portraits', isSmart: false, previewPaths: [files[0].path, files[1].path]},
            {name: 'Landscapes', isSmart: true, previewPaths: []}]
    }
    if (path === '/folders/pinned') return [{path: '/lib/pictures', name: 'pictures'}]
    if (path === '/folders/roots') return [{path: '/lib', name: 'Library drive'}]
    if (path === '/folders/children') return [{path: '/lib/pictures', name: 'pictures', isDirectory: true}]
    if (path === '/tagger/status') return {ready: true, downloading: false, progress: 0}
    if (path === '/duplicates/status') return {totalImages: 6, missingHashes: 2, duplicatePairs: 1}
    if (path === '/duplicates/pairs') return [{left: pairSide(1), right: pairSide(2), distance: 3}]
    if (path === '/speedsorter/config') return {inputDir: '/lib/pictures', targets: ['/lib/keep', '', '', '', '']}
    if (path === '/speedsorter/files') return files.map(f => f.path)
    return {}
}

export async function startBackend() {
    const state = {failPatch: false}
    const server = createServer(async (request, response) => {
        const url = new URL(request.url, 'http://localhost')
        const send = (status, type, body) => {
            response.writeHead(status, {'content-type': type, 'cache-control': 'no-store'})
            response.end(body)
        }
        if (url.pathname.startsWith('/api/')) {
            const path = url.pathname.slice(4)
            if (path === '/images/thumbnail' || path === '/images/content') {
                const hue = [...url.searchParams.get('path') ?? ''].reduce((sum, c) => sum + c.charCodeAt(0), 0) * 47
                return send(200, 'image/svg+xml', image(hue % 360))
            }
            if (request.method === 'PATCH' && state.failPatch) return send(500, 'application/json', '{}')
            return send(200, 'application/json', JSON.stringify(answer(request.method, path)))
        }
        const name = url.pathname.includes('.') ? url.pathname : '/index.html'
        try {
            send(200, TYPES[extname(name)] ?? 'application/octet-stream', await readFile(join(DIST, name)))
        } catch {
            send(404, 'text/plain', 'not found')
        }
    })
    await new Promise(resolve => server.listen(0, '127.0.0.1', resolve))
    return {state, origin: `http://127.0.0.1:${server.address().port}`, close: () => server.close()}
}
