/*
 * Copyright (c) 2021, 2026 Oracle and/or its affiliates.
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

/**
 * ANSI escape-sequence utilities.
 */
public final class AnsiEscapes {

    static final char ESC = '\033';
    static final char CSI = '[';
    static final char CMD = ']';
    static final char BEL = 7;
    static final char ST = '\\';
    static final char CHARSET_0 = '(';
    static final char CHARSET_1 = ')';
    static final String ANSI_ESCAPE_BEGIN = "" + ESC + CSI;

    private AnsiEscapes() {
    }

    /**
     * Strip ANSI escape sequences from text.
     *
     * @param input text to strip
     * @return stripped text
     */
    public static String strip(String input) {
        State state = State.ESC1;
        StringBuilder target = new StringBuilder();
        char[] buffer = new char[1024];
        int pos = 0;
        int index;
        for (index = 0; index < input.length(); index++) {
            char c = input.charAt(index);
            switch (state) {
                case ESC1:
                    if (c == ESC) {
                        buffer[pos++] = c;
                        state = State.ESC2;
                    } else {
                        target.append(c);
                    }
                    break;
                case ESC2:
                    buffer[pos++] = c;
                    if (c == CSI) {
                        state = State.NEXT_ARG;
                    } else if (c == CMD) {
                        state = State.CMD;
                    } else if (c == CHARSET_0 || c == CHARSET_1) {
                        state = State.CHARSET;
                    } else {
                        target.append(buffer, 0, pos);
                        pos = 0;
                        state = State.ESC1;
                    }
                    break;
                case NEXT_ARG:
                    buffer[pos++] = c;
                    if ('"' == c) {
                        state = State.STR_ARG_END;
                    } else if ('0' <= c && c <= '9') {
                        state = State.INT_ARG_END;
                    } else if (c != ';' && c != '?' && c != '=') {
                        pos = 0;
                        state = State.ESC1;
                    }
                    break;
                case INT_ARG_END:
                    buffer[pos++] = c;
                    if (!('0' <= c && c <= '9')) {
                        if (c == ';') {
                            state = State.NEXT_ARG;
                        } else {
                            pos = 0;
                            state = State.ESC1;
                        }
                    }
                    break;
                case STR_ARG_END:
                    buffer[pos++] = c;
                    if ('"' != c) {
                        if (c == ';') {
                            state = State.NEXT_ARG;
                        } else {
                            pos = 0;
                            state = State.ESC1;
                        }
                    }
                    break;
                case CMD:
                    buffer[pos++] = c;
                    if ('0' <= c && c <= '9') {
                        state = State.CMD_END;
                    } else {
                        target.append(buffer, 0, pos);
                        pos = 0;
                        state = State.ESC1;
                    }
                    break;
                case CMD_END:
                    buffer[pos++] = c;
                    if (';' == c) {
                        state = State.CMD_PARAM;
                    } else if (!('0' <= c && c <= '9')) {
                        target.append(buffer, 0, pos);
                        pos = 0;
                        state = State.ESC1;
                    }
                    break;
                case CMD_PARAM:
                    buffer[pos++] = c;
                    if (BEL == c) {
                        pos = 0;
                        state = State.ESC1;
                    } else if (ESC == c) {
                        state = State.ST;
                    }
                    break;
                case ST:
                    buffer[pos++] = c;
                    if (ST == c) {
                        pos = 0;
                        state = State.ESC1;
                    } else {
                        state = State.CMD_PARAM;
                    }
                    break;
                case CHARSET:
                    pos = 0;
                    state = State.ESC1;
                    break;
                default:
                    break;
            }
            if (pos >= buffer.length) {
                target.append(buffer, 0, pos);
                pos = 0;
                state = State.ESC1;
            }
        }
        return target.toString();
    }

    private enum State {
        ESC1,
        ESC2,
        NEXT_ARG,
        STR_ARG_END,
        INT_ARG_END,
        CMD,
        CMD_END,
        CMD_PARAM,
        ST,
        CHARSET
    }
}
