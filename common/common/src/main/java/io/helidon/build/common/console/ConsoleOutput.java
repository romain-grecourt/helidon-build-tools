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
import java.nio.charset.StandardCharsets;
import java.util.Objects;
import java.util.function.BiFunction;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;

import io.helidon.build.common.TextOutputStream;
import io.helidon.build.common.ansi.Ansi;
import io.helidon.build.common.ansi.PlainText;
import io.helidon.build.common.logging.Logger;

final class ConsoleOutput implements Console.Output {
    private final Supplier<OutputStream> sessions;
    private final Function<String, String> renderer;
    private final PrintStream raw;
    private final BiFunction<ConsoleRecorder, Boolean, Console.Output> recording;
    private final Console.Output source;
    private final ConsoleRecorder recorder;

    private ConsoleOutput(Supplier<OutputStream> sessions,
                          Function<String, String> renderer,
                          BiFunction<ConsoleRecorder, Boolean, Console.Output> recording,
                          Console.Output source,
                          ConsoleRecorder recorder) {

        this.recording = recording;
        this.source = source;
        this.recorder = recorder;
        this.sessions = sessions;
        this.renderer = renderer;
        this.raw = new ChannelStream(sessions.get());
    }

    private final class ChannelStream extends PrintStream {
        private ChannelStream(OutputStream continuous) {
            super(new OutputStream() {
                @Override
                public void write(int value) throws IOException {
                    continuous.write(value);
                }

                @Override
                public void write(byte[] bytes, int offset, int length) throws IOException {
                    continuous.write(bytes, offset, length);
                }

                @Override
                public void flush() throws IOException {
                    continuous.flush();
                }
            }, false, StandardCharsets.UTF_8);
        }

        private Console.Output channel() {
            return ConsoleOutput.this;
        }

        @Override
        public void close() {
            flush();
        }
    }

    static Console.Output sessions(Supplier<OutputStream> sessions, Function<String, String> renderer) {
        return new ConsoleOutput(sessions, renderer, null, null, null);
    }

    static Console.Output recordedSessions(Supplier<OutputStream> sessions, Console.Output source, ConsoleRecorder recorder) {
        return new ConsoleOutput(sessions, source::render, null, source, recorder);
    }

    private static boolean records(Console.Output output, ConsoleRecorder recorder) {
        while (output instanceof ConsoleOutput) {
            ConsoleOutput channel = (ConsoleOutput) output;
            if (channel.recorder == recorder) {
                return true;
            }
            output = channel.source;
        }
        return false;
    }

    static Console.Output borrowed(OutputStream stream) {
        OutputStream destination = ForwardingConsole.output(Objects.requireNonNull(stream));
        if (destination instanceof ChannelStream) {
            return ((ChannelStream) destination).channel();
        }
        return sessions(() -> new OutputStream() {
            @Override
            public void write(int value) throws IOException {
                destination.write(value);
            }

            @Override
            public void write(byte[] bytes, int offset, int length) throws IOException {
                destination.write(bytes, offset, length);
            }

            @Override
            public void flush() throws IOException {
                destination.flush();
            }

            @Override
            public void close() throws IOException {
                flush();
            }
        }, Function.identity());
    }

    static Console.Output rendering(Console.Output output, BooleanSupplier ansi) {
        return new ConsoleOutput(output::openStream,
                text -> (ansi.getAsBoolean() ? Ansi.get() : PlainText.get()).render(text),
                (recorder, error) -> rendering(recording(output, recorder, error), ansi), output, null);
    }

    static Console.Output lines(Console.Output output, Predicate<String> filter, Function<String, String> transform) {
        Console.Output destination = ForwardingConsole.output(output);
        Objects.requireNonNull(filter);
        Objects.requireNonNull(transform);
        return new ConsoleOutput(() -> new Lines(destination.openStream(), filter, transform, null), destination::render,
                (recorder, error) -> lines(recording(destination, recorder, error), filter, transform), destination, null);
    }

    static Console.Output recording(Console.Output output, ConsoleRecorder recorder, boolean error) {
        if (records(output, recorder)) {
            return output;
        }
        if (output instanceof ConsoleOutput) {
            BiFunction<ConsoleRecorder, Boolean, Console.Output> factory = ((ConsoleOutput) output).recording;
            if (factory != null) {
                return factory.apply(recorder, error);
            }
        }
        return recorder.teeBytes(output, error);
    }

    static Console.Output logging(Logger logger, Logger.Level level) {
        Logger destination = ForwardingConsole.logger(Objects.requireNonNull(logger));
        Objects.requireNonNull(level);
        return sessions(() -> new Lines(OutputStream.nullOutputStream(),
                line -> true,
                Function.identity(),
                line -> destination.log(level, "%s", line)), Function.identity());
    }

    @Override
    public PrintStream raw() {
        return raw;
    }

    @Override
    public OutputStream openStream() {
        return sessions.get();
    }

    @Override
    public String render(String text) {
        return renderer.apply(text);
    }

    private static final class Lines extends TextOutputStream {
        private final OutputStream destination;
        private final Predicate<String> filter;
        private final Function<String, String> transform;
        private final Consumer<String> logger;
        private final StringBuilder line = new StringBuilder();
        private boolean cr;

        private Lines(OutputStream destination,
                      Predicate<String> filter, Function<String, String> transform,
                      Consumer<String> logger) {
            this.destination = destination;
            this.filter = filter;
            this.transform = transform;
            this.logger = logger;
        }

        @Override
        protected void writeText(String text) throws IOException {
            for (int i = 0; i < text.length(); i++) {
                char ch = text.charAt(i);
                if (cr) {
                    emit(ch == '\n' ? "\r\n" : "\r");
                    cr = false;
                    if (ch == '\n') {
                        continue;
                    }
                }
                if (ch == '\r') {
                    cr = true;
                } else if (ch == '\n') {
                    emit("\n");
                } else {
                    line.append(ch);
                }
            }
        }

        private void emit(String terminator) throws IOException {
            String text = line.toString();
            line.setLength(0);
            if (filter.test(text)) {
                text = transform.apply(text);
                if (logger != null) {
                    logger.accept(text);
                } else {
                    destination.write((text + terminator).getBytes(StandardCharsets.UTF_8));
                }
            }
        }

        @Override
        public void flush() throws IOException {
            destination.flush();
        }

        @Override
        protected void finish() throws IOException {
            if (cr) {
                emit("\r");
                cr = false;
            } else if (line.length() > 0) {
                emit("");
            }
            destination.close();
        }
    }
}
