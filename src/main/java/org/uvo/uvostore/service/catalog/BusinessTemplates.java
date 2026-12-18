package org.uvo.uvostore.service.catalog;

import org.springframework.stereotype.Component;
import org.uvo.uvostore.entity.tenant.enums.BusinessType;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.EnumMap;
import java.util.Locale;
import java.util.Map;

/**
 * Etapa 4 por rubro. Las plantillas, una por {@link BusinessType}, leídas al arrancar como {@code GeoCatalog} lee las
 * comunas. Si falta un archivo o trae un campo que no existe, el servidor no arranca.
 */
@Component
public class BusinessTemplates {

    private final Map<BusinessType, BusinessTemplate> templates = new EnumMap<>(BusinessType.class);

    public BusinessTemplates() {
        JsonMapper mapper = JsonMapper.builder().enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES).build();
        for (BusinessType type : BusinessType.values()) {
            templates.put(type, load(mapper, type));
        }
    }

    public BusinessTemplate of(BusinessType type) {
        return templates.get(type);
    }

    private static BusinessTemplate load(JsonMapper mapper, BusinessType type) {
        String resource = "rubros/" + type.name().toLowerCase(Locale.ROOT) + ".json";
        try (InputStream in = BusinessTemplates.class.getClassLoader().getResourceAsStream(resource)) {
            if (in == null) {
                throw new IllegalStateException("No se encontró " + resource + " en el classpath");
            }
            return mapper.readValue(in, BusinessTemplate.class);
        } catch (IOException e) {
            throw new UncheckedIOException("No se pudo leer " + resource, e);
        }
    }
}
