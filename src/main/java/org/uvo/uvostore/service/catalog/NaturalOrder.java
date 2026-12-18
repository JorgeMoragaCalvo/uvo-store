package org.uvo.uvostore.service.catalog;

import java.math.BigDecimal;
import java.text.Collator;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Etapa 3 por rubro. Ordena como lo haría una persona: «2 mm» antes que «10 mm», y «2,5 mm» entre los dos. Las letras van
 * en orden español, sin distinguir mayúsculas. Los números se leen como se escriben en Chile: coma decimal y punto de
 * miles.
 */
final class NaturalOrder implements Comparator<String> {

    private static final Pattern PART = Pattern.compile("[0-9]+(?:[.,][0-9]+)*|[^0-9]+");
    private static final Pattern THOUSANDS = Pattern.compile("[0-9]{1,3}(?:\\.[0-9]{3})+(?:,[0-9]+)?");
    private static final Pattern DECIMAL = Pattern.compile("[0-9]+(?:\\.[0-9]+)?");

    // Uno por instancia: no es seguro compartirlo entre hilos.
    private final Collator collator = Collator.getInstance(Locale.forLanguageTag("es"));

    NaturalOrder() {
        collator.setStrength(Collator.SECONDARY);
    }

    @Override
    public int compare(String a, String b) {
        List<String> left = parts(a);
        List<String> right = parts(b);
        for (int i = 0; i < Math.min(left.size(), right.size()); i++) {
            BigDecimal leftNumber = number(left.get(i));
            BigDecimal rightNumber = number(right.get(i));
            int result;
            if (leftNumber != null && rightNumber != null) {
                result = leftNumber.compareTo(rightNumber);
            } else if (leftNumber != null || rightNumber != null) {
                result = leftNumber != null ? -1 : 1;
            } else {
                result = collator.compare(left.get(i), right.get(i));
            }
            if (result != 0) {
                return result;
            }
        }
        int byLength = Integer.compare(left.size(), right.size());
        return byLength != 0 ? byLength : a.compareTo(b);
    }

    private static List<String> parts(String text) {
        List<String> parts = new ArrayList<>();
        Matcher matcher = PART.matcher(text);
        while (matcher.find()) {
            parts.add(matcher.group());
        }
        return parts;
    }

    private static BigDecimal number(String part) {
        char first = part.charAt(0);
        if (first < '0' || first > '9') {
            return null;
        }
        String plain = THOUSANDS.matcher(part).matches() ? part.replace(".", "").replace(',', '.') : part.replace(',', '.');
        // De «1.2.3», que no es un número, cuenta «1.2».
        Matcher decimal = DECIMAL.matcher(plain);
        return decimal.lookingAt() ? new BigDecimal(decimal.group()) : null;
    }
}
