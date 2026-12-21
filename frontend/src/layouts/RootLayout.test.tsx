import { act } from 'react'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { render, screen } from '@testing-library/react'
import { createMemoryRouter, RouterProvider } from 'react-router-dom'
import RootLayout from './RootLayout'
import { useStoreSettingsStore } from '../stores/useStoreSettingsStore'
import { STORE_UNAVAILABLE_EVENT } from '../services/storeAvailability'

// F3. Con la tienda suspendida o de baja por su suscripción, la vitrina responde 503 `STORE_UNAVAILABLE` y el layout
// muestra el aviso en vez de una tienda a medio cargar.
describe('RootLayout', () => {
  beforeEach(() => {
    useStoreSettingsStore.setState({ fetchAll: vi.fn().mockResolvedValue(undefined) })
  })

  function renderLayout() {
    const router = createMemoryRouter(
      [{ path: '/', element: <RootLayout />, children: [{ index: true, element: <p>Portada</p> }] }],
      { initialEntries: ['/'] },
    )
    return render(<RouterProvider router={router} />)
  }

  it('shows the store normally', () => {
    renderLayout()
    expect(screen.getByText('Portada')).toBeInTheDocument()
    expect(screen.queryByText(/temporalmente no disponible/i)).not.toBeInTheDocument()
  })

  it('replaces the store with a notice when the API says it is unavailable', () => {
    renderLayout()
    act(() => {
      window.dispatchEvent(new Event(STORE_UNAVAILABLE_EVENT))
    })

    expect(screen.getByRole('heading', { name: /tienda temporalmente no disponible/i })).toBeInTheDocument()
    expect(screen.queryByText('Portada')).not.toBeInTheDocument()
  })
})
