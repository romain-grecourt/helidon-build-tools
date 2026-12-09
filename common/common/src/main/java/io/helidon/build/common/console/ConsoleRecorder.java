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

/**
 * Thread-safe, non-draining snapshots of emitted output.
 * Implementations are controlled by this package and obtained through the static factories.
 */
public abstract class ConsoleRecorder {
    private static final ConsoleRecorder NONE = new EmptyRecorder();

    private ConsoleRecorder() {
    }

    abstract ConsoleOutput attach(ConsoleOutput channel, boolean error);

    abstract void capture(String text, boolean error);

    /**
     * Create a recorder that captures emitted output from consoles built with it.
     *
     * @return new recorder
     */
    public static ConsoleRecorder create() {
        return new ActiveRecorder();
    }

    /**
     * Get a recorder that adds no capture. Borrowed destinations retain any downstream recording.
     *
     * @return empty recorder
     */
    public static ConsoleRecorder empty() {
        return NONE;
    }

    /**
     * Get standard output.
     *
     * @return output snapshot
     */
    public abstract String stdOut();

    /**
     * Get standard error.
     *
     * @return error snapshot
     */
    public abstract String stdErr();

    /**
     * Get output in observed emission order across both channels.
     *
     * @return combined snapshot
     */
    public abstract String output();

    private static final class ActiveRecorder extends ConsoleRecorder {
        private final StringBuilder output = new StringBuilder();
        private final StringBuilder out = new StringBuilder();
        private final StringBuilder err = new StringBuilder();

        @Override
        ConsoleOutput attach(ConsoleOutput channel, boolean error) {
            return channel.recording(this, error);
        }

        @Override
        synchronized void capture(String text, boolean error) {
            output.append(text);
            (error ? err : out).append(text);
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

    private static final class EmptyRecorder extends ConsoleRecorder {
        @Override
        ConsoleOutput attach(ConsoleOutput channel, boolean error) {
            return channel;
        }

        @Override
        void capture(String text, boolean error) {
        }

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
    }
}
