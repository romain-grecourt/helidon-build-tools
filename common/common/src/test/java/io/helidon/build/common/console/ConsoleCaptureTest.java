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

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import java.util.function.Predicate;

import io.helidon.build.common.OutputStreams;
import io.helidon.build.common.ansi.Ansi;
import io.helidon.build.common.ansi.AnsiState;
import io.helidon.build.common.logging.Logger;
import io.helidon.build.common.logging.Logger.Formatter;
import io.helidon.build.common.logging.Logger.Level;

import org.junit.jupiter.api.Test;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ConsoleCaptureTest {
    @Test
    void processChannelsStayLiveAndScopedCopiesRetainSettingsAcrossThreads() throws Exception {
        Console root = Console.current();
        AnsiState.enable();
        Console scoped = Console.builder().from(console(true)).build();
        AnsiState.disable();
        try (Console.Binding ignored = Console.bind(Console.global())) {
            assertSame(root, Console.current());
            assertFalse(rendersAnsi(root.out()));
            assertTrue(rendersAnsi(scoped.out()));
        }
        CompletableFuture.runAsync(() -> {
            assertSame(root, Console.current());
            assertFalse(rendersAnsi(root.out()));
            assertTrue(rendersAnsi(scoped.out()));
        }).get(5, TimeUnit.SECONDS);
    }

    @Test
    void currentReturnsFixedConsolesAndRecorders() {
        for (boolean ansi : new boolean[]{true, false}) {
            Console fixed = console(ansi);
            try (Console.Binding ignored = Console.bind(fixed)) {
                assertSame(fixed, Console.current());
                ConsoleRecorder recorded = ConsoleRecorder.create(Console.global());
                try (Console.Binding recording = Console.bind(recorded)) {
                    assertSame(recorded, Console.current());
                    assertSame(fixed.in(), recorded.in());
                    assertEquals(ansi, rendersAnsi(recorded.out()));
                }
                assertSame(fixed, Console.current());
            }
        }
    }

    @Test
    void builderSnapshotsCaptureCustomSelectionAndModeAcrossThreadBindings() throws Exception {
        for (boolean ansi : new boolean[]{true, false}) {
            ConsoleRecorder original = ConsoleRecorder.create(Console.builder()
                    .from(console(ansi))
                    .build());
            ConsoleRecorder receiving = ConsoleRecorder.create(Console.builder()
                    .from(console(!ansi))
                    .build());
            SelectingConsole custom = new SelectingConsole(original);
            Console direct = Console.builder().from(custom).build();
            Console bound;
            try (Console.Binding ignored = Console.bind(custom)) {
                bound = Console.builder().from(Console.global()).build();
            }
            custom.select(receiving);
            CompletableFuture.runAsync(() -> {
                try (Console.Binding ignored = Console.bind(receiving)) {
                    for (Console captured : new Console[]{direct, bound}) {
                        assertEquals(ansi, rendersAnsi(captured.out()));
                        assertSame(original.in(), captured.in());
                        assertSame(original.out(), captured.out());
                        captured.out().renderLine("$(red out)");
                        captured.err().renderLine("$(red err)");
                        Logger.create(captured.out().printStream(), captured.err().printStream(), Level.INFO,
                                      ansi ? Formatter.ansi() : Formatter.plain())
                                .info("$(red log)");
                    }
                }
            }).get();
            String out = ansi ? "\033[31mout\033[m" : "out";
            String err = ansi ? "\033[31merr\033[m" : "err";
            String log = ansi ? "\033[31mlog\033[m" : "log";
            assertEquals((out + System.lineSeparator() + log + System.lineSeparator()).repeat(2), original.stdOut());
            assertEquals((err + System.lineSeparator()).repeat(2), original.stdErr());
            assertEquals("", receiving.output());
        }
    }

    @Test
    void builderCapturesCustomGlobalChannelsAndTheirInitialLevel() {
        for (boolean recordFirst : new boolean[]{true, false}) {
            ConsoleRecorder selected = ConsoleRecorder.create(Console.builder()
                    .from(console(true))
                    .build());
            ConsoleRecorder receiving = ConsoleRecorder.create(Console.builder()
                    .from(console(false))
                    .build());
            Console captured;
            try (Console.Binding ignored = Console.bind(selected)) {
                Console source = new SelectingConsole(Console.global());
                Console copy = Console.builder().from(source).build();
                captured = recordFirst ? ConsoleRecorder.create(copy) : copy;
            }
            try (Console.Binding ignored = Console.bind(receiving)) {
                captured.out().renderLine("$(blue selected)");
                Logger.create(captured.out().printStream(), captured.err().printStream(), Level.INFO, Formatter.ansi())
                        .info("$(blue logged)");
                assertSame(selected.in(), captured.in());
            }
            assertEquals("\033[34mselected\033[m" + System.lineSeparator()
                    + "\033[34mlogged\033[m" + System.lineSeparator(), selected.output());
            assertEquals("", receiving.output());
        }
    }

    @Test
    void buildersAndLoggerFactoriesCaptureCustomConsolesWithIndependentLevels() {
        ConsoleRecorder selected = ConsoleRecorder.create(Console.builder()
                .from(console(true))
                .build());
        ConsoleRecorder receiving = ConsoleRecorder.create(Console.builder()
                .from(console(false))
                .build());
        SelectingConsole custom = new SelectingConsole(selected);
        Console.Builder builder = Console.builder()
                .from(custom);
        Logger first = Logger.create(custom.out().printStream(), custom.err().printStream(), Level.INFO, Formatter.ansi());
        Logger second = Logger.create(custom.out().printStream(), custom.err().printStream(), Level.INFO, Formatter.ansi());
        custom.select(receiving);
        Console derived = builder.build();
        assertEquals(Level.INFO, first.level());
        assertEquals(Level.INFO, second.level());
        first.level(Level.WARN);
        assertEquals(Level.INFO, second.level());
        assertSame(selected.out(), derived.out());
        try (Console.Binding ignored = Console.bind(receiving)) {
            derived.out().renderLine("$(blue derived)");
            second.info("$(blue factory)");
        }
        assertEquals("\033[34mderived\033[m" + System.lineSeparator()
                + "\033[34mfactory\033[m" + System.lineSeparator(), selected.output());
        assertEquals("", receiving.output());
    }

    @Test
    void capturedChannelsPreserveTransformationsAndRecordOutputOnce() throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        ConsoleRecorder recorder = ConsoleRecorder.create(Console.builder()
                .from(console(true))
                .output(out)
                .error(err)
                .build());
        Console selected = Console.builder()
                .from(recorder)
                .output(lineOutput(recorder.out(), line -> !line.equals("drop"), line -> "[" + line + "]"))
                .error(lineOutput(recorder.err(), line -> true, line -> "<" + line + ">"))
                .build();
        SelectingConsole custom = new SelectingConsole(selected);
        Console captured = Console.builder().from(custom).build();
        ConsoleRecorder receiving = ConsoleRecorder.create(Console.builder()
                .from(console(false))
                .build());
        custom.select(receiving);
        try (Console.Binding ignored = Console.bind(receiving)) {
            captured.out().renderLine("$(red kept)");
            captured.out().renderLine("drop");
            Logger.create(captured.out().printStream(), captured.err().printStream(), Level.INFO, Formatter.ansi())
                    .info("$(blue logged)");
            try (OutputStream producer = captured.err().outputStream()) {
                producer.write("é🙂\r\nlast".getBytes(UTF_8));
            }
            assertEquals("<é🙂>\r\n", err.toString(UTF_8));
            captured.err().println();
        }
        String expectedOut = "[\033[31mkept\033[m]" + System.lineSeparator()
                + "[\033[34mlogged\033[m]" + System.lineSeparator();
        String expectedErr = "<é🙂>\r\n<last>" + System.lineSeparator();
        assertEquals(expectedOut, out.toString(UTF_8));
        assertEquals(expectedErr, err.toString(UTF_8));
        assertEquals(expectedOut, recorder.stdOut());
        assertEquals(expectedErr, recorder.stdErr());
        assertEquals("", receiving.output());
    }

    @Test
    void recordedBuilderSnapshotKeepsItsSelectionRecorderAndIndependentLevel() {
        ConsoleRecorder first = ConsoleRecorder.create(Console.builder()
                .from(console(true))
                .build());
        ConsoleRecorder second = ConsoleRecorder.create(Console.builder()
                .from(console(false))
                .build());
        ConsoleRecorder recorded;
        try (Console.Binding ignored = Console.bind(first)) {
            recorded = ConsoleRecorder.create(Console.builder()
                    .from(Console.global())
                    .build());
            recorded.out().renderLine("before");
        }
        try (Console.Binding ignored = Console.bind(second)) {
            Logger.create(recorded.out().printStream(), recorded.err().printStream(), Level.INFO, Formatter.ansi())
                    .info("$(blue captured)");
            recorded.out().renderLine("after");
        }
        String expected = "before" + System.lineSeparator() + "\033[34mcaptured\033[m" + System.lineSeparator()
                + "after" + System.lineSeparator();
        assertEquals(expected, first.output());
        assertEquals("", second.output());
        assertEquals(expected, recorded.output());
    }

    @Test
    void capturedChannelsKeepBorrowedStreamsOpenAndShareInputConsumption() throws Exception {
        InputStream input = new ByteArrayInputStream("ab".getBytes(UTF_8)) {
            @Override
            public void close() {
                throw new AssertionError("borrowed input closed");
            }
        };
        ByteArrayOutputStream output = new ByteArrayOutputStream() {
            @Override
            public void close() {
                throw new AssertionError("borrowed output closed");
            }
        };
        Console source = Console.builder()
                .from(console(false))
                .input(ConsoleInput.create(input))
                .output(output)
                .error(output)
                .build();
        Console captured = Console.builder().from(source).build();
        assertSame(source.in(), captured.in());
        try (InputStream consumer = captured.in().stream()) {
            assertEquals('a', consumer.read());
        }
        assertEquals('b', source.in().read());
        captured.in().stream().close();
        captured.out().flush();
        try (OutputStream producer = captured.err().outputStream()) {
            producer.write("error".getBytes(UTF_8));
        }
        source.out().render(" usable");
        assertEquals("error usable", output.toString(UTF_8));
        assertFalse(rendersAnsi(captured.out()));
    }

    private static Console console(boolean ansi) {
        return Console.builder()
                .input(ConsoleInput.empty())
                .output(ConsoleOutput.create(OutputStream.nullOutputStream(), ansi ? Ansi.ansi() : Ansi.plain()))
                .error(ConsoleOutput.create(OutputStream.nullOutputStream(), ansi ? Ansi.ansi() : Ansi.plain()))
                .build();
    }

    private static final class SelectingConsole implements Console {
        private final AtomicReference<Console> selected;

        private SelectingConsole(Console selected) {
            this.selected = new AtomicReference<>(selected);
        }

        private void select(Console console) {
            selected.set(console);
        }

        @Override
        public ConsoleInput in() {
            return selected.get().in();
        }

        @Override
        public ConsoleOutput out() {
            return selected.get().out();
        }

        @Override
        public ConsoleOutput err() {
            return selected.get().err();
        }
    }

    private static ConsoleOutput lineOutput(ConsoleOutput source, Predicate<String> filter, Function<String, String> transform) {
        return ConsoleOutput.create(OutputStreams.lines(source.outputStream(), filter, transform), source.renderer());
    }
    private static boolean rendersAnsi(ConsoleOutput output) {
        return output.renderText("$(red text)").startsWith("\033[");
    }
}
