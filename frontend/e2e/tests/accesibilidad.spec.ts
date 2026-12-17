// GAP-19. Revisión automática de accesibilidad (axe) del storefront, para que lo que arregló PROD-24b no vuelva a
// romperse sin que nadie lo note. No reemplaza el recorrido manual con teclado y lector de pantalla de
// docs/pruebas-manuales-gap-19.md: axe ve etiquetas, roles, nombres y contraste, pero no si el orden del foco
// tiene sentido ni si lo que anuncia un lector se entiende.
//
// Falla ante violaciones `serious` o `critical` de WCAG 2.1 A/AA. Las de impacto menor y las que axe no puede
// decidir (p. ej. el contraste del texto sobre la imagen del banner) quedan en el adjunto `axe-<página>.json`
// del reporte, para revisarlas a mano.
//
// Solo en escritorio: el proyecto móvil corre únicamente las pasarelas (playwright.config.ts).

import { AxeBuilder } from '@axe-core/playwright'
import { expect, test, type Page, type TestInfo } from '@playwright/test'
import { queryE2e } from '../support/database.ts'
import { storeUrl } from '../support/env.ts'
import { linkIn, waitForMail } from '../support/mail.ts'
import {
  acceptInvitation,
  chooseBusinessType,
  createAttribute,
  createBanner,
  createCategory,
  createProduct,
  createShippingZone,
  createVariableProduct,
  disableShipping,
  enableBankTransfer,
  enableSpecFilter,
  generateVariants,
  login,
  setBrandAndSpecs,
  setProductCategory,
  updateVariant,
} from '../support/panel.ts'
import { createStoreViaApi } from '../support/platform.ts'
import { fillCheckoutForms, openProduct, trackOrder, type Buyer } from '../support/storefront.ts'

const SLUG = 'accesibilidad'
const STORE_NAME = 'Tienda Accesible'
const OWNER_EMAIL = `duena-${SLUG}@e2e.test`
const PASSWORD = 'Clave-E2e-Accesibilidad-2026'
const REGION = 'Metropolitana de Santiago'
// Destacado: así la tarjeta muestra la etiqueta sobre el color de acento, y axe revisa su contraste.
const PRODUCT = { name: 'Té accesible', sku: 'ACC-TE-01', price: 4990, stock: 20, featured: true }
// Etapa 1 por rubro. Una ficha con círculos de color, tallas agotadas tachadas y una oferta por variante.
const VARIABLE_PRODUCT = 'Polera accesible'
const BUYER: Buyer = {
  email: `comprador-${SLUG}@e2e.test`,
  firstName: 'Valentina',
  lastName: 'Soto',
  phone: '+56933333333',
  address: 'Los Olmos 456',
  city: 'Santiago',
  postalCode: '8320000',
  region: REGION,
  commune: 'Santiago',
}
const WCAG_TAGS = ['wcag2a', 'wcag2aa', 'wcag21a', 'wcag21aa']
const BLOCKING = new Set(['serious', 'critical'])

const shop = { orderNumber: '' }

/**
 * Corre axe sobre la página tal como está y falla con un resumen legible si hay violaciones bloqueantes.
 * El resultado completo (también lo menor y lo incompleto) va adjunto al reporte. Con `only`, revisa solo esa parte.
 */
async function expectAccessible(page: Page, testInfo: TestInfo, label: string, only?: string): Promise<void> {
  const builder = new AxeBuilder({ page }).withTags(WCAG_TAGS)
  const results = await (only ? builder.include(only) : builder).analyze()
  await testInfo.attach(`axe-${label}.json`, {
    body: JSON.stringify({ violations: results.violations, incomplete: results.incomplete }, null, 2),
    contentType: 'application/json',
  })
  const blocking = results.violations
    .filter((violation) => BLOCKING.has(violation.impact ?? ''))
    .map((violation) => {
      const nodes = violation.nodes.map((node) => `${node.html}\n      ${node.failureSummary ?? ''}`.trimEnd())
      return `${violation.id} (${violation.impact}): ${violation.help}\n    ${nodes.join('\n    ')}`
    })
  // Suave: el test sigue con las demás páginas y el reporte las muestra todas juntas.
  expect.soft(blocking, `${label}: violaciones de axe`).toEqual([])
}

// La tienda se prepara una vez. Si un escaneo falla, Playwright reinicia el worker y vuelve a correr el beforeAll:
// la tienda ya existe y no se repite. Así una página con violaciones no impide revisar las demás.
test.beforeAll(async ({ browser }) => {
  test.setTimeout(180_000)
  const [existing] = await queryE2e<{ id: number }>('SELECT id FROM stores WHERE slug = $1', [SLUG])
  if (existing) return

  const page = await browser.newPage()
  try {
    const created = await createStoreViaApi({ slug: SLUG, storeName: STORE_NAME, adminName: 'Dueña Accesible', adminEmail: OWNER_EMAIL })
    expect(created.status, created.text).toBe(200)

    const invitation = await waitForMail(OWNER_EMAIL, `Te invitaron a administrar ${STORE_NAME}`)
    await acceptInvitation(page, linkIn(invitation, '/admin/aceptar-invitacion?token='), PASSWORD)

    await createShippingZone(page, SLUG, REGION)
    await disableShipping(page, SLUG)
    await enableBankTransfer(page, SLUG)
    await createProduct(page, SLUG, PRODUCT)
    await createAttribute(page, SLUG, 'Talla', 'Botones', [{ value: 'S' }, { value: 'M' }])
    await createAttribute(page, SLUG, 'Color', 'Color', [
      { value: 'Rojo', color: '#d32f2f' },
      { value: 'Azul', color: '#1565c0' },
    ])
    const variableId = await createVariableProduct(page, SLUG, VARIABLE_PRODUCT)
    await generateVariants(page, ['Rojo', 'Azul', 'S', 'M'], 7990, 4)
    await updateVariant(page, 'Rojo / M', { stock: 4, compareAtPrice: 9990 })
    // Etapa 2 por rubro. Marca en la tarjeta y en la ficha, y la lista de características.
    await setBrandAndSpecs(page, SLUG, variableId, 'Andes Sur', [
      { name: 'Material', value: 'Algodón' },
      { name: 'Origen', value: 'Chile' },
    ])
    await enableSpecFilter(page, SLUG, 'Material')
    // Etapa 5 por rubro. La guía de tallas, con su botón en la ficha.
    await createCategory(page, SLUG, 'Mujer', { sizeGuideText: 'Si estás entre dos tallas, elige la mayor.' })
    await setProductCategory(page, SLUG, variableId, 'Mujer')
    // Dos banners: con uno solo no hay flechas, puntos ni botón de pausa.
    await createBanner(page, SLUG, 'Temporada de té', 0)
    await createBanner(page, SLUG, 'Envíos a todo Chile', 1)
  } finally {
    await page.close()
  }
})

test('portada, tienda y producto', async ({ page }, testInfo) => {
  await page.goto(storeUrl(SLUG, '/'))
  await expect(page.getByRole('button', { name: 'Pausar el carrusel' })).toBeVisible()
  await expectAccessible(page, testInfo, 'portada')

  await page.goto(storeUrl(SLUG, '/shop'))
  await expect(page.getByRole('link', { name: PRODUCT.name }).first()).toBeVisible()
  await expect(page.getByText('Destacado', { exact: true }).first()).toBeVisible()
  await expectAccessible(page, testInfo, 'tienda')

  // Etapa 3 por rubro. Con un filtro de cada tipo marcado, en el computador y en un celular con los filtros abiertos.
  await page.goto(storeUrl(SLUG, '/shop?brand=andes-sur&attr=color:rojo&spec=material:algodon'))
  await expect(page.getByRole('button', { name: 'Quitar el filtro Marca: Andes Sur' })).toBeVisible()
  await expect(page.getByRole('checkbox', { name: 'Algodón (1)' })).toBeChecked()
  await expect(page.getByRole('checkbox', { name: 'Rojo (1)' })).toBeChecked()
  await expectAccessible(page, testInfo, 'tienda-filtrada')

  const desktop = page.viewportSize()
  await page.setViewportSize({ width: 390, height: 844 })
  await page.getByRole('button', { name: 'Filtros (3)' }).click()
  await expect(page.getByRole('button', { name: 'Ver 1 producto', exact: true })).toBeVisible()
  await expectAccessible(page, testInfo, 'tienda-filtros-celular')
  if (desktop) await page.setViewportSize(desktop)

  await openProduct(page, SLUG, PRODUCT.name)
  await expectAccessible(page, testInfo, 'producto')
})

// Etapa 1 por rubro. Elegido el rojo, la S queda tachada («agotado») y la M muestra la oferta.
test('producto con variantes', async ({ page }, testInfo) => {
  await openProduct(page, SLUG, VARIABLE_PRODUCT)
  await page.getByRole('button', { name: 'Rojo', exact: true }).click()
  await expect(page.getByRole('button', { name: 'S (agotado)' })).toBeVisible()
  await page.getByRole('button', { name: 'M', exact: true }).click()
  await expect(page.getByText('Precio anterior:')).toBeAttached()
  await expect(page.getByRole('heading', { name: 'Características' })).toBeVisible()
  await expectAccessible(page, testInfo, 'producto-variantes')

  // Etapa 5 por rubro.
  await page.getByRole('button', { name: 'Guía de tallas' }).click()
  await expect(page.getByRole('dialog', { name: 'Guía de tallas' })).toBeVisible()
  await expectAccessible(page, testInfo, 'guia-de-tallas')
})

test('carrito: diálogo y página', async ({ page }, testInfo) => {
  await openProduct(page, SLUG, PRODUCT.name)
  await page.getByRole('button', { name: 'Agregar al Carrito' }).click()
  await page.getByRole('button', { name: 'Abrir carrito' }).click()
  await expect(page.getByRole('dialog', { name: 'Tu carrito' })).toBeVisible()
  await expectAccessible(page, testInfo, 'carrito-dialogo')

  await page.keyboard.press('Escape')
  await page.goto(storeUrl(SLUG, '/cart'))
  await expect(page.getByText(PRODUCT.name).first()).toBeVisible()
  await expectAccessible(page, testInfo, 'carrito')
})

test('checkout: errores de campo, pago y confirmación', async ({ page }, testInfo) => {
  await openProduct(page, SLUG, PRODUCT.name)
  await page.getByRole('button', { name: 'Agregar al Carrito' }).click()
  await page.goto(storeUrl(SLUG, '/checkout'))
  await expect(page.getByRole('heading', { name: 'Contacto', level: 2 })).toBeVisible()
  // Sin datos: los mensajes quedan unidos a sus campos.
  await page.getByRole('button', { name: 'Continuar' }).click()
  await expect(page.locator('#email-error')).toBeVisible()
  await expectAccessible(page, testInfo, 'checkout-errores')

  await fillCheckoutForms(page, BUYER)
  await expectAccessible(page, testInfo, 'checkout-pago')

  await page.getByLabel('Transferencia bancaria').check()
  await page.getByRole('button', { name: 'Confirmar Pedido' }).click()
  await expect(page.getByRole('heading', { name: 'Recibimos tu pedido' })).toBeVisible()
  await expect(page.getByText(/Tienes hasta el/)).toBeVisible()
  shop.orderNumber = new URL(page.url()).searchParams.get('order') ?? ''
  expect(shop.orderNumber).toMatch(/^ORD-/)
  await expectAccessible(page, testInfo, 'confirmacion')

  await trackOrder(page, SLUG, shop.orderNumber)
  // El campo lo trae como valor, no como texto: lo único con ese texto es el resultado.
  await expect(page.getByText(shop.orderNumber, { exact: true })).toBeVisible()
  await expectAccessible(page, testInfo, 'seguimiento')
})

test('páginas legales y 404', async ({ page }, testInfo) => {
  const pages = [
    ['terminos', '/terminos-y-condiciones'],
    ['privacidad', '/politica-de-privacidad'],
    ['envios', '/politica-de-envios'],
    ['devoluciones', '/politica-de-devoluciones'],
  ] as const
  for (const [label, path] of pages) {
    await page.goto(storeUrl(SLUG, path))
    await expect(page.getByRole('heading', { level: 1 })).toBeVisible()
    await expectAccessible(page, testInfo, label)
  }

  await page.goto(storeUrl(SLUG, '/no-existe-esta-pagina'))
  await expect(page.getByRole('heading', { level: 1 })).toBeVisible()
  await expectAccessible(page, testInfo, '404')
})

// Etapa 4 por rubro. La tarjeta «Rubro», su diálogo con los círculos de color y las características sugeridas del producto.
// Son las únicas páginas del panel que revisa axe, enteras: también el menú lateral, cuya opción activa no llegaba a 4,5:1, y
// «Atributos», por las etiquetas grises (Badge secondary), que tenían el mismo defecto en todo el panel.
// Se entra con la contraseña y no con una sesión guardada: si otro escaneo falla, el worker nuevo no la tendría.
test('panel: rubro de la tienda y lo que sugiere', async ({ page }, testInfo) => {
  await login(page, SLUG, OWNER_EMAIL, PASSWORD)
  const dialog = await chooseBusinessType(page, SLUG, 'Vestuario')
  await expect(dialog.getByText('Morado')).toBeVisible()
  await expectAccessible(page, testInfo, 'rubro-dialogo')

  await dialog.getByRole('button', { name: 'Cancelar' }).click()
  await expect(dialog).toBeHidden()
  await expect(page.getByRole('button', { name: 'Usar los sugeridos' })).toBeVisible()
  await expectAccessible(page, testInfo, 'rubro-tarjeta')

  // Con la lista abierta, la opción elegida está resaltada: antes, letra oscura sobre el color de acento (4,08:1).
  // Solo la lista: Radix oculta el resto con aria-hidden y no deja salir con Tab, y axe no sabe lo segundo (aria-hidden-focus).
  await page.getByRole('combobox', { name: 'Rubro de la tienda' }).click()
  await expect(page.getByRole('option', { name: 'Vestuario', exact: true })).toBeFocused()
  await expectAccessible(page, testInfo, 'rubro-lista', '[role="listbox"]')

  await page.goto(storeUrl(SLUG, '/admin/products/new'))
  await expect(page.getByRole('group', { name: 'Sugeridas para tu rubro' })).toBeVisible()
  await expectAccessible(page, testInfo, 'rubro-caracteristicas')

  await page.goto(storeUrl(SLUG, '/admin/attributes'))
  await expect(page.getByText('Botones', { exact: true })).toBeVisible()
  await expectAccessible(page, testInfo, 'atributos')
})

// Etapa 5 por rubro. La tarjeta «Guía de tallas» de una categoría que tiene una.
test('panel: guía de tallas de una categoría', async ({ page }, testInfo) => {
  await login(page, SLUG, OWNER_EMAIL, PASSWORD)
  await page.goto(storeUrl(SLUG, '/admin/categories'))
  await page.getByRole('link', { name: 'Editar Mujer' }).click()
  await expect(page.getByRole('img', { name: 'Guía de tallas actual' })).toBeVisible()
  await expectAccessible(page, testInfo, 'guia-de-tallas-panel')
})
