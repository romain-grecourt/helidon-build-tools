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

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.function.Supplier;

import io.helidon.build.common.logging.Logger;

abstract class ForwardingConsole implements Console {
    private final Input input = new ForwardingInput();
    private final Output output = new ForwardingOutput(false);
    private final Output error = new ForwardingOutput(true);
    private final Logger logger = new ForwardingLogger();

    abstract Console resolve();

    static Input input(Input value) {
        while (value instanceof ForwardingInput) {
            value = ((ForwardingInput) value).input();
        }
        return value;
    }

    static Input input(InputStream value) {
        if (value instanceof RawInput) {
            return input(((RawInput) value).input.get());
        }
        return new ConsoleInput(value);
    }

    static Output output(Output value) {
        while (value instanceof ForwardingOutput) {
            value = ((ForwardingOutput) value).channel();
        }
        return value;
    }

    static OutputStream output(OutputStream value) {
        return value instanceof RawOutput ? output(((RawOutput) value).channel.get()).raw() : value;
    }

    static Logger logger(Logger value) {
        while (value instanceof ForwardingLogger) {
            value = ((ForwardingLogger) value).logger();
        }
        return value;
    }

    @Override
    public Input in() {
        return input;
    }

    @Override
    public Output out() {
        return output;
    }

    @Override
    public Output err() {
        return error;
    }

    @Override
    public boolean ansi() {
        return resolve().ansi();
    }

    @Override
    public Logger logger() {
        return logger;
    }

    @Override
    public Recorder recorder() {
        return resolve().recorder();
    }

    private final class ForwardingInput implements Input {
        private final InputStream raw = new RawInput(this::input);

        private Input input() {
            return resolve().in();
        }

        @Override
        public InputStream raw() {
            return raw;
        }

        @Override
        public String readLine() throws IOException {
            return input().readLine();
        }

        @Override
        public InputStream openStream() {
            return input().openStream();
        }
    }

    private final class ForwardingOutput implements Output {
        private final boolean error;
        private final PrintStream raw = new RawOutput(this::channel);

        private ForwardingOutput(boolean error) {
            this.error = error;
        }

        private Output channel() {
            Console console = resolve();
            return error ? console.err() : console.out();
        }

        @Override
        public PrintStream raw() {
            return raw;
        }

        @Override
        public OutputStream openStream() {
            return channel().openStream();
        }

        @Override
        public String render(String text) {
            return channel().render(text);
        }

        @Override
        public void print(String text) {
            channel().print(text);
        }

        @Override
        public void println(String text) {
            channel().println(text);
        }
    }

    private final class ForwardingLogger implements Logger {
        private Logger logger() {
            return resolve().logger();
        }

        @Override
        public Level level() {
            return logger().level();
        }

        @Override
        public Logger level(Level level) {
            logger().level(level);
            return this;
        }

        @Override
        public void log(Level level, Throwable thrown, String message, Object... args) {
            logger().log(level, thrown, message, args);
        }
    }

    private static final class RawInput extends InputStream {
        private final Supplier<Input> input;

        RawInput(Supplier<Input> input) {
            this.input = input;
        }

        @Override
        public int read() throws IOException {
            return input.get().raw().read();
        }

        @Override
        public int read(byte[] bytes, int offset, int length) throws IOException {
            return input.get().raw().read(bytes, offset, length);
        }
    }

    private static final class RawOutput extends PrintStream {
        private final Supplier<Output> channel;

        private RawOutput(Supplier<Output> channel) {
            super(new OutputStream() {
                @Override
                public void write(int value) {
                    channel.get().raw().write(value);
                }

                @Override
                public void write(byte[] bytes, int offset, int length) {
                    channel.get().raw().write(bytes, offset, length);
                }

                @Override
                public void flush() {
                    channel.get().flush();
                }
            }, false, StandardCharsets.UTF_8);
            this.channel = channel;
        }

        @Override
        public void close() {
            flush();
        }
    }
}
