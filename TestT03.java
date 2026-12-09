import java.io.BufferedReader;
import java.io.FileReader;
import java.io.IOException;

import model.MeritEntry;
import service.MeritManager;
import service.MeritService;
import service.UserManager;

/**
 * T03 verification: triggers each business rule on purpose and prints the caught message.
 * Run from the project root (it reads data/users.txt and data/merit.txt).
 * Needs seed data: S001 with at least one APPROVED entry and one PENDING entry, plus admin A001.
 */
public class TestT03 {
    static int passed = 0;
    static int failed = 0;

    /** Compares the exception we caught against the one we expected and prints the result. */
    static void expect(String label, Exception caught, String expectedName) {
        if (caught == null) {
            System.out.println("FAIL  " + label + "  -> no exception thrown (expected " + expectedName + ")");
            failed++;
        } else if (caught.getClass().getSimpleName().equals(expectedName)) {
            System.out.println("PASS  " + label + "  -> " + expectedName + ": " + caught.getMessage());
            passed++;
        } else {
            System.out.println("FAIL  " + label + "  -> got " + caught.getClass().getSimpleName()
                    + ": " + caught.getMessage() + " (expected " + expectedName + ")");
            failed++;
        }
    }

    /** Prints the merit.txt line for one entry id (proves the file was rewritten). */
    static String fileLineFor(String id) {
        try (BufferedReader br = new BufferedReader(new FileReader("data/merit.txt"))) {
            String line;
            while ((line = br.readLine()) != null) {
                String[] p = line.split("\\|", -1);
                if (p.length > 1 && p[1].equals(id)) return line;
            }
        } catch (IOException e) {
            return "(cannot read merit.txt: " + e.getMessage() + ")";
        }
        return "(not found in merit.txt)";
    }

    public static void main(String[] args) throws Exception {
        UserManager users = new UserManager();
        MeritManager merits = new MeritManager();
        MeritService svc = new MeritService(users, merits);

        // find a sample APPROVED and a sample PENDING entry belonging to S001
        MeritEntry approved = null;
        MeritEntry pending = null;
        MeritEntry anyS001 = null;
        for (int i = 0; i < merits.getCount(); i++) {
            MeritEntry m = merits.getAt(i);
            if (!m.getStudentId().equals("S001")) continue;
            if (anyS001 == null) anyS001 = m;
            if (approved == null && m.getStatus().equals("APPROVED")) approved = m;
            if (pending == null && m.getStatus().equals("PENDING")) pending = m;
        }
        if (approved == null || pending == null) {
            System.out.println("Need S001 seed data with one APPROVED and one PENDING entry. "
                    + "Restore data/merit.txt and re-run.");
            return;
        }

        System.out.println("=== T03: rules triggered on purpose ===");
        Exception e;

        // R1: blank title
        e = null;
        try { svc.addExternalEvent("S001", "   ", "2026-01-01", 4, "Club"); } catch (Exception ex) { e = ex; }
        expect("blank title", e, "InvalidEntryException");

        // R1: future date
        e = null;
        try { svc.addExternalEvent("S001", "Future event", "2999-01-01", 4, "Club"); } catch (Exception ex) { e = ex; }
        expect("future date", e, "InvalidEntryException");

        // R1: hours = 0
        e = null;
        try { svc.addExternalEvent("S001", "Zero hours", "2026-01-01", 0, "Club"); } catch (Exception ex) { e = ex; }
        expect("hours = 0", e, "InvalidEntryException");

        // R2: same entry twice (re-submit an entry S001 already has: same title + same date)
        e = null;
        try { svc.addExternalEvent("S001", anyS001.getTitle(), anyS001.getDate(), 2, "Club"); } catch (Exception ex) { e = ex; }
        expect("same entry twice", e, "DuplicateEntryException");

        // R4: student calls review
        e = null;
        try { svc.review("S001", pending.getId(), "APPROVED", "sneaky"); } catch (Exception ex) { e = ex; }
        expect("S001 calls review", e, "UnauthorizedActionException");

        // R7: admin reviews an already APPROVED entry
        e = null;
        try { svc.review("A001", approved.getId(), "APPROVED", "again"); } catch (Exception ex) { e = ex; }
        expect("A001 reviews an APPROVED entry", e, "InvalidEntryException");

        // R8: student deletes an APPROVED entry
        e = null;
        try { svc.delete("S001", approved.getId()); } catch (Exception ex) { e = ex; }
        expect("S001 deletes an APPROVED entry", e, "UnauthorizedActionException");

        // R8: unknown id on delete
        e = null;
        try { svc.delete("A001", "M999"); } catch (Exception ex) { e = ex; }
        expect("unknown id on delete", e, "InvalidEntryException");

        // ---- happy path: approve a PENDING entry, total must rise, merit.txt must change ----
        System.out.println();
        System.out.println("=== Approve " + pending.getId() + " (" + pending.getTitle() + ") as A001 ===");
        int before = svc.getTotalPoints("S001");
        int worth = pending.calculateMeritPoints();
        System.out.println("merit.txt before : " + fileLineFor(pending.getId()));
        svc.review("A001", pending.getId(), "APPROVED", "Verified with organiser");
        int after = svc.getTotalPoints("S001");
        System.out.println("merit.txt after  : " + fileLineFor(pending.getId()));
        System.out.println("Total points     : " + before + " -> " + after + "  (expected +" + worth + ")");
        if (after - before == worth && fileLineFor(pending.getId()).contains("|APPROVED|")) {
            System.out.println("PASS  approval raised the total by " + worth + " and merit.txt updated");
            passed++;
        } else {
            System.out.println("FAIL  approval did not behave as expected");
            failed++;
        }

        int[] cat = svc.getPointsByCategory("S001");
        System.out.println("By category      : " + MeritService.CATEGORY_LABELS[0] + "=" + cat[0] + ", "
                + MeritService.CATEGORY_LABELS[1] + "=" + cat[1] + ", "
                + MeritService.CATEGORY_LABELS[2] + "=" + cat[2]);
        System.out.println("Goal progress    : " + svc.getProgressPercent("S001") + "% of "
                + MeritService.GOAL_POINTS + " (" + svc.getPointsToGoal("S001") + " to go)");

        System.out.println();
        System.out.println("RESULT: " + passed + " passed, " + failed + " failed");
    }
}
