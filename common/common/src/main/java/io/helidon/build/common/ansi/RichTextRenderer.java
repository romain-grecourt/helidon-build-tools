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

/**
 * Renderer.
 */
public class RichTextRenderer {
    /**
     * Rich-text start token.
     */
    public static final String START_TOKEN = "$(";

    private static final int START_TOKEN_LEN = START_TOKEN.length();

    private final String text;
    private final int textLength;
    private final StringBuilder target;
    private final List<String[]> nestedStyles = new ArrayList<>();
    private int textStart;
    private int tokenStart;
    private int tokenEnd;

    /**
     * Create a new instance.
     *
     * @param text       text
     * @param tokenStart token start
     */
    protected RichTextRenderer(String text, int tokenStart) {
        this.text = text;
        this.textLength = text.length();
        this.target = new StringBuilder(textLength);
        this.tokenStart = tokenStart;
    }

    /**
     * Render text with this renderer.
     *
     * @return rendered text
     */
    public String render() {
        while (tokenStart >= 0) {
            if (textStart < tokenStart) {
                target.append(text, textStart, tokenStart);
            }
            if (!replaceNext(tokenStart)) {
                break;
            }
        }
        if (textStart < textLength) {
            target.append(text, textStart, textLength);
        }
        return target.toString();
    }

    /**
     * Apply styles to the target.
     *
     * @param styles style names
     * @return {@code true} if a recognized style was emitted
     */
    public boolean apply(String... styles) {
        return false;
    }

    /**
     * Reset the current styles and restore the remaining parent styles.
     *
     * @param remainingStyles remaining parent style names
     */
    public void reset(String... remainingStyles) {
        // no-op
    }

    /**
     * Append a character.
     *
     * @param c character to append
     */
    public void append(char c) {
        target.append(c);
    }

    /**
     * Append an integer.
     *
     * @param i integer to append
     */
    public void append(int i) {
        target.append(i);
    }

    /**
     * Append characters.
     *
     * @param value characters to append
     */
    public void append(CharSequence value) {
        target.append(value);
    }

    private boolean replaceNext(int currentTokenStart) {
        int stylesStart = currentTokenStart + START_TOKEN_LEN;
        int stylesEnd = text.indexOf(' ', stylesStart);
        if (stylesEnd < 0) {
            return false;
        }
        tokenEnd = tokenEnd(stylesEnd);
        if (tokenEnd < 0) {
            return false;
        }
        return replaceNext(stylesStart, stylesEnd);
    }

    private boolean replaceNext(int stylesStart, int stylesEnd) {
        int nextTokenStart = tokenStart(stylesEnd);
        boolean nested = nextTokenStart >= 0 && nextTokenStart < tokenEnd;
        int styledTextStart = stylesEnd + 1;
        int styledTextEnd = nested ? nextTokenStart : tokenEnd;
        String[] styles = text.substring(stylesStart, stylesEnd).split(",");
        boolean applied = apply(styles);
        target.append(text.substring(styledTextStart, styledTextEnd).replace("\\)", ")"));

        if (nested) {
            nestedStyles.add(styles);
            if (replaceNext(nextTokenStart)) {
                nestedStyles.remove(nestedStyles.size() - 1);
                tokenEnd = tokenEnd(textStart);
                if (tokenEnd < 0) {
                    reset(applied);
                    return false;
                }
                target.append(text, textStart, tokenEnd);
                nextTokenStart = tokenStart(tokenEnd);
            } else {
                nestedStyles.remove(nestedStyles.size() - 1);
                return false;
            }
        }
        tokenStart = nextTokenStart;
        textStart = tokenEnd + 1;
        reset(applied);
        return true;
    }

    private void reset(boolean applied) {
        if (applied) {
            reset(remainingStyles());
        }
    }

    private String[] remainingStyles() {
        int size = nestedStyles.stream().mapToInt(styles -> styles.length).sum();
        String[] result = new String[size];
        int offset = 0;
        for (String[] styles : nestedStyles) {
            System.arraycopy(styles, 0, result, offset, styles.length);
            offset += styles.length;
        }
        return result;
    }

    private int tokenStart(int stylesEnd) {
        return text.indexOf(START_TOKEN, stylesEnd + 1);
    }

    private int tokenEnd(int stylesEnd) {
        while (stylesEnd < textLength) {
            int currentTokenEnd = text.indexOf(')', stylesEnd);
            if (currentTokenEnd < 0) {
                break;
            } else if (text.charAt(currentTokenEnd - 1) != '\\') {
                return currentTokenEnd;
            } else {
                stylesEnd = currentTokenEnd + 1;
            }
        }
        return -1;
    }
}
