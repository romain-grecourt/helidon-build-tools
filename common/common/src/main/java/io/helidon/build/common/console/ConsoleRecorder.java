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

import io.helidon.build.common.OutputStreams;

/**
 * Console decorator with thread-safe snapshots of emitted output.
 */
public final class ConsoleRecorder implements Console {
    private final Console.Input in;
    private final Console.Output out;
    private final Console.Output error;
    private final StringBuilder combined = new StringBuilder();
    private final StringBuilder stdout = new StringBuilder();
    private final StringBuilder stderr = new StringBuilder();

    private ConsoleRecorder(Console console) {
        in = console.in();
        out = recordChannel(console.out(), OutputStreams.text(stdout, combined));
        error = recordChannel(console.err(), OutputStreams.text(stderr, combined));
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
    public synchronized String stdOut() {
        return stdout.toString();
    }

    /**
     * Get captured standard error.
     *
     * @return standard error snapshot
     */
    public synchronized String stdErr() {
        return stderr.toString();
    }

    /**
     * Get captured output in observed order across both channels.
     *
     * @return combined snapshot
     */
    public synchronized String output() {
        return combined.toString();
    }

    private Console.Output recordChannel(Console.Output channel, OutputStream capture) {
        return new ConsoleOutput(recordingStream(channel.destination(), capture), channel.renderer()) {
            @Override
            public OutputStream outputStream() {
                return recordingStream(channel.outputStream(), capture);
            }
        };
    }

    private OutputStream recordingStream(OutputStream dest, OutputStream capture) {
        return OutputStreams.delegate((bytes, offset, length) -> write(dest, capture, bytes, offset, length), dest);
    }

    private synchronized void write(OutputStream dest, OutputStream capture, byte[] bytes, int offset, int length)
            throws IOException {
        dest.write(bytes, offset, length);
        capture.write(bytes, offset, length);
    }
}
