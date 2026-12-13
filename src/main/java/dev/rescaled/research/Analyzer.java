package dev.rescaled.research;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** Text to terms: lower case, accents removed, stop words dropped, light English and Italian stemming. */
public final class Analyzer {
    private static final Set<String> STOP = Set.of(
            "the", "a", "an", "and", "or", "of", "to", "in", "is", "it", "for", "on", "with", "as", "by", "at",
            "il", "lo", "la", "i", "gli", "le", "un", "una", "di", "da", "che", "per", "con", "su", "e");

    public static final int MAX_TERM = 64;

    /** position counts stop words too, so phrase queries keep their spacing */
    public record Token(String term, int position) {
    }

    public List<Token> tokens(String text) {
        String folded = Normalizer.normalize(text, Normalizer.Form.NFD).toLowerCase(Locale.ROOT);
        List<Token> out = new ArrayList<>();
        var word = new StringBuilder();
        int position = 0;
        for (int i = 0; i <= folded.length(); i++) {
            char c = i < folded.length() ? folded.charAt(i) : ' ';
            if (Character.getType(c) == Character.NON_SPACING_MARK) {
                continue;
            }
            if (Character.isLetterOrDigit(c)) {
                word.append(c);
            } else if (!word.isEmpty()) {
                String term = word.toString();
                word.setLength(0);
                if (term.length() <= MAX_TERM && !STOP.contains(term)) {
                    out.add(new Token(stem(term), position));
                }
                position++;
            }
        }
        return out;
    }

    static String stem(String w) {
        int n = w.length();
        if (n > 5 && w.endsWith("ing")) {
            return w.substring(0, n - 3);
        }
        if (n > 4 && w.endsWith("ies")) {
            return w.substring(0, n - 3) + "y";
        }
        if (n > 4 && (w.endsWith("es") || w.endsWith("ed"))) {
            return w.substring(0, n - 2);
        }
        if (n > 3 && w.endsWith("s") && !w.endsWith("ss")) {
            return w.substring(0, n - 1);
        }
        return w;
    }
}
