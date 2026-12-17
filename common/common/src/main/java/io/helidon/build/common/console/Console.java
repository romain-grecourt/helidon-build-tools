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

import java.io.OutputStream;
import java.util.Objects;

import io.helidon.build.common.Unchecked.CheckedRunnable;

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
        return DefaultConsole.quiet();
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
     * Bind a console to this thread until the returned scope is closed.
     *
     * @param console console
     * @return binding, which must be closed on this thread in reverse order
     */
    static Binding bind(Console console) {
        return GlobalConsole.bind(console);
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
        try (Binding ignored = bind(console)) {
            action.run();
        }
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
    final class Builder {
        private ConsoleInput input = ConsoleInput.empty();
        private ConsoleOutput output = ConsoleOutput.create(OutputStream.nullOutputStream());
        private ConsoleOutput error = ConsoleOutput.create(OutputStream.nullOutputStream());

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
        public Builder input(ConsoleInput value) {
            input = Objects.requireNonNull(value);
            return this;
        }

        /**
         * Set borrowed standard output, retaining the current channel renderer.
         *
         * @param value destination
         * @return this builder
         */
        public Builder output(OutputStream value) {
            return output(ConsoleOutput.create(value, output.renderer()));
        }

        /**
         * Set standard output.
         *
         * @param value destination
         * @return this builder
         */
        public Builder output(ConsoleOutput value) {
            output = Objects.requireNonNull(value);
            return this;
        }

        /**
         * Set borrowed standard error, retaining the current channel renderer.
         *
         * @param value destination
         * @return this builder
         */
        public Builder error(OutputStream value) {
            return error(ConsoleOutput.create(value, error.renderer()));
        }

        /**
         * Set standard error.
         *
         * @param value destination
         * @return this builder
         */
        public Builder error(ConsoleOutput value) {
            error = Objects.requireNonNull(value);
            return this;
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
