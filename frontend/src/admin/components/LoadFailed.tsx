import type { MouseEvent } from 'react'
import { ArrowLeft } from 'lucide-react'
import { Button } from '@/components/ui/button'
import { TableCell, TableRow } from '@/components/ui/table'

interface LoadFailedProps {
  message: string
  /** Para que lo que queda bloqueado lo cite con aria-describedby. */
  messageId?: string
  onRetry: () => void
}

/**
 * Lo que se ve en lugar de lo que no cargó. El aviso emergente dura unos segundos; sin esto quedaban las filas de la
 * consulta anterior, o «Cargando…» para siempre.
 */
export default function LoadFailed({ message, messageId, onRetry }: LoadFailedProps) {
  function handleRetry(event: MouseEvent<HTMLButtonElement>) {
    // PROD-24b. El botón desaparece al reintentar: el foco va al contenido en vez de caer al principio de la página.
    event.currentTarget.closest('main')?.focus({ preventScroll: true })
    onRetry()
  }

  return (
    <div className="flex flex-col items-center gap-3 py-8 text-center text-muted-foreground">
      <p id={messageId}>{message}</p>
      {/* type: dentro de un formulario, sin él también lo guardaba. */}
      <Button type="button" variant="outline" size="sm" onClick={handleRetry}>
        Reintentar
      </Button>
    </div>
  )
}

interface LoadFailedPageProps extends LoadFailedProps {
  title?: string
  backLabel: string
  onBack: () => void
}

/**
 * Una ficha o un formulario cuyo registro no cargó. El formulario no se muestra: en blanco y con «Guardar», reemplazaba el
 * registro por uno vacío.
 */
export function LoadFailedPage({ title, backLabel, onBack, ...props }: LoadFailedPageProps) {
  return (
    <div>
      <div className="flex items-center gap-3">
        <Button variant="ghost" size="icon" onClick={onBack} aria-label={backLabel}>
          <ArrowLeft className="size-4" />
        </Button>
        {title && <h1 className="text-2xl font-semibold">{title}</h1>}
      </div>
      <LoadFailed {...props} />
    </div>
  )
}

/** Lo mismo, dentro de una tabla. */
export function LoadFailedRow({ colSpan, ...props }: LoadFailedProps & { colSpan: number }) {
  return (
    <TableRow>
      <TableCell colSpan={colSpan}>
        <LoadFailed {...props} />
      </TableCell>
    </TableRow>
  )
}
