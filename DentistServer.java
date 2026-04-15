import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;

import java.io.*;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardOpenOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.stream.Collectors;

public class DentistServer {

    private static final File APPOINTMENTS_FILE = new File("appointments.csv");
    private static final DateTimeFormatter FORMATTER =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    public static void main(String[] args) throws Exception {
        // Initializeaza fisierul CSV daca nu exista
        if (!APPOINTMENTS_FILE.exists()) {
            Files.writeString(APPOINTMENTS_FILE.toPath(),
                    "Timestamp,Nume,Telefon,Email,Serviciu,Data preferata\n",
                    StandardCharsets.UTF_8);
        }

        int port = 8080;
        HttpServer server = HttpServer.create(new InetSocketAddress(port), 0);
        server.createContext("/api/programare", new AppointmentHandler());
        server.createContext("/", new StaticFileHandler());
        server.setExecutor(null);
        server.start();
        System.out.println("Server pornit la http://localhost:" + port);
        System.out.println("Programarile se salveaza in: " + APPOINTMENTS_FILE.getAbsolutePath());
    }

    // ─── Server fisiere statice ───────────────────────────────────────────────

    static class StaticFileHandler implements HttpHandler {
        @Override
        public void handle(HttpExchange exchange) throws IOException {
            File root = new File(".").getCanonicalFile();
            String rawPath = exchange.getRequestURI().getPath();
            if ("/".equals(rawPath)) rawPath = "/index.html";

            File file = new File(root, rawPath).getCanonicalFile();

            // Protectie impotriva directory traversal
            if (!file.getPath().startsWith(root.getPath())) {
                send(exchange, 403, "text/plain", "403 Forbidden");
                return;
            }

            if (!file.isFile()) {
                send(exchange, 404, "text/plain", "404 Not Found");
                return;
            }

            String method = exchange.getRequestMethod();
            exchange.getResponseHeaders().set("Content-Type", mimeType(file.getName()));

            if ("HEAD".equalsIgnoreCase(method)) {
                // FIX: pentru HEAD setam Content-Length manual, fara a trimite body
                // Evita WARNING-ul: "sendResponseHeaders: being invoked with a content length for a HEAD request"
                exchange.getResponseHeaders().set("Content-Length", String.valueOf(file.length()));
                exchange.sendResponseHeaders(200, -1); // -1 = fara body
            } else {
                exchange.sendResponseHeaders(200, file.length());
                try (OutputStream os = exchange.getResponseBody()) {
                    Files.copy(file.toPath(), os);
                }
            }
        }

        private static String mimeType(String name) {
            if (name.endsWith(".html") || name.endsWith(".htm"))
                return "text/html; charset=UTF-8";
            if (name.endsWith(".css"))   return "text/css";
            if (name.endsWith(".js"))    return "application/javascript";
            if (name.endsWith(".json"))  return "application/json";
            if (name.endsWith(".svg"))   return "image/svg+xml";
            if (name.endsWith(".png"))   return "image/png";
            if (name.endsWith(".jpg") || name.endsWith(".jpeg")) return "image/jpeg";
            if (name.endsWith(".gif"))   return "image/gif";
            if (name.endsWith(".ico"))   return "image/x-icon";
            if (name.endsWith(".woff"))  return "font/woff";
            if (name.endsWith(".woff2")) return "font/woff2";
            return "application/octet-stream";
        }

        private static void send(HttpExchange ex, int code, String ct, String msg)
                throws IOException {
            byte[] b = msg.getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().set("Content-Type", ct);
            ex.sendResponseHeaders(code, b.length);
            try (OutputStream os = ex.getResponseBody()) {
                os.write(b);
            }
        }
    }

    // ─── API Programari (baza de date CSV) ───────────────────────────────────

    static class AppointmentHandler implements HttpHandler {
        @Override
        public void handle(HttpExchange exchange) throws IOException {
            exchange.getResponseHeaders().set("Access-Control-Allow-Origin", "*");
            exchange.getResponseHeaders().set("Access-Control-Allow-Methods", "GET, POST, OPTIONS");
            exchange.getResponseHeaders().set("Access-Control-Allow-Headers", "Content-Type");

            switch (exchange.getRequestMethod().toUpperCase()) {
                case "OPTIONS" -> exchange.sendResponseHeaders(204, -1);
                case "POST"    -> handlePost(exchange);
                case "GET"     -> handleGet(exchange);
                default        -> sendJson(exchange, 405,
                        "{\"success\":false,\"message\":\"Method Not Allowed\"}");
            }
        }

        private void handlePost(HttpExchange ex) throws IOException {
            String body;
            try (BufferedReader br = new BufferedReader(
                    new InputStreamReader(ex.getRequestBody(), StandardCharsets.UTF_8))) {
                body = br.lines().collect(Collectors.joining("&"));
            }

            String nume = "", telefon = "", email = "", serviciu = "", data = "";
            for (String pair : body.split("&")) {
                String[] kv = pair.split("=", 2);
                if (kv.length < 2) continue;
                String key = URLDecoder.decode(kv[0], StandardCharsets.UTF_8);
                String val = URLDecoder.decode(kv[1], StandardCharsets.UTF_8);
                switch (key) {
                    case "nume"     -> nume     = val;
                    case "telefon"  -> telefon  = val;
                    case "email"    -> email    = val;
                    case "serviciu" -> serviciu = val;
                    case "data"     -> data     = val;
                }
            }

            if (nume.isBlank() || telefon.isBlank()) {
                sendJson(ex, 400,
                    "{\"success\":false,\"message\":\"Campurile Nume si Telefon sunt obligatorii.\"}");
                return;
            }

            String timestamp = LocalDateTime.now().format(FORMATTER);
            String line = String.format("\"%s\",\"%s\",\"%s\",\"%s\",\"%s\",\"%s\"%n",
                    timestamp, csv(nume), csv(telefon), csv(email), csv(serviciu), csv(data));
            Files.writeString(APPOINTMENTS_FILE.toPath(), line,
                    StandardCharsets.UTF_8, StandardOpenOption.APPEND);

            System.out.println("[Programare noua] " + timestamp
                    + " | Nume: " + nume + " | Telefon: " + telefon
                    + " | Serviciu: " + serviciu);

            sendJson(ex, 200,
                "{\"success\":true,\"message\":\"Programarea a fost inregistrata. Va vom contacta in curand!\"}");
        }

        private void handleGet(HttpExchange ex) throws IOException {
            long count = Files.lines(APPOINTMENTS_FILE.toPath()).count() - 1;
            sendJson(ex, 200, "{\"total\":" + Math.max(0, count) + "}");
        }

        private static String csv(String v) {
            return v.replace("\"", "\"\"");
        }

        private static void sendJson(HttpExchange ex, int code, String json)
                throws IOException {
            byte[] b = json.getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().set("Content-Type", "application/json; charset=UTF-8");
            ex.sendResponseHeaders(code, b.length);
            try (OutputStream os = ex.getResponseBody()) {
                os.write(b);
            }
        }
    }
}
