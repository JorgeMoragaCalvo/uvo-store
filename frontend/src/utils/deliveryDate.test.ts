import { describe, expect, it } from 'vitest'
import { formatDeliveryDate, missingDeliveryDateMessage } from './deliveryDate'

// V47.
describe('formatDeliveryDate', () => {
  it('dice el día de la semana del día pedido, no el anterior', () => {
    // new Date('2027-02-13') es medianoche en UTC: en Chile todavía sería el viernes 12.
    expect(formatDeliveryDate('2027-02-13')).toBe('sábado, 13 de febrero')
    expect(formatDeliveryDate('2027-02-13', true)).toBe('sábado, 13 de febrero de 2027')
  })

  it('deja tal cual lo que no es una fecha', () => {
    expect(formatDeliveryDate('mañana')).toBe('mañana')
  })
})

describe('missingDeliveryDateMessage', () => {
  it('habla de retirar en un retiro y de recibir en un despacho', () => {
    expect(missingDeliveryDateMessage({ pickup: true })).toBe('Elige el día en que quieres retirar tu pedido.')
    expect(missingDeliveryDateMessage({ pickup: false })).toBe('Elige el día en que quieres recibir tu pedido.')
  })
})
