package org.uvo.uvostore.service.payment.transfer;

import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.text.Normalizer;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * Los bancos y las demás instituciones chilenas donde una tienda puede recibir una transferencia.
 *
 * <p>Antes el banco de la transferencia se escribía a mano, y un «Banco Estdo» le llegaba tal cual al comprador en el
 * checkout, la confirmación y el correo. Ahora el panel elige de esta lista, con «Otro» para lo que no esté, y
 * {@link BankTransferService} guarda el nombre canónico de lo que reconozca, también si se escribió en «Otro».
 *
 * <p>Los datos están en {@code payment/cl-instituciones-transferencia.json} (ver su campo {@code source}). Se guarda el
 * nombre, no un código, como {@code GeoCatalog} con las comunas: lo ya guardado sigue siendo legible.
 */
@Component
public class TransferInstitutionCatalog {

    /** Un grupo del panel («Bancos», «Cooperativas y prepago») con los nombres en el orden del archivo. */
    public record InstitutionGroup(String name, List<String> institutions) {
    }

    private record Institution(String name, List<String> aliases) {
    }

    private record FileGroup(String name, List<Institution> institutions) {
    }

    private record CatalogFile(String source, String retrievedAt, List<FileGroup> groups) {
    }

    static final String RESOURCE = "payment/cl-instituciones-transferencia.json";

    private final List<InstitutionGroup> groups;
    private final Map<String, String> namesByKey = new HashMap<>();

    public TransferInstitutionCatalog() {
        this(load());
    }

    private TransferInstitutionCatalog(List<FileGroup> fileGroups) {
        this.groups = fileGroups.stream()
                .map(g -> new InstitutionGroup(g.name(), g.institutions().stream().map(Institution::name).toList()))
                .toList();
        for (FileGroup group : fileGroups) {
            for (Institution institution : group.institutions()) {
                register(institution.name(), institution.name());
                for (String alias : institution.aliases() == null ? List.<String>of() : institution.aliases()) {
                    register(alias, institution.name());
                }
            }
        }
    }

    /** Los grupos, cada uno con sus nombres: lo que muestra el panel. */
    public List<InstitutionGroup> groups() {
        return groups;
    }

    /**
     * El nombre canónico de la institución, sin importar tildes, mayúsculas, espacios ni el prefijo «Banco»; acepta
     * las marcas y los nombres anteriores del archivo («Itaú Corpbanca»). Vacío si no la reconoce.
     */
    public Optional<String> resolve(String text) {
        if (text == null) {
            return Optional.empty();
        }
        String key = key(text);
        return key.isEmpty() ? Optional.empty() : Optional.ofNullable(namesByKey.get(key));
    }

    private void register(String text, String name) {
        String key = key(text);
        if (key.isEmpty()) {
            throw new IllegalStateException(RESOURCE + ": «" + text + "» no sirve como nombre ni alias de " + name);
        }
        String previous = namesByKey.putIfAbsent(key, name);
        if (previous != null && !previous.equals(name)) {
            throw new IllegalStateException(RESOURCE + ": «" + text + "» no distingue entre " + previous + " y " + name);
        }
    }

    // «Banco Estado», «BancoEstado» y «estado» dan lo mismo. La normalización es la de GeoCatalog.normalize (tildes y
    // mayúsculas fuera, la ñ queda como n); aquí además se quitan los espacios y el prefijo «banco».
    static String key(String text) {
        String decomposed = Normalizer.normalize(text, Normalizer.Form.NFD).replaceAll("\\p{M}", "");
        String compact = decomposed.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "");
        return compact.startsWith("banco") ? compact.substring("banco".length()) : compact;
    }

    private static List<FileGroup> load() {
        try (InputStream in = TransferInstitutionCatalog.class.getClassLoader().getResourceAsStream(RESOURCE)) {
            if (in == null) {
                throw new IllegalStateException("No se encontró " + RESOURCE + " en el classpath");
            }
            return JsonMapper.builder().build().readValue(in, CatalogFile.class).groups();
        } catch (IOException e) {
            throw new UncheckedIOException("No se pudo leer " + RESOURCE, e);
        }
    }
}
