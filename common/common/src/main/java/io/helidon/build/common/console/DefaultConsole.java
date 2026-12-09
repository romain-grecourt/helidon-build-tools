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
package io.helidon.build.common.console;

import java.io.InputStream;
import java.io.OutputStream;
import java.io.Reader;
import java.util.Objects;

final class DefaultConsole implements Console {
    private final ConsoleInput input;
    private final ConsoleOutput output;
    private final ConsoleOutput error;
    private final ConsoleRecorder recorder;
    private final boolean ansi;

    private DefaultConsole(Builder builder) {
        this.input = builder.input == null ? ConsoleInput.empty() : builder.input;
        this.ansi = builder.ansi;
        this.recorder = builder.recorder;
        this.output = ConsoleOutput.rendering(recorder.attach(builder.output, false), this::ansi);
        this.error = ConsoleOutput.rendering(recorder.attach(builder.error, true), this::ansi);
    }

    static Builder builder() {
        return new Builder();
    }

    @Override
    public ConsoleInput in() {
        return input;
    }

    @Override
    public ConsoleOutput out() {
        return output;
    }

    @Override
    public ConsoleOutput err() {
        return error;
    }

    @Override
    public ConsoleRecorder recorder() {
        return recorder;
    }

    @Override
    public boolean ansi() {
        return ansi;
    }

    static final class Builder implements Console.Builder {
        private ConsoleInput input;
        private ConsoleOutput output;
        private ConsoleOutput error;
        private boolean ansi;
        private ConsoleRecorder recorder = ConsoleRecorder.empty();

        private Builder() {
            output(OutputStream.nullOutputStream());
            error(OutputStream.nullOutputStream());
        }

        @Override
        public Builder from(Console source) {
            Console console = Objects.requireNonNull(source).detach();
            input = console.in().unwrap();
            output = console.out().unwrap();
            error = console.err().unwrap();
            ansi(console.ansi());
            recorder = console.recorder();
            return this;
        }

        @Override
        public Builder input(InputStream value) {
            input = ConsoleInput.create(Objects.requireNonNull(value));
            return this;
        }

        @Override
        public Builder input(Reader value) {
            input = ConsoleInput.create(new ReaderStream(Objects.requireNonNull(value)));
            return this;
        }

        @Override
        public Builder input(ConsoleInput value) {
            input = Objects.requireNonNull(value).unwrap();
            return this;
        }

        @Override
        public Builder output(OutputStream value) {
            Objects.requireNonNull(value);
            return output(ConsoleOutput.create(value));
        }

        @Override
        public Builder output(ConsoleOutput value) {
            output = Objects.requireNonNull(value).unwrap();
            return this;
        }

        @Override
        public Builder error(OutputStream value) {
            Objects.requireNonNull(value);
            return error(ConsoleOutput.create(value));
        }

        @Override
        public Builder error(ConsoleOutput value) {
            error = Objects.requireNonNull(value).unwrap();
            return this;
        }

        @Override
        public Builder ansi(boolean value) {
            ansi = value;
            return this;
        }

        @Override
        public Builder recorder(ConsoleRecorder value) {
            recorder = Objects.requireNonNull(value);
            return this;
        }

        @Override
        public DefaultConsole build() {
            return new DefaultConsole(this);
        }
    }
}
