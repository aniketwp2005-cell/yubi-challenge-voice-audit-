package com.yubi.voiceaudit.text;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Queue;

/**
 * Immutable, thread-safe Aho-Corasick multi-pattern automaton for O(L + M) single-pass
 * policy phrase detection with optional whole-word boundary verification.
 */
public final class AhoCorasickAutomaton {

    public record Match(String pattern, int startIndex, int endIndex) {
    }

    private static final class Node {
        final Map<Character, Integer> next = new HashMap<>(4);
        int fail = 0;
        final List<String> outputs = new ArrayList<>(1);
    }

    private final Node[] nodes;
    private final boolean enforceWordBoundaries;

    private AhoCorasickAutomaton(List<Node> builtNodes, boolean enforceWordBoundaries) {
        this.nodes = builtNodes.toArray(new Node[0]);
        this.enforceWordBoundaries = enforceWordBoundaries;
    }

    public static AhoCorasickAutomaton compile(List<String> patterns, boolean enforceWordBoundaries) {
        List<Node> nodeList = new ArrayList<>();
        nodeList.add(new Node()); // root = 0

        for (String rawPattern : patterns) {
            if (rawPattern == null || rawPattern.isBlank()) {
                continue;
            }
            String pattern = TextNormalizer.canonicalize(rawPattern);
            int current = 0;
            for (int i = 0; i < pattern.length(); i++) {
                char c = pattern.charAt(i);
                Integer child = nodeList.get(current).next.get(c);
                if (child == null) {
                    child = nodeList.size();
                    nodeList.get(current).next.put(c, child);
                    nodeList.add(new Node());
                }
                current = child;
            }
            nodeList.get(current).outputs.add(pattern);
        }

        // BFS to build failure links and merge dictionary-suffix outputs
        Queue<Integer> queue = new ArrayDeque<>();
        for (int child : nodeList.get(0).next.values()) {
            nodeList.get(child).fail = 0;
            queue.add(child);
        }

        while (!queue.isEmpty()) {
            int state = queue.poll();
            for (Map.Entry<Character, Integer> entry : nodeList.get(state).next.entrySet()) {
                char c = entry.getKey();
                int nextState = entry.getValue();
                queue.add(nextState);

                int fail = nodeList.get(state).fail;
                while (fail != 0 && !nodeList.get(fail).next.containsKey(c)) {
                    fail = nodeList.get(fail).fail;
                }
                int targetFail = nodeList.get(fail).next.getOrDefault(c, 0);
                nodeList.get(nextState).fail = targetFail;
                if (!nodeList.get(targetFail).outputs.isEmpty()) {
                    nodeList.get(nextState).outputs.addAll(nodeList.get(targetFail).outputs);
                }
            }
        }

        return new AhoCorasickAutomaton(nodeList, enforceWordBoundaries);
    }

    /**
     * Scans normalized text in a single linear pass and returns the first matched pattern,
     * or null if none match.
     */
    public Match findFirst(String canonicalText) {
        if (canonicalText == null || canonicalText.isEmpty()) {
            return null;
        }
        int state = 0;
        for (int i = 0; i < canonicalText.length(); i++) {
            char c = canonicalText.charAt(i);
            while (state != 0 && !nodes[state].next.containsKey(c)) {
                state = nodes[state].fail;
            }
            state = nodes[state].next.getOrDefault(c, 0);
            List<String> outputs = nodes[state].outputs;
            if (!outputs.isEmpty()) {
                for (String pattern : outputs) {
                    int start = i - pattern.length() + 1;
                    int end = i + 1;
                    if (!enforceWordBoundaries || isWordBoundary(canonicalText, start, end)) {
                        return new Match(pattern, start, end);
                    }
                }
            }
        }
        return null;
    }

    /**
     * Scans normalized text in a single linear pass and returns all matched patterns.
     */
    public List<Match> findAll(String canonicalText) {
        if (canonicalText == null || canonicalText.isEmpty()) {
            return List.of();
        }
        List<Match> matches = new ArrayList<>();
        int state = 0;
        for (int i = 0; i < canonicalText.length(); i++) {
            char c = canonicalText.charAt(i);
            while (state != 0 && !nodes[state].next.containsKey(c)) {
                state = nodes[state].fail;
            }
            state = nodes[state].next.getOrDefault(c, 0);
            List<String> outputs = nodes[state].outputs;
            if (!outputs.isEmpty()) {
                for (String pattern : outputs) {
                    int start = i - pattern.length() + 1;
                    int end = i + 1;
                    if (!enforceWordBoundaries || isWordBoundary(canonicalText, start, end)) {
                        matches.add(new Match(pattern, start, end));
                    }
                }
            }
        }
        return matches;
    }

    private static boolean isWordBoundary(String text, int start, int end) {
        boolean leftOk = start == 0 || !Character.isLetterOrDigit(text.charAt(start - 1));
        boolean rightOk = end >= text.length() || !Character.isLetterOrDigit(text.charAt(end));
        return leftOk && rightOk;
    }
}
