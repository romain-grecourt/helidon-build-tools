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

import io.helidon.build.common.TextOutputStream;

final class ConsoleRecorder implements Console.Recorder {
    static final Console.Recorder NONE = new Console.Recorder() {
        @Override
        public String stdOut() {
            return "";
        }

        @Override
        public String stdErr() {
            return "";
        }

        @Override
        public String output() {
            return "";
        }
    };
    private final StringBuilder output = new StringBuilder();
    private final StringBuilder out = new StringBuilder();
    private final StringBuilder err = new StringBuilder();

    Console.Output tee(Console.Output channel, boolean error) {
        return ConsoleOutput.recording(channel, this, error);
    }

    Console.Output teeBytes(Console.Output channel, boolean error) {
        return ConsoleOutput.recordedSessions(() -> {
            OutputStream destination = channel.openStream();
            TextOutputStream capture = new TextOutputStream() {
                @Override
                protected void writeText(String text) {
                    synchronized (ConsoleRecorder.this) {
                        output.append(text);
                        (error ? err : out).append(text);
                    }
                }
            };
            return new OutputStream() {
                @Override
                public void write(int value) throws java.io.IOException {
                    synchronized (ConsoleRecorder.this) {
                        destination.write(value);
                        capture.write(value);
                    }
                }

                @Override
                public void write(byte[] bytes, int offset, int length) throws java.io.IOException {
                    synchronized (ConsoleRecorder.this) {
                        destination.write(bytes, offset, length);
                        capture.write(bytes, offset, length);
                    }
                }

                @Override
                public void flush() throws java.io.IOException {
                    synchronized (ConsoleRecorder.this) {
                        destination.flush();
                    }
                }

                @Override
                public void close() throws java.io.IOException {
                    synchronized (ConsoleRecorder.this) {
                        try {
                            capture.close();
                        } finally {
                            destination.close();
                        }
                    }
                }
            };
        }, channel, this);
    }

    @Override
    public synchronized String stdOut() {
        return out.toString();
    }

    @Override
    public synchronized String stdErr() {
        return err.toString();
    }

    @Override
    public synchronized String output() {
        return output.toString();
    }
}
