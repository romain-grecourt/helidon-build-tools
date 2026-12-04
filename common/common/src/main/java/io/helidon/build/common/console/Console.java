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

import java.io.InputStream;
import java.io.OutputStream;
import java.io.PrintStream;
import java.io.Reader;
import java.util.Objects;
import java.util.function.Function;
import java.util.function.Predicate;

import io.helidon.build.common.ansi.Ansi;
import io.helidon.build.common.ansi.PlainText;
import io.helidon.build.common.logging.Logger;

/**
 * Coordinated input, output, rendering, and diagnostics for one execution context.
 */
public interface Console {

    /**
     * System property configuring process ANSI output.
     */
    String ANSI_PROPERTY = "io.helidon.build.ansi";

    /**
     * Get the stable, dynamically forwarding process console.
     *
     * @return global console
     */
    static Console global() {
        return GlobalConsole.INSTANCE;
    }

    /**
     * Capture the effective console selection and ANSI mode, sharing mutable settings.
     *
     * @return current console
     */
    static Console current() {
        return GlobalConsole.snapshot(GlobalConsole.effective());
    }

    /**
     * Bind a console to this thread until the returned scope is closed.
     *
     * @param console console
     * @return binding, which must be closed on this thread in reverse order
     */
    static Binding bind(Console console) {
        return GlobalConsole.bind(console);
    }

    /**
     * Create a builder from the current console.
     *
     * @return builder
     */
    static Builder builder() {
        return new Builder(current());
    }

    /**
     * Derive destinations and initial settings from a console.
     *
     * @param console source console
     * @return builder
     */
    static Builder builder(Console console) {
        return new Builder(GlobalConsole.snapshot(console));
    }

    /**
     * Get coordinated input.
     *
     * @return input
     */
    Input in();

    /**
     * Get standard output.
     *
     * @return output
     */
    Output out();

    /**
     * Get standard error.
     *
     * @return error output
     */
    Output err();

    /**
     * Test whether ANSI rendering is enabled.
     *
     * @return ANSI mode
     */
    boolean ansi();

    /**
     * Get this console's logger.
     *
     * @return logger
     */
    Logger logger();

    /**
     * Capture binding resolution for use on another thread.
     *
     * @return detached console
     */
    default Console detach() {
        return this;
    }

    /**
     * Tee all emitted output into a passive recorder.
     *
     * @return recording console
     */
    default Console recording() {
        return DefaultConsole.recording(this);
    }

    /**
     * Get the passive recorder, or a no-op recorder for ordinary consoles.
     *
     * @return recorder
     */
    default Recorder recorder() {
        return ConsoleRecorder.NONE;
    }

    /**
     * Render using this console's ANSI mode.
     *
     * @param text text
     * @return rendered text
     */
    default String render(String text) {
        return (ansi() ? Ansi.get() : PlainText.get()).render(text);
    }

    /**
     * Flush both output channels.
     */
    default void flush() {
        out().flush();
        err().flush();
    }

    /**
     * Thread-confined console scope.
     */
    interface Binding extends AutoCloseable {
        @Override
        void close();
    }

    /**
     * Coordinated, borrowed input.
     */
    interface Input {
        /**
         * Get a raw view consuming the same buffered source as readLine.
         *
         * @return raw input
         */
        InputStream raw();

        /**
         * Read a UTF-8 line without its CR, LF, or CRLF terminator.
         *
         * @return line, or null at EOF
         * @throws java.io.IOException if input fails
         */
        String readLine() throws java.io.IOException;

        /**
         * Acquire exclusive consumption until the stream is closed.
         * Closing releases ownership without closing the borrowed source.
         *
         * @return owned consumer session
         */
        InputStream openStream();
    }

    /**
     * Rich-text-aware output with explicitly owned producer sessions.
     */
    interface Output {
        /**
         * Get raw output bypassing rendering. Closing it only flushes.
         *
         * @return raw output
         */
        PrintStream raw();

        /**
         * Open an independent producer session. Close finalizes it, not its destination.
         *
         * @return producer stream
         */
        OutputStream openStream();

        /**
         * Render text for this output.
         *
         * @param text text
         * @return rendered text
         */
        String render(String text);

        /**
         * Print rendered text.
         *
         * @param text text
         */
        default void print(String text) {
            raw().print(render(text));
        }

        /**
         * Print one line separator.
         */
        default void println() {
            raw().print(System.lineSeparator());
        }

        /**
         * Print rendered text and one separator.
         *
         * @param text text
         */
        default void println(String text) {
            raw().print(render(text) + System.lineSeparator());
        }

        /**
         * Format and print text.
         *
         * @param format format
         * @param args   arguments
         * @return this output
         */
        default Output printf(String format, Object... args) {
            print(String.format(format, args));
            return this;
        }

        /**
         * Flush without signaling EOF.
         */
        default void flush() {
            raw().flush();
        }

        /**
         * Adapt complete lines while preserving their original terminators.
         *
         * @param filter    delimiter-free line filter
         * @param transform delimiter-free line transformation
         * @return adapted output
         */
        default Output lines(Predicate<String> filter, Function<String, String> transform) {
            return ConsoleOutput.lines(this, filter, transform);
        }

        /**
         * Send delimiter-free literal lines to a logger.
         *
         * @param logger logger
         * @param level  level
         * @return logging output
         */
        static Output logging(Logger logger, Logger.Level level) {
            return ConsoleOutput.logging(logger, level);
        }
    }

    /**
     * Thread-safe, non-draining snapshots of emitted output.
     */
    interface Recorder {
        /**
         * Get standard output.
         *
         * @return output snapshot
         */
        String stdOut();

        /**
         * Get standard error.
         *
         * @return error snapshot
         */
        String stdErr();

        /**
         * Get output in observed emission order across both channels.
         *
         * @return combined snapshot
         */
        String output();
    }

    /**
     * Console builder; derived consoles own independent logger configuration.
     */
    final class Builder {
        private Input input;
        private Output output;
        private Output error;
        private boolean ansi;
        private Logger.Level level;
        private final Recorder recorder;

        private Builder(Console console) {
            input = console.in();
            output = console.out();
            error = console.err();
            ansi = console.ansi();
            level = console.logger().level();
            recorder = console.recorder();
        }

        /**
         * Set borrowed input.
         *
         * @param value input stream
         * @return this builder
         */
        public Builder input(InputStream value) {
            input = ForwardingConsole.input(Objects.requireNonNull(value));
            return this;
        }

        /**
         * Set borrowed character input, encoded as UTF-8 for raw consumers.
         *
         * @param value reader
         * @return this builder
         */
        public Builder input(Reader value) {
            input = new ConsoleInput(new ReaderStream(Objects.requireNonNull(value)));
            return this;
        }

        /**
         * Share coordinated input.
         *
         * @param value input
         * @return this builder
         */
        public Builder input(Input value) {
            input = ForwardingConsole.input(Objects.requireNonNull(value));
            return this;
        }

        /**
         * Set borrowed standard output.
         *
         * @param value destination
         * @return this builder
         */
        public Builder output(OutputStream value) {
            return output(ConsoleOutput.borrowed(Objects.requireNonNull(value)));
        }

        /**
         * Set standard output.
         *
         * @param value destination
         * @return this builder
         */
        public Builder output(Output value) {
            Objects.requireNonNull(value);
            value = ForwardingConsole.output(value);
            if (recorder instanceof ConsoleRecorder) {
                output = ((ConsoleRecorder) recorder).tee(value, false);
            } else {
                output = Objects.requireNonNull(value);
            }
            return this;
        }

        /**
         * Set borrowed standard error.
         *
         * @param value destination
         * @return this builder
         */
        public Builder error(OutputStream value) {
            return error(ConsoleOutput.borrowed(Objects.requireNonNull(value)));
        }

        /**
         * Set standard error.
         *
         * @param value destination
         * @return this builder
         */
        public Builder error(Output value) {
            value = ForwardingConsole.output(Objects.requireNonNull(value));
            error = recorder instanceof ConsoleRecorder
                    ? ((ConsoleRecorder) recorder).tee(Objects.requireNonNull(value), true) : Objects.requireNonNull(value);
            return this;
        }

        /**
         * Set ANSI mode.
         *
         * @param value ANSI mode
         * @return this builder
         */
        public Builder ansi(boolean value) {
            ansi = value;
            return this;
        }

        /**
         * Set initial logger level.
         *
         * @param value level
         * @return this builder
         */
        public Builder level(Logger.Level value) {
            level = Objects.requireNonNull(value);
            return this;
        }

        /**
         * Build a console.
         *
         * @return console
         */
        public Console build() {
            return ansi ? new AnsiConsole(input, output, error, new DefaultConsole.Settings(level), recorder)
                    : new PlainTextConsole(input, output, error, new DefaultConsole.Settings(level), recorder);
        }
    }
}
