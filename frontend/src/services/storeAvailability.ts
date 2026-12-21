// F3. La vitrina de una tienda suspendida o de baja por su suscripción responde 503 con este código. El interceptor de
// `api` emite el evento y RootLayout lo escucha. Viven aparte de `api` para que las pruebas que simulan ese módulo no
// tengan que conocerlos.
export const STORE_UNAVAILABLE_CODE = 'STORE_UNAVAILABLE'
export const STORE_UNAVAILABLE_EVENT = 'uvostore:store-unavailable'
