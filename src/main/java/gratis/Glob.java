package gratis;

/**
 * Redis's glob patterns, as KEYS reads them: {@code *} matches any run of bytes, {@code ?} one byte, {@code [abc]} one of
 * a set, {@code [^abc]} one not in it, {@code [a-z]} a range, and a backslash makes the next byte literal.
 */
final class Glob {
    private Glob() {}

    static boolean matches(byte[] pattern, byte[] text) {
        return matches(pattern, 0, text, 0);
    }

    private static boolean matches(byte[] p, int pi, byte[] t, int ti) {
        while (pi < p.length) {
            byte c = p[pi];
            if (c == '*') {
                while (pi + 1 < p.length && p[pi + 1] == '*') pi++;
                if (pi + 1 == p.length) return true;
                for (int i = ti; i <= t.length; i++) {
                    if (matches(p, pi + 1, t, i)) return true;
                }
                return false;
            }
            if (ti == t.length) return false;
            if (c == '?') {
                pi++;
            } else if (c == '[') {
                int end = classEnd(p, pi);
                if (end < 0) { // no closing bracket: '[' is literal
                    if (t[ti] != '[') return false;
                    pi++;
                } else {
                    if (!inClass(p, pi + 1, end, t[ti])) return false;
                    pi = end + 1;
                }
            } else {
                if (c == '\\' && pi + 1 < p.length) c = p[++pi];
                if (t[ti] != c) return false;
                pi++;
            }
            ti++;
        }
        return ti == t.length;
    }

    private static int classEnd(byte[] p, int open) {
        int i = open + 1;
        if (i < p.length && p[i] == '^') i++;
        if (i < p.length && p[i] == ']') i++; // a ']' first is part of the set
        for (; i < p.length; i++) {
            if (p[i] == '\\') i++;
            else if (p[i] == ']') return i;
        }
        return -1;
    }

    private static boolean inClass(byte[] p, int from, int end, byte b) {
        boolean negate = from < end && p[from] == '^';
        if (negate) from++;
        boolean found = false;
        for (int i = from; i < end; i++) {
            byte c = p[i];
            if (c == '\\' && i + 1 < end) c = p[++i];
            if (i + 2 < end && p[i + 1] == '-') {
                byte hi = p[i + 2];
                int lo = Math.min(c & 0xff, hi & 0xff), up = Math.max(c & 0xff, hi & 0xff);
                if ((b & 0xff) >= lo && (b & 0xff) <= up) found = true;
                i += 2;
            } else if (c == b) {
                found = true;
            }
        }
        return found != negate;
    }
}
