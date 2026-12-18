import type { ProductSpec } from '@/types/api'

// Etapa 2 por rubro. Las características de un producto en el formulario. Los mismos topes que ProductSpecs en el backend,
// que es quien los hace cumplir: aquí se avisa antes de enviar.
export const MAX_SPECS = 30
export const MAX_SPEC_NAME = 60
export const MAX_SPEC_VALUE = 2000

/** Una fila del editor. `key` solo identifica la fila en pantalla: no se envía. */
export interface SpecRow {
  key: number
  name: string
  value: string
}

let lastKey = 0

export function newRow(name = '', value = ''): SpecRow {
  lastKey += 1
  return { key: lastKey, name, value }
}

export function toRows(specs: ProductSpec[] | undefined): SpecRow[] {
  return (specs ?? []).map((spec) => newRow(spec.name, spec.value))
}

/** «Tipo de piel» y «tipo de Piel» son la misma, como para SpecKeys en el backend. */
export function sameName(a: string, b: string): boolean {
  return nameKey(a) === nameKey(b)
}

function nameKey(name: string): string {
  return name
    .normalize('NFD')
    .replace(/\p{M}/gu, '')
    .toLowerCase()
    .replace(/[^a-z0-9]+/g, '-')
    .replace(/^-|-$/g, '')
}

/** Lo que se envía: sin las filas vacías, que el comerciante agregó y no llenó. */
export function filledSpecs(rows: SpecRow[]): ProductSpec[] {
  return rows
    .map((row) => ({ name: row.name.trim(), value: row.value.trim() }))
    .filter((spec) => spec.name !== '' || spec.value !== '')
}

/** El primer problema, con las palabras del backend; null si se puede guardar. */
export function specsError(rows: SpecRow[]): string | null {
  const seen = new Set<string>()
  for (const { name, value } of filledSpecs(rows)) {
    if (!name) return `Indica el nombre de la característica «${shorten(value)}», por ejemplo «Material».`
    if (!value) return `Indica el valor de la característica «${name}».`
    const pair = `${name}\n${value}`.toLowerCase()
    if (seen.has(pair)) return `La característica «${name}: ${shorten(value)}» está repetida.`
    seen.add(pair)
  }
  return null
}

function shorten(text: string): string {
  return text.length <= 40 ? text : `${text.slice(0, 40)}…`
}
