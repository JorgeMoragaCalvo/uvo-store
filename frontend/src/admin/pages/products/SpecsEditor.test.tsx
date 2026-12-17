import { useState } from 'react'
import { describe, expect, it, vi } from 'vitest'
import { render, screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import SpecsEditor from './SpecsEditor'
import { filledSpecs, specsError, toRows } from './specs'
import type { SpecRow } from './specs'
import type { ProductSpec } from '@/types/api'

const onChange = vi.fn<(rows: SpecRow[]) => void>()

function Harness({ specs, suggested }: { specs: ProductSpec[]; suggested?: string[] }) {
  const [rows, setRows] = useState(() => toRows(specs))
  return (
    <SpecsEditor
      rows={rows}
      names={['Material', 'Origen']}
      suggested={suggested}
      onChange={(next) => {
        onChange(next)
        setRows(next)
      }}
    />
  )
}

/** Lo que se guardaría ahora. */
function current() {
  return filledSpecs(onChange.mock.lastCall![0])
}

const material = { name: 'Material', value: 'Algodón' }
const origen = { name: 'Origen', value: 'Chile' }
const peso = { name: 'Peso', value: '200 g' }

// Etapa 2 por rubro. Las características del producto, una fila por dato.
describe('SpecsEditor', () => {
  it('adds a row with the cursor on its name, ready to type', async () => {
    const user = userEvent.setup()
    render(<Harness specs={[]} />)

    await user.click(screen.getByRole('button', { name: 'Agregar característica' }))
    expect(screen.getByLabelText('Característica 1')).toHaveFocus()
    await user.keyboard('Material')
    await user.type(screen.getByLabelText('Valor 1'), 'Algodón')

    expect(current()).toEqual([material])
  })

  it('moves and removes rows, and the ends cannot go further', async () => {
    const user = userEvent.setup()
    render(<Harness specs={[material, origen, peso]} />)

    expect(screen.getByRole('button', { name: 'Subir Material' })).toBeDisabled()
    expect(screen.getByRole('button', { name: 'Bajar Peso' })).toBeDisabled()

    await user.click(screen.getByRole('button', { name: 'Subir Peso' }))
    expect(current()).toEqual([material, peso, origen])
    await user.click(screen.getByRole('button', { name: 'Bajar Material' }))
    expect(current()).toEqual([peso, material, origen])
    await user.click(screen.getByRole('button', { name: 'Quitar Material' }))
    expect(current()).toEqual([peso, origen])
    expect(screen.getByRole('button', { name: 'Agregar característica' })).toHaveFocus()
  })

  it('suggests the names the store already uses', () => {
    render(<Harness specs={[material]} />)

    const listId = screen.getByLabelText('Característica 1').getAttribute('list')
    const options = document.getElementById(listId!)!.querySelectorAll('option')
    expect([...options].map((option) => option.value)).toEqual(['Material', 'Origen'])
  })

  // Etapa 4 por rubro. Los de la plantilla, a un clic: no hay que saber que existen para encontrarlos.
  it('offers the names of the business type, and picking one leaves the cursor on its value', async () => {
    const user = userEvent.setup()
    render(<Harness specs={[{ name: 'MATERIAL', value: 'Lino' }]} suggested={['Material', 'Cuidados']} />)

    const group = screen.getByRole('group', { name: 'Sugeridas para tu rubro' })
    expect(within(group).getAllByRole('button').map((button) => button.textContent)).toEqual(['Cuidados'])

    await user.click(screen.getByRole('button', { name: 'Agregar Cuidados' }))
    expect(screen.getByLabelText('Característica 2')).toHaveValue('Cuidados')
    expect(screen.getByLabelText('Valor 2')).toHaveFocus()
    await user.keyboard('Lavar a mano')
    expect(current()).toEqual([
      { name: 'MATERIAL', value: 'Lino' },
      { name: 'Cuidados', value: 'Lavar a mano' },
    ])
    // Sin ninguna por ofrecer, el grupo se va; al quitar la fila, vuelve.
    expect(screen.queryByRole('group', { name: 'Sugeridas para tu rubro' })).not.toBeInTheDocument()
    await user.click(screen.getByRole('button', { name: 'Quitar Cuidados' }))
    expect(screen.getByRole('button', { name: 'Agregar Cuidados' })).toBeInTheDocument()
  })

  it('adds them to the ones suggested while typing, without repeating', () => {
    render(<Harness specs={[material]} suggested={['material', 'Tipo de piel']} />)

    const listId = screen.getByLabelText('Característica 1').getAttribute('list')
    const options = document.getElementById(listId!)!.querySelectorAll('option')
    expect([...options].map((option) => option.value)).toEqual(['Material', 'Origen', 'Tipo de piel'])
  })

  it('stops at 30', () => {
    render(<Harness specs={Array.from({ length: 30 }, (_, i) => ({ name: `Dato ${i}`, value: 'x' }))} suggested={['Material']} />)

    expect(screen.getByRole('button', { name: 'Agregar característica' })).toBeDisabled()
    expect(screen.getByText('El máximo es 30 características por producto.')).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'Agregar Material' })).not.toBeInTheDocument()
  })
})

describe('specs', () => {
  it('ignores the rows nobody filled, and trims the rest', () => {
    expect(filledSpecs(toRows([{ name: ' Material ', value: ' Algodón ' }, { name: ' ', value: '' }]))).toEqual([material])
    expect(specsError(toRows([{ name: '', value: ' ' }]))).toBeNull()
  })

  it('explains a row left halfway and a repeated pair', () => {
    expect(specsError(toRows([{ name: 'Material', value: '' }]))).toBe('Indica el valor de la característica «Material».')
    expect(specsError(toRows([{ name: '', value: 'Algodón' }]))).toBe(
      'Indica el nombre de la característica «Algodón», por ejemplo «Material».',
    )
    expect(specsError(toRows([material, { name: 'MATERIAL', value: 'algodón' }]))).toBe(
      'La característica «MATERIAL: algodón» está repetida.',
    )
  })

  it('lets a name repeat with another value', () => {
    expect(specsError(toRows([material, { name: 'Material', value: 'Lino' }]))).toBeNull()
  })
})
