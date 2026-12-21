package org.uvo.uvostore.service.catalog;

import org.uvo.uvostore.repository.ProductVariationAttributeRepository;
import org.uvo.uvostore.service.BusinessException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.uvo.uvostore.entity.catalog.Attribute;
import org.uvo.uvostore.entity.catalog.AttributeValue;
import org.uvo.uvostore.entity.catalog.enums.AttributeType;
import org.uvo.uvostore.repository.AttributeRepository;
import org.uvo.uvostore.repository.AttributeValueRepository;
import org.uvo.uvostore.security.TenantContext;

import java.text.Normalizer;
import java.util.List;
import java.util.Locale;
import java.util.NoSuchElementException;
import java.util.regex.Pattern;

/**
 * Los atributos de la tienda («Talla», «Color») y sus valores.
 *
 * <p>Etapa 1 por rubro: el panel los administra por primera vez. Antes un slug vacío o repetido llegaba a la base como un
 * 500, un tipo desconocido también, y un valor borrado podía seguir en la colección del atributo (y volver a guardarse
 * en cascada). El slug ahora es opcional: se genera del nombre.
 */
@Service
public class AttributeServiceImpl implements AttributeService {

    private static final Pattern COLOR_HEX = Pattern.compile("#[0-9a-fA-F]{6}");

    private final AttributeRepository attributeRepository;
    private final AttributeValueRepository attributeValueRepository;
    private final ProductVariationAttributeRepository variationAttributeRepository;

    public AttributeServiceImpl(AttributeRepository attributeRepository, AttributeValueRepository attributeValueRepository,
                                ProductVariationAttributeRepository variationAttributeRepository) {
        this.attributeRepository = attributeRepository;
        this.attributeValueRepository = attributeValueRepository;
        this.variationAttributeRepository = variationAttributeRepository;
    }

    @Override
    @Transactional(readOnly = true)
    public List<AttributeDto> listAll() {
        return attributeRepository.findByStoreIdOrderByNameAsc(TenantContext.requireStoreId()).stream()
                .map(AttributeDtoMapper::toDto)
                .toList();
    }

    @Override
    @Transactional
    public AttributeDto createAttribute(AttributeCommand command) {
        Attribute attribute = new Attribute();
        attribute.setStore(TenantContext.requireCurrent());
        applyCommonFields(attribute, command);
        return AttributeDtoMapper.toDto(attributeRepository.save(attribute));
    }

    @Override
    @Transactional
    public AttributeDto updateAttribute(Long id, AttributeCommand command) {
        Attribute attribute = findAttributeOrThrow(id);
        applyCommonFields(attribute, command);
        return AttributeDtoMapper.toDto(attributeRepository.save(attribute));
    }

    @Override
    @Transactional
    public void deleteAttribute(Long id) {
        Attribute attribute = findAttributeOrThrow(id);
        if (!attribute.getValues().isEmpty()) {
            throw new BusinessException("Primero elimina todos los valores del atributo");
        }
        attributeRepository.delete(attribute);
    }

    @Override
    @Transactional
    public AttributeDto createValue(AttributeValueCommand command) {
        Attribute attribute = findAttributeOrThrow(command.attributeId());

        AttributeValue value = new AttributeValue();
        value.setStore(TenantContext.requireCurrent());
        value.setAttribute(attribute);
        applyValueFields(attribute, value, command);
        // Por la colección, que guarda en cascada: así la respuesta, armada desde ella, ya lo trae.
        attribute.getValues().add(value);
        attributeValueRepository.save(value);

        return AttributeDtoMapper.toDto(attribute);
    }

    @Override
    @Transactional
    public AttributeDto updateValue(Long valueId, AttributeValueCommand command) {
        AttributeValue value = findValueOrThrow(valueId);
        Attribute attribute = value.getAttribute();
        applyValueFields(attribute, value, command);
        attributeValueRepository.save(value);

        return AttributeDtoMapper.toDto(attribute);
    }

    /**
     * Un valor en uso no se borra: {@code product_variation_attributes} lo referencia con {@code ON DELETE CASCADE}, y la
     * variante quedaría sin su talla o su color, sin aviso. Se borra quitándolo de la colección del atributo
     * ({@code orphanRemoval}); borrarlo solo por el repositorio dejaba que la colección en cascada lo devolviera.
     */
    @Override
    @Transactional
    public AttributeDto deleteValue(Long valueId) {
        AttributeValue value = findValueOrThrow(valueId);
        long uses = variationAttributeRepository.countByAttributeValueId(valueId);
        if (uses > 0) {
            throw new BusinessException("El valor «" + value.getValue() + "» lo "
                    + (uses == 1 ? "usa 1 variante" : "usan " + uses + " variantes")
                    + ": no se puede eliminar. Si ya no lo vendes, desactiva esas variantes.");
        }
        Attribute attribute = value.getAttribute();
        attribute.getValues().remove(value);
        attributeValueRepository.delete(value);
        return AttributeDtoMapper.toDto(attribute);
    }

    private void applyCommonFields(Attribute attribute, AttributeCommand command) {
        String name = trimToNull(command.name());
        if (name == null) {
            throw new BusinessException("Indica el nombre del atributo, por ejemplo «Talla» o «Color».");
        }
        AttributeType type = parseType(command.type());
        String slug = trimToNull(command.slug()) != null ? slugOf(command.slug())
                : attribute.getSlug() != null ? attribute.getSlug() : slugOf(name);
        if (slug.isEmpty()) {
            throw new BusinessException("El nombre del atributo debe tener letras o números.");
        }
        attributeRepository.findByStoreIdAndSlug(TenantContext.requireStoreId(), slug)
                .filter(other -> !other.getId().equals(attribute.getId()))
                .ifPresent(other -> {
                    throw new BusinessException("Ya existe un atributo «" + other.getName() + "».");
                });
        attribute.setName(name);
        attribute.setSlug(slug);
        attribute.setType(type);
    }

    private void applyValueFields(Attribute attribute, AttributeValue value, AttributeValueCommand command) {
        String text = trimToNull(command.value());
        if (text == null) {
            throw new BusinessException("Indica el valor, por ejemplo «Rojo» o «M».");
        }
        String slug = trimToNull(command.slug()) != null ? slugOf(command.slug())
                : value.getSlug() != null ? value.getSlug() : slugOf(text);
        if (slug.isEmpty()) {
            throw new BusinessException("El valor debe tener letras o números.");
        }
        attribute.getValues().stream()
                .filter(other -> other != value && slug.equals(other.getSlug()))
                .findFirst()
                .ifPresent(other -> {
                    throw new BusinessException("El atributo ya tiene el valor «" + other.getValue() + "».");
                });
        String color = trimToNull(command.colorHex());
        if (color == null && attribute.getType() == AttributeType.SWATCH) {
            throw new BusinessException("Elige el color de «" + text + "»: el atributo «" + attribute.getName()
                    + "» es de tipo Color.");
        }
        if (color != null && !COLOR_HEX.matcher(color).matches()) {
            throw new BusinessException("El color debe tener el formato #rrggbb, por ejemplo #d81b60.");
        }
        value.setValue(text);
        value.setSlug(slug);
        value.setColorHex(color == null ? null : color.toLowerCase(Locale.ROOT));
        if (command.sortOrder() != null) {
            value.setSortOrder(command.sortOrder());
        } else if (value.getId() == null) {
            value.setSortOrder(attribute.getValues().stream().mapToInt(AttributeValue::getSortOrder).max().orElse(0) + 1);
        }
    }

    private static AttributeType parseType(String type) {
        if (type != null) {
            for (AttributeType candidate : AttributeType.values()) {
                if (candidate.name().equalsIgnoreCase(type.trim())) {
                    return candidate;
                }
            }
        }
        throw new BusinessException("Tipo no válido: usa «select» (lista), «button» (botones) o «swatch» (color).");
    }

    /** «Tamaño» → «tamano»: sin tildes y después la regla de los productos. */
    static String slugOf(String text) {
        String withoutMarks = Normalizer.normalize(text, Normalizer.Form.NFD).replaceAll("\\p{M}", "");
        return ProductServiceImpl.slugify(withoutMarks);
    }

    private static String trimToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    private AttributeValue findValueOrThrow(Long valueId) {
        return attributeValueRepository.findById(valueId)
                .filter(v -> v.getStore().getId().equals(TenantContext.requireStoreId()))
                .orElseThrow(() -> new NoSuchElementException("Attribute value " + valueId + " not found"));
    }

    private Attribute findAttributeOrThrow(Long id) {
        return attributeRepository.findById(id)
                .filter(a -> a.getStore().getId().equals(TenantContext.requireStoreId()))
                .orElseThrow(() -> new NoSuchElementException("Attribute " + id + " not found"));
    }
}
