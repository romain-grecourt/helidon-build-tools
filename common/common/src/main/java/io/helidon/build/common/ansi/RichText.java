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

import io.helidon.build.common.console.Console;

import static io.helidon.build.common.ansi.RichTextRenderer.START_TOKEN;

/**
 * Renderer for the rich-text substitution syntax.
 * <p>
 * Styles are applied to text enclosed by {@code "$("} and {@code ")"}, for example
 * {@code "Here is $(red styled) text"}. The closing parenthesis in styled text can
 * be escaped with a backslash. Styles can be comma-separated and spans can be
 * nested.
 */
public abstract class RichText {

    /**
     * Create a new instance.
     */
    protected RichText() {
    }

    /**
     * Render text.
     *
     * @param text text to render
     * @return rendered text
     */
    public final String render(String text) {
        int tokenStart = text.indexOf(START_TOKEN);
        if (tokenStart < 0) {
            return text;
        }
        return render(text, tokenStart);
    }

    /**
     * Render text.
     *
     * @param text text to render
     * @param tokenStart token start
     * @return rendered text
     */
    protected abstract String render(String text, int tokenStart);

    /**
     * Get an instance that reflects the effective console.
     *
     * @return RichText
     */
    public static RichText current() {
        return Console.global().ansi() ? Ansi.get() : PlainText.get();
    }
}
