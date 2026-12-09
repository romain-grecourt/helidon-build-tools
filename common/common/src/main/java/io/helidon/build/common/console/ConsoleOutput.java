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
import java.io.OutputStream;
import java.io.PrintStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.Objects;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.function.Predicate;

import io.helidon.build.common.OutputStreams;
import io.helidon.build.common.PrintStreams;
import io.helidon.build.common.ansi.Ansi;
import io.helidon.build.common.ansi.PlainText;
import io.helidon.build.common.logging.Logger;
import io.helidon.build.common.logging.Logger.Level;

/**
 * Borrowed UTF-8 output with literal printing and explicit rich-text rendering.
 * Ordinary operations report I/O failures as {@link java.io.UncheckedIOException}.
 * This persistent view is not closeable; borrowed {@link #outputStream()} wrappers share its pending data.
 * Implementations are controlled by this package; use the builder to adapt streams.
 */
public abstract class ConsoleOutput {
    private final OutputStream destination;
    private final ConsoleOutput source;
    private final ConsoleRecorder recorder;

    /**
     * Send delimiter-free literal lines to a logger.
     *
     * @param logger logger
     * @param level  level
     * @return logging output
     */
    public static ConsoleOutput logging(Logger logger, Level level) {
        Logger destination = Logger.capture(logger);
        Objects.requireNonNull(level);
        return create(OutputStreams.lines((line, terminator) -> destination.log(level, "%s", line)));
    }

    ConsoleOutput() {
        this(null, null, ConsoleRecorder.empty());
    }

    ConsoleOutput(OutputStream destination, ConsoleOutput source, ConsoleRecorder recorder) {
        this.destination = destination;
        this.source = source;
        this.recorder = recorder;
    }

    /**
     * Print literal text without interpreting rendering directives or percent signs.
     *
     * @param text literal text
     */
    public void print(String text) {
        byte[] bytes = String.valueOf(text).getBytes(StandardCharsets.UTF_8);
        try {
            destination.write(bytes, 0, bytes.length);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /**
     * Print one platform line separator.
     */
    public void println() {
        print(System.lineSeparator());
    }

    /**
     * Print literal text and one platform line separator.
     *
     * @param text literal text
     */
    public void println(String text) {
        print(text + System.lineSeparator());
    }

    /**
     * Format and print literal text without applying rich-text rendering.
     *
     * @param format format
     * @param args arguments
     * @return this output
     */
    public ConsoleOutput printf(String format, Object... args) {
        print(String.format(format, args));
        return this;
    }

    /**
     * Render and print text without interpreting percent signs as formatting.
     *
     * @param text text
     */
    public void render(String text) {
        print(renderText(text));
    }

    /**
     * Format once, then render and print text.
     *
     * @param format format
     * @param args arguments
     */
    public void render(String format, Object... args) {
        render(String.format(format, args));
    }

    /**
     * Render and print text followed by one platform line separator.
     * Percent signs in the text are literal.
     *
     * @param text text
     */
    public void renderLine(String text) {
        print(renderText(text) + System.lineSeparator());
    }

    /**
     * Format once, then render and print text followed by one platform line separator.
     *
     * @param format format
     * @param args arguments
     */
    public void renderLine(String format, Object... args) {
        renderLine(String.format(format, args));
    }

    /**
     * Borrow an output stream, capturing its destination once.
     * Wrappers share destination UTF-8 and partial-line state with direct writes.
     * Closing flushes without closing or finalizing the destination.
     * Stream operations report I/O failures as checked {@link IOException}.
     *
     * @return independently closeable borrowing stream
     */
    public OutputStream outputStream() {
        return OutputStreams.borrowed(unwrap().destination);
    }

    /**
     * Open a UTF-8 print stream, capturing its destination once.
     * Closing finalizes the print encoder and flushes the shared destination without closing it.
     * I/O failures are reported as {@link java.io.UncheckedIOException}.
     *
     * @return owned print stream, which the caller must close
     */
    public PrintStream printStream() {
        return PrintStreams.unchecked(outputStream());
    }

    /**
     * Flush without finalizing UTF-8 or partial-line state.
     */
    public void flush() {
        try {
            destination.flush();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /**
     * Test whether this output renders ANSI styles.
     *
     * @return ANSI mode
     */
    public boolean ansi() {
        return source != null && source.ansi();
    }

    /**
     * Adapt complete lines while preserving their original terminators.
     *
     * @param filter    delimiter-free line filter
     * @param transform delimiter-free line transformation
     * @return adapted output
     */
    public ConsoleOutput lines(Predicate<String> filter, Function<String, String> transform) {
        return lines(this, filter, transform);
    }

    ConsoleOutput unwrap() {
        return this;
    }

    final ConsoleOutput source() {
        return source;
    }

    final ConsoleRecorder recorder() {
        return recorder;
    }

    String renderText(String text) {
        return source == null ? text : source.renderText(text);
    }

    final ConsoleOutput recording(ConsoleRecorder recorder, boolean error) {
        ConsoleOutput output = unwrap();
        for (ConsoleOutput channel = output; channel != null; channel = channel.source()) {
            if (channel.recorder() == recorder) {
                return output;
            }
        }
        return output.recorded(recorder, error);
    }

    ConsoleOutput recorded(ConsoleRecorder recorder, boolean error) {
        return new RecordedOutput(this, recorder, error);
    }

    static ConsoleOutput create(OutputStream destination) {
        return new LiteralOutput(destination);
    }

    static ConsoleOutput rendering(ConsoleOutput output, BooleanSupplier ansi) {
        return new RenderingOutput(output.unwrap(), ansi);
    }

    static ConsoleOutput lines(ConsoleOutput output, Predicate<String> filter, Function<String, String> transform) {
        return new LineOutput(output.unwrap(), Objects.requireNonNull(filter), Objects.requireNonNull(transform));
    }

    private static final class LiteralOutput extends ConsoleOutput {
        LiteralOutput(OutputStream destination) {
            super(OutputStreams.borrowed(destination), null, ConsoleRecorder.empty());
        }
    }

    private static final class RenderingOutput extends ConsoleOutput {
        private final BooleanSupplier ansi;

        RenderingOutput(ConsoleOutput source, BooleanSupplier ansi) {
            super(source.outputStream(), source, ConsoleRecorder.empty());
            this.ansi = ansi;
        }

        @Override
        public boolean ansi() {
            return ansi.getAsBoolean();
        }

        @Override
        String renderText(String text) {
            return (ansi() ? Ansi.get() : PlainText.get()).render(text);
        }

        @Override
        ConsoleOutput recorded(ConsoleRecorder recorder, boolean error) {
            return rendering(source().recording(recorder, error), ansi);
        }
    }

    private static final class LineOutput extends ConsoleOutput {
        private final Predicate<String> filter;
        private final Function<String, String> transform;

        LineOutput(ConsoleOutput source, Predicate<String> filter, Function<String, String> transform) {
            super(stream(source, filter, transform), source, ConsoleRecorder.empty());
            this.filter = filter;
            this.transform = transform;
        }

        @Override
        ConsoleOutput recorded(ConsoleRecorder recorder, boolean error) {
            return lines(source().recording(recorder, error), filter, transform);
        }

        private static OutputStream stream(ConsoleOutput source, Predicate<String> filter, Function<String, String> transform) {
            OutputStream stream = source.outputStream();
            return OutputStreams.lines((line, terminator) -> {
                if (filter.test(line)) {
                    stream.write((transform.apply(line) + terminator).getBytes(StandardCharsets.UTF_8));
                }
            }, stream::flush, stream::close);
        }
    }

    private static final class RecordedOutput extends ConsoleOutput {
        RecordedOutput(ConsoleOutput source, ConsoleRecorder recorder, boolean error) {
            super(stream(source, recorder, error), source, recorder);
        }

        private static OutputStream stream(ConsoleOutput source, ConsoleRecorder recorder, boolean error) {
            OutputStream destination = source.outputStream();
            OutputStream capture = OutputStreams.text(text -> recorder.capture(text, error));
            return OutputStreams.delegate((bytes, offset, length) -> {
                synchronized (recorder) {
                    destination.write(bytes, offset, length);
                    capture.write(bytes, offset, length);
                }
            }, () -> {
                synchronized (recorder) {
                    destination.flush();
                }
            }, () -> {
                synchronized (recorder) {
                    try (OutputStream ignored = destination) {
                        capture.close();
                    }
                }
            });
        }
    }
}
