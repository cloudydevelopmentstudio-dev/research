# research

A full-text search engine you can embed in a Java application or run as a small service: ranked results, phrases, required and excluded words, typo tolerance and prefixes.

Java 21, no runtime dependencies.

---

## What problem it solves

`LIKE '%word%'` is slow, ignores word boundaries, cannot rank and breaks on a typo. Running a search cluster for a few hundred thousand documents is a lot of machinery. research is the middle: an inverted index in your own process.

## Query language

| Query | Meaning |
|---|---|
| `raft election` | either word, documents with more matches first |
| `+raft -compaction` | must contain, must not contain |
| `"log replication"` | these words, adjacent, in this order |
| `consensis~` | one edit away (typo tolerance) |
| `certif*` | prefix |

## Features

| | |
|---|---|
| **BM25 ranking** | The standard relevance formula: rare words weigh more, long documents are not favoured. |
| **Analysis** | Case and accent folding (`citta` finds `città`), stop words, light English and Italian stemming. |
| **Positions** | Real phrase matching. |
| **Live updates** | Add, replace and remove documents while searching; many readers, one writer. |
| **Persistence** | Save and load the document set. |
| **Snippets** | The part of the text that matched. |
| **HTTP API** | `PUT /docs/{id}`, `DELETE /docs/{id}`, `GET /search?q=` on 127.0.0.1. |

## Usage

```bash
mvn -q package
java -jar target/research.jar search ./docs "+consensus \"leader election\""
java -jar target/research.jar serve 8095
```

```java
var index = new Index();
index.add("42", "Raft is a consensus algorithm");
for (var hit : index.search("consensus", 10)) {
    System.out.println(hit.id() + " " + hit.score());
}
```

## Tested

- Ranking, filters, phrases, fuzzy, prefix, accents, updates, persistence.
- **Differential test:** random documents added, replaced and removed; every phrase and boolean query compared with a brute force scan of the texts. Measured run: **100,000 rounds, no difference.**
- **Query fuzzing:** half a million random query strings, none throws.

```bash
mvn test
mvn test -Drounds=100000
```

## Known limits

- The index lives in memory; the file stores documents and postings are rebuilt on load.
- Fuzzy search walks the whole vocabulary.
- Stemming is deliberately light and will miss irregular forms.
- The HTTP API has no authentication, so it only listens locally.

## License

MIT, see [LICENSE](LICENSE).
