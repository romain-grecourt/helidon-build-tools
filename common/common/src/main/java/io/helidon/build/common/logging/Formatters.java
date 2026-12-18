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
package io.helidon.build.common.logging;

import java.io.PrintWriter;
import java.io.StringWriter;

import io.helidon.build.common.ansi.Ansi;
import io.helidon.build.common.logging.Logger.Formatter;
import io.helidon.build.common.logging.Logger.Level;

import static io.helidon.build.common.ansi.AnsiStyle.BoldYellow;
import static io.helidon.build.common.ansi.AnsiStyle.Italic;
import static io.helidon.build.common.ansi.AnsiStyle.ItalicRed;
import static io.helidon.build.common.ansi.AnsiStyle.Red;

final class Formatters {
    static final Formatter ANSI = Formatters::formatAnsi;
    static final Formatter PLAIN = Formatters::formatPlain;
    static final Formatter GLOBAL = Formatters::formatGlobal;

    private static final String EOL = System.lineSeparator();

    private Formatters() {
    }

    private static String formatGlobal(Level level, Throwable thrown, String message, Object... args) {
        return Formatter.current().format(level, thrown, message, args);
    }

    private static String formatAnsi(Level level, Throwable thrown, String message, Object... args) {
        String rendered = renderMessage(Ansi.ansi(), message, args);
        String trace = trace(level, thrown);
        String entry;
        if (trace != null) {
            entry = Italic.apply(rendered.isEmpty() ? trace : rendered + EOL + trace);
        } else if (level == Level.DEBUG) {
            entry = Italic.apply(rendered);
        } else if (level == Level.ERROR) {
            entry = ItalicRed.apply(rendered);
        } else {
            entry = rendered;
        }
        switch (level) {
            case WARN:
                return BoldYellow.apply("warning: ") + entry;
            case ERROR:
                return Red.apply("error: ") + entry;
            default:
                return entry;
        }
    }

    private static String formatPlain(Level level, Throwable thrown, String message, Object... args) {
        String rendered = renderMessage(Ansi.plain(), message, args);
        String trace = trace(level, thrown);
        String entry = trace == null ? rendered : rendered.isEmpty() ? trace : rendered + EOL + trace;
        switch (level) {
            case WARN:
                return "WARNING: " + entry;
            case ERROR:
                return "ERROR: " + entry;
            default:
                return entry;
        }
    }

    private static String renderMessage(Ansi renderer, String message, Object[] args) {
        if (args != null && args.length > 0) {
            message = String.format(message, args);
        }
        return renderer.render(message);
    }

    private static String trace(Level level, Throwable thrown) {
        if (thrown != null) {
            if (level == Level.DEBUG) {
                StringWriter sw = new StringWriter();
                try (PrintWriter pw = new PrintWriter(sw)) {
                    thrown.printStackTrace(pw);
                    return sw.toString();
                } catch (Exception ignored) {
                }
            } else if (level == Level.VERBOSE) {
                return thrown.toString();
            }
        }
        return null;
    }
}
