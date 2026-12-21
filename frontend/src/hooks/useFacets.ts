import { useEffect, useState } from 'react'
import api from '../services/api'
import type { ProductFacets, ProductFilterParams } from '../types/api'

/**
 * Etapa 3 por rubro. Las opciones de los filtros con cuántos productos hay en cada una, para los filtros ya puestos.
 *
 * Mientras llegan las nuevas se conservan las anteriores, para que las casillas no desaparezcan en cada clic. Si fallan,
 * `null`: la tienda sigue con los productos y los filtros que no dependen de los conteos.
 */
export function useFacets(params: ProductFilterParams): ProductFacets | null {
  const [facets, setFacets] = useState<ProductFacets | null>(null)
  const request = JSON.stringify(params)

  useEffect(() => {
    let cancelled = false
    api.products
      .getFacets(JSON.parse(request) as ProductFilterParams)
      .then((result) => {
        if (!cancelled) setFacets(result)
      })
      .catch(() => {
        if (!cancelled) setFacets(null)
      })
    return () => {
      cancelled = true
    }
  }, [request])

  return facets
}
