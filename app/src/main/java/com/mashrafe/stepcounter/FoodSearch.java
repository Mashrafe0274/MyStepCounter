package com.mashrafe.stepcounter;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Live partial food search (user request 2026-12-30): typing the first
 * 2-3 letters already shows matching foods below, full name shows the
 * exact food first. Ranking: exact name, then prefix of the name, then
 * prefix of any word in the name, then contains — across Bangla,
 * English and scientific names. Small spelling differences are
 * tolerated: spaces/hyphens/punctuation are ignored, common
 * transliteration spellings are folded (biriyani = biryani, ph = f,
 * sh = s …), Bangla long/short vowel and nukta variants are folded,
 * common Banglish words (aam, ilish, bhaat …) are understood, and a
 * one-letter typo still matches for longer queries.
 */
public class FoodSearch {

    public static final int NO_MATCH = Integer.MAX_VALUE;

    // Performance (v1.8): normalized/folded/word forms of every food name
    // are cached after first use, and the query is prepared ONCE per
    // search instead of being re-normalized for all 1,259 foods on every
    // keystroke (that was a major source of typing lag).
    private static final Map<String,String> NORM_CACHE=new HashMap<>();
    private static final Map<String,String> FOLD_CACHE=new HashMap<>();
    private static final Map<String,List<String>> WORDS_CACHE=new HashMap<>();
    static String normCached(String s){
        String r=NORM_CACHE.get(s);
        if(r==null){ r=normalize(s); NORM_CACHE.put(s,r); }
        return r;
    }
    static String foldCached(String s){
        String r=FOLD_CACHE.get(s);
        if(r==null){ r=fold(s); FOLD_CACHE.put(s,r); }
        return r;
    }
    static List<String> wordsCached(String s){
        List<String> r=WORDS_CACHE.get(s);
        if(r==null){ r=words(s); WORDS_CACHE.put(s,r); }
        return r;
    }

    /** A query prepared once, then ranked against many foods cheaply. */
    static final class Prepared {
        final List<String> variants=new ArrayList<>();
        final List<String> folded=new ArrayList<>();
        final boolean empty;
        Prepared(String query){
            String q=normalize(query);
            empty=q.isEmpty();
            if(empty) return;
            for(String v:queryVariants(q)){ variants.add(v); folded.add(fold(v)); }
        }
    }
    static Prepared prepare(String query){ return new Prepared(query); }

    // Common Banglish spellings -> a name that exists in the database.
    private static final String[][] ALIASES = {
        {"aam", "mango"}, {"ilish", "hilsa"}, {"bhaat", "rice"},
        {"bhat", "rice"}, {"ruti", "roti"}, {"dim", "egg"},
        {"murgi", "chicken"}, {"goru", "beef"}, {"mach", "fish"},
        {"kola", "banana"}, {"apel", "apple"}, {"peyara", "guava"},
        {"komola", "orange"}, {"tormuj", "watermelon"},
        {"khejur", "dates"}, {"cha", "tea"}, {"dudh", "milk"},
        {"doi", "yogurt"}, {"alu", "potato"}, {"begun", "eggplant"},
        {"shak", "greens"}, {"misti", "sweets"}, {"khasi", "mutton"},
        {"chingri", "prawn"}, {"kathal", "jackfruit"},
        {"anarosh", "pineapple"}, {"angur", "grapes"},
        {"lebu", "lemon"}, {"peyaj", "onion"}, {"rosun", "garlic"},
        {"morich", "chilli"}, {"gajor", "carrot"}, {"shosha", "cucumber"},
        {"fulkopi", "cauliflower"}, {"badhakopi", "cabbage"},
        {"lau", "gourd"}, {"kumra", "pumpkin"}, {"dherosh", "okra"},
        {"shim", "beans"}, {"motor", "peas"}, {"badam", "peanuts"},
        {"narkel", "coconut"}, {"dab", "coconut"}, {"kofi", "coffee"},
        {"biriyani", "biryani"}, {"khichuri", "khichuri"},
        {"singara", "singara"}, {"fuchka", "fuchka"},
    };

    /** Lowercase, drop spaces/hyphens/punctuation, fold Bangla variants. */
    static String normalize(String s) {
        if (s == null) return "";
        s = Normalizer.normalize(s, Normalizer.Form.NFC);
        s = s.toLowerCase(Locale.ROOT);
        StringBuilder b = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c >= '০' && c <= '৯') c = (char) ('0' + (c - '০'));
            switch (c) {
                case 'ঈ': c = 'ই'; break;
                case 'ঊ': c = 'উ'; break;
                case 'ী': c = 'ি'; break;
                case 'ূ': c = 'ু'; break;
                case 'ং': c = 'ঙ'; break;
                // nukta (য়/ড়/ঢ় fold to য/ড/ঢ), chandrabindu, visarga, ZWJ/ZWNJ
                case '়': case 'ঁ': case 'ঃ': case '‌': case '‍':
                    continue;
                default: break;
            }
            if (Character.isLetterOrDigit(c)
                    || Character.getType(c) == Character.NON_SPACING_MARK
                    || Character.getType(c) == Character.COMBINING_SPACING_MARK) {
                b.append(c);
            }
        }
        // Strip Latin accents (é -> e) without touching Bangla marks.
        String nfd = Normalizer.normalize(b.toString(), Normalizer.Form.NFD);
        StringBuilder out = new StringBuilder(nfd.length());
        for (int i = 0; i < nfd.length(); i++) {
            char c = nfd.charAt(i);
            if (c >= 0x0300 && c <= 0x036F) continue;
            out.append(c);
        }
        return Normalizer.normalize(out.toString(), Normalizer.Form.NFC);
    }

    /** Fold common Latin transliteration spellings to one form. */
    static String fold(String s) {
        boolean ascii = true;
        for (int i = 0; i < s.length(); i++)
            if (s.charAt(i) > 127) { ascii = false; break; }
        if (!ascii) return s;
        s = s.replace("chh", "ch").replace("ph", "f")
             .replace("bh", "b").replace("kh", "k").replace("gh", "g")
             .replace("th", "t").replace("dh", "d").replace("sh", "s")
             .replace("zh", "j").replace("z", "j").replace("v", "b")
             .replace("ee", "i").replace("oo", "u").replace("aa", "a")
             .replace("y", "i");
        return s;
    }

    private static List<String> words(String s) {
        List<String> out = new ArrayList<>();
        if (s == null) return out;
        for (String w : s.split("[\\s\\-/(),]+")) {
            String n = normCached(w);
            if (!n.isEmpty()) out.add(n);
        }
        return out;
    }

    /** Query variants: the query itself plus any Banglish alias target. */
    private static List<String> queryVariants(String q) {
        List<String> out = new ArrayList<>();
        out.add(q);
        if (q.length() >= 3) {
            for (String[] a : ALIASES) {
                if (q.startsWith(a[0]) || a[0].equals(q)
                        || (a[0].length()>=4 && a[0].startsWith(q))) {
                    String t = normCached(a[1]);
                    if (!out.contains(t)) out.add(t);
                }
            }
        }
        return out;
    }

    private static int editDistance(String a, String b, int max) {
        int la = a.length(), lb = b.length();
        if (Math.abs(la - lb) > max) return max + 1;
        int[] prev = new int[lb + 1], cur = new int[lb + 1];
        for (int j = 0; j <= lb; j++) prev[j] = j;
        for (int i = 1; i <= la; i++) {
            cur[0] = i;
            int best = cur[0];
            for (int j = 1; j <= lb; j++) {
                int cost = a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1;
                cur[j] = Math.min(Math.min(prev[j] + 1, cur[j - 1] + 1),
                                  prev[j - 1] + cost);
                best = Math.min(best, cur[j]);
            }
            if (best > max) return max + 1;
            int[] t = prev; prev = cur; cur = t;
        }
        return prev[lb];
    }

    private static boolean isSubsequence(String q, String s) {
        int i = 0;
        for (int j = 0; j < s.length() && i < q.length(); j++)
            if (s.charAt(j) == q.charAt(i)) i++;
        return i == q.length();
    }

    /**
     * Rank of a food for a query; lower is better, NO_MATCH if no match.
     * names: Bangla, English, scientific (any may be empty/null).
     */
    static int rank(String query, String... names) {
        return rank(prepare(query), names);
    }

    static int rank(Prepared pq, String... names) {
        if (pq.empty) return 0;
        String q = pq.variants.get(0);
        int best = NO_MATCH;
        for (int vi = 0; vi < pq.variants.size(); vi++) {
            String variant = pq.variants.get(vi);
            boolean alias = !variant.equals(q);
            String qf = pq.folded.get(vi);
            for (String name : names) {
                if (name == null || name.isEmpty()) continue;
                String n = normCached(name);
                if (n.isEmpty()) continue;
                String nf = foldCached(n);
                int tier;
                if (n.equals(variant)) tier = 0;
                else if (n.startsWith(variant)) tier = 1;
                else if (wordStartsWith(name, variant)) tier = 2;
                else if (n.contains(variant)) tier = 3;
                else if (nf.equals(qf) || nf.startsWith(qf)) tier = 4;
                else if (wordStartsWithFolded(name, qf)) tier = 5;
                else if (nf.contains(qf)) tier = 6;
                else if (variant.length() >= 4 && fuzzyWord(name, variant)) tier = 7;
                else if (variant.length() >= 3 && isSubsequence(variant, n)) tier = 8;
                else continue;
                int score = tier * 1000 + (alias ? 1500 : 0)
                        + Math.min(399, Math.abs(n.length() - variant.length()));
                if (score < best) best = score;
            }
        }
        return best;
    }

    private static boolean wordStartsWith(String name, String q) {
        for (String w : wordsCached(name)) if (w.startsWith(q)) return true;
        return false;
    }

    private static boolean wordStartsWithFolded(String name, String qf) {
        for (String w : wordsCached(name)) if (foldCached(w).startsWith(qf)) return true;
        return false;
    }

    /** One typo (two for long queries) against a word or its prefix. */
    private static boolean fuzzyWord(String name, String q) {
        int max = q.length() >= 7 ? 2 : 1;
        for (String w : wordsCached(name)) {
            if (editDistance(q, w, max) <= max) return true;
            for (int len = Math.max(1, q.length() - max);
                 len <= Math.min(w.length(), q.length() + max); len++) {
                if (editDistance(q, w.substring(0, len), max) <= max)
                    return true;
            }
        }
        return false;
    }
}
