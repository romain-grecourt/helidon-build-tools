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

import java.io.IOException;
import java.io.OutputStream;
import java.io.PrintStream;
import java.io.UncheckedIOException;
import java.util.Objects;

import io.helidon.build.common.OutputStreams;

import static java.nio.charset.StandardCharsets.UTF_8;

/**
 * Logger that formats entries and sends them to a writer.
 */
public class DefaultLogger implements Logger {
    private final Writer writer;
    private final Formatter formatter;
    private volatile Level level;

    DefaultLogger(PrintStream out, PrintStream err, Level level, Formatter formatter) {
        this(new DefaultWriter(out, err), formatter, level);
    }

    /**
     * Create a logger with a writer and formatter and an initial level of {@link Level#INFO}.
     *
     * @param writer log writer
     * @param formatter log formatter
     */
    protected DefaultLogger(Writer writer, Formatter formatter) {
        this(writer, formatter, Level.INFO);
    }

    private DefaultLogger(Writer writer, Formatter formatter, Level level) {
        this.writer = Objects.requireNonNull(writer, "writer is null");
        this.formatter = Objects.requireNonNull(formatter, "formatter is null");
        this.level = Objects.requireNonNull(level);
    }

    @Override
    public Level level() {
        return level;
    }

    @Override
    public Logger level(Level level) {
        this.level = Objects.requireNonNull(level);
        return this;
    }

    @Override
    public void log(Level level, Throwable thrown, String message, Object... args) {
        Objects.requireNonNull(level, "level is null");
        if (isEnabled(level)) {
            if (message == null) {
                message = "<null>";
            } else if (args != null && args.length > 0) {
                for (int i = 0; i < args.length; i++) {
                    if (args[i] == null) {
                        args[i] = "<null>";
                    }
                }
                message = String.format(message, args);
            }
            String entry = formatter.format(level, thrown, message);
            writer.write(level, thrown, entry);
        }
    }

    private static final class DefaultWriter implements Writer {
        private final OutputStream out;
        private final OutputStream err;

        DefaultWriter(PrintStream out, PrintStream err) {
            this.out = OutputStreams.borrowed(out);
            this.err = OutputStreams.borrowed(err);
        }

        @Override
        public void write(Level level, Throwable thrown, String message) {
            OutputStream stream = level.ordinal() < Level.WARN.ordinal() ? out : err;
            try {
                stream.write((message + System.lineSeparator()).getBytes(UTF_8));
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }
    }
}
