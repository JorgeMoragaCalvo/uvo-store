package org.uvo.uvostore.service.catalog;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.uvo.uvostore.entity.catalog.SpecKeys;
import org.uvo.uvostore.entity.catalog.enums.AttributeType;
import org.uvo.uvostore.entity.tenant.enums.BusinessType;
import org.uvo.uvostore.service.catalog.BusinessTemplate.SuggestedAttribute;
import org.uvo.uvostore.service.catalog.BusinessTemplate.SuggestedValue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Etapa 4 por rubro. Las plantillas cumplen las mismas reglas que lo que el comerciante escribe a mano: se guardan sin
 * pasar por {@code AttributeServiceImpl} ni {@code SpecFilterServiceImpl}, así que un error aquí llegaría a las tiendas.
 */
class BusinessTemplatesTest {

    private static final Path FRONTEND_UTILS = Path.of("frontend", "src", "utils");

    private final BusinessTemplates templates = new BusinessTemplates();

    @ParameterizedTest
    @EnumSource(BusinessType.class)
    @DisplayName("Atributos: nombre y valores con slug, sin repetir, y con color solo si son de tipo color")
    void attributesAreValid(BusinessType type) {
        BusinessTemplate template = templates.of(type);

        assertThat(template.attributes()).extracting(attribute -> AttributeServiceImpl.slugOf(attribute.name()))
                .doesNotContain("").doesNotHaveDuplicates();
        for (SuggestedAttribute attribute : template.attributes()) {
            assertThat(attribute.type()).as(attribute.name()).isNotNull();
            assertThat(attribute.values()).as(attribute.name())
                    .extracting(value -> AttributeServiceImpl.slugOf(value.value()))
                    .doesNotContain("").doesNotHaveDuplicates();
            for (SuggestedValue value : attribute.values()) {
                if (attribute.type() == AttributeType.SWATCH) {
                    // En minúsculas, como los guarda AttributeServiceImpl.
                    assertThat(value.colorHex()).as(value.value()).matches("#[0-9a-f]{6}");
                } else {
                    assertThat(value.colorHex()).as(value.value()).isNull();
                }
            }
        }
    }

    @ParameterizedTest
    @EnumSource(BusinessType.class)
    @DisplayName("Características y filtros: caben en sus columnas, no se repiten y cada filtro es una característica sugerida")
    void specsAndFiltersAreValid(BusinessType type) {
        BusinessTemplate template = templates.of(type);

        assertThat(template.specs()).allSatisfy(name -> assertThat(name).isNotBlank().hasSizeLessThanOrEqualTo(60));
        assertThat(template.specs()).extracting(SpecKeys::nameKey).doesNotContainNull().doesNotHaveDuplicates();
        assertThat(template.specs()).containsAll(template.filters());
        assertThat(template.filters()).doesNotHaveDuplicates().hasSizeLessThanOrEqualTo(SpecFilterServiceImpl.MAX_FILTERS);
    }

    @ParameterizedTest
    @EnumSource(BusinessType.class)
    @DisplayName("Beneficios: hasta 4, con título y descripción, y con un ícono que la tienda sabe dibujar")
    void benefitsAreValid(BusinessType type) throws IOException {
        Set<String> icons = keysIn("benefitIcons.ts", Pattern.compile("key: '([a-z-]+)'"));
        assertThat(icons).contains("truck");

        assertThat(templates.of(type).benefits()).hasSizeLessThanOrEqualTo(4).allSatisfy(benefit -> {
            assertThat(benefit.title()).isNotBlank();
            assertThat(benefit.description()).isNotBlank();
            assertThat(icons).contains(benefit.icon());
        });
    }

    @Test
    @DisplayName("«Otro» no sugiere nada, y los demás rubros sí")
    void onlyOtherIsEmpty() {
        for (BusinessType type : BusinessType.values()) {
            BusinessTemplate template = templates.of(type);
            boolean empty = template.attributes().isEmpty() && template.specs().isEmpty()
                    && template.filters().isEmpty() && template.benefits().isEmpty();
            assertThat(empty).as(type.name()).isEqualTo(type == BusinessType.OTHER);
        }
    }

    @Test
    @DisplayName("El panel tiene un nombre para cada rubro: businessTypes.ts lista los mismos que el enum")
    void theFrontendNamesEveryType() throws IOException {
        assertThat(keysIn("businessTypes.ts", Pattern.compile("key: '([A-Z_]+)'")))
                .isEqualTo(Arrays.stream(BusinessType.values()).map(Enum::name).collect(Collectors.toSet()));
    }

    private static Set<String> keysIn(String file, Pattern key) throws IOException {
        Set<String> keys = new TreeSet<>();
        Matcher matcher = key.matcher(Files.readString(FRONTEND_UTILS.resolve(file), StandardCharsets.UTF_8));
        while (matcher.find()) {
            keys.add(matcher.group(1));
        }
        return keys;
    }
}
