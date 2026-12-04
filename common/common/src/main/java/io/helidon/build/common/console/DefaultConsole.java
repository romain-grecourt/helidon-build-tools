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

import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Objects;

import io.helidon.build.common.PrintStreams;
import io.helidon.build.common.logging.BaseLogger;
import io.helidon.build.common.logging.Logger;

abstract class DefaultConsole implements Console {
    private final Input input;
    private final Output output;
    private final Output error;
    private final Settings settings;
    private final Logger logger;
    private final Recorder recorder;

    DefaultConsole(Input input, Output output, Output error, Settings settings, Recorder recorder) {
        this.input = input;
        this.output = ConsoleOutput.rendering(output, this::ansi);
        this.error = ConsoleOutput.rendering(error, this::ansi);
        this.settings = settings;
        this.recorder = recorder;
        logger = new BaseLogger((level, thrown, message, args) ->
                Logger.Formatter.of(ansi()).format(level, thrown, message, args),
                (level, thrown, message) -> {
                    Output channel = level.ordinal() < Logger.Level.WARN.ordinal() ? out() : err();
                    channel.raw().print(message + System.lineSeparator());
                    channel.flush();
                }) {
            @Override
            public Level level() {
                return settings.level();
            }

            @Override
            public Logger level(Level level) {
                settings.level(Objects.requireNonNull(level));
                return this;
            }
        };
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
    public Logger logger() {
        return logger;
    }

    @Override
    public Recorder recorder() {
        return recorder;
    }

    Console snapshot() {
        if (this instanceof AnsiConsole || this instanceof PlainTextConsole) {
            return this;
        }
        if (ansi()) {
            return new AnsiConsole(input, output, error, settings, recorder);
        }
        return new PlainTextConsole(input, output, error, settings, recorder);
    }

    static Console recording(Console console) {
        ConsoleRecorder recorder = new ConsoleRecorder();
        return console instanceof ForwardingConsole ? new RecordingConsole(console, recorder) : record(console, recorder);
    }

    private static final class RecordingConsole extends ForwardingConsole {
        private final Console source;
        private final ConsoleRecorder recorder;
        private final Map<Console, Console> views = new IdentityHashMap<>();

        RecordingConsole(Console source, ConsoleRecorder recorder) {
            this.source = source;
            this.recorder = recorder;
        }

        @Override
        synchronized Console resolve() {
            Console selected = GlobalConsole.resolve(source);
            return views.computeIfAbsent(selected, value -> record(value, recorder));
        }

        @Override
        public Recorder recorder() {
            return recorder;
        }

        @Override
        public Console detach() {
            Console detached = source.detach();
            return detached == source ? this : new RecordingConsole(detached, recorder);
        }
    }

    private static Console record(Console console, ConsoleRecorder recorder) {
        console = GlobalConsole.resolve(console);
        Settings settings;
        if (console instanceof DefaultConsole) {
            settings = ((DefaultConsole) console).settings;
        } else {
            settings = new Settings(console.logger());
        }
        Output out = recorder.tee(console.out(), false);
        Output err = recorder.tee(console.err(), true);
        Console selected = console;
        return new DefaultConsole(selected.in(), out, err, settings, recorder) {
            @Override
            public boolean ansi() {
                return selected.ansi();
            }
        };
    }

    static final class Settings {
        private final Logger owner;
        private volatile Logger.Level level;

        Settings(Logger.Level level) {
            this.level = level;
            owner = null;
        }

        Settings(Logger owner) {
            this.owner = owner;
        }

        Logger.Level level() {
            return owner == null ? level : owner.level();
        }

        void level(Logger.Level value) {
            if (owner == null) {
                level = value;
            } else {
                owner.level(value);
            }
        }
    }
}
