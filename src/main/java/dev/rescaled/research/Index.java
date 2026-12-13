package dev.rescaled.research;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.TreeMap;
import java.util.concurrent.locks.ReentrantReadWriteLock;

/**
 * An inverted index with BM25 ranking: term to the documents containing it, with positions.
 * Many searches run at once; writes are exclusive.
 */
public final class Index {
    public record Hit(String id, double score, String snippet) {
    }

    private record Document(String id, String text, int length, String[] terms) {
    }

    private static final double K1 = 1.2;
    private static final double B = 0.75;
    private static final int MAX_EXPANSIONS = 64;
    public static final int MAX_TEXT = 1_000_000;

    private final Analyzer analyzer = new Analyzer();
    private final TreeMap<String, Map<Integer, int[]>> postings = new TreeMap<>();
    private final Map<Integer, Document> documents = new HashMap<>();
    private final Map<String, Integer> ids = new HashMap<>();
    private final ReentrantReadWriteLock lock = new ReentrantReadWriteLock();
    private long totalLength;
    private int next;

    public void add(String id, String text) {
        if (id.isEmpty() || id.length() > 256 || text.length() > MAX_TEXT) {
            throw new IllegalArgumentException("id or text out of range");
        }
        Map<String, List<Integer>> positions = new HashMap<>();
        List<Analyzer.Token> tokens = analyzer.tokens(text);
        for (var t : tokens) {
            positions.computeIfAbsent(t.term(), k -> new ArrayList<>()).add(t.position());
        }
        lock.writeLock().lock();
        try {
            removeLocked(id);
            int doc = next++;
            positions.forEach((term, list) -> postings.computeIfAbsent(term, k -> new HashMap<>())
                    .put(doc, list.stream().mapToInt(Integer::intValue).toArray()));
            documents.put(doc, new Document(id, text, tokens.size(), positions.keySet().toArray(String[]::new)));
            ids.put(id, doc);
            totalLength += tokens.size();
        } finally {
            lock.writeLock().unlock();
        }
    }

    public boolean remove(String id) {
        lock.writeLock().lock();
        try {
            return removeLocked(id);
        } finally {
            lock.writeLock().unlock();
        }
    }

    private boolean removeLocked(String id) {
        Integer doc = ids.remove(id);
        if (doc == null) {
            return false;
        }
        Document d = documents.remove(doc);
        for (String term : d.terms()) {
            var map = postings.get(term);
            map.remove(doc);
            if (map.isEmpty()) {
                postings.remove(term);
            }
        }
        totalLength -= d.length();
        return true;
    }

    public int size() {
        lock.readLock().lock();
        try {
            return documents.size();
        } finally {
            lock.readLock().unlock();
        }
    }

    public List<Hit> search(String text, int limit) {
        Query query = Query.parse(text);
        lock.readLock().lock();
        try {
            Map<Integer, Double> scores = new HashMap<>();
            Map<Integer, Integer> required = new HashMap<>();
            java.util.Set<Integer> forbidden = new java.util.HashSet<>();
            List<String> highlights = new ArrayList<>();
            int musts = 0;
            for (var clause : query.clauses()) {
                List<String> terms = terms(clause);
                if (terms == null) {
                    continue; // nothing left after analysis, such as a stop word
                }
                Map<Integer, Double> found = clause.type() == Query.Type.PHRASE ? phrase(terms) : any(terms);
                if (clause.occur() == Query.Occur.MUST_NOT) {
                    forbidden.addAll(found.keySet());
                    continue;
                }
                if (clause.occur() == Query.Occur.MUST) {
                    musts++;
                    found.keySet().forEach(d -> required.merge(d, 1, Integer::sum));
                }
                highlights.addAll(terms);
                found.forEach((d, s) -> scores.merge(d, s, Double::sum));
            }
            int needed = musts;
            Comparator<Map.Entry<Integer, Double>> order = Map.Entry.<Integer, Double>comparingByValue()
                    .thenComparing(Map.Entry.<Integer, Double>comparingByKey().reversed());
            var top = new PriorityQueue<>(order);
            for (var e : scores.entrySet()) {
                if (forbidden.contains(e.getKey()) || required.getOrDefault(e.getKey(), 0) < needed) {
                    continue;
                }
                top.add(e);
                if (top.size() > limit) {
                    top.poll();
                }
            }
            List<Hit> hits = new ArrayList<>();
            while (!top.isEmpty()) {
                var e = top.poll();
                Document d = documents.get(e.getKey());
                hits.add(new Hit(d.id(), e.getValue(), snippet(d.text(), highlights)));
            }
            Collections.reverse(hits);
            return hits;
        } finally {
            lock.readLock().unlock();
        }
    }

    private List<String> terms(Query.Clause clause) {
        List<String> analysed = analyzer.tokens(clause.text()).stream().map(Analyzer.Token::term).toList();
        if (analysed.isEmpty()) {
            return null;
        }
        if (clause.type() == Query.Type.PREFIX) {
            String p = clause.text().toLowerCase(java.util.Locale.ROOT);
            return postings.subMap(p, p + Character.MAX_VALUE).keySet().stream().limit(MAX_EXPANSIONS).toList();
        }
        if (clause.type() == Query.Type.FUZZY) {
            String wanted = analysed.getFirst();
            return postings.keySet().stream().filter(t -> withinOneEdit(wanted, t)).limit(MAX_EXPANSIONS).toList();
        }
        return analysed;
    }

    private double bm25(int tf, int df, int length) {
        double idf = Math.log(1 + (documents.size() - df + 0.5) / (df + 0.5));
        double average = (double) totalLength / documents.size();
        return idf * tf * (K1 + 1) / (tf + K1 * (1 - B + B * length / average));
    }

    private Map<Integer, Double> any(List<String> terms) {
        Map<Integer, Double> out = new HashMap<>();
        for (String term : terms) {
            var map = postings.getOrDefault(term, Map.of());
            map.forEach((d, p) -> out.merge(d, bm25(p.length, map.size(), documents.get(d).length()), Double::sum));
        }
        return out;
    }

    // every term present, at consecutive positions; a phrase scores as its terms plus a bonus
    private Map<Integer, Double> phrase(List<String> terms) {
        Map<Integer, Double> out = any(terms);
        out.keySet().removeIf(d -> {
            int[] first = postings.getOrDefault(terms.getFirst(), Map.of()).get(d);
            if (first == null) {
                return true;
            }
            for (int start : first) {
                boolean all = true;
                for (int i = 1; i < terms.size() && all; i++) {
                    int[] positions = postings.getOrDefault(terms.get(i), Map.of()).get(d);
                    all = positions != null && Arrays.binarySearch(positions, start + i) >= 0;
                }
                if (all) {
                    return false;
                }
            }
            return true;
        });
        out.replaceAll((d, s) -> s * 1.5);
        return out;
    }

    /** True if one insertion, deletion, substitution or swap of neighbours turns a into b. */
    static boolean withinOneEdit(String a, String b) {
        if (Math.abs(a.length() - b.length()) > 1) {
            return false;
        }
        int i = 0;
        while (i < a.length() && i < b.length() && a.charAt(i) == b.charAt(i)) {
            i++;
        }
        if (i == a.length() || i == b.length()) {
            return true;
        }
        if (a.length() > b.length()) {
            return a.substring(i + 1).equals(b.substring(i));
        }
        if (a.length() < b.length()) {
            return a.substring(i).equals(b.substring(i + 1));
        }
        return a.substring(i + 1).equals(b.substring(i + 1))
                || i + 1 < a.length() && a.charAt(i) == b.charAt(i + 1) && a.charAt(i + 1) == b.charAt(i)
                && a.substring(i + 2).equals(b.substring(i + 2));
    }

    // about 120 characters around the first word that matched; plain text, the caller escapes it
    private String snippet(String text, List<String> wanted) {
        String lower = text.toLowerCase(java.util.Locale.ROOT);
        int at = wanted.stream().mapToInt(lower::indexOf).filter(i -> i >= 0 && i < text.length()).min().orElse(0);
        int from = Math.max(0, at - 40);
        int to = Math.min(text.length(), from + 120);
        return (from > 0 ? "..." : "") + text.substring(from, to).replaceAll("\\s+", " ") + (to < text.length() ? "..." : "");
    }

    // ---- persistence: documents are stored, the postings are rebuilt on load ----

    public void save(OutputStream stream) throws IOException {
        lock.readLock().lock();
        try {
            var out = new DataOutputStream(stream);
            out.writeInt(documents.size());
            for (Integer key : documents.keySet().stream().sorted().toList()) {
                Document d = documents.get(key);
                byte[] body = d.text().getBytes(java.nio.charset.StandardCharsets.UTF_8);
                out.writeUTF(d.id());
                out.writeInt(body.length);
                out.write(body);
            }
            out.flush();
        } finally {
            lock.readLock().unlock();
        }
    }

    public static Index load(InputStream stream) throws IOException {
        var in = new DataInputStream(stream);
        var index = new Index();
        for (int i = in.readInt(); i > 0; i--) {
            String id = in.readUTF();
            int length = in.readInt();
            if (length < 0 || length > MAX_TEXT * 4) {
                throw new IOException("damaged index");
            }
            byte[] body = in.readNBytes(length);
            if (body.length != length) {
                throw new IOException("truncated index");
            }
            index.add(id, new String(body, java.nio.charset.StandardCharsets.UTF_8));
        }
        return index;
    }
}
