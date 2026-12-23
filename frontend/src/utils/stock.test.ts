import { describe, expect, it } from 'vitest'
import { availability, availabilityLabel, LOW_STOCK_THRESHOLD } from './stock'

describe('availability', () => {
  it('sin unidades está agotado', () => {
    expect(availability(0, true)).toEqual({ kind: 'out' })
    expect(availability(-2, true)).toEqual({ kind: 'out' })
  })

  it('hasta el umbral dice cuántas quedan', () => {
    expect(availability(1, true)).toEqual({ kind: 'low', units: 1 })
    expect(availability(LOW_STOCK_THRESHOLD, true)).toEqual({ kind: 'low', units: LOW_STOCK_THRESHOLD })
  })

  it('sobre el umbral da la cifra', () => {
    expect(availability(LOW_STOCK_THRESHOLD + 1, true)).toEqual({ kind: 'available', units: LOW_STOCK_THRESHOLD + 1 })
    expect(availability(333, true)).toEqual({ kind: 'available', units: 333 })
  })

  it('sin gestión de stock siempre está disponible, aunque el stock sea 0', () => {
    expect(availability(0, false)).toEqual({ kind: 'available' })
    expect(availability(2, false)).toEqual({ kind: 'available' })
  })
})

describe('availabilityLabel', () => {
  it('dice el estado en palabras del comprador', () => {
    expect(availabilityLabel({ kind: 'out' })).toBe('Agotado')
    expect(availabilityLabel({ kind: 'available' })).toBe('Disponible')
    expect(availabilityLabel({ kind: 'low', units: 1 })).toBe('¡Última unidad!')
    expect(availabilityLabel({ kind: 'low', units: 3 })).toBe('¡Últimas 3 unidades!')
    expect(availabilityLabel({ kind: 'available', units: 333 })).toBe('333 disponibles')
  })

  it('separa los miles con punto', () => {
    expect(availabilityLabel({ kind: 'available', units: 1234 })).toBe('1.234 disponibles')
  })
})
