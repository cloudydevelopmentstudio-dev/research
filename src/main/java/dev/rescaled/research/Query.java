package dev.rescaled.research;

import java.util.ArrayList;
import java.util.List;

/**
 * terms            any of them, more matches rank higher
 * +term  -term     required, forbidden
 * "two words"      phrase, words adjacent and in order
 * term~            also matches words one edit away
 * pre*             prefix
 */
public record Query(List<Clause> clauses) {
    public enum Occur { SHOULD, MUST, MUST_NOT }

    public enum Type { TERM, PHRASE, FUZZY, PREFIX }

    public record Clause(Occur occur, Type type, String text) {
    }

    private static final int MAX_CLAUSES = 32;

    public static Query parse(String input) {
        List<Clause> clauses = new ArrayList<>();
        int i = 0;
        while (i < input.length() && clauses.size() < MAX_CLAUSES) {
            if (Character.isWhitespace(input.charAt(i))) {
                i++;
                continue;
            }
            Occur occur = Occur.SHOULD;
            if (input.charAt(i) == '+' || input.charAt(i) == '-') {
                occur = input.charAt(i) == '+' ? Occur.MUST : Occur.MUST_NOT;
                i++;
            }
            if (i < input.length() && input.charAt(i) == '"') {
                int end = input.indexOf('"', i + 1);
                end = end < 0 ? input.length() : end;
                clauses.add(new Clause(occur, Type.PHRASE, input.substring(i + 1, end)));
                i = end + 1;
                continue;
            }
            int end = i;
            while (end < input.length() && !Character.isWhitespace(input.charAt(end))) {
                end++;
            }
            String word = input.substring(i, end);
            i = end;
            if (word.length() > 1 && word.endsWith("~")) {
                clauses.add(new Clause(occur, Type.FUZZY, word.substring(0, word.length() - 1)));
            } else if (word.length() > 2 && word.endsWith("*")) {
                clauses.add(new Clause(occur, Type.PREFIX, word.substring(0, word.length() - 1)));
            } else if (!word.isEmpty()) {
                clauses.add(new Clause(occur, Type.TERM, word));
            }
        }
        return new Query(clauses);
    }
}
