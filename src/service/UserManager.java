package service;

import model.User;

/** Plain-array store for accounts: User[100] plus an explicit counter. */
public class UserManager {
    public static final int CAPACITY = 100;

    private User[] users = new User[CAPACITY];
    private int userCount = 0;

    /** Loads users.txt on construction (reload on startup). */
    public UserManager() {
        userCount = FileManager.loadUsers(users);
    }

    public int getCount() { return userCount; }

    public User getAt(int index) {
        if (index < 0 || index >= userCount) return null;
        return users[index];
    }

    /** Returns the user, or null if the id is unknown (T03 turns null into an exception). */
    public User findById(String id) {
        int i = indexOf(id);
        return i < 0 ? null : users[i];
    }

    private int indexOf(String id) {
        for (int i = 0; i < userCount; i++) {
            if (users[i].getId().equals(id)) return i;
        }
        return -1;
    }

    /** Returns false if the array is full or the id already exists. Saves on success. */
    public boolean add(User u) {
        if (userCount >= CAPACITY || indexOf(u.getId()) >= 0) return false;
        users[userCount] = u;
        userCount++;
        save();
        return true;
    }

    /** Left-shift delete: arr[i] = arr[i+1], then count--. Returns false if id not found. */
    public boolean delete(String id) {
        int idx = indexOf(id);
        if (idx < 0) return false;
        for (int i = idx; i < userCount - 1; i++) {
            users[i] = users[i + 1];
        }
        userCount--;
        users[userCount] = null; // clear the leftover duplicate slot
        save();
        return true;
    }

    public void save() {
        FileManager.saveUsers(users, userCount);
    }
}
