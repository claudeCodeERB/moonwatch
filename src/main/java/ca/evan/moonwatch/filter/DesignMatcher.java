package ca.evan.moonwatch.filter;

import ca.evan.moonwatch.reference.Design;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class DesignMatcher {

    private static final Set<String> STOPWORDS = Set.of("the", "of", "a", "an", "moon", "moons", "at", "in", "on", "by",
            "from", "and", "to", "no", "tsuki", "with", "is", "as", "under", "over", "for", "his", "her", "its", "i",
            "my", "me", "you", "this", "that", "yoshitoshi", "woodblock", "print", "poem", "full");
    private static final Pattern NUMBER = Pattern.compile("(?i)(?:#|\\bno\\.?\\s?|\\bnumber\\s|\\bstevenson\\s?#?)\\s?(\\d{1,3})\\b");
    private static final Pattern MOON_WORD = Pattern.compile("(?i)\\bmoon|\\btsuki|月");

    private final List<Phrase> phrases = new ArrayList<>();

    public DesignMatcher(List<Design> designs) {
        for (Design design : designs) {
            List<String> english = new ArrayList<>();
            for (String alias : design.aliases()) {
                if (alias.chars().allMatch(c -> c < 128)) {
                    Set<String> tokens = significant(tokens(alias));
                    if (!tokens.isEmpty()) {
                        phrases.add(new Phrase(design.number(), tokens, null, true));
                    }
                } else if (normalizeJapanese(alias).length() >= 2) {
                    phrases.add(new Phrase(design.number(), Set.of(), normalizeJapanese(alias), true));
                }
            }
            english.add(design.titleEn());
            english.add(design.titleRomaji());
            english.add(design.titleRomaji().split("—")[0]);
            english.add(design.titleEn().split("—")[0]);
            for (String text : english) {
                Set<String> tokens = significant(tokens(text));
                if (!tokens.isEmpty() && tokens.size() <= 6) {
                    phrases.add(new Phrase(design.number(), tokens, null, false));
                }
            }
            String ja = normalizeJapanese(design.titleJa());
            if (ja.length() >= 3) {
                phrases.add(new Phrase(design.number(), Set.of(), ja, false));
            }
            for (String part : design.titleJa().split("[\\s\\u3000]+")) {
                String normalized = normalizeJapanese(part);
                if (normalized.length() >= 3) {
                    phrases.add(new Phrase(design.number(), Set.of(), normalized, false));
                }
            }
        }
    }

    public List<Integer> match(String text) {
        Set<String> words = tokens(text);
        String japanese = normalizeJapanese(text);
        boolean moonWord = MOON_WORD.matcher(text).find();
        Set<Integer> found = new TreeSet<>();
        for (Phrase phrase : phrases) {
            if (phrase.japanese() != null) {
                if (japanese.contains(phrase.japanese())) {
                    found.add(phrase.design());
                }
            } else if (words.containsAll(phrase.tokens()) && (phrase.alias() || phrase.tokens().size() >= 2 || moonWord)) {
                found.add(phrase.design());
            }
        }
        if (moonWord) {
            Matcher matcher = NUMBER.matcher(text);
            while (matcher.find()) {
                int number = Integer.parseInt(matcher.group(1));
                if (number >= 1 && number <= 100) {
                    found.add(number);
                }
            }
        }
        return new ArrayList<>(found);
    }

    static Set<String> tokens(String text) {
        String ascii = Normalizer.normalize(text == null ? "" : text, Normalizer.Form.NFKD).replaceAll("\\p{M}", "")
                .toLowerCase().replace("'", "");
        return new HashSet<>(Arrays.stream(ascii.split("[^a-z0-9]+")).filter(t -> !t.isEmpty()).toList());
    }

    private static Set<String> significant(Set<String> tokens) {
        Set<String> result = new HashSet<>(tokens);
        result.removeIf(t -> STOPWORDS.contains(t) || t.length() < 3);
        return result;
    }

    static String normalizeJapanese(String text) {
        return Normalizer.normalize(text == null ? "" : text, Normalizer.Form.NFKC)
                .replaceAll("[\\s\\u3000・]", "")
                .replace('條', '条');
    }

    private record Phrase(int design, Set<String> tokens, String japanese, boolean alias) {
    }
}
