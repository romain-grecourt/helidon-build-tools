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
import java.io.OutputStream;
import java.io.PrintStream;
import java.io.UncheckedIOException;
import java.util.Objects;
import java.util.concurrent.locks.ReentrantLock;

import io.helidon.build.common.OutputStreams;
import io.helidon.build.common.PrintStreams;
import io.helidon.build.common.ansi.Ansi;

/**
 * Console decorator with thread-safe snapshots of emitted output.
 */
public final class ConsoleRecorder implements Console {
    private final Console.Input in;
    private final Console.Output out;
    private final Console.Output error;
    private final ReentrantLock lock = new ReentrantLock();
    private final StringBuilder combined = new StringBuilder();
    private final StringBuilder stdout = new StringBuilder();
    private final StringBuilder stderr = new StringBuilder();

    private ConsoleRecorder(Console console) {
        in = console.in();
        out = new RecordingOutput(console.out(), stdout);
        error = new RecordingOutput(console.err(), stderr);
    }

    /**
     * Decorate the selected console, retaining its channels across binding changes.
     *
     * @param console console to record
     * @return recording console
     */
    public static ConsoleRecorder create(Console console) {
        return new ConsoleRecorder(Console.detach(console));
    }

    @Override
    public Console.Input in() {
        return in;
    }

    @Override
    public Console.Output out() {
        return out;
    }

    @Override
    public Console.Output err() {
        return error;
    }

    /**
     * Get captured standard output.
     *
     * @return standard output snapshot
     */
    public String stdOut() {
        lock.lock();
        try {
            return stdout.toString();
        } finally {
            lock.unlock();
        }
    }

    /**
     * Get captured standard error.
     *
     * @return standard error snapshot
     */
    public String stdErr() {
        lock.lock();
        try {
            return stderr.toString();
        } finally {
            lock.unlock();
        }
    }

    /**
     * Get captured output in observed order across both channels.
     *
     * @return combined snapshot
     */
    public String output() {
        lock.lock();
        try {
            return combined.toString();
        } finally {
            lock.unlock();
        }
    }

    private final class RecordingOutput implements Console.Output {
        private final Console.Output channel;
        private final StringBuilder buf;

        RecordingOutput(Console.Output channel, StringBuilder buf) {
            this.channel = channel;
            this.buf = buf;
        }

        @Override
        public void print(String text) {
            String value = String.valueOf(text);
            lock.lock();
            try {
                channel.print(value);
                buf.append(value);
                combined.append(value);
            } finally {
                lock.unlock();
            }
        }

        @Override
        public void flush() {
            channel.flush();
        }

        @Override
        public OutputStream outputStream() {
            return new RecordingStream(channel.outputStream(), buf);
        }

        @Override
        public PrintStream printStream() {
            return PrintStreams.unchecked(new RecordingStream(channel.printStream(), buf));
        }

        @Override
        public Ansi renderer() {
            return channel.renderer();
        }
    }

    private final class RecordingStream extends OutputStream {
        private final OutputStream destination;
        private final OutputStream capture;
        private boolean closed;

        RecordingStream(OutputStream destination, StringBuilder buf) {
            this.destination = Objects.requireNonNull(destination);
            this.capture = OutputStreams.text(buf, combined);
        }

        @Override
        public void write(int value) throws IOException {
            write(new byte[]{(byte) value}, 0, 1);
        }

        @Override
        public void write(byte[] bytes, int offset, int length) throws IOException {
            Objects.checkFromIndexSize(offset, length, bytes.length);
            lock.lock();
            try {
                if (closed) {
                    throw new IOException("Stream is closed");
                }
                destination.write(bytes, offset, length);
                capture.write(bytes, offset, length);
            } catch (UncheckedIOException e) {
                throw e.getCause();
            } finally {
                lock.unlock();
            }
        }

        @Override
        public void flush() throws IOException {
            lock.lock();
            try {
                if (!closed) {
                    destination.flush();
                }
            } catch (UncheckedIOException e) {
                throw e.getCause();
            } finally {
                lock.unlock();
            }
        }

        @Override
        public void close() throws IOException {
            lock.lock();
            try {
                if (closed) {
                    return;
                }
                closed = true;
                try (capture) {
                    try {
                        destination.close();
                    } catch (UncheckedIOException e) {
                        throw e.getCause();
                    }
                }
            } finally {
                lock.unlock();
            }
        }
    }
}
