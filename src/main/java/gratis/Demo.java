package gratis;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.*;
import java.net.*;
import java.util.Objects;
import static java.nio.charset.StandardCharsets.US_ASCII;

/** Only bounded, validated requests ever cross the loopback RESP socket. */
public final class Demo {
    private static final String ORIGIN = Objects.requireNonNull(System.getenv("PAGES_ORIGIN"));
    private static long next;

    public static void main(String[] args) throws IOException {
        System.setProperty("gratis.loopback", "true");
        int port = Integer.parseInt(System.getenv().getOrDefault("PORT", "10000"));
        HttpServer http = HttpServer.create(new InetSocketAddress("0.0.0.0", port), 16);
        http.createContext("/", Demo::handle);
        // HttpServer's default executor serializes the short exchanges.
        http.start();
        try {
            Server.main(new String[]{"--port", "6379", "--maxmemory", "1048576"});
        } finally {
            http.stop(0);
        }
    }

    private static String execute(boolean probe) throws IOException {
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress("127.0.0.1", 6379), 500);
            socket.setSoTimeout(1000);
            String commands = probe ? "PING" : "SET demo 41\r\nINCR demo\r\nGET demo";
            socket.getOutputStream().write((commands + "\r\n").getBytes(US_ASCII));
            var input = new BufferedReader(new InputStreamReader(socket.getInputStream(), US_ASCII));
            if (probe && "+PONG".equals(input.readLine())) return "{\"ok\":true}";
            if (!probe && "+OK".equals(input.readLine()) && ":42".equals(input.readLine())
                    && "$2".equals(input.readLine()) && "42".equals(input.readLine())) {
                return "{\"result\":\"SET demo 41   → OK\\nINCR demo     → 42\\nGET demo      → 42\"}";
            }
            throw new IOException("Unexpected RESP reply");
        }
    }

    private static void handle(HttpExchange request) throws IOException {
        try (request) {
            var headers = request.getResponseHeaders();
            headers.set("Cache-Control", "no-store");
            headers.set("Connection", "close");
            headers.set("Content-Type", "application/json");
            String path = request.getRequestURI().toString();
            boolean probe = path.equals("/healthz");
            boolean play = path.equals("/play") && request.getRequestMethod().equals("POST");
            if (!play && !request.getRequestMethod().equals("GET")) {
                request.sendResponseHeaders(405, -1);
                return;
            }
            if (!probe) {
                if ((!play && !path.equals("/demo")) || !ORIGIN.equals(request.getRequestHeaders().getFirst("Origin"))) {
                    request.sendResponseHeaders(403, -1);
                    return;
                }
                headers.set("Access-Control-Allow-Origin", ORIGIN);
                long now = System.nanoTime();
                if (next != 0 && now - next < 0) {
                    request.sendResponseHeaders(429, -1);
                    return;
                }
                next = now + 500_000_000L;
            }
            byte[] body;
            try {
                if (play) {
                    headers.set("Content-Type", "text/plain");
                    var data = request.getRequestBody().readNBytes(161);
                    if (data.length > 160) throw new IllegalArgumentException();
                    body = Playground.run(new String(data, US_ASCII)).getBytes(US_ASCII);
                } else body = execute(probe).getBytes(java.nio.charset.StandardCharsets.UTF_8);
            } catch (IllegalArgumentException invalid) {
                request.sendResponseHeaders(400, -1);
                return;
            } catch (IllegalStateException expired) {
                request.sendResponseHeaders(410, -1);
                return;
            } catch (IOException unavailable) {
                request.sendResponseHeaders(503, -1);
                return;
            }
            request.sendResponseHeaders(200, body.length);
            request.getResponseBody().write(body);
        }
    }
}
