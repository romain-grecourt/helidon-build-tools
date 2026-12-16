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

import java.io.FileDescriptor;
import java.io.FileInputStream;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Objects;

import io.helidon.build.common.PrintStreams;
import io.helidon.build.common.ansi.AnsiState;

final class GlobalConsole implements Console {
    private static final FallbackConsole PROCESS = new FallbackConsole();
    private static final ThreadLocal<Deque<Scope>> BINDINGS = ThreadLocal.withInitial(() -> {
        Deque<Scope> stack = new ArrayDeque<>();
        stack.push(new Scope(PROCESS));
        return stack;
    });
    static final Console INSTANCE = new GlobalConsole();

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
        return current().in();
    }

    @Override
    public ConsoleOutput out() {
        return current().out();
    }

    @Override
    public ConsoleOutput err() {
        return current().err();
    }

    @Override
    public boolean ansi() {
        return current().ansi();
    }

    @Override
    public ConsoleRecorder recorder() {
        return current().recorder();
    }

    private static final class FallbackConsole implements Console {
        private final ConsoleInput input = ConsoleInput.create(new FileInputStream(FileDescriptor.in));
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
