// GAP-18. El backend guarda el RUT sin puntos y con guion (12345678-5, ver ChileanRut); se muestra con puntos.
// Un valor que no tenga esa forma se devuelve tal cual: mejor mostrarlo raro que no mostrarlo.
export function formatRut(rut: string): string {
  const match = /^(\d{7,8})-([\dK])$/.exec(rut)
  if (!match) return rut
  const [, body, checkDigit] = match
  return `${body.replace(/\B(?=(\d{3})+(?!\d))/g, '.')}-${checkDigit}`
}

// S12. Si un RUT escrito como sea (con o sin puntos, guion, espacios, k minúscula) tiene un dígito verificador
// correcto. Es la misma regla que ChileanRut en el backend, que es quien decide: esto solo avisa antes de enviar.
export function isValidRut(raw: string): boolean {
  const compact = raw.replace(/[.\s-]/g, '').toUpperCase()
  if (!/^\d{7,8}[\dK]$/.test(compact)) return false
  const body = compact.slice(0, -1)
  let sum = 0
  let factor = 2
  for (let i = body.length - 1; i >= 0; i--) {
    sum += Number(body[i]) * factor
    factor = factor === 7 ? 2 : factor + 1
  }
  const digit = 11 - (sum % 11)
  const expected = digit === 11 ? '0' : digit === 10 ? 'K' : String(digit)
  return compact.endsWith(expected)
}
