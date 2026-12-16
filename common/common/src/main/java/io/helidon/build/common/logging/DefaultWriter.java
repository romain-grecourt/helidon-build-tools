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

import io.helidon.build.common.OutputStreams;
import io.helidon.build.common.logging.Logger.Level;
import io.helidon.build.common.logging.Logger.Writer;

import static java.nio.charset.StandardCharsets.UTF_8;

/**
 * Default log writer implementation.
 */
final class DefaultWriter implements Writer {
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
