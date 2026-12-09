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
package io.helidon.build.common.logging;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Objects;

import io.helidon.build.common.console.Console;
import io.helidon.build.common.console.ConsoleOutput;

final class GlobalLogger implements Logger {
    private static final ThreadLocal<Deque<Scope>> BINDINGS = ThreadLocal.withInitial(ArrayDeque::new);
    static final Logger INSTANCE = new GlobalLogger();

    private GlobalLogger() {
    }

    static Logger current() {
        Scope scope = BINDINGS.get().peekFirst();
        return scope == null ? DefaultHolder.INSTANCE : scope.logger;
    }

    static Binding bind(Logger logger) {
        Objects.requireNonNull(logger, "logger is null");
        Scope scope = new Scope(logger == INSTANCE ? current() : logger);
        BINDINGS.get().push(scope);
        return scope::close;
    }

    static Logger capture(Logger logger) {
        Objects.requireNonNull(logger, "logger is null");
        Logger selected = logger == INSTANCE ? current() : logger;
        return selected instanceof LiveLogger ? Logger.create(Console.global(), selected.level()) : selected;
    }

    @Override
    public Level level() {
        return current().level();
    }

    @Override
    public Logger level(Level level) {
        current().level(level);
        return this;
    }

    @Override
    public boolean isEnabled(Level level) {
        return current().isEnabled(level);
    }

    @Override
    public void log(Level level, Throwable thrown, String message, Object... args) {
        current().log(level, thrown, message, args);
    }

    private static final class DefaultHolder {
        private static final Logger INSTANCE = new LiveLogger();
    }

    private static final class LiveLogger extends BaseLogger {
        private volatile Level level = Level.initial();

        @Override
        public Level level() {
            return level;
        }

        @Override
        public Logger level(Level level) {
            this.level = Objects.requireNonNull(level, "level is null");
            return this;
        }

        @Override
        public String format(Level level, Throwable thrown, String message, Object... args) {
            return Formatter.of(channel(level).ansi()).format(level, thrown, message, args);
        }

        @Override
        public void write(Level level, Throwable thrown, String message) {
            ConsoleOutput output = channel(level);
            output.println(message);
            output.flush();
        }

        private ConsoleOutput channel(Level level) {
            Console console = Console.global();
            return level.ordinal() < Level.WARN.ordinal() ? console.out() : console.err();
        }
    }

    private static final class Scope {
        private final Logger logger;
        private boolean closed;

        Scope(Logger logger) {
            this.logger = logger;
        }

        void close() {
            if (closed) {
                throw new IllegalStateException("Already closed");
            }
            Deque<Scope> stack = BINDINGS.get();
            if (stack.peekFirst() != this) {
                throw new IllegalStateException("Scope mismatch");
            }
            stack.removeFirst();
            closed = true;
            if (stack.isEmpty()) {
                BINDINGS.remove();
            }
        }
    }
}
