import { Link } from 'react-router-dom'
import { useStoreSettingsStore } from '../../stores/useStoreSettingsStore'
import { formatRut } from '../../utils/rut'
import { socialProfileUrl } from '../../utils/socialLinks'

export default function Footer() {
  const { settings, categories } = useStoreSettingsStore()

  // El comerciante escribe su usuario (@tienda) o el enlace, y socialProfileUrl arma la dirección del perfil. Antes
  // iba tal cual al href, y «@tienda» llevaba a una ruta de la propia tienda. Lo que no se reconoce no se muestra.
  const socials = [
    { url: socialProfileUrl('facebook', settings?.facebookUrl), label: 'Facebook' },
    { url: socialProfileUrl('instagram', settings?.instagramUrl), label: 'Instagram' },
    { url: socialProfileUrl('twitter', settings?.twitterUrl), label: 'Twitter' },
    { url: socialProfileUrl('tiktok', settings?.tiktokUrl), label: 'TikTok' },
  ].flatMap(({ url, label }) => (url ? [{ url, label }] : []))

  const legalLine = [settings?.legalName, settings?.legalTaxId && `RUT ${formatRut(settings.legalTaxId)}`]
    .filter(Boolean)
    .join(' · ')

  return (
    <footer className="mt-auto bg-dark text-gray-300">
      <div className="mx-auto grid max-w-6xl gap-8 px-4 py-10 sm:grid-cols-2 lg:grid-cols-4">
        <div>
          <h3 className="mb-3 text-lg font-semibold text-white">{settings?.storeName ?? 'UvoStore'}</h3>
          {settings?.storeDescription && <p className="text-sm">{settings.storeDescription}</p>}
        </div>

        <div>
          <h4 className="mb-3 font-semibold text-white">Categorías</h4>
          <ul className="space-y-2 text-sm">
            {categories.slice(0, 6).map((category) => (
              <li key={category.id}>
                <Link to={`/category/${category.slug}`} className="hover:text-white">
                  {category.name}
                </Link>
              </li>
            ))}
          </ul>
        </div>

        <div>
          <h4 className="mb-3 font-semibold text-white">Legal</h4>
          <ul className="space-y-2 text-sm">
            <li><Link to="/terminos-y-condiciones" className="hover:text-white">Términos y Condiciones</Link></li>
            <li><Link to="/politica-de-privacidad" className="hover:text-white">Política de Privacidad</Link></li>
            <li><Link to="/politica-de-envios" className="hover:text-white">Política de Envíos</Link></li>
            <li><Link to="/politica-de-devoluciones" className="hover:text-white">Política de Devoluciones</Link></li>
            <li><Link to="/track-order" className="hover:text-white">Seguimiento de Pedido</Link></li>
          </ul>
        </div>

        <div>
          <h4 className="mb-3 font-semibold text-white">Contacto</h4>
          <ul className="space-y-2 text-sm">
            {/* PROD-24b. Enlaces y no texto: en el celular, tocar el número llama y tocar el correo lo abre. */}
            {settings?.contactEmail && (
              <li>
                <a href={`mailto:${settings.contactEmail}`} className="hover:text-white">{settings.contactEmail}</a>
              </li>
            )}
            {settings?.contactPhone && (
              <li>
                <a href={`tel:${settings.contactPhone.replace(/[^\d+]/g, '')}`} className="hover:text-white">{settings.contactPhone}</a>
              </li>
            )}
            {settings?.whatsappNumber && (
              <li>
                <a
                  href={`https://wa.me/${settings.whatsappNumber.replace(/\D/g, '')}`}
                  target="_blank"
                  rel="noreferrer"
                  className="hover:text-white"
                >
                  WhatsApp: {settings.whatsappNumber}
                </a>
              </li>
            )}
          </ul>
          {socials.length > 0 && (
            <ul className="mt-4 flex gap-3 text-sm">
              {socials.map((social) => (
                <li key={social.label}>
                  <a href={social.url} target="_blank" rel="noreferrer" className="hover:text-white">
                    {social.label}
                  </a>
                </li>
              ))}
            </ul>
          )}
        </div>
      </div>

      <div className="border-t border-white/10 py-4 text-center text-xs">
        <p>© {new Date().getFullYear()} {settings?.storeName ?? 'UvoStore'}. Todos los derechos reservados.</p>
        {/* GAP-18. Quién vende, en cada página y no solo en las legales; cada dato solo si la tienda lo completó. */}
        {legalLine && <p className="mt-1">{legalLine}</p>}
      </div>
    </footer>
  )
}
