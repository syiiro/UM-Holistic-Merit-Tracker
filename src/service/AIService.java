package service;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URL;
import java.nio.charset.StandardCharsets;

import exception.AIServiceException;

/**
 * T04 - AI features (SPEC section 6). No collection classes are used anywhere in this file.
 *
 * 1. Auto-Classifier (hybrid):
 *      keywordClassify()      -> instant offline baseline (also the fallback)
 *      classify()             -> baseline + Gemini call; THROWS AIServiceException on any failure
 *      classifyWithFallback() -> same, but catches the exception and returns the keyword result + notice
 * 2. Merit Advisor:
 *      advise()               -> per-category points summary sent to Gemini; 3 suggestions; throws on failure
 *      adviseWithFallback()   -> catches and returns a rule-based message built in Java
 *
 * The API key is read from the GEMINI_API_KEY environment variable ONLY. It is never stored in code.
 */
public class AIService {

    // ---------- configuration ----------

    /** Default model. Can be overridden via GEMINI_MODEL without recompiling. */
    public static final String MODEL = "gemini-3.1-flash-lite-preview";
    private static final String ENDPOINT_BASE = "https://generativelanguage.googleapis.com/v1beta/models/";
    private static final int TIMEOUT_SECONDS = 35;

    /** Approved categories (SPEC section 8, decision 2). */
    public static final String[] CATEGORIES = {
        "Leadership", "Community Service", "Academic Excellence", "Sports & Recreation", "Arts & Culture"
    };
    private static final String[] ENTRY_TYPES = { "OFF", "EXT", "ACA" };
    private static final String[] LEVELS = { "Faculty", "University", "National", "International" };

    // ---------- result holders (plain objects, no collections) ----------

    /** One classification. source = "AI" or "KEYWORD". notice is "" unless we fell back. */
    public static class ClassificationResult {
        public final String category;
        public final String entryType;   // OFF | EXT | ACA
        public final String level;       // Faculty | University | National | International
        public final double confidence;  // 0..1
        public final String reason;
        public final String source;
        public final String notice;

        public ClassificationResult(String category, String entryType, String level,
                                    double confidence, String reason, String source, String notice) {
            this.category = category;
            this.entryType = entryType;
            this.level = level;
            this.confidence = confidence;
            this.reason = reason;
            this.source = source;
            this.notice = notice;
        }

        /** The same single-line format the model is asked to produce. */
        public String toLine() {
            return category + "|" + entryType + "|" + level + "|" + confidence + "|" + reason;
        }
    }

    /** Exactly 3 suggestions. source = "AI" or "RULES". */
    public static class AdviceResult {
        public final String[] suggestions;
        public final String source;
        public final String notice;

        public AdviceResult(String[] suggestions, String source, String notice) {
            this.suggestions = suggestions;
            this.source = source;
            this.notice = notice;
        }
    }

    // =====================================================================
    // 1. CLASSIFIER
    // =====================================================================

    private static final String[][] KEYWORDS = {
        /* Leadership          */ { "president", "chairperson", "chairman", "secretary", "treasurer", "ajk",
                                    "committee", "director", "coordinator", "exco", "leader", "head of", "in charge" },
        /* Community Service   */ { "volunteer", "food bank", "charity", "community", "donation", "donate",
                                    "gotong", "soup kitchen", "orphanage", "fundraising", "fundraiser",
                                    "outreach", "clean-up", "cleanup", "homeless", "relief" },
        /* Academic Excellence */ { "dean", "competition", "hackathon", "olympiad", "research", "publication",
                                    "scholarship", "conference", "datathon", "symposium" },
        /* Sports & Recreation */ { "football", "futsal", "badminton", "basketball", "tournament", "marathon",
                                    "sukan", "sports", "swimming", "hockey", "athlet", "volleyball", "takraw",
                                    "netball", "tennis", "rugby", "cycling" },
        /* Arts & Culture      */ { "music", "concert", "choir", "theatre", "theater", "drama", "exhibition",
                                    "cultural", "culture", "gamelan", "angklung", "photography", " dance",
                                    " film", "painting", "orchestra", "pameran", "poetry" }
    };

    private static final String[] UM_MARKERS = {
        " um ", "universiti malaya", "university of malaya", "faculty", "fsktm",
        "residential college", "kolej", "orientation", "ajk"
    };

    /** Keyword-rule classification. Never fails and never touches the network. */
    public static ClassificationResult keywordClassify(String text) {
        String lower = (text == null) ? "" : text.toLowerCase();
        String padded = " " + lower + " ";

        int bestIdx = -1;
        int bestHits = 0;
        String bestFirst = "";
        for (int c = 0; c < KEYWORDS.length; c++) {
            int hits = 0;
            String first = "";
            for (int k = 0; k < KEYWORDS[c].length; k++) {
                if (padded.contains(KEYWORDS[c][k])) {
                    hits++;
                    if (first.isEmpty()) first = KEYWORDS[c][k].trim();
                }
            }
            if (hits > bestHits) {
                bestHits = hits;
                bestIdx = c;
                bestFirst = first;
            }
        }

        String category;
        double confidence;
        String reason;
        if (bestIdx < 0) {
            category = "Community Service";
            confidence = 0.30;
            reason = "No strong keyword found; please check the category yourself.";
        } else {
            category = CATEGORIES[bestIdx];
            confidence = round2(Math.min(0.90, 0.50 + 0.10 * bestHits));
            reason = "Keyword match: \"" + bestFirst + "\".";
        }

        String entryType = guessEntryType(padded, category);
        String level = guessLevel(padded, entryType);
        return new ClassificationResult(category, entryType, level, confidence, reason, "KEYWORD", "");
    }

    private static String guessEntryType(String padded, String category) {
        if (category.equals("Academic Excellence")) return "ACA";
        String plain = padded.replaceAll("[^a-z0-9 ]", " ");
        for (int i = 0; i < UM_MARKERS.length; i++) {
            if (plain.contains(UM_MARKERS[i])) return "OFF";
        }
        return "EXT";
    }

    private static String guessLevel(String padded, String entryType) {
        String level = "Faculty";
        if (padded.contains("international")) level = "International";
        else if (padded.contains("national") || padded.contains("nasional")) level = "National";
        else if (padded.contains("university") || padded.contains("universiti") || padded.contains("varsity")) level = "University";
        if (entryType.equals("OFF") && level.equals("International")) level = "National";
        return level;
    }

    /**
     * Keyword baseline, then Gemini. Returns the AI result, or THROWS AIServiceException
     * (no key, timeout, HTTP error, empty or malformed reply). Callers fall back to keywordFallback().
     */
    public static ClassificationResult classify(String text) throws AIServiceException {
        if (text == null || text.trim().isEmpty()) {
            throw new AIServiceException("Please enter an activity description to classify.");
        }
        ClassificationResult baseline = keywordClassify(text);
        String reply = callGemini(buildClassifyPrompt(text.trim(), baseline));
        return parseModelLine(reply);
    }

    /** Convenience for the HTTP handler: AI result if possible, else keyword result with a notice. */
    public static ClassificationResult classifyWithFallback(String text) {
        try {
            return classify(text);
        } catch (AIServiceException e) {
            return keywordFallback(text, e);
        }
    }

    /** The keyword result carrying a user-facing notice that explains why the AI was not used (R5). */
    public static ClassificationResult keywordFallback(String text, AIServiceException cause) {
        ClassificationResult k = keywordClassify(text);
        String notice = "AI unavailable (" + cause.getMessage() + ") Showing the keyword-rule result instead.";
        return new ClassificationResult(k.category, k.entryType, k.level, k.confidence, k.reason, "KEYWORD", notice);
    }

    private static String buildClassifyPrompt(String text, ClassificationResult baseline) {
        return "You classify university student activities for a merit tracker.\n"
             + "Activity description: \"" + text + "\"\n"
             + "A keyword baseline guessed: " + baseline.toLine() + "\n"
             + "Reply with EXACTLY ONE LINE and nothing else (no markdown, no code fence, no extra text), in this format:\n"
             + "category|entryType|level|confidence|reason\n"
             + "Rules:\n"
             + "- category is one of: Leadership, Community Service, Academic Excellence, Sports & Recreation, Arts & Culture\n"
             + "- entryType is OFF (official Universiti Malaya event), EXT (external community event) or ACA (academic achievement)\n"
             + "- level is one of: Faculty, University, National, International\n"
             + "- confidence is a number from 0 to 1, for example 0.85\n"
             + "- reason is one short sentence and must not contain the | character\n"
             + "Example: Community Service|EXT|Faculty|0.86|Unpaid volunteering at an external charity drive";
    }

    /**
     * Parses the model's single line "category|entryType|level|confidence|reason".
     * Public so it can be tested with a deliberately malformed reply.
     * Anything unexpected throws AIServiceException (R5).
     */
    public static ClassificationResult parseModelLine(String raw) throws AIServiceException {
        if (raw == null) throw new AIServiceException("AI reply was empty.");

        String line = null;
        String[] lines = raw.split("\n");
        for (int i = 0; i < lines.length; i++) {
            String l = lines[i].replace("`", "").trim();
            if (l.indexOf('|') >= 0) {
                line = l;
                break;
            }
        }
        if (line == null) throw new AIServiceException("AI reply was not in the expected format.");

        String[] p = line.split("\\|", -1);
        if (p.length != 5) throw new AIServiceException("AI reply did not have 5 fields.");

        String category = canonical(p[0], CATEGORIES);
        if (category == null) throw new AIServiceException("AI returned an unknown category.");
        String entryType = canonical(p[1], ENTRY_TYPES);
        if (entryType == null) throw new AIServiceException("AI returned an unknown entry type.");
        String level = canonical(p[2], LEVELS);
        if (level == null) throw new AIServiceException("AI returned an unknown level.");

        double confidence;
        try {
            confidence = Double.parseDouble(p[3].trim());
        } catch (NumberFormatException e) {
            throw new AIServiceException("AI confidence was not a number.");
        }
        if (Double.isNaN(confidence) || confidence < 0 || confidence > 1) {
            throw new AIServiceException("AI confidence was outside 0..1.");
        }

        String reason = p[4].trim();
        if (reason.isEmpty()) throw new AIServiceException("AI gave no reason.");

        if (entryType.equals("OFF") && level.equals("International")) level = "National";

        return new ClassificationResult(category, entryType, level, round2(confidence), reason, "AI", "");
    }

    // =====================================================================
    // 2. MERIT ADVISOR
    // =====================================================================

    public static AdviceResult advise(int[] pointsByCategory) throws AIServiceException {
        int[] pts = safePoints(pointsByCategory);
        String reply = callGemini(buildAdvicePrompt(pts));
        return new AdviceResult(parseAdvice(reply), "AI", "");
    }

    public static AdviceResult adviseWithFallback(int[] pointsByCategory) {
        try {
            return advise(pointsByCategory);
        } catch (AIServiceException e) {
            return new AdviceResult(ruleBasedAdvice(safePoints(pointsByCategory)), "RULES",
                    "AI unavailable (" + e.getMessage() + ") Showing rule-based advice instead.");
        }
    }

    /** Only this summary (never names, ids or entry titles) leaves the machine. */
    public static String buildSummary(int[] pts) {
        int total = pts[MeritService.CAT_OFFICIAL] + pts[MeritService.CAT_EXTERNAL] + pts[MeritService.CAT_ACADEMIC];
        return "Goal: " + MeritService.GOAL_POINTS + " approved merit points. Total so far: " + total + ". "
             + MeritService.CATEGORY_LABELS[MeritService.CAT_OFFICIAL] + ": " + pts[MeritService.CAT_OFFICIAL] + " points. "
             + MeritService.CATEGORY_LABELS[MeritService.CAT_EXTERNAL] + ": " + pts[MeritService.CAT_EXTERNAL] + " points. "
             + MeritService.CATEGORY_LABELS[MeritService.CAT_ACADEMIC] + ": " + pts[MeritService.CAT_ACADEMIC] + " points.";
    }

    private static String buildAdvicePrompt(int[] pts) {
        return "You are a friendly merit advisor for a Universiti Malaya student.\n"
             + "Merit summary: " + buildSummary(pts) + "\n"
             + "Give EXACTLY 3 short, practical suggestions to help the student reach the goal and balance the categories.\n"
             + "Output exactly 3 lines, one suggestion per line, each under 25 words, "
             + "with no numbering, no bullets, no markdown and no introduction.";
    }

    private static String[] parseAdvice(String raw) throws AIServiceException {
        if (raw == null) throw new AIServiceException("AI advice was empty.");
        String[] out = new String[3];
        int n = 0;
        String[] lines = raw.split("\n");
        for (int i = 0; i < lines.length && n < 3; i++) {
            String l = stripBullet(lines[i].replace("`", "").replace("**", "").trim());
            if (l.isEmpty() || l.endsWith(":")) continue;
            out[n++] = l;
        }
        if (n < 3) throw new AIServiceException("AI advice did not contain 3 suggestions.");
        return out;
    }

    private static String stripBullet(String s) {
        int i = 0;
        while (i < s.length() && (s.charAt(i) == '-' || s.charAt(i) == '*'
                || s.charAt(i) == '\u2022' || s.charAt(i) == ' ')) i++;
        int j = i;
        while (j < s.length() && Character.isDigit(s.charAt(j))) j++;
        if (j > i && j < s.length() && (s.charAt(j) == '.' || s.charAt(j) == ')')) i = j + 1;
        return s.substring(i).trim();
    }

    private static String[] ruleBasedAdvice(int[] pts) {
        int total = pts[MeritService.CAT_OFFICIAL] + pts[MeritService.CAT_EXTERNAL] + pts[MeritService.CAT_ACADEMIC];

        int weakest = 0;
        for (int c = 1; c < 3; c++) {
            if (pts[c] < pts[weakest]) weakest = c;
        }
        String[] examples = {
            "serving as AJK at a University-level UM event (8 points)",
            "a 12-hour community volunteering session (6 points)",
            "entering a National-level competition (12 points)"
        };

        String[] out = new String[3];
        if (total >= MeritService.GOAL_POINTS) {
            out[0] = "You have reached the " + MeritService.GOAL_POINTS
                   + "-point goal with " + total + " approved points. Keep logging new activities to stay ahead.";
        } else {
            out[0] = "You have " + total + " approved points and need " + (MeritService.GOAL_POINTS - total)
                   + " more to reach the " + MeritService.GOAL_POINTS + "-point goal.";
        }
        out[1] = "Your weakest area is " + MeritService.CATEGORY_LABELS[weakest] + " (" + pts[weakest]
               + " points). A quick win: " + examples[weakest] + ".";
        out[2] = "Log every activity, including external ones STARecs may miss; entries only count once an Admin approves them.";
        return out;
    }

    private static int[] safePoints(int[] in) {
        int[] out = new int[3];
        if (in != null) {
            for (int i = 0; i < 3 && i < in.length; i++) out[i] = in[i];
        }
        return out;
    }

    // =====================================================================
    // GEMINI TRANSPORT (HttpURLConnection, key from environment)
    // =====================================================================

    private static String modelName() {
        String m = System.getenv("GEMINI_MODEL");
        return (m == null || m.trim().isEmpty()) ? MODEL : m.trim();
    }

    /** Sends one prompt, returns the model's text. Every failure becomes an AIServiceException. */
    private static String callGemini(String prompt) throws AIServiceException {
        String key = System.getenv("GEMINI_API_KEY");
        if (key == null || key.trim().isEmpty()) {
            throw new AIServiceException("GEMINI_API_KEY is not set.");
        }

        String body = "{\"contents\":[{\"parts\":[{\"text\":\"" + jsonEscape(prompt) + "\"}]}],"
                    + "\"generationConfig\":{\"temperature\":0.2,\"thinkingConfig\":{\"thinkingBudget\":0}}}";
        byte[] outBytes = body.getBytes(StandardCharsets.UTF_8);

        IOException lastIoEx = null;
        for (int attempt = 1; attempt <= 2; attempt++) {
            HttpURLConnection conn = null;
            try {
                URL url = URI.create(ENDPOINT_BASE + modelName() + ":generateContent?key=" + key.trim()).toURL();
                conn = (HttpURLConnection) url.openConnection();
                conn.setRequestMethod("POST");
                conn.setConnectTimeout(TIMEOUT_SECONDS * 1000);
                conn.setReadTimeout(TIMEOUT_SECONDS * 1000);
                conn.setDoOutput(true);
                conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
                conn.setRequestProperty("Connection", "close");

                conn.setFixedLengthStreamingMode(outBytes.length);
                try (OutputStream os = conn.getOutputStream()) {
                    os.write(outBytes);
                }

                int status = conn.getResponseCode();
                InputStream is = (status == 200) ? conn.getInputStream() : conn.getErrorStream();
                String respBody = (is == null) ? "" : new String(is.readAllBytes(), StandardCharsets.UTF_8);

                if (status != 200) {
                    if (status == 503 && attempt == 1) {
                        try { Thread.sleep(400); } catch (InterruptedException ie) { Thread.currentThread().interrupt(); }
                        continue;
                    }
                    String hint = "";
                    if (status == 400 || status == 401 || status == 403) hint = " Check GEMINI_API_KEY.";
                    if (status == 404) hint = " Check the model name.";
                    if (status == 429) hint = " Rate limit reached.";
                    if (status == 503) hint = " Gemini is temporarily overloaded.";
                    throw new AIServiceException("Gemini returned HTTP " + status + "." + hint);
                }
                return extractText(respBody);
            } catch (AIServiceException e) {
                throw e;
            } catch (IllegalArgumentException e) {
                throw new AIServiceException("The AI request could not be built.");
            } catch (IOException e) {
                lastIoEx = e;
                if (attempt == 1) {
                    try { Thread.sleep(300); } catch (InterruptedException ie) { Thread.currentThread().interrupt(); }
                }
            } finally {
                if (conn != null) conn.disconnect();
            }
        }
        throw new AIServiceException("The AI request failed: " + lastIoEx.getClass().getSimpleName() + " - " + lastIoEx.getMessage());
    }

    private static String jsonEscape(String s) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '"') b.append("\\\"");
            else if (c == '\\') b.append("\\\\");
            else if (c == '\n') b.append("\\n");
            else if (c == '\r') b.append("\\r");
            else if (c == '\t') b.append("\\t");
            else if (c < 0x20) {
                String h = Integer.toHexString(c);
                while (h.length() < 4) h = "0" + h;
                b.append("\\u").append(h);
            } else b.append(c);
        }
        return b.toString();
    }

    private static String extractText(String json) throws AIServiceException {
        if (json == null) throw new AIServiceException("Gemini returned an empty reply.");
        StringBuilder out = new StringBuilder();
        int from = 0;
        while (true) {
            int k = json.indexOf("\"text\"", from);
            if (k < 0) break;
            int i = skipSpaces(json, k + 6);
            if (i >= json.length() || json.charAt(i) != ':') { from = k + 6; continue; }
            i = skipSpaces(json, i + 1);
            if (i >= json.length() || json.charAt(i) != '"') { from = k + 6; continue; }
            i++;
            while (i < json.length()) {
                char c = json.charAt(i);
                if (c == '"') break;
                if (c == '\\' && i + 1 < json.length()) {
                    char n = json.charAt(i + 1);
                    i += 2;
                    if (n == 'n') out.append('\n');
                    else if (n == 't') out.append('\t');
                    else if (n == 'r') out.append('\r');
                    else if (n == 'b') out.append('\b');
                    else if (n == 'f') out.append('\f');
                    else if (n == 'u') {
                        if (i + 4 > json.length()) throw new AIServiceException("Gemini reply was cut off.");
                        try {
                            out.append((char) Integer.parseInt(json.substring(i, i + 4), 16));
                        } catch (NumberFormatException e) {
                            throw new AIServiceException("Gemini reply had a bad character code.");
                        }
                        i += 4;
                    } else out.append(n);
                } else {
                    out.append(c);
                    i++;
                }
            }
            from = i + 1;
        }
        String text = out.toString().trim();
        if (text.isEmpty()) throw new AIServiceException("Gemini returned no text.");
        return text;
    }

    private static int skipSpaces(String s, int i) {
        while (i < s.length() && (s.charAt(i) == ' ' || s.charAt(i) == '\n'
                || s.charAt(i) == '\r' || s.charAt(i) == '\t')) i++;
        return i;
    }

    // ---------- small helpers ----------

    private static String canonical(String value, String[] options) {
        if (value == null) return null;
        String v = value.trim();
        for (int i = 0; i < options.length; i++) {
            if (options[i].equalsIgnoreCase(v)) return options[i];
        }
        return null;
    }

    private static double round2(double v) {
        return Math.round(v * 100.0) / 100.0;
    }

    // =====================================================================
    // SELF-TEST ENTRY POINT (T04 verification only; the real app uses HttpApiServer)
    // =====================================================================
    public static void main(String[] args) {
        if (args.length < 2) {
            System.out.println("Usage: classify \"<text>\" | parse \"<model reply>\" [\"<text>\"] | advise <studentId>");
            return;
        }
        String mode = args[0];

        if (mode.equals("classify")) {
            printClassification(classifyWithFallback(args[1]));

        } else if (mode.equals("parse")) {
            String text = (args.length > 2) ? args[2]
                    : "Volunteered at a food bank run by Rotaract Club, 6 hours on Saturday";
            try {
                printClassification(parseModelLine(args[1]));
            } catch (AIServiceException e) {
                System.out.println("[caught AIServiceException] " + e.getMessage());
                printClassification(keywordFallback(text, e));
            }

        } else if (mode.equals("advise")) {
            MeritService ms = new MeritService(new UserManager(), new MeritManager());
            int[] pts = ms.getPointsByCategory(args[1]);
            System.out.println("Summary sent to AI: " + buildSummary(safePoints(pts)));
            AdviceResult a = adviseWithFallback(pts);
            System.out.println("Source: " + a.source);
            if (!a.notice.isEmpty()) System.out.println("Notice: " + a.notice);
            for (int i = 0; i < a.suggestions.length; i++) {
                System.out.println((i + 1) + ". " + a.suggestions[i]);
            }

        } else {
            System.out.println("Unknown mode: " + mode);
        }
    }

    private static void printClassification(ClassificationResult r) {
        System.out.println(r.toLine());
        System.out.println("Source: " + r.source);
        if (!r.notice.isEmpty()) System.out.println("Notice: " + r.notice);
    }
}