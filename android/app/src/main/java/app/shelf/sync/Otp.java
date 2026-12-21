package app.shelf.sync;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Spots one-time codes the same way the S71 Hub does (hub/clip.go, detectOTP), so only
 * notifications that carry a code ever leave the phone.
 */
final class Otp {
    private Otp() {}

    static final String[] KEYWORDS = {"code", "otp", "one-time", "one time", "passcode", "verification", "verify",
            "security", "authentication", "pin", "login", "log in", "sign in", "sign-in", "2fa", "token",
            "رمز", "كود", "التحقق", "تحقق", "كلمة المرور"};

    private static final Pattern CAND = Pattern.compile(
            "(?:^|[^\\p{L}\\p{N}+/.:,_-])((?:[A-Z]{1,3}-)?\\d{4,8}|\\d{3}[ -]\\d{3})(?:$|[^\\p{L}\\p{N}%/:_-])");
    private static final Pattern MONEY = Pattern.compile("(?i)(aed|usd|eur|sar|\\$|€|£|درهم|ريال)\\s*$");

    /** The code in text, or "" when there is none. */
    static String detect(String text, List<String> extra) {
        if (text == null || text.length() > 1000) return "";
        String low = text.toLowerCase(Locale.ROOT);
        boolean kw = false;
        List<String> all = new ArrayList<>(List.of(KEYWORDS));
        if (extra != null) all.addAll(extra);
        for (String k : all) {
            if (k != null && !k.isEmpty() && low.contains(k.toLowerCase(Locale.ROOT))) { kw = true; break; }
        }
        if (!kw) return "";
        List<String> cs = new ArrayList<>();
        Matcher m = CAND.matcher(text);
        int from = 0;
        // Like Go's FindAll: matches don't overlap, each search starts after the last match.
        while (from <= text.length() && m.find(from)) {
            String raw = m.group(1);
            int start = m.start(1);
            from = m.end() > m.start() ? m.end() : m.start() + 1;
            if (MONEY.matcher(text.substring(0, start)).find()) continue;
            String code = raw.replace(" ", "").replace("-", "");
            int i = raw.lastIndexOf('-');
            if (i > 0 && raw.charAt(0) >= 'A' && raw.charAt(0) <= 'Z') code = raw.substring(i + 1); // G-123456
            cs.add(code);
        }
        if (cs.isEmpty()) return "";
        for (String c : cs) if (c.length() == 6) return c;
        for (String c : cs) {
            if (cs.size() > 1 && c.length() == 4 && (c.startsWith("19") || c.startsWith("20"))) continue; // a year
            return c;
        }
        return cs.get(0);
    }

    /** Whether text matches one of the hub's never-sync rules: plain words, or /regex/. */
    static boolean blocked(String text, List<String> rules) {
        if (rules == null) return false;
        String low = text.toLowerCase(Locale.ROOT);
        for (String r : rules) {
            if (r == null || r.isEmpty()) continue;
            if (r.length() > 2 && r.startsWith("/") && r.endsWith("/")) {
                try {
                    if (Pattern.compile(r.substring(1, r.length() - 1)).matcher(text).find()) return true;
                } catch (Exception ignored) { /* a pattern Java can't read is skipped, as the hub skips bad ones */ }
                continue;
            }
            if (low.contains(r.toLowerCase(Locale.ROOT))) return true;
        }
        return false;
    }
}
