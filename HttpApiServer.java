package ui;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;
import exception.*;
import model.*;
import service.*;

import java.io.*;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;

/**
 * HttpApiServer (T05) - zero-dependency HTTP bridge on localhost:8080.
 *
 * ASSUMED T03/T04 SIGNATURES (adapt the calls below if yours differ):
 *   UserManager : User login(String id, String pw) throws InvalidLoginException
 *                 User findById(String id)                      // null if unknown
 *   User        : getId(), getName(), getMenuOptions() -> String[]
 *   MeritEntry  : getId(), getStudentId(), getTitle(), getDate(), getStatus(),
 *                 getExtra1(), getExtra2(), getTypeLabel(), calculateMeritPoints()
 *   MeritService: MeritEntry addEntry(User actor, String type, String title, String date,
 *                     String extra1, String extra2) throws InvalidEntryException, DuplicateEntryException
 *                 void review(User actor, String entryId, String decision, String note)
 *                     throws UnauthorizedActionException, InvalidEntryException
 *                 void delete(User actor, String entryId)
 *                     throws UnauthorizedActionException, InvalidEntryException
 *                 MeritEntry[] getEntriesFor(String studentId)   // exact-size array
 *                 MeritEntry[] getPending()                      // exact-size array
 *   AIService   : String[] classify(String text) throws AIServiceException   // 5 fields
 *                 String[] keywordClassify(String text)                      // offline baseline
 *                 String advise(double[] pointsByType) throws AIServiceException
 *                 String ruleBasedAdvice(double[] pointsByType)
 *
 * No collection types are declared here; only plain arrays and StringBuilder.
 */
public class HttpApiServer implements HttpHandler {

    private static final int PORT = 8080;
    private static final String FRONTEND_DIR = "frontend";
    private static final int MERIT_GOAL = 50;
    private static final String[] TYPE_NAMES = {"Official UM Events", "External Community", "Academic Achievements"};

    private final UserManager userManager;
    private final MeritService meritService;
    private final AIService aiService;

    public HttpApiServer(UserManager userManager, MeritService meritService, AIService aiService) {
        this.userManager = userManager;
        this.meritService = meritService;
        this.aiService = aiService;
    }

    /** Start listening on localhost:8080. */
    public void start() throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress("localhost", PORT), 0);
        server.createContext("/", this);
        server.setExecutor(null); // default single-thread executor is fine for the demo
        server.start();
        System.out.println("Server running at http://localhost:" + PORT);
    }

    // ------------------------------------------------------------------
    // Entry point for every request
    // ------------------------------------------------------------------
    @Override
    public void handle(HttpExchange ex) throws IOException {
        String path = ex.getRequestURI().getPath();
        if (path.startsWith("/api/")) {
            handleApi(ex, path);
        } else {
            serveStatic(ex, path);
        }
    }

    private void handleApi(HttpExchange ex, String path) throws IOException {
        String method = ex.getRequestMethod();
        String raw = method.equals("POST") ? readBody(ex) : ex.getRequestURI().getRawQuery();
        String[] params = parseParams(raw);
        String json;
        try {
            json = route(path, method, params);
        } catch (InvalidEntryException | DuplicateEntryException | InvalidLoginException
                 | UnauthorizedActionException | AIServiceException | InvalidWeightageException e) {
            // All six custom exceptions end up here -> {"ok":false,"error":"..."}
            json = errorJson(e.getMessage());
        } catch (Exception e) {
            json = errorJson("Unexpected server error: " + e.getMessage());
        }
        sendBytes(ex, 200, "application/json; charset=utf-8", json.getBytes(StandardCharsets.UTF_8));
    }

    // ------------------------------------------------------------------
    // Routing
    // ------------------------------------------------------------------
    private String route(String path, String method, String[] p) throws Exception {
        boolean isPost = method.equals("POST");
        boolean isGet = method.equals("GET");

        if (path.equals("/api/login")) {
            if (!isPost) return errorJson("Use POST for /api/login");
            return login(p);
        }
        // Every other endpoint: look up the user and re-check role on EVERY request.
        User actor = requireUser(p);

        if (path.equals("/api/merit")) {
            if (!isGet) return errorJson("Use GET for /api/merit");
            return meritList(actor);
        }
        if (path.equals("/api/merit/add")) {
            if (!isPost) return errorJson("Use POST for /api/merit/add");
            requireStudent(actor);
            MeritEntry e = meritService.addEntry(actor, param(p, "type"), param(p, "title"),
                    param(p, "date"), param(p, "extra1"), param(p, "extra2"));
            return "{\"ok\":true,\"entry\":" + entryJson(e) + "}";
        }
        if (path.equals("/api/merit/pending")) {
            if (!isGet) return errorJson("Use GET for /api/merit/pending");
            requireAdmin(actor);
            return pendingList();
        }
        if (path.equals("/api/merit/review")) {
            if (!isPost) return errorJson("Use POST for /api/merit/review");
            requireAdmin(actor); // R4: a Student is refused here
            meritService.review(actor, param(p, "entryId"), param(p, "decision"), param(p, "note"));
            return "{\"ok\":true}";
        }
        if (path.equals("/api/merit/delete")) {
            if (!isPost) return errorJson("Use POST for /api/merit/delete");
            meritService.delete(actor, param(p, "entryId")); // R8 checked in the service
            return "{\"ok\":true}";
        }
        if (path.equals("/api/ai/classify")) {
            if (!isPost) return errorJson("Use POST for /api/ai/classify");
            return classify(param(p, "text"));
        }
        if (path.equals("/api/ai/advice")) {
            if (!isGet) return errorJson("Use GET for /api/ai/advice");
            requireStudent(actor);
            return advice(actor);
        }
        return errorJson("Unknown endpoint: " + path);
    }

    // ------------------------------------------------------------------
    // Endpoint implementations
    // ------------------------------------------------------------------
    private String login(String[] p) throws InvalidLoginException {
        User u = userManager.login(param(p, "userId"), param(p, "password"));
        StringBuilder sb = new StringBuilder();
        sb.append("{\"ok\":true,\"userId\":").append(q(u.getId()));
        sb.append(",\"name\":").append(q(u.getName()));
        sb.append(",\"role\":").append(q(u instanceof Admin ? "ADMIN" : "STUDENT"));
        sb.append(",\"menu\":["); // polymorphic call: getMenuOptions()
        String[] menu = u.getMenuOptions();
        for (int i = 0; i < menu.length; i++) {
            if (i > 0) sb.append(",");
            sb.append(q(menu[i]));
        }
        sb.append("]}");
        return sb.toString();
    }

    private String meritList(User actor) {
        MeritEntry[] list = meritService.getEntriesFor(actor.getId());
        double[] byType = approvedPointsByType(list);
        double total = byType[0] + byType[1] + byType[2];

        StringBuilder sb = new StringBuilder("{\"ok\":true,\"entries\":[");
        boolean first = true;
        for (int i = 0; i < list.length; i++) {
            if (list[i] == null) continue;
            if (!first) sb.append(",");
            sb.append(entryJson(list[i]));
            first = false;
        }
        sb.append("],\"pointsByType\":[");
        for (int i = 0; i < 3; i++) {
            if (i > 0) sb.append(",");
            sb.append("{\"label\":").append(q(TYPE_NAMES[i])).append(",\"points\":").append(num(byType[i])).append("}");
        }
        sb.append("],\"total\":").append(num(total));
        sb.append(",\"goal\":").append(MERIT_GOAL).append("}");
        return sb.toString();
    }

    private String pendingList() {
        MeritEntry[] list = meritService.getPending();
        StringBuilder sb = new StringBuilder("{\"ok\":true,\"entries\":[");
        boolean first = true;
        for (int i = 0; i < list.length; i++) {
            if (list[i] == null) continue;
            if (!first) sb.append(",");
            sb.append(entryJson(list[i]));
            first = false;
        }
        sb.append("]}");
        return sb.toString();
    }

    /** R5: on any AI failure fall back to keyword rules and tell the user. */
    private String classify(String text) {
        String[] r;
        String notice = "";
        boolean fallback = false;
        try {
            r = aiService.classify(text);
        } catch (AIServiceException e) {
            r = aiService.keywordClassify(text);
            notice = "AI unavailable, used keyword rules instead: " + e.getMessage();
            fallback = true;
        }
        StringBuilder sb = new StringBuilder("{\"ok\":true");
        sb.append(",\"category\":").append(q(r[0]));
        sb.append(",\"entryType\":").append(q(r[1]));
        sb.append(",\"level\":").append(q(r[2]));
        sb.append(",\"confidence\":").append(q(r[3]));
        sb.append(",\"reason\":").append(q(r[4]));
        sb.append(",\"fallback\":").append(fallback);
        sb.append(",\"notice\":").append(q(notice)).append("}");
        return sb.toString();
    }

    private String advice(User actor) {
        double[] byType = approvedPointsByType(meritService.getEntriesFor(actor.getId()));
        String text;
        String notice = "";
        try {
            text = aiService.advise(byType);
        } catch (AIServiceException e) {
            text = aiService.ruleBasedAdvice(byType);
            notice = "AI unavailable, showing rule-based advice.";
        }
        return "{\"ok\":true,\"advice\":" + q(text) + ",\"notice\":" + q(notice) + "}";
    }

    // ------------------------------------------------------------------
    // Role checks (R4)
    // ------------------------------------------------------------------
    private User requireUser(String[] p) throws InvalidLoginException {
        User u = userManager.findById(param(p, "userId"));
        if (u == null) throw new InvalidLoginException("Unknown user. Please log in again.");
        return u;
    }

    private void requireAdmin(User u) throws UnauthorizedActionException {
        if (!(u instanceof Admin)) throw new UnauthorizedActionException("Only Admin/AJK can do this action.");
    }

    private void requireStudent(User u) throws UnauthorizedActionException {
        if (!(u instanceof Student)) throw new UnauthorizedActionException("Only Students can do this action.");
    }

    // ------------------------------------------------------------------
    // Merit helpers
    // ------------------------------------------------------------------
    /** Approved points only (R7). Index 0 = Official UM, 1 = External, 2 = Academic. */
    private double[] approvedPointsByType(MeritEntry[] list) {
        double[] sums = new double[3];
        for (int i = 0; i < list.length; i++) {
            MeritEntry e = list[i];
            if (e == null || !"APPROVED".equals(e.getStatus())) continue;
            int idx = (e instanceof OfficialUMEvent) ? 0 : (e instanceof ExternalCommunityEvent) ? 1 : 2;
            sums[idx] += e.calculateMeritPoints(); // polymorphic call
        }
        return sums;
    }

    private String entryJson(MeritEntry e) {
        StringBuilder sb = new StringBuilder("{");
        sb.append("\"id\":").append(q(e.getId()));
        sb.append(",\"studentId\":").append(q(e.getStudentId()));
        sb.append(",\"type\":").append(q(e.getTypeLabel()));
        sb.append(",\"title\":").append(q(e.getTitle()));
        sb.append(",\"date\":").append(q(e.getDate()));
        sb.append(",\"status\":").append(q(e.getStatus()));
        sb.append(",\"extra1\":").append(q(e.getExtra1()));
        sb.append(",\"extra2\":").append(q(e.getExtra2()));
        sb.append(",\"points\":").append(num(e.calculateMeritPoints()));
        sb.append("}");
        return sb.toString();
    }

    // ------------------------------------------------------------------
    // Form parsing: split("&") / split("=") into plain String[]
    // ------------------------------------------------------------------
    /** Returns a flat array [key0, value0, key1, value1, ...]. */
    private static String[] parseParams(String raw) {
        if (raw == null || raw.isEmpty()) return new String[0];
        String[] pairs = raw.split("&");
        String[] flat = new String[pairs.length * 2];
        for (int i = 0; i < pairs.length; i++) {
            String[] kv = pairs[i].split("=", 2);
            flat[i * 2] = URLDecoder.decode(kv[0], StandardCharsets.UTF_8);
            flat[i * 2 + 1] = kv.length > 1 ? URLDecoder.decode(kv[1], StandardCharsets.UTF_8) : "";
        }
        return flat;
    }

    private static String param(String[] flat, String key) {
        for (int i = 0; i + 1 < flat.length; i += 2) {
            if (flat[i].equals(key)) return flat[i + 1];
        }
        return "";
    }

    private static String readBody(HttpExchange ex) throws IOException {
        InputStream in = ex.getRequestBody();
        byte[] bytes = in.readAllBytes();
        return new String(bytes, StandardCharsets.UTF_8);
    }

    // ------------------------------------------------------------------
    // Hand-built JSON helpers
    // ------------------------------------------------------------------
    private static String errorJson(String msg) {
        return "{\"ok\":false,\"error\":" + q(msg) + "}";
    }

    /** Quote + escape a string for JSON. Null becomes "". */
    private static String q(String s) {
        if (s == null) s = "";
        StringBuilder sb = new StringBuilder("\"");
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"':  sb.append("\\\""); break;
                case '\\': sb.append("\\\\"); break;
                case '\n': sb.append("\\n"); break;
                case '\r': sb.append("\\r"); break;
                case '\t': sb.append("\\t"); break;
                default:
                    if (c < 0x20) sb.append(String.format("\\u%04x", (int) c));
                    else sb.append(c);
            }
        }
        return sb.append("\"").toString();
    }

    private static String num(double d) {
        return d == Math.floor(d) ? String.valueOf((long) d) : String.valueOf(d);
    }

    // ------------------------------------------------------------------
    // Static files from /frontend
    // ------------------------------------------------------------------
    private void serveStatic(HttpExchange ex, String path) throws IOException {
        if (path.equals("/")) path = "/index.html";
        if (path.contains("..")) {
            sendBytes(ex, 403, "text/plain", "Forbidden".getBytes(StandardCharsets.UTF_8));
            return;
        }
        File f = new File(FRONTEND_DIR + path);
        if (!f.isFile()) {
            sendBytes(ex, 404, "text/plain", "Not found".getBytes(StandardCharsets.UTF_8));
            return;
        }
        FileInputStream in = new FileInputStream(f);
        byte[] bytes = in.readAllBytes();
        in.close();
        sendBytes(ex, 200, contentType(path), bytes);
    }

    private static String contentType(String path) {
        if (path.endsWith(".html")) return "text/html; charset=utf-8";
        if (path.endsWith(".css")) return "text/css; charset=utf-8";
        if (path.endsWith(".js")) return "application/javascript; charset=utf-8";
        if (path.endsWith(".png")) return "image/png";
        if (path.endsWith(".svg")) return "image/svg+xml";
        return "application/octet-stream";
    }

    private static void sendBytes(HttpExchange ex, int status, String type, byte[] body) throws IOException {
        ex.getResponseHeaders().set("Content-Type", type);
        ex.sendResponseHeaders(status, body.length);
        OutputStream out = ex.getResponseBody();
        out.write(body);
        out.close();
    }
}
