import { Button } from '@/components/ui/button'
import { suggestPalettes } from '@/utils/brandPalette'

/**
 * Combinaciones de Secundario y Acento para el Primario actual (el cálculo está en utils/brandPalette.ts). Se
 * recalculan con cada cambio del Primario o del Oscuro, y no se aplica nada hasta «Usar». La muestra pone cada color en
 * su papel en la tienda: el botón en el Primario con texto blanco, la etiqueta «Destacado» en el Acento con texto en el
 * Oscuro, y la descripción en el Secundario.
 */
export default function PaletteSuggestions({
  primary,
  dark,
  secondary,
  accent,
  onUse,
}: {
  primary: string
  dark: string
  secondary: string
  accent: string
  onUse: (secondary: string, accent: string) => void
}) {
  const palettes = suggestPalettes(primary, dark)
  if (palettes.length === 0) return null

  return (
    <div role="group" aria-labelledby="palette-suggestions-title" className="flex flex-col gap-2">
      <p id="palette-suggestions-title" className="text-sm font-medium">
        Combinaciones sugeridas para tu primario
      </p>
      <p className="text-xs text-muted-foreground">«Usar» cambia Secundario y Acento. Primario y Oscuro no cambian.</p>
      <ul className="grid grid-cols-1 gap-3 sm:grid-cols-3">
        {palettes.map((palette) => {
          const inUse = secondary.toLowerCase() === palette.secondary && accent.toLowerCase() === palette.accent
          return (
            <li key={palette.kind} className="flex flex-col gap-2 rounded-md border p-3">
              <div className="flex items-center justify-between gap-2">
                <span className="text-sm font-medium">{palette.label}</span>
                <Button
                  type="button"
                  variant="outline"
                  size="xs"
                  disabled={inUse}
                  aria-label={inUse ? `En uso: combinación ${palette.label}` : `Usar combinación ${palette.label}`}
                  onClick={() => onUse(palette.secondary, palette.accent)}
                >
                  {inUse ? 'En uso' : 'Usar'}
                </Button>
              </div>
              {/* Los colores van en style porque los elige cada tienda; la CSP lo permite (ver csp.ts). */}
              <div aria-hidden="true" className="flex flex-wrap items-center gap-2 rounded border bg-white p-2">
                <span className="rounded px-2 py-0.5 text-xs font-medium text-white" style={{ backgroundColor: primary }}>
                  Comprar
                </span>
                <span className="rounded px-2 py-0.5 text-xs font-semibold" style={{ backgroundColor: palette.accent, color: dark }}>
                  Destacado
                </span>
                <span className="text-xs" style={{ color: palette.secondary }}>
                  Descripción
                </span>
              </div>
              <p className="sr-only">
                Secundario {palette.secondary}, acento {palette.accent}.
              </p>
            </li>
          )
        })}
      </ul>
    </div>
  )
}
