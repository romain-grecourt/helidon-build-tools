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

import java.io.OutputStream;

import io.helidon.build.common.OutputStreams;

/**
 * Console decorator with thread-safe snapshots of emitted output.
 */
public final class ConsoleRecorder implements Console {
    private final ConsoleInput input;
    private final ConsoleOutput output;
    private final ConsoleOutput error;
    private final StringBuilder combined = new StringBuilder();
    private final StringBuilder stdout = new StringBuilder();
    private final StringBuilder stderr = new StringBuilder();

    private ConsoleRecorder(Console delegate) {
        input = delegate.in();
        output = record(delegate.out(), stdout);
        error = record(delegate.err(), stderr);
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

    private ConsoleOutput record(ConsoleOutput channel, StringBuilder captured) {
        OutputStream destination = channel.outputStream();
        OutputStream decoder = OutputStreams.text(text -> {
            captured.append(text);
            combined.append(text);
        });
        OutputStream recording = OutputStreams.delegate((bytes, offset, length) -> {
            synchronized (this) {
                destination.write(bytes, offset, length);
                decoder.write(bytes, offset, length);
            }
        }, destination::flush, destination::close);
        return ConsoleOutput.create(recording, channel.renderer());
    }
}
