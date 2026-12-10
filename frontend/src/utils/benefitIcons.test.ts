import { describe, expect, it } from 'vitest'
import { BENEFIT_ICONS, benefitIconEmoji, isBenefitIcon } from './benefitIcons'

describe('benefitIcons', () => {
  it('keeps the four keys stores saved before the selector, with the same emoji', () => {
    expect(benefitIconEmoji('truck')).toBe('🚚')
    expect(benefitIconEmoji('shield-check')).toBe('🛡️')
    expect(benefitIconEmoji('refresh')).toBe('🔄')
    expect(benefitIconEmoji('headset')).toBe('🎧')
  })

  it('shows ✔️ for an empty, missing or unknown key, as the store always did', () => {
    for (const key of [null, undefined, '', 'Truck', 'inventado']) {
      expect(benefitIconEmoji(key)).toBe('✔️')
      expect(isBenefitIcon(key)).toBe(false)
    }
  })

  it('has no repeated keys', () => {
    const keys = BENEFIT_ICONS.map((icon) => icon.key)
    expect(new Set(keys).size).toBe(keys.length)
  })
})
