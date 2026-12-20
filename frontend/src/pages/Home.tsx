import { Link } from 'react-router-dom'
import { useStoreSettingsStore } from '../stores/useStoreSettingsStore'
import HeroSlider from '../components/home/HeroSlider'
import ProductSection from '../components/home/ProductSection'
import Loading from '../components/Loading'
import { useStoreTitle } from '../hooks/useDocumentTitle'
import { benefitIconEmoji } from '../utils/benefitIcons'

export default function Home() {
  const { settings, banners, categories, error } = useStoreSettingsStore()
  const fetchAll = useStoreSettingsStore((state) => state.fetchAll)
  useStoreTitle()

  // PROD-24b. Si los ajustes no llegaban, el inicio quedaba en blanco para siempre, sin aviso ni salida.
  if (error) {
    return (
      <div className="mx-auto max-w-lg p-8 text-center">
        <p role="alert" className="mb-4 text-secondary">{error}</p>
        <button type="button" onClick={() => fetchAll()} className="rounded bg-primary px-4 py-2 text-sm font-medium text-white">
          Reintentar
        </button>
      </div>
    )
  }

  if (!settings) return <Loading size="lg" />

  const benefits = [
    { icon: settings.benefit1Icon, title: settings.benefit1Title, description: settings.benefit1Description },
    { icon: settings.benefit2Icon, title: settings.benefit2Title, description: settings.benefit2Description },
    { icon: settings.benefit3Icon, title: settings.benefit3Title, description: settings.benefit3Description },
    { icon: settings.benefit4Icon, title: settings.benefit4Title, description: settings.benefit4Description },
  ].filter((b) => b.title)

  return (
    <div>
      {settings.showHero && <HeroSlider banners={banners} autoplaySpeed={settings.heroAutoplaySpeed} />}

      {settings.showCategories && categories.length > 0 && (
        <section className="mx-auto max-w-6xl px-4 py-10">
          <h2 className="mb-5 text-xl font-semibold text-dark">{settings.categoriesTitle || 'Categorías'}</h2>
          <div className="grid grid-cols-2 gap-4 sm:grid-cols-3 md:grid-cols-6">
            {categories.slice(0, settings.categoriesLimit).map((category) => (
              <Link
                key={category.id}
                to={`/category/${category.slug}`}
                className="flex flex-col items-center gap-2 rounded-lg border border-gray-100 p-4 text-center hover:border-primary"
              >
                <div className="flex h-16 w-16 items-center justify-center overflow-hidden rounded-full bg-gray-100">
                  {/* El nombre va debajo, dentro del mismo enlace: como alt se leía dos veces. */}
                  {category.image && <img src={category.image} alt="" loading="lazy" className="h-full w-full object-cover" />}
                </div>
                <span className="text-sm font-medium text-dark">{category.name}</span>
              </Link>
            ))}
          </div>
        </section>
      )}

      {settings.showNewProducts && (
        <ProductSection
          title={settings.newProductsTitle || 'Nuevos Productos'}
          limit={settings.newProductsLimit}
          filter={{ is_new: true }}
        />
      )}

      {settings.showFeaturedProducts && (
        <ProductSection
          title={settings.featuredProductsTitle || 'Productos Destacados'}
          limit={settings.featuredProductsLimit}
          filter={{ featured: true }}
        />
      )}

      {settings.showDeals && (
        <ProductSection
          title={settings.dealsTitle || 'Ofertas'}
          limit={settings.dealsLimit}
          filter={{ on_sale: true }}
          tone="deals"
        />
      )}

      {settings.showBenefits && benefits.length > 0 && (
        <section className="mx-auto max-w-6xl px-4 py-10">
          {/* Se reparten según cuántos haya (1 a 4), en vez de una grilla fija de 4 que los cargaba a la izquierda. En
              el celular van dos por fila y el que queda solo se centra; desde 640 px, todos en una fila en partes
              iguales. El espacio entre ellos es el px-3 de cada uno (un gap sumado al 50% rompería la fila), y el
              -mx-3 alinea los bordes con el resto de la página. */}
          <div className="-mx-3 flex flex-wrap justify-center gap-y-6">
            {benefits.map((benefit) => (
              <div key={benefit.title} className="flex w-1/2 flex-col items-center gap-2 px-3 text-center sm:w-auto sm:flex-1">
                <span aria-hidden="true" className="text-3xl">{benefitIconEmoji(benefit.icon)}</span>
                <span className="text-sm font-semibold text-dark">{benefit.title}</span>
                {benefit.description && <span className="text-xs text-secondary">{benefit.description}</span>}
              </div>
            ))}
          </div>
        </section>
      )}
    </div>
  )
}
