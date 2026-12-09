#!/usr/bin/env bash
# DEPLOY-01. Recibe un despliegue de main desde GitHub Actions (.github/workflows/deploy-production.yml).
#
# Se instala como /usr/local/sbin/uvostore-desplegar (root:root, 0755), y es lo ÚNICO que el usuario de despliegue
# puede ejecutar con sudo (/etc/sudoers.d/uvostore-deploy). El runner self-hosted del VPS corre como ese usuario y
# el job deploy deja en ~/entrantes/<versión>/ tres archivos:
#   uvo-store-<versión>.jar, frontend-dist-<versión>-production.zip y SHA256SUMS
# y llama:
#   sudo /usr/local/sbin/uvostore-desplegar <versión>
#
# Qué protege, porque cualquier job que corra en el runner controla sus argumentos y sus archivos:
#   - La versión tiene un formato fijo (main-<12 dígitos>-<sha corto>): no hay rutas ni opciones que inyectar.
#   - Los scripts que corren como root salen de OPS_DIR, una copia de ops/ que es de root y se actualiza a mano. No
#     se ejecuta nada de lo que se sube: lo subido son solo el jar, el zip y sus sumas.
#   - Los archivos se copian a una carpeta de root antes de verificarlos, y un enlace simbólico se rechaza: sin eso,
#     un enlace a un archivo de root terminaría copiado y publicado como si fuera el jar.
#   - SHA256SUMS viene del mismo origen que los archivos, así que comprueba integridad (que no se corrompieron al
#     subir), no autenticidad. La autenticidad depende de qué workflows llegan al runner: por eso los pull requests
#     desde forks tienen que esperar aprobación (Settings > Actions > General).
#
# El despliegue en sí son los scripts de siempre: desplegar-backend.sh (cambio atómico, readiness, y la exigencia de
# respaldo si el jar trae migraciones) y publicar-frontend.sh. Si el backend no queda listo, el frontend no se publica
# y el workflow falla con el final del log.
set -euo pipefail

AMBIENTE="${UVOSTORE_DESPLIEGUE_AMBIENTE:-production}"
USUARIO_DESPLIEGUE="${UVOSTORE_DESPLIEGUE_USUARIO:-uvostore-deploy}"
OPS_DIR="${UVOSTORE_OPS_DIR:-/opt/uvostore-ops/ops}"

die() {
    echo "uvostore-desplegar: $*" >&2
    exit 1
}

[ "$(id -u)" -eq 0 ] || die "hay que ejecutarlo con sudo"
[ $# -eq 1 ] || die "uso: $0 <versión>"
VERSION="$1"
[[ "$VERSION" =~ ^main-[0-9]{12}-[0-9a-f]{7}$ ]] || die "versión con formato inesperado: $VERSION"

# Los scripts tienen que ser de root y nadie más puede escribirlos; si no, cualquiera que los cambie se vuelve root.
for script in "$OPS_DIR/servidor/desplegar-backend.sh" "$OPS_DIR/servidor/comun.sh" "$OPS_DIR/nginx/publicar-frontend.sh"; do
    [ -f "$script" ] && [ ! -L "$script" ] || die "falta $script (instala la copia de ops/ en $(dirname "$OPS_DIR"))"
    [ "$(stat -c '%u' "$script")" = 0 ] || die "$script no es de root"
    [ $(( 0$(stat -c '%a' "$script") & 022 )) -eq 0 ] || die "$script lo puede escribir alguien que no es root"
done

ENTRADA="/home/$USUARIO_DESPLIEGUE/entrantes/$VERSION"
JAR="uvo-store-$VERSION.jar"
ZIP="frontend-dist-$VERSION-$AMBIENTE.zip"
[ -d "$ENTRADA" ] && [ ! -L "$ENTRADA" ] || die "no existe $ENTRADA"

TRABAJO="$(mktemp -d /root/uvostore-despliegue.XXXXXX)"
trap 'rm -rf "$TRABAJO"' EXIT
for archivo in "$JAR" "$ZIP" SHA256SUMS; do
    origen="$ENTRADA/$archivo"
    [ -f "$origen" ] && [ ! -L "$origen" ] || die "falta $origen, o es un enlace simbólico"
    install -m 600 -o root -g root "$origen" "$TRABAJO/$archivo"
done

cd "$TRABAJO"
echo "uvostore-desplegar: $VERSION en $AMBIENTE"
bash "$OPS_DIR/servidor/desplegar-backend.sh" "$JAR" "$AMBIENTE" SHA256SUMS
bash "$OPS_DIR/nginx/publicar-frontend.sh" "$ZIP" "/srv/uvostore-$AMBIENTE/frontend" SHA256SUMS

rm -rf "$ENTRADA"
echo "uvostore-desplegar: $VERSION desplegada"
