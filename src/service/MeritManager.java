package service;

import model.MeritEntry;

/** Plain-array store for merit entries: MeritEntry[500] plus an explicit counter. */
public class MeritManager {
    public static final int CAPACITY = 500;

    private MeritEntry[] merits = new MeritEntry[CAPACITY];
    private int meritCount = 0;

    /** Loads merit.txt on construction (reload on startup). */
    public MeritManager() {
        meritCount = FileManager.loadMerits(merits);
    }

    public int getCount() { return meritCount; }

    public MeritEntry getAt(int index) {
        if (index < 0 || index >= meritCount) return null;
        return merits[index];
    }

    /** Returns the entry, or null if the id is unknown (T03 turns null into an exception). */
    public MeritEntry findById(String id) {
        int i = indexOf(id);
        return i < 0 ? null : merits[i];
    }

    private int indexOf(String id) {
        for (int i = 0; i < meritCount; i++) {
            if (merits[i].getId().equals(id)) return i;
        }
        return -1;
    }

    /** Returns false if the array is full. Saves on success. */
    public boolean add(MeritEntry m) {
        if (meritCount >= CAPACITY) return false;
        merits[meritCount] = m;
        meritCount++;
        save();
        return true;
    }

    /** Left-shift delete: arr[i] = arr[i+1], then count--. Returns false if id not found. */
    public boolean delete(String id) {
        int idx = indexOf(id);
        if (idx < 0) return false;
        for (int i = idx; i < meritCount - 1; i++) {
            merits[i] = merits[i + 1];
        }
        meritCount--;
        merits[meritCount] = null; // clear the leftover duplicate slot
        save();
        return true;
    }

    /** Next free id: highest numeric part of existing "Mxxx" ids + 1, e.g. "M004". */
    public String nextId() {
        int max = 0;
        for (int i = 0; i < meritCount; i++) {
            String id = merits[i].getId();
            if (id.length() > 1 && id.charAt(0) == 'M') {
                try {
                    int n = Integer.parseInt(id.substring(1));
                    if (n > max) max = n;
                } catch (NumberFormatException e) {
                    // ignore ids that are not M + digits
                }
            }
        }
        int next = max + 1;
        String digits = String.valueOf(next);
        while (digits.length() < 3) digits = "0" + digits;
        return "M" + digits;
    }

    /** Call after changing an entry in place (e.g. setStatus during review). */
    public void save() {
        FileManager.saveMerits(merits, meritCount);
    }
}
