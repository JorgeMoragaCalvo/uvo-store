import { describe, expect, it } from 'vitest'
import { formatRut, isValidRut } from './rut'

describe('formatRut', () => {
  it('adds the thousands dots to an eight-digit RUT', () => {
    expect(formatRut('76123456-0')).toBe('76.123.456-0')
  })

  it('formats a seven-digit RUT with a K check digit', () => {
    expect(formatRut('1000005-K')).toBe('1.000.005-K')
  })

  it('returns anything else unchanged', () => {
    expect(formatRut('no es un rut')).toBe('no es un rut')
  })
})

describe('isValidRut', () => {
  it('acepta un RUT válido escrito de cualquier forma', () => {
    expect(isValidRut('12.345.678-5')).toBe(true)
    expect(isValidRut('123456785')).toBe(true)
    expect(isValidRut(' 12345678-5 ')).toBe(true)
    expect(isValidRut('11.111.111-1')).toBe(true)
    expect(isValidRut('10.000.013-k')).toBe(true)
  })

  it('rechaza un dígito verificador equivocado o un formato que no es RUT', () => {
    expect(isValidRut('12.345.678-9')).toBe(false)
    expect(isValidRut('1234')).toBe(false)
    expect(isValidRut('abc')).toBe(false)
  })
})
