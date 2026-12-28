# Guía de uso de UvoStore

Esta guía describe el panel tal como está hoy en `uvo-store` (actualizada el 18 de diciembre de 2026): las
pantallas de `frontend/src/admin` y lo que hace el backend detrás de ellas. Al final hay una lista de
limitaciones que conviene conocer antes de abrir una tienda (sección 14) y un paso a paso para cada rubro
(sección 15).

**Quién hace qué**
- **Operador de UvoPOS:** crea la tienda y la suspende, reactiva o cierra. Hoy esto se hace con la API de plataforma; solo el alta tiene pantalla.
- **Dueño de la tienda:** configura la tienda, carga el catálogo y atiende los pedidos desde el panel (`/admin`).
- **Equipo del dueño:** usa el panel con los permisos de su rol.

---

## 1. Alta de la tienda (operador)

1. Entra a `/plataforma/nueva-tienda`. Solo responde desde la red privada; desde fuera devuelve «no accesible desde esta red».
2. Completa:
   - **API key de plataforma.**
   - **Nick (subdominio interno):** en minúsculas, por ejemplo `tiendadejuan`. Define la dirección `tiendadejuan.<dominio de la plataforma>`.
   - **Dominio propio:** opcional, por ejemplo `tiendadejuan.cl`.
   - **Nombre de la tienda.**
   - **Rubro:** Vestuario, Calzado, Cosméticos, Ferretería, Alimentos u Otro. La tienda parte con los atributos y filtros de su rubro
     (ver «Rubro de la tienda», en la sección 5). Con «Otro» parte vacía. El cliente lo puede cambiar después.
   - **Nombre del cliente** y **correo del cliente**.
3. Pulsa **Crear tienda**. La pantalla muestra la dirección de la tienda y la del panel. El cliente recibe un
   correo de invitación para elegir su contraseña; el operador nunca la conoce.
4. **Dominio propio:** mientras el operador no lo marque como verificado, la tienda y los correos usan el
   subdominio de la plataforma. La verificación es una marca manual (`PUT /api/platform/stores/{id}/domain/verified`)
   que se pone después de comprobar el DNS por fuera.

## 2. Primer ingreso al panel

1. Abre el enlace del correo de invitación (`/admin/aceptar-invitacion`), elige la contraseña y confírmala.
2. Desde entonces entras por `https://<tu tienda>/admin/login`.
3. Si olvidas la contraseña, usa **¿Olvidaste tu contraseña?** en el login. Si la invitación venció o no
   llegó, también sirve ese camino, o el operador puede reenviar el acceso del dueño.

El menú lateral muestra solo las secciones que permite tu rol. Si entras por URL a una sección sin permiso, el
panel dice «No tienes permiso para ver esta sección».

**La sesión**
- Dura 8 horas. Al vencer, el panel vuelve al login con el aviso «Tu sesión expiró. Vuelve a iniciar sesión.»
- **Salir** cierra tu sesión en todos los equipos donde hayas entrado, no solo en el actual.

## 3. Orden recomendado para dejar la tienda lista

| Paso | Dónde                                        | Para qué                                              |
|------|----------------------------------------------|-------------------------------------------------------|
| 1    | Config. general → General, Moneda, Checkout  | Datos de contacto, impuesto y reglas de compra        |
| 2    | Config. de tienda                            | **Rubro**, logo, colores, inicio, SEO e **información legal** |
| 3    | Categorías                                   | Para poder clasificar los productos                   |
| 4    | Productos                                    | El catálogo                                           |
| 5    | Zonas, métodos y tarifas de envío            | **Sin esto no se puede comprar con despacho**         |
| 6    | Pasarelas de pago                            | Cobrar: transferencia bancaria y pasarelas en línea   |
| 7    | Banners y cupones                            | Opcional                                              |
| 8    | Compra de prueba                             | Revisar el flujo completo antes de anunciar la tienda |

Los pasos 2 a 4 cambian según lo que vendes: la sección 15 los explica uno por uno para cada rubro, con un producto de ejemplo.

**Desde un celular:**
- El menú se abre con el botón **☰**, arriba a la izquierda. Desliza la lista para llegar a las últimas secciones, como
  **Config. de tienda** y **Config. general**.
- Las variantes de un producto se ven como fichas, una debajo de otra, en vez de una tabla. Donde esta guía dice «fila», es la
  ficha de esa variante.

## 4. Configuración general (`Config. general`)

Todo se guarda con **Guardar cambios**, al pie de la página, sin importar en qué pestaña estés.

- **General:**
  - **Nombre**, **correo** y **teléfono** de la tienda.
  - **Correo de notificaciones:** adonde llegan los avisos de pedidos.
- **Moneda:**
  - Solo CLP.
  - **Tasa de impuesto (%):** 19 por defecto.
  - **Los precios ya incluyen impuesto:** actívalo si los precios que cargas son con IVA, que es lo habitual
    en Chile. Si está apagado, el impuesto se suma en el carrito.
- **Envío:**
  - **Envío habilitado:** con el interruptor encendido, solo pueden comprar las direcciones que alguna zona
    cubre, y el comprador elige cómo recibir su pedido (sección 7). Si lo apagas, el checkout no pregunta por la
    entrega, no cobra envío y no exige cobertura, aunque tengas zonas y tarifas.
  - **Envío gratis habilitado** y **Monto mínimo para envío gratis:** desde ese monto de productos no se cobra la
    opción que viene marcada en el checkout, que es el despacho más barato. Las demás, como un despacho exprés,
    cobran su tarifa. La tienda lo anuncia en el encabezado («Envío gratis sobre $X»). El monto se compara antes
    de aplicar cupones. No da cobertura: una dirección que ninguna zona cubre sigue sin poder comprar.
  - **Costo de envío por defecto:** hoy no se usa (ver la sección 14).
- **Checkout:**
  - permitir la compra como invitado;
  - teléfono obligatorio;
  - empresa o razón social obligatoria.
- **Stripe:** **Stripe habilitado**, **Public key** y **Secret key**. Para activarlo hacen falta las dos
  claves, y que la plataforma ofrezca Stripe: si no, el interruptor aparece bloqueado con el motivo.
- **POS:** ver la sección 12.
- **SEO** y **Redes:** meta título, descripción y keywords; enlaces a Facebook, Instagram y X.

Las claves secretas nunca se muestran. El campo dice «Configurado» o «No configurado», y si lo dejas en blanco se conserva la clave guardada.

## 5. Apariencia de la tienda (`Config. de tienda` y `Banners`)

### Rubro de la tienda

El rubro le dice al panel qué sugerirte. No limita nada: puedes vender lo que quieras.

| Rubro | Atributos, y cómo se eligen | Características que sugiere en el producto | Filtros | Beneficios que sugiere |
|---|---|---|---|---|
| Vestuario | Talla (botones, XS a XXL) y Color (círculos, 13 colores) | Material, Cuidados, Origen | Material | Despacho a domicilio, Cambios de talla, Compra segura, Te ayudamos a elegir |
| Calzado | Número (botones, 35 a 45) y Color (círculos, 13 colores) | Material, Suela, Origen | Material | Despacho a domicilio, Cambios de número, Compra segura, Te ayudamos a elegir |
| Cosméticos | Tono (círculos) y Contenido (botones), sin valores: los agregas tú | Ingredientes, Modo de uso, Tipo de piel, Advertencias, Contenido neto | Tipo de piel | Despacho a domicilio, Productos originales, Compra segura, Asesoría |
| Ferretería | Medida y Largo (listas), sin valores: los agregas tú | Material, Medidas, Peso, Voltaje, Potencia, Garantía | Material, Voltaje | Despacho a domicilio, Retiro en tienda, Compra segura, Asesoría técnica |
| Alimentos | Tamaño y Sabor (botones), sin valores: los agregas tú | Ingredientes, Alérgenos, Peso neto, Conservación, Duración, Información nutricional | Ninguno | Despacho a domicilio, Retiro en tienda, Listo para regalar, Compra segura |
| Otro | Ninguno | Ninguna | Ninguno | Ninguno |

**Qué hacer después con cada uno:** la sección 15 tiene los pasos de cada rubro, con un producto de ejemplo.

Si el operador eligió el rubro al crear la tienda, los atributos y filtros ya están puestos. Para elegirlo o cambiarlo:

1. En el menú, pulsa **Config. de tienda**.
2. En la tarjeta **Rubro**, abre **Rubro de la tienda** y elige uno. Aparece el aviso «Rubro guardado: Vestuario». Se guarda
   al elegirlo, sin **Guardar cambios**, y no borra ni agrega nada.
3. Pulsa **Agregar lo sugerido**. Se abre una ventana con lo que se va a crear, por ejemplo «Talla: XS XL XXL». Solo muestra lo
   que te falta.
4. Pulsa **Agregar**. Con **Cancelar**, nada cambia.
5. La tarjeta dice «Tu tienda ya tiene todo lo sugerido para Vestuario». Revísalo en **Atributos** y en **Filtros**.

- Lo que ya tienes no se borra, no se renombra ni cambia de tipo. Los valores que faltan entran en su lugar: con S, M y L, la
  talla queda XS, S, M, L, XL, XXL. Si tú cambiaste el orden, van al final.
- Si eliminas algo sugerido, o apagas uno de sus filtros, la tarjeta lo vuelve a ofrecer, pero no se agrega solo. Si lo
  renombras, el panel lo reconoce y no lo ofrece de nuevo.
- **Vendes de dos rubros**, por ejemplo ropa y zapatos: elige Vestuario, pulsa **Agregar lo sugerido**, después elige Calzado
  y repítelo. Las características sugeridas al crear un producto son las del rubro que quede elegido.
- Cambiar el rubro requiere `settings.manage`; agregar lo sugerido, `products.manage`.

### Config. de tienda

- **Identidad:**
  - nombre y descripción;
  - **logo** y **favicon:** se sube un archivo nuevo para reemplazarlos. El favicon es el ícono que se ve en la
    pestaña del navegador; si no subes uno, la tienda muestra un ícono genérico. Antes de guardar, el logo elegido se
    ve a la altura del encabezado y el favicon a 32 px. **Quitar** los descarta.
- **Colores de marca:** primario, secundario, acento y oscuro. Si aparece «Contraste bajo» bajo un color, hay
  textos de la tienda que cuestan leer con él, por ejemplo el texto blanco de los botones sobre el primario.
  Puedes guardarlo igual, pero conviene un tono más oscuro hasta que el aviso desaparezca.
- **Secciones del home:** cada una se enciende o apaga. Las de categorías y productos llevan título y **Cantidad a mostrar**:
  - **Banner principal:** muestra los banners activos.
  - **Categorías.**
  - **Productos nuevos:** usa además **Días como nuevo**, que es cuántos días se considera nuevo un producto.
  - **Destacados:** muestra los productos marcados como «Destacado».
  - **Ofertas:** los productos con una oferta vigente (sección 6, «Oferta»).
  - **Banda de beneficios.**
- **Beneficios (4):**
  - Cada uno tiene ícono, que se elige de una lista, título y descripción. Sin título no aparece en la tienda.
  - Ejemplo: «Camión (envíos)» · «Despacho a todo Chile» · «En 2 a 5 días hábiles».
  - **Usar los sugeridos** llena los que están vacíos con los de tu rubro; con «Otro» no aparece. Son promesas a tus
    compradores: cambia o vacía los que tu tienda no cumpla antes de pulsar **Guardar cambios**. Hasta entonces no se publican.
- **Contacto y redes:**
  - correo, teléfono y WhatsApp;
  - Facebook, Instagram, X y TikTok: en cada red escribe tu usuario (`@tienda`) o pega el enlace de tu perfil.
- **Información legal:**
  - **Razón social**, **RUT** y **Domicilio** del vendedor. Se muestran en las cuatro páginas legales y en el
    pie de la tienda. **Complétalos antes de publicar:** la ley exige que el comprador pueda identificar al vendedor.
  - El RUT se puede escribir con o sin puntos; si el dígito verificador no corresponde, no se guarda.
  - **Excluir el derecho a retracto:** apagado, la política de devoluciones ofrece retracto de 10 días desde que
    el comprador recibe el producto. Encendido, dice expresamente que la tienda no lo ofrece. Consúltalo con tu
    asesoría legal antes de cambiarlo.
- **SEO.**

**Páginas legales.** Términos y condiciones, privacidad, envíos y devoluciones (enlazadas en el pie) toman de la
configuración lo que cambia entre tiendas:
- **Todas:** el bloque «Responsable y contacto», con la información legal, el correo y el teléfono de contacto.
- **Envíos:** las regiones de tus zonas activas; los métodos que el checkout puede ofrecer, con su descripción
  y sus días hábiles (un método sin tarifas activas no aparece); y el envío gratis, si está encendido en
  Config. general. Con «Envío habilitado» apagado, solo dice que el envío se coordina con la tienda.
- **Devoluciones y términos:** el retracto según el interruptor de arriba, y si los precios incluyen IVA.
- **Privacidad:** las pasarelas de pago que tengas activas.

El resto del texto es igual para todas las tiendas y no se edita desde el panel (ver la sección 14).

**Banners** (`Banners → Nuevo`)
- **Imagen de escritorio:** obligatoria.
- **Imagen mobile:** opcional. Se muestra en pantallas de menos de 640 px de ancho, como los celulares. Si no
  la subes, el celular muestra la de escritorio recortada a los costados.
- Antes de guardar ves cada imagen elegida recortada como en la tienda: 16:7 la de escritorio y 4:3 la mobile. **Quitar**
  la descarta.
- **Contenido:** título, subtítulo y descripción.
- **Botones:** hasta dos, cada uno con texto y enlace. Pueden abrir en una pestaña nueva.
- **Estilo:**
  - posición del texto: izquierda, centro o derecha;
  - color del texto: claro u oscuro;
  - color y opacidad del velo, de 0 a 100: sube la opacidad si el texto no se lee sobre la foto.
- **Orden** y **Activo.**

### Imágenes recomendadas
Cada campo de imagen del panel muestra debajo su medida recomendada, y el botón «?» de al lado da los consejos.

En productos, banners, categorías, el logo, el favicon y el avatar, la foto elegida se ve antes de guardar, con la
forma que tendrá en la tienda, y **Quitar** la descarta. Si su formato no se acepta, se avisa debajo.

| Imagen | Cómo se ve en la tienda | Medida | Formato | Peso |
|---|---|---|---|---|
| Producto (destacada y galería) | Cuadrada y recortada al centro | 1200×1200 px (mínimo 800×800) | WebP o JPG | Hasta 200 KB |
| Categoría | Círculo de 64 px en la portada | 300×300 px | WebP o JPG | Hasta 50 KB |
| Guía de tallas | Entera, en una ventana de la ficha; unos 350 px de ancho en el celular | 1200 px de ancho | PNG o WebP | Hasta 150 KB |
| Banner (escritorio) | Todo el ancho, en proporción 16:7 | 1920×840 px | WebP o JPG | Hasta 300 KB |
| Banner (mobile) | Celulares, en proporción 4:3 | 1080×810 px | WebP o JPG | Hasta 200 KB |
| Logo | 36 px de alto en el encabezado | 108 px de alto, hasta unos 430 px de ancho | PNG con fondo transparente | Hasta 30 KB |
| Favicon | Pestaña del navegador, a 16 o 32 px | 512×512 px | PNG | Hasta 30 KB |

- **Formatos aceptados:** JPG, PNG, GIF y WebP, de hasta 10 MB por archivo y 25 MB por guardado. Si te pasas, el panel te
  dice cuánto pesan y no guarda nada: guarda con menos fotos y agrega las demás después. Las fotos HEIC del iPhone no se
  aceptan: expórtalas a JPG.
- **El peso importa:** la tienda no achica ni comprime las imágenes, así que cada cliente descarga el archivo tal
  como lo subes. Para bajarlo, exporta en WebP con calidad 75–80, por ejemplo con squoosh.app.
- **Producto:** deja el producto centrado y con margen, sobre fondo blanco o claro.
- **Banner:** sin imagen mobile, el celular muestra solo la franja central de la de escritorio (unos 1120 de los
  1920 px), así que deja ahí lo importante. No pongas texto dentro de la imagen: usa Título, Descripción y Botón.
- **Favicon:** usa una letra o un símbolo simple, no el logo completo.
- **Guía de tallas:** usa letra grande y pocas columnas, para que se lea en el celular.

## 6. Catálogo

### Categorías (`Categorías → Nueva`)
- **Nombre** y **descripción.**
- **Categoría padre:** pone la categoría dentro de otra, como subcategoría.
  - Ejemplo: «Labiales» con padre «Maquillaje».
  - Si es una categoría principal, deja «Sin categoría padre».
  - Una categoría no puede quedar dentro de sí misma ni de una de sus subcategorías.
  - Al entrar a la categoría padre, el comprador ve también los productos de sus subcategorías activas.
  - Por ahora la tienda muestra solo las categorías principales en el menú, el pie de página, la portada y el filtro
    de la Tienda. A una subcategoría se llega con su enlace directo.
  - Una categoría que tiene subcategorías vigentes no se puede eliminar (ver «Desactivar, eliminar o descontinuar»).
- **Orden:** define en qué lugar aparece la categoría en la tienda.
  - El número más bajo va primero.
  - Ejemplo: Maquillaje = 1, Cuidado facial = 2, Perfumes = 3.
  - Si dos tienen el mismo número, se ordenan alfabéticamente.
  - Importa porque el menú superior muestra solo las 5 primeras, el pie de página las 6 primeras y la portada la
    cantidad que fijes en «Config. de tienda → Secciones del home».
  - Solo cuenta para las categorías principales.
- En el formulario, el botón **«?»** junto a «Categoría padre» y «Orden» muestra esta misma explicación.
- **Imagen** y **Activa.** Antes de guardar, la imagen elegida se ve en círculo, como en la portada. **Quitar** la
  descarta.
- **Guía de tallas:** ver la sección siguiente.

### Guía de tallas

Es una imagen con las medidas de cada talla. En la ficha del producto aparece el botón **Guía de tallas**, sobre los colores
y las tallas, y el comprador la abre sin salir de la página.

**Subirla**
1. En `Categorías`, pulsa el lápiz de la categoría, por ejemplo «Mujer».
2. Baja hasta la tarjeta **Guía de tallas**.
3. En **Imagen de la guía**, elige el archivo. Debajo aparece entera: revisa que sea la correcta. Si no, pulsa **Quitar**
   y elige otra.
4. En **Indicaciones (opcional)**, escribe lo que ayude a elegir: «Si estás entre dos tallas, elige la mayor». Escribe
   también las medidas: quien usa un lector de pantalla no puede leer la imagen.
5. Pulsa **Guardar**.

**A qué productos les sirve**
- A los de esa categoría y a los de sus subcategorías. Una guía en «Mujer» cubre «Poleras» y «Vestidos».
- Una subcategoría con guía propia usa la suya. Mientras no tenga, su formulario dice de qué categoría la toma.
- Un producto sin categoría no muestra guía.

**Quitarla:** en la misma tarjeta, pulsa **Quitar guía**. Se borran la imagen y las indicaciones en el momento, sin
pulsar Guardar.

### Crear un producto (`Productos → Nuevo`)

1. **Información general:**
   - **Tipo de producto:** «Producto simple» (un precio y un stock) o «Con variantes» (tallas, colores u otras
     opciones, cada una con su precio y su stock). Se elige solo al crear y no se cambia después: para pasar un
     producto simple a variantes, crea uno nuevo con variantes y desactiva el anterior. Ver «Productos con variantes
     y atributos», más abajo.
   - **Nombre:** obligatorio.
   - **Descripción corta:** el resumen que aparece cerca del precio.
   - **Descripción.**
   - **Categoría.**
   - **Marca:** opcional. Si no está en la lista, créala ahí mismo con **Crear marca**. Ver «Marca y
     características», más abajo.
2. **Características:** opcional. Los datos que el comprador lee en la ficha, como «Material: Algodón». Ver «Marca y
   características», más abajo.
3. **Precio e inventario** (en un producto con variantes este bloque no tiene campos: el SKU, el precio y el
   stock van en cada variante):
   - **SKU:** tu código interno; también sirve para buscar el producto.
   - **Precio:** en pesos, sin decimales, en la misma base que definiste en «Los precios ya incluyen
     impuesto».
   - **Stock:** el comprador ve cuántas unidades hay: la ficha dice «333 disponibles»; con 5 unidades o menos,
     «¡Últimas N unidades!»; sin unidades, «Agotado», y no deja comprarlo.
   - **Gestionar stock:** si está encendido, la tienda descuenta las unidades vendidas y no deja comprar más de
     las que hay. Apágalo solo para productos sin inventario, como servicios o productos a pedido: la tienda los
     muestra siempre «Disponible», la lista de productos dice «Sin gestión» en la columna Stock, y no cuentan en
     la tarjeta «Bajo stock» del Dashboard.
4. **Oferta:**
   - **En oferta:** enciéndelo para cobrar el precio de oferta.
   - **Precio de oferta:** tiene que ser mayor que 0 y menor que el precio normal. Al lado se ve el descuento en %.
   - **Desde / Hasta:** opcionales, en tu hora local. Sin fechas, la oferta rige mientras esté encendida.
   - Mientras la oferta rige, la tienda cobra el precio de oferta, muestra el normal tachado y el producto sale
     en la sección «Ofertas». Fuera de las fechas se cobra el precio normal y el producto no sale en «Ofertas».
   - Si apagas «En oferta», el precio y las fechas quedan guardados para volver a encenderla.
   - Si el precio de oferta no es menor que el normal, o «Hasta» es anterior a «Desde», no se guarda y se avisa
     por qué.
   - **Productos con variantes:** la tarjeta no aplica. Cada variante se rebaja con su «Precio normal» (el precio
     tachado) en la tabla de variantes, y el producto sale en «Ofertas» si alguna variante activa tiene uno mayor
     que su precio.
5. **Despacho:**
   - **Solo retiro en tienda:** enciéndelo si el producto no se puede despachar. Quien lo lleve retira **todo** su pedido
     en la tienda, también lo que sí se despacha. Necesitas un método de retiro con tarifa (sección 7): si no tienes
     ninguno, el formulario avisa que nadie podrá comprarlo.
   - **Peso (kg):** lo usan las tarifas «Por peso» y los límites de peso. Vacío cuenta como 0 kg. En un producto con
     variantes, el peso va en cada variante.
6. **Visibilidad:**
   - **Activo:** si lo apagas, el producto deja de verse en la tienda.
   - **Destacado:** lo muestra en la sección «Destacados» del inicio.
7. **Imágenes:**
   - **Imagen destacada:** la que se ve en el listado y en la ficha.
   - **Galería:** puedes elegir varias a la vez. Si vuelves a elegir, las nuevas se suman a las que ya elegiste.
   - Antes de guardar ves una miniatura de cada foto elegida, cuadrada y recortada como en la tienda. Cada una tiene
     **Quitar** para descartarla. Si una foto no es JPG, PNG, GIF ni WebP (por ejemplo, HEIC del iPhone), se avisa
     debajo: la tienda no la acepta.
   - Al editar, cada foto guardada tiene **Quitar**. Si quitas la destacada, otra toma su lugar.
8. Pulsa **Guardar**. Un producto con variantes se abre de nuevo para que le agregues las variantes.

**Lista de productos**
- Busca por nombre, SKU, marca o SKU de una variante. La marca se ve bajo el nombre del producto.
- Filtra por estado: **Todos**, **Activos**, **Inactivos** o **Descontinuados**.
- Activa o desactiva un producto sin entrar a editarlo.
- Elimina productos. Los que tienen historial se descontinúan en lugar de borrarse (ver más abajo).

**Si la tienda está conectada a UvoPOS**
- Algunos campos aparecen bloqueados con la nota «Lo gestiona UvoPOS»: suelen ser nombre, precio, stock y
  SKU. Se cambian en el POS y llegan solos a la tienda.
- Las imágenes, la descripción corta, la categoría, la marca, las características, el peso, «Solo retiro en tienda» y la
  visibilidad se siguen editando en la tienda. Una actualización del POS no los cambia.

### Marca y características

La **marca** dice quién fabrica el producto (Nike, Bosch). Las **características** son datos que el comprador lee: Material,
Voltaje, Ingredientes. Lo que el comprador **elige**, como la talla o el color, no va aquí: va en las variantes.

**Ponerle marca a un producto**
1. En el menú, pulsa **Productos**.
2. En la fila del producto, pulsa el lápiz (**Editar**).
3. Busca el campo **Marca**, bajo **Categoría**, y ábrelo.
4. Elige la marca. Si no está en la lista:
   1. cierra la lista y pulsa **Crear marca**, al lado;
   2. escribe el nombre en **Nombre de la marca**;
   3. pulsa **Crear**. La marca queda elegida.
5. Pulsa **Guardar**, al final de la página. Hasta entonces el producto no cambia.

Para quitarla, elige **Sin marca** en el mismo campo y pulsa **Guardar**.

**Agregar características**
1. En la edición del producto, busca la tarjeta **Características**.
2. Pulsa **Agregar característica**. Si tu tienda tiene rubro, también puedes pulsar una de **Sugeridas para tu rubro**, por
   ejemplo **Material**: el nombre ya viene puesto, y sigues en el paso 4.
3. En **Característica 1** escribe el nombre, por ejemplo `Material`. Mientras escribes, aparecen los nombres que ya usaste
   en otros productos: elígelos para no tener «Material» y «Materiales» a la vez.
4. En **Valor 1** escribe el dato, por ejemplo `Algodón`. Puede tener varias líneas, como una lista de ingredientes.
5. Repite desde el paso 2 por cada dato.
6. Con las flechas **Subir** y **Bajar** de cada fila fija el orden en que las verá el comprador. Con el basurero, quita una.
7. Pulsa **Guardar**.

- Hasta 30 características por producto, con nombres de hasta 60 caracteres y valores de hasta 2000.
- Un nombre puede repetirse con otro valor («Tipo de piel: Seca» y «Tipo de piel: Mixta»): la ficha los muestra juntos.
- Una fila vacía se ignora. Si falta el nombre o el valor, el panel avisa cuál y no guarda.

**Administrar las marcas (`Marcas`)**
- La lista dice cuántos productos tiene cada una, contando los descontinuados.
- **Nueva marca** crea una; el lápiz la renombra. El cambio se ve en todos sus productos.
- Al renombrarla también cambia su dirección en la tienda (`/shop?brand=nike`): un enlace que hayas compartido con el nombre
  anterior deja de encontrar productos.
- El basurero la elimina, solo si ningún producto la usa. El aviso dice cuántos la usan, también los descontinuados:
  primero quítala de esos productos. Uno descontinuado no se edita: en **Productos**, filtra por **Descontinuados**,
  pulsa **Restaurar**, quítale la marca y elimínalo otra vez.
- Ver la página requiere `products.view`; cambiar algo, `products.manage`.

**Lo que ve el comprador**
- La marca, sobre el nombre del producto, en las tarjetas y en la ficha. En la ficha es un enlace: al pulsarlo se ven
  todos los productos de esa marca, con la etiqueta «Marca: Nike» y una **×** para quitar el filtro.
- Las características, en la ficha, después de la descripción.
- El buscador de la tienda encuentra un producto por su nombre, descripción, SKU, marca, características y el SKU de
  cualquiera de sus variantes activas. Las tildes cuentan: «algodon» no encuentra «Algodón».

### Filtros de la tienda (`Filtros`)

En la **Tienda**, el comprador puede marcar marcas, tallas, colores y características para encontrar lo que busca. La marca
y los atributos de las variantes (Talla, Color) aparecen solos. Las características, como Material, las eliges tú.

**Mostrar una característica como filtro**
1. Agrégala primero a tus productos (ver «Marca y características»). Las que puso el rubro ya vienen encendidas: aparecen en
   la tienda cuando algún producto las tenga.
2. En el menú, pulsa **Filtros**. Hay una fila por característica, con cuántos **Productos** la tienen y cuántos **Valores
   distintos** suma.
3. En la fila que quieras, enciende **Mostrar como filtro**. Aparece un aviso: «Material» ahora es un filtro de la tienda.
   Se guarda al momento: no hay botón Guardar.
4. Repite con las demás. Las encendidas suben al principio de la lista.
5. Con las flechas **Subir** y **Bajar** fija el orden en que las verá el comprador.

Para dejar de mostrar una, apaga su interruptor. La característica sigue en la ficha de los productos.

- **Cuáles encender:** las que se repiten entre productos, como Material, Tipo de piel o Voltaje. Un texto propio de cada
  producto, como Modo de uso, no ayuda a filtrar.
- Hasta 10 características como filtro.
- Un valor de más de 100 caracteres no es una opción. Si todos son así, como una lista de ingredientes, el interruptor queda
  bloqueado y la fila lo explica.
- «Algodón», «algodon» y «ALGODÓN» cuentan como el mismo valor. «Algodón» y «Algodón orgánico», no: escribe los valores
  siempre igual.
- Ver la página requiere `products.view`; cambiar algo, `products.manage`.

**Lo que ve el comprador en la Tienda**
- Una casilla por opción, con cuántos productos tiene: «Algodón (12)». Los colores llevan su círculo. Las opciones sin
  productos no se muestran, y si hay más de 8 aparece **Ver las N**.
- Si marca dos opciones del mismo filtro, ve los productos de ambas: Nike y Adidas. Si marca opciones de filtros distintos,
  ve los que cumplen todo.
- «Talla: M» con «Color: Azul» muestra solo los productos que tienen **esa combinación** en una variante activa. Si además
  marca **Solo en stock**, esa misma variante debe tener unidades.
- El filtro de precio y el orden por precio usan el que se ve en la tarjeta. Un producto de $10.000 en oferta a $7.000 sale
  al pedir hasta $8.000 y se ordena como uno de $7.000, solo mientras la oferta rige.
- Sobre los productos hay una etiqueta por cada filtro, con una **×** para quitarlo, y la cantidad de productos que quedan.
  **Limpiar filtros** los quita todos.
- En el celular, el botón **Filtros** los abre y dice cuántos hay puestos: «Filtros (2)». Al final, **Ver 12 productos**
  los cierra y lleva a los resultados.
- Los filtros quedan en la dirección de la página: puedes copiarla y compartir, por ejemplo, «poleras azules talla M».

### Productos con variantes y atributos

Sirven cuando un mismo producto se vende en varias opciones: una polera en tallas S, M y L y en colores Rojo y Azul,
un labial en varios tonos o un tornillo en varias medidas. Cada combinación (por ejemplo, Rojo / M) es una
**variante**, con su propio SKU, precio, stock, peso y foto.

**1. Crea los atributos (`Atributos`)**
- Con un rubro elegido, los más comunes ya están o se agregan con un botón (sección 5, «Rubro de la tienda»).
- Un atributo es la opción que elige el comprador: Talla, Color, Tono, Medida. Cada uno tiene sus **valores**: S, M y
  L; Rojo y Azul.
- **Nuevo atributo:** nombre y cómo se elige en la tienda:
  - **Botones:** para pocos valores cortos, como tallas;
  - **Color:** círculos de color en la ficha. Cada valor lleva su color, que eliges con el selector;
  - **Lista:** una lista desplegable, para muchos valores (por ejemplo, medidas).
- **Agregar valor:** escribe el valor (y su color, en un atributo Color) y pulsa «Agregar valor».
- Las flechas **subir** y **bajar** fijan el orden de los valores en la tienda (S, M, L y no L, M, S).
- Al **editar** un valor, las variantes que lo usan cambian solas.
- Un valor que usa alguna variante no se puede eliminar: el aviso dice cuántas lo usan. Si ya no lo vendes, desactiva
  esas variantes. Un atributo solo se elimina sin valores.
- Ver la página requiere `products.view`; cambiar algo, `products.manage`.

**2. Crea el producto con variantes**
- En `Productos → Nuevo`, elige **«Con variantes»**, completa nombre, descripción, categoría y fotos, y pulsa
  **Guardar**. El producto se abre de nuevo, con la sección **Variantes** al final.

**3. Elige los valores y genera las combinaciones**
- Marca los valores que vendes de cada atributo. Si falta uno, agrégalo ahí mismo con «Nuevo valor de…».
- Escribe el **precio de las variantes nuevas** y pulsa **Generar N combinaciones**. Se crean solo las que faltan,
  con stock 0 y un SKU automático (el del producto más los valores, como `VAR-K3J9Q2ZD-ROJO-M`). Máximo 100 por
  producto.
- Si una falla, se detiene y el aviso dice cuántas alcanzó a crear y por qué.
- Todas las variantes de un producto usan los mismos atributos. Una vez creadas, no puedes agregar ni quitar
  atributos (por ejemplo, sumar Material): solo valores nuevos. Para cambiar los atributos, elimina las variantes.

**4. Ajusta cada variante en la tabla**
- **SKU, Precio, Stock** y **Peso (kg):** el peso se usa en las tarifas de envío «Por peso».
- **Precio normal:** llénalo solo si la variante está rebajada; la tienda lo muestra tachado junto al precio. Tiene
  que ser mayor que el precio.
- **Foto:** una de las fotos del producto, numeradas en el orden de la tarjeta **Imágenes**. Al elegir esa variante en la
  tienda, la ficha muestra su foto. Si quitas la foto de la galería, la variante queda sin foto.
- **Activa:** una variante inactiva no se vende ni aparece en la tienda.
- **Guardar** se habilita cuando cambias algo en la fila. **Eliminar** pide confirmación; una variante con ventas no se
  elimina: desactívala.
- El precio que muestra la tienda antes de elegir es el de la variante activa más barata, y el stock del producto es la
  suma de sus variantes activas.

**Vender por metro, kilo o litro**
- La tienda vende unidades enteras: no se puede pedir 2,5 m. Vende medidas fijas, cada una como una variante.
- Ejemplo: el producto «Cable 2,5 mm» con el atributo «Largo» y los valores «Rollo de 10 m», «Rollo de 25 m» y «Rollo de
  100 m». Cada rollo tiene su precio y su stock.

**Lo que ve el comprador**
- Elige cada opción con botones, círculos de color o una lista, según el tipo del atributo.
- Un valor sin stock se ve tachado y dice «agotado»; uno que no existe con lo ya elegido dice «no disponible». No se
  pueden elegir.
- El carrito muestra la variante elegida, y en la orden y los correos el producto aparece con ella: «Polera (Color:
  Rojo, Talla: M)».

**Con UvoPOS conectado**
- En el POS cada variante es un producto aparte. El producto con variantes se crea en el panel, como arriba, y cada
  variante se vincula a su Producto del POS en **Variantes en UvoPOS**, debajo de la tabla, con el id del Producto
  del POS.
- Una variante vinculada tiene el SKU, el precio y el stock bloqueados («los gestiona UvoPOS»). El precio normal, el
  peso, la foto y si está activa se siguen editando en la tienda.
- Una variante sin vincular aparece en la tienda pero no se puede comprar, igual que un producto que no viene del POS
  (sección 12). Para eliminar una variante vinculada, primero desvincúlala.

### Desactivar, eliminar o descontinuar

- **Desactivar** (el interruptor «Activo»): oculta el producto o la categoría de la tienda por un tiempo. Sigue en
  la lista del panel y lo vuelves a activar cuando quieras.
- **Eliminar** (el ícono de basurero): el panel decide si lo borra o lo descontinúa, y el aviso dice cuál de las dos
  hizo.
  - **Un producto** que nunca se vendió y no está vinculado a UvoPOS se borra para siempre, con sus imágenes.
  - **Un producto** que aparece en alguna orden, o que viene de UvoPOS, se **descontinúa**: deja de verse en la
    tienda y en la lista del panel, pero conserva sus ventas, sus reportes, su SKU y su vínculo con el POS.
  - **Una categoría vacía** se borra para siempre.
  - **Una categoría** que solo tiene productos o subcategorías descontinuados se descontinúa. Los reportes siguen
    mostrando su nombre.
  - **Una categoría** con productos o subcategorías vigentes, aunque estén inactivos, no se puede eliminar. El aviso
    dice cuántos quedan: muévelos a otra categoría o elimínalos primero.
- **Descontinuado** no es lo mismo que inactivo:
  - no se edita ni se activa; primero hay que restaurarlo;
  - su SKU sigue ocupado: si creas otro producto con ese SKU, el panel te sugiere restaurar el descontinuado o usar
    otro SKU. Un producto nuevo con el mismo nombre sí se puede crear;
  - el nombre de una categoría descontinuada también sigue ocupado: el panel te sugiere restaurarla o usar otro;
  - una categoría descontinuada no aparece en los selectores de categoría, y no recibe productos nuevos, tampoco
    desde UvoPOS (el producto llega sin categoría).
- **Restaurar:**
  - **Productos:** en `Productos`, elige el filtro **Descontinuados** y pulsa **Restaurar**.
  - **Categorías:** en `Categorías`, pulsa **Ver descontinuadas** y luego **Restaurar**.
  - Vuelve a la lista **inactivo**: revísalo y actívalo cuando esté listo.
  - Si su categoría (o, para una categoría, su categoría padre) también está descontinuada, el aviso te pide
    restaurar esa primero.

## 7. Envíos

El costo del despacho **sale de las tarifas**, salvo cuando aplica el envío gratis de Config. general. Una
dirección que ninguna zona cubre no puede comprar: el checkout dice «No hay envío disponible para la dirección
seleccionada». Se configura en tres pasos.

1. **Zonas** (`Zonas de envío → Nueva`): qué lugares cubres. Las regiones y comunas se eligen de la lista oficial de Chile, no se escriben.
   - **Regiones:** activa las regiones que cubre la zona.
   - **Comunas:** cada región elegida viene con **Toda la región** activado. Si lo apagas, aparece la lista de
     sus comunas, con un buscador, para marcar solo las que quieras.
   - **Zonas mezcladas:** en una misma región puedes tener una zona de región entera y otras solo con algunas
     comunas. Cada comuna elegida paga la tarifa de su zona, y el resto de la región paga la de la región
     entera. La zona más específica gana siempre, sin importar el orden.
   - **Orden:** solo desempata entre dos zonas del mismo tipo que cubren la misma comuna.
   - **Zonas antiguas:** si una zona se escribió a mano antes de la lista y tiene algo que no se reconoce, la
     lista de zonas la marca con **Revisar**. Lo no reconocido no cubre ni cobra; edita la zona y elige su
     equivalente.
   - En el checkout, el comprador elige siempre región y comuna, entre las que cubren tus zonas.
2. **Métodos** (`Métodos de envío → Nuevo`): cómo entregas.
   - Nombre, **código** (un identificador corto, como `courier-rm`) y descripción.
   - Tipo: Courier, Retiro en tienda o Personalizado.
   - **En un retiro, escribe en la descripción la dirección y el horario.** Es lo que lee el comprador en el checkout, en
     el seguimiento del pedido y en su correo.
   - Días mínimo y máximo de entrega: se muestran al comprador. Con 0 en el máximo dice «el mismo día».
   - **Cotizar automáticamente con un transportista:** hoy no hay ningún transportista habilitado, así que se trabaja con tarifas propias.
3. **Tarifas** (`Tarifas de envío → Nueva`): cuánto cobra cada método en cada zona.
   - **Método** y **zona.**
   - **Tipo:**
     - **Monto fijo.**
     - **Por peso:** costo base más costo por kg adicional.
     - **Monto fijo (por precio).**
     - **Gratis.**
   - **Condiciones:** compra mínima y máxima, peso mínimo y máximo, y **Envío gratis desde**, que es el monto a partir del cual esa tarifa no cobra.

Si a una dirección le sirven varias tarifas **del mismo método**, se usa la más barata.

**Cómo elige el comprador**
- En el paso «Pago» del checkout ve **¿Cómo quieres recibirlo?**, con una opción por método: su nombre, su costo, su plazo
  y su descripción. Al cambiar de opción cambia el total.
- **Viene marcado el despacho más barato.** El retiro viene marcado solo si no hay otra opción.
- Con una sola opción no hay que elegir: el checkout dice cuál es.
- **El retiro también necesita una tarifa en la zona de quien compra.** Si solo tiene tarifa en «RM centro», quien vive en
  Valparaíso no lo ve, aunque quisiera ir a buscarlo.
- Si el pedido lleva un producto **Solo retiro en tienda**, quedan solo los retiros. Si no hay ninguno para su comuna, el
  checkout lo explica y no deja confirmar.
- El método elegido queda en el detalle de la orden, en el correo y en el seguimiento.

**Día de entrega o de retiro**

Sirve para lo que se prepara para un día: una torta de cumpleaños, flores, una caja para San Valentín. Se activa en cada método,
en la tarjeta **Día de entrega** (o **Día de retiro**) del método:
- **El comprador elige el día:** con esto encendido, el checkout le muestra una lista de días debajo de ese método, y no se puede
  confirmar sin elegir uno.
- **Días en que entregas:** los días de la semana en que trabajas. Viene de lunes a sábado.
- **Días de preparación:** días corridos desde la compra. Con 1, lo comprado hoy se puede pedir desde mañana; con 0, para hoy
  mismo.
- **Hora de corte (opcional):** hora de Chile. Desde esa hora, la preparación se cuenta desde mañana: con 1 día de preparación y
  corte a las 14:00, lo comprado a las 15:00 se puede pedir desde pasado mañana.
- **Días adelante:** hasta cuántos días desde hoy se puede elegir (de 1 a 180). Viene en 30.

**Días sin entregas ni retiros** (al pie de `Métodos de envío`): feriados y vacaciones. Se agregan una vez y valen para todos
los métodos que piden el día. Un día cerrado deja de ofrecerse enseguida; las órdenes que ya lo habían elegido no cambian:
búscalas con el filtro por día de la lista de órdenes y avísales a esos compradores.

El día elegido queda en el detalle de la orden, en la lista de órdenes, en los dos correos y en el seguimiento. Si al confirmar
ese día ya no se ofrece (pasó la hora de corte, o lo cerraste), el checkout se lo dice al comprador y le muestra los días de
ahora.

**Envío gratis: dos formas**
- **Para toda la tienda:** Config. general → Envío gratis, con un monto mínimo. Además, se anuncia en el encabezado de la tienda.
- **Solo para una tarifa:** «Envío gratis desde» en esa tarifa. Sirve, por ejemplo, para regalar el despacho en Santiago desde $30.000 y en regiones desde $60.000.

**Ejemplo**
- Zona «RM centro» con las comunas Santiago, Providencia y Ñuñoa.
- Método «Despacho a domicilio», con 1 a 3 días.
- Tarifa de monto fijo de $3.990, con envío gratis desde $40.000.
- Un segundo método, «Retiro en tienda», con una tarifa **Gratis** en la misma zona.
- El comprador de Providencia ve marcado el despacho de $3.990. Si elige el retiro, paga $0 de envío.

## 8. Pagos

| Medio                      | Dónde se activa          | Qué necesita                                                                                                            |
|----------------------------|--------------------------|-------------------------------------------------------------------------------------------------------------------------|
| **Transferencia bancaria** | Pasarelas de pago        | Titular, RUT, banco o institución (se elige de la lista; si no está, «Otro» y escribes el nombre), tipo y número de cuenta, el correo donde recibes los comprobantes y el **plazo para pagar** (de 1 a 168 horas; 48 por defecto) |
| **Stripe (tarjeta)**       | Config. general → Stripe | La clave pública y la secreta de tu cuenta de Stripe                                                                    |
| **Webpay Plus**            | Pasarelas de pago        | El **código de comercio hijo** que Transbank te asignó bajo el Mall de la plataforma. El Mall lo configura el operador. Sin el código no se deja activar. |
| **MercadoPago**            | Pasarelas de pago        | El Access Token, la Public Key y el **secreto de webhook** de tu cuenta. Sin el secreto no se deja activar.             |

Cada medio aparece en el checkout solo cuando está **Habilitado** y guardado. Si no activas ninguno, el checkout
avisa que la tienda todavía no tiene medios de pago y no deja confirmar.

**Webpay, paso a paso:** `docs/guia-conexion-webpay.md` explica lo que hace el operador de la plataforma (el Mall en
el servidor) y lo que hace cada comercio (su código hijo y una compra de prueba).

**Qué pasarelas puedes activar lo decide la plataforma.** Una pasarela que la plataforma no ofrece (porque no está
homologada para salir) aparece con el interruptor bloqueado y el motivo. Si la tenías activada de antes, no se ofrece
en el checkout; los pagos ya hechos se siguen confirmando y se pueden reembolsar.

**Transferencia bancaria**
- El comprador ve tus datos al elegirla en el checkout, y otra vez en la confirmación y en el correo «Recibimos tu
  pedido», con el monto exacto, el número de pedido como referencia y la **fecha límite** para pagar.
- La orden queda **pendiente de pago**. Cuando ves el dinero en tu banco, abre la orden y pon el estado de pago en
  PAID: eso envía la confirmación de compra y, si hay POS, la venta. Hazlo solo con el abono a la vista en tu cuenta,
  con el monto y la referencia correctos: un comprobante por correo no es el dinero. Solo pueden hacerlo los roles
  con el permiso de gestionar órdenes (`orders.manage`).
- **Conciliación bancaria:** una vez al día, compara los abonos de tu cartola con la pestaña **Pendientes** del panel.
  Un abono que no calza con ninguna orden (monto distinto, sin referencia) se aclara con el comprador antes de marcar
  nada.
- Si nadie la marca pagada antes del plazo, la tienda la **cancela sola**, devuelve el stock y el cupón, y el pago
  queda en FAILED. Si el dinero llega después, devuélvelo por tu banco o crea una orden nueva con el comprador.
- Un cambio de los datos bancarios queda en la auditoría con el valor anterior y el nuevo.

Los reembolsos se hacen desde cada orden. Un reembolso por pasarela puede quedar «Pendiente» si la pasarela no
responde; en una transferencia el dinero se devuelve por tu banco y se anota en el panel. Ver «Reembolsos» en la
sección 10.

## 9. Cupones (`Cupones → Nuevo`)

- **Código:** se guarda en mayúsculas, por ejemplo `BIENVENIDA10`.
- Nombre y descripción, para uso interno.
- **Tipo:**
  - **Porcentaje,** con un **descuento máximo** opcional que pone tope a lo que descuenta. Se calcula sobre el
    precio **sin IVA**, aunque tus precios lo incluyan: el 10 % de un producto de $11.900 con IVA incluido descuenta $1.000, no $1.190.
  - **Monto fijo.**
- El IVA se calcula después del cupón, sobre lo que el comprador de verdad paga.
- **Compra mínima.**
- **Vigencia:** desde y hasta.
- **Límites:** usos totales y usos por cliente.
- **Activo.**

## 10. Operación diaria

### Órdenes (`Órdenes`)

En la lista puedes buscar por número de orden o por cliente, y filtrar con las pestañas **Todas**, **Pendientes**,
**Pagadas**, **En proceso**, **Enviadas**, **Canceladas** y **Sin stock**. Con **Día de entrega o retiro** ves solo los
pedidos de ese día, por ejemplo para armar los de mañana; la columna **Entrega** muestra el día de cada uno. En el detalle de
una orden:

- **Productos y totales:** subtotal, descuento, envío y total. Si tus precios incluyen IVA, el impuesto no se
  suma: bajo el total aparece **«IVA incluido: $X»**. Si no lo incluyen, aparece la línea «Impuesto».
- **Entrega:** el método que eligió el comprador y, si el método lo pide, el día. Si es un retiro, dice que no lo despaches y
  la dirección se llama «Dirección del comprador». Una orden sin método es de cuando el envío estaba apagado.
- **Datos del cliente.**
- **Botones rápidos:**
  - **Marcar en proceso**, **Marcar enviada** y **Marcar entregada**;
  - **Cancelar orden.**
- **Estado de la orden:** PENDING, PROCESSING, SHIPPED, DELIVERED, CANCELLED o REFUNDED.
  - Cuando se confirma el pago, la orden pasa sola a PROCESSING («En proceso»).
  - PAID aparece en la lista, pero no se usa: elegirlo da error, porque lo pagado se cambia en el estado de pago.
  - REFUNDED no se elige a mano: se llega reembolsando todo el saldo.
- **Estado de pago:** PENDING, PAID, FAILED o REFUNDED.
  - Marcar el pago como PAID es lo que dispara el correo de compra confirmada y, si hay integración con
    UvoPOS, el envío de la venta al POS.
  - Un pago no vuelve a PENDING a mano.
- **Seguimiento:** escribe el número del courier y pulsa **Guardar**.
- **Para enviar hace falta el pago:** «Marcar enviada», «Marcar entregada» y «Guardar» del seguimiento solo
  funcionan con el pago en PAID y sin productos faltantes (ver «Cobrada sin stock» más abajo).

**Flujo típico**
- **Pago en línea:** pago confirmado (la orden queda En proceso) → Enviada, con el número de seguimiento →
  Entregada.
- **Transferencia bancaria:** PENDING → ves el abono en tu banco → pago PAID (la orden queda En proceso) → Enviada
  → Entregada.

**Vencimiento.** Cada hora, la tienda cancela sola las órdenes con el pago pendiente que pasaron su plazo: 24 horas
las de pasarela, y las de transferencia el plazo que configuraste, que es el que se le dijo al comprador. El pago
queda en FAILED, y el stock y el cupón vuelven.

**Dos órdenes de la misma compra.** Si el comprador vuelve de la pasarela sin pagar y elige otro medio de pago, se crea
otra orden con ese medio. La anterior sigue pendiente por si la estaba pagando, y se cancela sola al pasar su plazo.
Despacha solo la que esté pagada.

### Cancelar una orden

**Cancelar orden** se ejecuta con un clic, sin pedir confirmación. La orden pasa a CANCELLED, y el stock y el cupón
se devuelven.
- **Orden ya pagada:** cancelar **no devuelve el dinero**. El pago sigue en PAID; reembolsa desde la tarjeta
  «Reembolsos».
- **Orden con pago pendiente:** el pago pasa a FAILED. Si después la pasarela confirma el cobro, la orden no
  revive: hay que devolver ese dinero desde el panel de la pasarela (ver la sección 14, punto 8).

### Reembolsos

La tarjeta **Reembolsos** del detalle de la orden aparece solo para roles con el permiso de reembolsar
(`orders.refund`), y solo se puede usar en órdenes pagadas.

**Lo que muestra**
- **Devuelto** y **Por devolver.** Si hay reembolsos sin confirmar, agrega «Incluye $X sin confirmar.»
- Cada reembolso, con su tipo, motivo, referencia y una insignia de estado:
  - **Hecho:** la pasarela lo confirmó.
  - **Rechazado:** la pasarela lo rechazó. Aparece tachado y no cuenta en lo devuelto.
  - **Pendiente:** no se sabe si la pasarela lo hizo (ver abajo).

**Cómo reembolsar**
- **Monto (vacío = todo el saldo)** y **Motivo**, y luego:
  - **Reembolsar:** devuelve el dinero por la pasarela de la orden. Se ejecuta sin pedir confirmación.
  - **Registrar reembolso hecho en la pasarela:** si devolviste el dinero por fuera del panel. El motivo es obligatorio.
- **Transferencia bancaria:** no hay pasarela que devuelva el dinero. Transfiérelo de vuelta desde tu banco y anótalo
  con «Registrar reembolso hecho en la pasarela», con el número de operación del banco en el motivo.
- Si el reembolso cubre todo el saldo, la orden y el pago pasan a REFUNDED, y se devuelven el stock y el cupón.

**Lo que pasa según la pasarela**
- **Aprueba:** el reembolso queda «Hecho».
- **Rechaza:** queda «Rechazado» y el monto vuelve a estar disponible para otro intento.
- **No responde o se corta la conexión:** queda **«Pendiente»**, porque el dinero pudo haber salido o no. El
  monto queda reservado, y mientras haya un pendiente la orden no acepta otro reembolso.

**Cómo cerrar un reembolso pendiente**
1. **Recarga la página de la orden.** El aviso de error aparece al momento, pero la fila «Pendiente» con sus
   botones aparece recién al recargar.
2. Revisa en el panel de la pasarela si la devolución se hizo.
3. En la fila del reembolso:
   - **Sí se hizo:** escribe la **Referencia de la pasarela** y una **Nota** con lo que viste. El reembolso queda
     «Hecho» y, si no queda saldo, la orden pasa a REFUNDED.
   - **No se hizo:** escribe solo la **Nota**. El monto vuelve a estar disponible.
4. Ninguna de las dos mueve dinero: solo registra lo que pasó en la pasarela. La nota queda en el historial y en la auditoría.

**No uses «Registrar reembolso hecho en la pasarela» para cerrar un pendiente:** contaría el mismo dinero dos
veces.

### Cobrada sin stock

Puede pasar que dos compradores paguen la última unidad, o que el stock baje en el POS mientras alguien paga. La tienda conserva el pago y marca la orden.

**Dónde se ve**
- En el Dashboard, la tarjeta **«Órdenes sin stock»**.
- En Órdenes, la pestaña **Sin stock** y una insignia «Sin stock» en la orden y en cada producto que faltó.
- En el detalle, la tarjeta **«Cobrada sin stock»**, que dice qué productos faltaron.

**Qué queda bloqueado:** enviar, entregar y guardar el seguimiento. «Marcar en proceso» sigue disponible.

**Las tres salidas**
- **Reintentar descuento:** cuando repongas el stock. Si alcanza, la orden se puede despachar; si no, dice
  «Todavía falta stock para algunas líneas».
- **Liberar bloqueo:** si lo resolviste de otra forma, por ejemplo consiguiendo el producto por fuera. Exige una
  **Nota**, no descuenta stock y queda registrado.
- **Reembolsar:** si no vas a conseguir el producto, desde la tarjeta «Reembolsos».

Las dos primeras piden el permiso de gestionar órdenes.

### Clientes (`Clientes`)
- La lista de clientes.
- En el detalle: el historial de compras y las direcciones. Puedes marcar una dirección como predeterminada o eliminarla.

### Reportes (`Reportes`)
- Elige el rango de fechas **Desde** y **Hasta**.
- Hay pestañas de ventas, productos y medios de pago.

### Dashboard
- Es la portada del panel, con un resumen de la actividad. Lo ven todos los roles.
- Las tarjetas **«Órdenes sin stock»** y **«Envíos fallidos»** muestran lo que necesita que alguien lo revise.
- **«Bajo stock»** cuenta los productos que conviene reponer: los simples con 1 a 5 unidades y los productos con
  variantes que tienen alguna variante activa con 1 a 5 unidades. Cada producto suma una vez, aunque tenga varias
  variantes en ese rango. Los productos sin «Gestionar stock» no cuentan.

## 11. Envíos fallidos (`Envíos fallidos`)

Algunas cosas salen de la tienda después de cada venta y se reintentan solas si fallan:
- **Venta al POS**, si la tienda está conectada a UvoPOS;
- **Correo de pedido recibido**;
- **Correo de confirmación de pago**;
- **Correo de invitación a crear cuenta**.

Cuando un envío se rechaza de forma definitiva, o sigue fallando después de 48 horas de reintentos, aparece en
esta página. Si no hay ninguno, dice «No hay envíos fallidos.»

**Permisos:** ver la página pide ver órdenes. Reintentar o marcar resuelto pide gestionar órdenes.

**Lo que muestra cada fila:** el tipo de envío, la orden (con enlace), el error, los intentos y el último intento. Puede llevar una de estas insignias:
- **Pudo haber llegado:** una venta al POS cuyo resultado no se sabe. El POS pudo haberla registrado.
- **Anterior al outbox:** una venta de antes del sistema actual de envíos. No se puede reintentar.

**Cómo resolverlo:** pulsa **Revisar**, escribe una **Nota** con lo que revisaste y elige:
- **Reintentar:** el envío vuelve a la cola y sale en la próxima pasada.
- **Marcar resuelta:** se cierra sin reenviar. Úsalo si lo resolviste por fuera, por ejemplo si la venta ya está
  en el POS o le avisaste al comprador por otro medio.

Las dos quedan anotadas en el historial de la orden y en la auditoría.

**Antes de reintentar una venta «Pudo haber llegado», búscala en el POS.** Si ya está, reenviarla puede emitir un
segundo documento tributario: márcala resuelta. Para reintentarla, el panel pide marcar la casilla «Revisé en el
POS que la venta no está».

**Lo que no aparece aquí:** los envíos que la tienda omite a propósito. Por ejemplo, el correo cuando la plataforma
no tiene configurado el servidor de correo, o la venta al POS cuando la integración está apagada.

## 12. Equipo y UvoPOS

### Usuarios (`Usuarios → Nuevo`)
- Datos: nombre, correo, teléfono, **rol**, notas y avatar. Antes de guardar, el avatar elegido se ve en círculo.
  **Quitar** lo descarta.
- **Enviar invitación:** viene activado. La persona recibe un correo y elige su propia contraseña. Si lo apagas, tienes que escribir tú la contraseña.
- **Activo:** si lo apagas, la persona ya no puede entrar al panel.

### Roles (`Roles → Nuevo`)
- Se le da un nombre y se marcan los permisos, agrupados por sección. El formulario muestra el nombre técnico
  de cada permiso, por ejemplo `orders.view` o `orders.refund`.
- En cada sección, `.view` permite consultar y `.manage` permite crear y editar.
- Reembolsar tiene su propio permiso: `orders.refund`.
- En órdenes, conviene saber qué incluye cada permiso:
  - `orders.view`: ver órdenes y la página «Envíos fallidos».
  - `orders.manage`: cambiar estados, despachar, cancelar órdenes, resolver «Cobrada sin stock» y reintentar o
    resolver envíos fallidos.
  - `orders.refund`: reembolsar y cerrar reembolsos pendientes.
- Ejemplo de rol «Bodega»: `orders.view`, `orders.manage` y `products.view`, sin pagos, reembolsos ni
  configuración. Ten en cuenta que, para despachar, `orders.manage` también le permite cancelar órdenes.

### UvoPOS (`Config. general → POS`)
- Solo funciona si el operador habilitó la integración en el servidor. Si no, la pestaña lo dice y los
  campos están desactivados.
- **Campos:**
  - **Sincronización con POS habilitada**;
  - **URL de la API del POS**;
  - **Token** (`uvp_<empresa>_<clave>`);
  - **Secreto de webhook.**
- **Resincronizar ahora:** compara el stock y el precio con el POS y corrige las diferencias. Hace lo mismo
  que la pasada automática, pero en el momento.

**Qué se vende con el POS conectado**
- Solo los productos que vienen del POS. Un producto creado solo en el panel, sin la nota «Lo gestiona UvoPOS»,
  aparece en la tienda pero no se puede comprar, y el panel no avisa. Créalo en el POS.
- Un pedido lleva productos de una sola empresa del POS. Si el carrito mezcla empresas, el comprador ve en cada producto:
  - «Este producto no está disponible para la venta en línea»: el producto no está asociado a ninguna empresa del
    POS, o está asociado a más de una.
  - «Este producto se compra en un pedido aparte»: es de otra empresa.
- Las variantes, como talla o color: en el POS cada una es un producto aparte. El producto con variantes se crea en el
  panel y cada variante se vincula a su Producto del POS (sección 6, «Productos con variantes y atributos»). Una
  variante sin vincular no se puede comprar.

## 13. Lo que ve el comprador

- **Si un precio cambia mientras compra:** el checkout no crea la orden y dice «El total de tu pedido cambió de
  $X a $Y. Revisa el carrito y confirma de nuevo.» El carrito marca el producto con su precio anterior y el
  nuevo. Siempre se cobra el precio vigente.
- **Si vuelve de la pasarela sin pagar:** sus datos siguen ahí. Si corrige la dirección, el teléfono, las notas o el día de
  entrega y confirma de nuevo, es el mismo pedido con los datos nuevos. Si cambia de comuna, de forma de entrega o de correo,
  es un pedido nuevo.
- **Si la forma de entrega que eligió deja de estar disponible** antes de confirmar, el checkout se lo dice y le muestra las
  que quedan. Nunca se cambia sin avisar.
- **Si la pasarela todavía no confirma el pago:** ve «Tu pago está en proceso», con el aviso de que recibirá un
  correo cuando se confirme y no tiene que pagar de nuevo.
- **Si Webpay rechaza el pago:** vuelve al checkout con su carrito intacto.

## 14. Limitaciones actuales que conviene conocer

Son cosas que el panel muestra pero que hoy no hacen lo que parece, o que todavía no existen. Salen de la
revisión del código, no de pruebas en producción.

1. **«Costo de envío por defecto» de Config. general no se usa.** El costo sale siempre de las tarifas.
2. **Quien retira también escribe su dirección.** La región y la comuna deciden qué métodos se ofrecen y a qué precio.
3. **No hay un aviso de «tu pedido está listo para retirar».** Tampoco existe un correo de despacho: avísale al comprador con
   los datos de contacto de la orden.
4. **El formulario de producto no edita «Nuevo», el orden ni los datos SEO,** y al guardar los deja en su valor
   por defecto: sin «Nuevo», orden 0 y sin título ni descripción SEO. Si se pusieron por otra vía, se pierden
   en el siguiente guardado.
5. **No hay consola para el operador.** Listar y buscar tiendas, suspenderlas, reactivarlas, cerrarlas o
   verificar su dominio solo se puede hacer llamando a la API de plataforma (`/api/platform/stores`). La
   única pantalla es la de alta.
6. **Un reembolso pendiente aparece recién al recargar la página.** Cuando la pasarela no responde, el panel
    muestra el aviso pero no actualiza la tarjeta de Reembolsos hasta que recargas.
7. **El historial de la orden no se ve en el panel.** Las notas que la tienda agrega (cambios de estado,
    reembolsos resueltos, envíos reintentados, stock faltante) se guardan, pero el detalle de la orden no las muestra.
8. **Un cobro que llega sobre una orden ya cancelada no se ve ni se puede reembolsar desde el panel.** Pasa
    cuando cancelas una orden con el pago pendiente y la pasarela confirma el cobro después. La orden sigue
    cancelada, el aviso queda en el historial (que no se ve) y lo recibe el operador. El pago queda en FAILED,
    así que el panel no deja reembolsarlo: la devolución se hace directamente en el panel de la pasarela.
9. **El texto fijo de las páginas legales espera la revisión de asesoría legal,** y no se puede cambiar desde el
    panel. Una política propia (cambios por talla, productos que no se aceptan de vuelta, plazos de preparación)
    hoy no tiene dónde escribirse.

## 15. Configurar la tienda según su rubro

Esta sección te lleva desde una tienda recién creada hasta tu primer producto a la venta. Primero haz los pasos comunes y
después solo los de tu rubro: [Vestuario](#vestuario), [Calzado](#calzado), [Cosméticos](#cosméticos),
[Ferretería](#ferretería), [Alimentos](#alimentos) u [Otro](#otro).

Los nombres, precios y medidas son ejemplos: cámbialos por los tuyos. Los envíos y los pagos se configuran aparte (secciones 7 y
8); aquí aparecen solo cuando tu rubro necesita algo especial. Si trabajas desde un celular, lee antes «Desde un celular», en la
sección 3. Si tu tienda está conectada a UvoPOS, el SKU, el precio y el stock de cada variante vienen del POS: lee antes «Con
UvoPOS conectado», en la sección 6.

### Pasos comunes a todos los rubros

1. Entra a tu panel, en `https://<tu tienda>/admin/login`.
2. En el menú, pulsa **Config. de tienda**.
3. Mira la tarjeta **Rubro**, arriba. Si **Rubro de la tienda** no es el tuyo, ábrelo y elígelo. Aparece el aviso «Rubro
   guardado», y no hace falta guardar nada más.
4. Si ves el botón **Agregar lo sugerido**, púlsalo, revisa la lista y pulsa **Agregar**. Si dice «Tu tienda ya tiene todo lo
   sugerido», ya está hecho. Con «Otro» no hay nada que agregar.
5. Baja a la tarjeta **Beneficios** y pulsa **Usar los sugeridos**. Se llenan los cuatro. Con «Otro» el botón no aparece:
   escríbelos tú o déjalos vacíos.
6. Lee los cuatro. Son promesas a tus compradores: en los que no cumplas, pulsa **Vaciar** o cambia el texto.
7. Al final de la página, pulsa **Guardar cambios**. Aparece «Configuración de tienda guardada», y los beneficios ya se ven en la
   portada. Si no aparecen, enciende **Mostrar banda de beneficios** en la tarjeta **Secciones del home** y guarda de nuevo.
8. En el menú, pulsa **Config. general** y abre la pestaña **Moneda**.
9. Si los precios que vas a cargar ya llevan IVA, enciende **Los precios ya incluyen impuesto** y pulsa **Guardar cambios**. Una
   tienda nueva lo trae apagado y suma el 19 %: un producto cargado a $5.990 se cobra a $7.128.

**Antes de seguir, tres cosas que valen para todos:**
- **No elimines los valores que no vendes.** La tienda muestra solo las tallas, colores o tamaños que usa algún producto. Si
  eliminas uno sugerido, la tarjeta Rubro lo vuelve a ofrecer.
- **Marca solo los atributos que ese producto usa.** Un labial usa Tono y no Contenido. Todas las variantes de un producto usan
  los mismos atributos, y después no se pueden cambiar sin eliminarlas.
- **Las variantes nuevas parten con stock 0.** Mientras no les pongas stock, el comprador las ve agotadas.

### Vestuario

**Ya tienes:** Talla (XS a XXL), Color (13 colores) y el filtro Material. **Te falta:** la guía de tallas y los productos.

**Ejemplo:** «Polera básica», en tallas S, M y L, negra y blanca.

1. En el menú, pulsa **Categorías** y después **Nueva categoría**.
2. En **Nombre**, escribe `Poleras`.
3. Baja a la tarjeta **Guía de tallas** y, en **Imagen de la guía**, elige la imagen con tus medidas. Si todas tus prendas usan
   las mismas, súbela solo en la categoría padre: sirve también para sus subcategorías.
4. En **Indicaciones (opcional)**, escribe las mismas medidas: `S: 96 cm de pecho. M: 100 cm. L: 104 cm.`
5. Pulsa **Guardar**. La categoría queda en la lista.
6. En el menú, pulsa **Productos** y después **Nuevo producto**.
7. En **Tipo de producto**, elige **Con variantes**. No se puede cambiar después.
8. En **Nombre**, escribe `Polera básica`, y en **Categoría** elige «Poleras».
9. En la tarjeta **Características**, bajo «Sugeridas para tu rubro», pulsa **Material**. En **Valor 1**, escribe `Algodón`.
   Repite con **Cuidados** y **Origen** si tienes el dato.
10. En la tarjeta **Imágenes**, elige la **Imagen destacada** y, en **Galería**, una foto de cada color.
11. Pulsa **Guardar**. El producto se abre de nuevo, con la sección **Variantes** al final.
12. En «1. Elige los valores», marca S, M y L en Talla, y Negro y Blanco en Color.
13. En **Precio de las variantes nuevas**, escribe `9990` y pulsa **Generar 6 combinaciones**. Aparecen seis filas en la tabla.
14. En cada fila, escribe el **Stock**, elige la **Foto** de su color y pulsa **Guardar**. «Foto 2» es la segunda de la tarjeta
    **Imágenes**, contando desde la izquierda.
15. Abre el producto en tu tienda. Debes ver los círculos de color, los botones de talla y **Guía de tallas**. En **Tienda**, los
    filtros Talla, Color y Material muestran este producto.

**Ten en cuenta**
- **«Cambios de talla»** es uno de los beneficios sugeridos. Déjalo solo si de verdad cambias prendas: las condiciones de ese
  cambio hoy no se pueden escribir en las páginas legales (sección 14, punto 9).
- **Escribe el material siempre igual.** «Algodón» y «Algodón 100 %» son dos opciones distintas en el filtro.
- **Otras tallas**, como `38` o `Única`: agrégalas en **Atributos**, en «Nuevo valor de Talla».

### Calzado

**Ya tienes:** Número (35 a 45), Color (13 colores) y el filtro Material. **Te falta:** la guía de números y los
productos.

**Ejemplo:** «Zapatilla urbana», del 38 al 41, en negro.

1. En el menú, pulsa **Categorías** y después **Nueva categoría**.
2. En **Nombre**, escribe `Zapatillas`.
3. En la tarjeta **Guía de tallas**, elige la **Imagen de la guía**: una tabla con el largo del pie en centímetros por número.
4. En **Indicaciones (opcional)**, escribe las mismas medidas: `38: 24 cm. 39: 24,5 cm. 40: 25 cm. 41: 26 cm.` Pulsa **Guardar**.
5. En el menú, pulsa **Productos** y después **Nuevo producto**.
6. En **Tipo de producto**, elige **Con variantes**. No se puede cambiar después.
7. En **Nombre**, escribe `Zapatilla urbana`, y en **Categoría** elige «Zapatillas». Si tiene marca, elígela en **Marca** o
   créala con **Crear marca**.
8. En **Características**, pulsa **Material** y escribe `Cuero`. Pulsa **Suela** y escribe `Goma`.
9. En **Imágenes**, elige la **Imagen destacada** y las de la **Galería**, y pulsa **Guardar**. El producto se abre de nuevo.
10. En «1. Elige los valores», marca 38, 39, 40 y 41 en Número, y Negro en Color.
11. En **Precio de las variantes nuevas**, escribe `39990` y pulsa **Generar 4 combinaciones**.
12. En cada fila de la tabla, escribe el **Stock** y pulsa **Guardar**.
13. Abre el producto en tu tienda. Debes ver los números como botones y **Guía de tallas**. Un número sin stock se ve tachado.

**Ten en cuenta**
- **«Cambios de número»** es uno de los beneficios sugeridos. Déjalo solo si lo cumples: sus condiciones hoy no se pueden
  escribir en las páginas legales (sección 14, punto 9).
- **Números que no están,** como los de niños o un `38,5`: en **Atributos**, escríbelo en **Nuevo valor de Número** y pulsa
  **Agregar valor**. Queda al final: con la flecha **subir** de su fila, llévalo a su lugar. Ese es el orden que verá el
  comprador.
- El botón dice siempre «Guía de tallas», también en calzado.
- **También vendes ropa:** elige el rubro Vestuario y pulsa **Agregar lo sugerido**. Conservas Número y sumas Talla.

### Cosméticos

**Ya tienes:** Tono y Contenido, sin valores, y el filtro Tipo de piel. **Te falta:** tus tonos con su color, tus contenidos y los
productos.

**Ejemplo:** «Labial mate», en dos tonos, y «Crema hidratante», de 50 ml y 100 ml.

1. En el menú, pulsa **Atributos**.
2. En **Tono**, escribe `Rojo intenso` en **Nuevo valor de Tono**.
3. Pulsa el cuadro **Color**, al lado, y elige el color más parecido al tono real. Es el círculo que verá el comprador.
4. Pulsa **Agregar valor**. El tono queda en la lista, con su círculo. Repite desde el paso 2 con `Rosa palo`.
5. En **Contenido**, escribe `50 ml` en **Nuevo valor de Contenido** y pulsa **Agregar valor**. Repite con `100 ml`.
6. En el menú, pulsa **Categorías** y después **Nueva categoría**. En **Nombre**, escribe `Labiales` y pulsa **Guardar**. Repite
   con `Cremas`.

**El labial**

7. En el menú, pulsa **Productos** y después **Nuevo producto**. En **Tipo de producto**, elige **Con variantes**.
8. En **Nombre**, escribe `Labial mate`. En **Categoría**, elige «Labiales». En **Marca**, elige la marca o créala con **Crear marca**.
9. En **Características**, pulsa **Ingredientes** y pega la lista completa en **Valor 1**. Repite con **Modo de uso** y
   **Advertencias**.
10. En **Imágenes**, elige la **Imagen destacada** y, en **Galería**, una foto de cada tono. Pulsa **Guardar**.
11. En «1. Elige los valores», marca los dos tonos. En Contenido no marques nada.
12. En **Precio de las variantes nuevas**, escribe `7990` y pulsa **Generar 2 combinaciones**.
13. En cada fila, escribe el **Stock**, elige la **Foto** de ese tono y pulsa **Guardar**. «Foto 2» es la segunda de la tarjeta
    **Imágenes**, contando desde la izquierda.

**La crema**

14. Crea otro producto **Con variantes**: `Crema hidratante`, en «Cremas».
15. En **Características**, pulsa **Tipo de piel** y escribe `Seca`. Si también sirve para piel mixta, pulsa **Agregar
    característica**, escribe otra vez `Tipo de piel` y, en el valor, `Mixta`. Una fila por tipo: así aparece en los dos filtros.
16. Completa las imágenes y pulsa **Guardar**.
17. En «1. Elige los valores», marca 50 ml y 100 ml. En Tono no marques nada.
18. Escribe el precio y pulsa **Generar 2 combinaciones**. En la tabla, corrige el **Precio** de la de 100 ml, escribe el
    **Stock** de las dos y pulsa **Guardar** en cada fila.
19. Abre los dos productos en tu tienda. El labial muestra círculos, y al elegir un tono cambia la foto. La crema muestra botones,
    y en **Tienda** aparece al filtrar por Tipo de piel: Seca.

**Ten en cuenta**
- **Elige el color de cada tono antes de agregarlo.** Si no lo cambias, queda negro o con el del tono anterior; se corrige con el
  lápiz de la fila. Usa también un nombre claro, porque cada pantalla muestra los colores distinto.
- **No enciendas como filtro Ingredientes, Modo de uso ni Advertencias,** aunque el panel te deje cuando el texto es corto: son
  textos propios de cada producto, y el filtro mostraría una frase por cada uno.
- **«Productos originales»** es uno de los beneficios sugeridos. Déjalo solo si vendes productos de la marca o de su distribuidor.

### Ferretería

**Ya tienes:** Medida y Largo, sin valores, y los filtros Material y Voltaje. **Te falta:** tus medidas, los productos y, si
vendes algo que no se puede despachar, el retiro en tienda.

**Ejemplo:** «Tornillo para madera», por medida y largo; «Cable 2,5 mm», por rollo; y «Saco de cemento 25 kg», solo con retiro.

1. En el menú, pulsa **Atributos**.
2. En **Medida**, escribe `4 mm` en **Nuevo valor de Medida** y pulsa **Agregar valor**. Repite con `5 mm`.
3. En **Largo**, escribe `30 mm` en **Nuevo valor de Largo** y pulsa **Agregar valor**. Repite con `50 mm`.
4. Pulsa **Nuevo atributo**. En **Nombre**, escribe `Rollo`; en **Cómo se elige en la tienda**, deja **Botones**; pulsa
   **Guardar**. Es para el cable: así sus rollos no se mezclan con el largo de los tornillos en los filtros.
5. En **Nuevo valor de Rollo**, agrega `10 m`, `25 m` y `100 m`, uno por vez.
6. En el menú, pulsa **Categorías** y crea con **Nueva categoría** las que uses: `Fijaciones`, `Electricidad` y `Construcción`.

**El tornillo**

7. En el menú, pulsa **Productos** y después **Nuevo producto**. En **Tipo de producto**, elige **Con variantes**.
8. En **Nombre**, escribe `Tornillo para madera`, y en **Categoría** elige «Fijaciones».
9. En **Características**, pulsa **Material** y escribe `Acero zincado`.
10. Completa las imágenes y pulsa **Guardar**. El producto se abre de nuevo.
11. En «1. Elige los valores», marca tus medidas y tus largos. En Rollo no marques nada.
12. Escribe el precio y pulsa **Generar 4 combinaciones**. En cada fila, completa **Precio**, **Stock** y **Peso (kg)**, y pulsa
    **Guardar**.

**El cable**

13. Crea otro producto **Con variantes**: `Cable 2,5 mm`, en «Electricidad».
14. En **Características**, pulsa **Voltaje** y escribe `220 V`. Completa las imágenes y pulsa **Guardar**.
15. En «1. Elige los valores», marca los tres valores de Rollo. En Medida y Largo no marques nada.
16. Escribe el precio y pulsa **Generar 3 combinaciones**. En cada fila, completa el **Precio** de ese rollo, el **Stock** y el
    **Peso (kg)**, y pulsa **Guardar**.

**El cemento, que solo se retira.** Necesitas una zona de envío ya creada (sección 7).

17. En el menú, pulsa **Métodos de envío** y después **Nuevo método**.
18. En **Nombre**, escribe `Retiro en tienda`; en **Código**, `retiro`; y en **Tipo**, elige **Retiro en tienda**.
19. En **Descripción**, escribe la dirección y el horario. Es lo que lee el comprador. Pulsa **Guardar**.
20. En el menú, pulsa **Tarifas de envío** y después **Nueva tarifa**. Elige el método «Retiro en tienda» y tu zona, escribe un
    nombre, elige **Gratis** en **Tipo de tarifa** y pulsa **Guardar**. Repite por cada zona desde donde te compren.
21. En **Productos**, pulsa **Nuevo producto** y deja **Producto simple**.
22. Escribe `Saco de cemento 25 kg`, elige «Construcción» y completa el **Precio** y el **Stock**.
23. En la tarjeta **Despacho**, enciende **Solo retiro en tienda** y escribe `25` en **Peso (kg)**. Si aparece un aviso de que
    nadie podrá comprarlo, falta el método o la tarifa de los pasos 17 a 20.
24. Completa las imágenes y pulsa **Guardar**.
25. Abre los tres productos en tu tienda. El tornillo muestra dos listas, el cable tres botones y el cemento dice «Solo retiro en
    tienda». Agrega el cemento al carrito: en el checkout queda solo el retiro.

**Ten en cuenta**
- **No se vende por metro ni por kilo:** la tienda vende unidades enteras. Usa medidas fijas, como los rollos del ejemplo.
- **Quien lleva un producto de solo retiro, retira todo su pedido,** también lo que sí se despacha.
- **Escribe los valores siempre igual.** «220 V» y «220 volts» son dos opciones distintas en el filtro.
- **El peso importa** si tus tarifas son «Por peso»: un producto sin peso cuenta como 0 kg.

### Alimentos

**Ya tienes:** Tamaño y Sabor, sin valores. No hay filtros de características encendidos. **Te falta:** tus tamaños y sabores, los
productos y, si preparas pedidos para un día, el día de entrega o de retiro.

**Ejemplo:** «Caja de bombones», de 6 y 12 unidades, en dos sabores, y «Torta de chocolate», que se retira un día elegido.

1. En el menú, pulsa **Atributos**.
2. En **Tamaño**, escribe `6 unidades` en **Nuevo valor de Tamaño** y pulsa **Agregar valor**. Repite con `12 unidades`.
3. En **Sabor**, escribe `Leche` en **Nuevo valor de Sabor** y pulsa **Agregar valor**. Repite con `Amargo`.
4. En el menú, pulsa **Categorías** y crea con **Nueva categoría** las que uses: `Bombones` y `Tortas`.

**La caja de bombones**

5. En el menú, pulsa **Productos** y después **Nuevo producto**. En **Tipo de producto**, elige **Con variantes**.
6. En **Nombre**, escribe `Caja de bombones`, y en **Categoría** elige «Bombones».
7. En **Características**, pulsa **Ingredientes** y pega la lista completa en **Valor 1**.
8. Pulsa **Alérgenos** y escribe, por ejemplo, `Leche, soya. Puede contener nueces.`
9. Repite con **Conservación** (`Entre 16 y 20 °C, sin sol directo`), **Duración** (`30 días desde la elaboración`), **Peso neto**
   e **Información nutricional**.
10. Completa las imágenes y pulsa **Guardar**. El producto se abre de nuevo.
11. En «1. Elige los valores», marca los dos tamaños y los dos sabores.
12. Escribe el precio y pulsa **Generar 4 combinaciones**. En cada fila, completa el **Precio** y el **Stock**, y pulsa **Guardar**.

**La torta, que se retira un día elegido.** Necesitas una zona de envío ya creada (sección 7).

13. En el menú, pulsa **Métodos de envío** y después **Nuevo método**.
14. En **Nombre**, escribe `Retiro en tienda`; en **Código**, `retiro`; y en **Tipo**, elige **Retiro en tienda**.
15. En **Descripción**, escribe la dirección y el horario. Es lo que lee el comprador.
16. En la tarjeta **Día de retiro**, enciende **El comprador elige el día en que retira**. Aparecen los demás campos.
17. En **Días en que se retira**, marca los días que atiendes.
18. En **Días de preparación**, escribe cuántos días necesitas: con `2`, lo comprado hoy se retira desde pasado mañana. En **Hora
    de corte (opcional)**, pon desde qué hora el pedido cuenta como del día siguiente, por ejemplo `14:00`.
19. Pulsa **Guardar**.
20. Al pie de **Métodos de envío**, en **Días sin entregas ni retiros**, elige cada feriado o día de vacaciones y pulsa **Cerrar
    este día**.
21. En el menú, pulsa **Tarifas de envío** y después **Nueva tarifa**. Elige el método «Retiro en tienda» y tu zona, escribe un
    nombre, elige **Gratis** en **Tipo de tarifa** y pulsa **Guardar**. Repite por cada zona desde donde te compren.
22. En **Productos**, pulsa **Nuevo producto** y deja **Producto simple**.
23. Escribe `Torta de chocolate`, elige «Tortas» y completa las características, el **Precio** y el **Stock**.
24. En la tarjeta **Despacho**, enciende **Solo retiro en tienda**: una torta no viaja bien en un courier. Pulsa **Guardar**.
25. Abre la torta en tu tienda, agrégala al carrito y llega hasta el paso «Pago» del checkout. Debe quedar solo el retiro, con la
    lista **Día de retiro**.

**Si también despachas para un día elegido:** en un método de despacho, la tarjeta se llama **Día de entrega** y se configura
igual.

**Ten en cuenta**
- **El día se pide por método, no por producto.** Quien compra solo bombones con ese método también elige un día, y la preparación
  es la misma para todos. Pon la del producto que más tarda.
- **No enciendas «Alérgenos» como filtro.** Mostraría los productos que **contienen** nueces, no los que no las tienen. Para eso
  crea otra característica, como `Apto para`, con una fila por valor (`Sin gluten`, `Vegano`), y enciéndela en **Filtros**.
- **Cajas con sabores a elección:** no existen. Vende surtidos fijos, o pide los sabores en las notas del pedido; en ese caso, la
  tienda no controla el stock de cada sabor.
- **Vencimiento y lotes:** la tienda no los lleva. Contrólalos por fuera y baja el stock de lo que venció.
- **Venta por gramo o por kilo:** no existe. Usa paquetes fijos, como «250 g» y «500 g».
- **Sellos «ALTO EN»:** no tienen un campo propio. Ponlos en una foto de la galería o en una característica. Qué debes mostrar en
  tu caso, confírmalo con tu asesoría legal.
- **«Listo para regalar»** invita a dejar un mensaje en las notas del pedido. Déjalo solo si incluyes ese mensaje en el paquete.

### Otro

**Ya tienes:** nada. El panel no sugiere atributos, características, filtros ni beneficios: los creas tú una vez. Si tu negocio se
parece a uno de los otros rubros, elige ese: no limita lo que vendes y te ahorra estos pasos.

**Ejemplo:** una joyería, con «Anillo de plata» en medidas 12, 14 y 16.

1. Piensa qué **elige** el comprador al comprar, y qué solo **lee**. Lo que elige es un atributo (la medida del anillo). Lo que lee
   es una característica (el material).
2. En el menú, pulsa **Atributos** y después **Nuevo atributo**.
3. En **Nombre**, escribe `Medida`. En **Cómo se elige en la tienda**, elige **Botones** para pocos valores cortos, **Color** para
   círculos de color o **Lista** para muchos valores. Pulsa **Guardar**.
4. En **Nuevo valor de Medida**, escribe `12` y pulsa **Agregar valor**. Repite con `14` y `16`.
5. En el menú, pulsa **Categorías** y después **Nueva categoría**. En **Nombre**, escribe `Anillos` y pulsa **Guardar**.
6. En el menú, pulsa **Productos** y después **Nuevo producto**. En **Tipo de producto**, elige **Con variantes**. Si lo que
   vendes no tiene opciones, deja **Producto simple** y completa ahí el precio y el stock.
7. En **Nombre**, escribe `Anillo de plata`, y en **Categoría** elige «Anillos».
8. En la tarjeta **Características**, pulsa **Agregar característica**. En **Característica 1**, escribe `Material`; en **Valor
   1**, `Plata 950`. En los productos siguientes, el panel te sugiere los nombres que ya usaste.
9. Completa las imágenes y pulsa **Guardar**. El producto se abre de nuevo.
10. En «1. Elige los valores», marca las tres medidas. Escribe el precio y pulsa **Generar 3 combinaciones**.
11. En cada fila, escribe el **Stock** y pulsa **Guardar**.
12. En el menú, pulsa **Filtros**. En la fila «Material», enciende **Mostrar como filtro**.
13. Abre el anillo en tu tienda. Debes ver las medidas como botones. En **Tienda**, aparecen los filtros Medida y Material.

**Ten en cuenta**
- **Escribe los beneficios a mano** en **Config. de tienda → Beneficios**: ícono, título y descripción. Sin título no aparecen.
- **La guía de tallas sirve para cualquier rubro.** Una joyería puede subir una para medir el dedo (sección 6, «Guía de tallas»).
- **Si después cambias a otro rubro,** no se borra nada de lo que creaste.
