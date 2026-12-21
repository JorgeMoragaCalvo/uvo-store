// V47. Un día de entrega o de retiro (AAAA-MM-DD) como «sábado, 13 de febrero». Se arma con sus partes y no con
// `new Date('2027-02-13')`: eso es medianoche en UTC, que en Chile todavía es el viernes.
const dayFormat = new Intl.DateTimeFormat('es-CL', { weekday: 'long', day: 'numeric', month: 'long' })
const dayWithYearFormat = new Intl.DateTimeFormat('es-CL', {
  weekday: 'long',
  day: 'numeric',
  month: 'long',
  year: 'numeric',
})

function toLocalDate(isoDate: string): Date | null {
  const match = /^(\d{4})-(\d{2})-(\d{2})$/.exec(isoDate)
  if (!match) return null
  return new Date(Number(match[1]), Number(match[2]) - 1, Number(match[3]))
}

/** Lo que dice el checkout si se confirma sin elegir el día: el mismo texto que el 400 del servidor. */
export function missingDeliveryDateMessage(option: { pickup: boolean }): string {
  return option.pickup ? 'Elige el día en que quieres retirar tu pedido.' : 'Elige el día en que quieres recibir tu pedido.'
}

/** «sábado, 13 de febrero». Con `withYear`, «sábado, 13 de febrero de 2027». Si no es una fecha, la devuelve tal cual. */
export function formatDeliveryDate(isoDate: string, withYear = false): string {
  const date = toLocalDate(isoDate)
  if (!date) return isoDate
  return (withYear ? dayWithYearFormat : dayFormat).format(date)
}
