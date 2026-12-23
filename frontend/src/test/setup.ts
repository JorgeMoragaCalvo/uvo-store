import '@testing-library/jest-dom/vitest'
import { afterEach, vi } from 'vitest'
import { cleanup } from '@testing-library/react'

// jsdom doesn't implement ResizeObserver, which several Radix UI primitives (Switch, Select…)
// touch on mount — without a stub, any test rendering them throws.
class ResizeObserverStub {
  observe() {}
  unobserve() {}
  disconnect() {}
}
globalThis.ResizeObserver ??= ResizeObserverStub as unknown as typeof ResizeObserver

// jsdom no tiene las URL de objetos, que usa la vista previa de las fotos del panel (NewImagesPreview), y la de Node no
// acepta el File de jsdom: sin esto, cualquier prueba que elija una foto falla. Se reemplazan siempre, y son vi.fn
// para poder revisar que cada URL se libera.
let objectUrls = 0
URL.createObjectURL = vi.fn(() => `blob:prueba/${++objectUrls}`)
URL.revokeObjectURL = vi.fn()

afterEach(() => {
  cleanup()
})
