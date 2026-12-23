// Cómo se muestra el stock al comprador: «333 disponibles», «¡Últimas 3 unidades!» o «Agotado». Hasta el 23-dic la
// cifra solo se decía con pocas unidades, para no mostrarle el inventario a la competencia; el usuario la pidió
// siempre, porque al comprador le sirve. El umbral queda para el aviso de las últimas unidades.

/** Hasta cuántas unidades se avisa «¡Últimas N unidades!». */
export const LOW_STOCK_THRESHOLD = 5

/** `units` falta cuando no hay una cifra que decir: sin «Gestionar stock», o un producto con variantes sin elegir. */
export type Availability = { kind: 'available'; units?: number } | { kind: 'low'; units: number } | { kind: 'out' }

/**
 * @param stock las unidades que hay
 * @param managed si se lleva la cuenta: un producto simple con «Gestionar stock» apagado se vende sin límite, igual
 *                que en el carrito (CartServiceImpl), así que nunca está agotado
 */
export function availability(stock: number, managed: boolean): Availability {
  if (!managed) return { kind: 'available' }
  if (stock <= 0) return { kind: 'out' }
  if (stock <= LOW_STOCK_THRESHOLD) return { kind: 'low', units: stock }
  return { kind: 'available', units: stock }
}

export function availabilityLabel(value: Availability): string {
  switch (value.kind) {
    case 'out':
      return 'Agotado'
    case 'low':
      return value.units === 1 ? '¡Última unidad!' : `¡Últimas ${value.units} unidades!`
    case 'available':
      // Con punto de miles, como los precios: «1.234 disponibles».
      return value.units == null ? 'Disponible' : `${value.units.toLocaleString('es-CL')} disponibles`
  }
}
