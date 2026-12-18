import { useCartStore } from '../../stores/useCartStore'
import type { ShippingOption } from '../../types/api'
import { formatCurrency } from '../../utils/currency'
import { formatDeliveryDate } from '../../utils/deliveryDate'

const names = new Intl.ListFormat('es', { type: 'conjunction' })

/**
 * Etapa 5 por rubro. Cómo recibe el comprador su pedido, con el costo de cada forma. Antes se cobraba la más barata sin decir
 * cuál: con despacho pagado y retiro gratis en la misma zona, todos los pedidos salían como retiro.
 *
 * V47. Si la forma elegida pide el día, debajo va la lista de días. `deliveryDateError` es el aviso del checkout cuando se
 * confirma sin elegirlo.
 */
export default function DeliveryOptions({ deliveryDateError }: { deliveryDateError?: string }) {
  const totals = useCartStore((state) => state.totals)
  const items = useCartStore((state) => state.items)
  const commune = useCartStore((state) => state.commune)
  const chosen = useCartStore((state) => state.shippingMethodId)
  const setShippingMethod = useCartStore((state) => state.setShippingMethod)

  if (!totals.shippingEnabled) return null

  const { shippingOptions, pickupOnlyProductIds } = totals
  // Dos tallas del mismo producto son dos líneas con el mismo nombre.
  const pickupOnlyNames = [
    ...new Map(
      items
        .filter((item) => pickupOnlyProductIds.includes(item.product.id))
        .map((item) => [item.product.id, item.product.name]),
    ).values(),
  ]
  const several = pickupOnlyNames.length > 1
  const pickupOnlyText = `${names.format(pickupOnlyNames)} solo se ${several ? 'retiran' : 'retira'} en tienda`
  const allPickupOnly = items.every((item) => pickupOnlyProductIds.includes(item.product.id))

  if (!totals.shippingAvailable) {
    return (
      <p role="alert" className="rounded bg-red-50 p-3 text-sm text-red-700">
        {pickupOnlyNames.length > 0
          ? `${pickupOnlyText}, y no hay retiro disponible para ${commune || 'la dirección seleccionada'}. ` +
            (allPickupOnly
              ? 'Vuelve atrás y elige otra comuna.'
              : `${several ? 'Quítalos' : 'Quítalo'} del carrito para recibir el resto, o vuelve atrás y elige otra comuna.`)
          : 'No hay envío disponible para la dirección seleccionada. Vuelve atrás y elige otra.'}
      </p>
    )
  }

  if (shippingOptions.length === 0) return null

  const note = pickupOnlyNames.length > 0 && (
    <p className="mb-2 rounded bg-amber-50 p-3 text-sm text-amber-800">
      {allPickupOnly ? `${pickupOnlyText}.` : `${pickupOnlyText}, así que todo el pedido se retira.`}
    </p>
  )

  // Con una sola no hay nada que elegir: se muestra cuál es.
  if (shippingOptions.length === 1) {
    return (
      <section aria-labelledby="delivery-heading">
        <h3 id="delivery-heading" className="mb-2 text-sm font-medium text-dark">
          Cómo recibes tu pedido
        </h3>
        {note}
        <div className="rounded border border-gray-400 p-3">
          <OptionDetail option={shippingOptions[0]} />
        </div>
        <DeliveryDatePicker option={shippingOptions[0]} error={deliveryDateError} />
      </section>
    )
  }

  const selected = chosen ?? totals.shippingMethodId
  const selectedOption = shippingOptions.find((option) => option.methodId === selected)

  return (
    <>
      <fieldset>
        <legend className="mb-2 text-sm font-medium text-dark">¿Cómo quieres recibirlo?</legend>
        {note}
        <div className="space-y-2">
          {shippingOptions.map((option) => (
            <label
              key={option.methodId}
              className="flex cursor-pointer items-start gap-3 rounded border border-gray-400 p-3 has-checked:border-primary has-checked:ring-1 has-checked:ring-primary"
            >
              <input
                type="radio"
                name="shippingMethod"
                value={option.methodId}
                checked={option.methodId === selected}
                onChange={() => setShippingMethod(option.methodId)}
                className="mt-0.5"
              />
              <OptionDetail option={option} />
            </label>
          ))}
        </div>
      </fieldset>
      {selectedOption && <DeliveryDatePicker option={selectedOption} error={deliveryDateError} />}
    </>
  )
}

/**
 * V47. Los días que ofrece la forma elegida, si la pide. Una lista y no un calendario: son pocos días (los que el comerciante
 * permite) y un <select> nativo funciona igual con teclado, lector de pantalla y en el teléfono.
 */
function DeliveryDatePicker({ option, error }: { option: ShippingOption; error?: string }) {
  const deliveryDate = useCartStore((state) => state.deliveryDate)
  const setDeliveryDate = useCartStore((state) => state.setDeliveryDate)

  if (!option.deliveryDates) return null

  if (option.deliveryDates.length === 0) {
    return (
      <p role="alert" className="mt-2 rounded bg-red-50 p-3 text-sm text-red-700">
        «{option.name}» no tiene días disponibles por ahora. Elige otra forma de recibir tu pedido.
      </p>
    )
  }

  return (
    <div className="mt-3">
      <label htmlFor="deliveryDate" className="mb-1 block text-sm font-medium text-dark">
        {option.pickup ? 'Día de retiro' : 'Día de entrega'}
      </label>
      <select
        id="deliveryDate"
        value={deliveryDate ?? ''}
        onChange={(event) => setDeliveryDate(event.target.value || null)}
        aria-invalid={error ? true : undefined}
        aria-describedby={error ? 'deliveryDate-error' : undefined}
        className="w-full rounded border border-gray-400 px-3 py-2 text-base sm:text-sm"
      >
        <option value="">Elige un día</option>
        {option.deliveryDates.map((date) => (
          <option key={date} value={date}>
            {capitalize(formatDeliveryDate(date))}
          </option>
        ))}
      </select>
      {error && (
        <p id="deliveryDate-error" className="mt-1 text-xs text-red-700">
          {error}
        </p>
      )}
    </div>
  )
}

function capitalize(text: string) {
  return text.charAt(0).toUpperCase() + text.slice(1)
}

// Solo <span>: dentro de una etiqueta <label> no van bloques.
function OptionDetail({ option }: { option: ShippingOption }) {
  return (
    <span className="block min-w-0 flex-1 text-sm">
      <span className="flex justify-between gap-3 font-medium text-dark">
        <span className="min-w-0 break-words">{option.name}</span>
        <span className="shrink-0">{option.cost > 0 ? formatCurrency(option.cost) : 'Gratis'}</span>
      </span>
      {/* V47. Si pide el día, el plazo lo dice la lista de días: «2-4 días hábiles» junto a ella confundiría. */}
      {option.deliveryTime && !option.deliveryDates && (
        <span className="block text-secondary">
          {option.pickup ? 'Listo para retirar' : 'Entrega'}: {option.deliveryTime}
        </span>
      )}
      {option.description && (
        <span className="block whitespace-pre-line break-words text-secondary">{option.description}</span>
      )}
    </span>
  )
}
