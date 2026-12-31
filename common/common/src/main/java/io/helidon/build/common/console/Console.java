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

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.PrintStream;
import java.io.UncheckedIOException;
import java.util.Objects;
import java.util.function.Function;
import java.util.function.Predicate;

import io.helidon.build.common.Ambient;
import io.helidon.build.common.PrintStreams;
import io.helidon.build.common.Unchecked.CheckedConsumer;
import io.helidon.build.common.Unchecked.CheckedRunnable;
import io.helidon.build.common.Unchecked.CheckedSupplier;
import io.helidon.build.common.ansi.Ansi;

import static java.nio.charset.StandardCharsets.UTF_8;

/**
 * Input, output, and rendering for one execution context.
 */
public interface Console {

    /**
     * Get the stable, dynamically forwarding process console.
     *
     * @return global console
     */
    static Console global() {
        return GlobalConsole.INSTANCE;
    }

    /**
     * Get the console bound to the calling thread, or the process console when no binding is active.
     * The returned console retains its own rendering policy.
     *
     * @return current console
     */
    static Console current() {
        return GlobalConsole.current();
    }

    /**
     * Get the shared console with empty input and discarded plain-text output.
     *
     * @return quiet console
     */
    static Console quiet() {
        return DefaultConsole.QUIET;
    }

    /**
     * Resolve the global console to the calling thread's current console.
     * Explicit consoles are returned as supplied.
     *
     * @param console console to resolve
     * @return resolved console
     * @throws NullPointerException if the console is null
     */
    static Console detach(Console console) {
        return console == global() ? current() : Objects.requireNonNull(console);
    }

    /**
     * Run an action with the selected console bound to this thread.
     *
     * @param console console
     * @param action action
     * @param <E> checked exception type
     * @throws E if the action fails
     */
    static <E extends Exception> void runWith(Console console, CheckedRunnable<E> action) throws E {
        Ambient.runWith(Ambient.of(detach(console)), action);
    }

    /**
     * Run a task with the selected console bound to this thread and return its result.
     *
     * @param console console
     * @param task task
     * @param <T> result type
     * @param <E> checked exception type
     * @return the task's result, which may be {@code null} for a void callback
     * @throws E if the task fails
     */
    static <T, E extends Exception> T callWith(Console console, CheckedSupplier<T, E> task) throws E {
        return Ambient.callWith(Ambient.of(detach(console)), task);
    }

    /**
     * Create a console with borrowed output streams and the base console's input and renderers.
     * A global base is resolved when this method is called.
     *
     * @param base base console
     * @param stdout standard output stream or {@code null} to inherit the channel
     * @param stderr standard error stream or {@code null} to inherit the channel
     * @return derived console, or the resolved base when both streams are {@code null}
     */
    static Console create(Console base, OutputStream stdout, OutputStream stderr) {
        Console resolved = detach(base);
        return create(resolved,
                      stdout == null ? null : Output.create(stdout, resolved.out().renderer()),
                      stderr == null ? null : Output.create(stderr, resolved.err().renderer()));
    }

    /**
     * Create a console with the supplied output channels and the base console's input.
     * A global base is resolved when this method is called.
     *
     * @param base base console
     * @param stdout standard output or {@code null} to inherit the channel
     * @param stderr standard error or {@code null} to inherit the channel
     * @return derived console, or the resolved base when both channels are {@code null}
     */
    static Console create(Console base, Output stdout, Output stderr) {
        Console resolved = detach(base);
        if (stdout == null && stderr == null) {
            return resolved;
        }
        return new DefaultConsole(resolved.in(),
                                  stdout == null ? resolved.out() : stdout,
                                  stderr == null ? resolved.err() : stderr);
    }

    /**
     * Create an independent builder with exhausted input and discarded plain-text output.
     *
     * @return builder
     */
    static Builder builder() {
        return new Builder();
    }

    /**
     * Get the selected input channel.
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
     * Flush both output channels.
     */
    default void flush() {
        out().flush();
        err().flush();
    }

    /**
     * Console input channel for bytes and text lines.
     * Read operations report EOF and checked I/O failures using the Java stream conventions.
     */
    interface Input {
        /**
         * Create UTF-8 console input from a stream.
         *
         * @param source input stream
         * @return console input
         */
        static Input create(InputStream source) {
            return new ConsoleInput(source);
        }

        /**
         * Get the shared empty input.
         *
         * @return empty input
         */
        static Input empty() {
            return ConsoleInput.EMPTY;
        }

        /**
         * Read one byte.
         *
         * @return unsigned byte, or -1 at EOF
         * @throws IOException if input fails
         */
        int read() throws IOException;

        /**
         * Read bytes from the source.
         *
         * @param bytes  destination
         * @param offset first destination byte
         * @param length maximum byte count
         * @return byte count, or -1 at EOF
         * @throws IOException if input fails
         */
        int read(byte[] bytes, int offset, int length) throws IOException;

        /**
         * Read a line using the channel's charset without reading beyond LF or CRLF.
         *
         * @return line, or {@code null} at EOF before any bytes are read
         * @throws IOException if input fails
         */
        String readLine() throws IOException;

        /**
         * Open a view of the source stream.
         * Closing the view leaves the source open.
         *
         * @return input stream view
         */
        InputStream stream();
    }

    /**
     * Console output channel for bytes, text, and rich-text rendering.
     * Literal printing follows {@link PrintStream#print(String)} for null text.
     * Formatted operations follow {@link java.util.Formatter} for null arguments.
     */
    interface Output {
        /**
         * Create console output using the active ANSI state.
         *
         * @param destination output stream
         * @return console output
         */
        static Output create(OutputStream destination) {
            return create(destination, Ansi.global());
        }

        /**
         * Create console output with the given renderer.
         *
         * @param destination output stream
         * @param renderer    rich-text renderer
         * @return console output
         */
        static Output create(OutputStream destination, Ansi renderer) {
            return new ConsoleOutput(destination, renderer);
        }

        /**
         * Deliver UTF-8 output as line text to the given callback.
         * Each opened stream buffers its own lines and delivers any final partial line on close.
         *
         * @param callback line text callback
         * @param renderer rich-text renderer
         * @return console output
         */
        static Output lines(CheckedConsumer<String, IOException> callback, Ansi renderer) {
            return new ConsoleOutput.Lines(callback, renderer);
        }

        /**
         * Create buffered console output using the active ANSI state.
         *
         * @return buffered console output
         */
        static BufferedOutput buffered() {
            return buffered(Ansi.global());
        }

        /**
         * Create buffered console output with the given renderer.
         *
         * @param renderer rich-text renderer
         * @return buffered console output
         */
        static BufferedOutput buffered(Ansi renderer) {
            return new ConsoleOutput.Buffered(renderer);
        }

        /**
         * Print literal text to this channel's destination.
         *
         * @param text literal text
         * @throws UncheckedIOException if the destination reports a write failure
         */
        void print(String text);

        /**
         * Flush without finalizing UTF-8 or partial-line state.
         *
         * @throws UncheckedIOException if flushing fails
         */
        void flush();

        /**
         * Open a byte stream for this channel. Native output forwards bytes as supplied.
         * Closing the stream finishes its buffered output and leaves the channel usable.
         *
         * @return output stream
         */
        OutputStream outputStream();

        /**
         * Filter UTF-8 lines written to this channel, preserving the text and terminators of accepted lines.
         *
         * @param filter line filter
         * @return decorated output
         */
        default Output filterLines(Predicate<String> filter) {
            return filterLines(filter, Function.identity());
        }

        /**
         * Filter and transform UTF-8 lines written to this channel.
         * Each opened stream buffers its own lines and emits its final buffered line on close.
         *
         * @param filter line filter
         * @param transform line transformation
         * @return decorated output
         */
        default Output filterLines(Predicate<String> filter, Function<String, String> transform) {
            return new ConsoleOutput.Filtered(this, filter, transform);
        }

        /**
         * Transform every UTF-8 line written to this channel.
         *
         * @param transform line transformation
         * @return decorated output
         */
        default Output transformLines(Function<String, String> transform) {
            return filterLines(line -> true, transform);
        }

        /**
         * Get the renderer used by this output.
         * Pass it to {@link #create(OutputStream, Ansi)} to reuse the rendering policy with another stream.
         *
         * @return rich-text renderer
         */
        Ansi renderer();

        /**
         * Print one platform line separator.
         */
        default void println() {
            print(System.lineSeparator());
        }

        /**
         * Print literal text and one platform line separator.
         *
         * @param text literal text
         */
        default void println(String text) {
            print(text + System.lineSeparator());
        }

        /**
         * Format and print literal text without applying rich-text rendering.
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
         * Render text for this output without writing it.
         *
         * @param text text to render
         * @return rendered text
         */
        default String renderText(String text) {
            return renderer().render(text);
        }

        /**
         * Render and print text without interpreting percent signs as formatting.
         *
         * @param text text
         */
        default void render(String text) {
            print(renderText(text));
        }

        /**
         * Convert a value to text, then render and print it.
         * A null value prints the literal string {@code "null"}.
         *
         * @param text value to render
         */
        default void render(Object text) {
            render(String.valueOf(text));
        }

        /**
         * Format, render, and print text. String format arguments are rendered as literal text.
         *
         * @param format format
         * @param args   arguments
         */
        default void render(String format, Object... args) {
            render(Ansi.format(format, args));
        }

        /**
         * Render and print text followed by one platform line separator.
         * Percent signs in the text are literal.
         *
         * @param text text
         */
        default void renderLine(String text) {
            print(renderText(text) + System.lineSeparator());
        }

        /**
         * Convert a value to text, then render and print it followed by a platform line separator.
         * A null value prints the literal string {@code "null"}.
         *
         * @param text value to render
         */
        default void renderLine(Object text) {
            renderLine(String.valueOf(text));
        }

        /**
         * Format, render, and print text followed by one platform line separator.
         * String format arguments are rendered as literal text.
         *
         * @param format format
         * @param args   arguments
         */
        default void renderLine(String format, Object... args) {
            renderLine(Ansi.format(format, args));
        }

        /**
         * Open a print stream that accepts UTF-8 bytes and converts text for the destination.
         * Closing the print stream finishes its buffered output and leaves the channel usable.
         * The print stream reports I/O failures as {@link UncheckedIOException}.
         *
         * @return print stream
         */
        default PrintStream printStream() {
            return PrintStreams.unchecked(outputStream());
        }
    }

    /**
     * Console output that collects text in memory.
     */
    interface BufferedOutput extends Output {
        /**
         * Get a UTF-8 snapshot of the buffered output.
         *
         * @return buffered text
         */
        String text();

        /**
         * Clear the buffered output.
         */
        void reset();
    }

    /**
     * Console builder.
     */
    final class Builder {
        private Input input = Input.empty();
        private Output output = Output.create(OutputStream.nullOutputStream(), Ansi.plain());
        private Output error = Output.create(OutputStream.nullOutputStream(), Ansi.plain());

        private Builder() {
        }

        /**
         * Use the source console's input, output, and error channels.
         * For {@link Console#global()}, capture the channels of {@link Console#current()}.
         *
         * @param source source console
         * @return this builder
         */
        public Builder from(Console source) {
            Console console = Console.detach(source);
            input = console.in();
            output = console.out();
            error = console.err();
            return this;
        }

        /**
         * Set console input.
         *
         * @param value input
         * @return this builder
         */
        public Builder input(Input value) {
            input = Objects.requireNonNull(value);
            return this;
        }

        /**
         * Set console input from a stream.
         *
         * @param source input stream
         * @return this builder
         */
        public Builder input(InputStream source) {
            return input(Input.create(source));
        }

        /**
         * Set console input backed by the given bytes.
         *
         * @param bytes input bytes
         * @return this builder
         */
        public Builder input(byte... bytes) {
            return input(new ByteArrayInputStream(bytes));
        }

        /**
         * Set console input from UTF-8 text.
         *
         * @param text input text
         * @return this builder
         */
        public Builder input(String text) {
            return input(text.getBytes(UTF_8));
        }

        /**
         * Set borrowed standard output, retaining the current channel renderer.
         *
         * @param value destination
         * @return this builder
         */
        public Builder output(OutputStream value) {
            return output(value, output.renderer());
        }

        /**
         * Set borrowed standard output with the given renderer.
         *
         * @param destination output stream
         * @param renderer rich-text renderer
         * @return this builder
         */
        public Builder output(OutputStream destination, Ansi renderer) {
            return output(Output.create(destination, renderer));
        }

        /**
         * Discard standard output and use the given renderer for text rendering.
         *
         * @param renderer rich-text renderer
         * @return this builder
         */
        public Builder output(Ansi renderer) {
            return output(OutputStream.nullOutputStream(), renderer);
        }

        /**
         * Set standard output.
         *
         * @param value destination
         * @return this builder
         */
        public Builder output(Output value) {
            output = Objects.requireNonNull(value);
            return this;
        }

        /**
         * Transform every UTF-8 line written to the selected standard output channel.
         *
         * @param transform line transformation
         * @return this builder
         */
        public Builder outputLines(Function<String, String> transform) {
            return output(output.transformLines(transform));
        }

        /**
         * Filter and transform UTF-8 lines written to the selected standard output channel.
         *
         * @param filter line filter
         * @param transform line transformation
         * @return this builder
         */
        public Builder outputLines(Predicate<String> filter, Function<String, String> transform) {
            return output(output.filterLines(filter, transform));
        }

        /**
         * Set borrowed standard error, retaining the current channel renderer.
         *
         * @param value destination
         * @return this builder
         */
        public Builder error(OutputStream value) {
            return error(value, error.renderer());
        }

        /**
         * Set borrowed standard error with the given renderer.
         *
         * @param destination output stream
         * @param renderer rich-text renderer
         * @return this builder
         */
        public Builder error(OutputStream destination, Ansi renderer) {
            return error(Output.create(destination, renderer));
        }

        /**
         * Discard standard error and use the given renderer for text rendering.
         *
         * @param renderer rich-text renderer
         * @return this builder
         */
        public Builder error(Ansi renderer) {
            return error(OutputStream.nullOutputStream(), renderer);
        }

        /**
         * Set standard error.
         *
         * @param value destination
         * @return this builder
         */
        public Builder error(Output value) {
            error = Objects.requireNonNull(value);
            return this;
        }

        /**
         * Transform every UTF-8 line written to the selected standard error channel.
         *
         * @param transform line transformation
         * @return this builder
         */
        public Builder errorLines(Function<String, String> transform) {
            return error(error.transformLines(transform));
        }

        /**
         * Filter and transform UTF-8 lines written to the selected standard error channel.
         *
         * @param filter line filter
         * @param transform line transformation
         * @return this builder
         */
        public Builder errorLines(Predicate<String> filter, Function<String, String> transform) {
            return error(error.filterLines(filter, transform));
        }

        /**
         * Build a console.
         *
         * @return console
         */
        public Console build() {
            return new DefaultConsole(input, output, error);
        }
    }
}
