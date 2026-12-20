import { useEffect, useRef, useState } from 'react'
import { Link } from 'react-router-dom'
import { toast } from 'sonner'
import { Pencil, Plus, RotateCcw, Trash2 } from 'lucide-react'
import { Button } from '@/components/ui/button'
import { Badge } from '@/components/ui/badge'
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
import { useAdminCategoriesStore } from '@/admin/stores/useAdminCategoriesStore'
import type { CategoryDto } from '@/admin/types/admin'

function errorMessage(err: unknown): string | undefined {
  return (err as { message?: string } | null)?.message
}

export default function CategoriesList() {
  const headingRef = useRef<HTMLHeadingElement>(null)
  const categories = useAdminCategoriesStore((state) => state.categories)
  const loading = useAdminCategoriesStore((state) => state.loading)
  const failed = useAdminCategoriesStore((state) => state.failed)
  const fetch = useAdminCategoriesStore((state) => state.fetch)
  const remove = useAdminCategoriesStore((state) => state.remove)
  const restore = useAdminCategoriesStore((state) => state.restore)
  // V40. Las descontinuadas son otra vista: la lista normal no las muestra, y en esta solo se pueden restaurar.
  const [showingDiscontinued, setShowingDiscontinued] = useState(false)
  // Sube con «Reintentar»: repite la misma consulta.
  const [attempt, setAttempt] = useState(0)

  useEffect(() => {
    fetch(showingDiscontinued).catch(() => toast.error('No se pudieron cargar las categorías'))
  }, [fetch, showingDiscontinued, attempt])

  async function handleDelete(category: CategoryDto) {
    try {
      const outcome = await remove(category.id)
      toast.success(
        outcome === 'DISCONTINUED'
          ? 'Categoría descontinuada: la encuentras en «Ver descontinuadas»'
          : 'Categoría eliminada',
      )
      // PROD-24b. La fila (y con ella el botón que abrió el diálogo) ya no existe: sin esto el foco cae al
      // principio de la página. Se lleva al título de la lista.
      headingRef.current?.focus()
    } catch (err) {
      // Con productos o subcategorías vigentes dentro, el servidor dice cuántos quedan.
      toast.error(errorMessage(err) ?? 'No se pudo eliminar la categoría')
    }
  }

  async function handleRestore(category: CategoryDto) {
    try {
      await restore(category.id)
      toast.success('Categoría restaurada: quedó inactiva, actívala cuando esté lista')
      headingRef.current?.focus()
    } catch (err) {
      // P. ej. su categoría padre también está descontinuada: el servidor dice cuál restaurar primero.
      toast.error(errorMessage(err) ?? 'No se pudo restaurar la categoría')
    }
  }

  return (
    <div className="flex flex-col gap-4">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <h1 ref={headingRef} tabIndex={-1} className="text-2xl font-semibold outline-none">Categorías</h1>
        <div className="flex flex-wrap gap-2">
          <Button
            variant="outline"
            aria-pressed={showingDiscontinued}
            onClick={() => setShowingDiscontinued((value) => !value)}
          >
            Ver descontinuadas
          </Button>
          <Button asChild>
            <Link to="/admin/categories/new">
              <Plus className="size-4" />
              Nueva categoría
            </Link>
          </Button>
        </div>
      </div>

      <div className="rounded-lg border bg-background">
        <Table>
          <TableHeader>
            <TableRow>
              <TableHead>Categoría</TableHead>
              <TableHead>Padre</TableHead>
              <TableHead>Productos</TableHead>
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
              <LoadFailedRow colSpan={5} message="No se pudieron cargar las categorías." onRetry={() => setAttempt((count) => count + 1)} />
            )}
            {!loading && !failed && categories.length === 0 && (
              <TableRow>
                <TableCell colSpan={5} className="py-8 text-center text-muted-foreground">
                  {showingDiscontinued ? 'No hay categorías descontinuadas.' : 'No hay categorías.'}
                </TableCell>
              </TableRow>
            )}
            {!loading &&
              categories.map((category) => (
                <TableRow key={category.id}>
                  <TableCell>
                    <div className="flex items-center gap-3">
                      {category.image ? (
                        <img src={category.image} alt="" loading="lazy" className="size-10 rounded object-cover" />
                      ) : (
                        <div className="size-10 rounded bg-muted" />
                      )}
                      <span className="font-medium">{category.name}</span>
                    </div>
                  </TableCell>
                  <TableCell className="text-muted-foreground">{category.parent?.name ?? '—'}</TableCell>
                  <TableCell>{category.productsCount}</TableCell>
                  <TableCell>
                    {showingDiscontinued ? (
                      <Badge variant="outline">Descontinuada</Badge>
                    ) : (
                      <Badge variant={category.active ? 'default' : 'secondary'}>
                        {category.active ? 'Activa' : 'Inactiva'}
                      </Badge>
                    )}
                  </TableCell>
                  <TableCell>
                    {showingDiscontinued ? (
                      <div className="flex justify-end">
                        <Button
                          variant="outline"
                          size="sm"
                          onClick={() => handleRestore(category)}
                          aria-label={`Restaurar ${category.name}`}
                        >
                          <RotateCcw className="size-4" />
                          Restaurar
                        </Button>
                      </div>
                    ) : (
                      <div className="flex justify-end gap-2">
                        <Button variant="ghost" size="icon" asChild>
                          <Link to={`/admin/categories/${category.id}/edit`} aria-label={`Editar ${category.name}`}>
                            <Pencil className="size-4" />
                          </Link>
                        </Button>
                        <AlertDialog>
                          <AlertDialogTrigger asChild>
                            <Button variant="ghost" size="icon" aria-label={`Eliminar ${category.name}`}>
                              <Trash2 className="size-4 text-destructive" />
                            </Button>
                          </AlertDialogTrigger>
                          <AlertDialogContent>
                            <AlertDialogHeader>
                              <AlertDialogTitle>¿Eliminar categoría?</AlertDialogTitle>
                              <AlertDialogDescription>
                                Si «{category.name}» está vacía, se eliminará permanentemente. Si solo contiene
                                productos o subcategorías descontinuados, se descontinuará: deja de verse en la tienda
                                y en esta lista, y los reportes conservan su nombre.
                              </AlertDialogDescription>
                            </AlertDialogHeader>
                            <AlertDialogFooter>
                              <AlertDialogCancel>Cancelar</AlertDialogCancel>
                              <AlertDialogAction onClick={() => handleDelete(category)}>Eliminar</AlertDialogAction>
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
    </div>
  )
}
