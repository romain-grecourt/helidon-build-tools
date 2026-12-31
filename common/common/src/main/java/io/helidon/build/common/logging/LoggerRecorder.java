/*
 * Copyright (c) 2021, 2026 Oracle and/or its affiliates.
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

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.locks.ReentrantLock;

import io.helidon.build.common.Lists;

/**
 * Logger decorator that records formatted entries while forwarding log calls.
 */
public final class LoggerRecorder implements Logger {
    private final Logger delegate;
    private final Formatter formatter;
    private final Level threshold;
    private final List<String> entries = new ArrayList<>();
    private final ReentrantLock lock = new ReentrantLock();

    private LoggerRecorder(Logger delegate, Formatter formatter, Level threshold) {
        this.delegate = delegate;
        this.formatter = Objects.requireNonNull(formatter);
        this.threshold = Objects.requireNonNull(threshold);
    }

    /**
     * Create a recorder with a capture threshold independent of the delegate's level.
     * For {@link Logger#global()}, use {@link Logger#current()} as the delegate.
     *
     * @param delegate logger to forward to
     * @param formatter formatter for captured entries
     * @param threshold minimum recorded level
     * @return recording logger
     */
    public static LoggerRecorder create(Logger delegate, Formatter formatter, Level threshold) {
        return new LoggerRecorder(Logger.detach(delegate), formatter, threshold);
    }

    @Override
    public Level level() {
        return delegate.level();
    }

    @Override
    public Logger level(Level level) {
        delegate.level(level);
        return this;
    }

    @Override
    public void log(Level level, Throwable thrown, String message, Object... args) {
        if (level.ordinal() >= threshold.ordinal()) {
            addEntry(formatter.format(level, thrown, message == null ? "<null>" : message, args));
        }
        delegate.log(level, thrown, message, args);
    }

    /**
     * Drain captured entries.
     *
     * @return captured entries
     */
    public List<String> entries() {
        lock.lock();
        try {
            return Lists.drain(entries);
        } finally {
            lock.unlock();
        }
    }

    /**
     * Drain captured text.
     *
     * @return captured text
     */
    public String output() {
        List<String> captured = entries();
        String eol = System.lineSeparator();
        return captured.isEmpty() ? "" : String.join(eol, captured) + eol;
    }

    private void addEntry(String entry) {
        lock.lock();
        try {
            entries.add(entry);
        } finally {
            lock.unlock();
        }
    }
}
