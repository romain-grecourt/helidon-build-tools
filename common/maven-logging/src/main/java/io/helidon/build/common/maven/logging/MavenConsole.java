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
package io.helidon.build.common.maven.logging;

import java.io.IOException;
import java.io.OutputStream;
import java.util.Objects;

import io.helidon.build.common.OutputStreams;
import io.helidon.build.common.Unchecked.CheckedConsumer;
import io.helidon.build.common.ansi.Ansi;
import io.helidon.build.common.console.Console;

/**
 * Fixed console backed by a native Maven logger.
 */
public final class MavenConsole implements Console {
    private final Input input;
    private final Output output;
    private final Output error;

    /**
     * Capture the current input, rendering, and recording context.
     *
     * @param logger native Maven logger
     */
    public MavenConsole(org.codehaus.plexus.logging.Logger logger) {
        Objects.requireNonNull(logger, "logger is null");
        Console context = Console.current();
        this.input = context.in();
        this.output = new MavenOutput(context.out().renderer(), logger::info);
        this.error = new MavenOutput(context.err().renderer(), logger::warn);
    }

    @Override
    public Console.Input in() {
        return input;
    }

    @Override
    public Console.Output out() {
        return output;
    }

    @Override
    public Console.Output err() {
        return error;
    }

    private static final class MavenOutput implements Output {
        private final CheckedConsumer<String, IOException> writeLine;
        private final Output direct;

        private MavenOutput(Ansi renderer, CheckedConsumer<String, IOException> writeLine) {
            this.writeLine = writeLine;
            this.direct = Output.create(OutputStreams.lines(writeLine), renderer);
        }

        @Override
        public void print(String text) {
            direct.print(text);
        }

        @Override
        public void flush() {
            direct.flush();
        }

        @Override
        public OutputStream destination() {
            return direct.destination();
        }

        @Override
        public OutputStream outputStream() {
            return OutputStreams.lines(writeLine);
        }

        @Override
        public Ansi renderer() {
            return direct.renderer();
        }
    }
}
