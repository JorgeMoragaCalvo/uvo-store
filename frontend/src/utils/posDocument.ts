// S12. Cómo se nombra el documento que el POS emite por una venta web (contrato v2 §8.3).

const TYPE_LABELS: Record<number, string> = {
  999: 'Comprobante de venta',
  39: 'Boleta electrónica',
  41: 'Boleta exenta electrónica',
  61: 'Nota de crédito electrónica',
}

/** Contrato v2 §9: el SII le da el código 61 a la nota de crédito electrónica. */
export const CREDIT_NOTE_TYPE = 61

export function documentTypeLabel(type: number | null | undefined): string {
  if (type == null) return 'Boleta'
  return TYPE_LABELS[type] ?? `Documento ${type}`
}

/** «Boleta electrónica N° 128734», o solo el tipo si todavía no hay folio. */
export function documentTitle(type: number | null | undefined, folio: number | null | undefined): string {
  const label = documentTypeLabel(type)
  return folio == null ? label : `${label} N° ${folio}`
}
