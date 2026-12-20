package com.phoneuse.hardened;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

final class Steps {
    static final int MAX = 8;
    static final long TIME_LIMIT = 180000;

    static String[] prompts(String draft) {
        String[] parts = draft.split("\\r?\\n---\\r?\\n", -1);
        if (parts.length > MAX || draft.length() > 8000) throw new IllegalArgumentException();
        for (String part : parts) if (part.trim().isEmpty()) throw new IllegalArgumentException();
        return parts;
    }

    static List<String> approved(String lines) {
        List<String> items = Arrays.asList(lines.trim().split("\\r?\\n"));
        if (items.size() > 24) throw new IllegalArgumentException();
        for (String item : items) {
            if (item.trim().isEmpty() || item.length() > 80 || item.matches(".*[\\p{Cc}\\p{Cf}].*"))
                throw new IllegalArgumentException();
        }
        return items;
    }

    static boolean allowed(List<String> approved, List<String> visible, String label) {
        return approved.contains(label) && Collections.frequency(visible, label) == 1;
    }

    static boolean inScope(String owner, String current, long elapsed, int count) {
        return owner.equals(current) && !owner.startsWith("com.android.")
                && !owner.startsWith("com.google.android.permissioncontroller")
                && !owner.equals("android") && count < MAX && elapsed >= 0 && elapsed < TIME_LIMIT;
    }
}
