import { useEffect, useRef, useState } from 'react'
import { toast } from 'sonner'
import { ArrowDown, ArrowUp } from 'lucide-react'
import { Button } from '@/components/ui/button'
import { Switch } from '@/components/ui/switch'
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from '@/components/ui/table'
import LoadFailed from '@/admin/components/LoadFailed'
import adminApi from '@/admin/services/adminApi'
import { hasPermission, useAdminAuthStore } from '@/admin/stores/useAdminAuthStore'
import type { SpecFilterDto } from '@/admin/types/admin'

function errorMessage(err: unknown): string | undefined {
  return (err as { message?: string } | null)?.message
}

/** Por qué una característica no aporta un filtro a la tienda, o null si sirve. */
function problem(filter: SpecFilterDto): string | null {
  if (filter.productsCount === 0) {
    return 'Ningún producto la usa todavía: aparecerá en la tienda cuando la agregues a alguno.'
  }
  if (filter.valuesCount === 0) return 'Sus valores son textos largos: no sirve como filtro.'
  return null
}

type FilterControl = 'switch' | 'up' | 'down'

/**
 * Etapa 3 por rubro. Qué características (Material, Tipo de piel) sirven de filtro en la tienda, y en qué orden. Se
 * escriben en cada producto; aquí solo se eligen. Encender, apagar y mover guardan al momento.
 */
export default function FiltersPage() {
  const user = useAdminAuthStore((state) => state.user)
  const canManage = hasPermission(user, 'products.manage')
  const [filters, setFilters] = useState<SpecFilterDto[] | null>(null)
  const [failed, setFailed] = useState(false)
  // Sube con «Reintentar».
  const [attempt, setAttempt] = useState(0)
  const saving = useRef(false)
  // Al guardar, la fila cambia de lugar y el navegador suelta el foco: se devuelve al control que se usó.
  const controls = useRef(new Map<string, HTMLButtonElement>())
  const refocus = useRef<{ key: string; control: FilterControl } | null>(null)

  useEffect(() => {
    adminApi.specFilters
      .list()
      .then(setFilters)
      .catch(() => {
        toast.error('No se pudieron cargar los filtros')
        setFailed(true)
      })
  }, [attempt])

  function retry() {
    setFailed(false)
    setAttempt((count) => count + 1)
  }

  useEffect(() => {
    if (!refocus.current) return
    const { key, control } = refocus.current
    refocus.current = null
    // La primera no sube y la última no baja: ahí queda la flecha contraria.
    const order: FilterControl[] = control === 'switch' ? ['switch'] : [control, control === 'up' ? 'down' : 'up']
    order
      .map((name) => controls.current.get(`${key}:${name}`))
      .find((button) => button && !button.disabled)
      ?.focus()
  }, [filters])

  const enabled = (filters ?? []).filter((filter) => filter.enabled)

  async function save(keys: string[], focus: { key: string; control: FilterControl }, success?: string) {
    if (saving.current) return
    saving.current = true
    try {
      const saved = await adminApi.specFilters.replace({ filters: keys })
      refocus.current = focus
      setFilters(saved)
      if (success) toast.success(success)
    } catch (err) {
      toast.error(errorMessage(err) ?? 'No se pudieron guardar los filtros')
    } finally {
      saving.current = false
    }
  }

  function toggle(filter: SpecFilterDto) {
    const keys = enabled.map((other) => other.key)
    void save(
      filter.enabled ? keys.filter((key) => key !== filter.key) : [...keys, filter.key],
      { key: filter.key, control: 'switch' },
      filter.enabled ? `«${filter.name}» ya no es un filtro de la tienda` : `«${filter.name}» ahora es un filtro de la tienda`,
    )
  }

  function move(index: number, direction: -1 | 1) {
    const keys = enabled.map((filter) => filter.key)
    const target = index + direction
    if (target < 0 || target >= keys.length) return
    const key = keys[index]
    ;[keys[index], keys[target]] = [keys[target], keys[index]]
    void save(keys, { key, control: direction === -1 ? 'up' : 'down' })
  }

  function register(key: string, control: FilterControl) {
    return (button: HTMLButtonElement | null) => {
      if (button) controls.current.set(`${key}:${control}`, button)
      else controls.current.delete(`${key}:${control}`)
    }
  }

  return (
    <div className="flex flex-col gap-4">
      <div className="flex max-w-3xl flex-col gap-1">
        <h1 className="text-2xl font-semibold">Filtros</h1>
        <p className="text-sm text-muted-foreground">
          Elige con qué características puede filtrar el comprador en la tienda. Sirve como filtro lo que se repite entre
          productos, como Material. No sirve un texto propio de cada uno, como Modo de uso.
        </p>
        <p className="text-sm text-muted-foreground">
          La marca y los atributos de las variantes, como Talla o Color, aparecen solos: no hace falta encenderlos.
        </p>
      </div>

      {failed && <LoadFailed message="No se pudieron cargar los filtros." onRetry={retry} />}
      {filters === null && !failed && <p className="text-muted-foreground">Cargando…</p>}
      {filters !== null && filters.length === 0 && (
        <p className="text-muted-foreground">
          Todavía no hay características. Agrégalas al crear o editar un producto, en la tarjeta «Características», y
          aparecerán aquí.
        </p>
      )}

      {filters !== null && filters.length > 0 && (
        <div className="rounded-lg border bg-background">
          <Table>
            <TableHeader>
              <TableRow>
                <TableHead>Característica</TableHead>
                <TableHead>Productos</TableHead>
                <TableHead>Valores distintos</TableHead>
                <TableHead>Mostrar como filtro</TableHead>
                {canManage && <TableHead className="text-right">Orden</TableHead>}
              </TableRow>
            </TableHeader>
            <TableBody>
              {filters.map((filter) => {
                const index = enabled.indexOf(filter)
                const note = problem(filter)
                const noteId = `filter-note-${filter.key}`
                return (
                  <TableRow key={filter.key}>
                    <TableCell className="whitespace-normal font-medium">
                      {filter.name}
                      {note && (
                        <p id={noteId} className="text-xs font-normal text-muted-foreground">
                          {note}
                        </p>
                      )}
                    </TableCell>
                    <TableCell className="text-muted-foreground">{filter.productsCount}</TableCell>
                    <TableCell className="text-muted-foreground">{filter.valuesCount}</TableCell>
                    <TableCell>
                      <Switch
                        ref={register(filter.key, 'switch')}
                        checked={filter.enabled}
                        // Una encendida siempre se puede apagar, aunque ya no sirva.
                        disabled={!canManage || (!filter.enabled && note !== null)}
                        aria-label={`Mostrar ${filter.name} como filtro`}
                        aria-describedby={note ? noteId : undefined}
                        onCheckedChange={() => toggle(filter)}
                      />
                    </TableCell>
                    {canManage && (
                      <TableCell>
                        {filter.enabled && (
                          <div className="flex justify-end gap-1">
                            <Button
                              ref={register(filter.key, 'up')}
                              variant="ghost"
                              size="icon"
                              disabled={index === 0}
                              aria-label={`Subir ${filter.name}`}
                              onClick={() => move(index, -1)}
                            >
                              <ArrowUp className="size-4" />
                            </Button>
                            <Button
                              ref={register(filter.key, 'down')}
                              variant="ghost"
                              size="icon"
                              disabled={index === enabled.length - 1}
                              aria-label={`Bajar ${filter.name}`}
                              onClick={() => move(index, 1)}
                            >
                              <ArrowDown className="size-4" />
                            </Button>
                          </div>
                        )}
                      </TableCell>
                    )}
                  </TableRow>
                )
              })}
            </TableBody>
          </Table>
        </div>
      )}
    </div>
  )
}
