# Plan: sincronización bidireccional AlfozAPI ↔ uvo-store-e

| | |
|---|---|
| Estado | **Propuesta con decisiones tomadas (10-dic-2026, §11; ajustada el mismo día: Boleta 999 por defecto y retención de 3 meses). No se ha escrito código.** Espera autorización para empezar por la fase 0. |
| Fecha | 10-dic-2026 |
| Alcance | AlfozAPI (backend del CRM/POS), FrontPOS (su front Next.js) y uvo-store-e (backend y frontend). |
| Base | [`contrato-pos-ecommerce.md`](contrato-pos-ecommerce.md) v1 (IMP-08), que este plan extiende a una **v2 bidireccional**. |
| Presentación | [`plan-sincronizacion-alfozapi.html`](plan-sincronizacion-alfozapi.html): versión visual para el equipo. |

---

## 0. Resumen

Lo que se pide son tres cosas:

1. Que **stock, productos y categorías** sean los mismos en los dos sistemas, venga el cambio de donde venga: una venta, un alta, una edición o una baja.
2. Que **AlfozAPI controle la integración**: quién se conecta, con qué llaves, qué puede hacer cada lado, y la posibilidad de cortarla.
3. Que **la tienda dependa de la suscripción**: sin la mensualidad al día, la tienda se restringe hasta que el cliente pague.

La mitad del camino ya está hecha. uvo-store-e implementa el contrato v1: firma HMAC por empresa y por dirección, antirreplay, outbox, venta idempotente, conciliación y variantes. AlfozAPI no implementa nada de eso todavía (contrato §13).

El contrato v1 es **unidireccional**: el POS manda y la tienda no crea ni edita productos. Este plan lo hace bidireccional **sin crear dos dueños del mismo dato**, que es donde fallan casi todas las sincronizaciones.

**Las cinco decisiones de diseño que sostienen todo lo demás:**

| # | Decisión | Por qué |
|---|---|---|
| D1 | **AlfozAPI es el registro maestro** de catálogo y stock. La tienda **edita**, pero su edición viaja como un **comando** a AlfozAPI con la versión sobre la que se hizo. AlfozAPI lo aplica o lo rechaza por conflicto. | Con «el último que escribe gana» se pierden cambios sin que nadie lo note. Un solo escritor con precondición de versión (como `If-Match` en HTTP) nunca pierde un cambio en silencio. Es el modelo de Shopify con su POS: un solo catálogo, varios canales que lo editan. |
| D2 | **El stock es un libro mayor, no un número.** La tienda nunca fija un stock absoluto: manda **movimientos** (venta, reversa, ajuste con motivo). AlfozAPI publica el **saldo** (`stock_web`) con su versión. | Dos sistemas que escriben un número absoluto se pisan. Los movimientos se suman sin conflicto y dejan kardex. Es el modelo de Square (*inventory adjustments*) y de Shopify (*inventory levels* con motivo). |
| D3 | **Outbox transaccional en los dos lados.** Todo cambio que deba viajar se graba en la misma transacción que el hecho, y un despachador lo entrega firmado, con reintentos y consulta antes de reenviar. | Es la única forma de que un reinicio o un corte de red no pierda ni duplique nada. uvo-store-e ya lo hace (PROD-13b); AlfozAPI tiene el patrón en `ReferidoEvento`. |
| D4 | **Eventos que llevan el estado, compactados por producto.** El POS no manda «se vendieron 2», manda «el producto 777 quedó así, versión 41». Si hay 30 cambios seguidos, sale uno solo con el último estado. | Un evento atrasado o repetido no hace daño, porque la versión lo descarta (ya implementado en la tienda, POS-3). Así 500 ventas en una hora no generan 500 llamadas. |
| D5 | **La suscripción da un «derecho de uso» firmado por AlfozAPI**: un token con fecha de vencimiento que la tienda verifica con la llave pública de AlfozAPI. AlfozAPI lo empuja al cambiar y la tienda lo pide cada cierto tiempo. | Nadie puede reactivar una tienda tocando su propia base. Si AlfozAPI se cae, la tienda sigue con el último derecho válido: **una caída nuestra no apaga la tienda de un cliente que pagó.** |

---

## 1. Lo que hay hoy

### 1.1 uvo-store-e

| Pieza | Estado |
|---|---|
| Firma `UVO-HMAC-SHA256`, llaves por conexión y dirección, rotación de 7 días y revocación (`pos_connection_keys`, V38) | Hecho |
| Antirreplay por nonce (`pos_webhook_receipts`) | Hecho |
| Recepción de catálogo y stock ordenada por versión (`PosCatalogWriter`, POS-3) | Hecho |
| Venta web al POS por outbox, idempotente, con consulta de inciertas (`PosSaleOutboxHandler`) | Hecho; reintentos de inciertas apagados hasta probar el POS real |
| Conciliación periódica, sin deshacer ventas en vuelo (POS-4) | Hecho |
| Variantes: cada variante es un Producto del POS (contrato §4) | Hecho |
| Alta de tienda desde el POS (`POST /api/platform/stores` con bloque `pos`, POS-6) | Hecho, ya con las dos llaves por dirección de V38 (IMP-08; S1 verificada el 11-dic-2026) |
| Estados de tienda `ACTIVE ⇄ SUSPENDED → CLOSED`; los callbacks de pago pasan aunque esté suspendida (PROD-23) | Hecho |
| El panel **bloquea** la edición de campos del POS (POS-2) | Hecho. **La v2 lo cambia**: pasan a ser editables por comando (§3.2). |
| Productos, categorías y bajas creadas en la tienda llegan al POS | **No existe** |
| Dependencia de la suscripción | **No existe** |

### 1.2 AlfozAPI (`main`, `8740c40c`)

Lo bueno, que se reutiliza:

- `security/integracion/*`: filtro HMAC de uvocms con orden de controles, 401 indistinguibles, nonce, IPs, límite de tasa, cuerpo acotado y bitácora `IntegracionSolicitud`. **Es la misma firma del contrato.**
- `CryptoService` (AES-256), multi-tenant por `Empresa`, RBAC, `DynamicModuleInterceptor` + `SaasModuloReglaApi` para condicionar rutas a un módulo contratado.
- `Suscripcion` (`ACTIVA | MOROSA | CANCELADA`), `CobranzaService.marcarMorosas()` con días de gracia configurables, el paso de vuelta a `ACTIVA` al pagar, y `SuscripcionVigenteFilter`, que ya corta la sesión del POS si está morosa.
- `DescontinuacionProductoService`: una baja ya es lógica (`descontinuado`), no física.
- El patrón de outbox de `ReferidoEvento` / `IntercambioOutboxService`.

Lo que falta o está mal, y bloquea esta integración:

| Brecha | Dónde | Por qué importa aquí |
|---|---|---|
| **El stock se actualiza leyendo, sumando y guardando, sin bloqueo ni versión.** | `InventarioService.registrarMovimientoResuelto` (línea 751); `Inventario` sin `@Version` | Una venta web y una de mostrador simultáneas pueden perder una de las dos restas. Con la tienda conectada, esto deja de ser raro. |
| **Hay tres sitios que mueven stock por fuera de ese método.** | `DteEmissionService`, `ProduccionService` (×4), `DesgloseLoteService` | Un cambio de stock que no pasa por el punto único no se avisaría a la tienda. |
| `Producto` no tiene versión ni stock web. | `entity/Producto.java` | Sin versión no hay orden ni detección de conflictos. |
| Las llaves de máquina son una, de plataforma, en variables de entorno. | `IntegracionUvocmsProperties` | Se necesitan por empresa, por dirección y administrables. |
| La venta exige usuario JWT y caja abierta; la idempotencia es global, se graba después de emitir y no compara el cuerpo; el folio 999 es `currentTimeMillis()`. | `CajaController`, `VentaService`, `VentaIdempotencia`, `DteEmissionService:796` | Contrato §13: la venta web podría duplicarse o chocar folios. |
| No envía webhooks. | — | No hay forma de avisar a la tienda. |
| No hay un módulo `ECOMMERCE` en el catálogo SaaS. | `DataSeeder` | Sin él no se puede cobrar ni condicionar la tienda. |
| **No hay base de datos de pruebas.** Los 12 `@SpringBootTest` heredan `alfoz_dte_db`, que es una copia de producción, y un push a `main` despliega. | `application.yml`, `src/test` | Riesgo directo de borrar o ensuciar datos reales (contrato maestro §1). Va primero: fase 0. |

### 1.3 FrontPOS

Next.js 16 + React 19 + TanStack Query + Zustand, organizado por `src/features/*`. Ya tiene `/suspended`, `/upgrade-plan`, `settings/suscripcion`, `admin/saas` e `inventory`. No tiene nada de integraciones de tienda.

> `FrontPOS/AGENTS.md` advierte que esa versión de Next.js trae cambios incompatibles. Antes de implementar hay que leer `node_modules/next/dist/docs/`.

---

## 2. Principios (no negociables)

1. **Un dueño por dato.** Cada campo tiene un sistema que manda (§3.1). El otro lo puede editar, pero por comando, nunca escribiendo directo.
2. **Nada se pierde en silencio.** Todo rechazo, conflicto o fallo termina en una cola visible para una persona («Envíos fallidos» en la tienda y su par en FrontPOS), nunca solo en un log.
3. **Nada se aplica dos veces.** Idempotencia por clave en cada comando y versión en cada evento.
4. **Cerrado por defecto.** Sin llaves válidas, módulo contratado o conexión activa, la integración responde 404, como si no existiera (patrón uvocms).
5. **Convergencia demostrable.** La conciliación compara los dos lados y dice cuánto difieren. No se confía en que los eventos lleguen.
6. **Una caída nuestra nunca castiga al cliente.** Ni la tienda se apaga porque AlfozAPI no responde, ni el mostrador se bloquea porque la tienda no responde.
7. **Nunca se borra un dato real al sincronizar.** Las bajas son lógicas en los dos lados. Desvincular no es borrar.

---

## 3. Arquitectura

### 3.1 Quién manda en cada dato

| Dato | Manda | Edición desde la otra parte |
|---|---|---|
| SKU, código de barras, nombre | AlfozAPI | La tienda envía un comando (§3.2) |
| Precio de venta web | AlfozAPI, según el modo de precio de la conexión (§3.7) | Comando, que escribe en la fuente que diga el modo |
| Exento de IVA, impuesto adicional | AlfozAPI | Comando, solo con permiso |
| Categoría (nombre, activa) | AlfozAPI | Comando; en la tienda se mapea a su árbol (§3.6) |
| Activo / descontinuado | AlfozAPI | Comando de baja o reactivación |
| **Movimientos de stock** (kardex) | AlfozAPI, **único libro** | La tienda envía movimientos, nunca un saldo (§3.3) |
| `stock_web` publicado | AlfozAPI lo calcula | Solo lectura en la tienda |
| Costo, margen, lotes, proveedores, recetas | AlfozAPI | No viaja |
| Descripción larga, imágenes, slug, SEO, visibilidad, destacados, agrupación en variantes | Tienda | No viaja (contrato §4) |
| Pagos, cupones, envío, clientes web | Tienda | Solo dentro de la venta (§3.5) |

### 3.2 Escritura de catálogo desde la tienda: comando con versión

```
Panel tienda ──PUT──▶ uvo-store-e ──(1) intento directo, 3 s──▶ AlfozAPI
                         │                                       │ aplica si base_version == version actual
                         │◀──────── 200 {product_id, version} ───┘ o 409 VERSION_CONFLICT con el estado vigente
                         └─(2) si no respondió: fila en el outbox «pos-catalog», reintento con la misma command_id
```

- **Cada comando lleva `command_id`** (UUID, idempotencia: AlfozAPI lo guarda 90 días, como en §8 del contrato) y **`base_version`**: la versión del producto que el administrador vio al abrir el formulario.
- **Primero se intenta directo** (≈ 300 ms en condiciones normales), así el administrador ve «Guardado» sin esperar al despachador. Si AlfozAPI no responde en 3 s, el comando queda en el outbox y el producto muestra «Pendiente de sincronizar».
- **Conflicto:** si otro cambió el producto entretanto, AlfozAPI responde `409 VERSION_CONFLICT` con su estado actual.
  - Si los campos cambiados no se tocan entre sí, la tienda **reaplica sola** su cambio sobre la versión nueva (fusión de tres vías por campo).
  - Si chocan en el mismo campo, el panel muestra «Tu cambio» frente a «Cambio del POS» y el administrador elige. **Nunca se elige en silencio.**
- Mientras un comando está pendiente, **la tienda pública muestra el último valor confirmado** por AlfozAPI. Una sola verdad para el comprador.
- El evento que AlfozAPI emite después llega a la tienda con una versión ya aplicada, y se descarta (POS-3).

**Comandos de la v2** (tienda → AlfozAPI, firmados con la llave tienda→POS):

| Comando | Efecto en AlfozAPI |
|---|---|
| `POST /products` (`client_ref` de la tienda) | Crea el `Producto` con la unidad, el impuesto y la categoría por defecto de la conexión. Devuelve `product_id` y `version`. Repetir con el mismo `client_ref` devuelve el mismo producto. |
| `PATCH /products/{id}` (`base_version`, solo los campos que cambian) | Edita. |
| `POST /products/{id}/discontinue` / `/reactivate` | Baja o alta lógica, con `DescontinuacionProductoService`. |
| `POST /categories`, `PATCH /categories/{id}` | Igual que productos. |
| `POST /stock/adjustments` (`delta`, `motivo`, `base_stock_version`) | Movimiento `AJUSTE_WEB` en la bodega web, con kardex. |
| `POST /orders/external` (ya existe en v1) | Venta + movimiento de stock + clave de idempotencia, en una transacción. Con el tipo `BOLETA_999` (por defecto) el comprobante interno nace en esa misma transacción; con `DTE` (39 o 41) **no se emite aquí**, sino aparte, automática o manualmente (§3.8). |
| `POST /orders/external/{clave}/reversal` (nuevo, cierra el punto abierto 5) | Reversa total o parcial de una venta web reembolsada: devuelve el stock. Anula la Boleta 999, o genera la nota de crédito (61) si se emitió una 39 o 41; si el DTE seguía pendiente, lo cancela (§3.8). |

### 3.3 Stock

- **`stock_web` se calcula en AlfozAPI** a partir de las **bodegas que la empresa elige en FrontPOS** para el canal web (una o varias, decisión §11-1):
  - `stock_web = Σ cantidad en esas bodegas − stock de seguridad`, redondeado hacia abajo a entero y nunca menor que 0;
  - el stock de seguridad es opcional (0 por defecto), global o por producto. Sirve para que la tienda no prometa la unidad que el mostrador está por vender;
  - **la venta web descuenta de una bodega concreta**: la que la empresa marque como «bodega de despacho web» entre las elegidas. Si no alcanza ahí, se descuenta de las demás en el orden configurado, y cada parte queda en el kardex con su bodega;
  - cambiar las bodegas elegidas recalcula y publica el `stock_web` de todo el catálogo vinculado.
- **Casos especiales:**
  - Los **pesables** quedan fuera de la web en la v2, porque su stock es decimal.
  - Los **servicios** no llevan stock.
  - Un **pack** publica `min(stock_componente / cantidad)` y al venderse descuenta los componentes, como ya hace AlfozAPI en caja.
- **Descuento atómico en AlfozAPI:** `UPDATE inventario SET cantidad = cantidad - :q WHERE … RETURNING cantidad`, con bloqueo de fila, o `SELECT … FOR UPDATE`.
  - Para la **venta web**, si no alcanza: `422 OUT_OF_STOCK` (contrato §6).
  - Para el **mostrador** se mantiene la regla actual (puede quedar negativo; la mercadería ya salió). Esa regla es de AlfozAPI y no se toca.
- **Un único punto de cambio:** los tres sitios que hoy escriben `Inventario.setCantidad` por su cuenta pasan por `InventarioService`. Una prueba de arquitectura (ArchUnit) impide que vuelva a pasar.
- **Captura de cambios a prueba de omisiones:** un **trigger** de PostgreSQL en `inventario` y `productos` marca el producto como pendiente de aviso:
  - escribe en `ecommerce_cambio_pendiente (conexion_id, producto_id, desde)`, con `ON CONFLICT DO UPDATE`;
  - va en la misma transacción que el cambio, así que si este se revierte, la marca también;
  - cubre cualquier camino: los ~20 servicios, una importación de existencias o un SQL de soporte. Es más seguro que confiar en que cada servicio se acuerde de avisar.
- **Edición de stock en el panel de la tienda:** con la conexión activa, el campo «Stock» se vuelve de solo lectura y aparece «Ajustar stock» (cantidad ± y motivo: merma, recuento, devolución). Va como movimiento, nunca como saldo. Es el modelo de Shopify y Square.
- **Regla que ya existe y se mantiene:** una corrección que llega del POS nunca devuelve unidades de ventas web cobradas que todavía no llegaron al POS (contrato §6, POS-4).

### 3.4 Transporte y entrega

| | AlfozAPI → tienda | Tienda → AlfozAPI |
|---|---|---|
| Qué viaja | Estado del producto o la categoría, con versión (compactado, D4); y el derecho de uso | Comandos (§3.2) y ventas |
| Dónde se origina | `ecommerce_cambio_pendiente` (trigger) + `ecommerce_outbox` | `outbox_messages`, canales `pos` (existe) y `pos-catalog` (nuevo) |
| Despacho | Cada 2 s, `FOR UPDATE SKIP LOCKED`, de modo que varias instancias no se pisan | Igual que hoy (PROD-13b) |
| Reintento | Espera creciente durante 48 h y después a revisión (contrato §5) | Igual |
| Incierto (timeout, 5xx) | No hace falta consultar: el evento lleva el estado y la versión, así que reenviar es inocuo | Consulta antes de reenviar (contrato §9), también para comandos |
| Firma | `UVO-HMAC-SHA256`, llave POS→tienda | `UVO-HMAC-SHA256`, llave tienda→POS |

**Objetivo de latencia:** p95 menor a 5 s entre una venta de mostrador y el stock de la tienda, y entre una edición en la tienda y su confirmación en AlfozAPI.

### 3.5 Conciliación (la red de seguridad)

- **Incremental, cada 15 min:** la tienda pide el snapshot de los productos que cambiaron (por versión) y AlfozAPI hace lo mismo con los comandos que no recibieron respuesta. Ya existe del lado de la tienda (POS-4).
- **Completa, cada noche:** las dos bases comparan todos los productos vinculados (SKU, precio, `stock_web`, activo) y dejan un informe de divergencias en los dos paneles y en una métrica.
- **Objetivo:** cero divergencias sin explicación después de la conciliación. Una divergencia que persiste dispara una alerta, no una corrección a ciegas.

### 3.6 Variantes, categorías, bajas e imágenes

- **Variantes:** se mantiene el contrato v1: cada variante es un `Producto` de AlfozAPI. Crear en la tienda «Polera azul» con tallas S/M/L crea **3 productos** en AlfozAPI, con SKU sugerido `BASE-S`, `BASE-M`, `BASE-L`. AlfozAPI puede guardar opcionalmente un `grupo_web` para mostrarlos juntos en el POS.
- **Categorías:** AlfozAPI tiene categorías planas por empresa y la tienda puede tener árbol.
  - Se crea una tabla de vínculo `categoria_alfoz ↔ categoria_tienda`.
  - Una categoría nueva en cualquier lado crea su par.
  - La jerarquía es solo de la tienda.
- **Bajas:**
  - Dar de baja en cualquier lado descontinúa en AlfozAPI y oculta en la tienda. **Nunca se borra la fila**, porque las órdenes y los DTE la referencian.
  - Borrar un producto **sin ventas** en la tienda solo lo desvincula y lo descontinúa en AlfozAPI.
  - **Desvincular** es una operación aparte y explícita.
- **Imágenes:** son de la tienda (S3, STORAGE-02). Opcionalmente se envía la URL de la primera a AlfozAPI (`Producto.imagenUrl`) para que el POS la muestre. No se copian archivos.

### 3.7 Precio web configurable (decisión §11-4)

El precio que cobra la tienda lo **resuelve AlfozAPI** y viaja ya resuelto en cada evento (`price`). La tienda no sabe ni necesita saber de qué fuente salió; solo lo aplica (contrato §4).

**Modo de la conexión**, elegido en FrontPOS:

| Modo | El precio web es… |
|---|---|
| `PRECIO_POS` | El precio de venta del POS: `ProductoSucursal.precioUnitario` de la sucursal de la bodega de despacho web, y si no hay, `Producto.precioUnitario`. Es el mismo que cobra el mostrador. |
| `LISTA_PRECIOS` | El de una `ListaPrecio` elegida para la web, que ya existe en AlfozAPI. Un producto que no está en la lista cae al precio POS. |
| `PRECIO_WEB` | Un precio web propio por producto: columna nueva `productos.precio_web`, editable en la ficha de FrontPOS. Vacío cae a la lista, si hay, y si no al precio POS. |

- **Orden de resolución, de más a menos específico:** precio web propio → lista de precios web → precio POS. Cada modo usa la parte de esa cadena que le corresponde, así cambiar de modo no obliga a cargar nada de nuevo.
- **Por qué no un precio por producto en la tienda:** el precio es del maestro. Si la tienda guardara su propio precio, habría dos verdades y la conciliación no sabría cuál corregir.
- **Editar el precio desde la tienda escribe en la fuente del modo activo:** en `PRECIO_WEB`, el precio web del producto; en `LISTA_PRECIOS`, el ítem de esa lista; en `PRECIO_POS`, el precio POS, y **eso cambia también el precio del mostrador**. Para que eso no ocurra sin querer, en `PRECIO_POS` la edición de precio desde la tienda requiere además el permiso `precio_pos` en la conexión (apagado por defecto) y el panel lo advierte.
- **Cambiar de modo** recalcula y publica el precio de todo el catálogo vinculado. FrontPOS muestra antes una vista previa con cuántos productos cambian de precio y cuánto.
- Los tramos por cantidad (`ProductoPrecioTramo`) y las promociones del POS **no** se aplican en la web en esta versión: la tienda tiene sus propios cupones.

### 3.8 Documento de la venta web (decisión §11-5)

Toda venta web genera un documento en **AlfozAPI**, que es quien tiene los folios, el certificado y el motor DTE. **El tipo lo elige el administrador de la empresa en FrontPOS, y puede cambiarlo en cualquier momento:**

| Tipo (`tipo_documento_web` en la conexión) | Qué se genera | ¿Llega al SII? |
|---|---|---|
| **`BOLETA_999`** (por defecto) | Boleta interna no afecta, tipo 999, con folio correlativo propio por empresa. | **No.** Es un comprobante interno. |
| **`DTE`** | **Boleta electrónica 39** si la venta tiene al menos un producto afecto (los exentos van como monto exento), o **boleta exenta 41** si todos los productos son exentos. AlfozAPI decide 39 o 41 con `Producto.exentoIva` de cada línea; `DteEmissionService` ya maneja los tipos 39, 41 y 999. | **Sí**, por el flujo actual (`DteSubmissionCronJobService`). |

**Con `BOLETA_999`**: el comprobante nace en la misma transacción del registro (`POST /orders/external`), junto a la venta, el movimiento de stock y la clave de idempotencia. Como no va al SII, un reintento no tiene nada que duplicar fuera: la idempotencia de la venta basta. El folio deja de ser `currentTimeMillis()` (contrato §13) y pasa a una **secuencia por empresa**, sin choques.

**Con `DTE`**, registrar la venta y emitir el documento son **dos pasos separados**, para que un reintento de la tienda nunca emita dos boletas ante el SII:

1. **Registrar** (`POST /orders/external`, una transacción): la venta, el stock y la idempotencia. La venta nace con `estado_documento = PENDIENTE`.
2. **Emitir**, según el modo de emisión de la conexión:

| Modo de emisión (solo con `DTE`) | Qué pasa |
|---|---|
| `AUTOMATICO` | La venta entra a la cola de emisión de AlfozAPI (su propio outbox) y se emite la 39 o la 41 con `DteEmissionService`. |
| `MANUAL` | La venta queda en la bandeja **«Ventas web por emitir»** de FrontPOS. Un usuario con permiso de emisión las revisa y emite una o varias, y puede corregir el receptor antes. |

**Reglas comunes:**

- **Cambiar el tipo** (999 ⇄ DTE) aplica a las ventas registradas **desde ese momento**; las anteriores conservan su documento, no se convierten. Lo puede hacer el administrador de la empresa o un usuario con el permiso de configuración de la tienda; queda en la auditoría (quién, cuándo, de qué a qué). Al elegir 999, FrontPOS advierte que esas ventas no se declaran al SII y que el cumplimiento tributario es responsabilidad de la empresa.
- **Una venta, un documento:** restricción `UNIQUE (venta_id)` sobre el documento. Reintentar después de una caída no genera otro; si ya existe, se toma ese.
- **Fallo al emitir un DTE** (sin folios, certificado vencido, rechazo del SII): la venta sigue registrada y el stock descontado; la emisión queda `ERROR` con el motivo en la bandeja y se alerta. **Nunca se anula la venta por un problema del documento.**
- **Receptor:** consumidor final, salvo que la tienda envíe nombre y RUT del comprador (campo opcional nuevo, contrato v2). La **factura (33)** queda fuera de esta versión.
- **Reversa** (reembolso en la tienda): con 999, se **anula** el comprobante interno; con 39 o 41 ya emitida, se genera la **nota de crédito (61)** con `NotaCreditoService`, automática o a la bandeja según el modo; si el DTE seguía pendiente, se cancela y no se emite nada.
- **Aviso a la tienda:** al generarse el documento, AlfozAPI envía `sale.document_issued` con tipo (999, 39 o 41), folio y URL del PDF. La tienda lo muestra en la orden y en el seguimiento, y puede enviarlo al comprador.
- **Folios:** la 999 usa la secuencia interna; la 39 y la 41 consumen los CAF de la empresa, vigilados por `CafMonitorService`. Antes de permitir cambiar a `DTE`, FrontPOS comprueba que haya CAF vigentes de 39 (y de 41 si hay productos exentos publicados).

---

## 4. Control desde AlfozAPI

AlfozAPI es quien habilita, limita y corta. La tienda nunca se autoconecta.

### 4.1 Ciclo de vida de una conexión

```
SIN_CONEXION ─(activar: módulo ECOMMERCE vigente + ADMIN + reautenticación)─▶ PROVISIONANDO
PROVISIONANDO ─(tienda creada y llaves entregadas por red privada)─▶ VINCULANDO
VINCULANDO ─(asistente de carga inicial terminado)─▶ ACTIVA
ACTIVA ⇄ PAUSADA                  (pausa manual: no viajan cambios; la tienda sigue vendiendo con su último stock)
ACTIVA/PAUSADA ─▶ REVOCADA        (interruptor de corte: llaves revocadas en el acto, 401 en ambos sentidos)
```

- **Las llaves las genera AlfozAPI** (CSPRNG, 32 bytes), las guarda cifradas con `CryptoService` y se las entrega a la tienda **máquina a máquina** por la API de plataforma, que solo responde en red privada (POS-6). **Ningún humano ve ni copia un secreto.** FrontPOS solo muestra el `key_id` y las fechas.
- **Rotación:** un botón en FrontPOS. Los dos lados aceptan la llave anterior y la nueva durante 7 días, y después se revoca (ya implementado en la tienda).
- **Permisos por llave** (privilegio mínimo): `catalog:read`, `catalog:write`, `precio_pos`, `stock:adjust`, `orders:write`, `orders:read`, `entitlement:read`. El administrador de la empresa elige, por ejemplo, si la tienda puede crear productos o solo venderlos. El filtro los comprueba ruta por ruta.
- **Quién edita el maestro desde la tienda (decisión §11-6).** Hacen falta las dos llaves, una de cada sistema:
  1. **La conexión lo permite:** AlfozAPI concedió `catalog:write` (y `stock:adjust` o `precio_pos` para esas acciones).
  2. **La persona lo tiene:** en el panel de la tienda, los **administradores** (rol «Administrador», con todos los permisos) y los **usuarios con el permiso** nuevo `pos_catalog.manage` (`pos_stock.manage` para ajustes de stock). Es un permiso aparte de `products.manage`, porque editar el maestro del POS es más delicado que editar una descripción o una foto: quien solo tiene `products.manage` sigue editando los campos de la tienda, y los del POS los ve bloqueados como hoy (POS-2).
  - Cada comando lleva el usuario de la tienda que lo originó, y AlfozAPI lo registra como actor (`tienda:<slug>/<correo>`) en su auditoría y en el kardex.
- **Comprobación de identidad:** al conectar, el RUT de la empresa en AlfozAPI debe coincidir con el RUT legal de la tienda (`store_settings.legal_tax_id`). Si no, la conexión no se activa (contrato, punto abierto 6).
- **Auditoría:** cada acción queda en los dos lados: quién activó, rotó, pausó o revocó. Cada comando recibido queda con su actor real, `tienda:<slug>/<correo del admin>`, no con un genérico «integración».

### 4.2 Seguridad (lista de control)

- [ ] Firma HMAC por empresa y dirección, ventana de 300 s, nonce único y comparación en tiempo constante (contrato §3).
- [ ] Llaves en base de datos, cifradas, nunca en logs ni en respuestas. `toString()` enmascarado.
- [ ] Rutas de máquina en una cadena de seguridad propia (`/api/v1/integraciones/ecommerce/**`), fuera del JWT de usuarios, con 404 para todo lo que no esté en la lista.
- [ ] Lista de IPs permitidas (el VPS de la tienda), límite de tasa por llave e IP, y tope de cuerpo.
- [ ] `X-Company-ID` atado al `key_id` (403 si no coincide). Ningún comando puede tocar otra empresa.
- [ ] TLS obligatorio fuera de desarrollo; relojes sincronizados con NTP en los dos servidores.
- [ ] Reautenticación (contraseña y, si existe, segundo factor) para activar, rotar y revocar desde FrontPOS.
- [ ] Sin datos personales del comprador en logs ni en mensajes de error (contrato §11).
- [ ] Derecho de uso firmado con Ed25519; la llave privada solo en AlfozAPI, por variable de entorno o gestor de secretos.
- [ ] Pruebas de seguridad: firma alterada, nonce repetido, llave revocada, empresa cruzada, ruta fuera de la lista, cuerpo enorme, query string.

---

## 5. Suscripción → derecho de uso de la tienda

### 5.1 Estados (propuesta; los plazos son configurables en `ConfiguracionGlobal`)

| Estado | Cuándo (en AlfozAPI) | Tienda pública | Panel de la tienda | Sincronización |
|---|---|---|---|---|
| **ACTIVA** | Suscripción `ACTIVA` y módulo `ECOMMERCE` vigente | Normal | Normal | Normal |
| **AVISO** | Cobro vencido, aún dentro de la gracia | Normal | Franja «Tu pago venció el …, regulariza antes del …» con enlace de pago | Normal |
| **RESTRINGIDA** | `MOROSA`, días 1 a N (propuesta N = 7) | Sigue vendiendo | **Solo** la pantalla «Regulariza tu suscripción»; lo demás en lectura | Normal: las ventas siguen llegando al POS |
| **SUSPENDIDA** | `MOROSA` más de N días, o módulo suspendido | **Fuera de línea**: página «Tienda temporalmente no disponible», HTTP 503 con `Retry-After` (los buscadores no la desindexan por unos días) | Solo regularizar | Solo lo pendiente: ventas ya cobradas, reembolsos y reversas |
| **BAJA** | `CANCELADA` | Fuera de línea | Sin acceso | Detenida. Empieza la **retención: 3 meses por defecto, configurable** (§5.3). Al vencer, la purga sigue el procedimiento de PROD-23 con confirmación de un operador; **nunca se borra nada automáticamente.** |

**Por qué escalonado y no un corte inmediato:**
- Cortar la tienda el día 1 corta los ingresos con los que el cliente paga la deuda.
- Castiga a compradores que no tienen nada que ver.
- Daña el SEO de la tienda.

Shopify «congela» la tienda, pero con avisos previos. Este esquema presiona donde duele al comerciante (su panel) antes de tocar a sus compradores.

**Lo que nunca se bloquea, en ningún estado:**
- los callbacks de pago de compras ya hechas (ya implementado en PROD-23);
- los reembolsos;
- el envío al POS de ventas ya cobradas.

**Reactivación:** al pagar, `CobranzaService` ya devuelve la suscripción a `ACTIVA`. Ese cambio dispara un nuevo derecho de uso, y la tienda vuelve en segundos, sin intervención de nadie.

**Interacción con el POS (decisión §11-2):** este escalonado es **de la tienda**. El POS de mostrador conserva su regla actual: `SuscripcionVigenteFilter` corta la sesión apenas la suscripción pasa a `MOROSA`. En `RESTRINGIDA` la tienda puede seguir vendiendo con el mostrador cortado, y eso funciona porque las ventas web entran por la cadena de máquina (`/api/v1/integraciones/ecommerce/**`), que no pasa por ese filtro de sesiones: el stock se sigue descontando y los documentos se siguen generando (la 999 y los DTE automáticos). Las ventas con DTE en modo `MANUAL` esperan en la bandeja hasta que el cliente regularice, y el plazo legal de emisión lo vigila la alerta de la bandeja (§8). Unificar el escalonado del mostrador queda como decisión aparte, fuera de esta integración.

### 5.2 Mecanismo

- **Token firmado (JWS, Ed25519)**, emitido por AlfozAPI:
  `{company_id, store_id, estado, desde, restringir_desde, suspender_desde, iat, exp: iat+24h, seq}`.
- **Empuje:** al cambiar el estado, AlfozAPI lo envía por su outbox a `PUT /api/platform/stores/{id}/entitlement`.
- **Consulta:** la tienda lo pide cada 15 min y al arrancar.
- **Verificación en la tienda:** firma con la llave pública de AlfozAPI (configuración), `seq` creciente (no se acepta uno más viejo) y `company_id` de la conexión.
- **Si AlfozAPI no responde:** la tienda conserva el último derecho válido **72 h más allá de su `exp`** y alerta a operaciones. Pasado ese plazo, pasa a `RESTRINGIDA`, nunca a `SUSPENDIDA`: no se saca de línea una tienda por una falla nuestra.
- **En la tienda:**
  - columna nueva `stores.billing_state` (con su `CHECK`), **separada** de `status`, que es la suspensión manual del operador;
  - el estado efectivo es el más restrictivo de los dos, así una regularización de pago no levanta una suspensión puesta a mano, ni al revés;
  - `TenantResolutionFilter` lo aplica con las mismas excepciones que ya tiene `SUSPENDED`.
- **Prórroga manual:** un ROOT de AlfozAPI puede extender la gracia de una empresa hasta una fecha, con motivo. Queda auditado y viaja en el token.

---

### 5.3 Retención de una tienda dada de baja

- **Plazo:** 3 meses desde que la tienda pasa a `BAJA`, **por defecto**. Es configurable en dos niveles en AlfozAPI: un valor global en Admin SaaS (ROOT) y una excepción por empresa (por ejemplo, un cliente que pide 6 meses por contrato). El valor vive en AlfozAPI y viaja en el derecho de uso (`retention_until`), así la tienda muestra la misma fecha.
- **Durante la retención:** la tienda está fuera de línea y los datos intactos. Si el cliente paga, vuelve a `ACTIVA` con todo como estaba. El cliente puede pedir la exportación de sus datos (pedidos, clientes, productos), con el bloque de exportación de PROD-23.
- **Avisos:** al cliente al entrar en `BAJA`, 30 días y 7 días antes del vencimiento, con la fecha exacta.
- **Al vencer:** AlfozAPI marca la tienda «lista para purga» y alerta al operador. La purga es el procedimiento de PROD-23 (cerrar, exportar, purgar), **ejecutado por una persona con confirmación**, nunca por un job. Queda en la auditoría de los dos lados.
- **Lo que no se purga:** el historial de ventas web en AlfozAPI (ventas, kardex, documentos) es contabilidad de la empresa y sigue su propia retención legal, no esta.

## 6. Cambios por proyecto

### 6.1 AlfozAPI

| # | Cambio | Notas |
|---|---|---|
| A0 | Base de pruebas descartable (Testcontainers o una base `alfoz_test` dedicada), `src/test/resources/application-test.yml` y `.claude/guardia.json` | Antes de cualquier otra cosa: hoy las pruebas apuntan a la copia de producción. |
| A1 | Stock atómico y punto único (`InventarioService`), con ArchUnit | Arregla la condición de carrera actual; beneficia también al mostrador. |
| A2 | `productos.sync_version` y `categorias_producto.sync_version`; trigger de captura → `ecommerce_cambio_pendiente` | Migración Flyway con plpgsql. |
| A3 | Módulo SaaS `ECOMMERCE` (precio, regla de API en `SaasModuloReglaApi`) | Permite cobrarlo y condicionarlo. |
| A4 | Entidades `EcommerceConexion` (estado, empresa, tienda, bodegas web, stock de seguridad, lista de precios, permisos) y `EcommerceLlave` (dirección, `key_id`, secreto cifrado, `retira_en`, `revocada_en`) | Reemplaza la llave única por variable de entorno para este uso. |
| A5 | Cadena de seguridad `/api/v1/integraciones/ecommerce/**`: el filtro de uvocms generalizado para leer llaves de base de datos, con permisos por llave | Se reutiliza `FirmaIntegracion`, el limitador y la bitácora. |
| A6 | Contrato v1: venta sin caja (`Venta.sesion` opcional para el canal web), idempotencia `UNIQUE(empresa, clave)` con hash y `IN_PROGRESS`, consulta y snapshot | Contrato §13. El folio 999 pasa de `currentTimeMillis()` a una secuencia por empresa (A13). |
| A7 | Contrato v2: comandos de catálogo, categorías, ajustes de stock y reversa de venta, con `command_id` y `base_version` | §3.2. |
| A8 | Despachador de eventos (`ecommerce_outbox`), con `SKIP LOCKED`, reintentos de 48 h y cola de revisión | Patrón de `ReferidoEventoProcesador`. |
| A9 | `EntitlementService` y firmante Ed25519; envío al cambiar el estado de suscripción o módulo; endpoint de consulta | §5. |
| A10 | Cliente de la API de plataforma de la tienda (crear tienda, entregar llaves, cerrar), solo por red privada | Usa la llave de plataforma de la tienda. |
| A11 | Conciliación nocturna, métricas e informe | §3.5, §8. |
| A12 | Precio web: `productos.precio_web`, modo de precio y lista de precios de la conexión, y resolución en un solo servicio | §3.7. |
| A13 | Documento de la venta web: `tipo_documento_web` en la conexión (`BOLETA_999` por defecto, o `DTE` → 39/41 según afectación), secuencia de folio 999 por empresa, `estado_documento` en la venta, cola de emisión con `UNIQUE (venta_id)`, modos automático y manual, anulación de 999 o nota de crédito en la reversa, evento `sale.document_issued`, auditoría del cambio de tipo | §3.8. |
| A15 | Retención de tiendas en `BAJA`: valor global (3 meses) y excepción por empresa, `retention_until` en el derecho de uso, avisos y marca «lista para purga» | §5.3. |
| A14 | Bodegas del canal web y bodega de despacho en la conexión; descuento repartido entre bodegas | §3.3. |

### 6.2 FrontPOS (`src/features/ecommerce`)

| Pantalla | Contenido |
|---|---|
| **Configuración › Integraciones › Tienda online** | Estado de la conexión y del derecho de uso. Botón «Activar tienda» (exige el módulo; si no lo tiene, lleva a `/upgrade-plan`). Slug y dominio. Bodegas que alimentan la web y stock de seguridad. Lista de precios web. Permisos de la tienda. Pausar o reanudar. Rotar llaves. Revocar, con confirmación escribiendo el slug. Todo con reautenticación. |
| **Salud** | Último evento enviado y recibido, cola pendiente, fallidos, latencia, divergencias de la última conciliación. «Conciliar ahora», con vista previa de diferencias antes de aplicar. |
| **Bitácora** | Cada petición en los dos sentidos: fecha, tipo, producto, resultado, `X-Request-Id` y duración. Filtros y reintento de fallidos. |
| **Asistente de vinculación inicial** | Cruza los catálogos por SKU y código de barras. Muestra coincidencias, conflictos (mismo SKU, distinto precio) y huérfanos de cada lado. El usuario elige qué lado manda en la carga inicial. Corre primero en simulación. |
| **Ficha de producto** | Interruptor «Publicar en tienda web». Precio web propio (visible en modo `PRECIO_WEB`). Stock de seguridad. Insignia «Sincronizado / Pendiente / Error», con el motivo. Enlace al producto en la tienda. |
| **Configuración de la tienda: stock, precio y documento** | Bodegas del canal web, bodega de despacho y orden de descuento. Modo de precio y lista de precios, con vista previa del impacto al cambiar. **Tipo de documento: Boleta 999 (por defecto) o DTE 39/41**, con advertencia y chequeo de CAF al cambiar; modo de emisión (automático o manual) cuando es DTE. |
| **Ventas web por emitir** | Bandeja de ventas web con documento `PENDIENTE` o `ERROR`: emitir una o varias, corregir el receptor, ver el motivo de un error y reintentar. Contador visible en el menú. |
| **Suscripción** | Estado de la tienda y fecha en que se restringirá o suspenderá si no se paga. |
| **Admin SaaS (ROOT)** | Todas las conexiones, su estado y salud. Prórrogas de gracia. Corte de emergencia. Plazo de retención global y por empresa; tiendas en `BAJA` con su fecha de purga. |

### 6.3 uvo-store-e

**Backend**

| # | Cambio |
|---|---|
| S1 | ~~Alinear el alta POS-6 con las llaves por dirección (V38).~~ **Ya estaba hecho** (IMP-08): el bloque `pos` recibe `outboundKeyId`/`outboundSecret` y `inboundKeyId`/`inboundSecret`, los valida y los guarda en `pos_connection_keys`. El 11-dic-2026 solo se corrigió la documentación que seguía describiendo `apiKey`/`webhookSecret`. Lo que falta es del lado de AlfozAPI (A10: enviar ese bloque). |
| S2 | Canal de outbox `pos-catalog` y cliente de comandos (§3.2): intento directo y respaldo, con `command_id` y `base_version`. |
| S3 | **Reemplazar el bloqueo de POS-2 por edición mediante comando**: con la conexión activa y el permiso `catalog:write`, los campos del POS se editan y se envían; sin el permiso, siguen bloqueados como hoy. |
| S4 | Alta de productos y categorías desde el panel → comando de creación; vínculo `client_ref ↔ product_id`. |
| S5 | Tabla de vínculo de categorías. |
| S6 | Ajuste de stock con motivo → comando; el campo stock queda de solo lectura con la conexión activa. |
| S7 | Reembolso o cancelación de una orden ya enviada → reversa en el POS. |
| S8 | `billing_state` y `retention_until` (migración V39 o la que siga), verificador del derecho de uso, endpoint de plataforma para recibirlo, consulta periódica y aplicación en `TenantResolutionFilter`. |
| S9 | Conciliación bidireccional: incluye comandos pendientes y el informe nocturno. |
| S10 | Auditoría: `POS_CONNECTION_*` y `BILLING_STATE_UPDATE` (con su `CHECK`, B6). |
| S11 | Permisos nuevos `pos_catalog.manage` y `pos_stock.manage` en el catálogo de permisos (migración, como V15), asignados al rol «Administrador» de cada tienda; `ProductForm` y `PosCatalogOwnership` deciden qué campos se editan según el permiso de la persona y el de la conexión. |
| S12 | Recepción de `sale.document_issued`: tipo (999, 39 o 41), folio y PDF en la orden, en el seguimiento y, opcionalmente, en un correo al comprador por el outbox. Datos opcionales del comprador (nombre, RUT) en la venta. |

**Frontend**

| Pieza | Contenido |
|---|---|
| Lista y ficha de productos | Insignia de sincronización, diálogo de conflicto («tu cambio» frente a «cambio del POS») y modal «Ajustar stock». |
| Franja de cobro | En `AdminLayout`, según `billing_state`. |
| Panel restringido | Pantalla «Regulariza tu suscripción», con enlace al pago en AlfozAPI. |
| Tienda pública suspendida | Página 503, servida por nginx o por el SPA según el estado efectivo. |

---

## 7. Lo que se decide en el contrato v2

**Borrador redactado el 11-dic-2026:** [`contrato-pos-ecommerce-v2.md`](contrato-pos-ecommerce-v2.md) (2.0.0-borrador), con sus ejemplos y su vector de firma en [`contrato-pos-ecommerce-v2/ejemplos/`](contrato-pos-ecommerce-v2/ejemplos/). La v1 queda intacta, porque es lo que la tienda implementa hoy. El borrador concreta lo que este plan dejaba abierto: las rutas bajo `/api/v1/integraciones/ecommerce`, los avisos de estado completo, la lectura de cambios por versión, la consulta de comandos, la carga inicial y el PDF del documento. Sus puntos abiertos están en su §14.

El contrato se sube a **2.0.0**, con:

- los comandos del §3.2, el error `VERSION_CONFLICT` y la fusión por campo;
- la reversa de venta;
- el documento de la venta (§3.8): Boleta 999 por defecto, con folio por secuencia; o DTE 39/41 emitido aparte, configurable; el evento `sale.document_issued` (en el borrador, `sale.document`) y los datos opcionales del comprador;
- el derecho de uso;
- los permisos por llave;
- la cabecera `X-Uvo-Contract: 2`, aceptando la 1 durante la transición.

Los ejemplos JSON y el vector de firma se amplían. **Las pruebas de contrato de los dos repositorios leen los mismos archivos**, de modo que un lado no puede cambiar el formato sin que el otro falle.

---

## 8. Observabilidad y operación

- **Métricas** en los dos lados:
  - eventos y comandos enviados por resultado;
  - antigüedad del pendiente más viejo;
  - fallidos sin resolver;
  - divergencias por tipo;
  - latencia p95;
  - estado de derecho de uso por tienda.

  Del lado de la tienda se suman a las existentes (`uvostore_outbox_*`, `uvostore_pos_stock_divergences_total`).
- **Alertas:**
  - pendiente de más de 10 min;
  - fallidos en aumento;
  - divergencia que persiste después de la conciliación;
  - derecho de uso vencido sin poder renovar;
  - llave por retirarse sin rotar.
- **Correlación:** `X-Request-Id` de punta a punta. Una venta se sigue con un solo id en los dos logs (contrato §11).
- **Runbooks:**
  - reintentar fallidos;
  - resolver una incierta;
  - rotar llaves;
  - revocar ante una fuga;
  - reconstruir el estado de una tienda desde cero (snapshot completo).

---

## 9. Pruebas

1. **Fase 0, protección de datos:**
   - AlfozAPI tiene una base de pruebas descartable antes de escribir la primera prueba nueva;
   - el `guardia.json` de AlfozAPI bloquea `mvnw test` sin el perfil de pruebas;
   - las pruebas de uvo-store-e siguen como están (`uvostore_e2e`, que el lanzador recrea).
2. **Contrato:** los dos repositorios validan los mismos ejemplos y el mismo vector de firma.
3. **Concurrencia en AlfozAPI:** venta web y de mostrador simultáneas sobre la última unidad (una sola gana con el 422), y la misma clave de idempotencia en paralelo.
4. **E2E cruzado:** el Playwright de uvo-store-e contra un AlfozAPI real en contenedor (no el doble), con base descartable. Cubre:
   - venta en el POS → stock en la tienda;
   - venta en la tienda → kardex y 999 en el POS; cambio a DTE → 39 o 41 según afectación (contra la certificación del SII);
   - alta, edición y baja en cada lado;
   - conflicto;
   - suscripción morosa → restringida → suspendida → pago → activa.
5. **Caos:** matar cada proceso en mitad de un envío, cortar la red y adelantar el reloj. Ninguna venta ni ningún cambio puede perderse ni duplicarse.
6. **Convergencia:** una prueba aleatoria genera miles de operaciones intercaladas en los dos lados. Al final, después de la conciliación, los dos catálogos deben ser idénticos.

---

## 10. Fases

```
F0 ──▶ F1 ──▶ F2 ──┬──▶ F3 (suscripción)       ──┐
                   └──▶ F4 (tienda → POS, v2)  ──┴──▶ F6 (endurecimiento y salida)
                 F5 (pantallas de FrontPOS): acompaña a F2, F3 y F4
```

| Fase | Contenido | Criterio de aceptación |
|---|---|---|
| **F0** Protección | A0; reglas de ramas para que un push no despliegue AlfozAPI sin revisión; respaldo verificado de las dos bases | Ninguna prueba nueva puede tocar `alfoz_dte_db`, y está demostrado. |
| **F1** Cimientos AlfozAPI | A1, A2, A4, A5 | La prueba concurrente de la última unidad pasa. El trigger captura los cambios de los ~20 caminos. |

**Estado de la F1 (11-dic-2026):** implementada en AlfozAPI en la rama local `feature/ecommerce-f1`, sin commit. A1: `SaldoInventario` como único escritor de `inventario.cantidad`, con bloqueo de fila y creación con `ON CONFLICT`; la prueba concurrente de la última unidad pasa con 8 hilos y falla si se quita el bloqueo. A2: V226 (número provisorio) con `sync_version`, la secuencia y los triggers sobre `productos`, `categorias_producto` e `inventario`; como el trigger está en la tabla, cubre todos los caminos que escriben stock. A4: conexión, bodegas web y llaves cifradas, con estados, rotación y revocación. A5: cadena propia con `GET /connection`. Falta correr `EcommerceSecurityChainTest`, que necesita el contexto completo, fuera del sandbox. A3 (módulo SaaS) queda para la F3.

**Estado de la F2 (11-dic-2026), primera tanda:** en AlfozAPI, en la misma rama local `feature/ecommerce-f1`, sin commit. V227 (número provisorio) agrega `productos.precio_web` y `publicado_web`, deja `ventas.sesion_id` nulable, suma reintentos a `ecommerce_cambio_pendiente` y crea `ecommerce_ventas` (idempotencia y documento) y `ecommerce_folio_999`.
- **A12, estado del producto:** `EcommerceCatalogoService` arma el `product.state` de §5.1 en un solo lugar, con el precio según el modo (§3.7), el `stock_web` de las bodegas web menos el stock de seguridad, los packs por sus componentes y sin pesables. Sirve `products/snapshot`, `products/changes` y `categories/changes`.
- **A8, despachador:** `EcommerceDespachador` toma lotes con `SKIP LOCKED`, firma con la llave saliente y manda `product-state`, `category-state` y `sale-document`. Reintenta 5xx y timeouts con espera creciente hasta 48 h, deja en revisión un 4xx, y no borra la marca si llegó una versión nueva mientras se enviaba.
- **A6, A13 y A14, venta web:** `POST orders/external` y `GET orders/external/{clave}`. Una transacción: clave, venta sin caja, stock con kardex (primero la bodega de despacho) y, con `BOLETA_999`, el comprobante con folio propio. Con `DTE` queda `PENDIENTE` con `tipo_previsto` 39 o 41. Candado por clave: 409 `IN_PROGRESS` si otra petición la procesa.
- **Pruebas:** 43 nuevas contra `alfoz_test` y unitarias, todas pasan.
- **A10, API de plataforma de la tienda (segunda tanda, 11-dic-2026):** `EcommercePlataformaSincronizador` entrega a la tienda el alta (`POST /api/platform/stores` con las dos llaves), el estado con `seq` (`PUT …/pos-connection`), la instalación de una llave rotada (`POST …/pos-keys`) y las revocaciones. No hay cola: lo pendiente se deduce de la conexión y sus llaves (V228, número provisorio), así que un reintento manda el estado de ahora. Una llave rotada no firma, y la anterior no empieza su gracia de 7 días, hasta que la tienda confirma que la instaló. Sin respuesta o 5xx: reintento con espera creciente; otro 4xx: revisión con el mensaje de la tienda. El alta funciona contra la tienda de hoy (ignora `scopes`, `contract` y `state`, y exige `POS_ENABLED=true`); las otras tres rutas todavía no existen en uvo-store-e (lado tienda pendiente). 14 pruebas nuevas contra `alfoz_test`, más 3 del transporte HTTP, de las que 2 necesitan loopback y no corren en el sandbox.
- **Lado tienda de A10 (11-dic-2026, en `lfax`, sin commit):** uvo-store-e ya tiene `PUT …/pos-connection` (aplica por `seq`; `PAUSADA` solo se registra; `REVOCADA` revoca las llaves y es terminal), `POS_KEY_INSTALL` vía `POST …/pos-keys` (la anterior se retira en `previous_expires_at`, como mucho 7 días) y `POST …/pos-keys/{key_id}/revoke`, y el alta guarda `scopes`, `contract` y `state`. V41. 11 pruebas nuevas en `PlatformPosLinkTest`.
- **S12, lado tienda (13-dic-2026, en `lfax`, sin commit):** `POST /api/webhooks/pos/sale-document` recibe `sale.document` tal como lo arma `EcommerceDespachador` (snake_case, `X-Uvo-Contract: 2`, que el filtro de firma acepta **solo** en esa ruta). La venta se identifica por su `idempotency_key` contra la fila `POS_ORDER` del outbox de la tienda de la conexión y de la misma empresa; sin ella, 404 (a revisión en AlfozAPI); un documento mal formado, 400. Se guarda en `order_pos_documents` (V42, una fila por orden y empresa) con un upsert condicionado a `document_version`: uno igual o más viejo responde 200 `ignored`. El panel muestra tipo, folio, estado, estado SII y el motivo de un `ERROR`; el seguimiento público muestra tipo y folio, y un `ERROR` como «En emisión». 12 pruebas en `PosSaleDocumentTest`. **Quedan fuera de S12, con su motivo:** el PDF (§6.7: AlfozAPI todavía no tiene `GET …/orders/external/{clave}/document`, y la tienda no habla la v2 de salida), y el correo al comprador (punto abierto 5 del contrato). **Bloque `buyer` (13-dic-2026):** el checkout pide un «RUT para la boleta» opcional, validado y normalizado (`orders.buyer_tax_id`, V43); con RUT la venta lleva `buyer: {name, rut}`, sin RUT no lleva el bloque y AlfozAPI emite a consumidor final.
- **PDF del documento, lado AlfozAPI (13-dic-2026, en `feature/ecommerce-f1`, sin commit):** `GET {base}/orders/external/{clave}/document` (contrato §6.7) en `EcommerceVentaController`, con `EcommerceDocumentoService`. Reutiliza `PdfGeneratorService.generatePdf`, el mismo de `GET /api/v1/dte/{id}/pdf` que usa FrontPOS en Documentos Tributarios. La venta se busca por clave y empresa de la llave, y el documento se vuelve a comprobar contra la empresa. Sin venta: 404 `NOT_PROCESSED`; documento `PENDIENTE` o en `ERROR`: 409 `DOCUMENT_NOT_ISSUED`. Ruta en `EcommerceFirmaFilter` con `orders:read`, válida en cualquier estado de la conexión. 5 pruebas nuevas (4 contra `alfoz_test` en `EcommerceVentaServiceTest`, 1 del filtro). Como el DTE 39/41 todavía no se emite desde la cola, hoy solo la 999 tiene PDF por esta ruta. El lado tienda quedó el mismo día (siguiente punto).
- **PDF del documento, lado tienda (13-dic-2026, uvo-store-e `lfax`, sin commit):** un `sale.document` `EMITIDO` o `ANULADO` encola una fila `POS_DOCUMENT_PDF` del outbox, en un canal propio (`DOCUMENT`). `PosSaleDocumentPdfHandler` pide el PDF con `PosClient.fetchSaleDocument`, la primera llamada v2 de salida de la tienda (`X-Uvo-Contract: 2`). Es una lectura, así que reintenta lo dudoso y solo da por fallidos el 404 `NOT_PROCESSED` y los rechazos. El PDF se guarda en la base, en `order_pos_document_pdfs` (V44), porque lleva el RUT del comprador y el almacenamiento de imágenes es público. Se descarga solo desde el panel (tarjeta «Boleta» → «Descargar PDF»). El seguimiento público no lo ofrece: encuentra la orden solo por su número. Pruebas: 5 nuevas en `PosSaleDocumentTest` y `PosDocumentFetchTest` (4, con sockets reales; 3 no corren en el sandbox).
- **A13, cola de emisión del DTE (13-dic-2026, AlfozAPI `feature/ecommerce-f1`, sin commit):** `EcommerceEmisorDte`, cada 15 s (`app.integraciones.ecommerce.emision-ms`; `emision-habilitada` lo apaga). No hay tabla de cola: una venta `DTE` en `PENDIENTE` es la emisión pendiente. Al registrarla se guardan sus líneas en `ecommerce_ventas.documento_lineas` (V229, número provisorio), porque `ventas` no guarda líneas. Cada venta se emite en su propia transacción: la fila se toma `FOR UPDATE SKIP LOCKED` y, en esa misma transacción, `DteEmissionService.emitirDte` (el camino del mostrador, sin bodega ni movimiento de stock) consume el folio, el documento se cuelga de la venta y la fila pasa a `EMITIDO`. Un fallo revierte todo, folio incluido. El tipo se decide al emitir: 41 si todas las líneas son exentas, 39 si no; una venta mixta es una sola 39 con líneas exentas. Con `buyer.rut` el receptor es el comprador (se busca o crea el cliente por RUT, como el POS). Sin certificado (fuera de modo pruebas), sin cupo, por una regla de negocio o si el documento no suma el total de la venta: `ERROR` en el acto. Otro fallo se reintenta (1, 2, 4… min) y pasa a `ERROR` al quinto intento. `EMITIDO` y `ERROR` suben `documento_version` y avisan con `sale.document`. `reintentar(empresa, venta)` devuelve un `ERROR` a la cola, para la bandeja de FrontPOS. 10 pruebas en `EcommerceEmisorDteTest` contra `alfoz_test`, con la emisión real reemplazada por un doble. Fuera: el modo `MANUAL` (espera la bandeja de F5) y la alerta más allá del `log.error`.
- **A7 (parte de venta), reversa de la venta web (13-dic-2026, AlfozAPI `feature/ecommerce-f1`, sin commit):** `POST /orders/external/{clave}/reversal` y su consulta, en `EcommerceReversaService` y V230 (`ecommerce_reversas`, número provisorio). En una transacción: la clave (idempotente, con candado como la venta), el stock que vuelve a la bodega de despacho web con `NOTA_CREDITO` en el kardex (si `restock`), y el documento de la venta. 999: se anula si la reversa la completa; si no, la fila es la devolución interna. DTE sin emitir: se cancela (`ANULADO` sin folio) si ya no queda nada, o la cola lo emite por lo que queda. 39/41 emitida: la reversa nace con la nota 61 `PENDIENTE` y la emite la cola de `EcommerceEmisorDte` (CodRef 1 si devuelve todo el documento, 3 si no), con los mismos fallos y reintentos que la venta. Las notas viajan en el aviso `sale.document` de la venta (`credit_notes[]`). Si la reversa completa la venta, la venta queda `ANULADA`. Vale con la conexión en pausa. Pruebas: `EcommerceReversaServiceTest` (10) y un caso nuevo en `EcommerceFirmaFilterTest`. En uvo-store-e, V45 acepta el `ANULADO` sin folio (V42 lo rechazaba con un 500) y el panel y el seguimiento lo muestran sin PDF.
- **S7, la reversa desde la tienda (14-dic-2026, uvo-store-e `lfax`, sin commit):** V46 (`order_reversals`, `order_reversal_lines`, `order_items.returned_quantity`, las líneas en `order_refunds`) y `OrderReversalService`. El panel reembolsa por monto (todo el saldo, o un monto libre que no se informa al POS) o eligiendo productos, unidades, envío y si vuelven a bodega; el servidor calcula el monto. Un reembolso total o la cancelación de una orden cobrada revierten todo lo que queda. La reversa va al POS por el outbox (`POS_REVERSAL`, firma v2) solo cuando la venta ya está entregada. Pruebas: `OrderReversalTest` (7) y dos casos del panel.
- **Notas de crédito a la vista y origen e-commerce (14-dic-2026, sin commit):** uvo-store-e guarda las `credit_notes[]` del aviso (V47 `order_pos_credit_notes`) y las muestra bajo la boleta en el panel y en el seguimiento. AlfozAPI marca en el listado de Documentos Tributarios cada documento de una venta web (`EcommerceOrigenDocumentos`: la boleta por `ecommerce_ventas.documento_id`, la nota de crédito por `ecommerce_reversas.documento_id`) con la orden y si es venta o devolución, y FrontPOS lo muestra con la etiqueta «E-commerce» y la orden. El listado se filtra por origen («Origen: Todos / Solo e-commerce / Solo mostrador», parámetro `origenFiltro`): V231 agrega `documentos_dte.origen`, que escriben solo dos triggers de AlfozAPI (en `ecommerce_ventas` y `ecommerce_reversas`, cuando la fila queda ligada a su documento), rellenada para los documentos existentes y mapeada en JPA como de solo lectura.
- **Informes de ventas de AlfozAPI (F2).** La venta web se registra con un pago `TIENDA_WEB` por su total (V232 completa las ya registradas), así sale con medio en el Libro de Ventas, en los medios del dashboard y en el flujo de caja de Finanzas, que ahora llega a la empresa por `ventas.empresa_id` en vez de por la caja. `TIENDA_WEB` no se declara en ningún cierre. El libro trae `origen` y FrontPOS marca esas filas «E-commerce» en la columna Cajero; filtrar el libro por el medio «Tienda web» es ver solo lo vendido por la web. Quedan fuera, a propósito, el rendimiento de vendedores, sus metas y comisiones, y el cierre de caja: una venta web no tiene vendedor ni caja.
- **PDF de las notas de crédito (F2).** AlfozAPI sirve `orders/external/{venta}/reversal/{reversa}/document` con la misma impresión de `/dte`; la tienda lo pide por el outbox al recibir la nota emitida (una vez por folio), lo guarda en `order_pos_credit_note_pdfs` (V48) y el panel ofrece «Descargar PDF» en cada nota.
- **Correo de la boleta al comprador (F2, 14-dic-2026, en `lfax`, sin commit):** resuelve el punto abierto 5: lo manda la tienda. Cada tienda elige en «Correo» con qué servicio escribe a sus compradores: su SMTP propio, un plan mensual del servicio de la plataforma o ninguno (el valor de partida). Los planes (precio y cuota) los define el operador por `/api/platform/mail/plans`; la tienda contrata desde su panel y la plataforma cobra con `GET /api/platform/mail/subscriptions?period=AAAA-MM`. El panel de dominios (Cloudflare for SaaS) fija con `PUT /api/platform/stores/{id}/mail-sender-domain` el dominio con que firma el servicio. El correo de la boleta (`SALE_DOCUMENT_EMAIL`) se encola al recibir `sale.document` emitido y sale con el PDF adjunto. V49.
- **Modo de emisión manual y bandeja «Ventas web por emitir» (15-dic-2026, AlfozAPI `feature/ecommerce-f1` y FrontPOS `feature/integracion-uvocms`, sin commit):** `ecommerce_conexiones.modo_emision` (`AUTOMATICO` por defecto, o `MANUAL`; V233, número provisorio), con quién y cuándo lo cambió. La cola `EcommerceEmisorDte` solo toma ventas y notas de crédito de conexiones en `AUTOMATICO`; el modo se lee al emitir, así que pasar a automático vacía la bandeja sola. `EcommerceBandejaController` (`/api/v1/ecommerce/{empresaId}/…`, sesión de FrontPOS): resumen, bandeja, corregir receptor (RUT validado con `RutChileno`; vacío = consumidor final), emitir boletas o notas en lote (hasta 50, cada una en su transacción, con las garantías de la cola; una en `ERROR` se reintenta) y cambiar el modo (solo ADMIN). Ver y emitir: ADMIN, USER, JEFE_SUCURSAL. En manual la bandeja muestra `PENDIENTE` y `ERROR`; en automático, solo `ERROR`. Alerta de antigüedad provisional (`app.integraciones.ecommerce.bandeja.alerta-horas`, 24 h) hasta que se confirme el plazo legal (punto abierto 1). FrontPOS: pantalla `/ventas-web/por-emitir`, entrada de menú con contador que se oculta sin tienda conectada. **Tipo de documento desde FrontPOS (15-dic-2026):** en la misma pantalla, un ADMIN cambia Boleta 999 ⇄ DTE. Antes de cambiar, `GET …/tipo-documento/chequeo` dice qué pasaría: a DTE se **bloquea** sin certificado vigente (fuera de modo pruebas), y **avisa** si faltan folios de 39 (o de 41 con productos exentos; se piden al SII al emitir la primera, no al cambiar, porque pedirlos es irreversible) o si la emisión está en manual; a 999 avisa que esas ventas no se declaran al SII y que el cumplimiento tributario es de la empresa, y cuántas ventas DTE siguen pendientes (se emiten igual). Aplica a las ventas que lleguen desde ahora. Cada cambio de tipo y de modo queda en `ecommerce_conexion_cambios` (V234: quién, cuándo, de qué a qué), visible en la pantalla. 12 pruebas en `EcommerceBandejaServiceTest` contra `alfoz_test`.
- **Falta de la F2:** confirmar el plazo legal de emisión en modo manual (punto abierto 1) y una alerta de un DTE en `ERROR` más allá del contador y el `log.error`. **Espacio «Tienda web» en FrontPOS (15-dic-2026).** Todo lo de la tienda que vive en el POS quedó en un grupo propio del menú, «Tienda web», con una cabecera común (nombre, dirección y estado de la tienda) y dos secciones: **Configuración** (`/tienda-web/configuracion`) y **Ventas por emitir** (`/tienda-web/por-emitir`, la bandeja; antes `/ventas-web/por-emitir`, nunca publicada). El grupo se oculta sin tienda conectada y lleva el contador de lo que espera emisión. Lo propio de la tienda (apariencia, envíos, pagos, correo) sigue en el panel de uvo-store-e.
- **Configuración** reúne: stock y precio (bodegas del canal web con su orden, bodega de despacho, stock de seguridad, modo de precio `PRECIO_POS`/`LISTA_PRECIOS`/`PRECIO_WEB` y lista), el documento tributario y el modo de emisión (movidos desde la bandeja) y el historial de cambios.
- **AlfozAPI:** `EcommerceConfiguracionService` + `EcommerceConfiguracionController` (`GET /api/v1/ecommerce/{empresaId}/configuracion`; `POST …/vista-previa` y `PUT …` solo ADMIN). La vista previa calcula, con la misma lógica del catálogo y sin escribir, cuántos productos publicados cambian de stock o de precio y cuántos quedan sin stock, con una muestra de 30 (revisa hasta 3000). Guardar valida (bodegas activas de la empresa, despacho entre ellas, seguridad ≥ 0, lista de la empresa y activa), deja la de despacho primera en el orden de descuento, registra cada campo en `ecommerce_conexion_cambios` (V235 amplía el CHECK y el largo) y sube la versión de los productos publicados para que el despachador los reenvíe con el stock y precio nuevos. Sin cambios no reenvía nada. 4 pruebas en `EcommerceConfiguracionServiceTest`.
- **Consola F5 completa (15-dic-2026).** El espacio «Tienda web» tiene cinco secciones: **Tienda**, Configuración, **Vinculación**, Ventas por emitir y **Salud**. El grupo del menú se ve con tienda conectada y, sin ella, solo para ADMIN, que desde ahí la activa.
  - **Tienda** (`EcommerceTiendaService` + `EcommerceTiendaController`, `/api/v1/ecommerce/{empresaId}/tienda`): activar (nick, nombre, dominio opcional, administrador invitado, bodegas y despacho; la conexión nace `PROVISIONANDO` y el sincronizador la da de alta en la plataforma), pausar, reanudar, terminar la vinculación (`VINCULANDO → ACTIVA`) y revocar escribiendo el nick; la tabla de llaves (sin secretos) con rotar por sentido y revocar una llave, que no deja una dirección sin llave vigente; reintentar la entrega a la plataforma detenida. **Todo cambio pide la contraseña del usuario** (ADMIN; ROOT también la escribe). La URL de la tienda sale de `ECOMMERCE_TIENDA_URL` (`app.integraciones.ecommerce.plataforma.tienda-url`, con `{slug}`); vacía, la activación queda deshabilitada con el motivo.
  - **Salud y bitácora:** V236 crea `ecommerce_bitacora_salida` (cada aviso y cada llamada a la plataforma: evento, referencia, HTTP, resultado `OK`/`REINTENTO`/`REVISION`/`SIN_RESPUESTA`, duración; purga a 30 días), escrita por el despachador y el sincronizador sin poder romperlos. La salud muestra la cola, lo detenido en revisión con su motivo (reenviable), el último envío y la última petición de la tienda, fallos y latencia p50/p95 de 24 h. La bitácora une salida y entrada (`integracion_solicitudes` por las llaves de la conexión), con filtro por sentido y «solo errores», 50 por página.
  - **Vinculación** (contrato §10; `EcommerceVinculacionService` + `/api/v1/ecommerce/{empresaId}/vinculacion`, solo ADMIN): lee el catálogo de la tienda por `POST /api/sync/v2/catalog` firmado y lo cruza con el del POS por SKU (sin mayúsculas ni espacios): coincidencias con su diferencia de precio, ya vinculados, SKU repetidos, solo en la tienda y solo en el POS. Simula (`dry_run`) y aplica por `POST /api/sync/v2/links` en lotes de 200, y marca como publicados los Productos del POS vinculados y los elegidos de «solo en el POS», lo que dispara su `product.state` y la tienda recibe los valores del POS. Lo que está solo en la tienda se lista, sin enviarlo: los comandos de creación son de F4.
  - **Ficha de producto:** sección «Tienda web» en `ProductoFormModal` (solo en edición y con tienda), que se guarda aparte del formulario: «Publicar en tienda web», precio web en pesos enteros con IVA y el estado de sincronización (no publicado, al día, enviando, rechazado con su motivo). `EcommerceProductoWebService` + `/api/v1/ecommerce/{empresaId}/productos/{id}/web`; un pesable o descontinuado no se publica.
  - **Lado tienda (uvo-store-e):** recibe `product.state` y `category.state` (§5) y sirve la carga inicial (§10); ver «Contract v2 §5 and §10» en su `CLAUDE.md`. V50 crea el vínculo de categorías (S5).
  - **Pruebas:** AlfozAPI `EcommerceTiendaServiceTest` (6: activar, ciclo, llaves, salud y bitácora, ficha de producto, vinculación con una tienda falsa); uvo-store-e `PosCatalogV2Test` (5). FrontPOS no tiene pruebas automáticas: las pantallas pasan `tsc` y lint, pero **no se han probado en el navegador**.
  - **Pendiente:** V236 tiene número provisorio como V226 a V235. (El módulo `ECOMMERCE` ya existe: lo creó la F3.)
- **Estado de la F3 (15-dic-2026):** implementada en los tres repos, sin commit. Detalle de lo que fijó la implementación en el contrato §11, «Implementado (F3)».
  - **AlfozAPI:** V237 (provisoria) crea el módulo SaaS `ECOMMERCE` sin precio (se fija en Admin SaaS) y guarda en `ecommerce_conexiones` el estado calculado, sus fechas, el `seq` y el `seq` entregado, la prórroga y la excepción de retención. `EcommerceDerechoUsoService` recalcula cada minuto desde la suscripción, el módulo y la cobranza vencida más antigua (`ECOMMERCE_DIAS_RESTRINGIDA` 7 y `ECOMMERCE_RETENCION_MESES` 3 en la configuración global); `EcommerceDerechoFirmante` firma Ed25519 (`ECOMMERCE_DERECHO_*`); el sincronizador empuja el token al cambiar y `GET /integraciones/ecommerce/entitlement` lo sirve sin scope. Activar una tienda exige el módulo. Prórroga (hasta 90 días, con motivo) y retención (1 a 60 meses) solo ROOT, con contraseña, en `…/tienda/derecho/prorroga` y `…/derecho/retencion`. Pruebas: `EcommerceDerechoUsoServiceTest` (8) y el caso `derechoDeUso` de `EcommerceFirmaFilterTest` (15).
  - **uvo-store-e:** V51 (columnas `billing_*` en `stores` y la acción de auditoría `STORE_BILLING_UPDATE`). `StoreEntitlementService` verifica y aplica (empuje en `PUT /api/platform/stores/{id}/entitlement`, consulta cada 15 min con `StoreEntitlementPullJob`, cerrojo `…008`); 72 h sin un token vigente ⇒ `RESTRINGIDA`, nunca `SUSPENDIDA`. `TenantResolutionFilter` aplica el bloqueo; `GET /api/admin/billing` lo informa. Panel: franja en `AVISO`/`RESTRINGIDA`, pantalla «Suscripción» (`/admin/suscripcion`, sin permiso propio) y, suspendida o de baja, el menú se reduce a pedidos y suscripción. Vitrina: «Tienda temporalmente no disponible» ante el 503. Pruebas: `StoreEntitlementTest` (6), `AdminLayout.test.tsx` (5 nuevas), `RootLayout.test.tsx` (2), y un caso en `handleAdminApiError.test.ts`.
  - **FrontPOS:** tarjeta «Suscripción de la tienda» en Tienda web → Tienda (estado, fechas, motivo, si la tienda ya recibió el último estado, si la firma está configurada, «lista para purga»), con los formularios de prórroga y retención para ROOT. `tsc` y lint limpios; **sin probar en el navegador**.
  - **Decisión tomada:** en `RESTRINGIDA` el panel deja atender pedidos (despachar, cancelar, reembolsar), no todo en solo lectura como decía §5.1: la tienda sigue vendiendo y lo vendido hay que despacharlo.
  - **Avisos de la baja (15-dic-2026):** `EcommerceDerechoAvisos` (V238 `ecommerce_derecho_avisos`, provisoria) manda por el correo de la plataforma, a los ADMIN activos de la empresa, el aviso al entrar en `BAJA` y los de 30 y 7 días antes de que venza la retención (§5.3), con la fecha exacta. Una fila por aviso y fecha (la UNIQUE evita duplicados), reintentos con espera creciente hasta 5, sin repetir a quien ya lo recibió, y `DESCARTADO` si la tienda sale de `BAJA` o la retención cambia antes de mandarlo. 4 pruebas en `EcommerceDerechoAvisosTest`. Sin correo de la plataforma configurado, los avisos quedan `FALLIDO` tras los reintentos, con el motivo.
  - **Aviso al operador y purga registrada (15-dic-2026):** al vencer la retención, `EcommerceDerechoAvisos` manda `PURGA_OPERADOR` a `ECOMMERCE_CORREO_OPERACIONES` (configuración global, categoría Cobranza; vacía = los ROOT activos) con el `store_id` y los pasos del cierre. Un ROOT registra después la purga en la tarjeta de suscripción de FrontPOS (`POST …/tienda/derecho/purga`, contraseña y nick de la tienda): V239 guarda `purgada_en`/`purgada_por`, la tienda deja de figurar «lista para purga», el aviso pendiente se descarta y el cambio queda en el historial (`PURGA`). 3 pruebas más en `EcommerceDerechoAvisosTest` (7 en total).
  - **Pendiente:** probar el ciclo moroso → restringida → suspendida → pago → activa de punta a punta con los tres sistemas levantados; V237 y V51 tienen número provisorio.
| **F2** Ventas y stock en los dos sentidos | A6, A8, A10, A12, A13, A14; S12 (S1 ya hecha; S12 hecha, con PDF y correo) | Una venta de mostrador llega a la tienda en < 5 s p95. Una venta web queda una sola vez en el POS con **un solo** documento (999 por defecto; 39 o 41 al cambiar el tipo), incluso después de matar los procesos; con DTE manual aparece en la bandeja. El precio web sale del modo configurado. Contrato firmado (v1 con el documento del §3.8). |
| **F3** Suscripción | A3, A9, A15; S8, S10; pantallas de FrontPOS | El ciclo moroso → restringida → suspendida → pago → activa corre de punta a punta. Con AlfozAPI caído, la tienda no se apaga. |
**Estado de la F4 (15-dic-2026).** Primera tanda de A7 en AlfozAPI (`feature/ecommerce-f1`, sin commit): editar un producto con `base_version`, darlo de baja y reactivarlo, y consultar un comando (contrato §6.6.1). `EcommerceComandoService` + `EcommerceComandoController`, V240 `ecommerce_comandos` (número provisorio), rutas en `EcommerceFirmaFilter`. 7 pruebas en `EcommerceComandoServiceTest` contra `alfoz_test` y una en `EcommerceFirmaFilterTest`. **Crear productos (15-dic-2026):** `POST …/products` con el punto abierto 6 resuelto: categoría por defecto opcional de la conexión (V241 `categoria_defecto_id`, elegida en FrontPOS → Tienda web → Configuración, con historial `CATEGORIA_DEFECTO`), unidad «UN» y sin impuesto adicional. El `client_ref` queda en `ecommerce_productos_tienda` y sale en el estado; el stock inicial entra como `AJUSTE_POSITIVO` «WEB alta …» en la bodega de despacho. 10 pruebas en `EcommerceComandoServiceTest`, una más en `EcommerceConfiguracionServiceTest`. **Categorías y ajustes de stock (15-dic-2026):** `POST/PATCH …/categories` (V242 `ecommerce_categorias_tienda`, `409 CATEGORY_EXISTS` por nombre activo repetido) y `POST …/stock/adjustments` (movimiento en la bodega de despacho con los tipos base `AJUSTE_POSITIVO`, `AJUSTE_NEGATIVO` y `MERMA`; `RECUENTO` con `base_version`). 12 pruebas en `EcommerceComandoServiceTest`. **A7 queda completo en AlfozAPI.** **S2, S3 y S11 en la tienda (15-dic-2026, `lfax`, sin commit):** con una conexión v2 `ACTIVA` con `catalog:write` y el permiso nuevo `pos_catalog.manage`, el nombre, el SKU y el precio de un producto simple vinculado se editan en el panel y viajan como `PATCH products/{id}` con `base_version`; la tienda no los escribe hasta que el POS confirma. V52: `pos_catalog_commands`, la fila `POS_CATALOG_COMMAND` del outbox (canal `CATALOG`, intento directo al guardar y reintento por el despachador), y los permisos `pos_catalog.manage` y `pos_stock.manage` para el rol «Administrador». El `409 VERSION_CONFLICT` se funde por campo: lo que el POS no tocó se reenvía solo, lo que chocó lo resuelve una persona en la ficha («Tu cambio» frente a «Cambio del POS»). Pruebas: `PosCatalogCommandTest` (6), `PosCommandStatus.test.tsx` (3) y dos casos en `ProductForm.test.tsx`. **S4 y S6 (15-dic-2026):** V53 amplía `pos_catalog_commands` a `PRODUCT_CREATE`, `CATEGORY_CREATE` y `STOCK_ADJUST`. «Crear en UvoPOS» en la ficha del producto y de la categoría (y marcado al crear): el producto viaja con su `client_ref`, su categoría si ya tiene par y su stock como `initial_stock`; la respuesta lo vincula, y `CLIENT_REF_EXISTS`/`CATEGORY_EXISTS` vinculan al que ya existía. «Ajustar stock» manda un movimiento con motivo (merma, recuento, devolución, otro); el stock local cambia con la respuesta del POS, y un recuento sobre una versión vieja se rechaza para volver a contar. 9 pruebas en `PosCatalogCommandTest`. **Categorías y lista (16-dic-2026):** V54 agrega `CATEGORY_EDIT`. En una categoría vinculada, el nombre y la visibilidad se envían al POS y la tienda los escribe con su respuesta; «Eliminar» la descontinúa aquí y envía `active: false`. La lista de productos muestra «UvoPOS», «Pendiente en UvoPOS», «Conflicto» o «Rechazado». **Baja y variantes (16-dic-2026):** V55. «Eliminar» y «Restaurar» de un producto vinculado también envían `discontinue`/`reactivate` al POS. Cada variante vinculada se edita (SKU y precio) y se ajusta su stock desde «Variantes en UvoPOS», como comandos sobre su Producto del POS. **Conciliación (16-dic-2026):** S9 en la tienda (V56): con una conexión v2 lee por la base v2, corrige también la visibilidad, se pone al día con `products/changes` y `categories/changes` desde su cursor (la primera lectura solo toca lo vinculado) y le pregunta al POS por los comandos cuya fila del outbox se rindió (`GET commands/{id}`). A11 en AlfozAPI (V243 `ecommerce_conciliaciones`, número provisorio): cada noche y con «Conciliar ahora» en FrontPOS → Tienda web → Salud, lee el catálogo de la tienda y deja un informe de diferencias de SKU, precio y stock web; no corrige, y marca como persistente lo que ya estaba en la pasada anterior. **La F4 queda completa en código**; falta la prueba de convergencia aleatoria (§7, punto 6) con los tres sistemas levantados.

**F6, alertas y runbooks (16-dic-2026, sin commit).** AlfozAPI no tiene Prometheus: `EcommerceAlarmas` agrega a la salud de soporte (`GET /api/v1/soporte/salud`, área «tienda web») las alarmas de §8 sobre todas las tiendas, nombrando las empresas: avisos esperando más de 10 min (ATENCION) o 1 h (CRITICO), avisos en revisión, boletas en error o sin emitir pasado el plazo de la bandeja, conexión activa sin llave utilizable (CRITICO), llave que se retira en menos de 24 h sin reemplazo, llave rotada sin instalar, derecho de uso sin entregar a la tienda en más de 1 h, correos de baja fallidos, purga pendiente, y conciliación con divergencias persistentes, fallida o sin correr en 36 h. La tienda suma `uvostore_pos_catalog_commands{status}` y `uvostore_stores_entitlement_expired`, con tres reglas nuevas en `alerts.yml` y sus pruebas en `alerts.test.yml`. Runbooks en [`runbooks-sincronizacion.md`](runbooks-sincronizacion.md). **Falta de la F6:** la semana en staging. Los reintentos automáticos de inciertas quedaron encendidos para las conexiones v2 (16-dic-2026): `PosSaleOutboxHandler.retriesUncertain`; las v1 siguen con `app.pos.retry.enabled`.

**F6, prueba de carga y caos (16-dic-2026, sin commit).** Los tres sistemas levantados en local (AlfozAPI en 18090 sobre `alfoz_carga_test`, la tienda en 18081 sobre `uvostore_carga_test`, FrontPOS en 13000), con la resolución de nombres de la JVM limitada a `localhost` para que nada pudiera llegar al SII. Una empresa con 10 productos publicados y una tienda activada desde AlfozAPI. Resultado: 393 ventas web pagadas (checkout real y pago marcado en el panel) y 140 de mostrador, intercaladas sobre los mismos productos, con caídas forzadas de la tienda, de AlfozAPI antes y durante entregas, y ventas y avisos repetidos. Al final, stock igual en los dos lados, cada venta web registrada una sola vez (393 órdenes pagadas = 393 ventas web, ningún movimiento de kardex repetido), conciliación A11 con 0 diferencias y ningún DTE enviado ni consultado al SII. Encontró y quedaron corregidos en la tienda:
- **La venta de una conexión v2 iba por la ruta v1** (`/api/v1/orders/external`, contrato 1) y AlfozAPI solo acepta `…/integraciones/ecommerce/orders/external` con contrato 2: ninguna venta web llegaba al POS. `PosClient.salesPath` elige la ruta y el contrato por la conexión, también para la consulta de §10.
- **Un handler del outbox que lanza** (la tienda sin conexiones libres a su base después de enviar) quedaba `FAILED` sin consultar al POS, y la venta frenaba la conciliación de su producto hasta una revisión manual. `OutboxDispatcher` ahora le pasa la duda a `resolveUncertain`, como a una huérfana.
- **Pagos simultáneos agotaban el pool de conexiones** (anterior a esta integración, PROD-13a): `StockDecrementListener` abría una transacción nueva mientras la del pago seguía tomada, y con 16 pagos y un pool de 10 se trababan; 8 quedaron sin descontar stock hasta que `StockRecoveryJob` los recuperó a los 15 min. `ReleasingJpaTransactionManager` corre ahora el descuento en el mismo hilo, apenas la transacción del pago suelta su conexión. Repetida la carga con 24 pagos simultáneos: 200 de 200, ningún timeout de conexión y nada sin descontar. AlfozAPI respondía 429 a ráfagas de la tienda (60 solicitudes por minuto y llave, el tope de UvoCMS) y la convergencia tardaba de 3 a 7 min. Ahora la tienda web tiene su propio tope, `ECOMMERCE_LIMITE_POR_MINUTO` (300 por defecto): con la misma ráfaga de 200 ventas en 10 s, todas las ventas quedaron resueltas en 22 s y solo 6 de 352 llamadas recibieron 429. Esa corrida agotó el stock y mostró la sobreventa: el POS rechazó 68 ventas web con `OUT_OF_STOCK` y la tienda congelaba el stock de esos productos hasta que alguien resolviera las fallidas, ofreciendo unidades que no existían. Ahora una venta rechazada (V57, `pos_rejection_code`) no congela el stock ni genera reversa.

| **F4** Bidireccional | A7, A11; S2 a S7, S9, S11 | Alta, edición, baja, categorías, ajuste y reversa desde la tienda, con conflicto visible. La prueba de convergencia pasa. |
| **F5** Consola | §6.2 | Un ADMIN conecta, vincula, monitorea, rota y revoca sin soporte técnico. |
| **F6** Salida | Caos, carga, alertas, runbooks, reintentos automáticos de inciertas encendidos (contrato §10) | Una semana en staging con dos empresas reales en copia, sin divergencias sin explicar. |

---

## 11. Decisiones tomadas (10-dic-2026)

| # | Tema | Decisión | Dónde se aplica |
|---|---|---|---|
| 1 | Origen del stock web | Las bodegas que la empresa elige en FrontPOS (una o varias), con bodega de despacho y stock de seguridad opcional. | §3.3, A14 |
| 2 | Mora | El escalonado propuesto: aviso → restringida 7 días → suspendida → baja, con plazos configurables. El POS de mostrador conserva su corte actual. | §5.1 |
| 3 | Conflictos de edición | Comando con versión y fusión por campo. | §3.2 |
| 4 | Precio web | Configurable por conexión: precio POS, lista de precios o precio web propio por producto. | §3.7, A12 |
| 5 | Documento de la venta web | **Boleta 999** (no afecta, no va al SII) por defecto. El administrador puede cambiar en cualquier momento a **DTE**: boleta 39 o exenta 41 según corresponda, emitida por AlfozAPI en modo automático o manual. | §3.8, A13 |
| 7 | Retención de una tienda dada de baja | **3 meses** por defecto, configurable global y por empresa. La purga la ejecuta una persona al vencer. | §5.3, A15 |
| 6 | Quién edita el maestro desde la tienda | Los administradores y los usuarios con el permiso, siempre que la conexión lo permita. | §4.1, S11 |

**Supuestos que tomé al aplicar las decisiones** (corrígelos si no calzan):

- En el punto 2, «tu sugerencia» lo apliqué a la tienda. Para el mostrador no había hecho una recomendación, así que lo dejé como está hoy (§5.1).
- En el punto 4, con el modo «precio POS», editar el precio desde la tienda cambiaría también el precio del mostrador. Por eso pide un permiso extra, apagado por defecto (§3.7).
- En el punto 5, «según corresponda» lo resolví así: 41 si todos los productos de la venta son exentos, 39 si hay al menos uno afecto. El cambio de tipo vale hacia adelante y no convierte ventas anteriores. La factura (33) queda para una versión posterior.
- En el punto 7, la retención cuenta desde la `BAJA`, y el historial de ventas en AlfozAPI no se purga con la tienda (es contabilidad de la empresa).

**Sigue abierto, sin bloquear el inicio:**

- **Plazo legal de emisión en modo manual.** La bandeja necesita un límite de días para alertar antes de que una venta web quede sin boleta fuera de plazo. Hay que confirmarlo con quien lleve lo tributario.

---

## 12. Riesgos

| Riesgo | Mitigación |
|---|---|
| Las pruebas de AlfozAPI apuntan a una copia de producción, y un push a `main` despliega | F0, antes de cualquier código |
| Arreglar el stock atómico cambia el comportamiento del mostrador bajo carga | Se mantiene la regla «el mostrador puede quedar negativo»; el bloqueo solo afecta al orden. Se prueba con carga antes de desplegar. |
| Productos con lote, pesables o pack | Pesables fuera de la web en la v2; los packs se calculan por componentes; los lotes los asigna AlfozAPI al vender (FEFO existente). |
| Catálogos grandes en la vinculación inicial | Por lotes de 200 (contrato §5), en simulación primero y reanudable. |
| Relojes desincronizados rompen la ventana de firma | NTP verificado en el checklist de despliegue y alerta por rechazos `fuera_de_ventana`. |
| Una fuga de llave | Llave por empresa y dirección, permisos mínimos, revocación inmediata desde FrontPOS y runbook. |
| **Emitir documentos reales ante el SII durante las pruebas** | Las pruebas de emisión corren contra el ambiente de certificación del SII con una empresa de prueba, nunca con certificados ni CAF de producción. El ambiente de pruebas de AlfozAPI no puede tener acceso al certificado de ninguna empresa real (F0). |
| Ventas web con Boleta 999 que la empresa debía declarar | La 999 es la opción por defecto por decisión del negocio. FrontPOS advierte al elegirla, el cambio a DTE es de un clic y queda auditado; el informe mensual muestra cuántas ventas web salieron con 999. |
| Una boleta duplicada o una venta sin boleta | `UNIQUE (venta_id)` en la emisión, registro y emisión separados, bandeja con estados visibles y alerta por ventas pendientes antiguas. |
| Cambiar el modo de precio mueve muchos precios a la vez | Vista previa con el impacto antes de aplicar, auditoría del cambio y conciliación que confirma el resultado. |
