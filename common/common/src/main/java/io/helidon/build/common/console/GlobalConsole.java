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

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Locale;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicInteger;

import io.helidon.build.common.PrintStreams;
import io.helidon.build.common.logging.Logger;

final class GlobalConsole extends ForwardingConsole {
    private static final AtomicInteger ANSI = new AtomicInteger();
    private static final Input INPUT = new ConsoleInput(System.in);
    private static final Console FALLBACK = new DefaultConsole(INPUT,
            ConsoleOutput.borrowed(PrintStreams.STDOUT), ConsoleOutput.borrowed(PrintStreams.STDERR),
            new DefaultConsole.Settings(initialLevel()),
            ConsoleRecorder.NONE) {
        @Override
        public boolean ansi() {
            return ansiEnabled();
        }

        @Override
        public Console detach() {
            return ABSENT;
        }

        @Override
        public Console recording() {
            return DefaultConsole.recording(ABSENT);
        }
    };
    private static final Console ABSENT = new ForwardingConsole() {
        @Override
        Console resolve() {
            return FALLBACK;
        }
    };
    private static final ThreadLocal<Deque<Scope>> BINDINGS = ThreadLocal.withInitial(ArrayDeque::new);
    static final Console INSTANCE = new GlobalConsole();

    private GlobalConsole() {
    }

    static Logger.Level initialLevel() {
        String level = System.getProperty(Logger.LEVEL_PROPERTY, "INFO").toUpperCase(Locale.ROOT);
        return Logger.Level.valueOf(level);
    }

    static Console effective() {
        Scope scope = BINDINGS.get().peek();
        return scope == null ? FALLBACK : scope.console;
    }

    static Console resolve(Console console) {
        while (console instanceof ForwardingConsole) {
            console = ((ForwardingConsole) console).resolve();
        }
        return console;
    }

    static Console snapshot(Console console) {
        console = resolve(Objects.requireNonNull(console));
        if (console instanceof DefaultConsole) {
            return ((DefaultConsole) console).snapshot();
        }
        DefaultConsole.Settings settings = new DefaultConsole.Settings(console.logger());
        if (console.ansi()) {
            return new AnsiConsole(console.in(), console.out(), console.err(), settings, console.recorder());
        }
        return new PlainTextConsole(console.in(), console.out(), console.err(), settings, console.recorder());
    }

    static Binding bind(Console console) {
        Scope scope = new Scope(resolve(Objects.requireNonNull(console)));
        BINDINGS.get().push(scope);
        return scope;
    }

    @Override
    Console resolve() {
        return effective();
    }

    @Override
    public Console detach() {
        Scope scope = BINDINGS.get().peek();
        return scope == null ? ABSENT : scope.console.detach();
    }

    static boolean ansiEnabled() {
        int state = ANSI.get();
        if (state == 0) {
            boolean resolved = "true".equalsIgnoreCase(System.getProperty("jansi.force"));
            if (!resolved) {
                String configured = System.getProperty(Console.ANSI_PROPERTY);
                resolved = "true".equalsIgnoreCase(configured);
                if (!resolved) {
                    if (!"false".equalsIgnoreCase(configured)) {
                        // ANSI is not explicitly configured
                        // enable it if the system console is interactive
                        resolved = System.console() != null;
                    }
                }
            }
            state = ANSI.compareAndExchange(0, resolved ? 1 : 2);
        }
        return state == 1;
    }

    static void enable() {
        ANSI.set(1);
    }

    static void disable() {
        ANSI.set(2);
    }

    static void resetConfiguration() {
        ANSI.set(0);
    }

    private static final class Scope implements Binding {
        private final Thread thread = Thread.currentThread();
        private final Console console;
        private boolean closed;

        private Scope(Console console) {
            this.console = console;
        }

        @Override
        public void close() {
            if (Thread.currentThread() != thread) {
                throw new IllegalStateException("Console binding must be closed on its owning thread");
            }
            Deque<Scope> stack = BINDINGS.get();
            if (closed || stack.peek() != this) {
                throw new IllegalStateException("Console bindings must be closed once in reverse order");
            }
            stack.pop();
            closed = true;
            if (stack.isEmpty()) {
                BINDINGS.remove();
            }
        }
    }
}
