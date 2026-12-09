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
import java.io.Reader;

import io.helidon.build.common.ansi.Ansi;
import io.helidon.build.common.ansi.PlainText;

/**
 * Coordinated input, output, and rendering for one execution context.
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
     * Bind a console to this thread until the returned scope is closed.
     *
     * @param console console
     * @return binding, which must be closed on this thread in reverse order
     */
    static Binding bind(Console console) {
        return GlobalConsole.bind(console);
    }

    /**
     * Create an independent builder with exhausted input, discarded output, ANSI disabled,
     * and an empty recorder. No global configuration is consulted.
     *
     * @return builder
     */
    static Builder builder() {
        return DefaultConsole.builder();
    }

    /**
     * Get coordinated input.
     *
     * @return input
     */
    ConsoleInput in();

    /**
     * Get standard output.
     *
     * @return output
     */
    ConsoleOutput out();

    /**
     * Get standard error.
     *
     * @return error output
     */
    ConsoleOutput err();

    /**
     * Test whether ANSI rendering is enabled.
     *
     * @return ANSI mode
     */
    boolean ansi();

    /**
     * Get a console for use independently of later bindings or rendering configuration changes.
     * Fixed consoles return themselves. Dynamic implementations must override this method to
     * capture their selection and settings. The process fallback captures ANSI mode while sharing
     * input and output destinations.
     *
     * @return detached console
     */
    default Console detach() {
        return this;
    }

    /**
     * Get the passive recorder, or a no-op recorder for ordinary consoles.
     *
     * @return recorder
     */
    default ConsoleRecorder recorder() {
        return ConsoleRecorder.empty();
    }

    /**
     * Render using this console's ANSI mode.
     *
     * @param text text
     * @return rendered text
     */
    default String render(String text) {
        if (ansi()) {
            return Ansi.get().render(text);
        }
        return PlainText.get().render(text);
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
     * Console builder.
     */
    interface Builder {
        /**
         * Replace this builder's configuration with a detached capture of the source console.
         * Capture input, destinations, ANSI mode, and recorder immediately.
         * Built consoles share input, destinations, and recording.
         * Subsequent setters override individual captured values.
         *
         * @param source source console
         * @return this builder
         */
        Builder from(Console source);

        /**
         * Set borrowed input.
         *
         * @param value input stream
         * @return this builder
         */
        Builder input(InputStream value);

        /**
         * Set borrowed character input, encoded as UTF-8 for raw consumers.
         *
         * @param value reader
         * @return this builder
         */
        Builder input(Reader value);

        /**
         * Share coordinated input.
         *
         * @param value input
         * @return this builder
         */
        Builder input(ConsoleInput value);

        /**
         * Set borrowed standard output.
         *
         * @param value destination
         * @return this builder
         */
        Builder output(OutputStream value);

        /**
         * Set standard output.
         *
         * @param value destination
         * @return this builder
         */
        Builder output(ConsoleOutput value);

        /**
         * Set borrowed standard error.
         *
         * @param value destination
         * @return this builder
         */
        Builder error(OutputStream value);

        /**
         * Set standard error.
         *
         * @param value destination
         * @return this builder
         */
        Builder error(ConsoleOutput value);

        /**
         * Set ANSI mode.
         *
         * @param value ANSI mode
         * @return this builder
         */
        Builder ansi(boolean value);

        /**
         * Select the recorder shared by subsequent builds, replacing any prior selection.
         * A new recorder starts a new capture; reusing a recorder retains its collected text.
         * An empty recorder adds no capture to borrowed destinations.
         *
         * @param value recorder
         * @return this builder
         */
        Builder recorder(ConsoleRecorder value);

        /**
         * Build a console.
         *
         * @return console
         */
        Console build();
    }
}
