package service;

import exception.InvalidEntryException;
import exception.InvalidWeightageException;
import model.AssessmentComponent;
import model.SubjectRecord;

/**
 * Plain-array store for subjects (SubjectRecord[300] + counter), plus the R6 validation
 * and the GPA / CGPA arithmetic (SPEC sections 2 and 4).
 * Rules throw custom exceptions; HttpApiServer (T08) catches them.
 */
public class SubjectManager {
    public static final int CAPACITY = 300;

    private SubjectRecord[] subjects = new SubjectRecord[CAPACITY];
    private int subjectCount = 0;

    /** Loads subjects.txt on construction (reload on startup). */
    public SubjectManager() {
        subjectCount = FileManager.loadSubjects(subjects);
    }

    // ---------- array access ----------

    public int getCount() { return subjectCount; }

    public SubjectRecord getAt(int index) {
        if (index < 0 || index >= subjectCount) return null;
        return subjects[index];
    }

    /** Returns null if the id is unknown. */
    public SubjectRecord findById(String id) {
        int i = indexOf(id);
        return i < 0 ? null : subjects[i];
    }

    private int indexOf(String id) {
        for (int i = 0; i < subjectCount; i++) {
            if (subjects[i].getId().equals(id)) return i;
        }
        return -1;
    }

    /**
     * Validates (R6) then appends and saves. Returns false only if the array is full.
     * @throws InvalidWeightageException weights do not sum to 100 / a score is out of range
     * @throws InvalidEntryException     blank code or name, credits or semester below 1
     */
    public boolean add(SubjectRecord s) throws InvalidWeightageException, InvalidEntryException {
        validate(s);
        if (subjectCount >= CAPACITY) return false;
        subjects[subjectCount] = s;
        subjectCount++;
        save();
        return true;
    }

    /** Left-shift delete: arr[i] = arr[i+1], then count--. Returns false if id not found. */
    public boolean delete(String id) {
        int idx = indexOf(id);
        if (idx < 0) return false;
        for (int i = idx; i < subjectCount - 1; i++) {
            subjects[i] = subjects[i + 1];
        }
        subjectCount--;
        subjects[subjectCount] = null; // clear the leftover duplicate slot
        save();
        return true;
    }

    /** Next free id: highest numeric part of existing "SUBxx" ids + 1, e.g. "SUB03". */
    public String nextId() {
        int max = 0;
        for (int i = 0; i < subjectCount; i++) {
            String id = subjects[i].getId();
            if (id.length() > 3 && id.startsWith("SUB")) {
                try {
                    int n = Integer.parseInt(id.substring(3));
                    if (n > max) max = n;
                } catch (NumberFormatException e) {
                    // ignore ids that are not SUB + digits
                }
            }
        }
        String digits = String.valueOf(max + 1);
        while (digits.length() < 2) digits = "0" + digits;
        return "SUB" + digits;
    }

    public void save() {
        FileManager.saveSubjects(subjects, subjectCount);
    }

    // ---------- R6 validation ----------

    /** Rule R6 for a whole subject. Public so the HTTP layer can pre-check if it wants. */
    public static void validate(SubjectRecord s) throws InvalidWeightageException, InvalidEntryException {
        if (s.getCode() == null || s.getCode().trim().isEmpty()
                || s.getName() == null || s.getName().trim().isEmpty()) {
            throw new InvalidEntryException("Subject code and name must not be blank.");
        }
        if (s.getCredits() < 1) {
            throw new InvalidEntryException("Credits must be at least 1.");
        }
        if (s.getSemester() < 1) {
            throw new InvalidEntryException("Semester must be at least 1.");
        }
        if (s.getComponentCount() == 0) {
            throw new InvalidWeightageException("A subject needs at least one assessment component.");
        }
        for (int i = 0; i < s.getComponentCount(); i++) {
            AssessmentComponent c = s.getComponentAt(i);
            if (c.getName() == null || c.getName().trim().isEmpty()) {
                throw new InvalidWeightageException("Every component needs a name.");
            }
            if (c.getWeight() <= 0) {
                throw new InvalidWeightageException(
                        "Component '" + c.getName() + "' must have a weight above 0.");
            }
        }
        int sum = s.getWeightSum();
        if (sum != 100) {
            throw new InvalidWeightageException(
                    "Component weights must add up to 100, but they add up to " + sum + ".");
        }
        for (int i = 0; i < s.getComponentCount(); i++) {
            AssessmentComponent c = s.getComponentAt(i);
            if (c.isScored()) checkScore(c, c.getScore());
        }
    }

    /** A score must be between 0 and the component's weight (R6). */
    private static void checkScore(AssessmentComponent c, double score) throws InvalidWeightageException {
        if (score < 0 || score > c.getWeight()) {
            throw new InvalidWeightageException("Score for '" + c.getName() + "' must be between 0 and "
                    + c.getWeight() + " (you entered " + score + ").");
        }
    }

    // ---------- score entry ----------

    /**
     * Enters or updates one component score, then saves.
     * Ownership (does this subject belong to the logged-in student?) is NOT checked here;
     * the HTTP layer in T08 should compare getStudentId() with userId.
     * @throws InvalidEntryException     unknown subject id or component name
     * @throws InvalidWeightageException score outside 0..weight
     */
    public void setScore(String subjectId, String componentName, double score)
            throws InvalidEntryException, InvalidWeightageException {
        SubjectRecord s = findById(subjectId);
        if (s == null) throw new InvalidEntryException("Unknown subject id: " + subjectId);
        int idx = s.indexOfComponent(componentName);
        if (idx < 0) throw new InvalidEntryException("Unknown component: " + componentName);
        AssessmentComponent c = s.getComponentAt(idx);
        checkScore(c, score);
        c.setScore(score);
        save();
    }

    // ---------- GPA / CGPA ----------

    /** Semester GPA = sum(points x credits) / sum(credits), fully scored subjects only. -1 if none. */
    public double getSemesterGpa(String studentId, int semester) {
        return computeGpa(studentId, semester);
    }

    /** CGPA = the same formula over every semester. -1 if no fully scored subject yet. */
    public double getCgpa(String studentId) {
        return computeGpa(studentId, 0);
    }

    /** semester <= 0 means "all semesters". */
    private double computeGpa(String studentId, int semester) {
        double weightedPoints = 0;
        int creditSum = 0;
        for (int i = 0; i < subjectCount; i++) {
            SubjectRecord s = subjects[i];
            if (!s.getStudentId().equals(studentId)) continue;
            if (semester > 0 && s.getSemester() != semester) continue;
            if (!s.isFullyScored()) continue;
            weightedPoints += s.getGradePoints() * s.getCredits();
            creditSum += s.getCredits();
        }
        if (creditSum == 0) return -1;
        return weightedPoints / creditSum;
    }

    /** Total credits that count toward the student's CGPA (fully scored subjects only). */
    public int getCountedCredits(String studentId) {
        int sum = 0;
        for (int i = 0; i < subjectCount; i++) {
            SubjectRecord s = subjects[i];
            if (s.getStudentId().equals(studentId) && s.isFullyScored()) sum += s.getCredits();
        }
        return sum;
    }

    /**
     * The distinct semester numbers this student has subjects in, ascending.
     * Returns an exact-size int[] (length 0 for a fresher), ready for the T08 semester cards.
     */
    public int[] getSemestersOf(String studentId) {
        int[] found = new int[subjectCount];
        int n = 0;
        for (int i = 0; i < subjectCount; i++) {
            if (!subjects[i].getStudentId().equals(studentId)) continue;
            int sem = subjects[i].getSemester();
            boolean seen = false;
            for (int j = 0; j < n; j++) {
                if (found[j] == sem) { seen = true; break; }
            }
            if (!seen) found[n++] = sem;
        }
        // tiny insertion sort so semesters come out 1, 2, 3...
        for (int i = 1; i < n; i++) {
            int key = found[i];
            int j = i - 1;
            while (j >= 0 && found[j] > key) { found[j + 1] = found[j]; j--; }
            found[j + 1] = key;
        }
        int[] result = new int[n];
        for (int i = 0; i < n; i++) result[i] = found[i];
        return result;
    }

    /** Rounds to 2 decimals for display (3.4286 -> 3.43). */
    public static double round2(double v) {
        return Math.round(v * 100.0) / 100.0;
    }
}
