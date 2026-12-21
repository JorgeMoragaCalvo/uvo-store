package org.uvo.uvostore.service;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Las llaves de {@link AdvisoryLock} ({@code 7_312_025_0NN}) no se pueden repetir: {@code runExclusively} toma el
 * cerrojo con {@code pg_try_advisory_lock}, así que dos trabajos con la misma llave no se esperan, se saltan. La
 * conciliación del POS compartió la 005 con el canal de acceso del outbox, y mientras una corría la otra no hacía nada.
 *
 * <p>Lee las fuentes en vez de una lista a mano: un trabajo nuevo queda cubierto sin acordarse de este test.
 */
class AdvisoryLockKeysTest {

    private static final Pattern KEY = Pattern.compile("\\b7_312_025_(\\d{3})L\\b");

    @Test
    @DisplayName("Ninguna llave de cerrojo consultivo se repite en src/main")
    void keysAreUnique() throws IOException {
        Map<String, List<String>> owners = new TreeMap<>();
        try (Stream<Path> files = Files.walk(Path.of("src/main/java"))) {
            for (Path file : files.filter(p -> p.toString().endsWith(".java")).toList()) {
                Matcher m = KEY.matcher(Files.readString(file, StandardCharsets.UTF_8));
                while (m.find()) {
                    owners.computeIfAbsent(m.group(1), k -> new ArrayList<>()).add(file.getFileName().toString());
                }
            }
        }

        assertThat(owners).allSatisfy((key, classes) ->
                assertThat(classes).as("la llave 7_312_025_%s", key).hasSize(1));
        assertThat(owners).as("se encontraron las llaves de los trabajos").hasSizeGreaterThanOrEqualTo(7);
    }
}
