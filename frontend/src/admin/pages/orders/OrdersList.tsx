import { useEffect, useState } from 'react'
import { Link } from 'react-router-dom'
import { toast } from 'sonner'
import { Search } from 'lucide-react'
import { Input } from '@/components/ui/input'
import { Label } from '@/components/ui/label'
import { Button } from '@/components/ui/button'
import { Badge } from '@/components/ui/badge'
import { formatDeliveryDate } from '@/utils/deliveryDate'
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from '@/components/ui/table'
import { Tabs, TabsContent, TabsList, TabsTrigger } from '@/components/ui/tabs'
import DataTablePagination from '@/admin/components/DataTablePagination'
import { LoadFailedRow } from '@/admin/components/LoadFailed'
import { useAdminOrdersStore } from '@/admin/stores/useAdminOrdersStore'

const TABS = [
  { value: 'all', label: 'Todas' },
  { value: 'pending', label: 'Pendientes' },
  { value: 'paid', label: 'Pagadas' },
  { value: 'processing', label: 'En proceso' },
  { value: 'shipped', label: 'Enviadas' },
  { value: 'cancelled', label: 'Canceladas' },
  // GAP-03: cobradas sin stock que esperan reposición, liberación o reembolso.
  { value: 'stock', label: 'Sin stock' },
]

const STATUS_VARIANT: Record<string, 'default' | 'secondary' | 'destructive' | 'outline'> = {
  PENDING: 'outline',
  PROCESSING: 'secondary',
  SHIPPED: 'secondary',
  DELIVERED: 'default',
  CANCELLED: 'destructive',
}

function formatCurrency(value: number) {
  return new Intl.NumberFormat('es-CL', { style: 'currency', currency: 'CLP' }).format(value)
}

export default function OrdersList() {
  const data = useAdminOrdersStore((state) => state.data)
  const loading = useAdminOrdersStore((state) => state.loading)
  const failed = useAdminOrdersStore((state) => state.failed)
  const fetchList = useAdminOrdersStore((state) => state.fetchList)

  const [tab, setTab] = useState('all')
  const [search, setSearch] = useState('')
  // V47. AAAA-MM-DD: las órdenes para entregar o retirar ese día. Vacío, todas.
  const [deliveryDate, setDeliveryDate] = useState('')
  const [page, setPage] = useState(1)
  // Sube con «Reintentar»: repite la misma consulta.
  const [attempt, setAttempt] = useState(0)

  useEffect(() => {
    fetchList({ tab, search: search || undefined, deliveryDate: deliveryDate || undefined, page }).catch(() =>
      toast.error('No se pudieron cargar las órdenes'),
    )
  }, [fetchList, tab, search, deliveryDate, page, attempt])

  return (
    <div className="flex flex-col gap-4">
      <h1 className="text-2xl font-semibold">Órdenes</h1>

      <Tabs
        className="gap-4"
        value={tab}
        onValueChange={(value) => {
          setPage(1)
          setTab(value)
        }}
      >
        {/* Las seis pestañas no caben en un celular y hacían desplazar toda la página de lado: se
            desplazan solas dentro de esta franja. */}
        <div className="max-w-full overflow-x-auto">
          <TabsList>
            {TABS.map((item) => (
              <TabsTrigger key={item.value} value={item.value}>
                {item.label}
              </TabsTrigger>
            ))}
          </TabsList>
        </div>

        {/* Un solo panel, el de la pestaña elegida, con la lista filtrada. Antes no había ninguno: la pestaña activa
            decía controlar un panel que no existía (aria-controls), y un lector de pantalla no tenía adónde ir. */}
        <TabsContent value={tab} className="flex flex-col gap-4">
          <div className="flex flex-wrap items-end gap-3">
            <div className="relative w-full max-w-sm">
              <Search className="absolute top-2.5 left-2.5 size-4 text-muted-foreground" />
              <Input
                placeholder="Buscar por N° de orden, cliente…"
                aria-label="Buscar órdenes"
                className="pl-8"
                value={search}
                onChange={(event) => {
                  setPage(1)
                  setSearch(event.target.value)
                }}
              />
            </div>
            <div className="flex items-end gap-2">
              <div className="flex flex-col gap-1">
                <Label htmlFor="deliveryDateFilter">Día de entrega o retiro</Label>
                <Input
                  id="deliveryDateFilter"
                  type="date"
                  className="w-auto"
                  value={deliveryDate}
                  onChange={(event) => {
                    setPage(1)
                    setDeliveryDate(event.target.value)
                  }}
                />
              </div>
              {deliveryDate && (
                <Button
                  type="button"
                  variant="ghost"
                  onClick={() => {
                    setPage(1)
                    setDeliveryDate('')
                  }}
                >
                  Todos los días
                </Button>
              )}
            </div>
          </div>

          <div className="rounded-lg border bg-background">
            <Table>
              <TableHeader>
                <TableRow>
                  <TableHead>Orden</TableHead>
                  <TableHead>Cliente</TableHead>
                  <TableHead>Total</TableHead>
                  <TableHead>Estado</TableHead>
                  <TableHead>Pago</TableHead>
                  <TableHead>Fecha</TableHead>
                  <TableHead>Entrega</TableHead>
                </TableRow>
              </TableHeader>
              <TableBody>
                {loading && (
                  <TableRow>
                    <TableCell colSpan={7} className="py-8 text-center text-muted-foreground">
                      Cargando…
                    </TableCell>
                  </TableRow>
                )}
                {failed && (
                  <LoadFailedRow colSpan={7} message="No se pudieron cargar las órdenes." onRetry={() => setAttempt((count) => count + 1)} />
                )}
                {!loading && data?.content.length === 0 && (
                  <TableRow>
                    <TableCell colSpan={7} className="py-8 text-center text-muted-foreground">
                      No hay órdenes.
                    </TableCell>
                  </TableRow>
                )}
                {!loading &&
                  data?.content.map((order) => (
                    <TableRow key={order.id}>
                      <TableCell>
                        <Link to={`/admin/orders/${order.id}`} className="font-medium hover:underline">
                          {order.orderNumber}
                        </Link>
                      </TableCell>
                      <TableCell className="text-muted-foreground">
                        {order.customerFirstName} {order.customerLastName}
                      </TableCell>
                      <TableCell>{formatCurrency(order.total)}</TableCell>
                      <TableCell>
                        <div className="flex flex-wrap gap-1">
                          <Badge variant={STATUS_VARIANT[order.status] ?? 'outline'}>{order.status}</Badge>
                          {order.stockShortage && <Badge variant="destructive">Sin stock</Badge>}
                        </div>
                      </TableCell>
                      <TableCell className="text-muted-foreground">{order.paymentStatus}</TableCell>
                      <TableCell className="text-muted-foreground">
                        {new Date(order.createdAt).toLocaleDateString('es-CL')}
                      </TableCell>
                      {/* V47. El día que eligió el comprador, si su envío lo pedía. */}
                      <TableCell className="text-muted-foreground first-letter:uppercase">
                        {order.deliveryDate ? formatDeliveryDate(order.deliveryDate) : '—'}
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
        </TabsContent>
      </Tabs>
    </div>
  )
}
