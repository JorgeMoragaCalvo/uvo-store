import FieldHelp from '@/admin/components/FieldHelp'

/**
 * Medida, formato y peso recomendados para cada imagen del panel, según cómo la muestra la tienda.
 * Las medidas salen de los componentes de la tienda (ProductCard, SizeGuide, Home, HeroSlider, Header). El servidor
 * acepta JPG, PNG, GIF y WebP de hasta 10 MB (UploadedImageValidator) y no achica ni comprime nada.
 */
export type ImageKind = 'product' | 'productGallery' | 'category' | 'sizeGuide' | 'bannerDesktop' | 'bannerMobile' | 'logo' | 'favicon'

interface Guidance {
  summary: string
  tips: string[]
}

const PRODUCT: Guidance = {
  summary: '1200×1200 px (mínimo 800×800), WebP o JPG, hasta 200 KB',
  tips: [
    'Se ve cuadrada y recortada al centro: deja el producto centrado y con algo de margen.',
    'Usa fondo blanco o claro. Un PNG con fondo transparente se ve sobre gris.',
  ],
}

const GUIDANCE: Record<ImageKind, Guidance> = {
  product: PRODUCT,
  productGallery: {
    summary: PRODUCT.summary,
    tips: [...PRODUCT.tips, 'Todas las imágenes de un mismo guardado suman como máximo 25 MB.'],
  },
  category: {
    summary: '300×300 px, WebP o JPG, hasta 50 KB',
    tips: ['Se ve como un círculo pequeño en la portada: funciona mejor un objeto simple y centrado que una foto con muchos detalles.'],
  },
  sizeGuide: {
    summary: '1200 px de ancho, PNG o WebP, hasta 150 KB',
    tips: [
      'Es la tabla con las medidas de cada talla. Se ve entera, sin recortes.',
      'En el celular se ve a unos 350 px de ancho: usa letra grande y pocas columnas. El cliente también puede abrirla completa y ampliarla.',
      'Un PNG deja las letras más nítidas que un JPG.',
    ],
  },
  bannerDesktop: {
    summary: '1920×840 px (16:7), WebP o JPG, hasta 300 KB',
    tips: [
      'Ocupa todo el ancho de la pantalla.',
      'Si no subes imagen mobile, el celular muestra solo la franja central, unos 1120 de los 1920 px: deja ahí lo importante.',
      'No pongas texto dentro de la imagen: en el celular se cortaría. Para eso están Título, Descripción y Botón.',
    ],
  },
  bannerMobile: {
    summary: '1080×810 px (4:3), WebP o JPG, hasta 200 KB',
    tips: [
      'Se muestra en pantallas de menos de 640 px de ancho, como los celulares.',
      'Es opcional: si no la subes, el celular muestra la de escritorio recortada a los costados.',
    ],
  },
  logo: {
    summary: '108 px de alto (hasta unos 430 px de ancho), PNG con fondo transparente, hasta 30 KB',
    tips: [
      'Se ve a 36 px de alto en el encabezado. Subirlo al triple lo mantiene nítido en pantallas de alta densidad.',
      'Evita logos muy alargados: en el celular ocupan todo el encabezado.',
    ],
  },
  favicon: {
    summary: '512×512 px, PNG, hasta 30 KB',
    tips: [
      'Es el ícono de la pestaña del navegador y se ve a 16 o 32 px.',
      'Usa una letra o un símbolo simple, no el logo completo.',
    ],
  },
}

const COMMON_TIPS = [
  'La tienda no comprime las imágenes: cada cliente descarga el archivo tal como lo subes.',
  'Para bajar el peso, exporta en WebP con calidad 75–80, por ejemplo con squoosh.app.',
  'Las fotos HEIC del iPhone no se aceptan: expórtalas a JPG.',
]

/** Línea siempre visible bajo el campo. Su `id` va en el `aria-describedby` del input. */
export function ImageHint({ id, kind }: { id: string; kind: ImageKind }) {
  return (
    <p id={id} className="text-xs text-muted-foreground">
      Recomendado: {GUIDANCE[kind].summary}.
    </p>
  )
}

/** Botón «?» junto a la etiqueta, con los consejos de ese tipo de imagen. */
export function ImageHelp({ label, kind }: { label: string; kind: ImageKind }) {
  return (
    <FieldHelp label={label}>
      {[...GUIDANCE[kind].tips, ...COMMON_TIPS].map((tip) => (
        <p key={tip}>{tip}</p>
      ))}
    </FieldHelp>
  )
}
