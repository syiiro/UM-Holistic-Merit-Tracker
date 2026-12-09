package model;

/**
 * Hardcoded UM grade table (SPEC section 4). Not a data structure we grow, just three
 * parallel constant arrays read top-down: the first row whose minimum mark is <= the
 * student's mark is the grade. Please re-verify the table against the UM Handbook.
 */
public class GradeScale {
    // Row i: marks >= MIN_MARK[i] earn GRADE[i] / POINTS[i] / INTERPRETATION[i].
    private static final double[] MIN_MARK = {90, 80, 75, 70, 65, 60, 55, 50, 45, 40, 35, 0};
    private static final String[] GRADE =
            {"A+", "A", "A-", "B+", "B", "B-", "C+", "C", "C-", "D+", "D", "F"};
    private static final double[] POINTS =
            {4.00, 4.00, 3.70, 3.30, 3.00, 2.70, 2.30, 2.00, 1.70, 1.30, 1.00, 0.00};
    private static final String[] INTERPRETATION = {
            "Distinction", "Distinction", "Distinction",
            "Good", "Good", "Good",
            "Pass", "Pass",
            "Fail", "Fail", "Fail", "Fail"};

    private GradeScale() { } // utility class: static methods only

    /** Row index for a mark. Marks below 0 fall through to the last row (F). */
    private static int rowFor(double mark) {
        for (int i = 0; i < MIN_MARK.length; i++) {
            if (mark >= MIN_MARK[i]) return i;
        }
        return MIN_MARK.length - 1;
    }

    public static String getGrade(double mark) { return GRADE[rowFor(mark)]; }

    public static double getPoints(double mark) { return POINTS[rowFor(mark)]; }

    public static String getInterpretation(double mark) { return INTERPRETATION[rowFor(mark)]; }
}
