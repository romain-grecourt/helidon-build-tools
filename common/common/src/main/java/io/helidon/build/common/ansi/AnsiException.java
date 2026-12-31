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

/**
 * An exception whose message is rendered using the active ANSI state when it is created.
 * String format arguments are rendered as literal text.
 */
public final class AnsiException extends IllegalStateException {
    private static final long serialVersionUID = 1L;
    private static final Ansi ANSI = Ansi.global();

    /**
     * Create an exception with a rendered message.
     *
     * @param message markup with optional format specifiers
     * @param args    format arguments
     */
    public AnsiException(String message, Object... args) {
        super(render(message, args));
    }

    /**
     * Create an exception with a cause and a rendered message.
     *
     * @param cause   original failure, or {@code null} if absent
     * @param message markup with optional format specifiers
     * @param args    format arguments
     */
    public AnsiException(Throwable cause, String message, Object... args) {
        super(render(message, args), cause);
    }

    private static String render(String message, Object[] args) {
        return ANSI.render(args.length == 0 ? message : Ansi.format(message, args));
    }
}
