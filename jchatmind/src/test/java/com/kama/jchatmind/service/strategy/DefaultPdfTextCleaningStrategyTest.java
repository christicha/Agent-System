package com.kama.jchatmind.service.strategy;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class DefaultPdfTextCleaningStrategyTest {

    private final DefaultPdfTextCleaningStrategy strategy = new DefaultPdfTextCleaningStrategy();

    @Test
    void removesPageNumberAndRepairsChineseLineBreaks() {
        String input = """
                这是一个被 PDF
                强制换行的中文句子。

                - 12 -

                Second   paragraph
                continues here.
                """;

        assertEquals(
                "这是一个被 PDF 强制换行的中文句子。\n\nSecond paragraph continues here.",
                strategy.clean(input)
        );
    }
}
