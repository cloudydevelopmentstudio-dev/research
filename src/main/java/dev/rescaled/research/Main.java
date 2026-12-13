package dev.rescaled.research;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.Executors;
import java.util.stream.Stream;

/**
 * research search DIR "query"     index the text files under DIR and search them
 * research serve [port]           HTTP API on 127.0.0.1
 */
public final class Main {
    private Main() {
    }

    public static void main(String[] args) throws IOException {
        if (args.length == 3 && args[0].equals("search")) {
            var index = new Index();
            try (Stream<Path> files = Files.walk(Path.of(args[1]))) {
                for (Path file : files.filter(Files::isRegularFile).toList()) {
                    try {
                        if (Files.size(file) <= Index.MAX_TEXT) {
                            index.add(file.toString(), Files.readString(file));
                        }
                    } catch (IOException | IllegalArgumentException binary) {
                        // not a text file
                    }
                }
            }
            System.out.println(index.size() + " files indexed");
            index.search(args[2], 10).forEach(h -> System.out.printf("%.3f  %s%n       %s%n", h.score(), h.id(), h.snippet()));
        } else if (args.length >= 1 && args[0].equals("serve")) {
            serve(args.length > 1 ? Integer.parseInt(args[1]) : 8095);
        } else {
            System.err.println("usage: research search <dir> <query> | research serve [port]");
            System.exit(2);
        }
    }

    private static void serve(int port) throws IOException {
        var index = new Index();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", port), 0);
        server.createContext("/docs/", x -> {
            String id = x.getRequestURI().getPath().substring("/docs/".length());
            try {
                switch (x.getRequestMethod()) {
                    case "PUT" -> {
                        byte[] body = x.getRequestBody().readNBytes(Index.MAX_TEXT + 1);
                        index.add(id, new String(body, StandardCharsets.UTF_8));
                        reply(x, 200, "{\"documents\":" + index.size() + "}");
                    }
                    case "DELETE" -> reply(x, index.remove(id) ? 200 : 404, "{}");
                    default -> reply(x, 405, "{}");
                }
            } catch (IllegalArgumentException e) {
                reply(x, 400, "{}");
            }
        });
        server.createContext("/search", x -> {
            String raw = x.getRequestURI().getRawQuery();
            if (raw == null || !raw.startsWith("q=") || raw.length() > 2000) {
                reply(x, 400, "{}");
                return;
            }
            var json = new StringBuilder("[");
            for (var h : index.search(URLDecoder.decode(raw.substring(2), StandardCharsets.UTF_8), 10)) {
                json.append(json.length() > 1 ? "," : "").append("{\"id\":").append(quote(h.id()))
                        .append(",\"score\":").append(h.score()).append(",\"snippet\":").append(quote(h.snippet())).append('}');
            }
            reply(x, 200, json.append(']').toString());
        });
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        server.start();
        System.out.println("research listening on 127.0.0.1:" + port);
    }

    static String quote(String s) {
        var out = new StringBuilder("\"");
        s.chars().forEach(c -> {
            if (c == '"' || c == '\\') {
                out.append('\\').append((char) c);
            } else if (c < 0x20 || c == '<') {
                out.append(String.format("\\u%04x", c));
            } else {
                out.append((char) c);
            }
        });
        return out.append('"').toString();
    }

    private static void reply(HttpExchange x, int code, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        x.getResponseHeaders().add("Content-Type", "application/json");
        x.getResponseHeaders().add("X-Content-Type-Options", "nosniff");
        x.sendResponseHeaders(code, bytes.length);
        x.getResponseBody().write(bytes);
        x.close();
    }
}
