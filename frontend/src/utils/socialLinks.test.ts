import { describe, expect, it } from 'vitest'
import { socialProfileUrl } from './socialLinks'

describe('socialProfileUrl', () => {
  it('builds the Instagram link from a username, with or without the @', () => {
    expect(socialProfileUrl('instagram', '@bocattosalad')).toBe('https://www.instagram.com/bocattosalad')
    expect(socialProfileUrl('instagram', 'bocattosalad')).toBe('https://www.instagram.com/bocattosalad')
  })

  it('accepts dots, underscores and hyphens in a username', () => {
    expect(socialProfileUrl('instagram', '@bocatto.salad_cl')).toBe('https://www.instagram.com/bocatto.salad_cl')
  })

  it('keeps a full link as it is', () => {
    expect(socialProfileUrl('instagram', 'https://www.instagram.com/bocattosalad/')).toBe(
      'https://www.instagram.com/bocattosalad/',
    )
    expect(socialProfileUrl('facebook', 'http://facebook.com/bocatto')).toBe('http://facebook.com/bocatto')
  })

  it('adds https:// to a link copied without it', () => {
    expect(socialProfileUrl('instagram', 'instagram.com/bocattosalad')).toBe('https://instagram.com/bocattosalad')
  })

  it('puts the @ in the TikTok link', () => {
    expect(socialProfileUrl('tiktok', '@bocattosalad')).toBe('https://www.tiktok.com/@bocattosalad')
    expect(socialProfileUrl('tiktok', 'bocattosalad')).toBe('https://www.tiktok.com/@bocattosalad')
  })

  it('uses the address of X and of Facebook', () => {
    expect(socialProfileUrl('twitter', '@bocatto')).toBe('https://x.com/bocatto')
    expect(socialProfileUrl('facebook', 'bocattoandco')).toBe('https://www.facebook.com/bocattoandco')
  })

  it('ignores spaces at the ends', () => {
    expect(socialProfileUrl('instagram', '  @bocattosalad  ')).toBe('https://www.instagram.com/bocattosalad')
  })

  it('returns null for anything that is neither a username nor a web link', () => {
    expect(socialProfileUrl('instagram', 'javascript:alert(1)')).toBeNull()
    expect(socialProfileUrl('instagram', 'javascript:alert(1)//')).toBeNull()
    expect(socialProfileUrl('facebook', 'Bocatto and Co')).toBeNull()
    expect(socialProfileUrl('instagram', '@')).toBeNull()
  })

  it('returns null for an empty value', () => {
    expect(socialProfileUrl('instagram', '')).toBeNull()
    expect(socialProfileUrl('instagram', '   ')).toBeNull()
    expect(socialProfileUrl('instagram', null)).toBeNull()
    expect(socialProfileUrl('instagram', undefined)).toBeNull()
  })
})
