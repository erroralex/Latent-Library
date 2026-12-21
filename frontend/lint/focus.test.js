// A rule on bare *:focus takes the keyboard focus ring off every control in the app. Component
// tests apply no CSS, so the rule itself is checked.
import {readFileSync} from 'node:fs'
import {describe, expect, it} from 'vitest'

const css = readFileSync(new URL('../src/assets/css/components/primevue-overrides.css', import.meta.url), 'utf8')
    .replace(/\/\*[\s\S]*?\*\//g, '')
const rules = [...css.matchAll(/([^{}]+)\{([^{}]*)\}/g)].map(([, selector, body]) => ({selector: selector.trim(), body}))

describe('keyboard focus', () => {
    it('is not removed from every focused element', () => {
        expect(rules.filter(rule => rule.selector === '*:focus')).toEqual([])
    })

    it('draws a ring', () => {
        expect(rules.some(rule => rule.selector.endsWith(':focus-visible') && /outline:\s*(?!none)/.test(rule.body)))
            .toBe(true)
    })
})
