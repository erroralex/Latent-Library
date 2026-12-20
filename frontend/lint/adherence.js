// Design system adherence for Vue, CSS and JS sources. The design system's own lint
// (_adherence.oxlintrc.json) reads JSX only, so its rules are restated here.
// Existing violations are counted per file in baseline.json; the counts may only go down.
import { existsSync, readdirSync, readFileSync, writeFileSync } from 'node:fs'
import { join, relative, sep } from 'node:path'
import { fileURLToPath } from 'node:url'

const SRC = fileURLToPath(new URL('../src', import.meta.url))
const BASELINE = fileURLToPath(new URL('./baseline.json', import.meta.url))
// Vendored from the design system: defines the tokens, so it is not checked itself.
const VENDORED = 'assets/css/latent/'

const COMMENTS = /<!--[\s\S]*?-->|(?<=^|[\s;{}])\/\*[\s\S]*?\*\/|^\s*\/\/.*$/gm
const HEX = /(?<![&\w]|template )#(?:[0-9a-f]{8}|[0-9a-f]{6}|[0-9a-f]{3,4})\b/gi
const PX = /\b(?:\d+(?:\.\d+)?|\.\d+)px\b/g
// Sizes and offsets are one-off component dimensions, so px is only counted on these.
const SPACING = /^(?:(?:padding|margin)(?:-[a-z]+)?|(?:row-|column-)?gap)$/
const TEXT_AND_LINES = /^(?:font-size|(?:border|outline)(?:-[a-z]+)*)$/
const DECLARATION = /([a-zA-Z-]+)\s*:\s*([^;{},\n]+)/g
const FONT = /font-family\s*:\s*([^;}\n]+)/g
const ALLOWED_FONT = /^(?:var\(\s*--font-|["']?(?:Inter|JetBrains Mono)\b|inherit)/

export function definedTokens(sources) {
  const matches = sources.flatMap((source) => [...source.matchAll(/(--[\w-]+)["']?\s*:/g)])
  return new Set(matches.map((match) => match[1]))
}

/** Removes every var(...) call, including nested fallbacks. */
function withoutVars(source) {
  let rest = ''
  let depth = 0
  for (let i = 0; i < source.length; i++) {
    if (depth === 0 && source.startsWith('var(', i)) {
      depth = 1
      i += 3
    } else if (depth > 0) {
      if (source[i] === '(') depth++
      else if (source[i] === ')') depth--
    } else {
      rest += source[i]
    }
  }
  return rest
}

function countPx(code) {
  let count = 0
  for (const [, property, value] of code.matchAll(DECLARATION)) {
    const name = property.replace(/[A-Z]/g, (letter) => `-${letter.toLowerCase()}`)
    if (SPACING.test(name) || TEXT_AND_LINES.test(name)) count += value.match(PX)?.length ?? 0
  }
  return count
}

/** Returns the number of violations per rule; rules without any are left out. */
export function check(source, tokens) {
  const code = source.replace(COMMENTS, '')
  const literal = withoutVars(code)
  const counts = {}
  const add = (rule, n = 1) => {
    if (n) counts[rule] = (counts[rule] ?? 0) + n
  }

  add('raw-color', literal.match(HEX)?.length ?? 0)
  add('raw-px', countPx(literal))
  for (const [, value] of code.matchAll(FONT)) {
    if (!ALLOWED_FONT.test(value.trim())) add('font')
  }
  for (const [, name, next] of code.matchAll(/var\(\s*(--[\w-]+)\s*([,)])/g)) {
    const fallback = next === ','
    if (!tokens.has(name)) add(fallback ? 'unknown-token' : 'broken-token')
    else if (!fallback) add('missing-fallback')
  }
  return counts
}

export function compare(found, baseline) {
  const problems = []
  const files = [...new Set([...Object.keys(found), ...Object.keys(baseline)])].sort((a, b) => a.localeCompare(b, 'en'))
  for (const file of files) {
    const now = found[file] ?? {}
    const before = baseline[file] ?? {}
    for (const rule of new Set([...Object.keys(now), ...Object.keys(before)])) {
      const count = now[rule] ?? 0
      const allowed = before[rule] ?? 0
      if (rule === 'broken-token' && count) {
        problems.push(`${file}: ${count} undefined token(s) without a fallback`)
      } else if (count > allowed) {
        problems.push(`${file}: ${rule} rose from ${allowed} to ${count}`)
      } else if (count < allowed) {
        problems.push(`${file}: ${rule} fell from ${allowed} to ${count}, run \`npm run lint:baseline\``)
      }
    }
  }
  return problems
}

export function scanSources() {
  const files = readdirSync(SRC, { recursive: true })
    .filter((file) => /\.(vue|css|js)$/.test(file) && !file.endsWith('.test.js'))
    .map((file) => relative(SRC, join(SRC, file)).split(sep).join('/'))
    .sort((a, b) => a.localeCompare(b, 'en'))
  const sources = new Map(files.map((file) => [file, readFileSync(join(SRC, file), 'utf8')]))
  const tokens = definedTokens([...sources.values()])

  const found = {}
  for (const [file, source] of sources) {
    if (file.startsWith(VENDORED)) continue
    const counts = check(source, tokens)
    if (Object.keys(counts).length) found[file] = counts
  }
  return found
}

export function readBaseline() {
  return existsSync(BASELINE) ? JSON.parse(readFileSync(BASELINE, 'utf8')) : {}
}

if (process.argv[1] === fileURLToPath(import.meta.url) && process.argv.includes('--update')) {
  writeFileSync(BASELINE, `${JSON.stringify(scanSources(), null, 2)}\n`)
}
