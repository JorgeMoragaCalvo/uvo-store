import { useRef, useState } from 'react'
import { toast } from 'sonner'
import { Button } from '@/components/ui/button'
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '@/components/ui/card'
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
import { Label } from '@/components/ui/label'
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from '@/components/ui/select'
import adminApi from '@/admin/services/adminApi'
import { hasPermission, useAdminAuthStore } from '@/admin/stores/useAdminAuthStore'
import type { BusinessTypeDto, MissingAttribute } from '@/admin/types/admin'
import { BUSINESS_TYPES, businessTypeName, type BusinessType } from '@/utils/businessTypes'

function errorMessage(err: unknown): string | undefined {
  return (err as { message?: string } | null)?.message
}

function MissingValues({ attribute }: { attribute: MissingAttribute }) {
  if (attribute.values.length === 0) {
    return <span className="text-muted-foreground">sin valores: los agregas tú en «Atributos»</span>
  }
  return (
    <span className="flex flex-wrap gap-x-3 gap-y-1">
      {attribute.values.map(({ value, colorHex }) => (
        <span key={value} className="inline-flex items-center gap-1.5">
          {colorHex && (
            <span
              aria-hidden="true"
              className="inline-block size-4 rounded-full border"
              style={{ backgroundColor: colorHex }}
            />
          )}
          {value}
        </span>
      ))}
    </span>
  )
}

/**
 * Etapa 4 por rubro. El rubro de la tienda y lo que sugiere su plantilla. Va fuera del formulario de la página porque no
 * espera a «Guardar cambios»: el rubro se guarda al elegirlo, y lo sugerido se crea solo después de ver qué es.
 */
export default function BusinessTypeCard({
  business,
  onChange,
}: {
  business: BusinessTypeDto
  onChange: (business: BusinessTypeDto) => void
}) {
  const user = useAdminAuthStore((state) => state.user)
  const canChoose = hasPermission(user, 'settings.manage')
  const canAdd = hasPermission(user, 'products.manage')
  const [busy, setBusy] = useState(false)
  const [open, setOpen] = useState(false)
  const statusRef = useRef<HTMLParagraphElement>(null)

  const name = businessTypeName(business.businessType)
  const complete = business.attributes.length === 0 && business.filters.length === 0

  async function choose(type: BusinessType) {
    if (busy) return
    setBusy(true)
    try {
      onChange(await adminApi.businessType.update({ businessType: type }))
      toast.success(`Rubro guardado: ${businessTypeName(type)}`)
    } catch (err) {
      toast.error(errorMessage(err) ?? 'No se pudo guardar el rubro')
    } finally {
      setBusy(false)
    }
  }

  async function add() {
    setBusy(true)
    try {
      onChange(await adminApi.businessType.addSuggestions())
      toast.success(`Se agregó lo sugerido para ${name}`)
      setOpen(false)
    } catch (err) {
      toast.error(errorMessage(err) ?? 'No se pudo agregar lo sugerido')
    } finally {
      setBusy(false)
    }
  }

  return (
    <Card>
      <CardHeader>
        <CardTitle>Rubro</CardTitle>
        <CardDescription>
          Con el rubro, el panel te sugiere atributos, características, filtros y beneficios. Puedes vender lo que quieras.
        </CardDescription>
      </CardHeader>
      <CardContent className="flex flex-col gap-4">
        <div className="flex flex-col gap-2 sm:max-w-sm">
          <Label htmlFor="businessType">Rubro de la tienda</Label>
          <Select
            value={business.businessType}
            disabled={!canChoose}
            onValueChange={(value) => void choose(value as BusinessType)}
          >
            <SelectTrigger id="businessType" className="w-full" aria-describedby="businessType-hint">
              <SelectValue />
            </SelectTrigger>
            <SelectContent>
              {BUSINESS_TYPES.map((type) => (
                <SelectItem key={type.key} value={type.key}>
                  {type.name}
                </SelectItem>
              ))}
            </SelectContent>
          </Select>
          <p id="businessType-hint" className="text-xs text-muted-foreground">
            Se guarda al elegirlo. Cambiarlo no borra nada de tu tienda.
          </p>
        </div>

        {business.businessType === 'OTHER' && (
          <p className="text-sm text-muted-foreground">«Otro» no trae sugerencias.</p>
        )}
        {business.businessType !== 'OTHER' && complete && (
          <p ref={statusRef} tabIndex={-1} className="text-sm text-muted-foreground outline-none">
            Tu tienda ya tiene todo lo sugerido para {name}.
          </p>
        )}
        {!complete && canAdd && (
          <Dialog open={open} onOpenChange={setOpen}>
            <DialogTrigger asChild>
              <Button type="button" variant="outline" className="self-start" disabled={busy}>
                Agregar lo sugerido
              </Button>
            </DialogTrigger>
            <DialogContent
              onCloseAutoFocus={(event) => {
                // Después de agregar, el botón que abrió el diálogo ya no está: el foco va al texto que lo reemplaza.
                if (!statusRef.current) return
                event.preventDefault()
                statusRef.current.focus()
              }}
            >
              <DialogHeader>
                <DialogTitle>Lo sugerido para {name}</DialogTitle>
                <DialogDescription>Esto se agregará a tu tienda. Lo que ya tienes no se borra ni cambia.</DialogDescription>
              </DialogHeader>
              <div className="flex max-h-[60vh] flex-col gap-4 overflow-y-auto text-sm">
                {business.attributes.length > 0 && (
                  <section aria-labelledby="suggested-attributes" className="flex flex-col gap-2">
                    <h3 id="suggested-attributes" className="font-medium">
                      Atributos, para armar las variantes
                    </h3>
                    <ul className="flex flex-col gap-2">
                      {business.attributes.map((attribute) => (
                        <li key={attribute.name} className="rounded-md border p-3">
                          <span className="font-medium">
                            {attribute.name}
                            {attribute.existing && ' (ya lo tienes; se le agregan valores)'}:
                          </span>{' '}
                          <MissingValues attribute={attribute} />
                        </li>
                      ))}
                    </ul>
                  </section>
                )}
                {business.filters.length > 0 && (
                  <section aria-labelledby="suggested-filters" className="flex flex-col gap-1">
                    <h3 id="suggested-filters" className="font-medium">
                      Características que servirán de filtro
                    </h3>
                    <p>{business.filters.join(', ')}</p>
                    <p className="text-muted-foreground">
                      El filtro aparece en la tienda cuando algún producto tenga la característica.
                    </p>
                  </section>
                )}
              </div>
              <DialogFooter>
                <DialogClose asChild>
                  <Button type="button" variant="outline">
                    Cancelar
                  </Button>
                </DialogClose>
                <Button type="button" disabled={busy} onClick={() => void add()}>
                  {busy ? 'Agregando…' : 'Agregar'}
                </Button>
              </DialogFooter>
            </DialogContent>
          </Dialog>
        )}
      </CardContent>
    </Card>
  )
}
