package dev.rescaled.research;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class IndexTest {
    private static List<String> ids(Index index, String query) {
        return index.search(query, 100).stream().map(Index.Hit::id).toList();
    }

    private static Index sample() {
        var index = new Index();
        index.add("raft", "Raft is a consensus algorithm: leader election and log replication.");
        index.add("lsm", "A log structured merge tree keeps writes fast; compaction merges tables.");
        index.add("tls", "TLS protects connections. The server presents a certificate to the client.");
        index.add("it", "La città è piena di perché e di caffè.");
        return index;
    }

    @Test
    void ranksAndFilters() {
        var index = sample();
        assertEquals("raft", ids(index, "consensus leader").getFirst());
        assertEquals(List.of("raft"), ids(index, "+log -compaction"));
        assertEquals(List.of("lsm"), ids(index, "+log +merging"));
        assertTrue(ids(index, "nothinghere").isEmpty());
    }

    @Test
    void phraseFuzzyPrefixAndAccents() {
        var index = sample();
        assertEquals(List.of("raft"), ids(index, "\"log replication\""));
        assertTrue(ids(index, "\"replication log\"").isEmpty());
        assertEquals("raft", ids(index, "consensis~").getFirst());
        assertEquals("tls", ids(index, "certif*").getFirst());
        assertEquals(List.of("it"), ids(index, "citta caffe"));
    }

    @Test
    void updatesAndRemovalsLeaveNoTrace() {
        var index = sample();
        index.add("raft", "completely different words now");
        assertTrue(ids(index, "consensus").isEmpty());
        assertTrue(index.remove("raft"));
        assertFalse(index.remove("raft"));
        assertTrue(ids(index, "different").isEmpty());
        assertEquals(3, index.size());
    }

    @Test
    void savedIndexAnswersTheSame() throws Exception {
        var index = sample();
        var bytes = new ByteArrayOutputStream();
        index.save(bytes);
        var copy = Index.load(new ByteArrayInputStream(bytes.toByteArray()));
        assertEquals(index.search("log server", 10), copy.search("log server", 10));
    }

    @Test
    void jsonNeverBreaksOut() {
        assertEquals("\"a\\\"b\\\\\\u003c\\u000a\"", Main.quote("a\"b\\<\n"));
    }

    // Random adds, updates and removals, each search checked against a scan of the plain texts.
    @Test
    void matchesABruteForceSearch() {
        int rounds = Integer.getInteger("rounds", 3000);
        var random = new Random(7);
        var index = new Index();
        var model = new java.util.HashMap<String, List<String>>();
        String[] words = {"alpha", "bravo", "delta", "kilo", "lima", "oscar", "tango", "zulu"};
        for (int i = 0; i < rounds; i++) {
            String id = "d" + random.nextInt(30);
            if (random.nextInt(5) == 0) {
                index.remove(id);
                model.remove(id);
            } else {
                List<String> text = new ArrayList<>();
                for (int n = random.nextInt(12); n > 0; n--) {
                    text.add(words[random.nextInt(words.length)]);
                }
                index.add(id, String.join(" ", text));
                model.put(id, text);
            }
            String a = words[random.nextInt(words.length)];
            String b = words[random.nextInt(words.length)];
            var want = model.entrySet().stream().filter(e -> (" " + String.join(" ", e.getValue()) + " ").contains(" " + a + " " + b + " "))
                    .map(java.util.Map.Entry::getKey).sorted().toList();
            assertEquals(want, ids(index, "\"" + a + " " + b + "\"").stream().sorted().toList(), "phrase at " + i);
            var boolean_ = model.entrySet().stream().filter(e -> e.getValue().contains(a) && !e.getValue().contains(b))
                    .map(java.util.Map.Entry::getKey).sorted().toList();
            assertEquals(boolean_, ids(index, "+" + a + " -" + b).stream().sorted().toList(), "boolean at " + i);
        }
    }

    @Test
    void anyQueryStringIsSafe() {
        var index = sample();
        var random = new Random(11);
        String pieces = "+-\"~* abclogè\u0000\ud800()\\";
        for (int i = 0; i < Integer.getInteger("rounds", 3000) * 5; i++) {
            var query = new StringBuilder();
            for (int n = random.nextInt(40); n > 0; n--) {
                query.append(pieces.charAt(random.nextInt(pieces.length())));
            }
            index.search(query.toString(), 5);
        }
    }
}
