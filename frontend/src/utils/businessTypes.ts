/**
 * Etapa 4 por rubro. Los rubros, con el nombre que ven el operador y el comerciante. Las claves son las de `BusinessType`
 * en el servidor, y BusinessTemplatesTest comprueba que las dos listas sean iguales. Lo que sugiere cada rubro está en
 * `src/main/resources/rubros`.
 */
export const BUSINESS_TYPES = [
  { key: 'APPAREL', name: 'Vestuario' },
  { key: 'FOOTWEAR', name: 'Calzado' },
  { key: 'COSMETICS', name: 'Cosméticos' },
  { key: 'HARDWARE', name: 'Ferretería' },
  { key: 'FOOD', name: 'Alimentos' },
  { key: 'OTHER', name: 'Otro' },
] as const

export type BusinessType = (typeof BUSINESS_TYPES)[number]['key']

export function businessTypeName(type: BusinessType): string {
  return BUSINESS_TYPES.find(({ key }) => key === type)?.name ?? type
}
