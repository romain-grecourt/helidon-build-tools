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
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Objects;

import io.helidon.build.common.PrintStreams;

final class GlobalConsole implements Console {
    private static final ThreadLocal<Deque<Scope>> BINDINGS = ThreadLocal.withInitial(() -> {
        Deque<Scope> stack = new ArrayDeque<>();
        stack.push(new Scope(new FallBackConsole()));
        return stack;
    });
    static final Console INSTANCE = new GlobalConsole();

    private final ConsoleInput input = new ForwardingInput();
    private final ConsoleOutput output = new ForwardingOutput(false);
    private final ConsoleOutput error = new ForwardingOutput(true);

    private GlobalConsole() {
    }

    static Console.Binding bind(Console console) {
        Objects.requireNonNull(console);
        if (console == INSTANCE) {
            console = current();
        }
        Scope scope = new Scope(console);
        BINDINGS.get().push(scope);
        return scope::close;
    }

    static Console current() {
        return BINDINGS.get().getFirst().console;
    }

    @Override
    public Console detach() {
        return current().detach();
    }

    @Override
    public ConsoleInput in() {
        return input;
    }

    @Override
    public ConsoleOutput out() {
        return output;
    }

    @Override
    public ConsoleOutput err() {
        return error;
    }

    @Override
    public boolean ansi() {
        return current().ansi();
    }

    @Override
    public ConsoleRecorder recorder() {
        return current().recorder();
    }

    private static final class FallBackConsole implements Console {
        private final ConsoleInput input = ConsoleInput.create(System.in, true);
        private final ConsoleOutput output = ConsoleOutput.rendering(ConsoleOutput.create(PrintStreams.STDOUT), this::ansi);
        private final ConsoleOutput error = ConsoleOutput.rendering(ConsoleOutput.create(PrintStreams.STDERR), this::ansi);

        @Override
        public ConsoleInput in() {
            return input;
        }

        @Override
        public ConsoleOutput out() {
            return output;
        }

        @Override
        public ConsoleOutput err() {
            return error;
        }

        @Override
        public boolean ansi() {
            return AnsiState.enabled();
        }

        @Override
        public Console detach() {
            return Console.builder()
                    .input(input)
                    .output(output)
                    .error(error)
                    .ansi(ansi())
                    .build();
        }
    }

    private static final class ForwardingInput extends ConsoleInput {
        ConsoleInput delegate() {
            return current().in();
        }

        @Override
        ConsoleInput unwrap() {
            return delegate().unwrap();
        }

        @Override
        public int read() throws IOException {
            return delegate().read();
        }

        @Override
        public int read(byte[] bytes, int offset, int length) throws IOException {
            return delegate().read(bytes, offset, length);
        }

        @Override
        public String readLine() throws IOException {
            return delegate().readLine();
        }

        @Override
        public InputStream stream() {
            return delegate().stream();
        }

        @Override
        public boolean inheritable() {
            return delegate().inheritable();
        }

        @Override
        public boolean exhausted() {
            return delegate().exhausted();
        }
    }

    private static final class ForwardingOutput extends ConsoleOutput {
        private final boolean error;

        ForwardingOutput(boolean error) {
            this.error = error;
        }

        @Override
        ConsoleOutput unwrap() {
            return delegate().unwrap();
        }

        @Override
        public boolean ansi() {
            return delegate().ansi();
        }

        @Override
        public void print(String text) {
            delegate().print(text);
        }

        @Override
        public void render(String text) {
            delegate().render(text);
        }

        @Override
        public void renderLine(String text) {
            delegate().renderLine(text);
        }

        @Override
        public void flush() {
            delegate().flush();
        }

        ConsoleOutput delegate() {
            Console selected = current();
            return error ? selected.err() : selected.out();
        }
    }

    private static final class Scope {
        private final Console console;
        private boolean closed;

        Scope(Console console) {
            this.console = console;
        }

        void close() {
            if (closed) {
                throw new IllegalStateException("Already closed");
            }
            Deque<Scope> stack = BINDINGS.get();
            if (stack.getFirst() != this) {
                throw new IllegalStateException("Scope mismatch");
            }
            stack.removeFirst();
            closed = true;
            if (stack.size() == 1) {
                BINDINGS.remove();
            }
        }
    }
}
