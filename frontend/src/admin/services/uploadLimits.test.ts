import { afterEach, describe, expect, it, vi } from 'vitest'
import adminApi from '@/admin/services/adminApi'
import { uploadSizeError } from '@/admin/services/uploadLimits'

const MB = 1024 * 1024

function form(...sizes: number[]): FormData {
  const data = new FormData()
  data.append('name', 'Polera')
  sizes.forEach((size, index) => data.append('images', new File([new Uint8Array(size)], `foto-${index + 1}.jpg`)))
  return data
}

/**
 * Con más de 25 MB, el servidor corta la conexión sin responder y el panel decía «No pudimos conectar con la tienda». Con
 * las fotos de un teléfono bastan unas cuantas.
 */
describe('uploadSizeError', () => {
  it('lets through what the server accepts', () => {
    expect(uploadSizeError(form())).toBeNull()
    expect(uploadSizeError(form(10 * MB, 10 * MB, 4 * MB))).toBeNull()
  })

  it('says how much the images add up to when they are too heavy together', () => {
    expect(uploadSizeError(form(9 * MB, 9 * MB, 9 * MB))).toBe(
      'Las imágenes suman 27 MB y se pueden guardar hasta 25 MB a la vez. Guarda con menos y agrega las demás después.',
    )
  })

  // Justo en el tope, lo que se pasa es el resto del formulario: también viaja, y el servidor lo cuenta.
  it('counts the rest of the form', () => {
    expect(uploadSizeError(form(10 * MB, 10 * MB, 5 * MB))).toMatch(/suman 25 MB/)
  })

  it('names the image that is too heavy on its own', () => {
    expect(uploadSizeError(form(MB, 10 * MB + 1))).toBe('«foto-2.jpg» pesa 10,1 MB y cada imagen puede pesar hasta 10 MB.')
  })
})

describe('adminApi', () => {
  afterEach(() => vi.restoreAllMocks())

  it('does not send a form that is too heavy, and the screen gets the reason', async () => {
    const send = vi.spyOn(XMLHttpRequest.prototype, 'send')

    await expect(adminApi.products.create(form(9 * MB, 9 * MB, 9 * MB))).rejects.toMatchObject({
      message: expect.stringContaining('Las imágenes suman 27 MB'),
    })
    expect(send).not.toHaveBeenCalled()
  })
})
