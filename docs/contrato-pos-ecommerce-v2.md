# Contrato UvoPOS ↔ uvo-store, versión 2

| | |
|---|---|
| Versión | **2.0.0-borrador** (11-dic-2026) |
| Estado | Propuesta para revisar con el equipo de AlfozAPI. **Nadie lo implementa todavía.** |
| Base | [`contrato-pos-ecommerce.md`](contrato-pos-ecommerce.md) v1 (1.0.0-borrador), que uvo-store ya implementa (IMP-08, V38). |
| Origen | [`plan-sincronizacion-alfozapi.md`](plan-sincronizacion-alfozapi.md) §7, con las decisiones del §11 (10-dic-2026). |
| Ejemplos | [`contrato-pos-ecommerce-v2/ejemplos/`](contrato-pos-ecommerce-v2/ejemplos/). Son parte del contrato. Si el texto y un ejemplo no coinciden, se corrige uno de los dos antes de aprobar. |

## 1. Qué cambia respecto de la v1

La v1 va en un solo sentido: el POS manda y la tienda no crea ni edita productos. La v2 lo hace **bidireccional sin crear dos dueños del mismo dato**:

- AlfozAPI sigue siendo el **registro maestro** de catálogo y stock.
- La tienda edita, pero su edición viaja como un **comando con la versión** sobre la que se hizo. AlfozAPI lo aplica o lo rechaza por conflicto (§6).
- El stock nunca se fija como número desde la tienda. Viaja como **movimiento** con motivo (§7).

| Tema | v1 | v2 |
|---|---|---|
| Cabecera | `X-Uvo-Contract: 1` | `X-Uvo-Contract: 2` (§2) |
| Rutas en AlfozAPI | `/api/v1/orders/external`, `/api/v1/products/snapshot` | Todas bajo `/api/v1/integraciones/ecommerce/` (§2) |
| Avisos del POS | Cuatro avisos parciales en camelCase (`product-created`, `product-updated`, `stock-updated`, `stock-alert`) | Un aviso con **el estado completo** del producto o la categoría, compactado (§5) |
| Edición desde la tienda | No existe | Comandos con `command_id` y `base_version` (§6) |
| Stock desde la tienda | No existe | Ajustes como movimiento con motivo (§7) |
| Documento de la venta | Siempre Boleta NT 999 | 999 por defecto, o DTE 39/41 emitido aparte, configurable (§8.3) |
| Reembolso | Punto abierto 5 | Reversa de venta (§9) |
| Llaves | Las entrega el POS por un canal acordado | Las genera AlfozAPI y las entrega máquina a máquina, con permisos (§3) |
| Suscripción | No existe | Derecho de uso firmado con Ed25519 (§11) |
| Empresa | Punto abierto 6 | `GET …/connection` con RUT, estado y permisos (§3.4) |

**Lo que no cambia y se cita de la v1:**

- la firma `UVO-HMAC-SHA256`, sus cabeceras y sus reglas (v1 §3), salvo el valor de `X-Uvo-Contract` y que la línea `{MÉTODO}` de la canónica ahora también admite `PATCH` (§6.3);
- la idempotencia de la venta (v1 §8), que se extiende a los comandos;
- la consulta de una venta (v1 §9) y la clasificación de resultados (v1 §10), que se extienden a los comandos. Una
  excepción: con contrato 2 la tienda **reintenta sola** una venta incierta que la consulta no resolvió (v1 §10 los
  tiene apagados). AlfozAPI guarda la clave en la misma transacción que la venta y el stock, y la prueba de carga
  del 16-dic-2026 lo comprobó con caídas a mitad de la entrega y ventas reenviadas: ninguna se duplicó;
- el formato de error (v1 §11);
- la obligación de la tienda de no devolver unidades de ventas web que todavía no llegaron al POS (v1 §6).

## 2. Versión, rutas y transición

- Cada petición en los dos sentidos lleva `X-Uvo-Contract: 2`. Quien recibe una versión que no conoce responde `400 UNSUPPORTED_CONTRACT` (v1 §1).
- **Base de AlfozAPI:** `{base} = /api/v1/integraciones/ecommerce`, en su propia cadena de seguridad. Cualquier ruta bajo `{base}` que no esté en este contrato responde `404`, como la integración de uvocms. Las rutas de la v1 no se implementan en AlfozAPI.
- **Rutas de la tienda:**
  - avisos firmados con la llave POS→tienda bajo `/api/webhooks/pos/` (§5);
  - lectura y vínculo para la carga inicial bajo `/api/sync/v2/` (§10);
  - la API de plataforma, `/api/platform/**`, solo desde la red privada y con `X-Platform-Key` (POS-6), para lo que no depende de una conexión activa: alta, llaves, estado de la conexión y derecho de uso (§3, §11).
- **Nombres de campo:** todo lo nuevo de la v2 va en **snake_case**, en los dos sentidos. Los avisos camelCase de la v1 desaparecen con ella.
- **Transición:** la tienda acepta los avisos v1 y v2 mientras una conexión esté en v1. Una conexión pasa a v2 cuando AlfozAPI lo informa en el estado de la conexión (§3.3, `contract: 2`). Desde ese momento, la tienda solo manda y acepta v2 en esa conexión. Como AlfozAPI no implementa la v1, en la práctica toda conexión real nace en v2.

## 3. La conexión

### 3.1 Ciclo de vida (lo gobierna AlfozAPI)

```
SIN_CONEXION ─(activar: módulo ECOMMERCE vigente, ADMIN y reautenticación)─▶ PROVISIONANDO
PROVISIONANDO ─(tienda creada y llaves entregadas)─▶ VINCULANDO
VINCULANDO ─(carga inicial terminada, §10)─▶ ACTIVA
ACTIVA ⇄ PAUSADA
ACTIVA | PAUSADA ─▶ REVOCADA
```

| Estado | Avisos POS→tienda | Comandos y ventas tienda→POS |
|---|---|---|
| `VINCULANDO` | Sí | Solo lectura (§10) y comandos de creación de la carga inicial |
| `ACTIVA` | Sí | Todos, según los permisos (§3.2) |
| `PAUSADA` | No | `409 CONNECTION_PAUSED`. La tienda lo trata como **no procesado**: deja la venta o el comando en su outbox y reintenta. La tienda sigue vendiendo con su último stock. |
| `REVOCADA` | No | `401`: las llaves se revocan en el acto. |

### 3.2 Llaves y permisos

- **AlfozAPI genera las dos llaves** de cada conexión (tienda→POS y POS→tienda, v1 §2) con un CSPRNG, de 32 bytes, y las guarda cifradas. **Ningún humano las ve ni las copia.** FrontPOS muestra solo el `key_id` y las fechas.
- Las entrega a la tienda por la API de plataforma (§3.3), que solo responde en la red privada.
- **Rotación:** AlfozAPI emite un `key_id` nuevo para una dirección y los dos lados aceptan el viejo y el nuevo durante **7 días**. Después, el viejo se revoca.
- **Revocación:** inmediata en los dos lados.
- **Permisos.** Van en la llave tienda→POS y AlfozAPI los comprueba ruta por ruta. Sin el permiso, la respuesta es `403 SCOPE_REQUIRED`, con `details.scope`.

| Permiso | Habilita |
|---|---|
| `catalog:read` | `POST {base}/products/snapshot`, `…/products/changes`, `…/categories/changes`, `GET {base}/connection` |
| `catalog:write` | Crear, editar, dar de baja y reactivar productos y categorías (§6) |
| `precio_pos` | Editar el precio cuando el modo de precio de la conexión es `PRECIO_POS`, que cambia también el precio del mostrador (§6.3). Apagado por defecto. |
| `stock:adjust` | `POST {base}/stock/adjustments` (§7) |
| `orders:write` | Registrar ventas y reversas (§8, §9) |
| `orders:read` | Consultar ventas, comandos y el PDF del documento (§8.4, §6.6) |
| `entitlement:read` | `GET {base}/entitlement` (§11) |

### 3.3 Lo que AlfozAPI le manda a la tienda por la API de plataforma

Todo con `X-Platform-Key`, desde la red privada (POS-6) y con `X-Platform-Operator` = el usuario de FrontPOS que hizo la acción (PROD-18).

| Ruta de la tienda | Para qué | Ejemplo |
|---|---|---|
| `POST /api/platform/stores` | Alta de la tienda con su conexión. El bloque `pos` es el de hoy (POS-6, S1), más `scopes`, `contract` y `state`. Con `pos`, un nick existente sin POS y con el correo de su dueño se conecta en vez de rechazarse, con `created: false` (adopción: ver «Activar la tienda web sobre una tienda que ya existe» en `runbooks-sincronizacion.md`). | [`alta-tienda.request.json`](contrato-pos-ecommerce-v2/ejemplos/alta-tienda.request.json) |
| `PUT /api/platform/stores/{id}/pos-connection` | Cambio de estado (`ACTIVA`, `PAUSADA`, `REVOCADA`), de permisos o de versión de contrato. Lleva `seq` creciente: la tienda ignora uno más viejo que el último aplicado. | [`estado-conexion.request.json`](contrato-pos-ecommerce-v2/ejemplos/estado-conexion.request.json) |
| `POST /api/platform/stores/{id}/pos-keys` | Instala la llave nueva de una rotación. La anterior de esa dirección queda viva 7 días. | [`rotar-llave.request.json`](contrato-pos-ecommerce-v2/ejemplos/rotar-llave.request.json) |
| `POST /api/platform/stores/{id}/pos-keys/{key_id}/revoke` | Revoca una llave en el acto. | |
| `PUT /api/platform/stores/{id}/entitlement` | El derecho de uso (§11). | [`derecho-de-uso.request.json`](contrato-pos-ecommerce-v2/ejemplos/derecho-de-uso.request.json) |

- La tienda registra cada una en su auditoría (`POS_CONNECTION_UPDATE`, `POS_KEY_REVOKE` y el nuevo `BILLING_STATE_UPDATE`), nunca con el secreto.
- Las respuestas nunca devuelven un secreto.

### 3.4 Lo que la tienda lee de la conexión

`GET {base}/connection`, firmado con la llave tienda→POS, sin cuerpo. Responde `company_id`, `rut`, `razon_social`, `giro`, `direccion`, `comuna`, `state`, `scopes`, `contract`, `price_mode` y `document_type` ([ejemplo](contrato-pos-ecommerce-v2/ejemplos/conexion.200.response.json)).

- **Comprobación de identidad:** al recibir el alta, la tienda compara el `rut` con su RUT legal (`store_settings.legal_tax_id`). Si no coinciden, no activa la conexión y lo informa en el panel y en la respuesta del alta.
- La tienda lo relee al arrancar y cada vez que recibe un `PUT …/pos-connection`. Es la fuente de verdad de los permisos para el panel: un campo que la persona no puede editar por falta de permiso de la conexión aparece bloqueado, como hoy (POS-2).

## 4. Dueño de cada campo

Reemplaza a la tabla de la v1 §4.

| Campo | Manda | Edición desde la otra parte |
|---|---|---|
| SKU, código de barras, nombre | AlfozAPI | La tienda manda un comando (§6) |
| Precio de venta web | AlfozAPI, según el modo de precio de la conexión | Comando, que escribe en la fuente del modo (§6.3) |
| Exento de IVA | AlfozAPI | Comando, con `catalog:write` |
| Categoría del POS (nombre, activa) | AlfozAPI | Comando (§6.5). El árbol de la tienda es solo de la tienda. |
| Activo / descontinuado | AlfozAPI | Comando de baja o reactivación (§6.4) |
| Publicado en la tienda web | AlfozAPI (interruptor de la ficha en FrontPOS) | Comando |
| Movimientos de stock (kardex) | AlfozAPI, único libro | Ajuste como movimiento (§7); nunca un saldo |
| `stock_web` | AlfozAPI lo calcula | Solo lectura en la tienda |
| Descripción larga, imágenes, slug, SEO, destacados, agrupación en variantes | Tienda | No viaja |
| Pagos, cupones, envío, clientes web | Tienda | Solo dentro de la venta (§8) |

**Variantes:** como en la v1 §4, cada variante es un Producto del POS. Crear en la tienda «Polera azul» con tallas S, M y L manda **tres** comandos de creación (§6.2).

## 5. Avisos del POS a la tienda

Firmados con la llave POS→tienda (v1 §3). Cuerpo común:

| Campo | Significado |
|---|---|
| `event` | Tipo de aviso |
| `event_id` | UUID. Solo para trazabilidad: lo que evita aplicar dos veces es la versión. |
| `company_id` | Igual a `X-Company-ID` |
| `occurred_at` | ISO-8601 con zona |
| `data` | El estado |

| Ruta de la tienda | `event` | `data` | Ejemplo |
|---|---|---|---|
| `POST /api/webhooks/pos/product-state` | `product.state` | Estado completo de un producto (§5.1) | [`aviso.product-state.json`](contrato-pos-ecommerce-v2/ejemplos/aviso.product-state.json) |
| `POST /api/webhooks/pos/category-state` | `category.state` | Estado completo de una categoría (§5.2) | [`aviso.category-state.json`](contrato-pos-ecommerce-v2/ejemplos/aviso.category-state.json) |
| `POST /api/webhooks/pos/sale-document` | `sale.document` | Documento de una venta web (§8.3) | [`aviso.sale-document.json`](contrato-pos-ecommerce-v2/ejemplos/aviso.sale-document.json) |

### 5.1 Estado de un producto

El mismo objeto viaja en el aviso, en la lectura masiva (§5.4) y en la respuesta de cada comando (§6).

| Campo | Tipo | Significado |
|---|---|---|
| `product_id` | entero | Id del Producto en AlfozAPI |
| `version` | entero | Ver §5.3 |
| `sku` | texto | |
| `barcode` | texto o `null` | |
| `name` | texto | |
| `price` | entero CLP | Precio web **ya resuelto** por AlfozAPI según el modo de la conexión, con IVA. La tienda no sabe de qué fuente salió. |
| `tax_exempt` | booleano | |
| `kind` | `STOCK` \| `SERVICE` \| `PACK` | `SERVICE` no lleva stock. `PACK` publica el mínimo de sus componentes. |
| `stock_web` | entero ≥ 0, o `null` en `SERVICE` | Suma de las bodegas web menos el stock de seguridad, redondeada hacia abajo |
| `category_id` | entero o `null` | Categoría del POS |
| `active` | booleano | `false` = descontinuado |
| `published` | booleano | Si la empresa lo publica en la tienda web |
| `client_ref` | texto o `null` | El `client_ref` con que lo creó la tienda (§6.2) |

- **Los pesables nunca viajan** en la v2: su stock es decimal.
- Un producto con `active = false` o `published = false` se **oculta** en la tienda. **Nunca se borra**: las órdenes lo referencian.
- **Un `product.state` de un producto que la tienda no tiene vinculado:** si `published = true`, la tienda lo crea (como hoy `/api/sync/product`); si no, lo ignora con `200 {"success": true, "ignored": true}`.

### 5.2 Estado de una categoría

`category_id`, `version`, `name`, `active`. La tienda la mapea a una categoría propia por la tabla de vínculo `categoria_alfoz ↔ categoria_tienda` (S5). Una categoría nueva del POS crea su par en la tienda, en la raíz de su árbol.

### 5.3 Versión y compactación

- **`version` sale de una secuencia de AlfozAPI** que crece con cada cambio de cualquier producto o categoría. Por lo tanto es creciente por producto, como en la v1, y además sirve de cursor para leer cambios (§5.4).
- La tienda aplica un estado solo si su `version` es mayor que la última aplicada para ese producto y esa empresa. Si no, responde `200 {"success": true, "ignored": true}`.
- **Compactación:** AlfozAPI marca el producto como pendiente de aviso (por trigger, en la misma transacción que el cambio) y su despachador manda **un solo** estado con lo último. Treinta cambios seguidos producen un aviso, no treinta.
- **Entrega:** como en la v1 §5. `2xx` es recibido. `400`, `401` y `403` van a revisión. `5xx`, timeout o error de conexión se reintentan con espera creciente durante 48 h, con firma y nonce nuevos. Como el aviso lleva el estado, reenviar es inocuo y **no hace falta consultar antes**.

### 5.4 Lectura masiva y cambios

Todas con la llave tienda→POS y el permiso `catalog:read`. Sin efectos; se pueden repetir.

| Ruta | Pedido | Respuesta | Ejemplo |
|---|---|---|---|
| `POST {base}/products/snapshot` | `product_ids`, hasta 200 | `data[]` con el estado (§5.1) y `missing[]`, como en la v1 | [pedido](contrato-pos-ecommerce-v2/ejemplos/snapshot.request.json), [respuesta](contrato-pos-ecommerce-v2/ejemplos/snapshot.response.json) |
| `POST {base}/products/changes` | `after_version`, `limit` (hasta 200) | `data[]` ordenado por `version`, `next_after_version` y `has_more` | [pedido](contrato-pos-ecommerce-v2/ejemplos/cambios.request.json), [respuesta](contrato-pos-ecommerce-v2/ejemplos/cambios.response.json) |
| `POST {base}/categories/changes` | Igual | Igual, con estados de categoría | |

- `products/changes` con `after_version: 0` recorre **todo** el catálogo publicable de la empresa. Es lo que usa la carga inicial (§10).
- La conciliación incremental de la tienda (cada 15 min) pide los cambios desde la última versión que vio. La completa (cada noche) usa `snapshot` sobre todos sus productos vinculados.
- **Implementado (16-dic-2026):** la tienda guarda el cursor de `products/changes` y `categories/changes` por conexión y, en su primera lectura, solo aplica a lo ya vinculado. Su pasada de conciliación (cada 15 min) también lee `snapshot` por la base v2 y consulta `GET commands/{id}` para los comandos que no recibieron respuesta. AlfozAPI concilia cada noche leyendo `POST /api/sync/v2/catalog` de la tienda; solo informa, no corrige.

## 6. Comandos de catálogo (tienda → AlfozAPI)

Firmados con la llave tienda→POS, con el permiso `catalog:write` y la cabecera `Idempotency-Key: <command_id>`.

### 6.1 Campos comunes

| Campo | Significado |
|---|---|
| `command_id` | UUID generado por la tienda. Igual a `Idempotency-Key`; si difieren, `422 VALIDATION`. |
| `base_version` | La versión del producto o la categoría que la persona vio al abrir el formulario. Obligatorio en las ediciones. |
| `actor` | `{"store": "<slug>", "email": "<correo del usuario del panel>"}`. AlfozAPI lo registra como actor (`tienda:<slug>/<correo>`) en su auditoría y en el kardex. Es un usuario del panel, nunca un comprador. |

**Idempotencia:** la de la v1 §8, con `command_id` como clave, única por empresa y conservada al menos 90 días.

- Misma clave y mismo cuerpo dan `200` con el mismo resultado y `duplicate: true`.
- Misma clave con otro cuerpo da `409 IDEMPOTENCY_CONFLICT`.
- Una clave en curso da `409 IN_PROGRESS` con `Retry-After`.

**Respuesta de éxito:** `200` (o `201` al crear) con `data.state`, el estado nuevo completo (§5.1 o §5.2). El aviso que AlfozAPI emite después llega con esa misma versión y la tienda lo descarta (§5.3).

**Entrega:**

1. La tienda **intenta directo**, con 3 s de espera, para que la persona vea «Guardado» enseguida.
2. Si no hay respuesta, el comando queda en el outbox de la tienda (canal `pos-catalog`) y el producto muestra «Pendiente de sincronizar».
3. Mientras está pendiente, la tienda pública muestra **el último valor confirmado**.
4. Un comando incierto se consulta antes de reenviar (§6.6), como una venta (v1 §10).

### 6.2 Crear un producto

`POST {base}/products` ([pedido](contrato-pos-ecommerce-v2/ejemplos/comando.crear-producto.request.json), [respuesta](contrato-pos-ecommerce-v2/ejemplos/comando.crear-producto.201.response.json)).

| Campo | Obligatorio | Notas |
|---|---|---|
| `client_ref` | sí | Id estable de la tienda: `uvostore:<store_id>:product:<id>` o `…:variation:<id>`. Único por empresa. |
| `sku`, `name`, `price` | sí | `price` en CLP con IVA. Escribe en la fuente del modo de precio (§6.3). |
| `barcode`, `tax_exempt`, `category_id`, `published` | no | Sin `category_id` va a la categoría por defecto de la conexión. `published` es `true` por defecto. |
| `initial_stock` | no | Entero ≥ 0. Requiere también `stock:adjust`. AlfozAPI lo registra como movimiento `AJUSTE_WEB` en la bodega de despacho web, con kardex. |

- **Valores de partida (punto abierto 6, resuelto el 15-dic-2026):** sin `category_id`, el producto va a la
  categoría por defecto que el administrador elige en FrontPOS (Tienda web → Configuración), o queda sin categoría
  si no hay una. Nace con la unidad «UN» (las unidades de AlfozAPI son de la plataforma) y sin impuesto adicional.
- Un `client_ref` que ya existe da `409 CLIENT_REF_EXISTS` con `details.product_id`, para que la tienda vincule el que ya hay.
- Un `sku` usado por otro producto de la empresa da `409 SKU_TAKEN` con `details.product_id`.

### 6.3 Editar un producto

`PATCH {base}/products/{product_id}`, con `base_version` y **solo los campos que cambian** entre `sku`, `barcode`, `name`, `price`, `tax_exempt`, `category_id` y `published` ([pedido](contrato-pos-ecommerce-v2/ejemplos/comando.editar-producto.request.json)).

- **Si `base_version` no es la versión actual:** `409 VERSION_CONFLICT`, con el estado vigente en `details.current` ([ejemplo](contrato-pos-ecommerce-v2/ejemplos/comando.409-conflicto-version.response.json)). AlfozAPI no fusiona nada. **La fusión es de la tienda**, que tiene los tres lados: el estado en `base_version`, que guardó al recibirlo; el cambio de la persona; y el estado vigente.
  - Si ninguno de los campos que cambió la persona cambió también en el POS, la tienda **reaplica sola** su cambio con la versión nueva y un `command_id` nuevo.
  - Si chocan en un campo, el panel muestra «Tu cambio» frente a «Cambio del POS» y la persona elige. **Nunca se elige en silencio.**
- **El precio se escribe en la fuente del modo de precio de la conexión:** el precio web propio en `PRECIO_WEB`, el ítem de la lista en `LISTA_PRECIOS` y el precio del POS en `PRECIO_POS`. En `PRECIO_POS`, cambiarlo cambia también el precio del mostrador, y por eso exige además el permiso `precio_pos`. Sin él, la respuesta es `403 SCOPE_REQUIRED`.

### 6.4 Baja y reactivación

`POST {base}/products/{product_id}/discontinue` y `…/reactivate`, sin `base_version`: el resultado no depende de lo que haya cambiado entretanto.

- La baja es **lógica** (`descontinuado` en AlfozAPI). Nunca se borra la fila: las ventas y los documentos la referencian.
- Dar de baja un producto ya dado de baja responde `200` con el estado, sin otro efecto.

### 6.5 Categorías

`POST {base}/categories` (`client_ref`, `name`) y `PATCH {base}/categories/{category_id}` (`base_version`, `name` y/o `active`). Las reglas son las de los productos.

### 6.6 Consulta de un comando

`GET {base}/commands/{command_id}`, con el permiso `orders:read`, para un comando incierto.

| Situación | Respuesta |
|---|---|
| Aplicado | `200`: `status: "APPLIED"`, la respuesta original y `body_sha256` |
| Rechazado | `200`: `status: "REJECTED"` y el error original |
| El POS **garantiza** que no lo procesó | `404` con `error.code = "NOT_PROCESSED"` (la misma promesa de la v1 §9) |
| En curso | `409 IN_PROGRESS` |

### 6.6.1 Implementado en AlfozAPI (F4, 15-dic-2026)

Todo el §6 y el §7: crear (§6.2), editar (§6.3), baja y reactivación (§6.4), categorías (§6.5), la consulta (§6.6) y
los ajustes de stock (§7).

- **Rutas.** `PATCH {base}/products/{id}`, `POST …/{id}/discontinue` y `…/reactivate`, con `catalog:write` y solo
  con la conexión `ACTIVA` (en pausa, `409 CONNECTION_PAUSED`). `GET {base}/commands/{command_id}` con
  `orders:read`, en cualquier estado.
- **Idempotencia.** `ecommerce_comandos` (V240), único por empresa y `command_id`. `command_id` tiene que ser un UUID
  igual a `Idempotency-Key`; si no, `422 VALIDATION` y no se guarda nada. **El rechazo también se guarda** con su
  error: reenviar el mismo comando devuelve el mismo error, y la consulta dice `REJECTED`. Un `VERSION_CONFLICT` se
  resuelve siempre con un `command_id` nuevo.
- **Edición.** Solo los campos de §6.3; otro campo es `422` con `details.field`. `barcode` y `category_id` admiten
  `null` (quitar). La categoría tiene que ser de la empresa. Publicar un producto dado de baja es `422`. Un
  `barcode` de otro producto es `409 BARCODE_TAKEN` (§12). El comando sube la versión una sola vez, aunque el precio
  se escriba en la lista o en la sucursal.
- **Precio.** `PRECIO_WEB` escribe `precio_web`; `LISTA_PRECIOS`, un ítem de precio fijo del producto en la lista
  web; `PRECIO_POS`, con `precio_pos`, el precio propio de la sucursal de despacho si lo tiene, si no el del
  catálogo.
- **Baja.** Lógica (`descontinuado`), no toca `published`. Repetirla responde el estado sin otra versión.
- **Un producto pesable o de otra empresa** es `404 NOT_FOUND`.
- **Creación.** `POST {base}/products` responde `201` (el mismo comando otra vez, `200` con `duplicate`). Admite solo
  los campos de §6.2; `client_ref` con la forma `<tienda>:<id>:product|variation:<id>`. El vínculo queda en
  `ecommerce_productos_tienda` (V241) y sale como `client_ref` en el estado. El precio del mostrador nace igual al
  pedido (la columna es obligatoria); además va al precio web en `PRECIO_WEB` y a un ítem de la lista en
  `LISTA_PRECIOS`. Crear no exige `precio_pos`: no cambia el precio de nada que ya se venda. El stock inicial (con
  `stock:adjust`) entra a la bodega de despacho como movimiento `AJUSTE_POSITIVO` con la referencia
  `WEB alta <client_ref>`, **no** como `AJUSTE_WEB`: los tipos de movimiento son filas por empresa, y uno nuevo
  habría que sembrarlo en todas.
- **Categorías.** `POST {base}/categories` (`201`) con `client_ref` de forma `<tienda>:<id>:category:<id>` y `name`;
  el vínculo queda en `ecommerce_categorias_tienda` (V242). Una categoría activa con el mismo nombre (sin distinguir
  mayúsculas) es `409 CATEGORY_EXISTS` con su `category_id`: la tienda decide si la vincula. `PATCH
  {base}/categories/{id}` con `base_version`, `name` y/o `active`, con las reglas de la edición de productos.
- **Lado tienda (S2, S3, 15-dic-2026).** uvo-store-e ya envía `PATCH {base}/products/{id}` desde la ficha del producto
  (nombre, SKU y precio), con un comando por edición en `pos_catalog_commands` y su fila del outbox (canal `CATALOG`). Un
  `409 VERSION_CONFLICT` se funde por campo con `details.current`; un rechazo queda visible en el producto. Desde S4 y
  S6 también envía `POST products`, `POST categories` y `POST stock/adjustments`; `CLIENT_REF_EXISTS` y
  `CATEGORY_EXISTS` los toma como vínculo con lo que ya existe. Desde el 16-dic también envía `PATCH categories/{id}` (nombre y `active`; la baja es `active: false`). Desde el 16-dic
  envía además `POST products/{id}/discontinue|reactivate` y edita y ajusta cada variante vinculada sobre su Producto
  del POS.
- **Ajustes de stock (§7).** `POST {base}/stock/adjustments` con `stock:adjust`, solo con la conexión activa. Un
  movimiento en la bodega de despacho: `AJUSTE_POSITIVO` si suma; si resta, `MERMA` con ese motivo y
  `AJUSTE_NEGATIVO` con los demás (no `AJUSTE_WEB`, por lo mismo que el stock inicial). La referencia del kardex es
  `WEB <motivo> <actor> - <nota>`, recortada a 100. `base_version` es obligatorio con `RECUENTO` y, si viene con otro
  motivo, también se compara. Un servicio o un pack (su stock sale de los componentes) es `422`. La respuesta trae
  `movement_id` y el estado.
- **La respuesta** es `{command_id, state, duplicate}`; la consulta, `{command_id, status, response | error,
  body_sha256}`.

### 6.7 El PDF del documento

`GET {base}/orders/external/{clave}/document`, con el permiso `orders:read`. Responde `application/pdf`. La tienda lo pide cuando recibe `sale.document` (§8.3) y lo guarda ella: **ningún documento tributario queda en una URL pública.**

- Es la misma representación impresa que FrontPOS descarga en Documentos Tributarios: la 999 como «DOCUMENTO INTERNO», sin timbre; la 39 y la 41 con el suyo.
- Vale con la conexión en cualquier estado, como la consulta de la venta.
- `Content-Disposition: attachment; filename="documento-<tipo>-<folio>.pdf"` y `Cache-Control: no-store`.

| Situación | Respuesta |
|---|---|
| Documento `EMITIDO` o `ANULADO` | `200`, el PDF |
| Sin venta con esa clave para la empresa de la llave | `404 NOT_PROCESSED` |
| Documento `PENDIENTE` o en `ERROR` | `409 DOCUMENT_NOT_ISSUED`, con `details.estado`. La tienda espera el `sale.document` siguiente. |
| La llave no tiene `orders:read` | `403 SCOPE_REQUIRED` |

## 7. Ajustes de stock desde la tienda

`POST {base}/stock/adjustments`, con el permiso `stock:adjust` y `Idempotency-Key: <command_id>` ([pedido](contrato-pos-ecommerce-v2/ejemplos/comando.ajuste-stock.request.json), [respuesta](contrato-pos-ecommerce-v2/ejemplos/comando.ajuste-stock.200.response.json)).

| Campo | Notas |
|---|---|
| `command_id`, `actor` | §6.1 |
| `product_id` | |
| `delta` | Entero distinto de 0. Positivo suma y negativo resta. |
| `reason` | `MERMA`, `RECUENTO`, `DEVOLUCION` u `OTRO` |
| `note` | Texto libre, hasta 200 caracteres. Obligatorio con `OTRO`. |
| `base_version` | Obligatorio con `RECUENTO`; opcional en los demás |

- AlfozAPI lo registra como movimiento `AJUSTE_WEB` en la **bodega de despacho web**, con kardex y el actor.
- **Por qué `RECUENTO` exige `base_version`:** un recuento dice «había 8 cuando conté». Si entretanto hubo una venta, la diferencia calculada ya no es correcta. Con otra versión, la respuesta es `409 VERSION_CONFLICT` y la persona vuelve a contar. Una merma, en cambio, vale igual aunque haya habido ventas.
- Si el ajuste dejara negativa la bodega de despacho: `422 OUT_OF_STOCK`.
- La respuesta trae el estado completo del producto (§5.1) y `movement_id`.
- **En el panel de la tienda**, con la conexión activa, el campo «Stock» es de solo lectura y aparece «Ajustar stock» (S6).

## 8. Ventas

### 8.1 Registrar una venta

`POST {base}/orders/external`. Es el mismo cuerpo, las mismas invariantes y la misma idempotencia de la v1 §7 y §8, más un bloque opcional:

| Campo | Notas |
|---|---|
| `buyer.name` | Opcional. Nombre del comprador, para el receptor del documento. |
| `buyer.rut` | Opcional. RUT con dígito verificador (`12345678-5`). Si no es válido, `422 VALIDATION`. |

- Sin `buyer`, el receptor es **consumidor final**.
- Estos datos solo se usan para el documento. Nunca van en logs ni en mensajes de error (v1 §11).

Ejemplo: [venta con comprador](contrato-pos-ecommerce-v2/ejemplos/venta-con-comprador.request.json).

### 8.2 Efecto en AlfozAPI

En **una sola transacción:** la venta, el movimiento de stock en la bodega de despacho web (y en las demás bodegas web, en el orden configurado, si no alcanza) y la clave de idempotencia. Además:

- con `document_type = BOLETA_999` (por defecto), **el comprobante 999 nace en esa misma transacción**, con un folio de una secuencia por empresa;
- con `document_type = DTE`, **el documento no se emite aquí**. La venta nace con `estado_documento = PENDIENTE`, y AlfozAPI lo emite después (§8.3).

### 8.3 El documento

El tipo lo elige la empresa en FrontPOS (`document_type` en `GET {base}/connection`) y vale para las ventas registradas **desde ese momento**.

| `document_type` | `data.document` en la respuesta de la venta | Después |
|---|---|---|
| `BOLETA_999` | `{"tipo": 999, "folio": …, "estado": "EMITIDO", "estado_sii": "NO_APLICA"}` | Llega `sale.document` con el mismo documento |
| `DTE` | `{"tipo": null, "tipo_previsto": 39, "estado": "PENDIENTE"}`. `tipo_previsto` es 41 si todas las líneas son exentas y 39 si hay al menos una afecta. | Llega `sale.document` cuando AlfozAPI lo emite (`EMITIDO`, con tipo y folio) o falla (`ERROR`, con el motivo) |

Ejemplos: [venta 201 con DTE pendiente](contrato-pos-ecommerce-v2/ejemplos/venta.201-dte-pendiente.response.json) y [aviso `sale.document`](contrato-pos-ecommerce-v2/ejemplos/aviso.sale-document.json).

- **Una venta, un documento:** AlfozAPI lo garantiza con `UNIQUE (venta_id)`. Un reintento de la venta nunca emite otra boleta ante el SII, porque el registro no emite.
- **Un fallo del documento nunca anula la venta.** La venta queda registrada y el stock descontado. El documento queda en `ERROR` en la bandeja de FrontPOS, que alerta.
- **Orden de los avisos:** `sale.document` lleva `document_version`, creciente por venta. La tienda descarta uno más viejo que el último aplicado.
- **Estados:** `PENDIENTE`, `EMITIDO`, `ERROR` y `ANULADO` (reversa de un 999, §9).
- **Un `ERROR` puede volver a `PENDIENTE`** cuando la empresa corrige la causa (certificado, cupo) y lo reintenta desde FrontPOS. Llega como otro `sale.document`, con la versión siguiente y sin `error`. La tienda no trata `ERROR` como final.
- **Receptor y montos del DTE:** con `buyer.rut`, el documento sale a nombre del comprador; sin él, a consumidor final. Cada línea va en bruto y suma exactamente lo que se pagó por ella (con `tax_included = false`, el precio unitario se redondea hacia arriba y la diferencia va como descuento de la línea). El despacho es una línea más: afecta en la 39 y exenta en la 41. Si el documento no suma `total`, no se emite y queda `ERROR`.
- La tienda guarda tipo, folio y estado en la orden, los muestra en el seguimiento y, si la tienda lo configura, manda el PDF al comprador por su outbox de correo.

### 8.4 Consulta

`GET {base}/orders/external/{clave}`, como en la v1 §9. Devuelve el `document` con su estado actual.

## 9. Reversa de una venta

`POST {base}/orders/external/{clave}/reversal`, con el permiso `orders:write` y `Idempotency-Key: {clave}:R{n}`, donde `n` es el número correlativo de la reversa en esa orden de la tienda (cada reembolso que devuelve productos o envío, el reembolso total y la cancelación de una orden cobrada) ([pedido](contrato-pos-ecommerce-v2/ejemplos/reversa.request.json), [respuesta](contrato-pos-ecommerce-v2/ejemplos/reversa.201.response.json)).

| Campo | Notas |
|---|---|
| `reversal_key` | Igual a `Idempotency-Key` |
| `reason` | `REEMBOLSO` o `CANCELACION` |
| `restock` | `true` si la mercadería vuelve a bodega. Un reembolso sin devolución física va con `false` y no mueve stock. |
| `lines[]` | `product_id`, `quantity` (≥ 1) y `amount`: lo que se le devuelve al comprador por esa línea, **IVA incluido**, en CLP, cualquiera sea el `tax_included` de la venta. Un reembolso de precio sin unidades no viaja en la v2. Puede ir vacío si solo se devuelve envío. |
| `shipping_amount` | Envío devuelto, CLP ≥ 0 |
| `total` | Suma de `lines[].amount` más `shipping_amount`, mayor que 0. Lo acumulado de las reversas de la venta no puede pasar de lo vendido: ni por producto (unidades y monto), ni en el envío, ni en el total. Si pasa, `422 VALIDATION`. |
| `actor` | §6.1 |

La ruta vale con la conexión en cualquier estado: el reembolso ya ocurrió en la tienda. Una venta que AlfozAPI no registró es `404 NOT_PROCESSED`.

**Efecto, en una transacción:**

- con `restock`, devuelve el stock a la bodega de despacho web, con kardex;
- **999:** si la reversa es total, anula el comprobante (`ANULADO`); si es parcial, registra una devolución interna;
- **39 o 41 ya emitida:** genera la **nota de crédito 61**, automática o a la bandeja de FrontPOS según el modo de emisión;
- **DTE todavía pendiente:** lo cancela si la reversa es total y no emite nada. Si es parcial, el documento se emite por lo que queda.
- si la reversa completa la venta, la venta queda anulada en AlfozAPI, como al anularla en caja.

**Respuesta:** `document` es el de la reversa: `{"estado": "NO_APLICA"}` si no pide documento (999, o DTE todavía sin emitir), o la nota 61 con `estado` (`PENDIENTE`, `EMITIDO`, `ERROR`), `folio` cuando existe y `referencia` a la 39 o 41. `sale_document` es el documento de la venta después de la reversa (§8.3) y `remaining_total` lo que queda sin revertir.

**La nota de crédito se emite después**, en la cola de emisión, para que un problema del documento no tumbe la devolución. La tienda la ve en el aviso `sale.document` de la venta, con la versión siguiente, en `credit_notes[]`: `reversal_key`, `tipo` 61, `folio` cuando existe, `estado`, `total`, `estado_sii` y `emitido_at` si está emitida, y `error` si falló. Una nota en `ERROR` puede volver a `PENDIENTE`. La tienda guarda la lista entera con cada aviso aplicado (reemplaza la anterior) y rechaza con 400 `VALIDATION` el aviso si una nota no es de esa venta (`{idempotency_key}:R{n}`), se repite, no es tipo 61 o está `EMITIDO` sin folio.

**El PDF de una nota de crédito** se pide como el de la venta (§6.7): `GET /api/v1/integraciones/ecommerce/orders/external/{clave}/reversal/{reversal_key}/document`, firmado con contrato 2 y el permiso `orders:read`, válido con la conexión en cualquier estado. AlfozAPI busca la reversa junto con su venta, en la empresa de la llave, y responde el PDF de la nota 61 (`documento-61-<folio>.pdf`, `Cache-Control: no-store`); 404 `NOT_PROCESSED` si la reversa no es de esa venta, y 409 `DOCUMENT_NOT_ISSUED` con el `estado` si la nota está `PENDIENTE`, en `ERROR` o no existe (`NO_APLICA`: la venta tenía 999, o un DTE que se canceló sin emitirse). La tienda la pide al recibir un aviso con la nota `EMITIDO` y folio, una vez por folio.

**Un DTE cancelado antes de emitirse** llega como `sale.document` con `estado: ANULADO`, sin `tipo` ni `folio` y con `tipo_previsto`. No tiene PDF.

**Consulta:** `GET {base}/orders/external/{clave}/reversal/{reversal_key}`, con `orders:read`, devuelve lo mismo que el registro, con `duplicate: true`. Sin esa reversa, `404 NOT_PROCESSED`.

Idempotencia y clasificación son las de la venta (v1 §8 a §10), con su clave.

## 10. Carga inicial y vínculo

La hace el asistente de FrontPOS mientras la conexión está en `VINCULANDO`. La tienda expone dos rutas firmadas con la llave POS→tienda:

| Ruta de la tienda | Qué hace | Ejemplo |
|---|---|---|
| `POST /api/sync/v2/catalog` | Lee una página del catálogo de la tienda: id, tipo, `sku`, código de barras, nombre, precio, stock y el `product_id` vinculado, si hay. Pedido: `cursor` y `limit` (hasta 200). Sin efectos. | [pedido](contrato-pos-ecommerce-v2/ejemplos/carga.catalogo.request.json), [respuesta](contrato-pos-ecommerce-v2/ejemplos/carga.catalogo.response.json) |
| `POST /api/sync/v2/links` | Vincula en bloque pares `client_ref ↔ product_id`, con `dry_run`. Con `dry_run: true` solo dice qué haría y qué choca. | [pedido](contrato-pos-ecommerce-v2/ejemplos/carga.vinculos.request.json) |

**Recorrido:**

1. FrontPOS cruza los dos catálogos por SKU y código de barras: el de AlfozAPI con el que lee de `…/catalog`.
2. Muestra las coincidencias, los conflictos (mismo SKU con distinto precio) y los huérfanos de cada lado. La persona elige qué lado manda en cada caso.
3. Simula con `dry_run: true` y después aplica:
   - pares que ya existen en los dos lados: `links`;
   - lo que manda AlfozAPI: su estado llega por `product.state` y la tienda lo aplica;
   - lo que solo existe en la tienda y debe ir al POS: la tienda manda comandos de creación (§6.2).
4. Al terminar, AlfozAPI pasa la conexión a `ACTIVA` (§3.3).

Se procesa en lotes de 200 y se puede retomar donde quedó.

**Detalles fijados al implementarlo (15-dic-2026):**

- `…/catalog` pagina por **producto**: un producto con variantes trae todas sus variantes en la misma página. `next_cursor` es opaco para AlfozAPI (hoy, el id del último producto de la página) y `null` en la última. `barcode` va siempre `null`: la tienda no guarda códigos de barras, así que el cruce es por SKU.
- Respuesta de `…/links`: `{"success": true, "dry_run": …, "results": [{client_ref, product_id, status, message}]}`, en el orden del pedido. `status` es `LINKED`, `WOULD_LINK` (con `dry_run`), `ALREADY_LINKED` o `CONFLICT` (con el motivo en `message`). Un par que choca no detiene a los demás.
- Un vínculo nuevo no copia valores: AlfozAPI marca el producto como publicado y su `product.state` siguiente le lleva a la tienda precio, nombre y stock del POS.
- Un `product.state` que la tienda no puede aplicar (un producto con variantes, un SKU ya usado) responde `400 VALIDATION` y queda en revisión.

## 11. Derecho de uso (suscripción)

La tienda depende de la suscripción de la empresa en AlfozAPI. **La señal es un token firmado por AlfozAPI**, para que nadie pueda reactivar una tienda tocando su propia base.

**Token:** JWS compacto con `alg: EdDSA` (Ed25519) y `kid` en la cabecera. Carga:

| Campo | Significado |
|---|---|
| `company_id`, `store_id` | A quién aplica |
| `state` | `ACTIVA`, `AVISO`, `RESTRINGIDA`, `SUSPENDIDA` o `BAJA` (plan §5.1) |
| `since` | Desde cuándo rige el estado |
| `restrict_at`, `suspend_at` | Cuándo pasará a restringida y a suspendida si no se paga; `null` si no aplica |
| `retention_until` | En `BAJA`, hasta cuándo se conservan los datos |
| `grace_until` | Prórroga manual de un ROOT, si la hay |
| `iat`, `exp` | Emisión y vencimiento: `exp = iat + 24 h` |
| `seq` | Creciente por empresa |

Ejemplo de carga: [`derecho-de-uso.payload.json`](contrato-pos-ecommerce-v2/ejemplos/derecho-de-uso.payload.json).

**Entrega:**

- **Empuje:** al cambiar el estado, AlfozAPI lo manda por su outbox a `PUT /api/platform/stores/{id}/entitlement` (§3.3).
- **Consulta:** la tienda pide `GET {base}/entitlement` al arrancar y cada 15 min. Responde `{"token": "…"}`.

**Verificación en la tienda:**

1. La firma, con la llave pública del `kid`. La tienda tiene las llaves públicas en configuración, así se puede rotar la de AlfozAPI sin cortar.
2. `company_id` y `store_id` son los de la tienda.
3. `seq` mayor que el último aceptado; uno más viejo se ignora.
4. Un token vencido no se acepta como nuevo.

**Si AlfozAPI no responde:** la tienda conserva el último derecho válido **72 h más allá de su `exp`** y alerta a operaciones. Pasado ese plazo pasa a `RESTRINGIDA`, **nunca** a `SUSPENDIDA`: no se saca de línea una tienda por una falla de la plataforma.

**En la tienda:** el estado efectivo es el más restrictivo entre `billing_state` (este token) y `status` (la suspensión manual del operador, PROD-23). Así un pago no levanta una suspensión puesta a mano, ni al revés.

**Implementado (F3, 2026-12-15).** Lo que fijó la implementación y el texto de arriba dejaba abierto:

- **Respuestas del empuje.** `PUT /api/platform/stores/{id}/entitlement` `{"token"}` responde 200
  `{applied, state, seq, reason}`. Un `seq` igual al aplicado solo renueva `exp` (`applied: false`,
  `reason: already_applied`); uno menor se ignora (`applied: false`, `reason: stale`). Un token inválido (firma, `kid`
  desconocido, `alg` distinto de `EdDSA`, otra tienda, una empresa que no es una conexión activa de la tienda,
  vencido) es un 400, y una tienda que no existe un 404. AlfozAPI marca el `seq` como entregado solo con un 200.
- **Consulta.** `GET /api/v1/integraciones/ecommerce/entitlement`, firmada con la llave tienda→POS y
  `X-Uvo-Contract: 2`. **No exige scope** y responde con la conexión en cualquier estado: una tienda pausada o sin
  permisos igual tiene que poder saber si está suspendida. Antes de responder, AlfozAPI recalcula el estado. Sin las
  llaves de firma configuradas responde 503 `NOT_CONFIGURED`; si la conexión aún no tiene estado calculado, 409
  `NOT_READY`. La tienda la llama al arrancar y cada 15 min, solo para conexiones v2 no revocadas.
- **Cómo calcula AlfozAPI el estado** (recalculado cada minuto; el `seq` sube solo cuando cambia algo):
  - suscripción `CANCELADA` → `BAJA`, con `retention_until` = cancelación + `ECOMMERCE_RETENCION_MESES` (3), o la
    excepción de la empresa (1 a 60 meses, solo ROOT). Vencida la retención, AlfozAPI la marca «lista para purga»; la
    purga la hace una persona (procedimiento de cierre de la tienda, PROD-23);
  - sin suscripción, o sin el módulo `ECOMMERCE` (en el plan o como extra activo) → `SUSPENDIDA`. Sin el módulo
    tampoco se activa una tienda nueva;
  - con una cobranza `EMITIDA` impaga y vencida, la más antigua manda: `AVISO` desde el vencimiento,
    `RESTRINGIDA` desde vencimiento + `SAAS_COBRANZA_DIAS_GRACIA_MORA` (5) + 1 día, `SUSPENDIDA` desde ahí +
    `ECOMMERCE_DIAS_RESTRINGIDA` (7);
  - una prórroga de un ROOT (`grace_until`, hasta 90 días, con motivo obligatorio) corre la restricción al día
    siguiente de la prórroga y la suspensión N días después;
  - prórroga y retención quedan en el historial de cambios de la tienda (`GRACIA`, `RETENCION`).
- **Qué bloquea la tienda** (`TenantResolutionFilter`):

  | Estado efectivo | Vitrina | Panel |
  |---|---|---|
  | `ACTIVA`, `AVISO` | normal | normal; en `AVISO`, una franja con las fechas |
  | `RESTRINGIDA` | normal, sigue vendiendo | solo lectura, salvo los pedidos (despachar, cancelar, reembolsar): 403 `BILLING_RESTRICTED` |
  | `SUSPENDIDA`, `BAJA` | 503 `STORE_UNAVAILABLE` con `Retry-After: 3600` | solo leer pedidos, reembolsar y ver la suscripción: 403 `BILLING_SUSPENDED` |

  Siempre pasan el login y la recuperación del panel, `GET /api/admin/billing` y los retornos y webhooks de pago de
  compras ya hechas. El plan pedía el panel entero en solo lectura en `RESTRINGIDA`; se dejaron los pedidos abiertos
  porque la tienda sigue vendiendo y lo vendido hay que despacharlo.
- **Llaves.** AlfozAPI: `ECOMMERCE_DERECHO_LLAVE_PRIVADA` (PKCS#8, base64), `ECOMMERCE_DERECHO_LLAVE_PUBLICA` (SPKI,
  base64) y `ECOMMERCE_DERECHO_KID`; las tres vacías apagan la firma, una a medias o un par que no calza no arranca.
  La tienda: `POS_ENTITLEMENT_PUBLIC_KEYS` = `kid=base64,kid2=base64`; vacía, la tienda rechaza todo token y opera
  sin el control de cobro (con una advertencia al arrancar en producción).
- **Avisos de la baja** (plan §5.3; `EcommerceDerechoAvisos`, V238): al entrar en `BAJA` y 30 y 7 días antes de
  `retention_until`, con la fecha exacta, por el correo de la plataforma a los ADMIN activos de la empresa. Se revisan
  cada 15 min; cada aviso sale una vez por fecha (una retención cambiada por un ROOT genera avisos nuevos con la fecha
  nueva y descarta los viejos), se reintenta hasta 5 veces sin repetirle el correo a quien ya lo recibió, y se descarta
  si la tienda sale de `BAJA` antes de mandarlo. Los avisos de 30 y 7 días no salen el mismo día de la baja: el de
  entrada ya trae la fecha. Solo los manda AlfozAPI; la tienda no manda nada.
- **Purga** (V239): al vencer la retención, AlfozAPI manda un aviso al operador (`PURGA_OPERADOR`) a la casilla
  `ecommerce.derecho.correo-operaciones` de la configuración global (varias separadas por coma) o, vacía, a los ROOT
  activos, con la empresa, la tienda, su `store_id` y los pasos. La purga la ejecuta una persona con el procedimiento
  de cierre de la tienda (PROD-23); después un ROOT la registra en FrontPOS («Purga realizada», con contraseña y el nick
  de la tienda), que guarda quién y cuándo, la saca de «lista para purga» y queda en el historial (`PURGA`). Registrar
  no borra nada y solo vale con la retención vencida.
- **No implementado:** que la tienda escale sola con el reloj entre un token y el siguiente: un `restrict_at` ya pasado rige cuando llega el siguiente
  token, que AlfozAPI emite al recalcular (cada minuto) y empuja con su sincronizador; si el empuje falla, lo trae la
  consulta de los 15 minutos.

## 12. Errores nuevos

Se suman a la tabla de la v1 §11, con el mismo formato.

| Código | HTTP | Dónde |
|---|---|---|
| `VERSION_CONFLICT` | 409 | Edición, recuento |
| `CLIENT_REF_EXISTS` | 409 | Creación |
| `SKU_TAKEN` | 409 | Creación, edición |
| `BARCODE_TAKEN` | 409 | Creación, edición: el código de barras ya lo usa otro producto, con `details.product_id` |
| `CATEGORY_EXISTS` | 409 | Creación de categoría: ya hay una activa con ese nombre, con `details.category_id` |
| `CONNECTION_PAUSED` | 409 | Todo lo de la tienda hacia AlfozAPI, salvo `connection` |
| `SCOPE_REQUIRED` | 403 | Todas, según §3.2 |
| `NOT_FOUND` | 404 | Producto o categoría que no existe o es de otra empresa. Sin `NOT_PROCESSED`, no promete nada. |

**Clasificación en la tienda:**

- `409 CONNECTION_PAUSED` cuenta como **no procesado**: se reintenta.
- `409 VERSION_CONFLICT` va a la fusión (§6.3).
- `409 CLIENT_REF_EXISTS`, `409 SKU_TAKEN`, `409 BARCODE_TAKEN` y `409 CATEGORY_EXISTS` van al panel para que una persona vincule o corrija.
- `403 SCOPE_REQUIRED` es un rechazo: el panel no debió ofrecer la acción, así que se revisa el estado de la conexión (§3.4).

## 13. Pruebas compartidas

- **Vector de firma:** [`firma-vector.json`](contrato-pos-ecommerce-v2/ejemplos/firma-vector.json) repite el `control_alfozapi` de la v1 y agrega casos de la v2: un comando, un ajuste, una consulta de comando y un aviso `product.state`. Los dos repositorios lo fijan en sus pruebas.
- **Ejemplos:** las pruebas de contrato de los dos repositorios leen los mismos archivos de `ejemplos/`. Así un lado no puede cambiar el formato sin que el otro falle.
- **Con AlfozAPI real:** las pruebas cruzadas corren contra una base descartable (`alfoz_test`, F0) y documentos 999. Las de DTE, contra el ambiente de certificación del SII con una empresa de prueba. Nunca con certificados ni CAF de producción.

## 14. Puntos abiertos

1. **Plazo legal de emisión en modo manual:** cuántos días puede quedar una venta web sin boleta antes de alertar. Lo confirma quien lleve lo tributario (plan §11). Mientras tanto la bandeja de FrontPOS alerta a las 24 horas (`app.integraciones.ecommerce.bandeja.alerta-horas`, provisional).
2. **Reversa parcial de un 999:** si una devolución parcial basta como «devolución interna» o se anula el 999 y se emite uno nuevo por lo que queda.
3. **Secuencia de `version`:** una sola secuencia global de AlfozAPI o una por empresa. Las dos cumplen el contrato; una por empresa evita saltos grandes, pero cuesta más.
4. **Límites de tasa** de `changes`, `snapshot`, los comandos y los avisos, y cuántos envíos simultáneos acepta cada lado (v1 punto abierto 3). **En parte resuelto (16-dic-2026):** AlfozAPI admite `ECOMMERCE_LIMITE_POR_MINUTO` solicitudes válidas por minuto y llave de tienda (300 por defecto, entre 60 y 3000), un tope único para todas las rutas; pasado, `429 TOO_MANY_REQUESTS` con `Retry-After: 60`. UvoCMS sigue en 60. Falta decidir si las rutas necesitan topes distintos.
5. ~~**Correo del documento al comprador:** si lo manda la tienda (con el PDF de §6.7) o AlfozAPI, que ya tiene el correo de DTE por empresa.~~ **Resuelto (14-dic-2026): lo manda la tienda**, con el PDF adjunto, por el servicio de correo que elige cada tienda (su SMTP o un plan del servicio de la plataforma) y solo si lo tiene encendido. AlfozAPI no envía correo al comprador de una venta web.
6. ~~**Categoría por defecto, unidad e impuesto adicional** de los productos creados desde la tienda: dónde se configuran en FrontPOS.~~ **Resuelto (15-dic-2026):** categoría por defecto opcional en Tienda web → Configuración (sin ella, sin categoría), unidad «UN» y sin impuesto adicional (§6.2).

## 15. Aprobación e historial

Rige cuando los dos equipos firman esta tabla. Hasta entonces, ninguno de los dos lo implementa.

| Equipo | Responsable | Fecha | Firma |
|---|---|---|---|
| uvo-store | | | |
| UvoPOS (AlfozAPI y FrontPOS) | | | |

| Versión | Fecha | Cambio |
|---|---|---|
| 2.0.0-borrador | 11-dic-2026 | Primera propuesta de la v2, a partir del plan de sincronización y sus decisiones del 10-dic-2026. |
