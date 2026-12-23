package dev.fzkc.fzhud.chat;

import java.text.Normalizer;
import java.util.Locale;

/**
 * The word rules and timing of the recruit pickup (RecruitPickup), kept free of Minecraft so they can be checked on
 * their own. Words are compared after NFKC (full-width "ＢＷ" / "２／４" / half-width kana count as the normal ones)
 * and without case; the lists are split at "," or "、" (a full-width "，" too), blanks ignored.
 */
final class RecruitFilter {
    private RecruitFilter() {}

    /** The text the words are looked for in: NFKC, lower case. */
    static String norm(String s) {
        if (s == null) return "";
        return Normalizer.normalize(s, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT);
    }

    /** True when the list has at least one non-blank word. */
    static boolean hasWords(String list) {
        if (list == null) return false;
        for (String w : norm(list).split("[,、]")) if (!w.trim().isEmpty()) return true;
        return false;
    }

    /** True when the text contains one of the words of the list (false for an empty list). */
    static boolean containsAny(String text, String list) {
        if (list == null) return false;
        String low = norm(text);
        for (String w : norm(list).split("[,、]")) {
            String k = w.trim();
            if (!k.isEmpty() && low.contains(k)) return true;
        }
        return false;
    }

    /**
     * Whether a post with this text may be picked: none of the exclude words in it (these win), and one of the
     * include words in it unless that list is empty.
     */
    static boolean allowed(String text, String include, String exclude) {
        if (containsAny(text, exclude)) return false;
        return !hasWords(include) || containsAny(text, include);
    }

    /** The value is inside the limits (0 = no limit; the two the wrong way round count as swapped). */
    static boolean within(double v, double min, double max) {
        if (max > 0 && min > max) {
            double t = min;
            min = max;
            max = t;
        }
        return v + 1e-6 >= min && (max <= 0 || v - 1e-6 <= max);
    }

    /** The post seen at {@code at} may be sent now (its delay is over). */
    static boolean ready(long now, long at, long delayMs) {
        return now - at >= delayMs;
    }

    /** The post is too old to send: more than {@code staleMs} since its delay ended. */
    static boolean stale(long now, long at, long delayMs, long staleMs) {
        return now - (at + delayMs) > staleMs;
    }
}
