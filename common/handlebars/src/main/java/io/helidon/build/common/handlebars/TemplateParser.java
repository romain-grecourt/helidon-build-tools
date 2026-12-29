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

package io.helidon.build.common.handlebars;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import io.helidon.build.common.handlebars.TemplatePart.BlockKind;

final class TemplateParser {
    private static final Pattern WORD = Pattern.compile("\"(?:[^\"\\\\]|\\\\.)*\"|'(?:[^'\\\\]|\\\\.)*'|[^\\s\"']+");

    private final String source;
    private final String name;
    private final boolean mustache;
    private final Deque<Frame> frames = new ArrayDeque<>();

    private TemplateParser(String source, String name, boolean mustache) {
        this.source = source;
        this.name = name;
        this.mustache = mustache;
        frames.push(new Frame(null, null, null, -1, -1));
    }

    static List<TemplatePart> parse(String source, String name, boolean mustache) {
        return new TemplateParser(source, name, mustache).parse();
    }

    private List<TemplatePart> parse() {
        int textStart = 0;
        int start;
        while ((start = source.indexOf("{{", textStart)) >= 0) {
            Tag tag = tag(start);
            Frame frame = frames.peek();
            boolean alternate = tag.kind == TagKind.VALUE && tag.expression.equals("else") && frame.acceptsElse();
            int startOfLine = source.lastIndexOf('\n', start - 1) + 1;
            int afterLine = mustache ? endOfStandaloneLine(tag.end) : -1;
            boolean standalone = (tag.kind.standalone || alternate)
                    && afterLine >= 0
                    && horizontalSpace(startOfLine, start);
            int textEnd = standalone ? startOfLine : start;
            if (tag.trimLeft) {
                while (textEnd > textStart && Character.isWhitespace(source.charAt(textEnd - 1))) {
                    textEnd--;
                }
            }
            appendText(frame, textStart, textEnd);
            textStart = standalone ? afterLine : tag.end;
            if (tag.trimRight) {
                while (textStart < source.length() && Character.isWhitespace(source.charAt(textStart))) {
                    textStart++;
                }
            }

            if (alternate) {
                if (frame.inElse) {
                    throw error(start, "Duplicate else");
                }
                frame.inElse = true;
            } else {
                switch (tag.kind) {
                    case OPEN:
                    case INVERTED:
                        open(tag);
                        break;
                    case CLOSE:
                        close(tag);
                        if (frame.multilineSection(tag.start) && afterLine >= 0 && textStart == tag.end) {
                            textStart = afterLine;
                        }
                        break;
                    case PARTIAL:
                        addPartial(frame, tag, standalone && !tag.trimLeft ? source.substring(startOfLine, start) : "");
                        break;
                    case VALUE:
                    case RAW:
                        List<String> words = words(tag);
                        boolean escape = tag.kind == TagKind.VALUE;
                        frame.add(new TemplatePart.Value(words.get(0), words.subList(1, words.size()), escape));
                        break;
                    case COMMENT:
                        break;
                    default:
                        throw new IllegalStateException("Unexpected tag " + tag.kind);
                }
            }
        }
        Frame frame = frames.peek();
        if (frames.size() != 1) {
            throw error(frame.opening, "Unclosed block " + frame.name);
        }
        appendText(frame, textStart, source.length());
        return List.copyOf(frame.body);
    }

    private Tag tag(int start) {
        int begin = start + 2;
        boolean trimLeft = !mustache && at(begin, '~');
        if (trimLeft) {
            begin++;
        }
        boolean triple = at(begin, '{');
        if (triple) {
            begin++;
            if (!mustache && at(begin, '~')) {
                trimLeft = true;
                begin++;
            }
        }

        if (!mustache && source.startsWith("!--", begin)) {
            return longComment(start, begin, trimLeft);
        }

        String endToken = triple ? "}}}" : "}}";
        int end = mustache || at(begin, '!') ? source.indexOf(endToken, begin) : endOfTag(begin, endToken);
        if (end < 0) {
            throw error(start, "Unclosed template tag");
        }
        boolean trimRight = !mustache && end > begin && source.charAt(end - 1) == '~';
        String expression = source.substring(begin, trimRight ? end - 1 : end).strip();
        int endOffset = end + endToken.length();
        if (expression.isEmpty()) {
            throw error(start, "Empty template tag");
        }
        if (triple) {
            return new Tag(TagKind.RAW, expression, start, endOffset, trimLeft, trimRight);
        }

        TagKind kind;
        switch (expression.charAt(0)) {
            case '#':
                kind = TagKind.OPEN;
                break;
            case '^':
                kind = TagKind.INVERTED;
                break;
            case '/':
                kind = TagKind.CLOSE;
                break;
            case '>':
                kind = TagKind.PARTIAL;
                break;
            case '!':
                kind = TagKind.COMMENT;
                break;
            case '&':
                kind = TagKind.RAW;
                break;
            case '=':
                throw error(start, "Changing delimiters is unsupported");
            default:
                return new Tag(TagKind.VALUE, expression, start, endOffset, trimLeft, trimRight);
        }
        return new Tag(kind, expression.substring(1).strip(), start, endOffset, trimLeft, trimRight);
    }

    private Tag longComment(int start, int begin, boolean trimLeft) {
        int end = source.indexOf("--", begin + 3);
        while (end >= 0) {
            if (source.startsWith("--}}", end)) {
                return new Tag(TagKind.COMMENT, "", start, end + 4, trimLeft, false);
            }
            if (source.startsWith("--~}}", end)) {
                return new Tag(TagKind.COMMENT, "", start, end + 5, trimLeft, true);
            }
            end = source.indexOf("--", end + 1);
        }
        throw error(start, "Unclosed template comment");
    }

    private int endOfTag(int offset, String endToken) {
        char quote = 0;
        for (int i = offset; i < source.length(); i++) {
            char c = source.charAt(i);
            if (quote != 0) {
                if (c == '\\') {
                    i++;
                } else if (c == quote) {
                    quote = 0;
                }
            } else if (c == '\'' || c == '"') {
                quote = c;
            } else if (source.startsWith(endToken, i)) {
                return i;
            }
        }
        return -1;
    }

    private void open(Tag tag) {
        List<String> tokens = words(tag);
        String name = tokens.get(0);
        BlockKind kind;
        String argument;
        if (tokens.size() == 1) {
            kind = tag.kind == TagKind.INVERTED ? BlockKind.INVERTED : BlockKind.SECTION;
            argument = name;
        } else {
            if (tag.kind == TagKind.INVERTED || tokens.size() != 2) {
                throw error(tag.start, "Invalid block " + tag.expression);
            }
            switch (name) {
                case "if":
                    kind = BlockKind.IF;
                    break;
                case "unless":
                    kind = BlockKind.UNLESS;
                    break;
                case "each":
                    kind = BlockKind.EACH;
                    break;
                default:
                    throw error(tag.start, "Unsupported block helper " + name);
            }
            argument = tokens.get(1);
        }

        boolean section = mustache && (kind == BlockKind.SECTION || kind == BlockKind.INVERTED);
        int newline = section ? source.indexOf('\n', tag.end) : -1;
        frames.push(new Frame(kind, name, argument, tag.start, newline));
    }

    private void close(Tag tag) {
        Frame frame = frames.peek();
        if (frame.name == null || !frame.name.equals(tag.expression)) {
            throw error(tag.start, "Unexpected closing tag " + tag.expression);
        }
        frames.pop();
        var block = new TemplatePart.Block(frame.kind, frame.argument, List.copyOf(frame.body), List.copyOf(frame.inverse));
        frames.peek().add(block);
    }

    private void addPartial(Frame frame, Tag tag, String indentation) {
        List<String> tokens = words(tag);
        if (tokens.size() > 2) {
            throw error(tag.start, "Invalid partial " + tag.expression);
        }
        frame.add(new TemplatePart.Partial(tokens.get(0), tokens.size() == 1 ? null : tokens.get(1), indentation));
    }

    private void appendText(Frame frame, int from, int to) {
        int firstBreak = frame.firstBreak;
        if (firstBreak >= 0) {
            if (firstBreak < from || !horizontalSpace(from, Math.min(to, firstBreak))) {
                frame.firstBreak = -1;
            } else if (firstBreak < to) {
                // Legacy sections suppress the first line break when their first line contains only tags and spaces.
                int end = firstBreak > from && source.charAt(firstBreak - 1) == '\r' ? firstBreak - 1 : firstBreak;
                text(frame, from, end);
                from = firstBreak + 1;
                frame.firstBreak = -1;
            }
        }
        text(frame, from, to);
    }

    private void text(Frame frame, int from, int to) {
        if (from < to) {
            frame.add(new TemplatePart.Text(source.substring(from, to)));
        }
    }

    private int endOfStandaloneLine(int from) {
        int offset = from;
        while (offset < source.length() && horizontalSpace(source.charAt(offset))) {
            offset++;
        }
        if (offset == source.length()) {
            return offset;
        }
        return source.charAt(offset) == '\n' ? offset + 1 : -1;
    }

    private boolean horizontalSpace(int from, int to) {
        for (int i = from; i < to; i++) {
            if (!horizontalSpace(source.charAt(i))) {
                return false;
            }
        }
        return true;
    }

    private static boolean horizontalSpace(char c) {
        return c == ' ' || c == '\t' || c == '\r';
    }

    private boolean at(int offset, char c) {
        return offset < source.length() && source.charAt(offset) == c;
    }

    private List<String> words(Tag tag) {
        if (tag.expression.isEmpty()) {
            throw error(tag.start, "Empty template expression");
        }
        if (mustache) {
            return List.of(tag.expression);
        }
        Matcher matcher = WORD.matcher(tag.expression);
        List<String> words = new ArrayList<>();
        int end = 0;
        while (matcher.find()) {
            if (end != 0 && matcher.start() == end || !tag.expression.substring(end, matcher.start()).isBlank()) {
                throw error(tag.start, "Invalid expression " + tag.expression);
            }
            words.add(matcher.group());
            end = matcher.end();
        }
        if (words.isEmpty() || end != tag.expression.length()) {
            throw error(tag.start, "Invalid expression " + tag.expression);
        }
        return List.copyOf(words);
    }

    private TemplateException error(int offset, String message) {
        int line = 1;
        for (int i = 0; i < offset; i++) {
            if (source.charAt(i) == '\n') {
                line++;
            }
        }
        return new TemplateException(name + ":" + line + ": " + message);
    }

    private enum TagKind {
        VALUE(false),
        RAW(false),
        OPEN(true),
        INVERTED(true),
        CLOSE(true),
        PARTIAL(true),
        COMMENT(true);

        private final boolean standalone;

        TagKind(boolean standalone) {
            this.standalone = standalone;
        }
    }

    private static final class Tag {
        private final TagKind kind;
        private final String expression;
        private final int start;
        private final int end;
        private final boolean trimLeft;
        private final boolean trimRight;

        private Tag(TagKind kind, String expression, int start, int end, boolean trimLeft, boolean trimRight) {
            this.kind = kind;
            this.expression = expression;
            this.start = start;
            this.end = end;
            this.trimLeft = trimLeft;
            this.trimRight = trimRight;
        }
    }

    private final class Frame {
        private final BlockKind kind;
        private final String name;
        private final String argument;
        private final int opening;
        private final List<TemplatePart> body = new ArrayList<>();
        private final List<TemplatePart> inverse = new ArrayList<>();
        private int firstBreak;
        private boolean inElse;

        private Frame(BlockKind kind, String name, String argument, int opening, int firstBreak) {
            this.kind = kind;
            this.name = name;
            this.argument = argument;
            this.opening = opening;
            this.firstBreak = firstBreak;
        }

        private boolean acceptsElse() {
            return kind == BlockKind.IF || kind == BlockKind.UNLESS || kind == BlockKind.EACH;
        }

        private void add(TemplatePart part) {
            (inElse ? inverse : body).add(part);
        }

        private boolean multilineSection(int close) {
            if (kind != BlockKind.SECTION && kind != BlockKind.INVERTED) {
                return false;
            }
            int lineStart = source.lastIndexOf('\n', opening - 1) + 1;
            int endOfLine = source.indexOf('\n', opening);
            return endOfLine >= 0 && endOfLine < close && horizontalSpace(lineStart, opening);
        }
    }
}
