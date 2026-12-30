package com.boostup.service;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** Small deterministic text similarity helpers. No AI, no external calls. */
public final class TextSimilarity {

    private static final Set<String> STOP_WORDS = Set.of(
            "a", "an", "and", "are", "as", "at", "be", "by", "for", "from", "in", "is", "it",
            "of", "on", "or", "that", "the", "this", "to", "with"
    );

    private TextSimilarity() {
    }

    public static List<String> tokens(String text) {
        if (text == null || text.isBlank()) {
            return List.of();
        }
        String normalized = text.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", " ").trim();
        if (normalized.isEmpty()) {
            return List.of();
        }
        List<String> tokens = new ArrayList<>();
        for (String word : normalized.split("\\s+")) {
            if (!word.isEmpty() && !STOP_WORDS.contains(word)) {
                tokens.add(word);
            }
        }
        return tokens;
    }

    public static Set<String> bigrams(List<String> tokens) {
        Set<String> pairs = new HashSet<>();
        for (int i = 0; i + 1 < tokens.size(); i++) {
            pairs.add(tokens.get(i) + " " + tokens.get(i + 1));
        }
        return pairs;
    }

    public static double jaccard(Set<String> left, Set<String> right) {
        if (left.isEmpty() || right.isEmpty()) {
            return 0.0;
        }
        Set<String> intersection = new HashSet<>(left);
        intersection.retainAll(right);
        if (intersection.isEmpty()) {
            return 0.0;
        }
        Set<String> union = new HashSet<>(left);
        union.addAll(right);
        return (double) intersection.size() / union.size();
    }

    /** Blend of single-word overlap and word-pair overlap for one text field. */
    public static double fieldSimilarity(String left, String right) {
        List<String> leftTokens = tokens(left);
        List<String> rightTokens = tokens(right);
        if (leftTokens.isEmpty() || rightTokens.isEmpty()) {
            return 0.0;
        }
        double wordScore = jaccard(new HashSet<>(leftTokens), new HashSet<>(rightTokens));
        Set<String> leftBigrams = bigrams(leftTokens);
        Set<String> rightBigrams = bigrams(rightTokens);
        if (leftBigrams.isEmpty() || rightBigrams.isEmpty()) {
            return wordScore;
        }
        double bigramScore = jaccard(leftBigrams, rightBigrams);
        return 0.6 * wordScore + 0.4 * bigramScore;
    }

    /** Title similarity carries the main weight. Description only adds detail when both texts have one. */
    public static double similarity(String leftTitle, String leftDescription, String rightTitle, String rightDescription) {
        double titleScore = fieldSimilarity(leftTitle, rightTitle);
        if (leftDescription == null || leftDescription.isBlank() || rightDescription == null || rightDescription.isBlank()) {
            return titleScore;
        }
        double descriptionScore = fieldSimilarity(leftDescription, rightDescription);
        return 0.8 * titleScore + 0.2 * descriptionScore;
    }
}
