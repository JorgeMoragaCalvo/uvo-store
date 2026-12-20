import { useEffect, useRef, useState } from 'react'
import { Link } from 'react-router-dom'
import { toast } from 'sonner'
import { MailPlus, Pencil, Plus, Search, Trash2 } from 'lucide-react'
import { Input } from '@/components/ui/input'
import { Button } from '@/components/ui/button'
import { Badge } from '@/components/ui/badge'
import { Switch } from '@/components/ui/switch'
import { Avatar, AvatarFallback, AvatarImage } from '@/components/ui/avatar'
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from '@/components/ui/table'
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
import { useAdminUsersStore } from '@/admin/stores/useAdminUsersStore'
import type { AdminUserDto } from '@/admin/types/admin'

// PROD-06. La fecha la calcula el servidor con el TTL que él mismo decide (AdminInvitationPolicy), así
// que aquí solo se compara: el panel no lleva una segunda copia del plazo que pudiera discrepar.
function isExpired(user: AdminUserDto): boolean {
  return user.invitationExpiresAt !== null && new Date(user.invitationExpiresAt) <= new Date()
}

export default function UsersList() {
  const headingRef = useRef<HTMLHeadingElement>(null)
  const data = useAdminUsersStore((state) => state.data)
  const loading = useAdminUsersStore((state) => state.loading)
  const failed = useAdminUsersStore((state) => state.failed)
  const fetchList = useAdminUsersStore((state) => state.fetchList)
  const remove = useAdminUsersStore((state) => state.remove)
  const toggleStatus = useAdminUsersStore((state) => state.toggleStatus)
  const resendInvitation = useAdminUsersStore((state) => state.resendInvitation)

  const [search, setSearch] = useState('')
  const [page, setPage] = useState(1)
  // Sube con «Reintentar»: repite la misma consulta.
  const [attempt, setAttempt] = useState(0)
  // PROD-06: el id que se está reenviando, para no dejar pulsar dos veces mientras el correo sale.
  const [resending, setResending] = useState<number | null>(null)

  useEffect(() => {
    fetchList({ search: search || undefined, page }).catch(() => toast.error('No se pudieron cargar los usuarios'))
  }, [fetchList, search, page, attempt])

  async function handleDelete(user: AdminUserDto) {
    try {
      await remove(user.id)
      toast.success('Usuario eliminado')
      // PROD-24b. La fila (y con ella el botón que abrió el diálogo) ya no existe: sin esto el foco cae al
      // principio de la página. Se lleva al título de la lista.
      headingRef.current?.focus()
    } catch (err) {
      const message = (err as { message?: string })?.message
      toast.error(message ?? 'No se pudo eliminar el usuario')
    }
  }

  async function handleToggle(user: AdminUserDto) {
    try {
      await toggleStatus(user.id)
    } catch (err) {
      const message = (err as { message?: string })?.message
      toast.error(message ?? 'No se pudo cambiar el estado del usuario')
    }
  }

  // PROD-06. Antes, si los 7 días de la invitación se agotaban, la única salida era borrar al usuario y
  // crearlo otra vez. El mensaje del servidor es el que importa aquí: dice si ya tiene contraseña, si
  // está desactivado, o cuántos minutos faltan para poder reenviar.
  async function handleResend(user: AdminUserDto) {
    setResending(user.id)
    try {
      await resendInvitation(user.id)
      toast.success(`Invitación reenviada a ${user.email}`)
    } catch (err) {
      const message = (err as { message?: string })?.message
      toast.error(message ?? 'No se pudo reenviar la invitación')
    } finally {
      setResending(null)
    }
  }

  return (
    <div className="flex flex-col gap-4">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <h1 ref={headingRef} tabIndex={-1} className="text-2xl font-semibold outline-none">Usuarios</h1>
        <Button asChild>
          <Link to="/admin/users/new">
            <Plus className="size-4" />
            Nuevo usuario
          </Link>
        </Button>
      </div>

      <div className="relative w-full max-w-sm">
        <Search className="absolute top-2.5 left-2.5 size-4 text-muted-foreground" />
        <Input
          placeholder="Buscar por nombre o email…"
          aria-label="Buscar usuarios"
          className="pl-8"
          value={search}
          onChange={(event) => {
            setPage(1)
            setSearch(event.target.value)
          }}
        />
      </div>

      <div className="rounded-lg border bg-background">
        <Table>
          <TableHeader>
            <TableRow>
              <TableHead>Usuario</TableHead>
              <TableHead>Roles</TableHead>
              <TableHead>Último acceso</TableHead>
              <TableHead>Estado</TableHead>
              <TableHead className="text-right">Acciones</TableHead>
            </TableRow>
          </TableHeader>
          <TableBody>
            {loading && (
              <TableRow>
                <TableCell colSpan={5} className="py-8 text-center text-muted-foreground">
                  Cargando…
                </TableCell>
              </TableRow>
            )}
            {failed && (
              <LoadFailedRow colSpan={5} message="No se pudieron cargar los usuarios." onRetry={() => setAttempt((count) => count + 1)} />
            )}
            {!loading && data?.content.length === 0 && (
              <TableRow>
                <TableCell colSpan={5} className="py-8 text-center text-muted-foreground">
                  No hay usuarios.
                </TableCell>
              </TableRow>
            )}
            {!loading &&
              data?.content.map((user) => (
                <TableRow key={user.id}>
                  <TableCell>
                    <div className="flex items-center gap-3">
                      <Avatar className="size-9">
                        <AvatarImage src={user.avatar ?? undefined} alt={user.name} />
                        <AvatarFallback>{user.name.slice(0, 2).toUpperCase()}</AvatarFallback>
                      </Avatar>
                      <div>
                        <p className="font-medium">{user.name}</p>
                        <p className="text-sm text-muted-foreground">{user.email}</p>
                      </div>
                    </div>
                  </TableCell>
                  <TableCell>
                    <div className="flex flex-wrap gap-1">
                      {user.roles.length === 0 && <span className="text-muted-foreground">—</span>}
                      {user.roles.map((role) => (
                        <Badge key={role.id} variant="outline">
                          {role.name}
                        </Badge>
                      ))}
                    </div>
                  </TableCell>
                  <TableCell className="text-muted-foreground">
                    {user.lastLoginAt ? new Date(user.lastLoginAt).toLocaleString('es-CL') : 'Nunca'}
                  </TableCell>
                  <TableCell>
                    <div className="flex flex-wrap items-center gap-2">
                      <Switch checked={user.active} onCheckedChange={() => handleToggle(user)} aria-label={`Activar ${user.name}`} />
                      <Badge variant={user.active ? 'default' : 'secondary'}>{user.active ? 'Activo' : 'Inactivo'}</Badge>
                      {/* PROD-06: sin esto no hay forma de distinguir a quien nunca ha entrado de quien
                          simplemente no entra hace tiempo, y el botón de reenviar no tendría a quién
                          ofrecerse. La caducidad la calcula el servidor. */}
                      {user.invitationPending && (
                        <Badge variant="outline">
                          {isExpired(user) ? 'Invitación caducada' : 'Invitación pendiente'}
                        </Badge>
                      )}
                    </div>
                  </TableCell>
                  <TableCell>
                    <div className="flex justify-end gap-2">
                      {user.invitationPending && (
                        <Button
                          variant="ghost"
                          size="icon"
                          title="Reenviar invitación"
                          aria-label={`Reenviar invitación a ${user.email}`}
                          disabled={resending === user.id}
                          onClick={() => handleResend(user)}
                        >
                          <MailPlus className="size-4" />
                        </Button>
                      )}
                      <Button variant="ghost" size="icon" asChild>
                        <Link to={`/admin/users/${user.id}/edit`} aria-label={`Editar ${user.name}`}>
                          <Pencil className="size-4" />
                        </Link>
                      </Button>
                      <AlertDialog>
                        <AlertDialogTrigger asChild>
                          <Button variant="ghost" size="icon" aria-label={`Eliminar ${user.name}`}>
                            <Trash2 className="size-4 text-destructive" />
                          </Button>
                        </AlertDialogTrigger>
                        <AlertDialogContent>
                          <AlertDialogHeader>
                            <AlertDialogTitle>¿Eliminar usuario?</AlertDialogTitle>
                            <AlertDialogDescription>Esta acción eliminará a «{user.name}» permanentemente.</AlertDialogDescription>
                          </AlertDialogHeader>
                          <AlertDialogFooter>
                            <AlertDialogCancel>Cancelar</AlertDialogCancel>
                            <AlertDialogAction onClick={() => handleDelete(user)}>Eliminar</AlertDialogAction>
                          </AlertDialogFooter>
                        </AlertDialogContent>
                      </AlertDialog>
                    </div>
                  </TableCell>
                </TableRow>
              ))}
          </TableBody>
        </Table>
      </div>

      {data && (
        <DataTablePagination page={page} totalPages={data.totalPages} totalElements={data.totalElements} onPageChange={setPage} />
      )}
    </div>
  )
}
