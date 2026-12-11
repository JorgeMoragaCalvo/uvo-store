import { describe, expect, it } from 'vitest'
import { hexToHsl, hslToHex, suggestPalettes } from './brandPalette'
import { contrastRatio } from './contrast'

const DARK = '#1f2937'

/** Distancia entre dos tonos, por el lado corto del círculo. */
function hueDistance(a: number, b: number): number {
  const d = Math.abs((((a - b) % 360) + 360) % 360)
  return Math.min(d, 360 - d)
}

function hueOf(hex: string): number {
  const hsl = hexToHsl(hex)
  if (!hsl) throw new Error(`no es un color: ${hex}`)
  return hsl.h
}

describe('hexToHsl / hslToHex', () => {
  it('go back and forth without changing the color', () => {
    for (const hex of ['#d81b60', '#1e88e5', '#2e7d32', '#ffd700', '#000000', '#ffffff', '#808080']) {
      const hsl = hexToHsl(hex)
      expect(hsl).not.toBeNull()
      if (hsl) expect(hslToHex(hsl)).toBe(hex)
    }
  })

  it('wraps a hue outside 0-360', () => {
    expect(hslToHex({ h: 360 + 120, s: 1, l: 0.5 })).toBe(hslToHex({ h: 120, s: 1, l: 0.5 }))
    expect(hslToHex({ h: -60, s: 1, l: 0.5 })).toBe(hslToHex({ h: 300, s: 1, l: 0.5 }))
  })
})

describe('suggestPalettes', () => {
  it('offers the complementary, analogous and triadic combinations of the primary', () => {
    expect(suggestPalettes('#d81b60', DARK).map((p) => p.label)).toEqual(['Complementaria', 'Análoga', 'Tríada'])
  })

  it.each(['#d81b60', '#1e88e5', '#2e7d32', '#ff6f00', '#6a1b9a', '#00897b', '#8d6e63'])(
    'keeps every suggestion readable for %s: secondary on white and dark text on the accent, at 6:1 or more',
    (primary) => {
      for (const palette of suggestPalettes(primary, DARK)) {
        expect(palette.secondary).toMatch(/^#[0-9a-f]{6}$/)
        expect(palette.accent).toMatch(/^#[0-9a-f]{6}$/)
        expect(contrastRatio(palette.secondary, '#ffffff')).toBeGreaterThanOrEqual(6)
        expect(contrastRatio(palette.accent, DARK)).toBeGreaterThanOrEqual(6)
      }
    },
  )

  it('turns the hues as each harmony says', () => {
    const primaryHue = hueOf('#1e88e5')
    const [complementary, analogous, triadic] = suggestPalettes('#1e88e5', DARK)

    // Unos grados de margen: al redondear a #rrggbb, el tono se corre un poco.
    expect(hueDistance(hueOf(complementary.secondary), primaryHue)).toBeLessThan(4)
    expect(hueDistance(hueOf(complementary.accent), primaryHue + 180)).toBeLessThan(4)
    expect(hueDistance(hueOf(analogous.secondary), primaryHue - 30)).toBeLessThan(4)
    expect(hueDistance(hueOf(analogous.accent), primaryHue + 30)).toBeLessThan(4)
    expect(hueDistance(hueOf(triadic.secondary), primaryHue + 240)).toBeLessThan(4)
    expect(hueDistance(hueOf(triadic.accent), primaryHue + 120)).toBeLessThan(4)
  })

  it.each(['#000000', '#ffffff', '#808080', '#16171d'])('suggests grays with a classic accent for %s, which has no hue', (primary) => {
    const palettes = suggestPalettes(primary, DARK)

    expect(palettes.map((p) => p.label)).toEqual(['Neutra con dorado', 'Neutra con coral', 'Neutra con celeste'])
    for (const palette of palettes) {
      const [r, g, b] = [1, 3, 5].map((i) => palette.secondary.slice(i, i + 2))
      expect(r === g && g === b).toBe(true)
      expect(contrastRatio(palette.accent, DARK)).toBeGreaterThanOrEqual(6)
    }
  })

  it('still suggests colors when the dark color is too light to reach 6:1', () => {
    const palettes = suggestPalettes('#d81b60', '#9ca3af')

    expect(palettes).toHaveLength(3)
    for (const palette of palettes) expect(palette.accent).toMatch(/^#[0-9a-f]{6}$/)
  })

  it('suggests nothing for a primary that is not a color', () => {
    expect(suggestPalettes('rosado', DARK)).toEqual([])
  })
})
