import type { ReactNode } from 'react'
import { CircleHelp } from 'lucide-react'
import { Button } from '@/components/ui/button'
import {
  Dialog,
  DialogClose,
  DialogContent,
  DialogDescription,
  DialogFooter,
  DialogHeader,
  DialogTitle,
  DialogTrigger,
} from '@/components/ui/dialog'

interface SectionHelpProps {
  /** El título de la sección, tal como lo muestra su tarjeta. */
  title: string
  /** Una frase que resume la ayuda: es la descripción del modal. */
  summary: string
  children: ReactNode
}

/**
 * Botón «?» junto al título de una sección del panel. Abre un modal con la explicación completa, para lo que no cabe
 * en el globo de `FieldHelp`. Se cierra con «Cerrar», con Esc o con un clic fuera, y es `type="button"` para no enviar
 * el formulario. Si el texto no cabe en la pantalla, se desplaza solo el cuerpo: el título y «Cerrar» siguen a la vista.
 */
export default function SectionHelp({ title, summary, children }: SectionHelpProps) {
  return (
    <Dialog>
      <DialogTrigger asChild>
        <Button type="button" variant="ghost" size="icon-xs" aria-label={`Ayuda: ${title}`} className="text-muted-foreground">
          <CircleHelp aria-hidden="true" className="size-4" />
        </Button>
      </DialogTrigger>
      <DialogContent showCloseButton={false} className="max-h-[85vh] grid-rows-[auto_minmax(0,1fr)_auto] sm:max-w-lg">
        <DialogHeader>
          <DialogTitle>{title}</DialogTitle>
          <DialogDescription>{summary}</DialogDescription>
        </DialogHeader>
        <div className="flex flex-col gap-4 overflow-y-auto">{children}</div>
        <DialogFooter>
          <DialogClose asChild>
            <Button type="button" variant="outline">
              Cerrar
            </Button>
          </DialogClose>
        </DialogFooter>
      </DialogContent>
    </Dialog>
  )
}
