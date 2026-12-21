// PROD-14a. Pasos del panel de administración que repiten las dos tiendas del circuito.
//
// Los selectores van por rol, label o texto, como los ve una persona; la app no tiene data-testid.

import { expect, type Page } from '@playwright/test'
import { DOUBLES_SMTP_PORT, storeUrl } from './env.ts'

/** Clave de persistencia de la sesión del panel (useAdminAuthStore). */
export const ADMIN_AUTH_KEY = 'uvostore_admin_auth'

export async function acceptInvitation(page: Page, link: string, password: string): Promise<void> {
  await page.goto(link)
  await expect(page.getByText('Elige tu contraseña')).toBeVisible()
  await page.getByLabel('Contraseña', { exact: true }).fill(password)
  await page.getByLabel('Confirmar contraseña').fill(password)
  await page.getByRole('button', { name: 'Entrar al panel' }).click()
  await expect(page.getByRole('button', { name: 'Salir' })).toBeVisible()
}

export async function logout(page: Page): Promise<void> {
  await page.getByRole('button', { name: 'Salir' }).click()
  await expect(page).toHaveURL(/\/admin\/login$/)
}

export async function login(page: Page, slug: string, email: string, password: string): Promise<void> {
  await page.goto(storeUrl(slug, '/admin/login'))
  await page.getByLabel('Correo electrónico').fill(email)
  await page.getByLabel('Contraseña').fill(password)
  await page.getByRole('button', { name: 'Ingresar' }).click()
  await expect(page.getByRole('button', { name: 'Salir' })).toBeVisible()
}

/** La sesión del panel tal como la guarda el navegador, para reabrirla en otro test sin repetir el login. */
export async function panelSession(page: Page): Promise<string> {
  const raw = await page.evaluate((key) => window.localStorage.getItem(key), ADMIN_AUTH_KEY)
  if (!raw) throw new Error('No hay sesión del panel en el navegador')
  return raw
}

export function sessionToken(session: string): string {
  return (JSON.parse(session) as { state: { token: string } }).state.token
}

/** Deja la sesión en el localStorage del origen de la tienda antes de que cargue la app. */
export async function restorePanelSession(page: Page, slug: string, session: string): Promise<void> {
  await page.addInitScript(
    ({ host, key, value }) => {
      if (window.location.host === host && !window.sessionStorage.getItem('e2e-session-restored')) {
        window.localStorage.setItem(key, value)
        window.sessionStorage.setItem('e2e-session-restored', '1')
      }
    },
    { host: new URL(storeUrl(slug)).host, key: ADMIN_AUTH_KEY, value: session },
  )
}

/**
 * Una zona de envío activa: sin ella el checkout no ofrece región y no se puede comprar. La región se marca en
 * el catálogo con su nombre canónico, y «Toda la región» viene marcada.
 */
export async function createShippingZone(page: Page, slug: string, region: string): Promise<void> {
  await page.goto(storeUrl(slug, '/admin/shipping/zones/new'))
  await page.getByLabel('Nombre').fill(`Zona ${region}`)
  await page.getByRole('switch', { name: region, exact: true }).click()
  await page.getByRole('button', { name: 'Guardar' }).click()
  await expect(page.getByText('Zona creada')).toBeVisible()
}

/**
 * Apaga «Envío habilitado» en Config. general: la compra sale sin costo de envío y sin métodos ni tarifas.
 * Guarda el formulario completo, así que también reescribe los ajustes del POS con lo que muestra.
 */
export async function disableShipping(page: Page, slug: string): Promise<void> {
  await page.goto(storeUrl(slug, '/admin/settings/general'))
  await page.getByRole('tab', { name: 'Envío' }).click()
  const toggle = page.getByRole('switch', { name: 'Envío habilitado' })
  await expect(toggle).toBeChecked()
  await toggle.click()
  await expect(toggle).not.toBeChecked()
  await page.getByRole('button', { name: 'Guardar cambios' }).click()
  await expect(page.getByText('Configuración guardada')).toBeVisible()
}

/**
 * IMP-07. El pago manual es una transferencia que la tienda activa con sus datos en «Pasarelas de pago»; sin eso el
 * checkout no lo ofrece.
 */
export async function enableBankTransfer(page: Page, slug: string): Promise<void> {
  await page.goto(storeUrl(slug, '/admin/payment-gateways'))
  await page.getByLabel('Titular de la cuenta').fill('Comercial E2E SpA')
  await page.getByLabel('RUT del titular').fill('76.123.456-0')
  await page.getByLabel('Banco o institución', { exact: true }).selectOption('BancoEstado')
  await page.getByLabel('Tipo de cuenta').selectOption('CORRIENTE')
  await page.getByLabel('Número de cuenta').fill('000123456')
  await page.getByLabel('Correo para el comprobante').fill('pagos@e2e.test')
  const toggle = page.locator('#bank-enabled')
  await toggle.click()
  await expect(toggle).toBeChecked()
  const card = page.locator('[data-slot="card"]').filter({ hasText: 'Transferencia bancaria' })
  await card.getByRole('button', { name: 'Guardar' }).click()
  await expect(page.getByText('Transferencia bancaria actualizada')).toBeVisible()
}

/**
 * V49. Una tienda parte sin servicio de correo: sin esto, el pedido recibido, la confirmación y la boleta no salen. Usa
 * el SMTP propio apuntado al doble (sin cifrar: el backend del E2E corre con MAIL_STORE_SMTP_ALLOW_LOCAL_RELAY).
 */
export async function configureOwnMail(page: Page, slug: string): Promise<void> {
  await page.goto(storeUrl(slug, '/admin/settings/mail'))
  await page.getByLabel('Mi propio servidor de correo (SMTP)').check()
  await page.getByLabel('Servidor SMTP').fill('127.0.0.1')
  await page.getByLabel('Puerto').fill(String(DOUBLES_SMTP_PORT))
  await page.getByLabel('Seguridad').selectOption('NONE')
  await page.getByLabel('Enviar desde (correo)').fill(`ventas@${slug}.e2e.test`)
  await page.getByRole('button', { name: 'Guardar' }).click()
  await expect(page.getByText('Configuración de correo guardada')).toBeVisible()
}

export interface PanelProduct {
  name: string
  sku: string
  price: number
  stock: number
  /** GAP-19. Marca «Destacado»: la tarjeta del storefront muestra la etiqueta sobre el color de acento. */
  featured?: boolean
}

export async function createProduct(page: Page, slug: string, product: PanelProduct): Promise<void> {
  await page.goto(storeUrl(slug, '/admin/products/new'))
  await page.getByLabel('Nombre', { exact: true }).fill(product.name)
  await page.getByLabel('SKU', { exact: true }).fill(product.sku)
  await page.getByLabel('Precio', { exact: true }).fill(String(product.price))
  // Exacto: «Gestionar stock» también contiene «Stock».
  await page.getByLabel('Stock', { exact: true }).fill(String(product.stock))
  if (product.featured) await page.getByRole('switch', { name: 'Destacado', exact: true }).click()
  await page.getByRole('button', { name: 'Guardar' }).click()
  await expect(page.getByText('Producto creado')).toBeVisible()
  await expect(page).toHaveURL(/\/admin\/products$/)
}

/** PNG de 1×1: el backend reconoce la imagen por su firma, no por el nombre ni el tipo declarado. */
export const PNG_1X1 = Buffer.from(
  'iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNk+M9QDwADhgGAWjR9awAAAABJRU5ErkJggg==',
  'base64',
)

/** GAP-19. Un banner de portada con imagen subida (va a /uploads con el almacenamiento local). */
export async function createBanner(page: Page, slug: string, title: string, sortOrder: number): Promise<void> {
  await page.goto(storeUrl(slug, '/admin/banners/new'))
  // Exactos: «Título» también está en «Subtítulo».
  await page.getByLabel('Título', { exact: true }).fill(title)
  await page.getByLabel('Descripción', { exact: true }).fill(`Descripción de ${title}`)
  await page.getByLabel('Texto botón principal', { exact: true }).fill('Ver tienda')
  await page.getByLabel('Link botón principal', { exact: true }).fill('/shop')
  await page.getByLabel('Orden', { exact: true }).fill(String(sortOrder))
  // Exacto: el botón «?» de al lado se llama «Ayuda: Imagen (desktop)».
  await page.getByLabel('Imagen (desktop)', { exact: true }).setInputFiles({ name: 'banner.png', mimeType: 'image/png', buffer: PNG_1X1 })
  await page.getByRole('button', { name: 'Guardar' }).click()
  await expect(page.getByText('Banner creado')).toBeVisible()
  await expect(page).toHaveURL(/\/admin\/banners$/)
}

/** La celda de stock de un producto en `/admin/products` (columnas: Producto, SKU, Precio, Stock…). */
export async function expectStockInList(page: Page, slug: string, sku: string, stock: number): Promise<void> {
  await page.goto(storeUrl(slug, '/admin/products'))
  const row = page.getByRole('row').filter({ hasText: sku })
  await expect(row.getByRole('cell').nth(3)).toHaveText(String(stock))
}

export async function openOrder(page: Page, slug: string, orderNumber: string): Promise<void> {
  await page.goto(storeUrl(slug, '/admin/orders'))
  await page.getByRole('link', { name: orderNumber }).click()
  await expect(page.getByRole('heading', { level: 1, name: orderNumber })).toBeVisible()
}

/**
 * Cambia «Estado de pago» en el detalle de la orden. El Select de Radix no tiene nombre accesible (su Label no
 * apunta a él), así que se ubica por el contenedor del texto.
 */
export async function setPaymentStatus(page: Page, status: string): Promise<void> {
  const select = page.getByText('Estado de pago', { exact: true }).locator('xpath=..').getByRole('combobox')
  await select.click()
  await page.getByRole('option', { name: status, exact: true }).click()
  await expect(page.getByText('Estado de pago actualizado')).toBeVisible()
  await expect(select).toHaveText(status)
}

export async function saveTracking(page: Page, trackingNumber: string): Promise<void> {
  await page.getByLabel('Número de seguimiento').fill(trackingNumber)
  await page.getByRole('button', { name: 'Guardar' }).click()
  await expect(page.getByText('Seguimiento guardado')).toBeVisible()
}

/** GAP-08. «Cancelar orden» en el detalle abierto. */
export async function cancelOrder(page: Page): Promise<void> {
  await page.getByRole('button', { name: 'Cancelar orden' }).click()
  await expect(page.getByText('Orden cancelada')).toBeVisible()
}

/** GAP-08. Un reembolso desde la tarjeta «Reembolsos» del detalle abierto; sin monto es todo el saldo. */
export async function refund(page: Page, reason: string, amount?: number): Promise<void> {
  await page.getByLabel('Monto (vacío = todo el saldo)').fill(amount === undefined ? '' : String(amount))
  await page.getByLabel('Motivo').fill(reason)
  await page.getByRole('button', { name: 'Reembolsar', exact: true }).click()
  await expect(page.getByText('Reembolso realizado')).toBeVisible()
}

/** El importe de una fila de la tarjeta «Reembolsos» («Devuelto», «Por devolver»), tal como se ve. */
export function refundRow(page: Page, label: 'Devuelto' | 'Por devolver') {
  return page.getByText(label, { exact: true }).locator('xpath=..').locator('span').last()
}
