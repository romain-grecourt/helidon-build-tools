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
import java.util.function.Function;
import java.util.function.Predicate;

import io.helidon.build.common.OutputStreams;
import io.helidon.build.common.ansi.AnsiState;
import io.helidon.build.common.logging.Logger;
import io.helidon.build.common.logging.Logger.Level;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ConsoleBindingsTest {
    @AfterEach
    void resetConfiguration() {
        AnsiState.reset();
    }

    @Test
    void bindingGlobalAtTheRootRetainsDynamicAnsiAndRestoresTheSystemConsole() {
        Console global = Console.global();
        for (int iteration = 0; iteration < 3; iteration++) {
            Console system = GlobalConsole.current();
            assertSame(system, system.detach());
            AnsiState.enable();
            try (Console.Binding outer = Console.bind(global)) {
                assertSame(system, GlobalConsole.current());
                AnsiState.disable();
                assertFalse(global.ansi());
                try (Console.Binding inner = Console.bind(console(true))) {
                    assertTrue(global.ansi());
                }
                assertSame(system, GlobalConsole.current());
                assertFalse(global.ansi());
                AnsiState.enable();
                assertTrue(global.ansi());
            }
            Console restored = GlobalConsole.current();
            assertSame(restored, restored.detach());
            assertSame(system, restored);
            assertSame(system.in(), restored.in());
            AnsiState.disable();
            assertFalse(global.ansi());
        }
    }

    @Test
    void threadsShareProcessInput() throws Exception {
        Console system = GlobalConsole.current();
        Console other = CompletableFuture.supplyAsync(GlobalConsole::current).get();
        assertSame(other, other.detach());
        assertSame(system, other);
        assertSame(system.in(), other.in());
    }

    @Test
    void bindingGlobalCapturesTheCurrentSelectionWithoutRecursing() {
        Console first = Console.builder()
                .from(console(false))
                .recorder(ConsoleRecorder.create())
                .build();
        Console second = Console.builder()
                .from(console(true))
                .recorder(ConsoleRecorder.create())
                .build();
        try (Console.Binding outer = Console.bind(first)) {
            try (Console.Binding captured = Console.bind(Console.global())) {
                Console.global().out().print("first");
                try (Console.Binding inner = Console.bind(second)) {
                    Console.global().out().print("second");
                }
                Console.global().out().print(" restored");
                assertSame(first.recorder(), Console.global().recorder());
            }
        }
        assertEquals("first restored", first.recorder().output());
        assertEquals("second", second.recorder().output());
        assertSame(GlobalConsole.current(), Console.global().detach());
    }

    @Test
    void bindingARecordedSnapshotKeepsFixedAnsiAndIndependentSettings() {
        Console selected = console(true);
        Console recording;
        try (Console.Binding ignored = Console.bind(selected)) {
            recording = Console.builder()
                    .from(Console.global())
                    .recorder(ConsoleRecorder.create())
                    .build();
        }
        try (Console.Binding ignored = Console.bind(recording);
             Logger.Binding logging = Logger.bind(
                     Logger.create(recording.out().printStream(), recording.err().printStream(),
                                   Level.ERROR, recording.ansi()))) {
            AnsiState.disable();
            assertTrue(Console.global().ansi());
            assertSame(recording, Console.global().detach());
            try (Logger.Recorder hidden = Logger.recorder(Level.DEBUG).start()) {
                Logger.global().info("$(red styled) 100%%");
                assertEquals("\033[31mstyled\033[m 100%" + System.lineSeparator(), hidden.output());
            }
            assertEquals("", recording.recorder().output());
        }
    }

    @Test
    void recordedSnapshotKeepsPartialLineStateAcrossBindings() {
        Console first = console(false);
        Console custom = new CustomConsole(Console.builder()
                .from(first)
                .output(lineOutput(first.out(), line -> true, line -> "[" + line + "]"))
                .build());
        Console recording;
        try (Console.Binding ignored = Console.bind(custom)) {
            recording = Console.builder()
                    .from(Console.global())
                    .recorder(ConsoleRecorder.create())
                    .build();
            recording.out().print("part");
        }
        try (Console.Binding ignored = Console.bind(console(true))) {
            recording.out().println("ial");
        }
        assertEquals("partial" + System.lineSeparator(), recording.recorder().output());
    }

    @Test
    void builderRecordingCapturesCustomChannelsInputAndAnsi() throws Exception {
        Console first = Console.builder()
                .from(console(true))
                .input(ConsoleInput.create(new ByteArrayInputStream("first\n".getBytes(UTF_8))))
                .recorder(ConsoleRecorder.create())
                .build();
        Console second = Console.builder()
                .from(console(false))
                .recorder(ConsoleRecorder.create())
                .build();
        CustomConsole custom = new CustomConsole(first);
        Console recording = Console.builder()
                .from(custom)
                .recorder(ConsoleRecorder.create())
                .build();
        custom.console = second;
        assertTrue(recording.ansi());
        assertSame(first.in(), recording.in());
        assertEquals("first", recording.in().readLine());
        recording.out().renderLine("$(red captured)");
        assertEquals("\033[31mcaptured\033[m" + System.lineSeparator(), first.recorder().output());
        assertEquals(first.recorder().output(), recording.recorder().output());
        assertEquals("", second.recorder().output());
    }

    @Test
    void customConsolesBindDirectlyWithoutDetachment() {
        Console first = console(true);
        Console second = console(false);
        CustomConsole custom = new CustomConsole(first) {
            @Override
            public Console detach() {
                throw new AssertionError("binding must not detach");
            }
        };
        try (Console.Binding outer = Console.bind(custom)) {
            assertSame(custom, GlobalConsole.current());
            assertTrue(Console.global().ansi());
            custom.console = second;
            try (Console.Binding inner = Console.bind(Console.global())) {
                assertSame(custom, GlobalConsole.current());
                assertFalse(Console.global().ansi());
            }
        }
    }

    @Test
    void forwardingDetachmentHonorsCustomOverrides() {
        Console captured = Console.builder()
                .from(console(false))
                .recorder(ConsoleRecorder.create())
                .build();
        Console custom = new CustomConsole(console(true)) {
            @Override
            public Console detach() {
                return captured;
            }
        };
        try (Console.Binding ignored = Console.bind(custom)) {
            assertSame(custom, GlobalConsole.current());
            assertSame(captured, Console.global().detach());
            Console snapshot = Console.builder()
                    .from(Console.global())
                    .build();
            assertFalse(snapshot.ansi());
            assertSame(captured.in(), snapshot.in());
            assertSame(captured.recorder(), snapshot.recorder());
        }
    }

    @Test
    void equalCustomConsolesHaveSeparateSnapshotsAndProducerState() {
        Console firstDestination = console(false);
        Console secondDestination = console(false);
        Console first = new EqualConsole(Console.builder()
                .from(firstDestination)
                .output(lineOutput(firstDestination.out(), line -> true, line -> "[" + line + "]"))
                .build());
        Console second = new EqualConsole(Console.builder()
                .from(secondDestination)
                .output(lineOutput(secondDestination.out(), line -> true, line -> "<" + line + ">"))
                .build());
        assertEquals(first, second);
        assertNotSame(first, second);
        ConsoleRecorder recorder = ConsoleRecorder.create();
        Console firstSnapshot;
        Console secondSnapshot;
        try (Console.Binding ignored = Console.bind(first)) {
            firstSnapshot = Console.builder()
                    .from(Console.global())
                    .recorder(recorder)
                    .build();
            firstSnapshot.out().print("part");
        }
        try (Console.Binding ignored = Console.bind(second)) {
            secondSnapshot = Console.builder()
                    .from(Console.global())
                    .recorder(recorder)
                    .build();
            secondSnapshot.out().println("second");
        }
        firstSnapshot.out().println("ial");
        assertEquals("partsecond" + System.lineSeparator() + "ial" + System.lineSeparator(), recorder.output());
    }

    @Test
    void cachedChannelsAndBorrowedStreamsKeepTheirSelection() throws Exception {
        Console first = Console.builder()
                .from(console(false))
                .input(ConsoleInput.create(new ByteArrayInputStream("ab".getBytes(UTF_8))))
                .recorder(ConsoleRecorder.create())
                .build();
        Console second = Console.builder()
                .from(console(true))
                .input(ConsoleInput.create(new ByteArrayInputStream("cd".getBytes(UTF_8))))
                .recorder(ConsoleRecorder.create())
                .build();
        Console global = Console.global();
        ConsoleInput input = first.in();
        ConsoleOutput output = first.out();
        ConsoleOutput error = first.err();
        Logger logger = Logger.global();
        try (Console.Binding outer = Console.bind(first);
             Logger.Binding logging = Logger.bind(
                     Logger.create(first.out().printStream(), first.err().printStream(), Level.INFO, first.ansi()));
             InputStream consumer = input.stream();
             OutputStream producer = output.outputStream();
             OutputStream errorProducer = error.outputStream()) {
            assertEquals('a', consumer.read());
            output.print("first");
            try (Console.Binding inner = Console.bind(second);
                 Logger.Binding nested = Logger.bind(
                         Logger.create(second.out().printStream(), second.err().printStream(), Level.INFO, second.ansi()))) {
                assertSame(second.in(), global.in());
                assertSame(second.out(), global.out());
                assertSame(second.err(), global.err());
                assertEquals('c', global.in().read());
                assertEquals('b', consumer.read());
                producer.write(" captured".getBytes(UTF_8));
                errorProducer.write("captured error".getBytes(UTF_8));
                global.out().render("$(red second)");
                global.err().print("second error");
                logger.level(Level.WARN);
                logger.info("hidden");
                logger.warn("warning");
            }
            assertEquals(Level.INFO, logger.level());
            assertEquals(-1, consumer.read());
            output.print(" restored");
            logger.info("log");
        }
        assertEquals("first captured restoredlog" + System.lineSeparator(), first.recorder().stdOut());
        assertEquals("captured error", first.recorder().stdErr());
        assertEquals("\033[31msecond\033[m", second.recorder().stdOut());
        assertEquals("second error\033[1;33mwarning: \033[mwarning" + System.lineSeparator(), second.recorder().stdErr());
    }

    private static Console console(boolean ansi) {
        return Console.builder()
                .input(ConsoleInput.empty())
                .output(new ByteArrayOutputStream())
                .error(OutputStream.nullOutputStream())
                .ansi(ansi)
                .build();
    }

    private static final class EqualConsole extends CustomConsole {
        private EqualConsole(Console console) {
            super(console);
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof EqualConsole;
        }

        @Override
        public int hashCode() {
            return 1;
        }
    }

    private static class CustomConsole implements Console {
        private Console console;

        private CustomConsole(Console console) {
            this.console = console;
        }

        @Override
        public ConsoleInput in() {
            return console.in();
        }

        @Override
        public ConsoleOutput out() {
            return console.out();
        }

        @Override
        public ConsoleOutput err() {
            return console.err();
        }

        @Override
        public boolean ansi() {
            return console.ansi();
        }

        @Override
        public ConsoleRecorder recorder() {
            return console.recorder();
        }
    }

    private static ConsoleOutput lineOutput(ConsoleOutput source, Predicate<String> filter, Function<String, String> transform) {
        return ConsoleOutput.rendering(ConsoleOutput.create(OutputStreams.lines(source.outputStream(), filter, transform)),
                source::ansi);
    }
}
