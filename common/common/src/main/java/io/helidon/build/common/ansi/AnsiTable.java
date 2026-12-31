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

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.StringJoiner;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.function.UnaryOperator;

/**
 * Prepares ANSI table markup from a reusable column layout.
 * Column accessors may return {@code null} for absent cells, including trailing cells to omit in an unboxed row.
 *
 * @param <T> row type
 */
public final class AnsiTable<T> {
    private final List<Column<T>> columns = new ArrayList<>();
    private String indent = "";
    private String separator = "  ";
    private boolean boxed;
    private int[] measuredWidths = new int[0];

    private AnsiTable() {
    }

    /**
     * Create a table layout.
     *
     * @param <T> row type
     * @return table layout
     */
    public static <T> AnsiTable<T> create() {
        return new AnsiTable<>();
    }

    /**
     * Indent every line by the given number of spaces.
     *
     * @param spaces number of spaces
     * @return this layout
     */
    public AnsiTable<T> indent(int spaces) {
        indent = " ".repeat(spaces);
        return this;
    }

    /**
     * Set the separator between columns of an unboxed table.
     *
     * @param separator column separator
     * @return this layout
     */
    public AnsiTable<T> separator(String separator) {
        this.separator = Objects.requireNonNull(separator);
        return this;
    }

    /**
     * Draw a frame, column dividers, and a rule below the headings.
     *
     * @return this layout
     */
    public AnsiTable<T> boxed() {
        boxed = true;
        return this;
    }

    /**
     * Add a column with no heading.
     *
     * @param value cell text accessor
     * @return this layout
     */
    public AnsiTable<T> column(Function<? super T, String> value) {
        return column(value, UnaryOperator.identity());
    }

    /**
     * Add a configured column with no heading.
     *
     * @param value cell text accessor
     * @param config column configuration
     * @return this layout
     */
    public AnsiTable<T> column(Function<? super T, String> value, UnaryOperator<Column<T>> config) {
        Objects.requireNonNull(value);
        return column((number, row) -> value.apply(row), config);
    }

    /**
     * Add a column with a heading.
     *
     * @param heading column heading
     * @param value cell text accessor
     * @return this layout
     */
    public AnsiTable<T> column(String heading, Function<? super T, String> value) {
        return column(heading, value, UnaryOperator.identity());
    }

    /**
     * Add a configured column with a heading.
     *
     * @param heading column heading
     * @param value cell text accessor
     * @param config column configuration
     * @return this layout
     */
    public AnsiTable<T> column(String heading, Function<? super T, String> value, UnaryOperator<Column<T>> config) {
        Objects.requireNonNull(heading);
        Objects.requireNonNull(value);
        return column(heading, (number, row) -> value.apply(row), config);
    }

    /**
     * Add a configured column whose accessor receives the one-based row number.
     *
     * @param value cell text accessor
     * @param config column configuration
     * @return this layout
     */
    public AnsiTable<T> column(BiFunction<Integer, ? super T, String> value, UnaryOperator<Column<T>> config) {
        return column(null, value, config);
    }

    /**
     * Size the columns from the supplied row groups. Subsequent calls to {@link #format(Iterable)}
     * use these column widths as minimums. Each group starts at row number one.
     *
     * @param groups groups of rows to measure
     * @return this layout
     */
    @SafeVarargs
    public final AnsiTable<T> sizeFrom(Iterable<? extends T>... groups) {
        int[] widths = new int[columns.size()];
        for (int index = 0; index < columns.size(); index++) {
            widths[index] = columns.get(index).minimumWidth();
        }
        for (Iterable<? extends T> group : groups) {
            int number = 0;
            for (T row : group) {
                number++;
                for (int index = 0; index < columns.size(); index++) {
                    Column<T> column = columns.get(index);
                    String value = column.value.apply(number, row);
                    widths[index] = Math.max(widths[index], column.width(value));
                }
            }
        }
        measuredWidths = widths;
        return this;
    }

    /**
     * Get a column's measured width, including its heading and configured minimum.
     *
     * @param index zero-based column index
     * @return column width before spacing is added
     */
    public int columnWidth(int index) {
        int minimum = columns.get(index).minimumWidth();
        return index < measuredWidths.length ? Math.max(minimum, measuredWidths[index]) : minimum;
    }

    /**
     * Format rows as ANSI markup separated by platform line separators.
     * Null values leave cells empty. An unboxed row ends at its last present value.
     *
     * @param rows rows to format
     * @return table markup
     */
    public String format(Iterable<? extends T> rows) {
        Objects.requireNonNull(rows);
        if (columns.isEmpty()) {
            return "";
        }
        int[] widths = new int[columns.size()];
        for (int index = 0; index < columns.size(); index++) {
            widths[index] = columnWidth(index);
        }

        List<Cell[]> body = new ArrayList<>();
        int number = 0;
        for (T row : rows) {
            number++;
            Cell[] cells = new Cell[columns.size()];
            for (int index = 0; index < columns.size(); index++) {
                Column<T> column = columns.get(index);
                String value = column.value.apply(number, row);
                if (value != null) {
                    int width = column.width(value);
                    widths[index] = Math.max(widths[index], width);
                    String text = column.markup ? value : span(value, column.styles.apply(row));
                    cells[index] = new Cell(text, width);
                }
            }
            body.add(cells);
        }

        Cell[] headings = new Cell[columns.size()];
        boolean hasHeadings = false;
        for (int index = 0; index < columns.size(); index++) {
            String heading = columns.get(index).heading;
            if (heading != null) {
                headings[index] = new Cell(span(heading, List.of()), heading.length());
                hasHeadings = true;
            }
        }
        if (body.isEmpty() && !hasHeadings) {
            return "";
        }

        StringJoiner table = new StringJoiner(System.lineSeparator());
        if (boxed) {
            table.add(border(widths, "┌", "┬", "┐"));
        }
        if (hasHeadings) {
            table.add(formatRow(headings, widths, true));
            if (boxed && !body.isEmpty()) {
                table.add(border(widths, "├", "┼", "┤"));
            }
        }
        for (Cell[] cells : body) {
            table.add(formatRow(cells, widths, false));
        }
        if (boxed) {
            table.add(border(widths, "└", "┴", "┘"));
        }
        return table.toString();
    }

    private static String span(String value, List<String> styles) {
        String names = styles.isEmpty() ? "none" : String.join(",", styles);
        return "$(" + names + " " + Ansi.escape(value) + ")";
    }

    private AnsiTable<T> column(String heading, BiFunction<Integer, ? super T, String> value, UnaryOperator<Column<T>> config) {
        Objects.requireNonNull(config);
        Column<T> column = new Column<>(heading, Objects.requireNonNull(value));
        columns.add(Objects.requireNonNull(config.apply(column)));
        return this;
    }

    private String formatRow(Cell[] cells, int[] widths, boolean heading) {
        int count = cells.length;
        if (!boxed) {
            while (count > 0 && cells[count - 1] == null) {
                count--;
            }
            if (count == 0) {
                return "";
            }
        }

        StringBuilder row = new StringBuilder(indent);
        if (boxed) {
            row.append("│ ");
        }
        for (int index = 0; index < count; index++) {
            if (index > 0) {
                row.append(boxed ? " │ " : separator);
            }
            Cell cell = cells[index];
            int padding = widths[index] - (cell == null ? 0 : cell.width);
            Column<T> column = columns.get(index);
            int leading = 0;
            if (heading && column.centerHeading) {
                leading = padding / 2;
            } else if (!heading && column.rightAligned) {
                leading = padding;
            }
            row.append(" ".repeat(leading));
            if (cell != null) {
                row.append(cell.text);
            }
            if (boxed || index < count - 1) {
                row.append(" ".repeat(padding - leading));
            }
        }
        if (boxed) {
            row.append(" │");
        }
        return row.toString();
    }

    private String border(int[] widths, String left, String divider, String right) {
        StringJoiner line = new StringJoiner(divider, indent + left, right);
        for (int width : widths) {
            line.add("─".repeat(width + 2));
        }
        return line.toString();
    }

    /**
     * Settings for a table column.
     *
     * @param <T> row type
     */
    public static final class Column<T> {
        private final String heading;
        private final BiFunction<Integer, ? super T, String> value;
        private Function<? super T, ? extends List<String>> styles = row -> List.of();
        private int minWidth;
        private boolean markup;
        private boolean rightAligned;
        private boolean centerHeading;

        private Column(String heading, BiFunction<Integer, ? super T, String> value) {
            this.heading = heading;
            this.value = value;
        }

        /**
         * Accept authored ANSI markup as cell text.
         *
         * @return this column
         */
        public Column<T> markup() {
            markup = true;
            return this;
        }

        /**
         * Apply fixed ANSI styles to literal cells.
         *
         * @param styles ANSI style names
         * @return this column
         */
        public Column<T> styles(String... styles) {
            List<String> names = List.of(styles);
            return styles(row -> names);
        }

        /**
         * Apply row-dependent ANSI styles to literal cells.
         *
         * @param styles ANSI style names for a row
         * @return this column
         */
        public Column<T> styles(Function<? super T, ? extends List<String>> styles) {
            this.styles = Objects.requireNonNull(styles);
            return this;
        }

        /**
         * Set the minimum content width.
         *
         * @param width minimum width
         * @return this column
         */
        public Column<T> minWidth(int width) {
            if (width < 0) {
                throw new IllegalArgumentException("Negative column width: " + width);
            }
            minWidth = width;
            return this;
        }

        /**
         * Right-align the cells.
         *
         * @return this column
         */
        public Column<T> alignRight() {
            rightAligned = true;
            return this;
        }

        /**
         * Center the heading.
         *
         * @return this column
         */
        public Column<T> headAlignCenter() {
            centerHeading = true;
            return this;
        }

        private int minimumWidth() {
            return Math.max(minWidth, heading == null ? 0 : heading.length());
        }

        private int width(String text) {
            if (text == null) {
                return 0;
            }
            return (markup ? Ansi.plain().render(text) : text).length();
        }
    }

    private static final class Cell {
        private final String text;
        private final int width;

        private Cell(String text, int width) {
            this.text = text;
            this.width = width;
        }
    }
}
