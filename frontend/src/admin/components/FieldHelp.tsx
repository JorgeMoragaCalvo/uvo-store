import type { ReactNode } from 'react'
import { CircleHelp } from 'lucide-react'
import { Button } from '@/components/ui/button'
import { Popover, PopoverContent, PopoverTrigger } from '@/components/ui/popover'

interface FieldHelpProps {
  /** El nombre del campo, tal como lo muestra su etiqueta. */
  label: string
  children: ReactNode
}

/**
 * Botón «?» junto a la etiqueta de un campo: al hacer clic (o tocarlo en el celular) abre un globo con la
 * explicación. Se cierra con Esc o con un clic fuera. Es `type="button"` para no enviar el formulario.
 */
export default function FieldHelp({ label, children }: FieldHelpProps) {
  return (
    <Popover>
      <PopoverTrigger asChild>
        <Button type="button" variant="ghost" size="icon-xs" aria-label={`Ayuda: ${label}`} className="text-muted-foreground">
          <CircleHelp aria-hidden="true" className="size-4" />
        </Button>
      </PopoverTrigger>
      <PopoverContent aria-label={label}>
        <p className="mb-2 font-medium">{label}</p>
        <div className="flex flex-col gap-2 text-muted-foreground">{children}</div>
      </PopoverContent>
    </Popover>
  )
}
