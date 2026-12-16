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

import java.io.PrintStream;
import java.util.List;

import io.helidon.build.common.ansi.AnsiState;

/**
 * Simple logger.
 */
public interface Logger {

    /**
     * System property used to initialize the global logging level.
     */
    String LEVEL_PROPERTY = "log.level";

    /**
     * Get the stable global logger with dynamic rendering configuration.
     *
     * @return global logger
     */
    static Logger global() {
        return GlobalLogger.INSTANCE;
    }

    /**
     * Bind a diagnostic backend to this thread.
     *
     * @param logger backend, or the global logger to retain its current selection
     * @return binding, which must be closed on this thread in reverse order
     */
    static Binding bind(Logger logger) {
        return GlobalLogger.bind(logger);
    }

    /**
     * Get the resolved backend for a thread handoff. The process backend retains its shared
     * level and live ANSI policy.
     *
     * @return current backend
     */
    static Logger current() {
        return GlobalLogger.current();
    }

    /**
     * Thread-confined logger scope.
     */
    interface Binding extends AutoCloseable {
        @Override
        void close();
    }

    /**
     * Create a plain-text logger with borrowed destinations and an independent level.
     *
     * @param out standard output
     * @param err standard error
     * @param level initial level
     * @return scoped logger
     */
    static Logger create(PrintStream out, PrintStream err, Level level) {
        return create(out, err, level, false);
    }

    /**
     * Create a logger with borrowed destinations, a fixed rendering mode, and an independent level.
     *
     * @param out standard output
     * @param err standard error
     * @param level initial level
     * @param ansi whether to render ANSI styles
     * @return scoped logger
     */
    static Logger create(PrintStream out, PrintStream err, Level level, boolean ansi) {
        return new DefaultLogger(out, err, level, () -> ansi);
    }

    /**
     * Create an inactive thread-scoped recorder.
     *
     * @param level minimum captured level
     * @return recorder
     */
    static Recorder recorder(Level level) {
        return new DefaultRecorder(level);
    }

    /**
     * Get the visible logging threshold.
     *
     * @return level
     */
    Level level();

    /**
     * Set this logger's visible threshold.
     *
     * @param level level
     * @return this logger
     */
    Logger level(Level level);

    /**
     * Determine whether a level meets this logger's visible threshold.
     *
     * @param level entry level
     * @return whether enabled
     */
    default boolean isEnabled(Level level) {
        return level.ordinal() >= level().ordinal();
    }

    /**
     * Log a message at DEBUG level.
     *
     * @param message The message.
     * @param args    The message args.
     */
    default void debug(String message, Object... args) {
        log(Level.DEBUG, message, args);
    }

    /**
     * Log a message at VERBOSE level.
     *
     * @param message The message.
     * @param args    The message args.
     */
    default void verbose(String message, Object... args) {
        log(Level.VERBOSE, message, args);
    }

    /**
     * Log an empty message at INFO level.
     */
    default void info() {
        log(Level.INFO, "");
    }

    /**
     * Log a message at INFO level.
     *
     * @param message The message.
     * @param args    The message args.
     */
    default void info(String message, Object... args) {
        log(Level.INFO, message, args);
    }

    /**
     * Log a message at WARNING level.
     *
     * @param message The message.
     * @param args    The message args.
     */
    default void warn(String message, Object... args) {
        log(Level.WARN, message, args);
    }

    /**
     * Log a warning message with associated throwable.
     *
     * @param thrown  The throwable.
     * @param message Message to be logged.
     * @param args    Format string arguments.
     */
    default void warn(Throwable thrown, String message, Object... args) {
        log(Level.WARN, thrown, message, args);
    }

    /**
     * Log a message at ERROR level.
     *
     * @param message The message.
     * @param args    The message args.
     */
    default void error(String message, Object... args) {
        log(Level.ERROR, message, args);
    }

    /**
     * Log a message at ERROR level with associated throwable.
     *
     * @param thrown  The throwable.
     * @param message The message.
     * @param args    The message args.
     */
    default void error(Throwable thrown, String message, Object... args) {
        log(Level.ERROR, thrown, message, args);
    }

    /**
     * Log the message.
     *
     * @param level   The level.
     * @param message The message.
     * @param args    The message args.
     */
    default void log(Level level, String message, Object... args) {
        log(level, null, message, args);
    }

    /**
     * Log the message and throwable.
     *
     * @param level   The level.
     * @param thrown  The throwable. May be {@code null}.
     * @param message The message.
     * @param args    The message args.
     */
    void log(Level level, Throwable thrown, String message, Object... args);

    /**
     * Logging levels, in increasing order of severity.
     */
    enum Level {
        /**
         * Debug level.
         */
        DEBUG,
        /**
         * Verbose level.
         */
        VERBOSE,
        /**
         * Info level.
         */
        INFO,
        /**
         * Warning level.
         */
        WARN,
        /**
         * Error level.
         */
        ERROR;

        /**
         * The initial level.
         *
         * @return Level
         */
        public static Level initial() {
            return Level.valueOf(System.getProperty(LEVEL_PROPERTY, "info").toUpperCase(java.util.Locale.ROOT));
        }
    }

    /**
     * Log formatter.
     */
    interface Formatter {

        /**
         * Get an instance that reflects the process ANSI mode.
         *
         * @return RichText
         */
        static Formatter current() {
            return of(AnsiState.enabled());
        }

        /**
         * Get a formatter for a fixed rendering mode.
         * @param ansi ANSI mode
         * @return formatter
         */
        static Formatter of(boolean ansi) {
            return ansi ? AnsiFormatter.get() : PlainFormatter.get();
        }

        /**
         * Format an entry.
         *
         * @param level   entry level
         * @param thrown  exception thrown, may be {@code null}
         * @param message message, never {@code null}
         * @param args    message arguments
         * @return Formatted message
         */
        String format(Level level, Throwable thrown, String message, Object... args);
    }

    /**
     * Log writer.
     */
    interface Writer {

        /**
         * Write a formatted entry.
         *
         * @param level   entry level
         * @param thrown  exception thrown, may be {@code null}
         * @param message formatted message
         */
        void write(Level level, Throwable thrown, String message);
    }

    /**
     * Thread-scoped log capture. Reads drain the captured entries.
     */
    interface Recorder extends AutoCloseable {

        /**
         * Start recording on the current thread.
         *
         * @return this recorder
         */
        Recorder start();

        /**
         * Get the minimum captured level.
         *
         * @return level
         */
        Level level();

        /**
         * Add an entry directly.
         *
         * @param entry entry
         */
        void addEntry(String entry);

        /**
         * Drain the captured entries.
         *
         * @return entries
         */
        List<String> entries();

        /**
         * Drain the captured lines.
         *
         * @return lines
         */
        List<String> lines();

        /**
         * Drain the captured output.
         *
         * @return output
         */
        String output();

        @Override
        void close();
    }
}
