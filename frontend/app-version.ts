import { readFileSync } from 'node:fs'
import path from 'node:path'

// VERSION-01. La versión que muestra el panel (pie del login) sale de "version" en frontend/package.json, el lugar
// estándar de un proyecto npm: se sube con `npm version patch|minor|major --no-git-tag-version` y entra en el commit
// como cualquier cambio. VITE_APP_VERSION en el entorno de build la reemplaza, por si un pipeline quiere fijarla.
// Lo usan vite.config.ts y vitest.config.ts, para que los tests vean la misma versión que el build.
export function appVersion(env: Record<string, string | undefined> = process.env): string {
  const override = env.VITE_APP_VERSION?.trim()
  if (override) return override.replace(/^v/i, '')
  const pkg = JSON.parse(readFileSync(path.resolve(import.meta.dirname, 'package.json'), 'utf8')) as { version?: string }
  return pkg.version ?? '0.0.0'
}
