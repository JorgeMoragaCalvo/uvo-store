import { useCallback, useState } from 'react'
import { Button } from '@/components/ui/button'

/**
 * Las fotos elegidas que todavía no se guardan, cada una con «Quitar». Se ven con la forma que tendrán en la tienda
 * (`shape`), para que el comerciante sepa cómo quedarán antes de subirlas. Todo pasa en el navegador: no sube nada.
 */

/** Los formatos que acepta el servidor (UploadedImageValidator, que mira los primeros bytes del archivo). */
const ACCEPTED_TYPES = ['image/jpeg', 'image/png', 'image/gif', 'image/webp']

/** Un tipo informado y fuera de la lista, como el HEIC del iPhone. Sin tipo no se sabe, así que no se avisa. */
function unsupportedFormat(file: File): boolean {
  return file.type !== '' && !ACCEPTED_TYPES.includes(file.type)
}

// Una clave estable por archivo: con el índice, quitar la primera foto rehacía todas las miniaturas siguientes.
const keys = new WeakMap<File, number>()
let nextKey = 0
function keyOf(file: File): number {
  let key = keys.get(file)
  if (key === undefined) {
    key = nextKey++
    keys.set(file, key)
  }
  return key
}

/**
 * La forma de la miniatura, la misma con que la tienda muestra esa foto: cuadrada en el producto (ProductCard), en
 * círculo en la categoría (Home), 16:7 y 4:3 en el banner (HeroSlider) y entera en la guía de tallas (SizeGuide).
 * Las clases van escritas completas para que Tailwind las encuentre.
 */
export type PreviewShape = 'square' | 'circle' | 'banner' | 'bannerMobile' | 'whole'

const FRAME: Record<PreviewShape, string> = {
  square: 'size-20 rounded',
  circle: 'size-20 rounded-full',
  banner: 'h-20 aspect-[16/7] rounded',
  bannerMobile: 'h-20 aspect-[4/3] rounded',
  whole: 'size-20 rounded border',
}

function Thumbnail({ file, shape }: { file: File; shape: PreviewShape }) {
  const [broken, setBroken] = useState(false)
  // La URL vive lo que vive la imagen: se crea al montarla y se libera al desmontarla. Va en un ref callback y no en
  // useMemo con un efecto, porque StrictMode desmonta y vuelve a montar: el efecto liberaba una URL que useMemo no
  // volvía a crear, y la miniatura quedaba rota.
  const attach = useCallback(
    (img: HTMLImageElement | null) => {
      if (!img) return
      const url = URL.createObjectURL(file)
      img.src = url
      return () => URL.revokeObjectURL(url)
    },
    [file],
  )
  if (broken) {
    return (
      <div className={`${FRAME[shape]} flex items-center justify-center border p-1 text-center text-xs text-muted-foreground`}>
        Sin vista previa
      </div>
    )
  }
  return (
    <img
      ref={attach}
      alt={`Vista previa de ${file.name}`}
      onError={() => setBroken(true)}
      className={`${FRAME[shape]} ${shape === 'whole' ? 'object-contain' : 'object-cover'}`}
    />
  )
}

interface NewImagesPreviewProps {
  files: File[]
  onRemove: (index: number) => void
  /** El nombre de la lista para el lector de pantalla. */
  label: string
  /** Lo que pasa con estas fotos al guardar. */
  note: string
  /** Cuadrada si no se indica, como la foto de un producto. */
  shape?: PreviewShape
}

export default function NewImagesPreview({ files, onRemove, label, note, shape = 'square' }: NewImagesPreviewProps) {
  if (files.length === 0) return null
  const unsupported = files.filter(unsupportedFormat)
  return (
    <div className="flex flex-col gap-2">
      <ul aria-label={label} className="flex flex-wrap gap-3">
        {files.map((file, index) => (
          <li key={keyOf(file)} className="flex flex-col items-center gap-1">
            <Thumbnail file={file} shape={shape} />
            <Button
              type="button"
              variant="outline"
              size="sm"
              // El nombre visible va primero: quien dicta «Quitar» por voz lo encuentra igual.
              aria-label={`Quitar ${file.name}`}
              onClick={() => onRemove(index)}
            >
              Quitar
            </Button>
          </li>
        ))}
      </ul>
      <p className="text-xs text-muted-foreground">{note}</p>
      {unsupported.length > 0 && (
        <div role="alert" className="flex flex-col gap-1 text-xs text-destructive">
          {unsupported.map((file) => (
            <p key={keyOf(file)}>{file.name}: formato no aceptado. Usa JPG, PNG, GIF o WebP.</p>
          ))}
        </div>
      )}
    </div>
  )
}
