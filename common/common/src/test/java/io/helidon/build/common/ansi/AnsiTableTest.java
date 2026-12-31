/*
 * Copyright (c) 2026 Oracle and/or its affiliates.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.helidon.build.common.ansi;

import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.is;

/**
 * Tests {@link AnsiTable}.
 */
class AnsiTableTest {
    @Test
    void testLiteralCells() {
        var value = "100% $(red text) #{key}\\";
        var table = AnsiTable.<String>create()
                .column(row -> row)
                .column(row -> row, col -> col.styles("bold"));
        var markup = table.format(List.of(value));

        assertThat(Ansi.isStyled(markup), is(false));
        assertThat(Ansi.plain().render(markup), is(value + "  " + value));
        assertThat(Ansi.ansi().render(markup), is(value + "  \033[1m" + value + "\033[m"));
    }

    @Test
    void testMarkupAndSharedWidth() {
        var first = Map.of("--project $(italic PATH)", "Project directory");
        var second = new LinkedHashMap<String, String>();
        second.put("--output-props-file", "Output properties");
        second.put("--help", "Show help");
        var table = AnsiTable.<Map.Entry<String, String>>create()
                .indent(2)
                .separator("    ")
                .column(Map.Entry::getKey, AnsiTable.Column::markup)
                .column(Map.Entry::getValue);

        assertThat(table.sizeFrom(first.entrySet()).columnWidth(0), is(14));
        var literal = AnsiTable.<String>create().column(row -> row);
        assertThat(literal.sizeFrom(first.keySet()).columnWidth(0), is(24));
        assertThat(table.sizeFrom(first.entrySet(), second.entrySet()).columnWidth(0), is(19));
        assertThat(Ansi.ansi().render(table.format(first.entrySet())),
                is("  --project \033[3mPATH\033[m         Project directory"));
        assertThat(Ansi.plain().render(table.format(second.entrySet())),
                is(String.format("  --output-props-file    Output properties%n  --help                 Show help")));
    }

    @Test
    void testNumberedRowsWithOptionalLabels() {
        Iterator<String> values = List.of("a", "longest", "short", "a").iterator();
        var table = AnsiTable.<String>create()
                .separator(" | ")
                .column((number, row) -> String.format("%d. %s", number, row), col -> col.styles("blue"))
                .column(row -> "a".equals(row) ? null : "label");

        assertThat(Ansi.plain().render(table.format(() -> values)),
                is(String.format("1. a%n2. longest | label%n3. short   | label%n4. a")));
        assertThat(table.format(List.of()), is(""));
    }
}
