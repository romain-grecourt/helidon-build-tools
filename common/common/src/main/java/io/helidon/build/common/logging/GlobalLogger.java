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

import io.helidon.build.common.LazyValue;
import io.helidon.build.common.PrintStreams;

final class GlobalLogger implements Logger {
    static final Logger INSTANCE = new GlobalLogger();
    private static final LazyValue<Logger> PROCESS = new LazyValue<>(() -> create(Level.initial()));
    private static final ThreadLocal<Deque<Scope>> BINDINGS = ThreadLocal.withInitial(() -> {
        Deque<Scope> stack = new ArrayDeque<>();
        stack.push(new Scope(PROCESS.get()));
        return stack;
    });

    private GlobalLogger() {
    }

    static Logger create(Level level) {
        return Logger.create(PrintStreams.STDOUT, PrintStreams.STDERR, level, Formatter.global());
    }

    static Binding bind(Logger logger) {
        Objects.requireNonNull(logger);
        if (logger == INSTANCE) {
            logger = current();
        }
        Scope scope = new Scope(logger);
        BINDINGS.get().push(scope);
        return scope::close;
    }

    static Logger current() {
        return BINDINGS.get().getFirst().logger;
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
            if (stack.size() == 1) {
                BINDINGS.remove();
            }
        }
    }
}
