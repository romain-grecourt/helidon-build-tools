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

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.Objects;
import java.util.function.Function;
import java.util.function.Predicate;

import io.helidon.build.common.OutputStreams;
import io.helidon.build.common.PrintStreams;
import io.helidon.build.common.Unchecked.CheckedConsumer;
import io.helidon.build.common.ansi.Ansi;

/**
 * Console output backed by an {@link OutputStream}.
 */
class ConsoleOutput implements Console.Output {
    private final OutputStream destination;
    private final Ansi renderer;

    ConsoleOutput(OutputStream destination, Ansi renderer) {
        this.destination = OutputStreams.borrowed(destination);
        this.renderer = Objects.requireNonNull(renderer);
    }

    @Override
    public void print(String text) {
        byte[] bytes = String.valueOf(text).getBytes(StandardCharsets.UTF_8);
        try {
            destination.write(bytes, 0, bytes.length);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @Override
    public void flush() {
        try {
            destination.flush();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @Override
    public OutputStream outputStream() {
        return OutputStreams.borrowed(destination);
    }

    @Override
    public Ansi renderer() {
        return renderer;
    }

    static final class Lines extends ConsoleOutput {
        private final CheckedConsumer<String, IOException> callback;

        Lines(CheckedConsumer<String, IOException> callback, Ansi renderer) {
            super(OutputStreams.lines(callback), renderer);
            this.callback = callback;
        }

        @Override
        public OutputStream outputStream() {
            return OutputStreams.lines(callback);
        }
    }

    static final class Filtered extends ConsoleOutput {
        private final Console.Output output;
        private final Predicate<String> filter;
        private final Function<String, String> transform;

        Filtered(Console.Output output, Predicate<String> filter, Function<String, String> transform) {
            super(OutputStreams.filterLines(PrintStreams.delegate(output::print, output::flush), filter, transform),
                  output.renderer());
            this.output = output;
            this.filter = filter;
            this.transform = transform;
        }

        @Override
        public OutputStream outputStream() {
            return OutputStreams.filterLines(output.printStream(), filter, transform);
        }
    }

    static final class Buffered extends ConsoleOutput implements Console.BufferedOutput {
        private final ByteArrayOutputStream buffer;

        Buffered(Ansi renderer) {
            this(new ByteArrayOutputStream(), renderer);
        }

        private Buffered(ByteArrayOutputStream buffer, Ansi renderer) {
            super(buffer, renderer);
            this.buffer = buffer;
        }

        @Override
        public String text() {
            return buffer.toString(StandardCharsets.UTF_8);
        }

        @Override
        public void reset() {
            buffer.reset();
        }
    }
}
