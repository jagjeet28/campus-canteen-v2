import com.sun.net.httpserver.*;
import java.io.*;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/** Entry point: starts the HTTP server, serves the web/ folder and exposes the REST API. */
@SuppressWarnings("unchecked")
public class Main {
    static final CanteenService svc = new CanteenService();
    static final Map<String, Map<String, Object>> sessions = new ConcurrentHashMap<>();
    static final long SESSION_MS = 8L * 3600 * 1000; // sessions expire after 8 hours
    static final Set<String> STAFF_ONLY = Set.of("/api/queue", "/api/status", "/api/toggle", "/api/menu/save", "/api/menu/delete", "/api/report");
    static final Set<String> PUBLIC = Set.of("/api/login", "/api/register", "/api/health");

    public static void main(String[] args) throws Exception {
        Db.init();
        int port = Integer.parseInt(Db.env("PORT", "8080"));
        HttpServer server = HttpServer.create(new InetSocketAddress(port), 0);
        server.createContext("/api/", Main::api);
        server.createContext("/", Main::files);
        server.setExecutor(java.util.concurrent.Executors.newFixedThreadPool(8));
        server.start();
        System.out.println("Campus Canteen running -> http://localhost:" + port);
        System.out.println("Staff login: staff@canteen.com / staff123");
    }

    static void cors(HttpExchange ex) {
        var h = ex.getResponseHeaders();
        h.set("Access-Control-Allow-Origin", Db.env("ALLOWED_ORIGIN", "*"));
        h.set("Access-Control-Allow-Headers", "Content-Type, Authorization");
        h.set("Access-Control-Allow-Methods", "GET, POST, OPTIONS");
    }

    static void send(HttpExchange ex, int code, Object body) throws IOException {
        byte[] b = Json.toJson(body).getBytes(StandardCharsets.UTF_8);
        cors(ex);
        ex.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        ex.sendResponseHeaders(code, b.length);
        try (OutputStream o = ex.getResponseBody()) { o.write(b); }
    }

    static String str(Map<?, ?> m, String k) { Object v = m.get(k); return v == null ? "" : v.toString(); }
    static int num(Map<?, ?> m, String k) { try { return ((Number) m.get(k)).intValue(); } catch (Exception e) { throw new ApiException(400, "Missing or invalid field: " + k); } }

    static Map<String, Object> startSession(Map<String, Object> u) {
        String t = UUID.randomUUID().toString();
        u.put("exp", System.currentTimeMillis() + SESSION_MS); sessions.put(t, u);
        Map<String, Object> r = new LinkedHashMap<>(); r.put("token", t); r.put("name", u.get("name")); r.put("role", u.get("role"));
        return r;
    }

    static void api(HttpExchange ex) throws IOException {
        try {
            String m = ex.getRequestMethod(), path = ex.getRequestURI().getPath();
            if (m.equals("OPTIONS")) { cors(ex); ex.sendResponseHeaders(204, -1); ex.close(); return; }
            Map<String, Object> body = new HashMap<>();
            if (m.equals("POST")) { Object p = Json.parse(new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8)); if (p instanceof Map<?, ?> mm) body = (Map<String, Object>) mm; }
            String auth = ex.getRequestHeaders().getFirst("Authorization");
            Map<String, Object> user = auth == null ? null : sessions.get(auth);
            if (user != null && ((Long) user.get("exp")) < System.currentTimeMillis()) { sessions.remove(auth); user = null; }
            if (!PUBLIC.contains(path) && user == null) throw new ApiException(401, "Please log in");
            boolean staff = user != null && "STAFF".equals(user.get("role"));
            if (STAFF_ONLY.contains(path) && !staff) throw new ApiException(403, "Staff only");
            int uid = user == null ? 0 : ((Number) user.get("id")).intValue();

            Object res = switch (m + " " + path) {
                case "GET /api/health" -> Map.of("ok", true);
                case "POST /api/register" -> startSession(svc.register(str(body, "name"), str(body, "email"), str(body, "password")));
                case "POST /api/login" -> startSession(svc.login(str(body, "email"), str(body, "password")));
                case "POST /api/logout" -> { sessions.remove(auth); yield Map.of("ok", true); }
                case "GET /api/menu" -> svc.menu();
                case "POST /api/orders" -> svc.placeOrder(uid, (List<Object>) body.get("items"), str(body, "method"), str(body, "upi").trim());
                case "GET /api/orders" -> svc.myOrders(uid);
                case "POST /api/cancel" -> { svc.cancel(uid, num(body, "id")); yield Map.of("ok", true); }
                case "POST /api/feedback" -> { svc.feedback(uid, num(body, "id"), num(body, "rating"), str(body, "comment")); yield Map.of("ok", true); }
                case "GET /api/queue" -> svc.queue();
                case "POST /api/status" -> { svc.setStatus(num(body, "id"), str(body, "status")); yield Map.of("ok", true); }
                case "POST /api/toggle" -> { svc.toggleItem(num(body, "id")); yield Map.of("ok", true); }
                case "POST /api/menu/save" -> { svc.saveItem(body.get("id") == null ? null : num(body, "id"), str(body, "name"), str(body, "category"), str(body, "price"), num(body, "prep")); yield Map.of("ok", true); }
                case "POST /api/menu/delete" -> Map.of("result", svc.deleteItem(num(body, "id")));
                case "GET /api/report" -> svc.report();
                default -> throw new ApiException(404, "Not found");
            };
            send(ex, 200, res);
        } catch (ApiException e) {
            send(ex, e.code, Map.of("error", e.getMessage()));
        } catch (Exception e) {
            e.printStackTrace();
            send(ex, 500, Map.of("error", "Server error: " + e.getMessage()));
        }
    }

    static void files(HttpExchange ex) throws IOException {
        String p = ex.getRequestURI().getPath(); if (p.equals("/")) p = "/index.html";
        Path root = Path.of("web"), f = Path.of("web", p).normalize();
        if (!f.startsWith(root) || !Files.isRegularFile(f)) {
            byte[] b = "Not found".getBytes(); ex.sendResponseHeaders(404, b.length);
            try (OutputStream o = ex.getResponseBody()) { o.write(b); } return;
        }
        String n = f.toString();
        String ct = n.endsWith(".html") ? "text/html; charset=utf-8" : n.endsWith(".css") ? "text/css; charset=utf-8" : n.endsWith(".js") ? "application/javascript; charset=utf-8" : "application/octet-stream";
        byte[] b = Files.readAllBytes(f);
        ex.getResponseHeaders().set("Content-Type", ct); ex.getResponseHeaders().set("Cache-Control", "no-cache");
        ex.sendResponseHeaders(200, b.length);
        try (OutputStream o = ex.getResponseBody()) { o.write(b); }
    }
}
