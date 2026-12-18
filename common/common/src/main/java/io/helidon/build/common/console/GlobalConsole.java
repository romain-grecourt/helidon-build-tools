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

import io.helidon.build.common.LazyValue;
import io.helidon.build.common.PrintStreams;
import io.helidon.build.common.ansi.Ansi;

final class GlobalConsole implements Console {
    static final Console INSTANCE = new GlobalConsole();

    private static final LazyValue<Console> FALLBACK = new LazyValue<>(() -> Console.builder()
            .input(Console.Input.create(new FileInputStream(FileDescriptor.in)))
            .output(Console.Output.create(PrintStreams.STDOUT, Ansi.global()))
            .error(Console.Output.create(PrintStreams.STDERR, Ansi.global()))
            .build());
    private static final ThreadLocal<Deque<Scope>> BINDINGS = ThreadLocal.withInitial(() -> {
        Deque<Scope> stack = new ArrayDeque<>();
        stack.push(new Scope(FALLBACK.get()));
        return stack;
    });

    private GlobalConsole() {
    }

    static Console.Binding bind(Console console) {
        Scope scope = new Scope(Console.detach(console));
        BINDINGS.get().push(scope);
        return scope::close;
    }

    static Console current() {
        return BINDINGS.get().getFirst().console;
    }

    @Override
    public Console.Input in() {
        return current().in();
    }

    @Override
    public Console.Output out() {
        return current().out();
    }

    @Override
    public Console.Output err() {
        return current().err();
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
