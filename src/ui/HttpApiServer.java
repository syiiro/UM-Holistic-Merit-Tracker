package ui;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;
import exception.AIServiceException;
import exception.DuplicateEntryException;
import exception.InvalidEntryException;
import exception.InvalidLoginException;
import exception.InvalidWeightageException;
import exception.UnauthorizedActionException;
import model.AcademicAchievement;
import model.ExternalCommunityEvent;
import model.MeritEntry;
import model.OfficialUMEvent;
import model.User;
import service.AIService;
import service.MeritManager;
import service.MeritService;
import service.UserManager;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;

/**
 * HttpApiServer (T05) - zero-dependency HTTP bridge on localhost:8080.
 * No collection classes are used anywhere in this file.
 */
public class HttpApiServer implements HttpHandler {

    private static final int PORT = 8080;
    private static final String FRONTEND_DIR = "frontend";

    private final UserManager userManager;
    private final MeritManager meritManager;
    private final MeritService meritService;

    public HttpApiServer(UserManager userManager, MeritManager meritManager, MeritService meritService) {
        this.userManager = userManager;
        this.meritManager = meritManager;
        this.meritService = meritService;
    }

    /** Start listening on localhost:8080. */
    public void start() throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress("localhost", PORT), 0);
        server.createContext("/", this);
        server.setExecutor(null);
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

        // Re-verify user & role from UserManager on every protected request (R4)
        User actor = requireUser(p);

        if (path.equals("/api/merit")) {
            if (!isGet) return errorJson("Use GET for /api/merit");
            return meritList(actor);
        }
        if (path.equals("/api/merit/add")) {
            if (!isPost) return errorJson("Use POST for /api/merit/add");
            requireStudent(actor);
            MeritEntry created = addMeritEntry(actor.getId(), p);
            return "{\"ok\":true,\"entry\":" + entryJson(created) + "}";
        }
        if (path.equals("/api/merit/pending")) {
            if (!isGet) return errorJson("Use GET for /api/merit/pending");
            requireAdmin(actor);
            return pendingList();
        }
        if (path.equals("/api/merit/review")) {
            if (!isPost) return errorJson("Use POST for /api/merit/review");
            requireAdmin(actor);
            meritService.review(actor.getId(), param(p, "entryId"), param(p, "decision"), param(p, "note"));
            return "{\"ok\":true}";
        }
        if (path.equals("/api/merit/delete")) {
            if (!isPost) return errorJson("Use POST for /api/merit/delete");
            meritService.delete(actor.getId(), param(p, "entryId"));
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
        String id = param(p, "userId").trim();
        String pw = param(p, "password");
        User u = userManager.findById(id);
        if (u == null || !u.getPassword().equals(pw)) {
            throw new InvalidLoginException("Invalid user ID or password.");
        }
        StringBuilder sb = new StringBuilder();
        sb.append("{\"ok\":true,\"userId\":").append(q(u.getId()));
        sb.append(",\"name\":").append(q(u.getName()));
        sb.append(",\"role\":").append(q(u.getRole()));
        sb.append(",\"menu\":[");
        String[] menu = u.getMenuOptions();
        for (int i = 0; i < menu.length; i++) {
            if (i > 0) sb.append(",");
            sb.append(q(menu[i]));
        }
        sb.append("]}");
        return sb.toString();
    }

    private MeritEntry addMeritEntry(String studentId, String[] p)
            throws InvalidEntryException, DuplicateEntryException {
        String type = param(p, "type").trim().toUpperCase();
        String title = param(p, "title");
        String date = param(p, "date");
        String extra1 = param(p, "extra1");
        String extra2 = param(p, "extra2");

        if (type.equals("OFF")) {
            return meritService.addOfficialEvent(studentId, title, date, extra1, extra2);
        } else if (type.equals("EXT")) {
            double hours;
            try {
                hours = Double.parseDouble(extra1.trim());
            } catch (NumberFormatException e) {
                throw new InvalidEntryException("Hours must be a valid number greater than 0.");
            }
            return meritService.addExternalEvent(studentId, title, date, hours, extra2);
        } else if (type.equals("ACA")) {
            return meritService.addAcademicAchievement(studentId, title, date, extra1, extra2);
        }
        throw new InvalidEntryException("Unknown merit entry type: " + type);
    }

    private String meritList(User actor) {
        String sid = actor.getId();
        int[] byCat = meritService.getPointsByCategory(sid);
        int total = meritService.getTotalPoints(sid);
        int pct = meritService.getProgressPercent(sid);
        int toGoal = meritService.getPointsToGoal(sid);

        StringBuilder sb = new StringBuilder("{\"ok\":true,\"entries\":[");
        boolean first = true;
        for (int i = 0; i < meritManager.getCount(); i++) {
            MeritEntry e = meritManager.getAt(i);
            if (e != null && e.getStudentId().equals(sid)) {
                if (!first) sb.append(",");
                sb.append(entryJson(e));
                first = false;
            }
        }
        sb.append("],\"pointsByCategory\":[");
        for (int i = 0; i < 3; i++) {
            if (i > 0) sb.append(",");
            sb.append("{\"label\":").append(q(MeritService.CATEGORY_LABELS[i]))
              .append(",\"points\":").append(byCat[i]).append("}");
        }
        sb.append("],\"total\":").append(total);
        sb.append(",\"goal\":").append(MeritService.GOAL_POINTS);
        sb.append(",\"progressPercent\":").append(pct);
        sb.append(",\"pointsToGoal\":").append(toGoal).append("}");
        return sb.toString();
    }

    private String pendingList() {
        StringBuilder sb = new StringBuilder("{\"ok\":true,\"entries\":[");
        boolean first = true;
        for (int i = 0; i < meritManager.getCount(); i++) {
            MeritEntry e = meritManager.getAt(i);
            if (e != null && MeritService.PENDING.equals(e.getStatus())) {
                if (!first) sb.append(",");
                sb.append(entryJson(e));
                first = false;
            }
        }
        sb.append("]}");
        return sb.toString();
    }

    private String classify(String text) {
        AIService.ClassificationResult r = AIService.classifyWithFallback(text);
        StringBuilder sb = new StringBuilder("{\"ok\":true");
        sb.append(",\"category\":").append(q(r.category));
        sb.append(",\"entryType\":").append(q(r.entryType));
        sb.append(",\"level\":").append(q(r.level));
        sb.append(",\"confidence\":").append(r.confidence);
        sb.append(",\"reason\":").append(q(r.reason));
        sb.append(",\"source\":").append(q(r.source));
        sb.append(",\"notice\":").append(q(r.notice)).append("}");
        return sb.toString();
    }

    private String advice(User actor) {
        int[] byCat = meritService.getPointsByCategory(actor.getId());
        AIService.AdviceResult r = AIService.adviseWithFallback(byCat);
        StringBuilder sb = new StringBuilder("{\"ok\":true,\"suggestions\":[");
        for (int i = 0; i < r.suggestions.length; i++) {
            if (i > 0) sb.append(",");
            sb.append(q(r.suggestions[i]));
        }
        sb.append("],\"source\":").append(q(r.source));
        sb.append(",\"notice\":").append(q(r.notice)).append("}");
        return sb.toString();
    }

    // ------------------------------------------------------------------
    // Role checks (R4)
    // ------------------------------------------------------------------
    private User requireUser(String[] p) throws InvalidLoginException {
        User u = userManager.findById(param(p, "userId").trim());
        if (u == null) throw new InvalidLoginException("Unknown user. Please log in again.");
        return u;
    }

    private void requireAdmin(User u) throws UnauthorizedActionException {
        if (!"ADMIN".equals(u.getRole())) {
            throw new UnauthorizedActionException("Only Admin/AJK can do this action.");
        }
    }

    private void requireStudent(User u) throws UnauthorizedActionException {
        if (!"STUDENT".equals(u.getRole())) {
            throw new UnauthorizedActionException("Only Students can do this action.");
        }
    }

    // ------------------------------------------------------------------
    // JSON serialization for MeritEntry subclasses
    // ------------------------------------------------------------------
    private String entryJson(MeritEntry e) {
        User student = userManager.findById(e.getStudentId());
        String studentName = (student != null) ? student.getName() : e.getStudentId();

        String extra1 = "";
        String extra2 = "";
        if (e instanceof OfficialUMEvent) {
            OfficialUMEvent o = (OfficialUMEvent) e;
            extra1 = o.getRole();
            extra2 = o.getLevel();
        } else if (e instanceof ExternalCommunityEvent) {
            ExternalCommunityEvent ext = (ExternalCommunityEvent) e;
            double h = ext.getHours();
            extra1 = (h == (long) h ? String.valueOf((long) h) : String.valueOf(h)) + " hrs";
            extra2 = ext.getOrganisation();
        } else if (e instanceof AcademicAchievement) {
            AcademicAchievement a = (AcademicAchievement) e;
            extra1 = a.getType();
            extra2 = a.getLevel();
        }

        StringBuilder sb = new StringBuilder("{");
        sb.append("\"id\":").append(q(e.getId()));
        sb.append(",\"studentId\":").append(q(e.getStudentId()));
        sb.append(",\"studentName\":").append(q(studentName));
        sb.append(",\"type\":").append(q(e.getTypeLabel()));
        sb.append(",\"title\":").append(q(e.getTitle()));
        sb.append(",\"date\":").append(q(e.getDate()));
        sb.append(",\"status\":").append(q(e.getStatus()));
        sb.append(",\"extra1\":").append(q(extra1));
        sb.append(",\"extra2\":").append(q(extra2));
        sb.append(",\"points\":").append(e.calculateMeritPoints());
        sb.append("}");
        return sb.toString();
    }

    // ------------------------------------------------------------------
    // Form parsing: split("&") / split("=") into plain String[]
    // ------------------------------------------------------------------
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
        try (FileInputStream in = new FileInputStream(f)) {
            byte[] bytes = in.readAllBytes();
            sendBytes(ex, 200, contentType(path), bytes);
        }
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
        try (OutputStream out = ex.getResponseBody()) {
            out.write(body);
        }
    }
}