import { describe, expect, it, vi } from 'vitest'
import { fireEvent, render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import NewImagesPreview from './NewImagesPreview'

function photo(name: string, type = 'image/png'): File {
  return new File(['bytes'], name, { type })
}

describe('NewImagesPreview', () => {
  it('muestra una miniatura por foto, con lo que pasa al guardar', () => {
    render(
      <NewImagesPreview files={[photo('a.png'), photo('b.jpg', 'image/jpeg')]} label="Fotos nuevas" note="2 fotos nuevas." onRemove={vi.fn()} />,
    )

    const list = screen.getByRole('list', { name: 'Fotos nuevas' })
    expect(list.querySelectorAll('li')).toHaveLength(2)
    expect(screen.getByRole('img', { name: 'Vista previa de a.png' })).toHaveAttribute('src', expect.stringMatching(/^blob:/))
    expect(screen.getByRole('img', { name: 'Vista previa de b.jpg' })).toBeInTheDocument()
    expect(screen.getByText('2 fotos nuevas.')).toBeInTheDocument()
    expect(screen.queryByRole('alert')).not.toBeInTheDocument()
  })

  it('sin fotos no muestra nada', () => {
    const { container } = render(<NewImagesPreview files={[]} label="Fotos nuevas" note="Nada." onRemove={vi.fn()} />)

    expect(container).toBeEmptyDOMElement()
  })

  it('«Quitar» avisa cuál foto se quita', async () => {
    const user = userEvent.setup()
    const onRemove = vi.fn()
    render(<NewImagesPreview files={[photo('a.png'), photo('b.png')]} label="Fotos nuevas" note="" onRemove={onRemove} />)

    await user.click(screen.getByRole('button', { name: 'Quitar b.png' }))

    expect(onRemove).toHaveBeenCalledWith(1)
  })

  it('avisa de un formato que el servidor no acepta, como el HEIC del iPhone', () => {
    render(
      <NewImagesPreview files={[photo('a.png'), photo('IMG_0001.heic', 'image/heic')]} label="Fotos nuevas" note="" onRemove={vi.fn()} />,
    )

    expect(screen.getByRole('alert')).toHaveTextContent('IMG_0001.heic: formato no aceptado. Usa JPG, PNG, GIF o WebP.')
    expect(screen.getByRole('alert')).not.toHaveTextContent('a.png')
  })

  it('sin tipo informado no avisa: no se sabe qué es', () => {
    render(<NewImagesPreview files={[photo('foto', '')]} label="Fotos nuevas" note="" onRemove={vi.fn()} />)

    expect(screen.queryByRole('alert')).not.toBeInTheDocument()
  })

  it('si el navegador no puede dibujarla, lo dice en su lugar', () => {
    render(<NewImagesPreview files={[photo('rota.png')]} label="Fotos nuevas" note="" onRemove={vi.fn()} />)

    fireEvent.error(screen.getByRole('img', { name: 'Vista previa de rota.png' }))

    expect(screen.queryByRole('img')).not.toBeInTheDocument()
    expect(screen.getByText('Sin vista previa')).toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'Quitar rota.png' })).toBeInTheDocument()
  })

  it('libera la URL de la miniatura al quitarla', () => {
    const { rerender } = render(<NewImagesPreview files={[photo('a.png')]} label="Fotos nuevas" note="" onRemove={vi.fn()} />)
    const url = screen.getByRole('img', { name: 'Vista previa de a.png' }).getAttribute('src')

    rerender(<NewImagesPreview files={[]} label="Fotos nuevas" note="" onRemove={vi.fn()} />)

    expect(URL.revokeObjectURL).toHaveBeenCalledWith(url)
  })
})
