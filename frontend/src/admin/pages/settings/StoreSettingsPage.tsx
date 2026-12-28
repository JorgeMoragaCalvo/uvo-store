import { useEffect, useState } from 'react'
import type { FormEvent } from 'react'
import { toast } from 'sonner'
import { Button } from '@/components/ui/button'
import { Input } from '@/components/ui/input'
import { Label } from '@/components/ui/label'
import { Textarea } from '@/components/ui/textarea'
import { Switch } from '@/components/ui/switch'
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '@/components/ui/card'
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from '@/components/ui/select'
import {
  AlertDialog,
  AlertDialogAction,
  AlertDialogCancel,
  AlertDialogContent,
  AlertDialogDescription,
  AlertDialogFooter,
  AlertDialogHeader,
  AlertDialogTitle,
  AlertDialogTrigger,
} from '@/components/ui/alert-dialog'
import LoadFailed from '@/admin/components/LoadFailed'
import adminApi from '@/admin/services/adminApi'
import { useAdminStoreSettingsStore } from '@/admin/stores/useAdminStoreSettingsStore'
import type { BusinessTypeDto, StoreSettingsDto, SuggestedBenefit } from '@/admin/types/admin'
import { MIN_CONTRAST, contrastRatio, formatRatio } from '@/utils/contrast'
import { BENEFIT_ICONS, benefitIconEmoji, isBenefitIcon } from '@/utils/benefitIcons'
import { ImageHelp, ImageHint } from '@/admin/components/ImageGuidance'
import NewImagesPreview from '@/admin/components/NewImagesPreview'
import BusinessTypeCard from '@/admin/pages/settings/BusinessTypeCard'
import HomeSectionsHelp from '@/admin/pages/settings/HomeSectionsHelp'
import PaletteSuggestions from '@/admin/pages/settings/PaletteSuggestions'

type BrandColor = 'primaryColor' | 'secondaryColor' | 'accentColor' | 'darkColor'

// GAP-19. Cómo usa la tienda cada color, y contra qué tiene que contrastar. Es un aviso y no un bloqueo: el
// comerciante puede guardar su color de marca igual, sabiendo que esos textos no llegan al mínimo de WCAG AA.
// `hint` va bajo cada color: sin él no se sabía para qué servía cada uno, ni por qué se sugieren esos tonos.
const COLOR_ROLES: Record<BrandColor, { against: (form: StoreSettingsDto) => string; use: string; hint: string }> = {
  primaryColor: {
    against: () => '#ffffff',
    use: 'el texto blanco de los botones y los enlaces sobre fondo blanco',
    hint: 'Botones y enlaces.',
  },
  secondaryColor: {
    against: () => '#ffffff',
    use: 'las descripciones y categorías sobre fondo blanco',
    hint: 'Textos de descripciones, categorías y menú.',
  },
  accentColor: {
    against: (form) => form.darkColor,
    use: 'la etiqueta «Destacado», con texto en el color oscuro',
    hint: 'Etiqueta «Destacado» y fondo de Ofertas.',
  },
  darkColor: {
    against: () => '#ffffff',
    use: 'los títulos y precios sobre fondo blanco',
    hint: 'Títulos, precios y el texto de «Destacado».',
  },
}

function contrastWarning(key: BrandColor, form: StoreSettingsDto): string | null {
  const { against, use } = COLOR_ROLES[key]
  const ratio = contrastRatio(form[key], against(form))
  if (ratio === null || ratio >= MIN_CONTRAST) return null
  return `Contraste bajo (${formatRatio(ratio)}; el mínimo es 4,5:1): cuesta leer ${use}.`
}

function Toggle({ id, label, checked, onChange }: { id: string; label: string; checked: boolean; onChange: (v: boolean) => void }) {
  return (
    <div className="flex items-center justify-between rounded-md border px-3 py-2">
      <Label htmlFor={id}>{label}</Label>
      <Switch id={id} checked={checked} onCheckedChange={onChange} />
    </div>
  )
}

const SHOW_COUNT = 'Cantidad a mostrar'

/**
 * Un número de «Secciones del home», con su etiqueta visible: antes solo tenía un texto de ejemplo, que desaparece
 * apenas el campo tiene valor, y se veían cifras sueltas. Cuando varias filas comparten la etiqueta, `section` las
 * distingue para el lector de pantalla, y el nombre accesible empieza con el texto visible.
 */
function NumberField({
  id,
  label,
  section,
  value,
  onChange,
}: {
  id: string
  label: string
  section?: string
  value: number
  onChange: (v: number) => void
}) {
  return (
    <div className="flex flex-col gap-2">
      <Label htmlFor={id}>{label}</Label>
      <Input
        id={id}
        type="number"
        aria-label={section ? `${label}: ${section}` : undefined}
        value={value}
        onChange={(e) => onChange(Number(e.target.value))}
      />
    </div>
  )
}

/**
 * El ícono de un beneficio. Antes se escribía a mano: un nombre que no existía se guardaba sin aviso, y la tienda
 * mostraba ✔️. Un valor vacío o desconocido se ve en blanco, con un texto que dice lo que dibuja la tienda (así se nota
 * después de «Vaciar»), y se guarda igual hasta que se elija otro.
 */
function BenefitIconSelect({ n, value, onChange }: { n: number; value: string | null; onChange: (v: string) => void }) {
  return (
    <Select value={isBenefitIcon(value) ? value : ''} onValueChange={onChange}>
      <SelectTrigger aria-label={`Beneficio ${n}: ícono`} className="w-full">
        <SelectValue placeholder={`Sin elegir (se ve ${benefitIconEmoji(null)})`} />
      </SelectTrigger>
      <SelectContent>
        {BENEFIT_ICONS.map((icon) => (
          <SelectItem key={icon.key} value={icon.key}>
            <span aria-hidden="true">{icon.emoji}</span>
            {icon.label}
          </SelectItem>
        ))}
      </SelectContent>
    </Select>
  )
}

/** Los campos que se envían al guardar. Los usan el envío y la detección de cambios, para que no se desalineen. */
const FORM_FIELDS = [
  'storeName',
  'storeDescription',
  'primaryColor',
  'secondaryColor',
  'accentColor',
  'darkColor',
  'showHero',
  'heroAutoplaySpeed',
  'showCategories',
  'categoriesTitle',
  'categoriesLimit',
  'showNewProducts',
  'newProductsTitle',
  'newProductsLimit',
  'newProductsDays',
  'showFeaturedProducts',
  'featuredProductsTitle',
  'featuredProductsLimit',
  'showDeals',
  'dealsTitle',
  'dealsLimit',
  'showBenefits',
  'benefit1Icon',
  'benefit1Title',
  'benefit1Description',
  'benefit2Icon',
  'benefit2Title',
  'benefit2Description',
  'benefit3Icon',
  'benefit3Title',
  'benefit3Description',
  'benefit4Icon',
  'benefit4Title',
  'benefit4Description',
  'contactEmail',
  'contactPhone',
  'whatsappNumber',
  'facebookUrl',
  'instagramUrl',
  'twitterUrl',
  'tiktokUrl',
  'metaTitle',
  'metaDescription',
  'metaKeywords',
  'legalName',
  'legalTaxId',
  'legalAddress',
  'withdrawalRightExcluded',
] as const satisfies readonly (keyof StoreSettingsDto)[]

/** Un valor tal como viaja al servidor: un campo vacío y uno en null son lo mismo. */
function asSent(value: string | number | boolean | null): string {
  return value === null ? '' : String(value)
}

function hasChanges(form: StoreSettingsDto, saved: StoreSettingsDto): boolean {
  return FORM_FIELDS.some((key) => asSent(form[key]) !== asSent(saved[key]))
}

const BENEFITS = [1, 2, 3, 4] as const

export default function StoreSettingsPage() {
  const settings = useAdminStoreSettingsStore((state) => state.settings)
  const loading = useAdminStoreSettingsStore((state) => state.loading)
  const failed = useAdminStoreSettingsStore((state) => state.failed)
  const fetch = useAdminStoreSettingsStore((state) => state.fetch)
  // Sube con «Reintentar».
  const [attempt, setAttempt] = useState(0)
  // Etapa 4 por rubro. Aquí y no en la tarjeta: los beneficios sugeridos los usa el formulario. Si no carga, la página
  // sigue sirviendo sin la tarjeta.
  const [business, setBusiness] = useState<BusinessTypeDto | null>(null)

  useEffect(() => {
    fetch().catch(() => toast.error('No se pudo cargar la configuración de la tienda'))
    adminApi.businessType.get().then(setBusiness).catch(() => toast.error('No se pudo cargar el rubro de la tienda'))
  }, [fetch, attempt])

  if (failed) {
    return (
      <div>
        <h1 className="text-2xl font-semibold">Configuración de tienda</h1>
        <LoadFailed message="No se pudo cargar la configuración de la tienda." onRetry={() => setAttempt((count) => count + 1)} />
      </div>
    )
  }

  if (loading || !settings) {
    return <p className="text-muted-foreground">Cargando…</p>
  }

  // Keyed by the fact settings just loaded, so local form state initializes fresh instead of
  // needing an effect to resync it whenever the store's `settings` object changes.
  return (
    <div className="flex flex-col gap-4">
      <h1 className="text-2xl font-semibold">Configuración de tienda</h1>
      {business && <BusinessTypeCard business={business} onChange={setBusiness} />}
      <StoreSettingsForm key="loaded" initial={settings} suggestedBenefits={business?.benefits ?? []} />
    </div>
  )
}

function StoreSettingsForm({
  initial,
  suggestedBenefits,
}: {
  initial: StoreSettingsDto
  suggestedBenefits: SuggestedBenefit[]
}) {
  const update = useAdminStoreSettingsStore((state) => state.update)
  // Lo último guardado: es a lo que vuelve «Descartar cambios», y contra lo que se ve si hay cambios.
  const [saved, setSaved] = useState<StoreSettingsDto>(initial)
  const [form, setForm] = useState<StoreSettingsDto>(initial)
  const [logo, setLogo] = useState<File | null>(null)
  const [favicon, setFavicon] = useState<File | null>(null)
  // Los campos de archivo no se pueden vaciar desde el estado: se rehacen cambiándoles la key. Una por campo, para que
  // «Quitar» en uno no vacíe el otro.
  const [logoInputKey, setLogoInputKey] = useState(0)
  const [faviconInputKey, setFaviconInputKey] = useState(0)
  const [saving, setSaving] = useState(false)

  const dirty = logo !== null || favicon !== null || hasChanges(form, saved)

  function set<K extends keyof StoreSettingsDto>(key: K, value: StoreSettingsDto[K]) {
    setForm((prev) => ({ ...prev, [key]: value }))
  }

  function resetTo(values: StoreSettingsDto) {
    setForm(values)
    setLogo(null)
    setFavicon(null)
    setLogoInputKey((k) => k + 1)
    setFaviconInputKey((k) => k + 1)
  }

  function isBenefitEmpty(n: (typeof BENEFITS)[number]): boolean {
    return !form[`benefit${n}Icon`] && !form[`benefit${n}Title`] && !form[`benefit${n}Description`]
  }

  function clearBenefit(n: (typeof BENEFITS)[number]) {
    set(`benefit${n}Icon`, null)
    set(`benefit${n}Title`, null)
    set(`benefit${n}Description`, null)
  }

  // Etapa 4 por rubro. Los sugeridos que la tienda no tiene ya, en los espacios vacíos. Solo cambia el formulario: son
  // promesas al comprador, y se publican cuando el comerciante las revisa y guarda.
  const emptyBenefits = BENEFITS.filter(isBenefitEmpty)
  const unusedSuggestions = suggestedBenefits.filter(
    ({ title }) => !BENEFITS.some((n) => form[`benefit${n}Title`]?.trim().toLowerCase() === title.toLowerCase()),
  )

  function fillBenefits() {
    emptyBenefits.forEach((n, index) => {
      const suggestion = unusedSuggestions[index]
      if (!suggestion) return
      set(`benefit${n}Icon`, suggestion.icon)
      set(`benefit${n}Title`, suggestion.title)
      set(`benefit${n}Description`, suggestion.description)
    })
  }

  async function handleSubmit(event: FormEvent) {
    event.preventDefault()
    setSaving(true)
    try {
      const data = new FormData()
      for (const key of FORM_FIELDS) data.append(key, asSent(form[key]))
      if (logo) data.append('newLogo', logo)
      if (favicon) data.append('newFavicon', favicon)

      await update(data)
      // update deja en el store la respuesta del servidor, con el logo y el favicon nuevos si se subieron: pasa a ser
      // lo último guardado, y el formulario la toma (antes la vista previa seguía mostrando el logo anterior).
      const updated = useAdminStoreSettingsStore.getState().settings ?? form
      setSaved(updated)
      resetTo(updated)
      toast.success('Configuración de tienda guardada')
    } catch (err) {
      const message = (err as { message?: string })?.message
      toast.error(message ?? 'No se pudo guardar la configuración')
    } finally {
      setSaving(false)
    }
  }

  return (
      <form className="flex flex-col gap-4" onSubmit={handleSubmit}>
        <Card>
          <CardHeader>
            <CardTitle>Identidad</CardTitle>
          </CardHeader>
          <CardContent className="flex flex-col gap-4">
            <div className="flex flex-col gap-2">
              <Label htmlFor="storeName">Nombre de la tienda</Label>
              <Input id="storeName" value={form.storeName} onChange={(e) => set('storeName', e.target.value)} />
            </div>
            <div className="flex flex-col gap-2">
              <Label htmlFor="storeDescription">Descripción</Label>
              <Textarea
                id="storeDescription"
                rows={3}
                value={form.storeDescription ?? ''}
                onChange={(e) => set('storeDescription', e.target.value)}
              />
            </div>
            <div className="grid grid-cols-1 gap-4 sm:grid-cols-2">
              <div className="flex flex-col gap-2">
                {form.storeLogo && <img src={form.storeLogo} alt="Logo actual" loading="lazy" className="h-10 w-auto object-contain" />}
                <div className="flex items-center gap-1">
                  <Label htmlFor="logo">{form.storeLogo ? 'Reemplazar logo' : 'Logo'}</Label>
                  <ImageHelp label="Logo" kind="logo" />
                </div>
                <Input
                  key={`logo-${logoInputKey}`}
                  id="logo"
                  type="file"
                  accept="image/*"
                  aria-describedby="logo-hint"
                  onChange={(e) => setLogo(e.target.files?.[0] ?? null)}
                />
                <ImageHint id="logo-hint" kind="logo" />
                <NewImagesPreview
                  files={logo ? [logo] : []}
                  shape="logo"
                  label="Nuevo logo"
                  note={form.storeLogo ? 'Reemplaza al logo actual al guardar.' : 'Logo nuevo, sin guardar.'}
                  onRemove={() => {
                    setLogo(null)
                    setLogoInputKey((k) => k + 1)
                  }}
                />
              </div>
              <div className="flex flex-col gap-2">
                {form.storeFavicon && <img src={form.storeFavicon} alt="Favicon actual" loading="lazy" className="size-8 object-contain" />}
                <div className="flex items-center gap-1">
                  <Label htmlFor="favicon">{form.storeFavicon ? 'Reemplazar favicon' : 'Favicon'}</Label>
                  <ImageHelp label="Favicon" kind="favicon" />
                </div>
                <Input
                  key={`favicon-${faviconInputKey}`}
                  id="favicon"
                  type="file"
                  accept="image/*"
                  aria-describedby="favicon-hint"
                  onChange={(e) => setFavicon(e.target.files?.[0] ?? null)}
                />
                <ImageHint id="favicon-hint" kind="favicon" />
                <NewImagesPreview
                  files={favicon ? [favicon] : []}
                  shape="icon"
                  label="Nuevo favicon"
                  note={form.storeFavicon ? 'Reemplaza al favicon actual al guardar.' : 'Favicon nuevo, sin guardar.'}
                  onRemove={() => {
                    setFavicon(null)
                    setFaviconInputKey((k) => k + 1)
                  }}
                />
              </div>
            </div>
          </CardContent>
        </Card>

        <Card>
          <CardHeader>
            <CardTitle>Colores de marca</CardTitle>
          </CardHeader>
          <CardContent className="flex flex-col gap-6">
            <div className="grid grid-cols-2 gap-4 sm:grid-cols-4">
              {(
                [
                  ['primaryColor', 'Primario'],
                  ['secondaryColor', 'Secundario'],
                  ['accentColor', 'Acento'],
                  ['darkColor', 'Oscuro'],
                ] as const
              ).map(([key, label]) => {
                const warning = contrastWarning(key, form)
                return (
                  <div key={key} className="flex flex-col gap-2">
                    <Label htmlFor={key}>{label}</Label>
                    <Input
                      id={key}
                      type="color"
                      value={form[key]}
                      aria-describedby={warning ? `${key}-use ${key}-contrast` : `${key}-use`}
                      onChange={(e) => set(key, e.target.value)}
                    />
                    <p id={`${key}-use`} className="text-xs text-muted-foreground">
                      {COLOR_ROLES[key].hint}
                    </p>
                    {warning && (
                      <p id={`${key}-contrast`} className="text-xs text-amber-800">
                        {warning}
                      </p>
                    )}
                  </div>
                )
              })}
            </div>
            <PaletteSuggestions
              primary={form.primaryColor}
              dark={form.darkColor}
              secondary={form.secondaryColor}
              accent={form.accentColor}
              onUse={(secondary, accent) => {
                set('secondaryColor', secondary)
                set('accentColor', accent)
              }}
            />
          </CardContent>
        </Card>

        <Card>
          <CardHeader>
            <div className="flex items-center gap-1">
              <CardTitle>Secciones del home</CardTitle>
              <HomeSectionsHelp />
            </div>
          </CardHeader>
          <CardContent className="flex flex-col gap-4">
            <Toggle id="showHero" label="Mostrar banner principal" checked={form.showHero} onChange={(v) => set('showHero', v)} />

            {/* Las filas se alinean abajo: los números llevan etiqueta encima, y el interruptor y el título no. */}
            <div className="grid grid-cols-1 gap-4 sm:grid-cols-3 sm:items-end">
              <Toggle id="showCategories" label="Mostrar categorías" checked={form.showCategories} onChange={(v) => set('showCategories', v)} />
              <Input
                placeholder="Título"
                aria-label="Título de la sección de categorías"
                value={form.categoriesTitle ?? ''}
                onChange={(e) => set('categoriesTitle', e.target.value)}
              />
              <NumberField
                id="categoriesLimit"
                label={SHOW_COUNT}
                section="categorías"
                value={form.categoriesLimit}
                onChange={(v) => set('categoriesLimit', v)}
              />
            </div>

            <div className="grid grid-cols-1 gap-4 sm:grid-cols-4 sm:items-end">
              <Toggle
                id="showNewProducts"
                label="Mostrar productos nuevos"
                checked={form.showNewProducts}
                onChange={(v) => set('showNewProducts', v)}
              />
              <Input placeholder="Título" aria-label="Título de la sección de productos nuevos" value={form.newProductsTitle ?? ''} onChange={(e) => set('newProductsTitle', e.target.value)} />
              <NumberField
                id="newProductsLimit"
                label={SHOW_COUNT}
                section="productos nuevos"
                value={form.newProductsLimit}
                onChange={(v) => set('newProductsLimit', v)}
              />
              <NumberField id="newProductsDays" label="Días como nuevo" value={form.newProductsDays} onChange={(v) => set('newProductsDays', v)} />
            </div>

            <div className="grid grid-cols-1 gap-4 sm:grid-cols-3 sm:items-end">
              <Toggle
                id="showFeaturedProducts"
                label="Mostrar destacados"
                checked={form.showFeaturedProducts}
                onChange={(v) => set('showFeaturedProducts', v)}
              />
              <Input
                placeholder="Título"
                aria-label="Título de la sección de destacados"
                value={form.featuredProductsTitle ?? ''}
                onChange={(e) => set('featuredProductsTitle', e.target.value)}
              />
              <NumberField
                id="featuredProductsLimit"
                label={SHOW_COUNT}
                section="destacados"
                value={form.featuredProductsLimit}
                onChange={(v) => set('featuredProductsLimit', v)}
              />
            </div>

            <div className="grid grid-cols-1 gap-4 sm:grid-cols-3 sm:items-end">
              <Toggle id="showDeals" label="Mostrar ofertas" checked={form.showDeals} onChange={(v) => set('showDeals', v)} />
              <Input placeholder="Título" aria-label="Título de la sección de ofertas" value={form.dealsTitle ?? ''} onChange={(e) => set('dealsTitle', e.target.value)} />
              <NumberField id="dealsLimit" label={SHOW_COUNT} section="ofertas" value={form.dealsLimit} onChange={(v) => set('dealsLimit', v)} />
            </div>

            <Toggle id="showBenefits" label="Mostrar banda de beneficios" checked={form.showBenefits} onChange={(v) => set('showBenefits', v)} />
          </CardContent>
        </Card>

        <Card>
          <CardHeader>
            <CardTitle>Beneficios</CardTitle>
            <CardDescription>Un beneficio sin título no aparece en la tienda.</CardDescription>
            {suggestedBenefits.length > 0 && (
              <div className="flex flex-col items-start gap-2 pt-2">
                <Button
                  type="button"
                  variant="outline"
                  size="sm"
                  aria-describedby="benefits-hint"
                  disabled={emptyBenefits.length === 0 || unusedSuggestions.length === 0}
                  onClick={fillBenefits}
                >
                  Usar los sugeridos
                </Button>
                <p id="benefits-hint" className="text-xs text-muted-foreground">
                  Llena los que están vacíos con los de tu rubro. Deja solo los que tu tienda cumple: se publican al guardar
                  los cambios.
                </p>
              </div>
            )}
          </CardHeader>
          <CardContent className="grid grid-cols-1 gap-4 sm:grid-cols-2">
            {BENEFITS.map((n) => (
              <div key={n} role="group" aria-labelledby={`benefit-${n}-label`} className="flex flex-col gap-2 rounded-md border p-3">
                <div className="flex items-center justify-between gap-2">
                  <Label id={`benefit-${n}-label`}>Beneficio {n}</Label>
                  {/* Sin confirmación: no se aplica hasta «Guardar cambios», y «Descartar cambios» lo revierte. */}
                  <Button
                    type="button"
                    variant="ghost"
                    size="xs"
                    aria-label={`Vaciar beneficio ${n}`}
                    disabled={isBenefitEmpty(n)}
                    onClick={() => clearBenefit(n)}
                  >
                    Vaciar
                  </Button>
                </div>
                <BenefitIconSelect n={n} value={form[`benefit${n}Icon`]} onChange={(v) => set(`benefit${n}Icon`, v)} />
                <Input
                  placeholder="Título"
                  aria-label={`Beneficio ${n}: título`}
                  value={form[`benefit${n}Title`] ?? ''}
                  onChange={(e) => set(`benefit${n}Title`, e.target.value)}
                />
                <Input
                  placeholder="Descripción"
                  aria-label={`Beneficio ${n}: descripción`}
                  value={form[`benefit${n}Description`] ?? ''}
                  onChange={(e) => set(`benefit${n}Description`, e.target.value)}
                />
              </div>
            ))}
          </CardContent>
        </Card>

        <Card>
          <CardHeader>
            <CardTitle>Contacto y redes</CardTitle>
            {/* El pie arma el enlace del perfil con cualquiera de los dos (utils/socialLinks). */}
            <CardDescription>En cada red, escribe tu usuario (@tienda) o pega el enlace de tu perfil.</CardDescription>
          </CardHeader>
          <CardContent className="grid grid-cols-1 gap-4 sm:grid-cols-2">
            <Input placeholder="Email de contacto" aria-label="Email de contacto" value={form.contactEmail ?? ''} onChange={(e) => set('contactEmail', e.target.value)} />
            <Input placeholder="Teléfono de contacto" aria-label="Teléfono de contacto" value={form.contactPhone ?? ''} onChange={(e) => set('contactPhone', e.target.value)} />
            <Input placeholder="WhatsApp" aria-label="WhatsApp" value={form.whatsappNumber ?? ''} onChange={(e) => set('whatsappNumber', e.target.value)} />
            <Input placeholder="Facebook" aria-label="Facebook" value={form.facebookUrl ?? ''} onChange={(e) => set('facebookUrl', e.target.value)} />
            <Input placeholder="Instagram" aria-label="Instagram" value={form.instagramUrl ?? ''} onChange={(e) => set('instagramUrl', e.target.value)} />
            <Input placeholder="Twitter / X" aria-label="Twitter / X" value={form.twitterUrl ?? ''} onChange={(e) => set('twitterUrl', e.target.value)} />
            <Input placeholder="TikTok" aria-label="TikTok" value={form.tiktokUrl ?? ''} onChange={(e) => set('tiktokUrl', e.target.value)} />
          </CardContent>
        </Card>

        {/* GAP-18. Las páginas legales identifican al vendedor con estos datos, en vez de un texto igual para todas las tiendas. */}
        <Card>
          <CardHeader>
            <CardTitle>Información legal</CardTitle>
          </CardHeader>
          <CardContent className="flex flex-col gap-4">
            <p className="text-sm text-muted-foreground">
              Se muestran en las páginas legales y en el pie de la tienda. Complétalos antes de publicar: la ley exige
              que el comprador pueda identificar al vendedor.
            </p>
            <div className="grid grid-cols-1 gap-4 sm:grid-cols-2">
              <div className="flex flex-col gap-2">
                <Label htmlFor="legalName">Razón social</Label>
                <Input id="legalName" value={form.legalName ?? ''} onChange={(e) => set('legalName', e.target.value)} />
              </div>
              <div className="flex flex-col gap-2">
                <Label htmlFor="legalTaxId">RUT</Label>
                <Input
                  id="legalTaxId"
                  placeholder="76.123.456-0"
                  value={form.legalTaxId ?? ''}
                  onChange={(e) => set('legalTaxId', e.target.value)}
                />
              </div>
            </div>
            <div className="flex flex-col gap-2">
              <Label htmlFor="legalAddress">Domicilio</Label>
              <Input id="legalAddress" value={form.legalAddress ?? ''} onChange={(e) => set('legalAddress', e.target.value)} />
            </div>
            <Toggle
              id="withdrawalRightExcluded"
              label="Excluir el derecho a retracto"
              checked={form.withdrawalRightExcluded}
              onChange={(v) => set('withdrawalRightExcluded', v)}
            />
            <p className="text-sm text-muted-foreground">
              Apagado, el comprador puede retractarse dentro de 10 días desde que recibe el producto. Si lo excluyes, la
              política de devoluciones lo dirá expresamente. Consúltalo con tu asesoría legal antes de cambiarlo.
            </p>
          </CardContent>
        </Card>

        <Card>
          <CardHeader>
            <CardTitle>SEO</CardTitle>
          </CardHeader>
          <CardContent className="flex flex-col gap-4">
            <Input placeholder="Meta título" aria-label="Meta título" value={form.metaTitle ?? ''} onChange={(e) => set('metaTitle', e.target.value)} />
            <Input placeholder="Meta descripción" aria-label="Meta descripción" value={form.metaDescription ?? ''} onChange={(e) => set('metaDescription', e.target.value)} />
            <Input placeholder="Meta keywords" aria-label="Meta keywords" value={form.metaKeywords ?? ''} onChange={(e) => set('metaKeywords', e.target.value)} />
          </CardContent>
        </Card>

        <div className="flex justify-end gap-2">
          {/* No hay lista a la que volver, como en los otros formularios: «Cancelar» aquí es volver a lo último guardado. */}
          <AlertDialog>
            <AlertDialogTrigger asChild>
              <Button type="button" variant="outline" disabled={!dirty || saving}>
                Descartar cambios
              </Button>
            </AlertDialogTrigger>
            <AlertDialogContent>
              <AlertDialogHeader>
                <AlertDialogTitle>¿Descartar los cambios?</AlertDialogTitle>
                <AlertDialogDescription>Lo que cambiaste desde la última vez que guardaste se pierde.</AlertDialogDescription>
              </AlertDialogHeader>
              <AlertDialogFooter>
                <AlertDialogCancel>Seguir editando</AlertDialogCancel>
                <AlertDialogAction onClick={() => resetTo(saved)}>Descartar</AlertDialogAction>
              </AlertDialogFooter>
            </AlertDialogContent>
          </AlertDialog>
          <Button type="submit" disabled={saving}>
            {saving ? 'Guardando…' : 'Guardar cambios'}
          </Button>
        </div>
      </form>
  )
}
