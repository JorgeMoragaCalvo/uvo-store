// Cómo se muestra el stock al comprador. La disponibilidad se dice siempre; la cifra, solo cuando quedan pocas
// unidades: «48 disponibles» no ayuda a decidir y le muestra el inventario a la competencia, mientras que «¡Últimas 3
// unidades!» es información útil. La API sigue enviando el número: el tope de cantidad y el carrito lo necesitan.

/** Hasta cuántas unidades se muestra la cifra. */
export const LOW_STOCK_THRESHOLD = 5

export type Availability = { kind: 'available' } | { kind: 'low'; units: number } | { kind: 'out' }

/**
 * @param stock las unidades que hay
 * @param managed si se lleva la cuenta: un producto simple con «Gestionar stock» apagado se vende sin límite, igual
 *                que en el carrito (CartServiceImpl), así que nunca está agotado
 */
export function availability(stock: number, managed: boolean): Availability {
  if (!managed) return { kind: 'available' }
  if (stock <= 0) return { kind: 'out' }
  if (stock <= LOW_STOCK_THRESHOLD) return { kind: 'low', units: stock }
  return { kind: 'available' }
}

export function availabilityLabel(value: Availability): string {
  switch (value.kind) {
    case 'out':
      return 'Agotado'
    case 'low':
      return value.units === 1 ? '¡Última unidad!' : `¡Últimas ${value.units} unidades!`
    case 'available':
      return 'Disponible'
  }
}
