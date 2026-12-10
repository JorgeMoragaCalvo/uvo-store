/**
 * Íconos de la banda de beneficios del home. El panel los ofrece en un selector y la tienda los dibuja: los dos leen
 * esta lista, para que no se desalineen. Se guarda la clave (`store_settings.benefit_n_icon`), no el emoji.
 *
 * Las cuatro primeras son las que había antes del selector, cuando el ícono se escribía a mano: no cambian ni su clave
 * ni su emoji, porque hay tiendas que ya las tienen guardadas. Una clave vacía o desconocida se ve como ✔️.
 */
export interface BenefitIcon {
  key: string
  emoji: string
  label: string
}

const DEFAULT_BENEFIT_ICON = 'check'
const DEFAULT_EMOJI = '✔️'

export const BENEFIT_ICONS: readonly BenefitIcon[] = [
  { key: 'truck', emoji: '🚚', label: 'Camión (envíos)' },
  { key: 'shield-check', emoji: '🛡️', label: 'Escudo (compra segura)' },
  { key: 'refresh', emoji: '🔄', label: 'Flechas (cambios y devoluciones)' },
  { key: 'headset', emoji: '🎧', label: 'Audífonos (atención al cliente)' },
  { key: 'credit-card', emoji: '💳', label: 'Tarjeta (medios de pago)' },
  { key: 'store', emoji: '🏪', label: 'Tienda (retiro en tienda)' },
  { key: 'clock', emoji: '⏰', label: 'Reloj (despacho rápido)' },
  { key: 'map-pin', emoji: '📍', label: 'Ubicación (cobertura)' },
  { key: 'package', emoji: '📦', label: 'Caja (empaque)' },
  { key: 'gift', emoji: '🎁', label: 'Regalo' },
  { key: 'star', emoji: '⭐', label: 'Estrella (calidad)' },
  { key: 'chat', emoji: '💬', label: 'Mensaje (WhatsApp)' },
  { key: DEFAULT_BENEFIT_ICON, emoji: DEFAULT_EMOJI, label: 'Visto bueno' },
]

const BY_KEY = new Map(BENEFIT_ICONS.map((icon) => [icon.key, icon]))

export function isBenefitIcon(key: string | null | undefined): key is string {
  return key != null && BY_KEY.has(key)
}

/** El emoji de esa clave, o ✔️ si está vacía o no existe. */
export function benefitIconEmoji(key: string | null | undefined): string {
  return (key ? BY_KEY.get(key)?.emoji : undefined) ?? DEFAULT_EMOJI
}
