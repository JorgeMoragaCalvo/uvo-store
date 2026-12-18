import { Ruler } from 'lucide-react'
import { Dialog, DialogContent, DialogTitle, DialogTrigger } from './ui/dialog'
import type { SizeGuide as SizeGuideData } from '../types/api'

/**
 * Etapa 5 por rubro. La guía de tallas de la ficha: un botón que abre la imagen y las indicaciones del comerciante. La
 * imagen se descarga recién al abrirlo, porque el diálogo no existe hasta entonces.
 */
export default function SizeGuide({ guide }: { guide: SizeGuideData }) {
  return (
    <Dialog>
      <DialogTrigger asChild>
        <button type="button" className="mb-4 inline-flex items-center gap-1.5 py-0.5 text-sm font-medium text-primary underline">
          <Ruler aria-hidden="true" className="size-4" />
          Guía de tallas
        </button>
      </DialogTrigger>
      {/* El título y el botón de cerrar quedan fijos, y solo se desplaza lo de abajo: una guía alta los dejaba fuera. */}
      <DialogContent
        aria-describedby={undefined}
        className="max-h-[85vh] grid-rows-[auto_minmax(0,1fr)] bg-white sm:max-w-2xl"
      >
        <DialogTitle className="pr-8 text-lg font-semibold text-dark">Guía de tallas</DialogTitle>
        <div className="overflow-y-auto">
          <img src={guide.image} alt="Tabla de medidas por talla" className="mx-auto h-auto max-w-full" />
          {guide.text && <p className="mt-3 whitespace-pre-line break-words text-sm text-dark">{guide.text}</p>}
          {/* En el celular la tabla se ve a todo el ancho del diálogo: completa, se puede ampliar con los dedos. */}
          <a
            href={guide.image}
            target="_blank"
            rel="noreferrer"
            className="mt-3 inline-block py-0.5 text-sm font-medium text-primary underline"
          >
            Abrir la imagen completa
            <span className="sr-only"> (en otra pestaña)</span>
          </a>
        </div>
      </DialogContent>
    </Dialog>
  )
}
