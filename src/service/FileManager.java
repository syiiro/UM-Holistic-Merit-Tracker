package service;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;

import model.AcademicAchievement;
import model.Admin;
import model.ExternalCommunityEvent;
import model.MeritEntry;
import model.OfficialUMEvent;
import model.Student;
import model.User;

/**
 * All .txt file I/O (SPEC section 4). Pipe-delimited, one record per line.
 * Works directly on the plain arrays owned by the managers: load fills the array
 * and returns the new count; save writes the first `count` slots.
 * Paths are relative, so run the program from the project root.
 */
public class FileManager {
    public static final String USERS_FILE = "data/users.txt";
    public static final String MERIT_FILE = "data/merit.txt";

    // ---------- helpers ----------

    /** A missing file (or data folder) is created empty. */
    private static void ensureFileExists(String path) {
        try {
            File f = new File(path);
            File parent = f.getParentFile();
            if (parent != null && !parent.exists()) parent.mkdirs();
            if (!f.exists()) f.createNewFile();
        } catch (IOException e) {
            System.err.println("[FileManager] Cannot create " + path + ": " + e.getMessage());
        }
    }

    /** Stops user text from breaking the file format. */
    private static String clean(String s) {
        if (s == null) return "";
        return s.replace("|", " ").replace("\r", " ").replace("\n", " ");
    }

    private static boolean validStatus(String s) {
        return s.equals("PENDING") || s.equals("APPROVED") || s.equals("REJECTED");
    }

    /** 6.0 -> "6", 2.5 -> "2.5" (keeps the file readable). */
    private static String formatHours(double h) {
        if (h == (long) h) return String.valueOf((long) h);
        return String.valueOf(h);
    }

    // ---------- users ----------

    /** Loads users.txt into out[]; returns how many were loaded. */
    public static int loadUsers(User[] out) {
        ensureFileExists(USERS_FILE);
        int count = 0;
        try (BufferedReader br = new BufferedReader(
                new InputStreamReader(new FileInputStream(USERS_FILE), StandardCharsets.UTF_8))) {
            String line;
            int lineNo = 0;
            while ((line = br.readLine()) != null) {
                lineNo++;
                if (line.trim().isEmpty()) continue;
                User u = parseUser(line);
                if (u == null) {
                    System.err.println("[FileManager] Skipped malformed line " + lineNo + " in " + USERS_FILE);
                    continue;
                }
                if (count >= out.length) {
                    System.err.println("[FileManager] users array full; ignoring line " + lineNo + " onwards");
                    break;
                }
                out[count++] = u;
            }
        } catch (IOException e) {
            System.err.println("[FileManager] Cannot read " + USERS_FILE + ": " + e.getMessage());
        }
        return count;
    }

    /** Format: id|role|name|password */
    private static User parseUser(String line) {
        String[] p = line.split("\\|", -1);
        if (p.length != 4) return null;
        String id = p[0].trim();
        String role = p[1].trim();
        String name = p[2].trim();
        String password = p[3].trim();
        if (id.isEmpty() || name.isEmpty() || password.isEmpty()) return null;
        if (role.equals("STUDENT")) return new Student(id, name, password);
        if (role.equals("ADMIN")) return new Admin(id, name, password);
        return null; // unknown role
    }

    public static void saveUsers(User[] arr, int count) {
        ensureFileExists(USERS_FILE);
        try (BufferedWriter bw = new BufferedWriter(
                new OutputStreamWriter(new FileOutputStream(USERS_FILE), StandardCharsets.UTF_8))) {
            for (int i = 0; i < count; i++) {
                User u = arr[i];
                bw.write(clean(u.getId()) + "|" + u.getRole() + "|"
                        + clean(u.getName()) + "|" + clean(u.getPassword()) + "\n");
            }
        } catch (IOException e) {
            System.err.println("[FileManager] Cannot write " + USERS_FILE + ": " + e.getMessage());
        }
    }

    // ---------- merit ----------

    /** Loads merit.txt into out[]; the TYPE tag decides which subclass is built. */
    public static int loadMerits(MeritEntry[] out) {
        ensureFileExists(MERIT_FILE);
        int count = 0;
        try (BufferedReader br = new BufferedReader(
                new InputStreamReader(new FileInputStream(MERIT_FILE), StandardCharsets.UTF_8))) {
            String line;
            int lineNo = 0;
            while ((line = br.readLine()) != null) {
                lineNo++;
                if (line.trim().isEmpty()) continue;
                MeritEntry m = parseMerit(line);
                if (m == null) {
                    System.err.println("[FileManager] Skipped malformed line " + lineNo + " in " + MERIT_FILE);
                    continue;
                }
                if (count >= out.length) {
                    System.err.println("[FileManager] merit array full; ignoring line " + lineNo + " onwards");
                    break;
                }
                out[count++] = m;
            }
        } catch (IOException e) {
            System.err.println("[FileManager] Cannot read " + MERIT_FILE + ": " + e.getMessage());
        }
        return count;
    }

    /** Format: TYPE|id|studentId|title|date|status|extra1|extra2 */
    private static MeritEntry parseMerit(String line) {
        String[] p = line.split("\\|", -1);
        if (p.length != 8) return null;
        String type = p[0].trim();
        String id = p[1].trim();
        String studentId = p[2].trim();
        String title = p[3].trim();
        String date = p[4].trim();
        String status = p[5].trim();
        String extra1 = p[6].trim();
        String extra2 = p[7].trim();

        if (id.isEmpty() || studentId.isEmpty() || title.isEmpty() || date.isEmpty()) return null;
        if (!validStatus(status)) return null;

        try {
            if (type.equals("OFF")) {
                return new OfficialUMEvent(id, studentId, title, date, status, extra1, extra2);
            } else if (type.equals("EXT")) {
                double hours = Double.parseDouble(extra1);
                if (hours < 0) return null;
                return new ExternalCommunityEvent(id, studentId, title, date, status, hours, extra2);
            } else if (type.equals("ACA")) {
                return new AcademicAchievement(id, studentId, title, date, status, extra1, extra2);
            }
        } catch (NumberFormatException e) {
            return null; // hours was not a number
        }
        return null; // unknown TYPE tag
    }

    public static void saveMerits(MeritEntry[] arr, int count) {
        ensureFileExists(MERIT_FILE);
        try (BufferedWriter bw = new BufferedWriter(
                new OutputStreamWriter(new FileOutputStream(MERIT_FILE), StandardCharsets.UTF_8))) {
            for (int i = 0; i < count; i++) {
                String line = serializeMerit(arr[i]);
                if (line != null) bw.write(line + "\n");
            }
        } catch (IOException e) {
            System.err.println("[FileManager] Cannot write " + MERIT_FILE + ": " + e.getMessage());
        }
    }

    /** Turns one entry back into a line; instanceof picks the TYPE tag and extra fields. */
    private static String serializeMerit(MeritEntry m) {
        String tag;
        String extra1;
        String extra2;
        if (m instanceof OfficialUMEvent) {
            OfficialUMEvent o = (OfficialUMEvent) m;
            tag = "OFF";
            extra1 = o.getRole();
            extra2 = o.getLevel();
        } else if (m instanceof ExternalCommunityEvent) {
            ExternalCommunityEvent e = (ExternalCommunityEvent) m;
            tag = "EXT";
            extra1 = formatHours(e.getHours());
            extra2 = e.getOrganisation();
        } else if (m instanceof AcademicAchievement) {
            AcademicAchievement a = (AcademicAchievement) m;
            tag = "ACA";
            extra1 = a.getType();
            extra2 = a.getLevel();
        } else {
            return null;
        }
        return tag + "|" + clean(m.getId()) + "|" + clean(m.getStudentId()) + "|"
                + clean(m.getTitle()) + "|" + clean(m.getDate()) + "|" + clean(m.getStatus()) + "|"
                + clean(extra1) + "|" + clean(extra2);
    }
}
