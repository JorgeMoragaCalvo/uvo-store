# Plan: una tienda que se adapta al rubro (vestuario, cosméticos, ferretería y otros)

Estado al 18-dic-2026: **Etapa 1 mergeada** (PR #166; lo que cambió respecto del plan, en §4.6) y **Etapas 2, 3 y 4 commiteadas**
(`5ed8d36`, §5.1.1; `e736226`, §5.2.1; `32d815a`, §5.3.1). De la **Etapa 5**, la guía de tallas (`3d56234`, §6.1.1) y la
elección del envío (`eefea14`, §6.3.1) están commiteadas. El rubro «Alimentos» (§5.3.1) y el día de entrega (§6.4.1) están
implementados en la rama `feature/template-by-category-05`, sin commitear. Responde a una pregunta del usuario: no es lo mismo un
e-commerce de ferretería que uno de cosméticos o de vestuario.

**Enfoque:** una sola plataforma que cada tienda configura según su rubro, no un e-commerce distinto por rubro. Lo común
(catálogo, carrito, pago, envíos, POS, panel) se comparte. Lo que cambia por rubro son piezas configurables: variantes,
marca, datos del producto, filtros y una plantilla inicial.

| Etapa | Qué entrega | A quién le sirve | Tamaño |
|---|---|---|---|
| 1. Variantes en el panel y en la tienda | Crear productos con talla, color o tono desde el panel; verlos y comprarlos bien en la tienda | Vestuario, calzado y cosméticos de inmediato. También a toda tienda con POS que agrupe variantes | Grande |
| 2. Marca y datos del producto | Marca y una lista de características (Material, Ingredientes, Voltaje…) | Los tres rubros | Mediana |
| 3. Filtros en la tienda | Filtrar por talla, color, marca y características | Los tres, sobre todo con catálogos grandes | Mediana |
| 4. Plantilla de rubro | La tienda nueva parte con los atributos, datos y textos de su rubro | Todas las tiendas nuevas | Pequeña a mediana |
| 5. Lo propio de cada rubro | Guía de tallas; elegir despacho o retiro; productos que solo se retiran. La venta por metro o kilo queda como diseño | Vestuario y ferretería. Elegir el envío, a todas | Pequeña (guía) y mediana (envío) |

## 1. Lo que hay hoy

Revisado en el código el 12-dic-2026.

### 1.1 Ya sirve para cualquier rubro

- Categorías con subcategorías (`categories.parent_id`).
- Productos simples o con variantes (`ProductType.SIMPLE` / `VARIABLE`). Cada variante tiene su SKU, precio, precio de
  comparación, stock, peso, medidas, foto y estado activo (`ProductVariation`).
- Atributos por tienda con valores ordenados (`sort_order`). Los atributos son de tres tipos: `SELECT` (lista), `BUTTON`
  (botones) y `SWATCH` (muestra de color, con `attribute_values.color_hex`).
- Carrito, órdenes y descuento de stock por variante (`useCartStore` con `type: 'variation'`,
  `OrderInventoryService.decrementVariation`).
- Envío por peso: tarifas por kilo y por tramos (`ShippingRate`).
- La imagen propia de cada tienda: logo, colores, secciones del home y beneficios.

### 1.2 Lo que falta

**El servidor ya maneja variantes, pero el panel no tiene pantalla para crearlas:**
- Existen `AdminAttributeController` (`/api/admin/attributes`, con valores, `colorHex` y `sortOrder`) y
  `AdminProductVariationController` (`/api/admin/products/{id}/variations`). Además, `AdminProductController` crea
  productos `variable`.
- Pero `frontend/src/admin/pages/products/ProductForm.tsx` siempre envía `productType = 'simple'` (línea 167). Del lado
  de las variantes, el panel solo tiene `PosVariantLinks`, que vincula variantes que ya existen con el POS.
- Consecuencia: **hoy una tienda no puede cargar por su cuenta un producto con tallas o colores.**
- Con POS también hacen falta. Según el contrato §4 (`PosCatalogOwnership.requireNotMapped`), la agrupación en
  variantes es de la tienda: se crean en el panel y cada una se vincula a su Producto del POS.

**A la API de variantes le faltan datos** (`VariationRequest` / `VariationCommand` solo traen valores, precio, stock
y SKU):
- **No se puede desactivar una variante.** Eliminar una variante con ventas responde «desactívala en lugar de
  eliminarla», pero no hay forma de desactivarla.
- **No se puede poner precio de comparación** (`compare_at_price`). La tienda ya lo muestra tachado
  (`ProductDetail.tsx`), pero nada lo escribe. Como la oferta del producto no se usa en productos con variantes
  (`ProductServiceImpl.checkSale`), **hoy no hay forma de poner en oferta un producto con variantes.**
- Tampoco se puede elegir la foto ni el peso de la variante.

**Faltan validaciones en `ProductVariationServiceImpl`:**
- No comprueba que el producto sea variable.
- Acepta dos variantes con la misma combinación.
- El SKU repetido llega hasta la base (`product_variations_store_id_sku_key`) y no se explica con un mensaje claro.
- Si un valor de atributo no existe o es de otra tienda, lo omite en silencio y la variante queda incompleta.
- `recalculateParentAggregate` suma el stock y toma el precio mínimo **también de las variantes inactivas**.
- `AttributeServiceImpl.deleteValue` no revisa si el valor está en uso.

**La tienda muestra las variantes solo como texto** (`frontend/src/pages/ProductDetail.tsx`):
- Pinta botones de texto para todos los atributos. No hay círculos de color: el DTO público (`ProductVariationDto`) trae
  `attributes` como nombre → valor, sin tipo ni `colorHex`.
- Ordena los valores según el orden en que aparecen las variantes, no por `sort_order`.
- No cambia la foto al elegir una variante, aunque cada variante tiene `image`.

**No hay marca ni datos del producto.** Solo `shortDescription` y `description`.

**La tienda filtra poco.** `Shop.tsx` y `GET /api/v1/products` filtran solo por categoría, precio, oferta, novedad y
stock. La búsqueda mira nombre, descripción y SKU del producto, pero no el SKU de las variantes.

**Las cantidades son enteras:** `products.stock`, `product_variations.stock` y `order_items.quantity`.

### 1.3 El POS

Según `docs/contrato-pos-ecommerce.md`, la descripción larga, las imágenes, las categorías y la visibilidad son de la
tienda: el POS no las envía y, si lo hace, la tienda las ignora. La marca, los datos del producto y los atributos quedan
del mismo lado, **sin cambiar el contrato**. La venta por metro o kilo sí lo cambia (§6.2).

## 2. Decisiones

**Tomadas:**
- Una sola plataforma configurable, no tiendas distintas por rubro.
- Orden por impacto: primero las variantes.
- Todo separado por tienda (`TenantContext`), con los permisos que ya existen: `products.view` y `products.manage`.
- Decisión 4 (14-dic): un producto simple **no** se convierte en uno con variantes. El tipo se elige solo al crear; para
  pasar a variantes se crea un producto nuevo y se desactiva el anterior.
- La línea de la orden lleva la variante (14-dic): se guarda como «Polera (Color: Rojo, Talla: M)», y así se ve en el
  panel y en los correos. Las órdenes anteriores no cambian.
- Decisión 3 (15-dic): la marca es **solo el nombre**, sin logo ni página propia. Se ve en la ficha y en las tarjetas, y su
  enlace filtra la tienda (`/shop?brand=nike`), adelantado de la Etapa 3. El buscador del panel también encuentra por marca
  y por SKU de variante.
- Etapa 3 (16-dic):
  - las características que filtran se eligen en una página propia del panel, **«Filtros»**, en el menú después de «Marcas»;
  - marca y atributos aparecen solos: no se encienden ni se apagan;
  - entrar a una categoría muestra también los productos de sus subcategorías activas;
  - el filtro «Tipo» (Simple / Con variaciones) sale de la tienda. La API lo sigue aceptando.
- Etapa 4 (16-dic):
  - decisión 1: los rubros son Vestuario, Calzado, Cosméticos, Ferretería y Otro;
  - decisión 2: la plantilla **no** crea categorías, porque una categoría activa se ve en el menú aunque esté vacía;
  - los beneficios los pone el comerciante con un botón y se publican al guardar. Al crear la tienda no se pone ninguno;
  - en Calzado el atributo es «Número», aparte de «Talla».
- Etapa 5 (17-dic):
  - decisión 5: la venta por metro o kilo **no** se hace por ahora. Mientras tanto, paquetes fijos («rollo de 10 m») como
    variantes, sin código;
  - decisión 6: la guía de tallas es una imagen con un texto opcional, va en la categoría, y la subcategoría sin guía usa la
    de su categoría padre;
  - el comprador elige cómo recibe su pedido, y un producto puede marcarse «solo retiro en tienda» (§6.3).

No quedan decisiones pendientes. La venta por metro o kilo se retoma cuando el equipo del POS confirme si vende por unidad de
medida (§6.2).

## 3. Orden de trabajo

Cada etapa es una rama y un PR propios. Cada uno se cierra con la suite completa en verde: backend, vitest, lint, E2E y
`OpenApiSpecTest` regenerado con `-Dopenapi.regenerate=true` cuando cambia la API.

1. Etapa 1 (§4).
2. Etapa 2 (§5.1).
3. Etapa 3 (§5.2).
4. Etapa 4 (§5.3).
5. Etapa 5 (§6), en dos partes: la guía de tallas (§6.1) y la elección del envío (§6.3).

## 4. Etapa 1: variantes en el panel y en la tienda

### 4.1 Servidor

**Datos nuevos de la variante:**
- `VariationRequest` y `VariationCommand` suman `active`, `compareAtPrice`, `image` y `weight`. La validación va con
  `@Valid`:
  - `price` es obligatorio y mayor que 0;
  - `stock`, si viene, es 0 o más;
  - `compareAtPrice` es nulo o mayor que `price`, la misma regla que la oferta del producto;
  - `image` debe ser una de las fotos del propio producto (`product_images`), no una URL libre.
- `PosCatalogOwnership.checkVariationUpdate` sigue protegiendo el SKU, el precio y el stock de una variante vinculada al
  POS. El precio de comparación, la foto, el peso y el estado activo son de la tienda y se pueden cambiar.

**Validaciones nuevas en `ProductVariationServiceImpl`:**
- El producto debe ser `VARIABLE`.
- Cada variante lleva exactamente un valor por cada atributo del producto. La primera variante fija cuáles son esos
  atributos.
- No se repite una combinación de valores dentro del producto.
- No se repite un SKU en la tienda, ni entre variantes ni con un producto simple. El mensaje es claro, como
  `requireFreeSku` de `ProductServiceImpl`.
- Un valor que no existe o es de otra tienda da error, en vez de omitirse.
- `recalculateParentAggregate` usa solo las variantes activas.

**Atributos (`AttributeServiceImpl`):**
- Si el slug viene vacío, se genera del nombre, con el mismo `slugify` de `ProductServiceImpl`.
- No se borra un valor en uso: «Este valor está en N variantes: quítalo de ellas primero».
- El tipo `SWATCH` exige `colorHex` en formato `#rrggbb`.

**Lo que recibe la tienda:**
- `ProductDto` suma `variantOptions`: los atributos del producto, cada uno con su nombre, slug, tipo y valores (texto,
  `colorHex` y orden).
  - Se arma solo con las variantes activas.
  - Va ordenado por el orden de los atributos y de los valores.
- `variations[].attributes` se mantiene, para no romper el carrito ni la compatibilidad.
- Regenerar `docs/api/openapi-public.json` y `openapi-admin.json`.

**Sin migración:** las columnas ya existen.

### 4.2 Panel

**`ProductForm.tsx`:**
- Al crear, se elige «Producto simple» o «Con variantes» (decisión 4: no se cambia después).
- Con variantes se ocultan el SKU, el precio, el stock y la oferta del producto. La oferta ya se oculta hoy con
  `isVariable`.
- Después de crear, el formulario lleva a la edición, donde aparece el editor de variantes.

**Nuevo `VariationsEditor.tsx`**, en la edición de un producto con variantes:
1. **Atributos del producto.** Eliges cuáles usa (por ejemplo, Talla y Color) y qué valores. Si falta un valor, se puede
   crear ahí mismo, sin ir a la página de atributos.
2. **«Generar combinaciones».** Crea las variantes que falten: S, M y L por Rojo y Azul dan 6. Todas parten con el
   mismo precio, que se pide una vez, y con stock 0.
3. **Tabla de variantes**, una fila por variante:

   | Columna | Detalle |
   |---|---|
   | Combinación | Por ejemplo «M / Rojo», con el círculo de color |
   | SKU | Con candado si la variante está vinculada al POS |
   | Precio | Con candado si está vinculada al POS |
   | Precio normal | Para la oferta: se muestra tachado en la tienda |
   | Stock | Con candado si está vinculada al POS |
   | Peso | Para el envío por peso |
   | Foto | Se elige de la galería del producto |
   | Activa | Interruptor |
   | Acciones | Guardar fila; eliminar si no tiene ventas, y si las tiene, solo desactivar |

4. Los candados y el vínculo con el POS siguen en `PosVariantLinks`, o se integran en la misma tabla.

**Nueva página «Atributos»** (`/admin/attributes`):
- Va en el menú junto a «Categorías» (`AdminLayout.tsx`) y en `router.tsx`.
- Permisos: `products.view` para ver y `products.manage` para editar.
- Para cada atributo: nombre, tipo (Lista, Botones o Color) y sus valores. Los valores se pueden ordenar, y en los de
  tipo Color se elige el color con un selector.
- `adminApi` suma `attributes.*` y `products.variations.create|update|delete`.

### 4.3 Tienda (`ProductDetail.tsx`)

- Usa `variantOptions` en vez de deducir los grupos desde las variantes.
- **Color (`SWATCH`):**
  - un círculo con el color;
  - nombre accesible («Color: Rojo»), `aria-pressed` y foco visible;
  - el nombre del valor elegido se muestra junto al título.
- **Botones (`BUTTON`):** como hoy.
- **Lista (`SELECT`):** una lista desplegable.
- **Sin stock:** un valor que no tiene stock con lo ya elegido se muestra tachado y no se puede elegir. Lo mismo para
  las combinaciones que no existen.
- **Foto:** al elegir una variante con foto, la galería la muestra.
- **Oferta:** el precio normal de la variante se ve tachado. La tienda ya lo hace; solo faltaba poder guardarlo.
- El carrito y la orden no cambian.

### 4.4 Pruebas

- **Backend:**
  - cada validación de §4.1;
  - aislamiento entre tiendas: no se pueden usar los atributos ni los valores de otra tienda;
  - candado del POS: precio de comparación, foto y estado activo editables; SKU, precio y stock no;
  - el precio y el stock del producto con variantes inactivas;
  - `variantOptions` ordenado y sin las variantes inactivas.
- **Vitest:**
  - `VariationsEditor`: generar combinaciones, guardar una fila, desactivar y candados;
  - página de atributos;
  - `ProductDetail`: círculos de color, valor sin stock tachado, cambio de foto y oferta.
- **E2E:**
  1. en el panel, crear el atributo Talla (S, M, L) y Color (Rojo, Azul);
  2. crear un producto con variantes y generar las combinaciones;
  3. poner stock y una oferta a «M / Rojo»;
  4. en la tienda, elegir «M / Rojo», ver el precio tachado y comprar con el doble de pasarela;
  5. en el panel, ver la orden con la variante y el stock descontado.
- **Accesibilidad:** la spec de axe (`accesibilidad.spec.ts`) incluye una ficha con colores.

### 4.5 Terminado cuando

Un comerciante crea, sin ayuda, un producto con talla y color desde el panel. Lo pone en oferta por variante, y un
cliente lo compra eligiendo con círculos de color. Las tiendas con POS siguen vinculando cada variante a su Producto del
POS.

### 4.6 Cómo quedó (14-dic-2026)

Lo que cambió respecto de §4.1 a §4.3 al implementarla:

- **Validaciones en el servicio, no con `@Valid`.** Van con `BusinessException` (400) y mensajes en español que el panel
  muestra tal cual; `@Valid` respondía «Uno o más campos son inválidos».
- **Qué significa un nulo al editar una variante.** SKU, precio, stock y `active` nulos conservan lo guardado: así una
  variante vinculada al POS no reenvía lo que es del POS. El precio normal, el peso y la foto nulos se borran.
- **La foto se elige por `imageId`**, una de las fotos del producto, y se guarda su ruta: la URL es la misma de la galería.
  Al quitar una foto de la galería, las variantes que la usaban quedan sin foto.
- **SKU automático.** Vacío al crear, se genera como `<SKU del padre>-<valores>` en mayúsculas (`VAR-K3J9Q2ZD-ROJO-M`),
  con `-2`, `-3`… si está ocupado. Un SKU no se repite entre productos y variantes, en ningún sentido (`SkuGuard`).
- **Precio y stock del padre solo con las variantes activas**, en los tres lugares que los calculan:
  `ProductVariationServiceImpl`, `ProductRepository.recalculateStockFromVariations` y `PosCatalogWriter`.
- **Orden de los atributos:** por nombre (Color antes que Talla), porque no tienen columna de orden. Los valores, por
  `sort_order`. Vive en `VariantOptions`, que usan la ficha y la línea de la orden.
- **Un valor en uso:** «El valor «Rojo» lo usan N variantes: no se puede eliminar. Si ya no lo vendes, desactiva esas
  variantes.»
- **Dos errores corregidos:**
  - cambiar los valores de una variante chocaba con `pva_var_attr_uniq`, porque Hibernate insertaba antes de borrar;
    ahora se actualizan en su lugar;
  - borrar un valor podía no borrarlo, por la cascada de la colección del atributo.
- **Panel:** «Generar combinaciones» tiene un tope de 100 y se detiene en el primer error, diciendo cuántas creó. El editor
  carga los vínculos con el POS y se los pasa a `PosVariantLinks`, así los candados cambian al vincular o desvincular.
- **Tienda: los valores se filtran en cascada.** Cada atributo se mira con lo elegido en los anteriores; al cambiar uno, lo
  elegido después que ya no combina se borra. Filtrar con todo lo elegido dejaba al comprador sin salida: con Rojo / M
  elegido, Azul salía tachado aunque existiera Azul / S. Un valor se marca «agotado» si existe sin stock, y «no
  disponible» si no hay variante activa con esa combinación. La foto cambia en cuanto lo elegido apunta a una sola (elegir
  Rojo ya muestra la foto roja). El precio normal solo se tacha si es mayor que el precio.

## 5. Etapas 2 a 4

### 5.1 Etapa 2: marca y datos del producto

**Migración** (el número libre siguiente; comentarios aptos para WIN1252):
- `brands`: `id`, `store_id`, `name`, `slug`, `created_at`, `updated_at`, con `UNIQUE (store_id, slug)`.
- `products.brand_id`: nulo, con FK a `brands`.
- `product_specs`: `id`, `store_id`, `product_id`, `name varchar(60)`, `value varchar(255)` y `sort_order`, con índice
  por (`store_id`, `name`, `value`).

**Panel:**
- En `ProductForm`, un selector de marca con «Crear marca…» (decisión 3).
- Una tarjeta «Datos del producto» con filas nombre/valor, que se pueden ordenar. Los nombres se autocompletan con los ya
  usados en la tienda y con los sugeridos por la plantilla del rubro (Etapa 4).
- Una lista de marcas para renombrar o eliminar. Una marca en uso no se elimina.

**Tienda:**
- La marca va bajo el nombre del producto, como enlace a `/shop?brand=<slug>`, que ya funciona en la Etapa 3.
- Una tabla «Características» (`<dl>`) en la ficha.
- La búsqueda incluye la marca, los valores de los datos y el SKU de las variantes.

**API:** `ProductDto` suma `brand` (`{ name, slug }`) y `specs` (`[{ name, value }]`).

**Terminado cuando:** un producto muestra su marca y sus características, y se encuentra buscando su marca o el SKU de
una variante.

#### 5.1.1 Cómo quedó (15-dic-2026)

Lo que cambió respecto de §5.1 al implementarla:

- **Migración `V41__brands_product_specs.sql`.** El valor de una característica llega a 2000 caracteres, no a 255: una lista
  de ingredientes no cabía. Por eso el índice es (`store_id`, `name`), sin el valor: PostgreSQL rechaza entradas de índice
  tan largas.
- **Las características viajan como un solo campo JSON** (`specs`) del formulario. Tomcat acepta 50 partes por formulario:
  con dos partes por fila, unas 15 características impedían guardar. Sin el campo se conservan; `[]` las borra.
- **Se llaman «Características» en el panel y en la tienda**, no «Datos del producto» en uno y «Características» en la otra.
- **Reglas:** nombre y valor obligatorios, hasta 30 por producto, sin repetir la misma pareja. Un nombre sí se repite con
  otro valor («Tipo de piel: Seca» y «Mixta»), pensando en los filtros de la Etapa 3; la ficha los agrupa.
- **La marca va sobre el nombre del producto**, no debajo. En la tarjeta es texto, sin enlace, para no sumar una parada de
  teclado por tarjeta.
- **`?brand=` acepta una sola marca.** La tienda muestra «Marca: Nike» con un botón para quitarla. Varias marcas, casillas
  y conteos quedan en la Etapa 3.
- **Renombrar una marca cambia su slug**, y con él su enlace.
- **Búsqueda:** la tienda suma marca, valor de las características y SKU de las variantes activas; el panel, marca y SKU de
  cualquier variante. La marca va con `LEFT JOIN`: sin él, los productos sin marca desaparecían de los resultados.
- **La purga de tiendas cerradas** (`CLAUDE.md`) borra también `brands`; las características caen con el producto.
- **Siguen igual:** el POS (una carga no toca marca ni características) y las tildes en la búsqueda («algodon» no
  encuentra «Algodón»).

### 5.2 Etapa 3: filtros en la tienda

**Servidor:**
- `GET /api/v1/products/facets?category=&search=` devuelve, para lo que se está viendo, tres listas con cuántos
  productos hay en cada opción:
  - las marcas;
  - los valores de cada atributo (de variantes activas);
  - los datos filtrables.
- `GET /api/v1/products` suma:
  - `brand` (varias separadas por coma; hoy acepta una sola, §5.1.1);
  - `attr` (repetible, `talla:m`);
  - `spec` (repetible, `material:algodon`).

  Dentro de un mismo filtro se combinan con «o»; entre filtros, con «y».
- **Datos filtrables:** una lista por tienda que se edita en el panel, por ejemplo Material o Tipo de piel. Así una
  característica libre, como «Modo de uso», no se vuelve un filtro.
- **Índices:**
  - `product_variation_attributes (store_id, attribute_value_id)`;
  - `product_specs`: la Etapa 2 dejó (`store_id`, `name`). Con valores de hasta 2000 caracteres, incluir el valor exige un
    índice por expresión, por ejemplo con sus primeros 100 caracteres;
  - `products (store_id, brand_id)`, ya creado en la Etapa 2.

**Tienda (`Shop.tsx`):**
- Una sección por filtro en el `aside` que ya existe: casillas, y círculos para los colores.
- Muestra los conteos y oculta las opciones en 0.
- Guarda el estado en la URL, con `searchParams` como hoy, y tiene un botón «Limpiar filtros».

**Terminado cuando:** en una tienda de ropa se filtra por «Talla M» y «Color Azul», y solo aparecen productos que tienen
esa combinación activa.

#### 5.2.1 Cómo quedó (16-dic-2026)

Lo que cambió respecto de §5.2 al implementarla:

- **Los valores van repetidos, no separados por coma:** `?brand=nike&brand=adidas&spec=material:algodon`. Un valor puede
  llevar coma («2,5 mm»). Los enlaces `?brand=nike` de la Etapa 2 siguen sirviendo. Hasta 50 opciones y 20 filtros distintos
  por petición; más, 400.
- **Migración `V42__shop_filters.sql`:**
  - `product_specs` suma `name_key` y `value_key`: el nombre y el valor sin tildes y en minúsculas (`SpecKeys`). Así
    «Algodón» y «algodon» son una opción, y el índice (`store_id`, `name_key`, `value_key`) no necesita una expresión;
  - un valor de más de 100 caracteres queda con `value_key` nulo: se lee en la ficha, pero no es opción;
  - `spec_filters`: las características que filtran, en orden. Hasta 10 por tienda;
  - índices en `product_variation_attributes (store_id, attribute_value_id)` y `product_variations (product_id)`.
- **Los conteos** (`GET /api/v1/products/facets`) reciben los mismos filtros que el listado. Cada filtro se cuenta con todos
  los demás aplicados, pero sin el propio: con «Nike» marcada se ve cuántos hay de «Adidas». Una opción marcada viene
  siempre, aunque quede en 0. Hasta 100 opciones por filtro.
- **La misma variante** debe cumplir todos los atributos elegidos, y además tener stock («Solo en stock») y estar rebajada
  («En oferta»). El listado y los conteos comparten esa regla (`StorefrontProductFilter`), y una prueba comprueba que cada
  conteo es igual al total del listado.
- **«Solo en stock» corregido:** dejaba pasar todo producto con variantes, aunque estuviera agotado.
- **En el celular**, el botón dice cuántos filtros hay y «Ver N productos» cierra los filtros y lleva a los resultados.
- **El filtro y el orden por precio usan el precio de la tarjeta:** en un producto simple con la oferta vigente, el de
  oferta. Antes usaban el normal: uno de $10.000 rebajado a $7.000 no salía al pedir «hasta $8.000», y aparecía entre los
  de $10.000.
- **Sigue igual:** la búsqueda distingue tildes («algodon» no encuentra «Algodón», pero el filtro sí los une).

**Mediciones** (16-dic, en local, con 5.000 productos, 20.000 variantes y 15.000 características en una transacción que se
deshace; meta: menos de 300 ms por petición):

| Filtros | Listado | Conteos |
|---|---|---|
| Ninguno | 21 ms | 118 ms |
| Categoría con subcategorías | 27 ms | 42 ms |
| Dos marcas | 19 ms | 40 ms |
| Talla | 33 ms | 103 ms |
| Talla y color | 30 ms | 72 ms |
| Una característica | 23 ms | 54 ms |
| Marca, talla, color, característica y stock | 19 ms | 79 ms |
| En stock y en oferta | 39 ms | 126 ms |
| Búsqueda de texto | 26 ms | 136 ms |
| Búsqueda y talla | 64 ms | 128 ms |

La primera medición daba hasta 53 segundos. Dos causas: las tablas recién cargadas no tenían estadísticas, y las
subconsultas repetían la tienda, con lo que PostgreSQL recorría por tienda en vez de por variante. Se quitó esa condición,
que ya exige el producto. Queda una recomendación de operación: **después de una carga masiva de productos, correr
`ANALYZE`** si la tienda responde lento. PostgreSQL lo hace solo, pero puede tardar unos minutos.

### 5.3 Etapa 4: plantilla de rubro

**Contenido**, en archivos versionados `src/main/resources/rubros/<rubro>.json` (decisión 1):

| Rubro | Atributos (y valores) | Datos sugeridos | Datos filtrables |
|---|---|---|---|
| Vestuario | Talla (XS, S, M, L, XL, XXL), Color (tipo color, con los colores básicos) | Material, Cuidados, Origen | Material |
| Calzado | Talla (35 a 45), Color | Material, Suela, Origen | Material |
| Cosméticos | Tono (tipo color, sin valores: los define la tienda), Contenido (botones) | Ingredientes, Modo de uso, Tipo de piel, Advertencias, Contenido neto | Tipo de piel |
| Ferretería | Medida, Largo (sin valores) | Material, Medidas, Peso, Voltaje, Potencia, Garantía | Material, Voltaje |
| Otro | Ninguno | Ninguno | Ninguno |

Cada plantilla trae además beneficios del home sugeridos, con las claves de `frontend/src/utils/benefitIcons.ts`. Si la
decisión 2 lo aprueba, trae también categorías sugeridas.

**Servidor:**
- Migración: `stores.business_type varchar(30)` con `CHECK` y valor por omisión `OTHER`.
- `StoreOnboardingRequest` suma `businessType`, opcional. Lo usan la API de plataforma (UvoPOS) y
  `/plataforma/nueva-tienda`. Hay que regenerar `docs/api/openapi-platform.json` y avisar al equipo del POS, aunque el
  campo es opcional.
- Un paso nuevo en `StoreOnboardingServiceImpl`, junto a `seedStoreName`, que siembra la plantilla.
- Sembrar es idempotente: solo agrega lo que falta, comparando por slug.

**Panel:** en Config. de tienda se ve el rubro, que se puede cambiar, y un botón «Agregar lo sugerido para mi rubro».
El botón agrega lo que falte y no borra nada.

**Terminado cuando:** una tienda nueva de vestuario parte con Talla y Color, y con los datos sugeridos al crear su
primer producto.

#### 5.3.1 Cómo quedó (17-dic-2026)

Lo que cambió respecto de §5.3 al implementarla:

- **Migración `V43__store_business_type.sql`:** solo `stores.business_type`. Las tiendas que ya existían quedan en «Otro».
- **Las características sugeridas no se guardan en la base:** salen de la plantilla del rubro
  (`GET /api/admin/products/spec-suggestions`). Corregir una plantilla llega a todas las tiendas.
- **En el formulario de producto son botones** («Sugeridas para tu rubro»), además de sugerirse al escribir: una lista que solo
  aparece al escribir no la ve quien carga su primer producto.
- **Las plantillas se leen y se validan al arrancar** (`BusinessTemplates`): con una mal escrita, el servidor no parte.
- **Los valores que faltan se intercalan:** con S, M y L, la talla queda XS, S, M, L, XL, XXL. Si la tienda los reordenó, van al
  final.
- **«Agregar lo sugerido» muestra antes qué va a crear.** Elegir el rubro se guarda solo y no toca el catálogo.
- **No cambia lo que existe:** un atributo con el mismo nombre y otro tipo conserva el suyo, y a uno de colores no se le agregan
  valores sin color. Los filtros respetan el tope de 10.
- **Un reintento del POS no escribe nada**, aunque traiga otro rubro, y la respuesta trae el que la tienda tiene.
- **En `/plataforma/nueva-tienda` el rubro es obligatorio y no viene elegido**; en la API es opcional.
- **Fuera de alcance:** varios rubros a la vez (se elige uno, se agrega lo suyo y se pasa al otro), eliminar un atributo con todos
  sus valores de una vez, y ver o cambiar el rubro desde la API de tiendas de la plataforma.
- **Rubro «Alimentos» (`FOOD`), agregado el 17-dic-2026** a raíz de la pregunta por una chocolatería, que ya podía abrir con
  «Otro». Sirve también a pastelería, café o miel. Atributos Tamaño y Sabor (botones, sin valores); características Ingredientes,
  Alérgenos, Peso neto, Conservación, Duración e Información nutricional; ninguna filtrable de partida. Migración
  `V46__store_business_type_food.sql` (amplía el `CHECK` de V43). Aviso para el POS: `businessType` acepta `FOOD`. Lo que la
  plataforma no hace para alimentos, con o sin rubro: cajas con sabores a elección, vencimiento y lotes, venta por gramo (§6.2) y
  un campo para los sellos «ALTO EN». El día de entrega se agregó después (§6.4).

## 6. Etapa 5: lo propio de cada rubro

### 6.1 Guía de tallas (vestuario y calzado)

Según la decisión 6:
- Propuesta: una imagen por categoría (`categories.size_guide_image`).
- En la ficha, un enlace «Guía de tallas» abre un diálogo. Se reutiliza el componente `Dialog` del proyecto.
- Es pequeña.

#### 6.1.1 Cómo quedó (17-dic-2026)

- **Migración `V44__category_size_guide.sql`:** `categories.size_guide_image` y `size_guide_text`. Un `CHECK` impide el texto sin
  imagen: el texto acompaña a la imagen.
- **Se hereda al leer, no se copia:** `SizeGuides` busca en la categoría y sube por sus padres hasta encontrar una. La más
  cercana va entera: su imagen no se mezcla con el texto de otra.
- **Una categoría padre inactiva también la presta:** sus subcategorías se siguen vendiendo.
- **`ProductDto.sizeGuide` solo viene en la ficha.** En los listados es `null`, para no sumar consultas por producto.
- **En el panel**, una categoría sin guía propia dice de cuál la hereda.
- **Fuera de alcance:** guía por producto o por marca, y guía como tabla editable.

### 6.2 Venta por metro, kilo o litro (ferretería y otros)

Es la más cara y depende del POS. Por eso queda **como diseño**:
- `products.unit`: `UNIT`, `METER`, `KILO` o `LITER`, más un paso mínimo (por ejemplo, 0,5).
- Cantidades decimales en el stock, el carrito, `order_items.quantity`, el descuento de stock y la reposición al
  cancelar.
- El contrato con el POS (`items[].quantity` es entero hoy) y la boleta, que debe mostrar la unidad.
- El peso para el envío, que pasa a ser por unidad.

**Antes de diseñarla en detalle** hay que confirmar con el equipo del POS si el POS ya vende por unidad de medida.
Mientras tanto, la alternativa sin código son paquetes fijos como variantes: «Cable 2,5 mm: rollo de 10 m / 25 m /
100 m».

### 6.3 Elegir el envío y productos «solo retiro»

El envío por peso ya existía. La idea inicial era solo un producto «solo retiro en tienda». Al revisarla apareció algo mayor,
que afecta a cualquier tienda: **el comprador no elegía cómo recibir su pedido.** El checkout cobraba la opción más barata sin
decir cuál. Con despacho a $3.990 y retiro gratis en la misma zona, todos los pedidos salían como retiro, y el panel no
mostraba el método.

#### 6.3.1 Cómo quedó (17-dic-2026)

- **Migración `V45__product_pickup_only.sql`:** `products.pickup_only`. El peso ya tenía columna (`products.weight`).
- **Una opción por método.** Si un método tiene varias tarifas que sirven, la más barata.
- **La que viene marcada es el despacho más barato**, y un retiro solo si no hay otra cosa: quien no toca nada recibe el pedido en
  su dirección. El envío gratis de la configuración general vale solo para esa.
- **Un producto «solo retiro» deja solo los retiros, para todo el pedido.** No se divide en dos.
- **El checkout nunca cambia el método en silencio.** Si el elegido ya no se ofrece, responde 409 y se vuelven a mostrar las
  opciones. La cotización del carrito sí es tolerante: aplica el marcado.
- **El pedido dice cómo se entrega** en el resumen, el seguimiento, los correos y el panel. Con retiro, los correos llevan la
  descripción del método: la dirección y el horario.
- **Tres problemas que ya existían y se corrigieron:**
  - quien volvía de la pasarela y corregía su dirección pagaba la orden con la dirección equivocada. Ahora la misma orden queda
    con el contacto, la dirección y las notas nuevas. Otra comuna u otro método hacen una orden nueva;
  - con «Envío habilitado» apagado se cobraba igual la tarifa de la zona, sin mostrarla en el resumen;
  - un producto simple no tenía dónde escribir su peso, así que las tarifas por peso no servían.
- **Para avisar al publicar:** una tienda con despacho pagado y retiro gratis en la misma zona cobraba $0 a todos. Desde esta
  versión, el despacho viene marcado y se cobra.
- **Límites que quedan:**
  - corregir el **correo** hace una orden nueva, porque las órdenes se buscan por cliente;
  - si la orden anterior ya había abierto una sesión de pago, no se cancela al cambiar de método o de comuna: la cierra la
    tarea de órdenes vencidas, igual que con un cambio de precio.
- **Fuera de alcance:** no pedir la dirección a quien retira, varias sucursales con stock propio, el correo «tu pedido está
  listo para retirar» y las tarifas por volumen.

### 6.4 Elegir el día de entrega o de retiro

Pedido del usuario el 17-dic-2026, a raíz de la chocolatería (§5.3.1): una torta o una caja para San Valentín se piden para un
día. Antes se escribía en las notas, sin validación. Decisiones del usuario: se activa **en cada método**, con un **calendario**
(días de la semana, preparación, hora de corte, días adelante y días cerrados), es **obligatorio** cuando el método lo pide, y el
panel lo **muestra y filtra**.

#### 6.4.1 Cómo quedó (18-dic-2026)

- **Migración `V47__delivery_date.sql`:**
  - en `shipping_methods`, `delivery_date_enabled`, `delivery_weekdays` (bits de lunes = 1 a domingo = 64; 63 = lunes a
    sábado), `delivery_lead_days`, `delivery_cutoff_time` y `delivery_window_days`, con un `CHECK` de rangos;
  - la tabla `delivery_closed_dates` (`store_id`, `closed_on`, única por tienda y día), incluida en la purga de tiendas cerradas;
  - `orders.delivery_date`, con un índice parcial por tienda y día para el filtro del panel.
- **Los días cerrados son de la tienda, no del método:** un feriado se cierra una vez. Se gestionan al pie de «Métodos de
  envío» (`/api/admin/shipping/closed-dates`; ver con `shipping.view`, cambiar con `shipping.manage`). No se auditan.
- **La preparación es en días corridos**, y la hora de corte suma un día. «Hoy» es el de Chile (`ReportZone`), no el de UTC.
- **La cotización trae los días** de cada opción que los pide (`shippingOptions[].deliveryDates`; `null` si no los pide).
- **El checkout lo valida en el servidor:** sin día, 400; con uno que ya no se ofrece (pasó el corte, se cerró), 409 y la
  tienda vuelve a cotizar; con un método que no lo pide, se ignora. Un método que lo pide y no tiene ningún día no se puede
  confirmar.
- **Cambiar el día al volver de la pasarela no hace otra orden:** es un dato del comprador, como las notas.
- **El día se ve** en el checkout (una lista, no un calendario), el seguimiento, los dos correos, el detalle y la lista de
  órdenes, que además se filtra por día.
- **Un cliente de la API que no conoce los campos nuevos no borra nada:** en el formulario del método, lo que no viene no
  cambia, y la hora de corte vacía la quita.
- **Fuera de alcance:** franjas horarias, cupos por día (un máximo de pedidos), días cerrados por método, un aviso al comprador
  cuando se cierra un día que ya eligió, y elegir el día en una tienda con el envío apagado.

## 7. Riesgos y cuidados

- **POS:**
  - en un producto con variantes, cada variante se vincula por separado, y su SKU, precio y stock siguen siendo del POS;
  - un producto simple vinculado al POS no puede tener variantes (`requireNotMapped`);
  - el editor de variantes debe respetar las dos reglas y explicarlas.
- **API pública:** `variantOptions`, `brand`, `specs` y los filtros son campos y parámetros nuevos. No se quita nada,
  así que la tienda y otros consumidores siguen funcionando.
- **Rendimiento de los filtros:** medido con 5.000 productos al cerrar la Etapa 3 (§5.2.1). Un catálogo bastante más grande
  se vuelve a medir.
- **Datos existentes:** los productos actuales siguen como simples y sin marca. Nada cambia hasta que el comerciante los
  edite.
