# Runbooks de la sincronización UvoPOS ↔ tienda web (F6)

Procedimientos para las alarmas de la integración (contrato v2, plan §8). Hay dos lugares donde se ven:

- **Tienda (uvo-store-e):** reglas de Prometheus en `ops/monitoring/prometheus/alerts.yml`, sobre `/actuator/prometheus`.
  Cada alerta nueva lleva su `runbook` apuntando a una sección de este archivo.
- **AlfozAPI:** no tiene Prometheus. Sus alarmas salen en la salud de soporte (`GET /api/v1/soporte/salud`, ROOT o
  SOPORTE), en el área **«tienda web»**, con nivel ATENCION o CRITICO y la lista de empresas afectadas
  (`EcommerceAlarmas`). Cada alarma de abajo dice de qué lado sale.

Antes de cualquier corrección a mano: identificar la empresa (AlfozAPI) o la tienda (uvo-store-e), leer la bitácora en
FrontPOS → Tienda web → Salud, y no escribir en producción sin permiso explícito.

---

## Avisos a la tienda detenidos

**Sale de:** AlfozAPI, «N empresa(s) con avisos a la tienda esperando más de 10 minutos» (ATENCION) o «más de una
hora» (CRITICO).

**Qué significa:** los cambios de catálogo, stock y documentos que AlfozAPI le manda a la tienda no salen. La tienda
muestra datos viejos; las ventas web siguen, pero con el stock del último aviso.

1. FrontPOS → Tienda web → Salud de esa empresa: mirar «Cola por enviar» y la bitácora de salida (estado HTTP, error).
2. Según el error:
   - **Conexión rechazada o tiempo agotado:** la tienda no responde. Revisar su `readiness` y nginx.
   - **401:** firma rechazada. Comprobar el reloj de los dos servidores (NTP; la ventana de firma es de 5 min) y que la
     llave saliente esté instalada en la tienda (sección «Llave sin reemplazo»).
   - **409 `CONNECTION_PAUSED` o 404:** la tienda ve la conexión pausada o cerrada; revisar el estado en los dos lados.
3. Cuando la causa se resuelve, la cola sale sola con sus reintentos. No hace falta reenviar nada.

## Avisos rechazados por la tienda

**Sale de:** AlfozAPI, «avisos que la tienda rechazó, en revisión».

**Qué significa:** la tienda respondió 4xx a un aviso concreto (por ejemplo, un SKU que ya usa otro producto). Ese
aviso no se reintenta solo.

1. FrontPOS → Tienda web → Salud: la bitácora muestra el aviso y el motivo.
2. Corregir el dato en el origen (en el POS o en la tienda).
3. «Reenviar los avisos en revisión» en esa misma pantalla los devuelve a la cola.

## Boleta de venta web con error o atrasada

**Sale de:** AlfozAPI, «ventas web cuya boleta falló al emitirse» o «ventas web sin boleta hace más de 24 h».

**Qué significa:** la venta existe y el stock ya se descontó, pero el documento tributario no se emitió.

1. FrontPOS → Tienda web → Ventas por emitir: cada venta trae el motivo (sin folios, certificado vencido, rechazo del
   SII, receptor inválido).
2. Corregir la causa (cargar folios, renovar el certificado, corregir el RUT del receptor) y usar «Reintentar» o
   «Emitir». En modo manual, alguien tiene que emitir.
3. El plazo de 24 h es provisorio hasta que el contador fije el legal (contrato, punto abierto 1).

## Llave sin reemplazo

**Sale de:** AlfozAPI:
- «sin una llave utilizable en algún sentido» (CRITICO): la tienda y el POS no se pueden hablar;
- «una llave que se retira en menos de 24 h sin reemplazo instalado» (ATENCION);
- «una llave rotada que la tienda no ha instalado en más de una hora» (ATENCION).

**Rotar:** FrontPOS → Tienda web → Tienda → «Rotar» en el sentido que corresponda (pide contraseña). AlfozAPI le
entrega la llave nueva a la tienda por la API de plataforma; la vieja se retira en 7 días como máximo.

**Si la llave nueva no se instala:** la tienda no recibió `POST /api/platform/stores/{id}/pos-keys`. Revisar que
AlfozAPI alcance la API de plataforma de la tienda (red privada y `X-Platform-Key`), y reintentar la rotación.

## Revocar ante una fuga

Si una llave o un secreto pudo quedar expuesto:

1. FrontPOS → Tienda web → Tienda → «Revocar» sobre esa llave. Es inmediato en los dos lados.
2. Rotar el sentido afectado para que la conexión siga funcionando.
3. Si lo expuesto fue la conexión entera, «Revocar conexión»: es terminal. Una tienda nueva se conecta con «Activar».
4. Revisar la bitácora del período por pedidos firmados con la llave filtrada.

## Derecho de uso sin entregar o sin renovar

**Sale de:**
- AlfozAPI: «cuya tienda no ha recibido su estado de suscripción en más de una hora»;
- la tienda: alerta `UvoStoreDerechoDeUsoSinRenovar` (<a id="derecho-de-uso-sin-renovar"></a>tiendas con el derecho
  de uso vencido sin renovar).

**Qué significa:** la tienda conserva su último estado 72 h más allá del vencimiento del token y después queda
RESTRINGIDA sola, aunque el cliente esté al día.

1. Comprobar que AlfozAPI alcance `PUT /api/platform/stores/{id}/entitlement` en la tienda.
2. Del lado tienda, el pull (`StoreEntitlementPullJob`, cada 15 min) necesita `POS_ENABLED`, las llaves de la conexión
   y `POS_ENTITLEMENT_PUBLIC_KEYS`. Un token con firma inválida responde 400: revisar que la llave pública corresponda a
   la privada de AlfozAPI (`kid`).
3. Resuelta la causa, el siguiente aviso o pull renueva solo.

## Correos de la baja que no salieron

**Sale de:** AlfozAPI, «correos de baja o retención que no se pudieron enviar».

1. Revisar el correo de la plataforma en Configuración Global (SMTP).
2. Los avisos FALLIDO no se reintentan solos: mirar el error en `ecommerce_derecho_avisos` y avisar al cliente por otro
   medio si la fecha de retención está cerca.

## Tienda lista para purga

**Sale de:** AlfozAPI, «la tienda lista para purga y la purga sin registrar».

Seguir el procedimiento «Closing a store: export and purge» del `CLAUDE.md` de uvo-store-e con el `store_id` del
correo al operador, y después registrar «Purga realizada» en FrontPOS (solo ROOT).

## Activar la tienda web sobre una tienda que ya existe (adopción)

**Sale de:** AlfozAPI, el paso de alta (`POST /api/platform/stores`) en la bitácora de salida de la empresa, con HTTP 400.

**Qué significa:** la empresa activó la tienda web con el nick de una tienda que ya existe en la plataforma, creada antes
desde el panel de dominios sin POS. La tienda la **conecta en vez de rechazarla** si se cumplen cuatro condiciones:

- no está cerrada;
- el correo del administrador que se envía es el del dueño de la tienda, sin distinguir mayúsculas, y ese dueño está
  activo;
- no tiene ninguna conexión con el POS, ni activa ni desactivada;
- el dominio que se envía está vacío o es el mismo de la tienda.

Si se cumplen, responde `created: false` y no toca nada más: ni nombre, ni dominio, ni dueño, ni contraseña, ni
catálogo, ni envía invitación. Los productos que la tienda ya tenía se emparejan con el asistente de vinculación de
FrontPOS. Una tienda suspendida se conecta y sigue suspendida.

Datos de la tienda: `GET /api/platform/stores?search=<nick>` muestra el dueño (`owner`) y sus conexiones con el POS
(`posConnections`). Según el mensaje del 400:

- **«El correo del administrador no es el del dueño de la tienda …»:** el correo de FrontPOS no es el del dueño.
  Corregirlo en FrontPOS al correo del dueño y reintentar. Si el dueño cambió de verdad, primero se recupera su acceso
  con el correo nuevo (`POST /api/platform/stores/{id}/owner/access-recovery` con `{"email": …}`). Eso le borra la
  contraseña y le manda una invitación, así que se hace solo con su acuerdo.
- **«El dueño de la tienda … está desactivado …»:** un administrador de la tienda desactivó al dueño. Recuperar su acceso
  (mismo endpoint) antes de reintentar.
- **«La tienda … ya está conectada a otra empresa del POS.»:** la tienda ya tiene una conexión. Si es de otra empresa,
  es un conflicto entre clientes: no se resuelve desde aquí. Si es de la misma empresa con otras llaves, el alta habría
  respondido «ya está conectada con otras credenciales»; las llaves se reemplazan con
  `POST /api/platform/stores/{id}/pos-keys`.
- **«La tienda … usa otro dominio …»:** dejar el dominio vacío en FrontPOS. El dominio propio se cambia aparte
  (`PUT /api/platform/stores/{id}/domain`).
- **«La tienda está cerrada»:** el nick de una tienda cerrada no se reutiliza. Usar otro nick.

Cada rechazo deja en el log de la tienda una línea `WARN` «Adopción de la tienda … rechazada: `<código>`» (`CLOSED`,
`NO_OWNER`, `OWNER_EMAIL_MISMATCH`, `OWNER_INACTIVE`, `ALREADY_CONNECTED`, `DOMAIN_MISMATCH`), sin correos ni
secretos. Varios `OWNER_EMAIL_MISMATCH` seguidos sobre una misma tienda son alguien probando correos: revisar quién
activó el módulo en FrontPOS. Una adopción hecha queda en la auditoría de la tienda como `STORE_CREATE` con
`origin: POS_ADOPT` (`GET /api/platform/stores/{id}/audit-events?action=STORE_CREATE`).

## Conciliación con divergencias, fallida o detenida

**Sale de:** AlfozAPI:
- «diferencias con la tienda que persisten después de la conciliación»;
- «cuya última conciliación no pudo leer la tienda»;
- «sin conciliación con la tienda en más de 36 h».

1. FrontPOS → Tienda web → Salud → «Conciliación con la tienda»: el detalle muestra producto, campo y los dos valores.
2. La tienda se iguala sola cada 15 min con lo del POS (S9). Si una diferencia persiste:
   - **Stock:** mirar si hay una venta web sin registrar en el POS («Envíos fallidos» de la tienda, canal `pos`).
   - **Precio o SKU:** un cambio del panel en conflicto o rechazado bloquea la edición (siguiente sección).
   - **«no existe en el POS»:** el producto vinculado se borró en el POS. Desvincularlo o volver a crearlo.
3. «Conciliar ahora» confirma la corrección sin esperar a la noche.
4. Una lectura fallida o una conciliación detenida: la tienda no responde a `/api/sync/v2/catalog`, o la tarea nocturna
   no corre en AlfozAPI (ver «tareas programadas» en la misma salud).

## Cambios al POS detenidos

<a id="cambios-al-pos-detenidos"></a>**Sale de:** la tienda, alerta `UvoStoreCambiosAlPosDetenidos` (canal `catalog`
del outbox con más de 10 min en cola).

**Qué significa:** ediciones, altas, bajas o ajustes de stock hechos en el panel que UvoPOS no confirma. La tienda no
los aplica hasta que lleguen.

1. En el log de la tienda, buscar el `X-Request-Id` del intento y la respuesta de AlfozAPI.
2. Las causas son las de «Avisos a la tienda detenidos», en el sentido contrario (llave entrante, reloj, AlfozAPI caído,
   conexión pausada).
3. Salen solos cuando AlfozAPI responde. Una fila que se rinde queda en «Envíos fallidos»; la conciliación de la tienda
   le pregunta a AlfozAPI qué pasó con ella (`GET commands/{id}`) y la cierra si ya se aplicó.

## Cambios al POS en conflicto o rechazados

<a id="cambios-al-pos-en-conflicto"></a>**Sale de:** la tienda, alerta `UvoStoreCambiosAlPosEnConflicto`.

- **conflict:** el POS cambió el mismo campo. En el panel de la tienda, la ficha del producto muestra «Tu cambio» frente
  a «Cambio del POS»; alguien elige y se reenvía.
- **rejected:** UvoPOS rechazó el cambio (por ejemplo, un SKU repetido). La ficha muestra el motivo; corregir y volver a
  guardar, o «Descartar».

Mientras uno de los dos esté abierto, ese producto no se puede volver a editar en los campos del POS.

## Reintentar fallidos y resolver una incierta

- **Tienda:** «Envíos fallidos» del panel permite reintentar o marcar resuelta cada fila. Una venta al POS (`pos`) que
  quedó incierta y que la consulta no resolvió:
  - con una conexión **v2** (AlfozAPI) se reintenta sola, con espera creciente hasta 48 h: cada intento consulta
    primero y reenvía el mismo cuerpo con la misma clave, que AlfozAPI deduplica. Solo llega a «Envíos fallidos» si
    pasan las 48 h;
  - con una conexión **v1**, queda `FAILED` salvo que `app.pos.retry.enabled` esté encendido: sin la idempotencia
    del contrato v1, un reenvío emite un segundo documento. Antes de reintentarla a mano, confirma en el POS que no
    la tiene.
  - una venta que el POS **rechazó** (por ejemplo `OUT_OF_STOCK`: el mostrador vendió esas unidades antes) no está en
    el POS. El stock del producto ya sigue al del POS. Repón en el POS y reintenta, o devuelve el dinero y márcala
    resuelta. Si la orden ya tiene devoluciones, el panel no deja reintentarla: regístrala a mano en el POS y márcala
    resuelta.
- **AlfozAPI:** los avisos en revisión se reenvían desde Salud; las ventas web con boleta en error, desde Ventas por
  emitir.

---

**Pendiente (pre-existente):** las alertas anteriores de `alerts.yml` apuntan sus runbooks a `docs/observabilidad.md`,
un archivo que no existe en el repositorio. Hay que escribirlo o mover esas secciones aquí.
