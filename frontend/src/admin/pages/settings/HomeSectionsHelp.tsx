import SectionHelp from '@/admin/components/SectionHelp'

/**
 * Qué hace cada campo de «Secciones del home» en la portada de la tienda. Sale de pages/Home.tsx, de
 * components/home/ProductSection.tsx y de la búsqueda de productos del backend (ProductQueryServiceImpl): si cambia
 * cómo arma la portada una sección, cambia aquí también.
 */
const SECTIONS: { name: string; lines: string[] }[] = [
  {
    name: 'Banner principal',
    lines: ['Los banners activos del menú «Banners». Si hay más de uno, van rotando.'],
  },
  {
    name: 'Categorías',
    lines: [
      'Cantidad a mostrar: cuántas categorías principales aparecen. Las subcategorías no aparecen.',
      'Salen en el orden del campo «Orden» de cada categoría.',
    ],
  },
  {
    name: 'Productos nuevos',
    lines: [
      'Cantidad a mostrar: cuántos productos nuevos aparecen, del más reciente al más antiguo.',
      'Días como nuevo: cuántos días cuenta como nuevo un producto, desde que se creó en la tienda. Los que llegan de UvoPOS cuentan desde que llegaron. Con 0, la sección no aparece.',
    ],
  },
  {
    name: 'Destacados',
    lines: ['Cantidad a mostrar: cuántos productos con «Destacado» marcado en su ficha aparecen, del más reciente al más antiguo.'],
  },
  {
    name: 'Ofertas',
    lines: [
      'Cantidad a mostrar: cuántos productos rebajados hoy aparecen, del más reciente al más antiguo. Cuentan los que tienen «En oferta» marcado y están dentro de sus fechas, y los que tienen alguna variante rebajada.',
    ],
  },
  {
    name: 'Banda de beneficios',
    lines: ['Los beneficios de la tarjeta «Beneficios» que tienen título.'],
  },
]

const COMMON = [
  'Si dejas el título vacío, la tienda usa uno por defecto: «Categorías», «Nuevos Productos», «Productos Destacados» u «Ofertas».',
  'Una sección encendida pero sin nada que mostrar no aparece en la tienda.',
  'Cada sección muestra como máximo 100 productos.',
  'Los cambios se ven al recargar la tienda, después de «Guardar cambios».',
]

export default function HomeSectionsHelp() {
  return (
    <SectionHelp
      title="Secciones del home"
      summary="Qué bloques muestra la portada de tu tienda y cuántos elementos tiene cada uno. Aparecen en este orden."
    >
      <dl className="flex flex-col gap-3">
        {SECTIONS.map(({ name, lines }) => (
          <div key={name} className="flex flex-col gap-1">
            <dt className="font-medium">{name}</dt>
            {lines.map((line) => (
              <dd key={line} className="text-muted-foreground">
                {line}
              </dd>
            ))}
          </div>
        ))}
      </dl>
      <div className="flex flex-col gap-1">
        <p className="font-medium">En todas las secciones</p>
        <ul className="list-disc space-y-1 pl-5 text-muted-foreground">
          {COMMON.map((line) => (
            <li key={line}>{line}</li>
          ))}
        </ul>
      </div>
    </SectionHelp>
  )
}
