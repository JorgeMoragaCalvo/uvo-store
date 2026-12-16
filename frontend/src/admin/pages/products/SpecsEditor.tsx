import { useEffect, useRef } from 'react'
import { ArrowDown, ArrowUp, Plus, Trash2 } from 'lucide-react'
import { Button } from '@/components/ui/button'
import { Input } from '@/components/ui/input'
import { Label } from '@/components/ui/label'
import { Textarea } from '@/components/ui/textarea'
import { MAX_SPECS, MAX_SPEC_NAME, MAX_SPEC_VALUE, newRow } from '@/admin/pages/products/specs'
import type { SpecRow } from '@/admin/pages/products/specs'

const NAMES_LIST = 'spec-names'

/**
 * Etapa 2 por rubro. Las características del producto («Material: Algodón»), una fila por dato, en el orden en que las
 * verá el comprador. `names` son los nombres que la tienda ya usó: se sugieren al escribir, para que «Material» no termine
 * escrito de tres formas.
 */
export default function SpecsEditor({
  rows,
  names,
  onChange,
}: {
  rows: SpecRow[]
  names: string[]
  onChange: (rows: SpecRow[]) => void
}) {
  const addRef = useRef<HTMLButtonElement>(null)
  // Al agregar una fila, el foco va a su nombre: se escribe de inmediato, sin buscarla.
  const focusKey = useRef<number | null>(null)
  const nameInputs = useRef(new Map<number, HTMLInputElement>())

  useEffect(() => {
    if (focusKey.current === null) return
    nameInputs.current.get(focusKey.current)?.focus()
    focusKey.current = null
  }, [rows])

  function edit(key: number, change: Partial<SpecRow>) {
    onChange(rows.map((row) => (row.key === key ? { ...row, ...change } : row)))
  }

  function add() {
    const row = newRow()
    focusKey.current = row.key
    onChange([...rows, row])
  }

  function remove(key: number) {
    onChange(rows.filter((row) => row.key !== key))
    // La fila, y con ella el botón que se pulsó, ya no existe.
    addRef.current?.focus()
  }

  function move(index: number, direction: -1 | 1) {
    const next = [...rows]
    ;[next[index], next[index + direction]] = [next[index + direction], next[index]]
    onChange(next)
  }

  return (
    <div className="flex flex-col gap-4">
      <p className="text-sm text-muted-foreground">
        Datos que el comprador lee en la ficha, como Material o Voltaje. Lo que el comprador elige, como talla o color, va
        en Variantes.
      </p>

      {rows.length > 0 && (
        <ul className="flex flex-col gap-3">
          {rows.map((row, index) => {
            const label = row.name.trim() || `característica ${index + 1}`
            return (
              <li key={row.key} className="flex flex-col gap-2 rounded-md border p-3 sm:flex-row sm:items-start">
                <div className="flex flex-col gap-1 sm:w-56">
                  <Label htmlFor={`spec-name-${row.key}`} className="text-xs">
                    Característica {index + 1}
                  </Label>
                  <Input
                    id={`spec-name-${row.key}`}
                    ref={(element) => {
                      if (element) nameInputs.current.set(row.key, element)
                      else nameInputs.current.delete(row.key)
                    }}
                    list={NAMES_LIST}
                    maxLength={MAX_SPEC_NAME}
                    placeholder="Material"
                    value={row.name}
                    onChange={(event) => edit(row.key, { name: event.target.value })}
                  />
                </div>
                <div className="flex flex-1 flex-col gap-1">
                  <Label htmlFor={`spec-value-${row.key}`} className="text-xs">
                    Valor {index + 1}
                  </Label>
                  <Textarea
                    id={`spec-value-${row.key}`}
                    rows={1}
                    // La altura de un campo de una línea; crece con el texto (una lista de ingredientes).
                    className="min-h-8 py-1"
                    maxLength={MAX_SPEC_VALUE}
                    placeholder="Algodón"
                    value={row.value}
                    onChange={(event) => edit(row.key, { value: event.target.value })}
                  />
                </div>
                <div className="flex gap-1 sm:pt-5">
                  <Button
                    type="button"
                    variant="ghost"
                    size="icon"
                    disabled={index === 0}
                    aria-label={`Subir ${label}`}
                    onClick={() => move(index, -1)}
                  >
                    <ArrowUp className="size-4" />
                  </Button>
                  <Button
                    type="button"
                    variant="ghost"
                    size="icon"
                    disabled={index === rows.length - 1}
                    aria-label={`Bajar ${label}`}
                    onClick={() => move(index, 1)}
                  >
                    <ArrowDown className="size-4" />
                  </Button>
                  <Button
                    type="button"
                    variant="ghost"
                    size="icon"
                    aria-label={`Quitar ${label}`}
                    onClick={() => remove(row.key)}
                  >
                    <Trash2 className="size-4 text-destructive" />
                  </Button>
                </div>
              </li>
            )
          })}
        </ul>
      )}

      <datalist id={NAMES_LIST}>
        {names.map((name) => (
          <option key={name} value={name} />
        ))}
      </datalist>

      <div className="flex flex-wrap items-center gap-3">
        <Button ref={addRef} type="button" variant="outline" disabled={rows.length >= MAX_SPECS} onClick={add}>
          <Plus className="size-4" />
          Agregar característica
        </Button>
        {rows.length >= MAX_SPECS && (
          <p className="text-xs text-muted-foreground">El máximo es {MAX_SPECS} características por producto.</p>
        )}
      </div>
    </div>
  )
}
