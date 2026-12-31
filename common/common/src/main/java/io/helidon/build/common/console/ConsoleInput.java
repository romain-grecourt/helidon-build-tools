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
import java.nio.charset.Charset;
import java.util.Objects;
import java.util.concurrent.locks.ReentrantLock;

import io.helidon.build.common.InputStreams;

import static java.nio.charset.StandardCharsets.UTF_8;

/**
 * Console input backed by an {@link InputStream}.
 */
final class ConsoleInput implements Console.Input {
    static final ConsoleInput EMPTY = new ConsoleInput(InputStream.nullInputStream());

    private final InputStream source;
    private final Charset charset;
    private final ReentrantLock lineLock = new ReentrantLock();

    ConsoleInput(InputStream source) {
        this(source, UTF_8);
    }

    ConsoleInput(InputStream source, Charset charset) {
        this.source = Objects.requireNonNull(source);
        this.charset = Objects.requireNonNull(charset);
    }

    @Override
    public int read() throws IOException {
        return source.read();
    }

    @Override
    public int read(byte[] bytes, int offset, int length) throws IOException {
        Objects.checkFromIndexSize(offset, length, bytes.length);
        return length == 0 ? 0 : source.read(bytes, offset, length);
    }

    @Override
    public String readLine() throws IOException {
        lineLock.lock();
        try {
            return InputStreams.readLine(source, charset);
        } finally {
            lineLock.unlock();
        }
    }

    @Override
    public InputStream stream() {
        return InputStreams.borrowed(source);
    }
}
