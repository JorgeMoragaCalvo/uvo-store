// Los topes del servidor: spring.servlet.multipart.* y client_max_body_size de nginx.
//
// Cuando un envío los pasa, el servidor corta la conexión a mitad de la subida y el navegador no recibe respuesta: el
// panel decía «No pudimos conectar con la tienda» y el comerciante revisaba su internet. Desde un celular es fácil
// llegar, porque cada foto pesa varios MB. Por eso se revisa antes de enviar.
const MB = 1024 * 1024
const MAX_FILE_MB = 10
const MAX_REQUEST_MB = 25
/** Lo que agrega cada campo del formulario además de su valor: el separador y sus cabeceras. */
const PART_OVERHEAD = 300

export class UploadTooLargeError extends Error {}

/** En MB con un decimal, hacia arriba: «pesa 10 MB y el máximo es 10 MB» no se entendería. */
function megabytes(bytes: number): string {
  return (Math.ceil((bytes / MB) * 10) / 10).toLocaleString('es-CL')
}

/** Por qué el servidor no recibiría este formulario, o null si lo recibe. */
export function uploadSizeError(data: FormData): string | null {
  let files = 0
  let request = 0
  for (const value of data.values()) {
    request += PART_OVERHEAD
    if (typeof value === 'string') {
      request += new Blob([value]).size
      continue
    }
    if (value.size > MAX_FILE_MB * MB) {
      return `«${value.name}» pesa ${megabytes(value.size)} MB y cada imagen puede pesar hasta ${MAX_FILE_MB} MB.`
    }
    files += value.size
    request += value.size
  }
  if (request <= MAX_REQUEST_MB * MB) return null
  return `Las imágenes suman ${megabytes(files)} MB y se pueden guardar hasta ${MAX_REQUEST_MB} MB a la vez. Guarda con menos y agrega las demás después.`
}
