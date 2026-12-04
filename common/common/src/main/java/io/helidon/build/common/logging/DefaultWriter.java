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

import io.helidon.build.common.PrintStreams;
import io.helidon.build.common.logging.Logger.Level;

/**
 * Default log writer implementation.
 */
class DefaultWriter implements Logger.Writer {

    private final PrintStream out;
    private final PrintStream err;

    DefaultWriter() {
        this.out = PrintStreams.STDOUT;
        this.err = PrintStreams.STDERR;
    }

    DefaultWriter(PrintStream out, PrintStream err) {
        this.out = out;
        this.err = err;
    }

    @Override
    public void write(Level level, Throwable thrown, String message) {
        PrintStream stream = level.ordinal() < Level.WARN.ordinal() ? out : err;
        stream.print(message + System.lineSeparator());
        stream.flush();
    }
}
