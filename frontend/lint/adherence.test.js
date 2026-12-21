import { describe, expect, it } from 'vitest'
import { check, compare, definedTokens, readBaseline, scanSources } from './adherence.js'

const tokens = new Set(['--color-accent-primary', '--space-2', '--font-sans'])
const rules = (source) => check(source, tokens)

describe('design system rules', () => {
  it('accepts tokens with fallbacks', () => {
    expect(rules(`.a {
      color: var(--color-accent-primary, #06B6D4);
      padding: var(--space-2, 8px) 0;
      box-shadow: var(--space-2, 0 0 var(--space-2, 4px) rgba(0,0,0,0.5));
      font-family: var(--font-sans, Inter, sans-serif);
    }`)).toEqual({})
  })

  it('counts raw hex colors and px values outside var()', () => {
    expect(rules('.a { color: #fff; border: 1px solid #06101A; }'))
      .toEqual({ 'raw-color': 2, 'raw-px': 1 })
  })

  it('counts px only where the design system has a scale', () => {
    expect(rules(`.a { margin-top: 4px; gap: 2px 3px; border-top-left-radius: 2px;
      font-size: 15px; border-bottom: 1px solid; outline: 2px solid; }`))
      .toEqual({ 'raw-px': 7 })
    expect(rules(`.a { width: 300px; height: 28px; top: -4px; transform: translateX(16px);
      box-shadow: 0 1px 3px black; } @media (max-width: 600px) {}`)).toEqual({})
    expect(rules("const style = { fontSize: '12px', width: '40px' }")).toEqual({ 'raw-px': 1 })
  })

  it('does not take slot names, entities or comments for colors', () => {
    expect(rules(`<template #add>&#160;</template>
      <!-- #fff 4px -->
      /* #000 2px */
      // #abc`)).toEqual({})
  })

  it('is not misled by a comment opener inside a string', () => {
    expect(rules('<input accept="image/*">\n<style>.a { padding: 4px } /* x */</style>'))
      .toEqual({ 'raw-px': 1 })
  })

  it('rejects fonts outside the design system', () => {
    expect(rules('.a { font-family: Arial, sans-serif; }')).toEqual({ font: 1 })
    expect(rules(".a { font-family: 'JetBrains Mono', monospace; } .b { font-family: inherit; }"))
      .toEqual({})
  })

  it('tells apart the ways a token reference goes wrong', () => {
    expect(rules('.a { color: var(--color-accent-primary); }')).toEqual({ 'missing-fallback': 1 })
    expect(rules('.a { color: var(--nope, red); }')).toEqual({ 'unknown-token': 1 })
    expect(rules('.a { color: var(--nope); }')).toEqual({ 'broken-token': 1 })
  })

  it('finds tokens declared in CSS and in style objects', () => {
    expect(definedTokens([":root{--a:1px;--b-2: red}", "const s = { '--c': w }"]))
      .toEqual(new Set(['--a', '--b-2', '--c']))
  })
})

describe('baseline comparison', () => {
  it('reports counts that rose and counts that fell', () => {
    const found = { 'a.vue': { 'raw-px': 3 } }
    const baseline = { 'a.vue': { 'raw-px': 2 }, 'b.vue': { 'raw-color': 1 } }
    expect(compare(found, baseline)).toEqual([
      'a.vue: raw-px rose from 2 to 3',
      'b.vue: raw-color fell from 1 to 0, run `npm run lint:baseline`'
    ])
  })

  it('never accepts a broken token, even from the baseline', () => {
    const counts = { 'a.vue': { 'broken-token': 1 } }
    expect(compare(counts, counts)).toEqual(['a.vue: 1 undefined token(s) without a fallback'])
  })
})

describe('frontend sources', () => {
  it('match the adherence baseline', () => {
    expect(compare(scanSources(), readBaseline())).toEqual([])
  })
})
