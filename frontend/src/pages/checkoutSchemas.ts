import { z } from 'zod'
import { isValidRut } from '../utils/rut'

// GAP-13. Sin esto, zod prueba `Function('')` para decidir si compila sus validadores, y la CSP (script-src sin
// 'unsafe-eval', ver csp.ts) lo bloquea y reporta una violación en cada checkout. Funcionaba igual, porque zod
// cae solo al modo sin compilar, pero el aviso ensuciaba justo el reporte que dice si alguien intenta inyectar.
z.config({ jitless: true })

// A7: the checkout used to "validate" with two truthiness booleans — `customer.email &&
// customer.firstName && ...` — which accepted a single character in every field and any string as
// an email. It's the most important form in the app and it was the worst validated one. These are
// the first zod schemas in the codebase; the packages were installed but never imported.

export const contactSchema = z.object({
  email: z.string().min(1, 'El email es obligatorio').email('Ingresa un email válido'),
  firstName: z.string().trim().min(2, 'Ingresa tu nombre'),
  lastName: z.string().trim().min(2, 'Ingresa tu apellido'),
  // Deliberately loose: Chilean numbers get written +56 9 1234 5678, 912345678, (2) 2345 6789…
  // Rejecting on shape would lose real orders, so this only demands enough digits to be a phone.
  phone: z
    .string()
    .trim()
    .min(8, 'Ingresa un teléfono de contacto')
    .regex(/^[+\d][\d\s()-]*$/, 'El teléfono solo puede contener números, espacios, + ( ) y -'),
  // S12. Opcional: solo para que la boleta salga a nombre del comprador. El backend lo vuelve a validar.
  taxId: z
    .string()
    .trim()
    .optional()
    .refine((value) => !value || isValidRut(value), 'Ingresa un RUT válido, por ejemplo 12.345.678-5'),
})

export const addressSchema = z.object({
  addressLine1: z.string().trim().min(4, 'Ingresa tu dirección'),
  addressLine2: z.string().trim().optional(),
  city: z.string().trim().min(2, 'Ingresa tu ciudad'),
  // Opcional: en Chile casi nadie lo conoce y el envío se cotiza por región y comuna.
  postalCode: z.string().trim().optional(),
  // Chosen from the store's own coverage, never typed — a typed value would almost never match a zone,
  // which is how shipping ended up free on every order.
  region: z.string().min(1, 'Selecciona una región'),
  // Catálogo de comunas: siempre hay comunas que elegir, y la comuna decide la zona. Sin ella, una región
  // con una zona por comunas y otra de región entera no puede saber cuál cobrar.
  commune: z.string().min(1, 'Selecciona una comuna'),
})

export type ContactValues = z.infer<typeof contactSchema>
export type AddressValues = z.infer<typeof addressSchema>
