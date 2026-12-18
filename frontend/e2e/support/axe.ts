// GAP-19. La revisión de axe que comparten accesibilidad.spec.ts y envio.spec.ts.

import { AxeBuilder } from '@axe-core/playwright'
import { expect, type Page, type TestInfo } from '@playwright/test'

const WCAG_TAGS = ['wcag2a', 'wcag2aa', 'wcag21a', 'wcag21aa']
const BLOCKING = new Set(['serious', 'critical'])

/**
 * Corre axe sobre la página tal como está y falla con un resumen legible si hay violaciones bloqueantes.
 * El resultado completo (también lo menor y lo incompleto) va adjunto al reporte. Con `only`, revisa solo esa parte.
 */
export async function expectAccessible(page: Page, testInfo: TestInfo, label: string, only?: string): Promise<void> {
  const builder = new AxeBuilder({ page }).withTags(WCAG_TAGS)
  const results = await (only ? builder.include(only) : builder).analyze()
  await testInfo.attach(`axe-${label}.json`, {
    body: JSON.stringify({ violations: results.violations, incomplete: results.incomplete }, null, 2),
    contentType: 'application/json',
  })
  const blocking = results.violations
    .filter((violation) => BLOCKING.has(violation.impact ?? ''))
    .map((violation) => {
      const nodes = violation.nodes.map((node) => `${node.html}\n      ${node.failureSummary ?? ''}`.trimEnd())
      return `${violation.id} (${violation.impact}): ${violation.help}\n    ${nodes.join('\n    ')}`
    })
  // Suave: el test sigue con las demás páginas y el reporte las muestra todas juntas.
  expect.soft(blocking, `${label}: violaciones de axe`).toEqual([])
}
