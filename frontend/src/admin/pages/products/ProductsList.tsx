import { useEffect, useRef, useState } from 'react'
import { Link } from 'react-router-dom'
import { toast } from 'sonner'
import { Pencil, Plus, RotateCcw, Search, Trash2 } from 'lucide-react'
import { Button } from '@/components/ui/button'
import { Input } from '@/components/ui/input'
import { Badge } from '@/components/ui/badge'
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from '@/components/ui/table'
import {
  Select,
  SelectContent,
  SelectItem,
  SelectTrigger,
  SelectValue,
} from '@/components/ui/select'
import {
  AlertDialog,
  AlertDialogAction,
  AlertDialogCancel,
  AlertDialogContent,
  AlertDialogDescription,
  AlertDialogFooter,
  AlertDialogHeader,
  AlertDialogTitle,
  AlertDialogTrigger,
} from '@/components/ui/alert-dialog'
import DataTablePagination from '@/admin/components/DataTablePagination'
import { LoadFailedRow } from '@/admin/components/LoadFailed'
import { useAdminProductsStore } from '@/admin/stores/useAdminProductsStore'
import adminApi from '@/admin/services/adminApi'
import type { ProductDto, ProductSyncStatus } from '@/admin/types/admin'

// V40. «Descontinuados» no es un estado más de `active`: es otra vista. La lista normal no los muestra, y en esta
// solo se pueden restaurar.
const DISCONTINUED = 'discontinued'
const ACTIVE_OPTIONS = [
  { value: 'all', label: 'Todos' },
  { value: 'true', label: 'Activos' },
  { value: 'false', label: 'Inactivos' },
  { value: DISCONTINUED, label: 'Descontinuados' },
]

function errorMessage(err: unknown): string | undefined {
  return (err as { message?: string } | null)?.message
}

export default function ProductsList() {
  const headingRef = useRef<HTMLHeadingElement>(null)
  const data = useAdminProductsStore((state) => state.data)
  const loading = useAdminProductsStore((state) => state.loading)
  const failed = useAdminProductsStore((state) => state.failed)
  const fetch = useAdminProductsStore((state) => state.fetch)
  const toggleActive = useAdminProductsStore((state) => state.toggleActive)
  const remove = useAdminProductsStore((state) => state.remove)
  const restore = useAdminProductsStore((state) => state.restore)

  const [search, setSearch] = useState('')
  const [activeFilter, setActiveFilter] = useState('all')
  const [page, setPage] = useState(1)
  // Sube con «Reintentar»: repite la misma consulta.
  const [attempt, setAttempt] = useState(0)
  const showingDiscontinued = activeFilter === DISCONTINUED
  // F4. Qué productos de la página están en UvoPOS y cuáles tienen un cambio esperando o rechazado. Si la consulta
  // falla, la lista se ve igual, sin insignias.
  const [syncStatus, setSyncStatus] = useState<Record<number, ProductSyncStatus>>({})
  const pageIds = data?.content.map((product) => product.id).join(',') ?? ''

  useEffect(() => {
    if (!pageIds) return
    let cancelled = false
    adminApi.products
      .posSyncStatus(pageIds.split(',').map(Number))
      .then((statuses) => {
        if (!cancelled) setSyncStatus(Object.fromEntries(statuses.map((s) => [s.productId, s])))
      })
      .catch(() => {
        if (!cancelled) setSyncStatus({})
      })
    return () => {
      cancelled = true
    }
  }, [pageIds])

  useEffect(() => {
    fetch({
      search: search || undefined,
      active: activeFilter === 'true' || activeFilter === 'false' ? activeFilter === 'true' : undefined,
      discontinued: activeFilter === DISCONTINUED ? true : undefined,
      page,
      perPage: 15,
    }).catch(() => toast.error('No se pudieron cargar los productos'))
  }, [fetch, search, activeFilter, page, attempt])

  async function handleToggleActive(product: ProductDto) {
    try {
      const updated = await toggleActive(product.id)
      // F6. Un producto de UvoPOS no cambia aquí: el cambio queda esperando que el POS lo confirme.
      if (updated && updated.active === product.active) {
        toast.info('Enviado a UvoPOS: la tienda lo cambia cuando el POS lo confirme')
        adminApi.products
          .posSyncStatus([product.id])
          .then((statuses) => setSyncStatus((current) => ({ ...current, ...Object.fromEntries(statuses.map((s) => [s.productId, s])) })))
          .catch(() => undefined)
      }
    } catch (err) {
      toast.error(errorMessage(err) ?? 'No se pudo cambiar el estado del producto')
    }
  }

  async function handleDelete(product: ProductDto) {
    try {
      const outcome = await remove(product.id)
      toast.success(
        outcome === 'DISCONTINUED'
          ? 'Producto descontinuado: lo encuentras en el filtro «Descontinuados»'
          : 'Producto eliminado',
      )
      // PROD-24b. La fila (y con ella el botón que abrió el diálogo) ya no existe: sin esto el foco cae al
      // principio de la página. Se lleva al título de la lista.
      headingRef.current?.focus()
    } catch (err) {
      toast.error(errorMessage(err) ?? 'No se pudo eliminar el producto')
    }
  }

  async function handleRestore(product: ProductDto) {
    try {
      await restore(product.id)
      toast.success('Producto restaurado: quedó inactivo, actívalo cuando esté listo')
      headingRef.current?.focus()
    } catch (err) {
      // P. ej. su categoría también está descontinuada: el servidor dice cuál restaurar primero.
      toast.error(errorMessage(err) ?? 'No se pudo restaurar el producto')
    }
  }

  return (
    <div className="flex flex-col gap-4">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <h1 ref={headingRef} tabIndex={-1} className="text-2xl font-semibold outline-none">Productos</h1>
        <Button asChild>
          <Link to="/admin/products/new">
            <Plus className="size-4" />
            Nuevo producto
          </Link>
        </Button>
      </div>

      <div className="flex flex-wrap gap-3">
        <div className="relative w-full max-w-sm">
          <Search className="absolute top-2.5 left-2.5 size-4 text-muted-foreground" />
          <Input
            placeholder="Buscar por nombre, SKU o marca…"
            aria-label="Buscar productos"
            className="pl-8"
            value={search}
            onChange={(event) => {
              setPage(1)
              setSearch(event.target.value)
            }}
          />
        </div>
        <Select
          value={activeFilter}
          onValueChange={(value) => {
            setPage(1)
            setActiveFilter(value)
          }}
        >
          <SelectTrigger className="w-44" aria-label="Filtrar por estado">
            <SelectValue />
          </SelectTrigger>
          <SelectContent>
            {ACTIVE_OPTIONS.map((option) => (
              <SelectItem key={option.value} value={option.value}>
                {option.label}
              </SelectItem>
            ))}
          </SelectContent>
        </Select>
      </div>

      <div className="rounded-lg border bg-background">
        <Table>
          <TableHeader>
            <TableRow>
              <TableHead>Producto</TableHead>
              <TableHead>SKU</TableHead>
              <TableHead>Precio</TableHead>
              <TableHead>Stock</TableHead>
              <TableHead>Estado</TableHead>
              <TableHead className="text-right">Acciones</TableHead>
            </TableRow>
          </TableHeader>
          <TableBody>
            {loading && (
              <TableRow>
                <TableCell colSpan={6} className="py-8 text-center text-muted-foreground">
                  Cargando…
                </TableCell>
              </TableRow>
            )}
            {failed && (
              <LoadFailedRow colSpan={6} message="No se pudieron cargar los productos." onRetry={() => setAttempt((count) => count + 1)} />
            )}
            {!loading && data?.content.length === 0 && (
              <TableRow>
                <TableCell colSpan={6} className="py-8 text-center text-muted-foreground">
                  {showingDiscontinued ? 'No hay productos descontinuados.' : 'No hay productos.'}
                </TableCell>
              </TableRow>
            )}
            {!loading &&
              data?.content.map((product) => (
                <TableRow key={product.id}>
                  <TableCell>
                    <div className="flex items-center gap-3">
                      {product.featuredImage ? (
                        <img src={product.featuredImage} alt="" loading="lazy" className="size-10 rounded object-cover" />
                      ) : (
                        <div className="size-10 rounded bg-muted" />
                      )}
                      <div className="flex flex-col">
                        <span className="flex items-center gap-1 font-medium">
                          {product.name}
                          <SyncBadge status={syncStatus[product.id]} />
                        </span>
                        {product.brand && <span className="text-xs text-muted-foreground">{product.brand.name}</span>}
                      </div>
                    </div>
                  </TableCell>
                  <TableCell className="text-muted-foreground">{product.sku ?? '—'}</TableCell>
                  <TableCell>{product.formattedPrice}</TableCell>
                  <TableCell>
                    {product.productType !== 'simple' ? (
                      '—'
                    ) : product.manageStock ? (
                      product.stock
                    ) : (
                      // Con «Gestionar stock» apagado se vende sin límite: un «0» aquí parecía «agotado».
                      <span className="text-muted-foreground">Sin gestión</span>
                    )}
                  </TableCell>
                  <TableCell>
                    {showingDiscontinued ? (
                      // Un descontinuado no se activa: primero se restaura.
                      <Badge variant="outline">Descontinuado</Badge>
                    ) : (
                      // PROD-24b. Un <button> y no un <span> con onClick: el badge no se alcanzaba con el teclado.
                      <Badge asChild variant={product.active ? 'default' : 'secondary'} className="cursor-pointer">
                        <button
                          type="button"
                          onClick={() => handleToggleActive(product)}
                          aria-pressed={product.active}
                          aria-label={`Activo: ${product.name}`}
                        >
                          {product.active ? 'Activo' : 'Inactivo'}
                        </button>
                      </Badge>
                    )}
                  </TableCell>
                  <TableCell>
                    {showingDiscontinued ? (
                      <div className="flex justify-end">
                        <Button
                          variant="outline"
                          size="sm"
                          onClick={() => handleRestore(product)}
                          aria-label={`Restaurar ${product.name}`}
                        >
                          <RotateCcw className="size-4" />
                          Restaurar
                        </Button>
                      </div>
                    ) : (
                      <div className="flex justify-end gap-2">
                        <Button variant="ghost" size="icon" asChild>
                          <Link to={`/admin/products/${product.id}/edit`} aria-label={`Editar ${product.name}`}>
                            <Pencil className="size-4" />
                          </Link>
                        </Button>
                        <AlertDialog>
                          <AlertDialogTrigger asChild>
                            <Button variant="ghost" size="icon" aria-label={`Eliminar ${product.name}`}>
                              <Trash2 className="size-4 text-destructive" />
                            </Button>
                          </AlertDialogTrigger>
                          <AlertDialogContent>
                            <AlertDialogHeader>
                              <AlertDialogTitle>¿Eliminar producto?</AlertDialogTitle>
                              <AlertDialogDescription>
                                Si «{product.name}» tiene ventas o está vinculado al POS, se descontinuará en lugar de
                                eliminarse: deja de verse en la tienda y en esta lista, y conserva su historial. Si no,
                                se eliminará permanentemente.
                              </AlertDialogDescription>
                            </AlertDialogHeader>
                            <AlertDialogFooter>
                              <AlertDialogCancel>Cancelar</AlertDialogCancel>
                              <AlertDialogAction onClick={() => handleDelete(product)}>Eliminar</AlertDialogAction>
                            </AlertDialogFooter>
                          </AlertDialogContent>
                        </AlertDialog>
                      </div>
                    )}
                  </TableCell>
                </TableRow>
              ))}
          </TableBody>
        </Table>
      </div>

      {data && (
        <DataTablePagination
          page={page}
          totalPages={data.totalPages}
          totalElements={data.totalElements}
          onPageChange={setPage}
        />
      )}
    </div>
  )
}

/** F4. Vinculado a UvoPOS, y si tiene un cambio esperando la respuesta del POS, en conflicto o rechazado. */
function SyncBadge({ status }: { status?: ProductSyncStatus }) {
  if (!status) return null
  if (status.commandStatus === 'CONFLICT' || status.commandStatus === 'REJECTED') {
    return (
      <Badge variant="destructive" title="Abre el producto para ver qué pasó">
        {status.commandStatus === 'CONFLICT' ? 'Conflicto con UvoPOS' : 'Rechazado por UvoPOS'}
      </Badge>
    )
  }
  if (status.commandStatus === 'PENDING') {
    return (
      <Badge variant="secondary" title="El cambio se ve en la tienda cuando UvoPOS lo confirma">
        Pendiente en UvoPOS
      </Badge>
    )
  }
  return status.linked ? <Badge variant="outline">UvoPOS</Badge> : null
}
