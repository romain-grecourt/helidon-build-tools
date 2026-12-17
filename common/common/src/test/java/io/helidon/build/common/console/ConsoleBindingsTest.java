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
import io.helidon.build.common.ansi.Ansi;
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
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ConsoleBindingsTest {
    private static final Logger LOGGER = Logger.global();

    @AfterEach
    void resetConfiguration() {
        AnsiState.reset();
    }

    @Test
    void bindingGlobalAtTheRootRetainsDynamicAnsiAndRestoresTheSystemConsole() {
        Console global = Console.global();
        for (int iteration = 0; iteration < 3; iteration++) {
            Console system = Console.current();
            AnsiState.enable();
            try (Console.Binding outer = Console.bind(global)) {
                assertSame(system, Console.current());
                AnsiState.disable();
                assertFalse(rendersAnsi(global.out()));
                try (Console.Binding inner = Console.bind(console(true))) {
                    assertTrue(rendersAnsi(global.out()));
                }
                assertSame(system, Console.current());
                assertFalse(rendersAnsi(global.out()));
                AnsiState.enable();
                assertTrue(rendersAnsi(global.out()));
            }
            Console restored = Console.current();
            assertSame(system, restored);
            assertSame(system.in(), restored.in());
            AnsiState.disable();
            assertFalse(rendersAnsi(global.out()));
        }
    }

    @Test
    void threadsShareProcessInput() throws Exception {
        Console system = Console.current();
        Console other = CompletableFuture.supplyAsync(Console::current).get();
        assertSame(system, other);
        assertSame(system.in(), other.in());
    }

    @Test
    void bindingGlobalCapturesTheCurrentSelectionWithoutRecursing() {
        Console root = Console.current();
        ConsoleRecorder first = ConsoleRecorder.create(console(false));
        ConsoleRecorder second = ConsoleRecorder.create(console(true));
        try (Console.Binding outer = Console.bind(first)) {
            try (Console.Binding captured = Console.bind(Console.global())) {
                Console.global().out().print("first");
                try (Console.Binding inner = Console.bind(second)) {
                    Console.global().out().print("second");
                }
                Console.global().out().print(" restored");
                assertSame(first, Console.current());
            }
        }
        assertEquals("first restored", first.output());
        assertEquals("second", second.output());
        assertSame(root, Console.current());
    }

    @Test
    void bindingARecordedSnapshotKeepsFixedAnsiAndIndependentSettings() {
        Console selected = console(true);
        ConsoleRecorder recording;
        try (Console.Binding ignored = Console.bind(selected)) {
            recording = ConsoleRecorder.create(Console.builder()
                    .from(Console.global())
                    .build());
        }
        try (Console.Binding ignored = Console.bind(recording);
             Logger.Binding logging = Logger.bind(
                     Logger.create(recording.out().printStream(), recording.err().printStream(),
                                   Level.ERROR, Logger.Formatter.ansi()))) {
            AnsiState.disable();
            assertTrue(rendersAnsi(Console.global().out()));
            assertSame(recording, Console.current());
            LOGGER.info("$(red styled) 100%%");
            assertEquals("", recording.output());
        }
    }

    @Test
    void recordedSnapshotKeepsPartialLineStateAcrossBindings() {
        Console first = console(false);
        Console custom = new CustomConsole(Console.builder()
                .from(first)
                .output(lineOutput(first.out(), line -> true, line -> "[" + line + "]"))
                .build());
        ConsoleRecorder recording;
        try (Console.Binding ignored = Console.bind(custom)) {
            recording = ConsoleRecorder.create(Console.builder()
                    .from(Console.global())
                    .build());
            recording.out().print("part");
        }
        try (Console.Binding ignored = Console.bind(console(true))) {
            recording.out().println("ial");
        }
        assertEquals("partial" + System.lineSeparator(), recording.output());
    }

    @Test
    void builderRecordingCapturesCustomChannelsInputAndAnsi() throws Exception {
        ConsoleRecorder first = ConsoleRecorder.create(Console.builder()
                .from(console(true))
                .input(ConsoleInput.create(new ByteArrayInputStream("first\n".getBytes(UTF_8))))
                .build());
        ConsoleRecorder second = ConsoleRecorder.create(console(false));
        CustomConsole custom = new CustomConsole(first);
        ConsoleRecorder recording = ConsoleRecorder.create(Console.builder()
                .from(custom)
                .build());
        custom.console = second;
        assertTrue(rendersAnsi(recording.out()));
        assertSame(first.in(), recording.in());
        assertEquals("first", recording.in().readLine());
        recording.out().renderLine("$(red captured)");
        assertEquals("\033[31mcaptured\033[m" + System.lineSeparator(), first.output());
        assertEquals(first.output(), recording.output());
        assertEquals("", second.output());
    }

    @Test
    void currentReturnsTheBoundCustomConsole() {
        Console first = console(true);
        Console second = console(false);
        CustomConsole custom = new CustomConsole(first);
        try (Console.Binding outer = Console.bind(custom)) {
            assertSame(custom, Console.current());
            assertTrue(rendersAnsi(Console.global().out()));
            custom.console = second;
            try (Console.Binding inner = Console.bind(Console.global())) {
                assertSame(custom, Console.current());
                assertFalse(rendersAnsi(Console.global().out()));
            }
        }
    }

    @Test
    void detachResolvesTheGlobalConsoleAndRetainsExplicitConsoles() {
        Console scoped = console(true);
        Console explicit = console(false);
        try (Console.Binding ignored = Console.bind(scoped)) {
            assertSame(scoped, Console.detach(Console.global()));
            assertSame(explicit, Console.detach(explicit));
        }
        assertSame(Console.current(), Console.detach(Console.global()));
        assertThrows(NullPointerException.class, () -> Console.detach(null));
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
        ConsoleRecorder firstSnapshot;
        ConsoleRecorder secondSnapshot;
        try (Console.Binding ignored = Console.bind(first)) {
            firstSnapshot = ConsoleRecorder.create(Console.global());
            firstSnapshot.out().print("part");
        }
        try (Console.Binding ignored = Console.bind(second)) {
            secondSnapshot = ConsoleRecorder.create(Console.global());
            secondSnapshot.out().println("second");
        }
        firstSnapshot.out().println("ial");
        assertEquals("partial" + System.lineSeparator(), firstSnapshot.output());
        assertEquals("second" + System.lineSeparator(), secondSnapshot.output());
    }

    @Test
    void cachedChannelsAndBorrowedStreamsKeepTheirSelection() throws Exception {
        ConsoleRecorder first = ConsoleRecorder.create(Console.builder()
                .from(console(false))
                .input(ConsoleInput.create(new ByteArrayInputStream("ab".getBytes(UTF_8))))
                .build());
        ConsoleRecorder second = ConsoleRecorder.create(Console.builder()
                .from(console(true))
                .input(ConsoleInput.create(new ByteArrayInputStream("cd".getBytes(UTF_8))))
                .build());
        Console global = Console.global();
        ConsoleInput input = first.in();
        ConsoleOutput output = first.out();
        ConsoleOutput error = first.err();
        Logger logger = Logger.global();
        try (Console.Binding outer = Console.bind(first);
             Logger.Binding logging = Logger.bind(
                     Logger.create(first.out().printStream(), first.err().printStream(), Level.INFO));
             InputStream consumer = input.stream();
             OutputStream producer = output.outputStream();
             OutputStream errorProducer = error.outputStream()) {
            assertEquals('a', consumer.read());
            output.print("first");
            try (Console.Binding inner = Console.bind(second);
                 Logger.Binding nested = Logger.bind(
                         Logger.create(second.out().printStream(), second.err().printStream(), Level.INFO,
                                       Logger.Formatter.ansi()))) {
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
        assertEquals("first captured restoredlog" + System.lineSeparator(), first.stdOut());
        assertEquals("captured error", first.stdErr());
        assertEquals("\033[31msecond\033[m", second.stdOut());
        assertEquals("second error\033[1;33mwarning: \033[mwarning" + System.lineSeparator(), second.stdErr());
    }

    private static Console console(boolean ansi) {
        return Console.builder()
                .input(ConsoleInput.empty())
                .output(ConsoleOutput.create(new ByteArrayOutputStream(), ansi ? Ansi.ansi() : Ansi.plain()))
                .error(ConsoleOutput.create(OutputStream.nullOutputStream(), ansi ? Ansi.ansi() : Ansi.plain()))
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
    }

    private static ConsoleOutput lineOutput(ConsoleOutput source, Predicate<String> filter, Function<String, String> transform) {
        return ConsoleOutput.create(OutputStreams.lines(source.outputStream(), filter, transform), source.renderer());
    }
    private static boolean rendersAnsi(ConsoleOutput output) {
        return output.renderText("$(red text)").startsWith("\033[");
    }
}
