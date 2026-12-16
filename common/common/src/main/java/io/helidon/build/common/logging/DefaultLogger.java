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

import java.io.PrintStream;
import java.util.Objects;
import java.util.function.BooleanSupplier;

final class DefaultLogger extends BaseLogger {
    private final BooleanSupplier ansi;
    private final DefaultWriter writer;
    private volatile Level level;

    DefaultLogger(PrintStream out, PrintStream err, Level level, BooleanSupplier ansi) {
        this.level = Objects.requireNonNull(level);
        this.ansi = ansi;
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
        return Formatter.of(ansi.getAsBoolean()).format(level, thrown, message, args);
    }

    @Override
    public void write(Level level, Throwable thrown, String message) {
        writer.write(level, thrown, message);
    }
}
