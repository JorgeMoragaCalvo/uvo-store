// Los enlaces a redes del pie de la tienda. El comerciante escribe lo que tiene a mano: su usuario (@tienda) o el
// enlace del perfil. Puesto tal cual en un href, «@tienda» es una ruta de la propia tienda (/@tienda) y no lleva a
// ninguna parte, así que aquí se arma el enlace. Se aplica al mostrar y no al guardar: corrige también lo que ya estaba
// guardado. Solo devuelve direcciones http o https; cualquier otra cosa no se muestra.
export type SocialNetwork = 'facebook' | 'instagram' | 'twitter' | 'tiktok'

const PROFILE_URL: Record<SocialNetwork, (user: string) => string> = {
  facebook: (user) => `https://www.facebook.com/${user}`,
  instagram: (user) => `https://www.instagram.com/${user}`,
  twitter: (user) => `https://x.com/${user}`,
  tiktok: (user) => `https://www.tiktok.com/@${user}`,
}

function webUrl(candidate: string): string | null {
  try {
    const url = new URL(candidate)
    return url.protocol === 'https:' || url.protocol === 'http:' ? url.href : null
  } catch {
    return null
  }
}

export function socialProfileUrl(network: SocialNetwork, value: string | null | undefined): string | null {
  const text = value?.trim()
  if (!text) return null
  if (/^https?:\/\//i.test(text)) return webUrl(text)
  // Un enlace copiado sin el https://, como instagram.com/tienda.
  if (text.includes('/')) return webUrl(`https://${text}`)
  const user = text.replace(/^@/, '')
  return /^[A-Za-z0-9._-]+$/.test(user) ? PROFILE_URL[network](user) : null
}
