// Etapa 1 por rubro (docs/plan-tienda-por-rubro.md §4). Un comerciante arma desde el panel un producto con talla y
// color, pone en oferta una variante, y un comprador lo compra eligiendo el color en un círculo. Después, el panel
// muestra la línea con la variante y su stock descontado.
//
// Una tienda sin POS: con el POS conectado solo se venden las variantes vinculadas, y eso ya lo cubren las pruebas
// del backend (PosVariantsTest). Solo en escritorio (playwright.config.ts).

import { expect, test } from '@playwright/test'
import { storeUrl } from '../support/env.ts'
import { linkIn, waitForMail } from '../support/mail.ts'
import {
  acceptInvitation,
  createAttribute,
  createShippingZone,
  createVariableProduct,
  disableShipping,
  generateVariants,
  openOrder,
  panelSession,
  restorePanelSession,
  updateVariant,
} from '../support/panel.ts'
import { createStoreViaApi } from '../support/platform.ts'
import { confirmWith, fillCheckoutUntilPayment, openProduct, type Buyer } from '../support/storefront.ts'
import { enableWebpay } from '../support/gateways.ts'

test.describe.configure({ mode: 'serial' })

const SLUG = 'variantes'
const STORE_NAME = 'Tienda Variantes'
const OWNER_EMAIL = `duena-${SLUG}@e2e.test`
const PASSWORD = 'Clave-E2e-Variantes-2026'
const REGION = 'Metropolitana de Santiago'
const PRODUCT = 'Polera variantes'
const BUYER: Buyer = {
  email: `comprador-${SLUG}@e2e.test`,
  firstName: 'Josefa',
  lastName: 'Rojas',
  phone: '+56944444444',
  address: 'Las Acacias 789',
  city: 'Santiago',
  postalCode: '8320000',
  region: REGION,
  commune: 'Santiago',
}

/** Lo que van dejando los pasos. */
const shop = { session: '', productId: 0, orderNumber: '' }

test('preparación: la tienda vende con Webpay', async ({ page }) => {
  const created = await createStoreViaApi({ slug: SLUG, storeName: STORE_NAME, adminName: 'Dueña Variantes', adminEmail: OWNER_EMAIL })
  expect(created.status, created.text).toBe(200)

  const invitation = await waitForMail(OWNER_EMAIL, `Te invitaron a administrar ${STORE_NAME}`)
  await acceptInvitation(page, linkIn(invitation, '/admin/aceptar-invitacion?token='), PASSWORD)
  shop.session = await panelSession(page)

  await createShippingZone(page, SLUG, REGION)
  await disableShipping(page, SLUG)
  await enableWebpay(page, SLUG)
})

test('panel: atributos, producto con variantes y una variante en oferta', async ({ page }) => {
  await restorePanelSession(page, SLUG, shop.session)

  await createAttribute(page, SLUG, 'Talla', 'Botones', [{ value: 'S' }, { value: 'M' }, { value: 'L' }])
  await createAttribute(page, SLUG, 'Color', 'Color', [
    { value: 'Rojo', color: '#d32f2f' },
    { value: 'Azul', color: '#1565c0' },
  ])

  shop.productId = await createVariableProduct(page, SLUG, PRODUCT)
  // Sin SKU, precio ni stock propios: van en cada variante.
  await expect(page.getByLabel('SKU', { exact: true })).toHaveCount(0)

  await generateVariants(page, ['Rojo', 'Azul', 'S', 'M', 'L'], 9990, 6)
  await expect(page.getByLabel(/^Stock de /)).toHaveCount(6)
  // El SKU se genera con el del producto y los valores.
  await expect(page.getByLabel('SKU de Rojo / M', { exact: true })).toHaveValue(/-ROJO-M$/)

  await updateVariant(page, 'Rojo / M', { stock: 5, compareAtPrice: 14990 })
  await updateVariant(page, 'Azul / S', { stock: 3 })

  // Con los atributos fijos, no se puede sumar otro al producto.
  await expect(page.getByText(/Las variantes de este producto usan Color y Talla/)).toBeVisible()
})

test('tienda: elige el color en un círculo, ve la oferta y compra con Webpay', async ({ page }) => {
  await openProduct(page, SLUG, PRODUCT)

  const rojo = page.getByRole('button', { name: 'Rojo', exact: true })
  await expect(rojo).toHaveAttribute('title', 'Color: Rojo')
  await rojo.click()
  await expect(rojo).toHaveAttribute('aria-pressed', 'true')
  await expect(page.getByRole('heading', { name: 'Color: Rojo' })).toBeVisible()

  // En rojo solo la M tiene stock: S y L se ven tachadas y no se eligen.
  const agotada = page.getByRole('button', { name: 'S (agotado)' })
  await expect(agotada).toHaveAttribute('aria-disabled', 'true')
  // force: Playwright no hace clic en un aria-disabled; una persona sí puede, y no debe pasar nada.
  await agotada.click({ force: true })
  await expect(agotada).toHaveAttribute('aria-pressed', 'false')

  await page.getByRole('button', { name: 'M', exact: true }).click()
  await expect(page.getByText('$9.990', { exact: true })).toBeVisible()
  await expect(page.getByText('Precio anterior:').locator('xpath=..')).toHaveText(/\$14\.990/)
  await expect(page.getByText('¡Últimas 5 unidades!')).toBeVisible()
  await expect(page.getByText(/^SKU: VAR-.*-ROJO-M$/)).toBeVisible()

  await fillCheckoutUntilPayment(page, BUYER)
  shop.orderNumber = await confirmWith(page, 'Webpay')
  await page.getByRole('button', { name: 'Pagar', exact: true }).click()
  await expect(page.getByText('¡Gracias por tu compra!')).toBeVisible()
})

test('panel: la orden nombra la variante y su stock bajó', async ({ page }) => {
  await restorePanelSession(page, SLUG, shop.session)

  await openOrder(page, SLUG, shop.orderNumber)
  await expect(page.getByText(`${PRODUCT} (Color: Rojo, Talla: M)`, { exact: true })).toBeVisible()

  await page.goto(storeUrl(SLUG, `/admin/products/${shop.productId}/edit`))
  // El pago se confirma y descuenta el stock en el retorno de Webpay; se recarga hasta verlo.
  await expect(async () => {
    await page.reload()
    await expect(page.getByLabel('Stock de Rojo / M', { exact: true })).toHaveValue('4', { timeout: 2_000 })
  }).toPass({ timeout: 20_000 })
  await expect(page.getByLabel('Stock de Azul / S', { exact: true })).toHaveValue('3')
})
