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
import model.AssessmentComponent;
import model.OfficialUMEvent;
import model.SubjectRecord;
import model.User;
import service.AIService;
import service.MeritManager;
import service.MeritService;
import service.SubjectManager;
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
 * HttpApiServer (T05 + T08) - zero-dependency HTTP bridge on localhost:8080.
 * No collection classes are used anywhere in this file.
 */
public class HttpApiServer implements HttpHandler {

    private static final int PORT = 8080;
    private static final String FRONTEND_DIR = "frontend";

    private final UserManager userManager;
    private final MeritManager meritManager;
    private final MeritService meritService;
    // T08: created here (loads subjects.txt) so Main.java does not need to change.
    private final SubjectManager subjectManager = new SubjectManager();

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
        if (path.equals("/api/subjects")) {
            if (!isGet) return errorJson("Use GET for /api/subjects");
            requireStudent(actor);
            return subjectList(actor);
        }
        if (path.equals("/api/subjects/add")) {
            if (!isPost) return errorJson("Use POST for /api/subjects/add");
            requireStudent(actor);
            addSubject(actor.getId(), p);
            return "{\"ok\":true}";
        }
        if (path.equals("/api/subjects/score")) {
            if (!isPost) return errorJson("Use POST for /api/subjects/score");
            requireStudent(actor);
            setSubjectScore(actor.getId(), p);
            return "{\"ok\":true}";
        }
        if (path.equals("/api/cgpa")) {
            if (!isGet) return errorJson("Use GET for /api/cgpa");
            requireStudent(actor);
            return cgpa(actor);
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
    // T08: subjects, scores, GPA / CGPA
    // ------------------------------------------------------------------

    /** Builds a SubjectRecord from the form (components = "Final:50;Midterm:50") and lets
     *  SubjectManager enforce R6 (weights sum to 100). */
    private void addSubject(String studentId, String[] p)
            throws InvalidEntryException, InvalidWeightageException {
        int semester = parseWholeNumber(param(p, "semester"), "Semester");
        int credits = parseWholeNumber(param(p, "credits"), "Credits");
        SubjectRecord s = new SubjectRecord(subjectManager.nextId(), studentId, semester,
                param(p, "code").trim(), param(p, "name").trim(), credits);

        String raw = param(p, "components").trim();
        String[] parts = raw.isEmpty() ? new String[0] : raw.split(";");
        for (int i = 0; i < parts.length; i++) {
            String[] kv = parts[i].split(":", -1);
            if (kv.length != 2) {
                throw new InvalidWeightageException("Each component needs a name and a weight.");
            }
            String compName = kv[0].trim();
            int weight;
            try {
                weight = Integer.parseInt(kv[1].trim());
            } catch (NumberFormatException e) {
                throw new InvalidWeightageException(
                        "Weight for '" + compName + "' must be a whole number.");
            }
            if (!s.addComponent(new AssessmentComponent(compName, weight, -1))) {
                throw new InvalidWeightageException(
                        "A subject can have at most " + SubjectRecord.MAX_COMPONENTS + " components.");
            }
        }
        if (!subjectManager.add(s)) {
            throw new InvalidEntryException("Subject storage is full.");
        }
    }

    /** Enters or updates one score. Checks the subject belongs to the caller, then R6. */
    private void setSubjectScore(String studentId, String[] p)
            throws InvalidEntryException, InvalidWeightageException, UnauthorizedActionException {
        String subjectId = param(p, "subjectId");
        SubjectRecord s = subjectManager.findById(subjectId);
        if (s == null) throw new InvalidEntryException("Unknown subject id: " + subjectId);
        if (!s.getStudentId().equals(studentId)) {
            throw new UnauthorizedActionException("You can only change scores of your own subjects.");
        }
        double score;
        try {
            score = Double.parseDouble(param(p, "score").trim());
        } catch (NumberFormatException e) {
            throw new InvalidWeightageException("Score must be a number.");
        }
        subjectManager.setScore(subjectId, param(p, "component"), score);
    }

    private static int parseWholeNumber(String raw, String label) throws InvalidEntryException {
        try {
            return Integer.parseInt(raw.trim());
        } catch (NumberFormatException e) {
            throw new InvalidEntryException(label + " must be a whole number.");
        }
    }

    private String subjectList(User actor) {
        StringBuilder sb = new StringBuilder("{\"ok\":true,\"subjects\":[");
        boolean first = true;
        for (int i = 0; i < subjectManager.getCount(); i++) {
            SubjectRecord s = subjectManager.getAt(i);
            if (s == null || !s.getStudentId().equals(actor.getId())) continue;
            if (!first) sb.append(",");
            first = false;
            sb.append("{\"id\":").append(q(s.getId()));
            sb.append(",\"semester\":").append(s.getSemester());
            sb.append(",\"code\":").append(q(s.getCode()));
            sb.append(",\"name\":").append(q(s.getName()));
            sb.append(",\"credits\":").append(s.getCredits());
            sb.append(",\"total\":").append(SubjectManager.round2(s.getTotalMark()));
            sb.append(",\"grade\":").append(q(s.getGrade()));
            sb.append(",\"gradePoints\":").append(s.getGradePoints());
            sb.append(",\"interpretation\":").append(q(s.getInterpretation()));
            sb.append(",\"fullyScored\":").append(s.isFullyScored());
            sb.append(",\"scoredCount\":").append(s.getScoredCount());
            sb.append(",\"components\":[");
            for (int j = 0; j < s.getComponentCount(); j++) {
                AssessmentComponent c = s.getComponentAt(j);
                if (j > 0) sb.append(",");
                sb.append("{\"name\":").append(q(c.getName()));
                sb.append(",\"weight\":").append(c.getWeight());
                sb.append(",\"score\":").append(c.isScored() ? String.valueOf(c.getScore()) : "null");
                sb.append("}");
            }
            sb.append("]}");
        }
        sb.append("]}");
        return sb.toString();
    }

    private String cgpa(User actor) {
        String sid = actor.getId();
        int[] sems = subjectManager.getSemestersOf(sid);   // empty array for a fresher
        StringBuilder sb = new StringBuilder("{\"ok\":true,\"semesters\":[");
        for (int i = 0; i < sems.length; i++) {
            double gpa = subjectManager.getSemesterGpa(sid, sems[i]);
            if (i > 0) sb.append(",");
            sb.append("{\"semester\":").append(sems[i]);
            sb.append(",\"gpa\":").append(gpa < 0 ? "null" : String.valueOf(SubjectManager.round2(gpa)));
            sb.append("}");
        }
        double cg = subjectManager.getCgpa(sid);
        sb.append("],\"cgpa\":").append(cg < 0 ? "null" : String.valueOf(SubjectManager.round2(cg)));
        sb.append(",\"countedCredits\":").append(subjectManager.getCountedCredits(sid)).append("}");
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
