import { readFileSync, readdirSync } from 'node:fs'
import { fileURLToPath } from 'node:url'
import { resolve, relative } from 'node:path'

const root = fileURLToPath(new URL('../src/', import.meta.url))
const stylesheet = resolve(root, 'style.css')
const css = readFileSync(stylesheet, 'utf8')
const errors = []
const declarations = [...css.matchAll(/(--[\w-]+)\s*:/g)].map(match => match[1])
for (const name of new Set(declarations)) {
  if (declarations.filter(value => value === name).length !== 1) errors.push(`Duplicate token: ${name}`)
}
// Only document defaults, reset, and reduced-motion selectors may remain global.
const selectors = [...css.replace(/\/\*[\s\S]*?\*\//g, '').matchAll(/([^{}]+)\{/g)].map(match => match[1].trim())
const allowed = new Set([':root', '@layer base', '*', 'body', 'button, input, textarea, select', '@media (prefers-reduced-motion: reduce)', '*, *::before, *::after'])
for (const selector of selectors) {
  if (selector.endsWith('@theme static')) continue
  if (!allowed.has(selector)) errors.push(`Global style selector is not a documented exception: ${selector}`)
}
const legacy = /^(?:app-shell|sidebar|brand|account|workspace|panel|filter-bar|filter-row|filter-field(?:-sm|-lg)?|filter-actions|query-builder|query-pill(?:-key)?|stat-(?:grid|card(?:-active)?|label|value|sub)|time-(?:picker-bar|quick-group|quick-btn(?:-active)?|inputs-inline|sep|range)|config-tab(?:s-list|-trigger)|role-(?:card(?:-header)?|prompt-preview|limits-summary)|tool-tag(?:-list)?|policy-(?:list|row|tool-info|tool-desc)|segmented-(?:control|btn(?:-active-(?:auto|confirm|deny))?)|dialog-backdrop|drawer-panel|modal-panel|canvas-(?:stage|body|status-bar|details-bar)|floating-toolbar|help-tip-btn|error|notice|help|section-heading|badge(?:-dot|-danger|-success|-warning|-info|-neutral)?|empty|quick-actions|quick-chip|task-list|task-link|log-results|log-record|metric-(?:chart(?:-lg)?|table)|trace-table|alert-table|pagination|login-panel|kv-tile|pending-trigger)$/
function walk(directory) {
  return readdirSync(directory, { withFileTypes: true }).flatMap(entry => entry.isDirectory() ? walk(resolve(directory, entry.name)) : [resolve(directory, entry.name)])
}
for (const file of walk(root).filter(file => file.endsWith('.vue'))) {
  const source = readFileSync(file, 'utf8'), name = relative(root, file)
  if (/<style\b/.test(source)) errors.push(`${name}: component CSS requires a documented isolated exception, not a second style system`)
  if (/\sstyle=/.test(source)) errors.push(`${name}: static inline styles must use Tailwind`)
  if (/--[\w-]+\s*:/.test(source)) errors.push(`${name}: define tokens only in style.css @theme`)
  if (/#[\da-fA-F]{3,8}\b/.test(source)) errors.push(`${name}: use palette tokens rather than literal colors`)
  for (const match of source.matchAll(/(?<!:)class="([^"]+)"/g)) {
    for (const word of match[1].split(/\s+/)) if (legacy.test(word)) errors.push(`${name}: legacy class ${word}`)
  }
  for (const match of source.matchAll(/'([\w-]+)'/g)) if (legacy.test(match[1]) && /^(badge-|stat-card|time-quick|segmented-)/.test(match[1])) errors.push(`${name}: legacy dynamic class ${match[1]}`)
}
if (errors.length) { console.error(errors.join('\n')); process.exitCode = 1 }
else console.log('Style contract passed: one token source, Tailwind consumers, document-only global CSS.')
