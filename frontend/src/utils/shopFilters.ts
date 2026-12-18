import type { Category, Product, ProductFacets, ProductFilterParams } from '../types/api'
import { formatCurrency } from './currency'

// Etapa 3 por rubro. Los filtros de la tienda viven en la URL, para que un enlace compartido muestre lo mismo:
//   /shop?brand=nike&brand=adidas&attr=talla:m&spec=material:algodon&in_stock=true
// Un filtro con varias opciones repite su parámetro: un valor puede llevar coma («2,5 mm»).

/** Los filtros de la URL que admiten varias opciones. */
export type OptionParam = 'brand' | 'attr' | 'spec'

export interface ShopFilters {
  category: string
  search: string
  minPrice: string
  maxPrice: string
  inStock: boolean
  onSale: boolean
  /** Slugs: `nike`. */
  brand: string[]
  /** `atributo:valor`, los dos por su slug: `talla:m`. */
  attr: string[]
  /** `característica:valor`, los dos por su clave: `material:algodon`. */
  spec: string[]
}

/** Un filtro puesto, como se muestra sobre los productos. `remove` lo saca de los parámetros de la URL. */
export interface ActiveFilter {
  key: string
  label: string
  remove: (params: URLSearchParams) => void
}

/** Sin tildes y en minúsculas, como guarda el servidor las claves de las características (SpecKeys). */
function plain(text: string): string {
  return text.normalize('NFD').replace(/\p{M}/gu, '').toLowerCase()
}

/** La opción con la clave que usa el servidor, o '' si no sirve. Un enlace escrito a mano puede traer «Material:Algodón». */
function optionKey(name: OptionParam, value: string): string {
  if (name === 'brand') return value.trim()
  // El primer «:» separa: el valor de una característica puede llevar otro («Proporción: 1:2»).
  const colon = value.indexOf(':')
  const [group, option] = [value.slice(0, Math.max(colon, 0)), value.slice(colon + 1)].map((part) => plain(part).trim())
  const groupKey = name === 'spec' ? group.replace(/[^a-z0-9]+/g, '-').replace(/^-|-$/g, '') : group
  return groupKey && option ? `${groupKey}:${option.replace(/\s+/g, ' ')}` : ''
}

/** Las opciones de un parámetro repetible. Lo vacío o sin «:» se ignora, igual que en el servidor. */
function options(params: URLSearchParams, name: OptionParam): string[] {
  return [...new Set(params.getAll(name).map((value) => optionKey(name, value)))].filter((key) => key !== '')
}

function price(params: URLSearchParams, name: string): string {
  const value = params.get(name) ?? ''
  return value.trim() !== '' && Number.isFinite(Number(value)) ? value : ''
}

/** Los filtros de la URL. En `/category/:slug` la categoría viene de la ruta y manda sobre `?category=`. */
export function readShopFilters(params: URLSearchParams, categorySlug?: string): ShopFilters {
  return {
    category: categorySlug ?? params.get('category') ?? '',
    search: params.get('search') ?? '',
    minPrice: price(params, 'min_price'),
    maxPrice: price(params, 'max_price'),
    inStock: params.get('in_stock') === 'true',
    onSale: params.get('on_sale') === 'true',
    brand: options(params, 'brand'),
    attr: options(params, 'attr'),
    spec: options(params, 'spec'),
  }
}

/** Lo que se le pide a la API: igual para los productos y para los conteos, que si no, no calzarían. */
export function toFilterParams(filters: ShopFilters): ProductFilterParams {
  return {
    search: filters.search || undefined,
    category: filters.category || undefined,
    brand: filters.brand.length > 0 ? filters.brand : undefined,
    attr: filters.attr.length > 0 ? filters.attr : undefined,
    spec: filters.spec.length > 0 ? filters.spec : undefined,
    in_stock: filters.inStock || undefined,
    on_sale: filters.onSale || undefined,
    min_price: filters.minPrice ? Number(filters.minPrice) : undefined,
    max_price: filters.maxPrice ? Number(filters.maxPrice) : undefined,
  }
}

/** Marca o desmarca una opción de un filtro repetible, sin tocar las demás. */
export function toggleOption(params: URLSearchParams, name: OptionParam, value: string): void {
  const current = options(params, name)
  const next = current.includes(value) ? current.filter((other) => other !== value) : [...current, value]
  params.delete(name)
  next.forEach((other) => params.append(name, other))
}

export function setParam(params: URLSearchParams, name: string, value: string | null): void {
  if (value) params.set(name, value)
  else params.delete(name)
}

function priceLabel(min: string, max: string): string {
  const [from, to] = [min, max].map((value) => formatCurrency(Number(value)))
  if (min && max) return `Precio: ${from} a ${to}`
  return min ? `Precio: desde ${from}` : `Precio: hasta ${to}`
}

/**
 * Los filtros puestos, en el orden en que están al costado. La categoría de `/category/:slug` no cuenta: es la página.
 *
 * La URL trae claves («nike», «talla:m»); los nombres vienen en los conteos. Mientras llegan, o si fallan, el de la marca
 * sale de los productos y los demás quedan con su clave: el filtro se tiene que poder quitar igual.
 */
export function activeFilters(
  filters: ShopFilters,
  names: { facets: ProductFacets | null; categories: Category[]; products: Product[]; categoryIsPage: boolean },
): ActiveFilter[] {
  const active: ActiveFilter[] = []
  const { facets, categories, products } = names

  if (filters.search) {
    active.push({ key: 'search', label: `Búsqueda: ${filters.search}`, remove: (params) => params.delete('search') })
  }
  if (filters.category && !names.categoryIsPage) {
    const name = categories.find((category) => category.slug === filters.category)?.name ?? filters.category
    active.push({ key: 'category', label: `Categoría: ${name}`, remove: (params) => params.delete('category') })
  }
  if (filters.minPrice || filters.maxPrice) {
    active.push({
      key: 'price',
      label: priceLabel(filters.minPrice, filters.maxPrice),
      remove: (params) => {
        params.delete('min_price')
        params.delete('max_price')
      },
    })
  }
  if (filters.inStock) {
    active.push({ key: 'in_stock', label: 'Solo en stock', remove: (params) => params.delete('in_stock') })
  }
  if (filters.onSale) {
    active.push({ key: 'on_sale', label: 'En oferta', remove: (params) => params.delete('on_sale') })
  }
  for (const slug of filters.brand) {
    const name =
      facets?.brands.find((option) => option.key === slug)?.name ??
      products.find((product) => product.brand?.slug === slug)?.brand?.name ??
      slug
    active.push({ key: `brand:${slug}`, label: `Marca: ${name}`, remove: (params) => toggleOption(params, 'brand', slug) })
  }
  for (const [param, groups] of [
    ['attr', facets?.attributes],
    ['spec', facets?.specs],
  ] as const) {
    for (const pair of filters[param]) {
      const colon = pair.indexOf(':')
      const [groupKey, valueKey] = [pair.slice(0, colon), pair.slice(colon + 1)]
      const group = groups?.find((candidate) => candidate.key === groupKey)
      const name = group?.options.find((option) => option.key === valueKey)?.name ?? valueKey
      active.push({
        key: `${param}:${pair}`,
        label: `${group?.name ?? groupKey}: ${name}`,
        remove: (params) => toggleOption(params, param, pair),
      })
    }
  }
  return active
}

/** «12 productos», «1 producto». */
export function productCount(total: number): string {
  return `${total.toLocaleString('es-CL')} ${total === 1 ? 'producto' : 'productos'}`
}
