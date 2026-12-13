# Diagnóstico: «¿Olvidaste tu contraseña?» del panel no envía el correo

Guía para revisar en el servidor por qué no llega el enlace de «¿Olvidaste tu contraseña?» del panel de una tienda (por
ejemplo `https://<tienda>.tiendas.appvende.com/admin/login`). Revisada contra el código el 12-dic-2026.

Los ejemplos usan la tienda `salecosmeticos`. Para otra tienda, cambia el slug, que es la primera parte de la dirección
(`<slug>.tiendas.appvende.com`).

## Respuesta corta

- **La función está activa.** Es `POST /api/admin/auth/forgot-password` (`AuthController.adminForgotPassword`).
- **El correo tiene que ser de una cuenta del panel de esa misma tienda**, escrito igual que en la base, con las mismas
  mayúsculas. No sirve un correo de cliente de la tienda ni una cuenta del panel de otra tienda.
- **La pantalla dice lo mismo exista o no la cuenta**, a propósito, para no revelar qué correos existen: «Si el correo
  … tiene una cuenta, recibirás un enlace para restablecer tu contraseña en unos minutos.»
- Si la cuenta existe, el correo queda en una cola (`outbox_messages`, tipo `PASSWORD_RESET_EMAIL`). Se envía en unos
  10 segundos y, si el servidor de correo falla, se reintenta.
- **El envío depende del servidor de correo (SMTP)** configurado en el servidor. El proveedor real (C11 de
  `docs/despliegue-backend.md`) todavía no se ha probado en producción.
- El enlace dura **1 hora** y sirve una sola vez. Pedir otro anula el anterior.
- **La causa más probable** es que tu correo no sea una cuenta del panel de esa tienda: la tienda se crea con el correo
  de su dueño, y solo existen las cuentas que el dueño haya agregado después.

## Antes de empezar

- Necesitas acceso SSH al servidor y permiso de `sudo`.
- Los nombres de esta guía son los que dejan los scripts de `ops/servidor`:

  | Qué | Nombre |
  |---|---|
  | Archivo de configuración | `/etc/uvostore/production.env` |
  | Servicio | `uvostore-production` |
  | Base de datos | `uvostore_production` |
  | Puerto interno del backend | `8082` |

  Si el servidor se instaló de otra forma, el paso 2 lo detecta. En ese caso, confirma los nombres con el programador
  antes de seguir.
- **Ningún comando de esta guía muestra contraseñas ni claves.** No copies el archivo de configuración completo en un
  chat ni en un correo.
- Ten a mano el correo con el que pediste el enlace. En esta guía aparece como `<correo>`.

## Pasos

### Paso 1. Conectarte al servidor

- **Dónde:** una terminal en tu computador.
- **Comando:**
  ```bash
  ssh <usuario>@<servidor>
  ```
- **Qué debes ver:** la línea de comandos del servidor, por ejemplo `<usuario>@<servidor>:~$`.
- **Si falla:** «Permission denied» o «Connection timed out» significan que no tienes acceso desde ahí. Pide el acceso
  al programador; no sigas con esta guía hasta tenerlo.

### Paso 2. Confirmar que el servicio y la configuración tienen los nombres esperados

- **Dónde:** el servidor.
- **Comando:**
  ```bash
  systemctl is-active uvostore-production; sudo test -f /etc/uvostore/production.env && echo "configuración encontrada"
  ```
- **Qué debes ver:** `active` y `configuración encontrada`.
- **Si falla:**
  - Si sale `inactive` o `failed`, lista los servicios con `systemctl list-units --all 'uvostore*'`:
    - Si aparece `uvostore-production`, el backend está detenido y ningún correo puede salir. Ve al paso 13 para ver por
      qué no arranca.
    - Si no aparece, el servicio se llama distinto. Confirma con el programador qué nombres usar.
  - Si no aparece «configuración encontrada», el archivo está en otro lugar. Confirma con el programador cuál es.

### Paso 3. Ver las cuentas del panel de la tienda

- **Dónde:** el servidor.
- **Comando:**
  ```bash
  sudo -u postgres psql -d uvostore_production -c "SELECT u.id, u.email, u.is_active FROM users u JOIN stores s ON s.id = u.store_id WHERE s.slug = 'salecosmeticos';"
  ```
- **Qué debes ver:** una tabla con las cuentas del panel de esa tienda. Busca `<correo>`:
  - **Aparece igual, con `is_active = t`:** la cuenta está bien. Sigue con el paso 4.
  - **Aparece con otras mayúsculas o un punto distinto:** el enlace no se generó porque la búsqueda es exacta. Pide el
    enlace con el correo tal como aparece aquí (paso 5).
  - **No aparece:** el enlace nunca se generó, y la causa es esa. Usa uno de los correos que aparecen, o pide al dueño
    de la tienda que te agregue en «Usuarios» del panel.
  - **Aparece con `is_active = f`:** el correo llega igual, pero la cuenta está desactivada y no podrás entrar. Pide al
    dueño que la active.
- **Si falla:**
  - `database "uvostore_production" does not exist`: lista las bases con `sudo -u postgres psql -l` y confirma con el
    programador cuál es la de producción.
  - `(0 rows)`: el slug no es ese. Míralo con
    `sudo -u postgres psql -d uvostore_production -c "SELECT id, slug FROM stores ORDER BY id;"`.

### Paso 4. Anotar el número de la tienda

- **Dónde:** el servidor.
- **Comando:**
  ```bash
  sudo -u postgres psql -d uvostore_production -c "SELECT id FROM stores WHERE slug = 'salecosmeticos';"
  ```
- **Qué debes ver:** un número. Anótalo: en esta guía es `<id-tienda>`.
- **Si falla:** lo mismo que en el paso 3.

### Paso 5. Pedir el enlace de nuevo

- **Dónde:** el navegador, en `https://salecosmeticos.tiendas.appvende.com/admin/login` → «¿Olvidaste tu contraseña?».
- **Haz:** escribe el correo exactamente como apareció en el paso 3 y envía. Anota la hora.
- **Qué debes ver:** «Si el correo … tiene una cuenta, recibirás un enlace para restablecer tu contraseña en unos
  minutos.»
- **Si falla:**
  - «Demasiadas solicitudes. Intenta nuevamente en N segundos»: se permiten 3 solicitudes cada 5 minutos desde la misma
    conexión. Espera ese tiempo.
  - «Demasiados intentos para esta cuenta. Intenta nuevamente más tarde»: se permiten 20 solicitudes por correo cada
    15 minutos. Espera 15 minutos.

### Paso 6. Mirar la cola de correos de la tienda

- **Dónde:** el servidor, un minuto después del paso 5.
- **Comando:**
  ```bash
  sudo -u postgres psql -d uvostore_production -c "SELECT m.id, m.status, m.attempts, m.last_error, m.created_at AT TIME ZONE 'America/Santiago' AS creada, m.processed_at AT TIME ZONE 'America/Santiago' AS procesada FROM outbox_messages m JOIN stores s ON s.id = m.store_id WHERE s.slug = 'salecosmeticos' AND m.type = 'PASSWORD_RESET_EMAIL' ORDER BY m.id DESC LIMIT 5;"
  ```
  La fila más nueva va primero, y las horas salen en hora de Chile.
- **Qué debes ver:** una fila nueva con la hora del paso 5. Busca su caso en la tabla:

  | `status` | `last_error` | Qué significa | Sigue con |
  |---|---|---|---|
  | (no hay fila nueva) | — | El correo no es una cuenta del panel de esa tienda, o el servidor tiene una versión anterior a la cola de correos | Paso 3. Si la cuenta sí existe, paso 7 |
  | `PENDING` con `attempts` = 0 | vacío | Todavía no se intenta enviar | Espera un minuto y repite este paso |
  | `IN_FLIGHT` | — | Se está enviando en este momento | Espera un minuto y repite este paso |
  | `PENDING` con `attempts` > 0 | «Fallo de envío: …» | El servidor de correo rechaza la conexión o las credenciales. Se sigue reintentando | Paso 7 y paso 8 |
  | `SKIPPED` | `smtp-not-configured` | Falta `MAIL_HOST`: el servidor no tiene correo configurado | Paso 8 |
  | `SKIPPED` | «El enlace venció: hay que pedir otro» | El correo no salió durante más de 1 hora; casi siempre es el servidor de correo | Paso 7 y paso 8 |
  | `SKIPPED` | «Reemplazado por un envío posterior…» | Pediste otro enlace después. Es normal | Mira la fila más nueva |
  | `SKIPPED` | «El enlace ya se usó o se anuló» | El enlace ya se usó | Pide uno nuevo si lo necesitas |
  | `FAILED` | «El servidor rechazó la dirección: …» | El proveedor de correo no acepta esa dirección | Revisa que el correo exista; paso 10 |
  | `SENT` | vacío | El correo salió del servidor | Paso 10 |

- **Si falla:** si el comando da error, revisa el nombre de la base (paso 3).

### Paso 7. Mirar el registro del backend

- **Dónde:** el servidor.
- **Comando:**
  ```bash
  sudo journalctl -u uvostore-production --since "15 min ago" --no-pager | grep -iE "correo|outbox|mail"
  ```
- **Qué debes ver:** una de estas líneas, con la hora del paso 5:
  - `Correo enviado to=… subject=Recupera tu contraseña`: salió del servidor. Sigue con el paso 10.
  - `Correo no enviado (SMTP no configurado)`: falta `MAIL_HOST`. Sigue con el paso 8.
  - `Error enviando correo … error=…`: el error dice la causa. «Authentication failed» indica usuario o contraseña del
    SMTP; «Connection refused» o «timed out» indican servidor o puerto. Sigue con el paso 8.
- **Si falla:** si no sale nada, amplía el rango a `"1 hour ago"`. Si sigue sin salir nada y en el paso 6 no había fila,
  la cuenta no existe (paso 3).

### Paso 8. Revisar la configuración de correo, sin ver la contraseña

- **Dónde:** el servidor.
- **Comando:**
  ```bash
  sudo grep -E '^MAIL_(HOST|PORT|USERNAME|SMTP_AUTH|SMTP_STARTTLS|FROM)=' /etc/uvostore/production.env
  ```
- **Qué debes ver:** las seis líneas con valor, como en `ops/servidor/uvostore.env.example`:

  | Variable | Valor esperado |
  |---|---|
  | `MAIL_HOST` | El servidor SMTP del proveedor (por ejemplo, `smtp.<proveedor>.com`) |
  | `MAIL_PORT` | `587` |
  | `MAIL_USERNAME` | El usuario que entrega el proveedor |
  | `MAIL_SMTP_AUTH` | `true` |
  | `MAIL_SMTP_STARTTLS` | `true` |
  | `MAIL_FROM` | Un remitente **verificado en el proveedor**, de un dominio propio |

- **Si falla:** si falta alguna línea o está vacía, esa es la causa. Pide los datos al programador o al proveedor y sigue
  con el paso 11.

### Paso 9. Comprobar que hay contraseña de correo, sin mostrarla

- **Dónde:** el servidor.
- **Comando:**
  ```bash
  sudo grep -c '^MAIL_PASSWORD=.\+' /etc/uvostore/production.env
  ```
- **Qué debes ver:** `1`.
- **Si falla:** `0` significa que no hay contraseña. Pídela al programador o al proveedor por un canal seguro (nunca por
  chat ni por correo) y sigue con el paso 11.

### Paso 10. Si el correo salió y no llega

- **Dónde:** tu buzón de correo y el panel del proveedor de correo.
- **Haz:**
  1. Busca el asunto «Recupera tu contraseña» en spam, promociones y otras carpetas.
  2. En el panel del proveedor de correo, busca el envío a `<correo>`: si rebotó, si quedó bloqueado o si la cuenta del
     proveedor está suspendida o sin cuota.
  3. Revisa que el dominio de `MAIL_FROM` tenga SPF, DKIM y DMARC, como indica la sección «Correo (C11)» de
     `docs/despliegue-backend.md`. Sin ellos, muchos buzones descartan el correo sin avisar.
- **Qué debes ver:** el correo en alguna carpeta, o el motivo en el panel del proveedor.
- **Si falla:** si el proveedor dice que lo entregó y no está en ninguna carpeta, pide un enlace nuevo con otro buzón
  del panel (paso 3) para saber si el problema es de ese buzón en particular.

### Paso 11. Corregir la configuración de correo

- **Dónde:** el servidor.
- **Comando:** primero una copia de seguridad, que conserva los permisos del original, y después editar:
  ```bash
  sudo cp -p /etc/uvostore/production.env /etc/uvostore/production.env.bak-$(date +%F)
  sudo nano /etc/uvostore/production.env
  ```
  Corrige solo las líneas `MAIL_*` y guarda con `Ctrl+O`, `Enter` y `Ctrl+X`.
- **Qué debes ver:** el editor se cierra sin errores.
- **Si falla:** si te equivocas, restaura la copia con
  `sudo cp -p /etc/uvostore/production.env.bak-<fecha> /etc/uvostore/production.env`.

### Paso 12. Reiniciar el backend

- **Dónde:** el servidor.
- **Comando:**
  ```bash
  sudo systemctl restart uvostore-production
  ```
- **Qué debes ver:** el comando termina sin mensajes. La tienda deja de responder unos segundos mientras arranca.
- **Si falla:** sigue con el paso 13.

### Paso 13. Comprobar que el backend arrancó

- **Dónde:** el servidor, unos 30 segundos después del paso 12.
- **Comando:**
  ```bash
  systemctl is-active uvostore-production
  ```
- **Qué debes ver:** `active`.
- **Si falla:** mira por qué no arranca con
  `sudo journalctl -u uvostore-production -n 50 --no-pager`. Fuera de desarrollo, el backend se niega a arrancar si
  falta una configuración obligatoria, como `MAIL_HOST`, y el registro dice cuál. Corrígela (paso 11) o restaura la
  copia de seguridad, y repite los pasos 12 y 13.

### Paso 14. Volver a probar

- **Dónde:** el navegador y el servidor.
- **Haz:** repite el paso 5 (pedir el enlace) y después el paso 6 (mirar la cola).
- **Qué debes ver:** la fila nueva en `SENT` y el correo «Recupera tu contraseña» en tu buzón.
- **Si falla:** vuelve al paso 7 con el error nuevo.

### Paso 15. Usar el enlace

- **Dónde:** el correo recibido.
- **Haz:** abre el enlace antes de que pase 1 hora. Lleva a `https://salecosmeticos.tiendas.appvende.com/admin/reset-password?token=…`.
  Elige la contraseña nueva y entra al panel con ella.
- **Qué debes ver:** el panel de la tienda.
- **Si falla:** si dice que el enlace no es válido, venció, ya se usó o pediste otro después. Pide uno nuevo (paso 5) y
  usa solo el último correo.

## Casos especiales

### Otra persona con acceso al panel puede ver el envío fallido

Quien tenga una cuenta del panel de esa tienda con permiso para ver órdenes puede abrir **Envíos fallidos**
(`/admin/outbox`). Ahí aparecen los «Correo de restablecimiento de contraseña» que fallaron de forma definitiva
(`FAILED`), con su error, y los botones **Reintentar** y **Marcar resuelta**.

### Reintentar un envío fallido desde el servidor

Solo sirve para una fila `FAILED` cuyo enlace siga vigente (menos de 1 hora). En la práctica es más simple pedir un enlace
nuevo (paso 5). Si de todos modos lo necesitas:

1. Lee la clave de la plataforma en una variable, sin mostrarla:
   ```bash
   KEY="$(sudo sed -n 's/^PLATFORM_API_KEY=//p' /etc/uvostore/production.env | tail -n 1)"
   ```
2. Lista los envíos de acceso fallidos de la tienda:
   ```bash
   curl -s "http://127.0.0.1:8082/api/platform/access-emails/failed?storeId=<id-tienda>" -H "X-Platform-Key: $KEY"
   ```
3. Reintenta el que corresponda, con el `id` de la lista:
   ```bash
   curl -s -X POST "http://127.0.0.1:8082/api/platform/access-emails/<id>/retry" -H "X-Platform-Key: $KEY" -H 'X-Platform-Operator: <tu-nombre>'
   ```
4. Borra la clave de la sesión:
   ```bash
   unset KEY
   ```

Si la respuesta es `404`, la llamada no salió del propio servidor: la API de la plataforma solo responde desde las
direcciones de `PLATFORM_ALLOWED_NETWORKS` (por omisión, `127.0.0.1`). Si es `401`, la clave no se leyó bien: revisa
el paso 1 de esta sección.

### Último recurso: recuperar el acceso del dueño

Solo para la cuenta del **dueño** de la tienda, cuando nada de lo anterior funciona o su correo ya no existe. Deja la
cuenta del dueño como recién creada: **sin contraseña y con todas sus sesiones cerradas**. Después le envía una invitación
nueva por el mismo servidor de correo. Por eso, antes hay que tener el correo funcionando (pasos 8 a 14).

```bash
KEY="$(sudo sed -n 's/^PLATFORM_API_KEY=//p' /etc/uvostore/production.env | tail -n 1)"
curl -s -X POST "http://127.0.0.1:8082/api/platform/stores/<id-tienda>/owner/access-recovery" \
  -H "X-Platform-Key: $KEY" -H 'X-Platform-Operator: <tu-nombre>' -H 'Content-Type: application/json' -d '{}'
unset KEY
```

- Con `-d '{}'` la invitación va al correo actual del dueño.
- Con `-d '{"email":"<correo-nuevo>"}'` además le cambia el correo.
- Dos llamadas seguidas con el mismo correo no envían dos invitaciones: hay una espera entre reenvíos. Cambiar el correo
  no espera.
- Queda registrado en la auditoría de la plataforma, con el nombre de `X-Platform-Operator`.

## Para recordar

- La pantalla de «¿Olvidaste tu contraseña?» dice siempre lo mismo, a propósito.
- El enlace dura 1 hora y sirve una vez. Pedir otro anula el anterior.
- Límites: 3 solicitudes cada 5 minutos desde la misma conexión, y 20 por correo cada 15 minutos.
- La alerta `UvoStoreCorreosDeAccesoDetenidos` avisa cuando un correo de acceso lleva más de 10 minutos en la cola (ver
  «Correos de acceso detenidos» en `docs/observabilidad.md`).
