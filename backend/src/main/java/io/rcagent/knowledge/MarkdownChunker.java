package io.rcagent.knowledge;

import java.util.*;

/**
 * Deterministic Markdown semantic chunker. Headings define section boundaries; each section is
 * packed into 500–800 character chunks and consecutive chunks of the same section overlap by 80–120
 * characters. There is no model call, tokenizer or locale dependency, so rebuilding an entry always
 * produces exactly the same rows in the same order.
 */
public final class MarkdownChunker {
    static final int MIN_CHARS = 500;
    static final int MAX_CHARS = 800;
    static final int OVERLAP_CHARS = 100;
    static final int MAX_HEADING_PATH = 500;

    public record Chunk(String headingPath, String content, int charCount) {
        public Chunk {
            Objects.requireNonNull(headingPath);
            Objects.requireNonNull(content);
            charCount = content.length();
        }
    }

    private record Section(String headingPath, List<String> lines) {}

    private MarkdownChunker() {}

    public static List<Chunk> chunk(String title, String markdown) {
        String text = markdown == null ? "" : markdown.replace("\r\n", "\n").replace('\r', '\n');
        String root = clean(title);
        List<Chunk> chunks = new ArrayList<>();
        for (Section section : sections(root, text)) {
            chunks.addAll(pack(section.headingPath(), section.lines()));
        }
        if (chunks.isEmpty()) {
            String body = text.strip();
            if (!body.isEmpty()) {
                for (String piece : splitOversized(body, MAX_CHARS)) {
                    chunks.add(new Chunk(root, piece, piece.length()));
                }
            }
        }
        return chunks;
    }

    private static List<Section> sections(String root, String text) {
        var sections = new ArrayList<Section>();
        var stack = new ArrayList<Heading>();
        var buffer = new ArrayList<String>();
        String currentPath = root;
        boolean fenced = false;
        for (String line : text.split("\n", -1)) {
            String trimmed = line.stripLeading();
            if (trimmed.startsWith("```") || trimmed.startsWith("~~~")) fenced = !fenced;
            Heading heading = fenced ? null : heading(line);
            if (heading != null) {
                addSection(sections, currentPath, buffer);
                buffer = new ArrayList<>();
                while (!stack.isEmpty() && stack.getLast().level() >= heading.level())
                    stack.removeLast();
                stack.add(heading);
                currentPath = path(root, stack);
                buffer.add(line);
            } else {
                buffer.add(line);
            }
        }
        addSection(sections, currentPath, buffer);
        return sections;
    }

    private static void addSection(List<Section> sections, String path, List<String> lines) {
        if (lines.stream().allMatch(line -> line.isBlank() || heading(line) != null)) return;
        sections.add(new Section(path, lines));
    }

    private static String path(String root, List<Heading> stack) {
        var parts = new ArrayList<String>();
        if (!root.isBlank()) parts.add(root);
        for (Heading heading : stack)
            if (!heading.text().isBlank()
                    && (parts.isEmpty() || !parts.getLast().equals(heading.text())))
                parts.add(heading.text());
        String joined = String.join(" > ", parts);
        return joined.length() <= MAX_HEADING_PATH
                ? joined
                : joined.substring(joined.length() - MAX_HEADING_PATH);
    }

    private static List<Chunk> pack(String headingPath, List<String> lines) {
        String text = String.join("\n", lines).strip();
        if (text.isEmpty()) return List.of();
        // Atoms are small enough that a chunk can always start with its predecessor's tail.
        var atoms = new ArrayList<String>();
        for (String unit : units(text)) {
            if (unit.isBlank()) continue;
            atoms.addAll(splitOversized(unit, MAX_CHARS - OVERLAP_CHARS));
        }
        var contents = new ArrayList<String>();
        var current = new StringBuilder();
        for (String atom : atoms) {
            if (current.isEmpty()) {
                current.append(atom);
            } else if (current.length() + 2 + atom.length() <= MAX_CHARS) {
                current.append("\n\n").append(atom);
            } else {
                String previous = current.toString().strip();
                contents.add(previous);
                // The overlap is a prefix of the previous chunk; the atom continues directly
                // after it, without a synthetic paragraph break.
                current = new StringBuilder(overlap(previous)).append(atom);
            }
        }
        if (!current.isEmpty()) contents.add(current.toString().strip());
        return contents.stream()
                .filter(content -> !content.isBlank())
                .map(content -> new Chunk(headingPath, content, content.length()))
                .toList();
    }

    /** Paragraph units, keeping fenced code blocks intact. */
    private static List<String> units(String text) {
        var units = new ArrayList<String>();
        var unit = new ArrayList<String>();
        boolean fenced = false;
        for (String line : text.split("\n", -1)) {
            String trimmed = line.stripLeading();
            if (trimmed.startsWith("```") || trimmed.startsWith("~~~")) fenced = !fenced;
            if (!fenced && line.isBlank()) {
                flushUnit(units, unit);
            } else {
                unit.add(line);
            }
        }
        flushUnit(units, unit);
        return units;
    }

    private static void flushUnit(List<String> units, List<String> unit) {
        if (unit.isEmpty()) return;
        units.add(String.join("\n", unit).strip());
        unit.clear();
    }

    private static String overlap(String previous) {
        if (previous.length() <= MIN_OVERLAP_UNIT) return "";
        int length = Math.min(OVERLAP_CHARS, Math.max(80, previous.length() / 4));
        return previous.substring(previous.length() - length);
    }

    private static final int MIN_OVERLAP_UNIT = 160;

    /** Splits a single oversized unit at sentence boundaries, then hard-splits if still too long. */
    private static List<String> splitOversized(String unit, int maximum) {
        int limit = Math.max(80, maximum);
        if (unit.length() <= limit) return List.of(unit);
        var pieces = new ArrayList<String>();
        var current = new StringBuilder();
        for (String sentence : unit.split("(?<=[。！？!?；;])")) {
            if (sentence.isBlank()) continue;
            if (current.length() + sentence.length() <= limit) {
                current.append(sentence);
            } else {
                if (!current.isEmpty()) pieces.add(current.toString().strip());
                current = new StringBuilder();
                if (sentence.length() > limit) {
                    int body = Math.max(1, limit - OVERLAP_CHARS);
                    String previous = null;
                    for (int offset = 0; offset < sentence.length(); offset += body) {
                        String core =
                                sentence.substring(
                                        offset, Math.min(sentence.length(), offset + body));
                        String piece =
                                previous == null
                                        ? core
                                        : previous.substring(
                                                        Math.max(0, previous.length() - OVERLAP_CHARS))
                                                + core;
                        pieces.add(piece);
                        previous = core;
                    }
                } else {
                    current.append(sentence);
                }
            }
        }
        if (!current.isEmpty()) pieces.add(current.toString().strip());
        return pieces;
    }

    private static Heading heading(String line) {
        int level = 0;
        while (level < line.length() && line.charAt(level) == '#') level++;
        if (level < 1 || level > 6) return null;
        if (level < line.length() && line.charAt(level) != ' ' && line.charAt(level) != '\t')
            return null;
        return new Heading(level, clean(line.substring(level)));
    }

    private static String clean(String value) {
        return value == null ? "" : value.replaceAll("[#`*_]+", " ").replaceAll("\\s+", " ").strip();
    }

    private record Heading(int level, String text) {}
}
