package service;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;

import exception.DuplicateEntryException;
import exception.InvalidEntryException;
import exception.UnauthorizedActionException;
import model.AcademicAchievement;
import model.ExternalCommunityEvent;
import model.MeritEntry;
import model.OfficialUMEvent;
import model.User;

/**
 * Business rules for merit entries (SPEC section 2: R1, R2, R4, R7, R8).
 * Every rule that fails THROWS its custom exception; HttpApiServer (T-later) catches
 * them and turns the message into {"ok":false,"error":"..."}.
 * Storage stays in the plain arrays owned by MeritManager / UserManager.
 */
public class MeritService {
    // ---------- constants ----------
    public static final String PENDING = "PENDING";
    public static final String APPROVED = "APPROVED";
    public static final String REJECTED = "REJECTED";

    /** Dashboard progress-bar goal (SPEC section 8, decision 3). */
    public static final int GOAL_POINTS = 50;

    /** Indexes into the array returned by getPointsByCategory(). */
    public static final int CAT_OFFICIAL = 0;
    public static final int CAT_EXTERNAL = 1;
    public static final int CAT_ACADEMIC = 2;
    public static final String[] CATEGORY_LABELS = {
        "Official UM Event", "External Community Event", "Academic Achievement"
    };

    // Allowed values for the "extra" fields (canonical spelling is what gets stored).
    private static final String[] UM_ROLES = { "Participant", "AJK" };
    private static final String[] UM_LEVELS = { "Faculty", "University", "National" };
    private static final String[] ACA_TYPES = { "DeansList", "Competition" };
    private static final String[] ACA_LEVELS = { "Faculty", "University", "National", "International" };

    private final UserManager userManager;
    private final MeritManager meritManager;

    public MeritService(UserManager userManager, MeritManager meritManager) {
        this.userManager = userManager;
        this.meritManager = meritManager;
    }

    // =====================================================================
    // ADD  (R1 validation + R2 duplicate check). New entries are always PENDING.
    // =====================================================================

    public MeritEntry addOfficialEvent(String studentId, String title, String date,
                                       String role, String level)
            throws InvalidEntryException, DuplicateEntryException {
        String cleanTitle = validateBasics(studentId, title, date);
        String canonRole = canonical(role, UM_ROLES);
        if (canonRole == null) throw new InvalidEntryException("Role must be Participant or AJK.");
        String canonLevel = canonical(level, UM_LEVELS);
        if (canonLevel == null) throw new InvalidEntryException("Level must be Faculty, University or National.");
        checkDuplicate(studentId, cleanTitle, date);

        MeritEntry m = new OfficialUMEvent(meritManager.nextId(), studentId.trim(), cleanTitle,
                date.trim(), PENDING, canonRole, canonLevel);
        return store(m);
    }

    public MeritEntry addExternalEvent(String studentId, String title, String date,
                                       double hours, String organisation)
            throws InvalidEntryException, DuplicateEntryException {
        String cleanTitle = validateBasics(studentId, title, date);
        // R1: hours must be > 0 (the NaN test also rejects non-numbers)
        if (Double.isNaN(hours) || hours <= 0) {
            throw new InvalidEntryException("Hours must be greater than 0.");
        }
        checkDuplicate(studentId, cleanTitle, date);

        String org = (organisation == null || organisation.trim().isEmpty())
                ? "Unspecified" : organisation.trim();
        MeritEntry m = new ExternalCommunityEvent(meritManager.nextId(), studentId.trim(), cleanTitle,
                date.trim(), PENDING, hours, org);
        return store(m);
    }

    public MeritEntry addAcademicAchievement(String studentId, String title, String date,
                                             String type, String level)
            throws InvalidEntryException, DuplicateEntryException {
        String cleanTitle = validateBasics(studentId, title, date);
        String canonType = canonical(type, ACA_TYPES);
        if (canonType == null) throw new InvalidEntryException("Type must be DeansList or Competition.");
        String canonLevel = canonical(level, ACA_LEVELS);
        if (canonLevel == null) {
            throw new InvalidEntryException("Level must be Faculty, University, National or International.");
        }
        checkDuplicate(studentId, cleanTitle, date);

        MeritEntry m = new AcademicAchievement(meritManager.nextId(), studentId.trim(), cleanTitle,
                date.trim(), PENDING, canonType, canonLevel);
        return store(m);
    }

    /** R1 shared checks: known student, non-blank title, valid and non-future date. Returns the trimmed title. */
    private String validateBasics(String studentId, String title, String date)
            throws InvalidEntryException {
        if (studentId == null || userManager.findById(studentId.trim()) == null) {
            throw new InvalidEntryException("Unknown student ID.");
        }
        if (title == null || title.trim().isEmpty()) {
            throw new InvalidEntryException("Title must not be blank.");
        }
        if (date == null || date.trim().length() != 10) {
            throw new InvalidEntryException("Date must be a valid date in YYYY-MM-DD format.");
        }
        LocalDate parsed;
        try {
            parsed = LocalDate.parse(date.trim());   // strict ISO yyyy-MM-dd; rejects 2026-02-30
        } catch (DateTimeParseException e) {
            throw new InvalidEntryException("Date must be a valid date in YYYY-MM-DD format.");
        }
        if (parsed.isAfter(LocalDate.now())) {
            throw new InvalidEntryException("Date must not be in the future.");
        }
        return title.trim();
    }

    /** R2: same student + same title + same date cannot be submitted twice (any status). */
    private void checkDuplicate(String studentId, String cleanTitle, String date)
            throws DuplicateEntryException {
        String sid = studentId.trim();
        String d = date.trim();
        for (int i = 0; i < meritManager.getCount(); i++) {
            MeritEntry m = meritManager.getAt(i);
            if (m.getStudentId().equals(sid)
                    && m.getTitle().equalsIgnoreCase(cleanTitle)
                    && m.getDate().equals(d)) {
                throw new DuplicateEntryException(
                        "You already submitted \"" + cleanTitle + "\" on " + d + ".");
            }
        }
    }

    private MeritEntry store(MeritEntry m) throws InvalidEntryException {
        if (!meritManager.add(m)) {   // add() also saves merit.txt
            throw new InvalidEntryException("Merit storage is full (" + MeritManager.CAPACITY + " entries).");
        }
        return m;
    }

    /** Returns the matching option in its canonical spelling, or null if not allowed. */
    private static String canonical(String value, String[] options) {
        if (value == null) return null;
        String v = value.trim();
        for (int i = 0; i < options.length; i++) {
            if (options[i].equalsIgnoreCase(v)) return options[i];
        }
        return null;
    }

    // =====================================================================
    // REVIEW  (R4 role check, R7 only PENDING can be reviewed)
    // =====================================================================

    /**
     * Admin approves or rejects a PENDING entry. decision = APPROVED/APPROVE or REJECTED/REJECT.
     * The note is accepted for the API but NOT stored: merit.txt has no column for it (SPEC section 4).
     */
    public MeritEntry review(String adminId, String entryId, String decision, String note)
            throws UnauthorizedActionException, InvalidEntryException {
        // R4: the role is re-checked from the user array on every call
        User caller = (adminId == null) ? null : userManager.findById(adminId.trim());
        if (caller == null || !caller.getRole().equals("ADMIN")) {
            throw new UnauthorizedActionException("Only an Admin can approve or reject entries.");
        }

        MeritEntry m = (entryId == null) ? null : meritManager.findById(entryId.trim());
        if (m == null) throw new InvalidEntryException("Merit entry not found: " + entryId);

        // R7
        if (!m.getStatus().equals(PENDING)) {
            throw new InvalidEntryException("Only PENDING entries can be reviewed; "
                    + m.getId() + " is already " + m.getStatus() + ".");
        }

        String d = (decision == null) ? "" : decision.trim().toUpperCase();
        if (d.equals("APPROVED") || d.equals("APPROVE")) {
            m.setStatus(APPROVED);
        } else if (d.equals("REJECTED") || d.equals("REJECT")) {
            m.setStatus(REJECTED);
        } else {
            throw new InvalidEntryException("Decision must be APPROVED or REJECTED.");
        }
        meritManager.save();   // status changed in place, so rewrite merit.txt
        return m;
    }

    // =====================================================================
    // DELETE  (R8). Uses MeritManager.delete(), the array left-shift delete.
    // =====================================================================

    public void delete(String userId, String entryId)
            throws UnauthorizedActionException, InvalidEntryException {
        User caller = (userId == null) ? null : userManager.findById(userId.trim());
        if (caller == null) throw new UnauthorizedActionException("Unknown user.");

        MeritEntry m = (entryId == null) ? null : meritManager.findById(entryId.trim());
        if (m == null) throw new InvalidEntryException("Merit entry not found: " + entryId);

        if (caller.getRole().equals("ADMIN")) {
            // Admin may delete any entry
        } else {
            // Student: only their own PENDING entries
            if (!m.getStudentId().equals(caller.getId()) || !m.getStatus().equals(PENDING)) {
                throw new UnauthorizedActionException(
                        "Students can only delete their own PENDING entries.");
            }
        }
        meritManager.delete(m.getId());
    }

    // =====================================================================
    // POINTS (approved only) and goal progress
    // =====================================================================

    /** Approved points per category, indexed by CAT_OFFICIAL / CAT_EXTERNAL / CAT_ACADEMIC. */
    public int[] getPointsByCategory(String studentId) {
        int[] totals = new int[3];
        for (int i = 0; i < meritManager.getCount(); i++) {
            MeritEntry m = meritManager.getAt(i);
            if (m.getStudentId().equals(studentId) && m.getStatus().equals(APPROVED)) {
                // polymorphic call: each subclass computes its own points
                totals[categoryOf(m)] += m.calculateMeritPoints();
            }
        }
        return totals;
    }

    public int getTotalPoints(String studentId) {
        int[] byCat = getPointsByCategory(studentId);
        return byCat[CAT_OFFICIAL] + byCat[CAT_EXTERNAL] + byCat[CAT_ACADEMIC];
    }

    /** Progress toward GOAL_POINTS as 0..100 (capped for the progress bar). */
    public int getProgressPercent(String studentId) {
        int pct = getTotalPoints(studentId) * 100 / GOAL_POINTS;
        return pct > 100 ? 100 : pct;
    }

    /** Points still needed to reach the goal (0 once reached). */
    public int getPointsToGoal(String studentId) {
        int left = GOAL_POINTS - getTotalPoints(studentId);
        return left < 0 ? 0 : left;
    }

    private static int categoryOf(MeritEntry m) {
        if (m instanceof OfficialUMEvent) return CAT_OFFICIAL;
        if (m instanceof ExternalCommunityEvent) return CAT_EXTERNAL;
        return CAT_ACADEMIC;
    }
}
