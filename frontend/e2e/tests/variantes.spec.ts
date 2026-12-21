// Etapa 1 por rubro (docs/plan-tienda-por-rubro.md §4). Un comerciante arma desde el panel un producto con talla y
// color, pone en oferta una variante, y un comprador lo compra eligiendo el color en un círculo. Después, el panel
// muestra la línea con la variante y su stock descontado.
//
// Etapa 2 (§5.1). El mismo producto lleva marca y características: se ven en la ficha, la marca lleva a los demás
// productos de esa marca, y el buscador lo encuentra por cualquiera de ellas o por el SKU de una variante.
//
// Etapa 3 (§5.2). El comerciante enciende «Material» en «Filtros» y el comprador filtra por color, talla y material, en
// el computador y en un celular.
//
// Etapa 4 (§5.3). La tienda, que ya vende, elige el rubro «Vestuario» y agrega lo sugerido: se suma lo que falta, en su
// lugar, sin tocar sus variantes. Los beneficios del rubro llegan a la portada solo al guardar.
//
// Etapa 5 (§6.1). La guía de tallas se sube a «Mujer» y la muestra la ficha de un producto de «Poleras», su subcategoría.
//
// Una tienda sin POS: con el POS conectado solo se venden las variantes vinculadas, y eso ya lo cubren las pruebas
// del backend (PosVariantsTest). Solo en escritorio (playwright.config.ts).

import { expect, test } from '@playwright/test'
import { storeUrl } from '../support/env.ts'
import { linkIn, waitForMail } from '../support/mail.ts'
import {
  acceptInvitation,
  chooseBusinessType,
  createAttribute,
  createCategory,
  createProduct,
  createShippingZone,
  createVariableProduct,
  disableShipping,
  enableSpecFilter,
  expectAttributeValues,
  generateVariants,
  openOrder,
  panelSession,
  restorePanelSession,
  setBrandAndSpecs,
  setProductCategory,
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
/** Sin marca ni características: lo que el filtro por marca tiene que dejar fuera. */
const OTHER_PRODUCT = { name: 'Taza sin marca', sku: 'VAR-TAZA-01', price: 4990, stock: 8 }
const SIZE_GUIDE_TEXT = 'Si estás entre dos tallas, elige la mayor.'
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

test('panel: crea la marca desde el producto, agrega características y lo encuentra por ambas', async ({ page }) => {
  await restorePanelSession(page, SLUG, shop.session)

  await createProduct(page, SLUG, OTHER_PRODUCT)
  await setBrandAndSpecs(page, SLUG, shop.productId, 'Andes Sur', [
    { name: 'Material', value: 'Algodón orgánico' },
    { name: 'Cuidados', value: 'Lavar a 30°.\nNo planchar.' },
  ])

  // La lista muestra la marca, y se busca por ella o por el SKU de una variante.
  const search = page.getByPlaceholder('Buscar por nombre, SKU o marca…')
  for (const term of ['andes', 'rojo-m']) {
    await search.fill(term)
    await expect(page.getByRole('row').filter({ hasText: PRODUCT })).toContainText('Andes Sur')
    await expect(page.getByRole('row').filter({ hasText: OTHER_PRODUCT.name })).toHaveCount(0)
  }

  // Lo guardado vuelve al formulario.
  await page.goto(storeUrl(SLUG, `/admin/products/${shop.productId}/edit`))
  await expect(page.getByRole('combobox', { name: 'Marca' })).toHaveText('Andes Sur')
  await expect(page.getByLabel('Característica 2', { exact: true })).toHaveValue('Cuidados')
  await expect(page.getByLabel('Valor 2', { exact: true })).toHaveValue('Lavar a 30°.\nNo planchar.')

  // En uso no se elimina, y el aviso dice por qué.
  await page.goto(storeUrl(SLUG, '/admin/brands'))
  await page.getByRole('button', { name: 'Eliminar Andes Sur' }).click()
  await page.getByRole('alertdialog').getByRole('button', { name: 'Eliminar' }).click()
  await expect(page.getByText(/La marca «Andes Sur» la usa 1 producto/)).toBeVisible()
  await expect(page.getByRole('cell', { name: 'Andes Sur', exact: true })).toBeVisible()
})

test('tienda: la ficha muestra marca y características, y la marca lleva a sus productos', async ({ page }) => {
  const polera = page.getByRole('link', { name: PRODUCT, exact: true })
  const taza = page.getByRole('link', { name: OTHER_PRODUCT.name, exact: true })

  for (const term of ['andes sur', 'algodón', 'rojo-m']) {
    await page.goto(storeUrl(SLUG, `/shop?search=${encodeURIComponent(term)}`))
    await expect(polera).toHaveCount(1)
    await expect(taza).toHaveCount(0)
  }
  await polera.click()

  await expect(page.getByRole('heading', { name: 'Características' })).toBeVisible()
  await expect(page.getByRole('term')).toHaveText(['Material', 'Cuidados'])
  await expect(page.getByRole('definition').first()).toHaveText('Algodón orgánico')

  await page.getByRole('link', { name: 'Marca: Andes Sur' }).click()
  await expect(page).toHaveURL(/\/shop\?brand=andes-sur$/)
  await expect(page.getByText('Marca: Andes Sur', { exact: true })).toBeVisible()
  await expect(polera).toBeVisible()
  await expect(taza).toHaveCount(0)

  await page.getByRole('button', { name: 'Quitar el filtro Marca: Andes Sur' }).click()
  await expect(taza).toBeVisible()
  await expect(polera).toBeVisible()
  await expect(page).toHaveURL(/\/shop$/)
})

test('panel: enciende «Material» como filtro de la tienda', async ({ page }) => {
  await restorePanelSession(page, SLUG, shop.session)

  await enableSpecFilter(page, SLUG, 'Material')

  await page.reload()
  await expect(page.getByRole('switch', { name: 'Mostrar Material como filtro' })).toBeChecked()
  await expect(page.getByRole('switch', { name: 'Mostrar Cuidados como filtro' })).not.toBeChecked()
})

test('tienda: filtra por color, talla y material, con cuántos productos hay en cada opción', async ({ page }) => {
  const polera = page.getByRole('link', { name: PRODUCT, exact: true })
  const taza = page.getByRole('link', { name: OTHER_PRODUCT.name, exact: true })
  const option = (name: string | RegExp) => page.getByRole('checkbox', { name })

  await page.goto(storeUrl(SLUG, '/shop'))
  await expect(page.getByText('2 productos', { exact: true })).toBeVisible()
  // Marca y atributos salen solos; de las características, solo la encendida.
  for (const name of ['Marca', 'Color', 'Talla', 'Material']) {
    await expect(page.getByRole('group', { name, exact: true })).toBeVisible()
  }
  await expect(page.getByRole('group', { name: 'Cuidados' })).toHaveCount(0)

  await option('Rojo (1)').click()
  await expect(page.getByText('Color: Rojo', { exact: true })).toBeVisible()
  await expect(page.getByText('1 producto', { exact: true })).toBeVisible()
  await expect(polera).toBeVisible()
  await expect(taza).toHaveCount(0)

  await option('M (1)').click()
  await option('Algodón orgánico (1)').click()
  await expect(page.getByText('Talla: M', { exact: true })).toBeVisible()
  await expect(page.getByText('Material: Algodón orgánico', { exact: true })).toBeVisible()
  await expect(polera).toBeVisible()

  // Con stock, en M solo queda la roja: la azul está, pero en S. Es la misma variante la que tiene que cumplir todo.
  await option('Solo en stock').click()
  await expect(option(/^Azul/)).toHaveCount(0)
  await expect(option('Rojo (1)')).toBeChecked()
  await expect(polera).toBeVisible()
  await page.getByRole('button', { name: 'Quitar el filtro Talla: M' }).click()
  await expect(option('Azul (1)')).toBeVisible()

  // Lo filtrado va en la dirección: al recargar, o en otro equipo, se ve lo mismo.
  await page.reload()
  await expect(option('Rojo (1)')).toBeChecked()
  await expect(option('Algodón orgánico (1)')).toBeChecked()
  await expect(page.getByText('Talla: M', { exact: true })).toHaveCount(0)

  await page.getByRole('button', { name: 'Limpiar filtros' }).click()
  await expect(page.getByText('2 productos', { exact: true })).toBeVisible()
  await expect(page).toHaveURL(/\/shop$/)
})

test('tienda en un celular: abre los filtros y llega a los resultados con «Ver 1 producto»', async ({ page }) => {
  await page.setViewportSize({ width: 390, height: 844 })
  await page.goto(storeUrl(SLUG, '/shop'))
  const rojo = page.getByRole('checkbox', { name: 'Rojo (1)' })
  await expect(page.getByText('2 productos', { exact: true })).toBeVisible()
  await expect(rojo).toBeHidden()

  await page.getByRole('button', { name: 'Filtros', exact: true }).click()
  await rojo.click()
  await page.getByRole('button', { name: 'Ver 1 producto', exact: true }).click()

  await expect(rojo).toBeHidden()
  await expect(page.getByRole('button', { name: 'Filtros (1)' })).toHaveAttribute('aria-expanded', 'false')
  await expect(page.getByText('Color: Rojo', { exact: true })).toBeInViewport()
  await expect(page.getByRole('link', { name: PRODUCT, exact: true })).toBeInViewport()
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

test('panel: elige su rubro y agrega solo lo que le falta, sin tocar las variantes', async ({ page }) => {
  await restorePanelSession(page, SLUG, shop.session)

  const dialog = await chooseBusinessType(page, SLUG, 'Vestuario')
  await expect(dialog.getByRole('listitem').filter({ hasText: 'Talla' })).toHaveText(
    'Talla (ya lo tienes; se le agregan valores): XSXLXXL',
  )
  // «Material» ya es un filtro de la tienda: no hay filtros que agregar.
  await expect(dialog.getByRole('heading', { name: 'Características que servirán de filtro' })).toHaveCount(0)
  await dialog.getByRole('button', { name: 'Agregar', exact: true }).click()
  await expect(page.getByText('Tu tienda ya tiene todo lo sugerido para Vestuario.')).toBeFocused()

  await page.goto(storeUrl(SLUG, '/admin/attributes'))
  await expectAttributeValues(page, 'Talla', ['XS', 'S', 'M', 'L', 'XL', 'XXL'])

  await page.goto(storeUrl(SLUG, `/admin/products/${shop.productId}/edit`))
  await expect(page.getByLabel(/^Stock de /)).toHaveCount(6)
  await expect(page.getByLabel('Stock de Azul / S', { exact: true })).toHaveValue('3')
})

test('panel y tienda: los beneficios sugeridos se publican al guardar, no antes', async ({ page }) => {
  await restorePanelSession(page, SLUG, shop.session)
  await page.goto(storeUrl(SLUG, '/admin/settings/store'))
  await page.getByRole('button', { name: 'Usar los sugeridos' }).click()
  await expect(page.getByLabel('Beneficio 2: título')).toHaveValue('Cambios de talla')

  const shopper = await page.context().newPage()
  await shopper.goto(storeUrl(SLUG, '/'))
  await expect(shopper.getByRole('link', { name: PRODUCT }).first()).toBeVisible()
  await expect(shopper.getByText('Cambios de talla')).toHaveCount(0)

  await page.getByRole('button', { name: 'Guardar cambios' }).click()
  // El aviso y no «Descartar cambios», que también se deshabilita mientras guarda: la portada se recargaba antes de tiempo.
  await expect(page.getByText('Configuración de tienda guardada')).toBeVisible()
  await shopper.reload()
  await expect(shopper.getByText('Cambios de talla')).toBeVisible()
})

test('panel: sube la guía de tallas a una categoría, y la subcategoría dice que la usa', async ({ page }) => {
  await restorePanelSession(page, SLUG, shop.session)
  await createCategory(page, SLUG, 'Mujer', { sizeGuideText: SIZE_GUIDE_TEXT })
  await createCategory(page, SLUG, 'Poleras', { parent: 'Mujer' })

  await page.getByRole('link', { name: 'Editar Poleras' }).click()
  await expect(page.getByText('Usa la guía de «Mujer». Si subes una aquí, la reemplaza en esta categoría.')).toBeVisible()

  await setProductCategory(page, SLUG, shop.productId, 'Poleras')
})

test('tienda: abre la guía de tallas desde la ficha, y sin guía no hay botón', async ({ page }) => {
  await openProduct(page, SLUG, PRODUCT)
  await page.getByRole('button', { name: 'Guía de tallas' }).click()

  const dialog = page.getByRole('dialog', { name: 'Guía de tallas' })
  await expect(dialog.getByText(SIZE_GUIDE_TEXT)).toBeVisible()
  // La imagen llega de verdad, no solo su etiqueta.
  const image = dialog.getByRole('img', { name: 'Tabla de medidas por talla' })
  await expect.poll(() => image.evaluate((node) => (node as HTMLImageElement).naturalWidth)).toBeGreaterThan(0)
  await expect(dialog.getByRole('link', { name: /Abrir la imagen completa/ })).toHaveAttribute('href', /\/size-guides\//)

  await page.keyboard.press('Escape')
  await expect(dialog).toBeHidden()
  await expect(page.getByRole('button', { name: 'Guía de tallas' })).toBeFocused()

  await openProduct(page, SLUG, OTHER_PRODUCT.name)
  await expect(page.getByRole('button', { name: 'Guía de tallas' })).toHaveCount(0)
})

// Un teléfono chico. El menú no se desplazaba y dejaba fuera las últimas secciones; y en la tabla de variantes, las
// columnas fijas tapaban el precio y el stock.
test('panel en un celular: cada variante es una ficha, y el menú llega a la última sección', async ({ page }) => {
  await page.setViewportSize({ width: 360, height: 640 })
  await restorePanelSession(page, SLUG, shop.session)
  await page.goto(storeUrl(SLUG, `/admin/products/${shop.productId}/edit`))

  const stock = page.getByLabel('Stock de Azul / L', { exact: true })
  await stock.fill('6')
  // El campo se ve entero, al lado del de peso y no debajo de una columna fija.
  expect((await stock.boundingBox())?.width).toBeGreaterThan(100)
  expect(await page.evaluate(() => document.documentElement.scrollWidth - window.innerWidth)).toBeLessThanOrEqual(0)
  await page.getByRole('button', { name: 'Guardar Azul / L', exact: true }).click()
  await expect(page.getByText('Variante guardada')).toBeVisible()

  // El aviso queda abajo: con la página al final, no tapa su último botón.
  await page.evaluate(() => window.scrollTo(0, document.documentElement.scrollHeight))
  const notice = await page.locator('[data-sonner-toast]').first().boundingBox()
  const last = await page.locator('#admin-main button').last().boundingBox()
  expect(last!.y + last!.height).toBeLessThanOrEqual(notice!.y)

  await page.getByRole('button', { name: 'Abrir menú' }).click()
  await page.getByRole('dialog', { name: 'UvoStore Admin' }).getByRole('link', { name: 'Config. general' }).click()
  await expect(page.getByRole('heading', { level: 1 })).toBeVisible()
  await expect(page).toHaveURL(/\/admin\/settings\/general$/)
})
