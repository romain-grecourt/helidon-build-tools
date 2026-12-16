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
import io.helidon.build.common.ansi.AnsiState;
import io.helidon.build.common.logging.Logger;
import io.helidon.build.common.logging.Logger.Level;

import org.junit.jupiter.api.Test;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ConsoleDetachmentTest {
    @Test
    void processChannelsStayLiveAndScopedCopiesRetainSettingsAcrossThreads() throws Exception {
        Console root = GlobalConsole.current();
        AnsiState.enable();
        Console scoped = Console.builder().from(root.detach()).build();
        AnsiState.disable();
        try (Console.Binding ignored = Console.bind(Console.global())) {
            assertSame(root, GlobalConsole.current());
            assertFalse(root.ansi());
            assertTrue(scoped.ansi());
        }
        CompletableFuture.runAsync(() -> {
            assertSame(root, Console.global().detach());
            assertFalse(root.out().ansi());
            assertTrue(scoped.out().ansi());
        }).get(5, TimeUnit.SECONDS);
    }

    @Test
    void fixedConsolesAndCapturedViewsDetachIdempotently() {
        for (boolean ansi : new boolean[]{true, false}) {
            Console fixed = console(ansi);
            assertSame(fixed, fixed.detach());
            try (Console.Binding ignored = Console.bind(fixed)) {
                assertSame(fixed, Console.global().detach());
            }
            Console recorded = Console.builder()
                    .from(fixed)
                    .recorder(ConsoleRecorder.create())
                    .build();
            Console detached = recorded.detach();
            assertSame(detached, detached.detach());
            assertSame(recorded.in(), detached.in());
            assertSame(recorded.recorder(), detached.recorder());
        }
    }

    @Test
    void builderSnapshotsCaptureCustomSelectionAndModeAcrossThreadBindings() throws Exception {
        for (boolean ansi : new boolean[]{true, false}) {
            Console original = Console.builder()
                    .from(console(ansi))
                    .recorder(ConsoleRecorder.create())
                    .build();
            Console receiving = Console.builder()
                    .from(console(!ansi))
                    .recorder(ConsoleRecorder.create())
                    .build();
            SelectingConsole custom = new SelectingConsole(original);
            Console detached = Console.builder().from(custom).build();
            Console bound;
            try (Console.Binding ignored = Console.bind(custom)) {
                bound = Console.builder().from(Console.global()).build();
            }
            custom.select(receiving);
            CompletableFuture.runAsync(() -> {
                try (Console.Binding ignored = Console.bind(receiving)) {
                    for (Console captured : new Console[]{detached, bound}) {
                        assertEquals(ansi, captured.ansi());
                        assertSame(captured, captured.detach());
                        assertSame(original.in(), captured.in());
                        assertSame(original.recorder(), captured.recorder());
                        captured.out().renderLine("$(red out)");
                        captured.err().renderLine("$(red err)");
                        Logger.create(captured.out().printStream(), captured.err().printStream(), Level.INFO, captured.ansi())
                                .info("$(red log)");
                    }
                }
            }).get();
            String out = ansi ? "\033[31mout\033[m" : "out";
            String err = ansi ? "\033[31merr\033[m" : "err";
            String log = ansi ? "\033[31mlog\033[m" : "log";
            assertEquals((out + System.lineSeparator() + log + System.lineSeparator()).repeat(2), original.recorder().stdOut());
            assertEquals((err + System.lineSeparator()).repeat(2), original.recorder().stdErr());
            assertEquals("", receiving.recorder().output());
        }
    }

    @Test
    void builderCapturesCustomGlobalChannelsAndTheirInitialLevel() {
        for (boolean recordFirst : new boolean[]{true, false}) {
            Console selected = Console.builder()
                    .from(console(true))
                    .recorder(ConsoleRecorder.create())
                    .build();
            Console receiving = Console.builder()
                    .from(console(false))
                    .recorder(ConsoleRecorder.create())
                    .build();
            Console detached;
            try (Console.Binding ignored = Console.bind(selected)) {
                Console source = new SelectingConsole(Console.global());
                detached = (recordFirst ? Console.builder()
                        .from(source)
                        .recorder(ConsoleRecorder.create())
                        .build() : Console.builder().from(source).build()).detach();
            }
            try (Console.Binding ignored = Console.bind(receiving)) {
                detached.out().renderLine("$(blue selected)");
                Logger.create(detached.out().printStream(), detached.err().printStream(), Level.INFO, detached.ansi())
                        .info("$(blue logged)");
                assertSame(selected.in(), detached.in());
            }
            assertEquals("\033[34mselected\033[m" + System.lineSeparator()
                    + "\033[34mlogged\033[m" + System.lineSeparator(), selected.recorder().output());
            assertEquals("", receiving.recorder().output());
        }
    }

    @Test
    void buildersAndLoggerFactoriesCaptureCustomConsolesWithIndependentLevels() {
        Console selected = Console.builder()
                .from(console(true))
                .recorder(ConsoleRecorder.create())
                .build();
        Console receiving = Console.builder()
                .from(console(false))
                .recorder(ConsoleRecorder.create())
                .build();
        SelectingConsole custom = new SelectingConsole(selected);
        Console.Builder builder = Console.builder()
                .from(custom);
        Logger first = Logger.create(custom.out().printStream(), custom.err().printStream(), Level.INFO, custom.ansi());
        Logger second = Logger.create(custom.out().printStream(), custom.err().printStream(), Level.INFO, custom.ansi());
        custom.select(receiving);
        Console derived = builder.build();
        assertEquals(Level.INFO, first.level());
        assertEquals(Level.INFO, second.level());
        first.level(Level.WARN);
        assertEquals(Level.INFO, second.level());
        assertSame(selected.recorder(), derived.recorder());
        try (Console.Binding ignored = Console.bind(receiving)) {
            derived.out().renderLine("$(blue derived)");
            second.info("$(blue factory)");
        }
        assertEquals("\033[34mderived\033[m" + System.lineSeparator()
                + "\033[34mfactory\033[m" + System.lineSeparator(), selected.recorder().output());
        assertEquals("", receiving.recorder().output());
    }

    @Test
    void recordingAroundDetachmentPreservesTransformationsAndAvoidsDuplicateTees() throws Exception {
        for (boolean recordFirst : new boolean[]{true, false}) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            ByteArrayOutputStream err = new ByteArrayOutputStream();
            ConsoleRecorder recorder = ConsoleRecorder.create();
            Console destination = Console.builder()
                    .from(console(true))
                    .output(out)
                    .error(err)
                    .recorder(recorder)
                    .build();
            Console selected = Console.builder()
                    .from(destination)
                    .recorder(ConsoleRecorder.empty())
                    .output(lineOutput(destination.out(), line -> !line.equals("drop"), line -> "[" + line + "]"))
                    .error(lineOutput(destination.err(), line -> true, line -> "<" + line + ">"))
                    .build();
            SelectingConsole custom = new SelectingConsole(selected);
            Console recorded = Console.builder()
                    .from(recordFirst ? custom : custom.detach())
                    .build();
            Console detached = recorded.detach();
            Console receiving = Console.builder()
                    .from(console(false))
                    .recorder(ConsoleRecorder.create())
                    .build();
            custom.select(receiving);
            try (Console.Binding ignored = Console.bind(receiving)) {
                detached.out().renderLine("$(red kept)");
                detached.out().renderLine("drop");
                Logger.create(detached.out().printStream(), detached.err().printStream(), Level.INFO, detached.ansi())
                        .info("$(blue logged)");
                try (OutputStream producer = detached.err().outputStream()) {
                    producer.write("é🙂\r\nlast".getBytes(UTF_8));
                }
                assertEquals("<é🙂>\r\n", err.toString(UTF_8));
                detached.err().println();
            }
            String expectedOut = "[\033[31mkept\033[m]" + System.lineSeparator()
                    + "[\033[34mlogged\033[m]" + System.lineSeparator();
            String expectedErr = "<é🙂>\r\n<last>" + System.lineSeparator();
            assertEquals(expectedOut, out.toString(UTF_8));
            assertEquals(expectedErr, err.toString(UTF_8));
            assertEquals(expectedOut, recorder.stdOut());
            assertEquals(expectedErr, recorder.stdErr());
            assertSame(recorded.recorder(), detached.recorder());
            assertSame(detached, detached.detach());
            assertEquals("", receiving.recorder().output());
        }
    }

    @Test
    void recordedBuilderSnapshotKeepsItsSelectionRecorderAndIndependentLevel() {
        Console first = Console.builder()
                .from(console(true))
                .recorder(ConsoleRecorder.create())
                .build();
        Console second = Console.builder()
                .from(console(false))
                .recorder(ConsoleRecorder.create())
                .build();
        Console recorded;
        Console detached;
        try (Console.Binding ignored = Console.bind(first)) {
            recorded = Console.builder()
                    .from(Console.global())
                    .recorder(ConsoleRecorder.create())
                    .build();
            recorded.out().renderLine("before");
            detached = recorded.detach();
        }
        try (Console.Binding ignored = Console.bind(second)) {
            Logger.create(detached.out().printStream(), detached.err().printStream(), Level.INFO, detached.ansi())
                    .info("$(blue captured)");
            recorded.out().renderLine("after");
        }
        String expected = "before" + System.lineSeparator() + "\033[34mcaptured\033[m" + System.lineSeparator()
                + "after" + System.lineSeparator();
        assertEquals(expected, first.recorder().output());
        assertEquals("", second.recorder().output());
        assertEquals(expected, recorded.recorder().output());
        assertSame(recorded, detached);
        assertSame(recorded.recorder(), detached.recorder());
        assertSame(detached, detached.detach());
    }

    @Test
    void detachedViewsKeepBorrowedStreamsOpenAndShareInputConsumption() throws Exception {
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
        Console detached = new SelectingConsole(source).detach();
        assertSame(source.in(), detached.in());
        try (InputStream consumer = detached.in().stream()) {
            assertEquals('a', consumer.read());
        }
        assertEquals('b', source.in().read());
        detached.in().stream().close();
        detached.out().flush();
        try (OutputStream producer = detached.err().outputStream()) {
            producer.write("error".getBytes(UTF_8));
        }
        source.out().render(" usable");
        assertEquals("error usable", output.toString(UTF_8));
        assertFalse(detached.ansi());
    }

    private static Console console(boolean ansi) {
        return Console.builder()
                .input(ConsoleInput.empty())
                .output(OutputStream.nullOutputStream())
                .error(OutputStream.nullOutputStream())
                .ansi(ansi)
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

        @Override
        public boolean ansi() {
            return selected.get().ansi();
        }

        @Override
        public ConsoleRecorder recorder() {
            return selected.get().recorder();
        }
    }

    private static ConsoleOutput lineOutput(ConsoleOutput source, Predicate<String> filter, Function<String, String> transform) {
        return ConsoleOutput.rendering(ConsoleOutput.create(OutputStreams.lines(source.outputStream(), filter, transform)),
                source::ansi);
    }
}
