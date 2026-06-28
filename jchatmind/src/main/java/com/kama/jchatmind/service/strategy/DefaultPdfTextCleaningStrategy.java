package com.kama.jchatmind.service.strategy;

import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

@Component
public class DefaultPdfTextCleaningStrategy implements PdfTextCleaningStrategy {

    @Override
    public String clean(String text) {
        if (text == null || text.isBlank()) {
            return "";
        }

        String normalized = text
                .replace("\uFEFF", "")
                .replace("\u00A0", " ")
                .replace("\r\n", "\n")
                .replace('\r', '\n')
                .replaceAll("[\\t\\x0B\\f]+", " ")
                .replaceAll("(?m)^\\s*[-–—]?\\s*\\d+\\s*[-–—]?\\s*$", "")
                .replaceAll("[ ]{2,}", " ")
                .replaceAll("\\n{3,}", "\n\n");

        List<String> paragraphs = new ArrayList<>();
        for (String paragraph : normalized.split("\\n\\s*\\n")) {
            String cleaned = joinWrappedLines(paragraph);
            if (!cleaned.isBlank()) {
                paragraphs.add(cleaned);
            }
        }
        return String.join("\n\n", paragraphs).trim();
    }

    private String joinWrappedLines(String paragraph) {
        StringBuilder result = new StringBuilder();
        for (String rawLine : paragraph.split("\\n")) {
            String line = rawLine.trim();
            if (line.isEmpty()) {
                continue;
            }
            if (result.length() > 0 && needsSeparator(result, line)) {
                result.append(' ');
            }
            result.append(line);
        }
        return result.toString()
                .replaceAll("(?<=[\\p{IsHan}，。！？；：、“”‘’])\\s+(?=[\\p{IsHan}，。！？；：、“”‘’])", "")
                .trim();
    }

    private boolean needsSeparator(StringBuilder result, String nextLine) {
        char previous = result.charAt(result.length() - 1);
        char next = nextLine.charAt(0);
        return !(isHan(previous) && isHan(next))
                && previous != '-'
                && !Character.isWhitespace(previous);
    }

    private boolean isHan(char value) {
        return Character.UnicodeScript.of(value) == Character.UnicodeScript.HAN;
    }
}
