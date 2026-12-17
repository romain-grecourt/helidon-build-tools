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
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

final class AnsiRenderer {

    static final Ansi ANSI = AnsiRenderer::renderAnsi;
    static final Ansi PLAIN = AnsiRenderer::renderPlain;

    private static final String START_TOKEN = "$(";
    private static final int START_TOKEN_LEN = START_TOKEN.length();
    private static final int[] NONE = new int[0];
    private static final Map<String, int[]> STYLES = stylesByName();

    private final String text;
    private final int textLength;
    private final boolean emitAnsi;
    private final StringBuilder target;
    private final List<String[]> nestedStyles = new ArrayList<>();
    private int textStart;
    private int tokenStart;
    private int tokenEnd;

    AnsiRenderer() {
        this("", -1, true);
    }

    private AnsiRenderer(String text, int tokenStart, boolean emitAnsi) {
        this.text = text;
        this.textLength = text.length();
        this.emitAnsi = emitAnsi;
        this.target = new StringBuilder(textLength);
        this.tokenStart = tokenStart;
    }

    static int[] compose(String... names) {
        int[][] styles = new int[names.length][];
        for (int i = 0; i < names.length; i++) {
            styles[i] = STYLES.getOrDefault(names[i], NONE);
        }
        return combine(styles);
    }

    static int[] combine(int[]... styles) {
        int size = 0;
        for (int[] style : styles) {
            size += style.length;
        }
        if (size == 0) {
            return NONE;
        }
        int[] codes = new int[size];
        int offset = 0;
        for (int[] style : styles) {
            System.arraycopy(style, 0, codes, offset, style.length);
            offset += style.length;
        }
        return codes;
    }

    String render() {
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

    void append(CharSequence value) {
        target.append(value);
    }

    void reset() {
        reset(NONE);
    }

    boolean append(int... codes) {
        if (codes.length == 0) {
            return false;
        }
        target.append(AnsiEscapes.ESC);
        target.append(AnsiEscapes.CSI);
        if (codes.length != 1 || codes[0] != 0) {
            append(codes, false);
        }
        target.append('m');
        return true;
    }

    private static String renderAnsi(String text) {
        return render(text, true);
    }

    private static String renderPlain(String text) {
        return render(text, false);
    }

    private static String render(String text, boolean emitAnsi) {
        int tokenStart = text.indexOf(START_TOKEN);
        return tokenStart < 0 ? text : new AnsiRenderer(text, tokenStart, emitAnsi).render();
    }

    private static Map<String, int[]> stylesByName() {
        Map<String, int[]> styles = new LinkedHashMap<>();
        styles.put("none", NONE);
        styles.put("bg_none", NONE);

        addColorStyles(styles, "red", "RED", 31, 91, 41, 101);
        addColorStyles(styles, "yellow", "YELLOW", 33, 93, 43, 103);
        addColorStyles(styles, "green", "GREEN", 32, 92, 42, 102);
        addColorStyles(styles, "cyan", "CYAN", 36, 96, 46, 106);
        addColorStyles(styles, "blue", "BLUE", 34, 94, 44, 104);
        addColorStyles(styles, "magenta", "MAGENTA", 35, 95, 45, 105);
        addColorStyles(styles, "white", "WHITE", 37, 97, 47, 107);
        addColorStyles(styles, "black", "BLACK", 30, 90, 40, 100);
        addColorStyles(styles, "default", "DEFAULT", 39, 99, 49, 109);
        addColorStyles(styles, "negative", "NEGATIVE", 7, 7, 7, 7);

        styles.put("bold", new int[] {1});
        styles.put("BOLD", new int[] {1});
        styles.put("italic", new int[] {3});
        styles.put("*bold*", new int[] {1, 3});
        styles.put("_bold_", new int[] {1, 3});
        styles.put("*BOLD*", new int[] {1, 3});
        styles.put("_BOLD_", new int[] {1, 3});
        styles.put("**italic**", new int[] {1, 3});
        styles.put("__italic__", new int[] {1, 3});
        styles.put("ITALIC", new int[] {1, 3});
        styles.put("plain", new int[] {0});
        styles.put("faint", new int[] {2});
        styles.put("underline", new int[] {4});
        styles.put("strikethrough", new int[] {9});
        styles.put("blink", new int[] {5});
        styles.put("conceal", new int[] {8});
        return Collections.unmodifiableMap(styles);
    }

    private static void addColorStyles(Map<String, int[]> styles,
                                       String lowerName,
                                       String upperName,
                                       int basicCode,
                                       int brightCode,
                                       int backgroundCode,
                                       int brightBackgroundCode) {
        int[] basic = new int[] {basicCode};
        int[] bright = new int[] {brightCode};
        int[] bold = new int[] {1, basicCode};
        int[] italic = new int[] {3, basicCode};
        int[] italicBold = new int[] {1, 3, basicCode};
        int[] boldBright = new int[] {1, brightCode};
        int[] italicBright = new int[] {brightCode, 3};
        int[] italicBoldBright = new int[] {1, 3, brightCode};

        styles.put(lowerName, basic);
        styles.put("*" + lowerName + "*", italic);
        styles.put("_" + lowerName + "_", italic);
        styles.put("**" + lowerName + "**", bold);
        styles.put("__" + lowerName + "__", bold);
        styles.put(upperName, bold);
        styles.put("**_" + lowerName + "_**", italicBold);
        styles.put("__*" + lowerName + "*__", italicBold);
        styles.put("_" + upperName + "_", italicBold);
        styles.put("*" + upperName + "*", italicBold);
        styles.put(lowerName + "!", bright);
        styles.put("*" + lowerName + "*!", italicBright);
        styles.put("_" + lowerName + "_!", italicBright);
        styles.put("**" + lowerName + "**!", boldBright);
        styles.put("__" + lowerName + "__!", boldBright);
        styles.put(upperName + "!", boldBright);
        styles.put("**_" + lowerName + "_**!", italicBoldBright);
        styles.put("__*" + lowerName + "*__!", italicBoldBright);
        styles.put("_" + upperName + "_!", italicBoldBright);
        styles.put("*" + upperName + "*!", italicBoldBright);
        styles.put("bg_" + lowerName, new int[] {backgroundCode});
        styles.put("bg_" + lowerName + "!", new int[] {brightBackgroundCode});
    }

    private void reset(int... codes) {
        target.append(AnsiEscapes.ESC);
        target.append(AnsiEscapes.CSI);
        if (codes.length > 0) {
            target.append(0);
            append(codes, true);
        }
        target.append('m');
    }

    private void append(int[] codes, boolean separator) {
        for (int code : codes) {
            if (separator) {
                target.append(';');
            }
            target.append(code);
            separator = true;
        }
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
        boolean applied = emitAnsi && append(compose(styles));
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
            reset(compose(remainingStyles()));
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
