// The screens that are captured. Each starts from a fresh page load and runs its steps in order.
// Steps: click, context and hover take a CSS selector, optionally followed by the element's text.
// `shows` must match once the steps are done, so that a step that went astray fails the capture.
const click = (selector, text) => ({do: 'click', selector, text})
const context = (selector, text) => ({do: 'context', selector, text})
const hover = (selector, text) => ({do: 'hover', selector, text})
const key = name => ({do: 'key', key: name})
const toast = severity => ({do: 'toast', severity})

const icon = name => `button:has(.lucide-${name})`
const inSidebar = name => `.metadata-sidebar-glass ${icon(name)}`
const sidebar = click(icon('info'))
const gallery = click('.lucide-layout-grid')
const filter = n => click(`.browser-toolbar-glass .p-toolbar-group-center .justify-content-center > div:nth-child(${n}) .p-dropdown`)
const createCollection = click('button', 'Create New Collection')
const smart = click('.l-switch-wrapper')
const multiSelect = click('.p-dialog .p-multiselect')

export const scenes = [
    {name: 'browser', path: '/', shows: '.browser-toolbar-glass', steps: []},
    {name: 'metadata', path: '/', shows: '.metadata-sidebar-glass', steps: [sidebar]},
    {name: 'metadata-edit', path: '/', shows: '.metadata-sidebar-glass textarea', steps: [sidebar, click(icon('pencil'))]},
    {name: 'raw-dialog', path: '/', shows: '.p-dialog .raw-meta-pre', steps: [sidebar, click('button:has([class*="lucide-code"])')]},
    {name: 'toast-copied', path: '/', shows: '.p-toast-message', steps: [sidebar, click(inSidebar('copy'))]},
    {name: 'toast-saved', path: '/', shows: '.p-toast-message-success', steps: [sidebar, click(icon('pencil')), click(icon('check'))]},
    {name: 'toast-failed', path: '/', shows: '.p-toast-message-error', failPatch: true, steps: [sidebar, click(icon('pencil')), click(icon('check'))]},
    // No screen reaches these two reliably, so they are raised directly.
    {name: 'toast-info', path: '/', shows: '.p-toast-message-info', steps: [toast('info')]},
    {name: 'toast-warn', path: '/', shows: '.p-toast-message-warn', steps: [toast('warn')]},
    {name: 'tagger', path: '/', shows: '.tagger-sidebar-ds', steps: [click(icon('tags'))]},
    {name: 'rename-dialog', path: '/', shows: '.p-dialog input', steps: [key('F2')]},
    {name: 'filter-open', path: '/', shows: '.p-dropdown-panel', steps: [filter(1)]},
    {name: 'filter-chosen', path: '/', shows: '.p-dropdown-clearable', steps: [filter(1), click('.p-dropdown-item', 'sdxl')]},
    {name: 'filter-chosen-open', path: '/', shows: '.p-dropdown-panel .p-highlight', steps: [filter(1), click('.p-dropdown-item', 'sdxl'), filter(1)]},
    {name: 'filter-keyboard', path: '/', shows: '.p-dropdown-item.p-focus', steps: [filter(1), key('ArrowDown'), key('ArrowDown')]},
    {name: 'tooltip-left', path: '/', shows: '.p-tooltip-left', steps: [sidebar, hover(inSidebar('copy'))]},
    {name: 'rating-open', path: '/', shows: '.p-dropdown-panel', steps: [filter(4)]},
    {name: 'sort-open', path: '/', shows: '.p-dropdown-panel', steps: [filter(5)]},
    {name: 'search-typed', path: '/', shows: '.search-clear', steps: [click('input[placeholder="Search..."]'), {do: 'type', text: 'sea'}]},
    {name: 'confirm', path: '/', shows: '.p-confirm-dialog', steps: [click(icon('network'))]},
    {name: 'tooltip', path: '/', shows: '.p-tooltip', steps: [hover(icon('network'))]},
    {name: 'gallery', path: '/', shows: '.image-card-wrapper', steps: [gallery]},
    {name: 'gallery-menu', path: '/', shows: '.image-card-wrapper', steps: [gallery, context('.image-card-wrapper')]},
    {name: 'tree-menu', path: '/', shows: '.tree-node-row', steps: [context('.tree-node-row', 'Portraits')]},
    {name: 'tree-keyboard', path: '/', shows: '.p-treenode:focus-visible', steps: [click('.p-treenode-content:has(.lucide-bookmark) .p-tree-toggler'), key('ArrowDown')]},
    {name: 'collection-open', path: '/', shows: '.p-chip', steps: [click('.p-treenode-content', 'Portraits')]},
    {name: 'settings', path: '/', shows: '.modal-box-ds', steps: [click(icon('settings'))]},
    {name: 'collections', path: '/collections', shows: '.collection-card-ds', steps: []},
    {name: 'collection-dialog', path: '/collections', shows: '.p-dialog', steps: [createCollection]},
    {name: 'collection-smart', path: '/collections', shows: '.p-dialog .p-multiselect', steps: [createCollection, smart]},
    {name: 'multiselect-open', path: '/collections', shows: '.p-multiselect-panel', steps: [createCollection, smart, multiSelect]},
    {name: 'multiselect-chosen', path: '/collections', shows: '.p-multiselect-panel .p-highlight', steps: [createCollection, smart, multiSelect, click('.p-multiselect-item')]},
    {name: 'duplicates', path: '/duplicates', shows: '.view-title-hero, h1, h2', steps: []},
    {name: 'duplicates-dialog', path: '/duplicates', shows: '.p-dialog', steps: [click('button', 'Resolve Duplicates')]},
    {name: 'duplicates-dropdown', path: '/duplicates', shows: '.p-dropdown-panel', steps: [click('button', 'Resolve Duplicates'), click('.p-dialog .p-dropdown')]},
    {name: 'speedsorter', path: '/speedsorter', shows: '.content-workspace', steps: []},
    {name: 'scrub', path: '/scrub', shows: '.content-workspace', steps: []},
    {name: 'comparator', path: '/comparator', shows: '.content-workspace', steps: []}
]

// Elements that are also captured with :hover, :active and :focus forced on them.
export const INTERACTIVE = [
    'button', 'input', 'textarea', '.p-dropdown', '.p-multiselect', '.p-dropdown-item', '.p-multiselect-item',
    '.p-chip', '.p-treenode-content', '.p-toast-message', '.p-toast-icon-close', '.p-dialog-header-icon',
    '.p-dropdown-clear-icon', '.p-inputswitch', '.p-checkbox-box', '.p-card'
].join(', ')
