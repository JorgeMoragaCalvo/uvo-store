import { describe, expect, it } from 'vitest'
import { documentTitle, documentTypeLabel } from './posDocument'

describe('posDocument', () => {
  it('nombra los tres tipos del contrato', () => {
    expect(documentTypeLabel(999)).toBe('Comprobante de venta')
    expect(documentTypeLabel(39)).toBe('Boleta electrónica')
    expect(documentTypeLabel(41)).toBe('Boleta exenta electrónica')
  })

  it('sin tipo es una boleta todavía sin emitir', () => {
    expect(documentTypeLabel(null)).toBe('Boleta')
  })

  it('agrega el folio cuando lo hay', () => {
    expect(documentTitle(39, 128734)).toBe('Boleta electrónica N° 128734')
    expect(documentTitle(null, null)).toBe('Boleta')
  })
})
