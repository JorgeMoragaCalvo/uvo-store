package org.uvo.uvostore.service.catalog;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.uvo.uvostore.entity.catalog.Attribute;
import org.uvo.uvostore.entity.catalog.AttributeValue;
import org.uvo.uvostore.entity.catalog.SpecFilter;
import org.uvo.uvostore.entity.catalog.SpecKeys;
import org.uvo.uvostore.entity.catalog.enums.AttributeType;
import org.uvo.uvostore.entity.tenant.Store;
import org.uvo.uvostore.entity.tenant.enums.BusinessType;
import org.uvo.uvostore.repository.AttributeRepository;
import org.uvo.uvostore.repository.SpecFilterRepository;
import org.uvo.uvostore.repository.StoreRepository;
import org.uvo.uvostore.security.TenantContext;
import org.uvo.uvostore.service.catalog.BusinessTemplate.SuggestedAttribute;
import org.uvo.uvostore.service.catalog.BusinessTemplate.SuggestedValue;
import org.uvo.uvostore.service.catalog.BusinessTypeDto.MissingAttribute;

import java.util.ArrayList;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Etapa 4 por rubro. Agrega a una tienda lo que le falta de la plantilla de su rubro.
 *
 * <p>Solo agrega: no borra, no renombra y no cambia el tipo ni el color de lo que ya existe. Lo que el panel anuncia en
 * el diálogo y lo que se crea salen del mismo cálculo ({@link #missingIn}), para que no digan cosas distintas.
 */
@Service
public class BusinessTemplateServiceImpl implements BusinessTemplateService {

    /** Lo que falta de un atributo sugerido. {@code attribute} es null si la tienda no lo tiene. */
    private record Gap(SuggestedAttribute suggested, Attribute attribute, List<SuggestedValue> values) {
    }

    private record Missing(List<Gap> attributes, List<String> filters) {
    }

    private final BusinessTemplates templates;
    private final StoreRepository storeRepository;
    private final AttributeRepository attributeRepository;
    private final SpecFilterRepository specFilterRepository;

    public BusinessTemplateServiceImpl(BusinessTemplates templates, StoreRepository storeRepository,
                                       AttributeRepository attributeRepository,
                                       SpecFilterRepository specFilterRepository) {
        this.templates = templates;
        this.storeRepository = storeRepository;
        this.attributeRepository = attributeRepository;
        this.specFilterRepository = specFilterRepository;
    }

    @Override
    @Transactional(readOnly = true)
    public BusinessTypeDto current() {
        return toDto(TenantContext.requireCurrent());
    }

    @Override
    @Transactional
    public BusinessTypeDto changeType(BusinessType type) {
        Store store = lockCurrent();
        store.setBusinessType(type);
        return toDto(store);
    }

    // El cerrojo de la tienda pone en fila dos clics simultáneos: sin él, el segundo no ve lo que crea el primero y choca
    // con UNIQUE (store_id, slug).
    @Override
    @Transactional
    public BusinessTypeDto addSuggestions() {
        Store store = lockCurrent();
        applyTo(store);
        return toDto(store);
    }

    @Override
    @Transactional(readOnly = true)
    public List<String> suggestedSpecs() {
        return templates.of(TenantContext.requireCurrent().getBusinessType()).specs();
    }

    @Override
    @Transactional
    public void applyTo(Store store) {
        Missing missing = missingIn(store);
        missing.attributes().forEach(gap -> fill(store, gap));
        int position = specFilterRepository.findByStoreIdOrderBySortOrderAsc(store.getId()).stream()
                .mapToInt(SpecFilter::getSortOrder).max().orElse(0);
        for (String name : missing.filters()) {
            specFilterRepository.save(SpecFilter.builder()
                    .store(store).name(name).nameKey(SpecKeys.nameKey(name)).sortOrder(++position).build());
        }
    }

    private Store lockCurrent() {
        Long storeId = TenantContext.requireStoreId();
        return storeRepository.findLockedById(storeId)
                .orElseThrow(() -> new NoSuchElementException("Store " + storeId + " not found"));
    }

    private BusinessTypeDto toDto(Store store) {
        Missing missing = missingIn(store);
        return new BusinessTypeDto(store.getBusinessType(),
                missing.attributes().stream()
                        .map(gap -> new MissingAttribute(
                                gap.attribute() == null ? gap.suggested().name() : gap.attribute().getName(),
                                gap.attribute() != null, gap.values()))
                        .toList(),
                missing.filters(), templates.of(store.getBusinessType()).benefits());
    }

    private Missing missingIn(Store store) {
        BusinessTemplate template = templates.of(store.getBusinessType());
        if (template.attributes().isEmpty() && template.filters().isEmpty()) {
            return new Missing(List.of(), List.of());
        }

        List<Attribute> attributes = attributeRepository.findByStoreIdOrderByNameAsc(store.getId());
        List<Gap> gaps = new ArrayList<>();
        for (SuggestedAttribute suggested : template.attributes()) {
            Attribute attribute = find(attributes, suggested.name());
            List<SuggestedValue> values = suggested.values().stream()
                    .filter(value -> attribute == null || accepts(attribute, value)).toList();
            if (attribute == null || !values.isEmpty()) {
                gaps.add(new Gap(suggested, attribute, values));
            }
        }

        Set<String> filtering = specFilterRepository.findByStoreIdOrderBySortOrderAsc(store.getId()).stream()
                .map(SpecFilter::getNameKey).collect(Collectors.toSet());
        List<String> filters = template.filters().stream()
                .filter(name -> !filtering.contains(SpecKeys.nameKey(name)))
                .limit(Math.max(0, SpecFilterServiceImpl.MAX_FILTERS - filtering.size()))
                .toList();
        return new Missing(gaps, filters);
    }

    /** Por su slug, que no cambia al renombrarlo, o por el nombre que tiene hoy. */
    private static Attribute find(List<Attribute> attributes, String name) {
        String slug = AttributeServiceImpl.slugOf(name);
        return attributes.stream().filter(attribute -> slug.equals(attribute.getSlug())).findFirst()
                .or(() -> attributes.stream()
                        .filter(attribute -> slug.equals(AttributeServiceImpl.slugOf(attribute.getName()))).findFirst())
                .orElse(null);
    }

    /** Si a ese atributo le falta el valor. Uno de tipo color no admite valores sin color. */
    private static boolean accepts(Attribute attribute, SuggestedValue value) {
        if (attribute.getType() == AttributeType.SWATCH && value.colorHex() == null) {
            return false;
        }
        return attribute.getValues().stream().noneMatch(existing -> matches(existing, value));
    }

    private static boolean matches(AttributeValue existing, SuggestedValue value) {
        String slug = AttributeServiceImpl.slugOf(value.value());
        return slug.equals(existing.getSlug()) || slug.equals(AttributeServiceImpl.slugOf(existing.getValue()));
    }

    private void fill(Store store, Gap gap) {
        Attribute attribute = gap.attribute();
        if (attribute == null) {
            attribute = Attribute.builder()
                    .store(store)
                    .name(gap.suggested().name())
                    .slug(AttributeServiceImpl.slugOf(gap.suggested().name()))
                    .type(gap.suggested().type())
                    .build();
        }
        List<AttributeValue> ordered = new ArrayList<>(attribute.getValues().stream()
                .sorted(VariantOptions.valueOrder()).toList());
        boolean templateOrder = followsTemplate(ordered, gap.suggested().values());
        for (SuggestedValue missing : gap.values()) {
            AttributeValue value = AttributeValue.builder()
                    .store(store)
                    .attribute(attribute)
                    .value(missing.value())
                    .slug(AttributeServiceImpl.slugOf(missing.value()))
                    .colorHex(missing.colorHex())
                    .build();
            ordered.add(templateOrder ? positionOf(missing, ordered, gap.suggested().values()) : ordered.size(), value);
            attribute.getValues().add(value);
        }
        for (int i = 0; i < ordered.size(); i++) {
            ordered.get(i).setSortOrder(i + 1);
        }
        attributeRepository.save(attribute);
    }

    /** Si los valores que la tienda ya tiene van en el orden de la plantilla. Si no, se respeta el suyo. */
    private static boolean followsTemplate(List<AttributeValue> ordered, List<SuggestedValue> template) {
        int last = -1;
        for (AttributeValue value : ordered) {
            int index = indexIn(template, value);
            if (index >= 0 && index < last) {
                return false;
            }
            last = Math.max(last, index);
        }
        return true;
    }

    /**
     * Dónde va un valor nuevo: después del que lo precede en la plantilla o, si la tienda no tiene ninguno de los
     * anteriores, antes del que lo sigue. A S, M, L les entra XS al principio y XL después de L.
     */
    private static int positionOf(SuggestedValue value, List<AttributeValue> ordered, List<SuggestedValue> template) {
        int own = template.indexOf(value);
        int before = -1;
        int after = -1;
        for (int i = 0; i < ordered.size(); i++) {
            int index = indexIn(template, ordered.get(i));
            if (index >= 0 && index < own) {
                before = i;
            } else if (index > own && after < 0) {
                after = i;
            }
        }
        return before >= 0 ? before + 1 : after >= 0 ? after : ordered.size();
    }

    private static int indexIn(List<SuggestedValue> template, AttributeValue value) {
        for (int i = 0; i < template.size(); i++) {
            if (matches(value, template.get(i))) {
                return i;
            }
        }
        return -1;
    }
}
