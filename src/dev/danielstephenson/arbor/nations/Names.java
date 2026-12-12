package dev.danielstephenson.arbor.nations;

/** Rules for nation names and the player names stored beside members. */
public final class Names {
    public static final int MIN = 3;
    public static final int MAX = 20;

    private Names() {
    }

    /** Null when the name is acceptable, else the reason it is not: 3 to 20 of letters, digits, underscore, hyphen. */
    public static String problem(String name) {
        if (name == null || name.length() < MIN || name.length() > MAX) {
            return "A nation name is " + MIN + " to " + MAX + " characters.";
        }
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            boolean ok = (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9') || c == '_' || c == '-';
            if (!ok) {
                return "A nation name uses only letters, digits, _ and -.";
            }
        }
        return null;
    }

    /** A player name safe to store on one line of a record (anything else becomes '?'). */
    static String playerName(String name) {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < name.length() && i < 32; i++) {
            char c = name.charAt(i);
            boolean ok = (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9') || c == '_' || c == '.' || c == '-';
            out.append(ok ? c : '?');
        }
        return out.length() == 0 ? "?" : out.toString();
    }
}
