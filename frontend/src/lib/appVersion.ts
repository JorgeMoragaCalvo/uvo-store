// VERSION-01. Inyectada en el build por vite.config.ts (y en los tests por vitest.config.ts) desde
// frontend/package.json. Sin build de Vite, "dev".
export const APP_VERSION: string = import.meta.env.VITE_APP_VERSION ?? 'dev'
