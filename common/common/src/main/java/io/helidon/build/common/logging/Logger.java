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
import java.util.Locale;
import java.util.Objects;

import io.helidon.build.common.Ambient;
import io.helidon.build.common.PrintStreams;
import io.helidon.build.common.Unchecked.CheckedRunnable;
import io.helidon.build.common.Unchecked.CheckedSupplier;
import io.helidon.build.common.ansi.AnsiState;

/**
 * Simple logger.
 * Log calls and their callbacks use a null throwable for entries without a cause.
 * The built-in logger accepts null text and format arguments for diagnostics.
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
     * Run an action with the selected logger bound to this thread.
     *
     * @param logger logger
     * @param action action
     * @param <E> checked exception type
     * @throws E if the action fails
     */
    static <E extends Exception> void runWith(Logger logger, CheckedRunnable<E> action) throws E {
        Ambient.runWith(Ambient.of(detach(logger)), action);
    }

    /**
     * Run a task with the selected logger bound to this thread and return its result.
     *
     * @param logger logger
     * @param task task
     * @param <T> result type
     * @param <E> checked exception type
     * @return the task's result, which may be {@code null} for a void callback
     * @throws E if the task fails
     */
    static <T, E extends Exception> T callWith(Logger logger, CheckedSupplier<T, E> task) throws E {
        return Ambient.callWith(Ambient.of(detach(logger)), task);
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
     * Resolve the global logger to the calling thread's current logger.
     * Explicit loggers are returned as supplied.
     *
     * @param logger logger to resolve
     * @return resolved logger
     * @throws NullPointerException if the logger is null
     */
    static Logger detach(Logger logger) {
        return logger == global() ? current() : Objects.requireNonNull(logger);
    }

    /**
     * Create a logger with process-default destinations, live ANSI policy, and an independent level.
     *
     * @param level initial level
     * @return logger
     */
    static Logger create(Level level) {
        return Logger.create(PrintStreams.STDOUT, PrintStreams.STDERR, level, Formatter.global());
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
        return create(out, err, level, Formatter.plain());
    }

    /**
     * Create a logger with borrowed destinations, the supplied formatter, and an independent level.
     *
     * @param out standard output
     * @param err standard error
     * @param level initial level
     * @param formatter log formatter
     * @return scoped logger
     */
    static Logger create(PrintStream out, PrintStream err, Level level, Formatter formatter) {
        return new DefaultLogger(out, err, level, formatter);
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
     * @param thrown  the throwable, or {@code null} when there is no cause
     * @param message the message, or {@code null} to log {@code "<null>"}
     * @param args    format arguments, or {@code null} to log the message verbatim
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
            return Level.valueOf(System.getProperty(LEVEL_PROPERTY, "info").toUpperCase(Locale.ROOT));
        }
    }

    /**
     * Log formatter.
     */
    @FunctionalInterface
    interface Formatter {

        /**
         * Get the formatter that emits ANSI styles.
         *
         * @return ANSI formatter
         */
        static Formatter ansi() {
            return Formatters.ANSI;
        }

        /**
         * Get the plain-text formatter.
         *
         * @return plain formatter
         */
        static Formatter plain() {
            return Formatters.PLAIN;
        }

        /**
         * Select a formatter using the current process ANSI mode.
         *
         * @return selected formatter
         */
        static Formatter current() {
            return AnsiState.enabled() ? ansi() : plain();
        }

        /**
         * Get the process formatter, which selects the ANSI mode on each call.
         *
         * @return process formatter
         */
        static Formatter global() {
            return Formatters.GLOBAL;
        }

        /**
         * Format an entry.
         *
         * @param level   entry level
         * @param thrown  exception thrown, or {@code null} when there is no cause
         * @param message message, never {@code null}
         * @param args    message arguments, or {@code null} when formatting is unnecessary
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
         * @param thrown  exception thrown, or {@code null} when there is no cause
         * @param message formatted message
         */
        void write(Level level, Throwable thrown, String message);
    }
}
