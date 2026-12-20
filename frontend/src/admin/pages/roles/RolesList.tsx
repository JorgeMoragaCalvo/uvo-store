import { useEffect, useRef, useState } from 'react'
import { Link } from 'react-router-dom'
import { toast } from 'sonner'
import { Pencil, Plus, Trash2 } from 'lucide-react'
import { Button } from '@/components/ui/button'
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
import { LoadFailedRow } from '@/admin/components/LoadFailed'
import { useAdminRolesStore } from '@/admin/stores/useAdminRolesStore'
import type { RoleDto } from '@/admin/types/admin'

export default function RolesList() {
  const headingRef = useRef<HTMLHeadingElement>(null)
  const roles = useAdminRolesStore((state) => state.roles)
  const loading = useAdminRolesStore((state) => state.loading)
  const failed = useAdminRolesStore((state) => state.failed)
  const fetch = useAdminRolesStore((state) => state.fetch)
  const remove = useAdminRolesStore((state) => state.remove)
  // Sube con «Reintentar».
  const [attempt, setAttempt] = useState(0)

  useEffect(() => {
    fetch().catch(() => toast.error('No se pudieron cargar los roles'))
  }, [fetch, attempt])

  async function handleDelete(role: RoleDto) {
    try {
      await remove(role.id)
      toast.success('Rol eliminado')
      // PROD-24b. La fila (y con ella el botón que abrió el diálogo) ya no existe: sin esto el foco cae al
      // principio de la página. Se lleva al título de la lista.
      headingRef.current?.focus()
    } catch (err) {
      const message = (err as { message?: string })?.message
      toast.error(message ?? 'No se pudo eliminar el rol')
    }
  }

  return (
    <div className="flex flex-col gap-4">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <h1 ref={headingRef} tabIndex={-1} className="text-2xl font-semibold outline-none">Roles</h1>
        <Button asChild>
          <Link to="/admin/roles/new">
            <Plus className="size-4" />
            Nuevo rol
          </Link>
        </Button>
      </div>

      <div className="rounded-lg border bg-background">
        <Table>
          <TableHeader>
            <TableRow>
              <TableHead>Rol</TableHead>
              <TableHead>Permisos</TableHead>
              <TableHead className="text-right">Acciones</TableHead>
            </TableRow>
          </TableHeader>
          <TableBody>
            {loading && (
              <TableRow>
                <TableCell colSpan={3} className="py-8 text-center text-muted-foreground">
                  Cargando…
                </TableCell>
              </TableRow>
            )}
            {failed && (
              <LoadFailedRow colSpan={3} message="No se pudieron cargar los roles." onRetry={() => setAttempt((count) => count + 1)} />
            )}
            {!loading && !failed && roles.length === 0 && (
              <TableRow>
                <TableCell colSpan={3} className="py-8 text-center text-muted-foreground">
                  No hay roles.
                </TableCell>
              </TableRow>
            )}
            {!loading &&
              !failed &&
              roles.map((role) => (
                <TableRow key={role.id}>
                  <TableCell className="font-medium">{role.name}</TableCell>
                  <TableCell className="text-muted-foreground">
                    {role.permissions.length} permiso{role.permissions.length === 1 ? '' : 's'}
                  </TableCell>
                  <TableCell>
                    <div className="flex justify-end gap-2">
                      <Button variant="ghost" size="icon" asChild>
                        <Link to={`/admin/roles/${role.id}/edit`} aria-label={`Editar ${role.name}`}>
                          <Pencil className="size-4" />
                        </Link>
                      </Button>
                      <AlertDialog>
                        <AlertDialogTrigger asChild>
                          <Button variant="ghost" size="icon" aria-label={`Eliminar ${role.name}`}>
                            <Trash2 className="size-4 text-destructive" />
                          </Button>
                        </AlertDialogTrigger>
                        <AlertDialogContent>
                          <AlertDialogHeader>
                            <AlertDialogTitle>¿Eliminar rol?</AlertDialogTitle>
                            <AlertDialogDescription>
                              Esta acción eliminará «{role.name}» permanentemente. Los usuarios con este rol quedarán sin él.
                            </AlertDialogDescription>
                          </AlertDialogHeader>
                          <AlertDialogFooter>
                            <AlertDialogCancel>Cancelar</AlertDialogCancel>
                            <AlertDialogAction onClick={() => handleDelete(role)}>Eliminar</AlertDialogAction>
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
    </div>
  )
}
