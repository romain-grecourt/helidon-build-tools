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
 * Renderer for the rich-text substitution syntax. Styles are applied to
 * spans such as {@code "$(red styled text)"}. Spans can be nested and can
 * use comma-separated styles. Inside a span, a backslash can escape a closing
 * parenthesis, a backslash, or the opening sequence of another span.
 */
@FunctionalInterface
public interface Ansi {

    /**
     * Get the renderer that emits ANSI styles.
     *
     * @return ANSI renderer
     */
    static Ansi ansi() {
        return AnsiRenderer.ANSI;
    }

    /**
     * Get the renderer that renders markup as plain text.
     *
     * @return plain renderer
     */
    static Ansi plain() {
        return AnsiRenderer.PLAIN;
    }

    /**
     * Select a renderer using the current process ANSI mode.
     *
     * @return selected renderer
     */
    static Ansi current() {
        return AnsiState.enabled() ? ansi() : plain();
    }

    /**
     * Get the process renderer, which selects the ANSI mode on each call.
     *
     * @return process renderer
     */
    static Ansi global() {
        return GlobalAnsi.INSTANCE;
    }

    /**
     * Format markup, treating string arguments to {@code %s} and {@code %S} as literal text.
     * Null format arguments follow {@link java.util.Formatter} conventions.
     *
     * @param template markup format string
     * @param args format arguments
     * @return formatted markup
     */
    static String format(String template, Object... args) {
        return AnsiRenderer.format(template, args);
    }

    /**
     * Escape literal text for inclusion in a styled span.
     *
     * @param text literal text
     * @return escaped text
     */
    static String escape(String text) {
        return text.replace("\\", "\\\\").replace("$(", "\\$(").replace(")", "\\)");
    }

    /**
     * Test whether text contains an ANSI control-sequence introducer.
     *
     * @param text text to test, or {@code null} for absent text
     * @return {@code true} if styled
     */
    static boolean isStyled(String text) {
        return text != null && text.contains(AnsiEscapes.ANSI_ESCAPE_BEGIN);
    }

    /**
     * Render text.
     *
     * @param text text to render
     * @return rendered text
     */
    String render(String text);
}
