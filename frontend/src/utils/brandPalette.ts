import { contrastRatio, parseHex } from './contrast'

/**
 * Combinaciones de Secundario y Acento sugeridas a partir del Primario, para «Colores de marca» del panel.
 *
 * El tono de cada color sale de una armonía clásica (complementaria, análoga o tríada), y su luminosidad, del papel que
 * cumple en la tienda:
 * - El Secundario es texto sobre blanco (descripciones, categorías, menú, páginas legales): un tono oscuro y apagado,
 *   con contraste de 6:1 (el mínimo de WCAG AA es 4,5:1), lo más claro posible.
 * - El Acento es el fondo de la etiqueta «Destacado», con texto en el color Oscuro: un tono claro y vivo, con 6:1 contra
 *   ese Oscuro. Se aclara desde 65% de luminosidad, para que salga pastel y parejo entre tonos: desde 50%, los verdes y
 *   amarillos salían fosforescentes.
 * Un Primario gris, negro o blanco no tiene tono del que partir: se sugieren grises con un acento clásico.
 */

export interface Hsl {
  /** Tono, de 0 a 360. */
  h: number
  /** Saturación, de 0 a 1. */
  s: number
  /** Luminosidad, de 0 a 1. */
  l: number
}

export interface PaletteSuggestion {
  kind: string
  label: string
  secondary: string
  accent: string
}

const TARGET_CONTRAST = 6
const WHITE = '#ffffff'
/** Bajo esta intensidad de color (de 0 a 1), el Primario se ve gris y su tono no dice nada. */
const MIN_CHROMA = 0.08

const HARMONIES = [
  { kind: 'complementaria', label: 'Complementaria', secondaryShift: 0, accentShift: 180 },
  { kind: 'analoga', label: 'Análoga', secondaryShift: -30, accentShift: 30 },
  { kind: 'triada', label: 'Tríada', secondaryShift: 240, accentShift: 120 },
] as const

const NEUTRAL_ACCENTS = [
  { kind: 'neutra-dorado', label: 'Neutra con dorado', hue: 48 },
  { kind: 'neutra-coral', label: 'Neutra con coral', hue: 8 },
  { kind: 'neutra-celeste', label: 'Neutra con celeste', hue: 200 },
] as const

/** El color en HSL; `null` si no es un hexadecimal válido. */
export function hexToHsl(hex: string): Hsl | null {
  const rgb = parseHex(hex)
  if (!rgb) return null
  const [r, g, b] = rgb.map((v) => v / 255)
  const max = Math.max(r, g, b)
  const min = Math.min(r, g, b)
  const chroma = max - min
  const l = (max + min) / 2
  if (chroma === 0) return { h: 0, s: 0, l }
  const s = chroma / (1 - Math.abs(2 * l - 1))
  const sector = max === r ? ((g - b) / chroma) % 6 : max === g ? (b - r) / chroma + 2 : (r - g) / chroma + 4
  const h = sector * 60
  return { h: h < 0 ? h + 360 : h, s, l }
}

/** El color como `#rrggbb` en minúsculas, igual que lo entrega el selector de color. El tono puede salirse de 0 a 360. */
export function hslToHex({ h, s, l }: Hsl): string {
  const hue = ((h % 360) + 360) % 360
  const a = s * Math.min(l, 1 - l)
  const channel = (n: number) => {
    const k = (n + hue / 30) % 12
    const value = l - a * Math.max(-1, Math.min(k - 3, 9 - k, 1))
    return Math.round(value * 255)
      .toString(16)
      .padStart(2, '0')
  }
  return `#${channel(0)}${channel(8)}${channel(4)}`
}

/** Para el Secundario: el tono apagado más claro que se lee sobre blanco. */
function textTone(hue: number, saturation: number): string {
  const s = Math.min(saturation, 0.25)
  for (let l = 50; l > 10; l--) {
    const hex = hslToHex({ h: hue, s, l: l / 100 })
    if ((contrastRatio(hex, WHITE) ?? 0) >= TARGET_CONTRAST) return hex
  }
  return hslToHex({ h: hue, s, l: 0.1 })
}

/** Para el Acento: el tono claro más vivo que contrasta con el Oscuro, o el más contrastado si el Oscuro no es oscuro. */
function highlightTone(hue: number, saturation: number, dark: string): string {
  const s = Math.min(Math.max(saturation, 0.6), 0.8)
  let best = hslToHex({ h: hue, s, l: 0.65 })
  let bestRatio = 0
  for (let l = 65; l <= 92; l++) {
    const hex = hslToHex({ h: hue, s, l: l / 100 })
    const ratio = contrastRatio(hex, dark) ?? 0
    if (ratio >= TARGET_CONTRAST) return hex
    if (ratio > bestRatio) {
      best = hex
      bestRatio = ratio
    }
  }
  return best
}

/** Tres combinaciones para ese Primario, con el Acento calculado contra el Oscuro; ninguna si el Primario no es válido. */
export function suggestPalettes(primary: string, dark: string): PaletteSuggestion[] {
  const hsl = hexToHsl(primary)
  if (!hsl) return []

  const chroma = hsl.s * (1 - Math.abs(2 * hsl.l - 1))
  if (chroma < MIN_CHROMA) {
    const gray = textTone(0, 0)
    return NEUTRAL_ACCENTS.map(({ kind, label, hue }) => ({ kind, label, secondary: gray, accent: highlightTone(hue, 1, dark) }))
  }

  return HARMONIES.map(({ kind, label, secondaryShift, accentShift }) => ({
    kind,
    label,
    secondary: textTone(hsl.h + secondaryShift, hsl.s),
    accent: highlightTone(hsl.h + accentShift, hsl.s, dark),
  }))
}
