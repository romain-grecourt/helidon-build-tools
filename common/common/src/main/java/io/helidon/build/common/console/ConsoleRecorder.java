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
    private final OutputStream outStream;
    private final OutputStream errStream;
    private final StringBuilder combined = new StringBuilder();
    private final StringBuilder stdout = new StringBuilder();
    private final StringBuilder stderr = new StringBuilder();
    private final OutputStream outCapture = OutputStreams.text(stdout, combined);
    private final OutputStream errCapture = OutputStreams.text(stderr, combined);

    private ConsoleRecorder(Console console) {
        in = console.in();
        outStream = console.out().outputStream();
        out = Console.Output.create(OutputStreams.delegate(this::writeOut, outStream), console.out().renderer());
        errStream = console.err().outputStream();
        error = Console.Output.create(OutputStreams.delegate(this::writeErr, errStream), console.err().renderer());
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

    private synchronized void writeOut(byte[] bytes, int offset, int length) throws IOException {
        outStream.write(bytes, offset, length);
        outCapture.write(bytes, offset, length);
    }

    private synchronized void writeErr(byte[] bytes, int offset, int length) throws IOException {
        errStream.write(bytes, offset, length);
        errCapture.write(bytes, offset, length);
    }
}
