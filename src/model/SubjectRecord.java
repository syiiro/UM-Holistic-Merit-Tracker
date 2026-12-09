package model;

/**
 * One subject a student takes in a semester, with up to 8 carry-mark components
 * stored in a plain AssessmentComponent[8] plus an explicit counter (no collections).
 * This class only holds data and does arithmetic; the R6 rules are enforced by
 * SubjectManager, which throws InvalidWeightageException.
 */
public class SubjectRecord {
    public static final int MAX_COMPONENTS = 8;

    private String id;
    private String studentId;
    private int semester;
    private String code;
    private String name;
    private int credits;

    private AssessmentComponent[] components = new AssessmentComponent[MAX_COMPONENTS];
    private int componentCount = 0;

    public SubjectRecord(String id, String studentId, int semester,
                         String code, String name, int credits) {
        this.id = id;
        this.studentId = studentId;
        this.semester = semester;
        this.code = code;
        this.name = name;
        this.credits = credits;
    }

    // ---------- components (plain array + counter) ----------

    /** Appends a component. Returns false if all 8 slots are used. */
    public boolean addComponent(AssessmentComponent c) {
        if (componentCount >= MAX_COMPONENTS) return false;
        components[componentCount] = c;
        componentCount++;
        return true;
    }

    public int getComponentCount() { return componentCount; }

    public AssessmentComponent getComponentAt(int index) {
        if (index < 0 || index >= componentCount) return null;
        return components[index];
    }

    /** Case-insensitive name lookup; -1 if there is no such component. */
    public int indexOfComponent(String componentName) {
        if (componentName == null) return -1;
        for (int i = 0; i < componentCount; i++) {
            if (components[i].getName().equalsIgnoreCase(componentName.trim())) return i;
        }
        return -1;
    }

    // ---------- calculations ----------

    /** Sum of all component weights (must be exactly 100, rule R6). */
    public int getWeightSum() {
        int sum = 0;
        for (int i = 0; i < componentCount; i++) sum += components[i].getWeight();
        return sum;
    }

    /** Total mark = sum of SCORED component scores; unscored (-1) ones are skipped. */
    public double getTotalMark() {
        double total = 0;
        for (int i = 0; i < componentCount; i++) {
            if (components[i].isScored()) total += components[i].getScore();
        }
        return total;
    }

    /** True when there is at least one component and every component has a score. */
    public boolean isFullyScored() {
        if (componentCount == 0) return false;
        for (int i = 0; i < componentCount; i++) {
            if (!components[i].isScored()) return false;
        }
        return true;
    }

    /** Number of components that already have a score (for "3 of 5 scored" labels). */
    public int getScoredCount() {
        int n = 0;
        for (int i = 0; i < componentCount; i++) {
            if (components[i].isScored()) n++;
        }
        return n;
    }

    public String getGrade() { return GradeScale.getGrade(getTotalMark()); }
    public double getGradePoints() { return GradeScale.getPoints(getTotalMark()); }
    public String getInterpretation() { return GradeScale.getInterpretation(getTotalMark()); }

    // ---------- getters ----------
    public String getId() { return id; }
    public String getStudentId() { return studentId; }
    public int getSemester() { return semester; }
    public String getCode() { return code; }
    public String getName() { return name; }
    public int getCredits() { return credits; }
}
