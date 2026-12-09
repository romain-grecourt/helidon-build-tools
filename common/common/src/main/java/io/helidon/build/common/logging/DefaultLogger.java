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

import java.util.Objects;

import io.helidon.build.common.console.ConsoleOutput;

final class DefaultLogger extends BaseLogger {
    private final Formatter outFormatter;
    private final Formatter errFormatter;
    private final DefaultWriter writer;
    private volatile Level level;

    DefaultLogger(ConsoleOutput out, ConsoleOutput err, Level level) {
        this.level = Objects.requireNonNull(level);
        this.outFormatter = Formatter.of(out.ansi());
        this.errFormatter = Formatter.of(err.ansi());
        this.writer = new DefaultWriter(out, err);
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
    public String format(Level level, Throwable thrown, String message, Object... args) {
        Formatter formatter = level.ordinal() < Level.WARN.ordinal() ? outFormatter : errFormatter;
        return formatter.format(level, thrown, message, args);
    }

    @Override
    public void write(Level level, Throwable thrown, String message) {
        writer.write(level, thrown, message);
    }
}
