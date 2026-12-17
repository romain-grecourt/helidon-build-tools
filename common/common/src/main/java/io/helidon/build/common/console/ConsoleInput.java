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
package io.helidon.build.common.console;

import java.io.IOException;
import java.io.InputStream;
import java.util.Objects;

import io.helidon.build.common.InputStreams;

/**
 * Console input backed by an {@link InputStream}.
 * Supports reading bytes and UTF-8 lines.
 */
public final class ConsoleInput {
    private static final ConsoleInput EMPTY = new ConsoleInput(InputStream.nullInputStream());

    private final InputStream source;

    private ConsoleInput(InputStream source) {
        this.source = Objects.requireNonNull(source);
    }

    /**
     * Create console input from a stream.
     *
     * @param source input stream
     * @return console input
     */
    public static ConsoleInput create(InputStream source) {
        return new ConsoleInput(source);
    }

    /**
     * Get an empty console input.
     *
     * @return empty input
     */
    public static ConsoleInput empty() {
        return EMPTY;
    }

    /**
     * Read one byte.
     *
     * @return unsigned byte, or -1 at EOF
     * @throws IOException if input fails
     */
    public int read() throws IOException {
        return source.read();
    }

    /**
     * Read bytes from the source.
     *
     * @param bytes  destination
     * @param offset first destination byte
     * @param length maximum byte count
     * @return byte count, or -1 at EOF
     * @throws IOException if input fails
     */
    public int read(byte[] bytes, int offset, int length) throws IOException {
        Objects.checkFromIndexSize(offset, length, bytes.length);
        return length == 0 ? 0 : source.read(bytes, offset, length);
    }

    /**
     * Read a UTF-8 line without reading beyond LF or CRLF.
     *
     * @return line, or null at EOF
     * @throws IOException if input fails
     */
    public synchronized String readLine() throws IOException {
        return InputStreams.readUtf8Line(source);
    }

    /**
     * Open a view of the source stream.
     * Closing the view leaves the source open.
     *
     * @return input stream view
     */
    public InputStream stream() {
        return InputStreams.borrowed(source);
    }
}
