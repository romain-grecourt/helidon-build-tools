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
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import java.util.function.Predicate;

import io.helidon.build.common.OutputStreams;
import io.helidon.build.common.ansi.Ansi;
import io.helidon.build.common.ansi.AnsiState;
import io.helidon.build.common.logging.Logger;
import io.helidon.build.common.logging.Logger.Level;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ConsoleContextTest {
    private static final Logger LOGGER = Logger.global();

    @AfterEach
    void reset() {
        AnsiState.reset();
    }

    @Test
    void globalFacadesFollowNestedBindingsAndRestoreAfterExceptions() {
        Console global = Console.global();
        Logger logger = Logger.global();
        ConsoleRecorder first = ConsoleRecorder.create(Console.builder().from(console(false)).build());
        ConsoleRecorder second = ConsoleRecorder.create(Console.builder().from(console(true)).build());
        try (Console.Binding outer = Console.bind(first);
             Logger.Binding logging = Logger.bind(
                     Logger.create(first.out().printStream(), first.err().printStream(), Level.INFO))) {
            global.out().render("$(red first)");
            logger.info("log");
            assertThrows(IllegalArgumentException.class, () -> {
                try (Console.Binding inner = Console.bind(second);
                     Logger.Binding nested = Logger.bind(Logger.create(second.out().printStream(), second.err().printStream(),
                                                                      Level.INFO, Logger.Formatter.ansi()))) {
                    assertTrue(rendersAnsi(global.out()));
                    assertSame(second.out(), global.out());
                    logger.info("$(blue second)");
                    throw new IllegalArgumentException("unwind");
                }
            });
            assertFalse(rendersAnsi(global.out()));
            global.out().print(" after");
            assertEquals("firstlog" + System.lineSeparator() + " after", first.output());
            assertEquals("\033[34msecond\033[m" + System.lineSeparator(), second.output());
        }
    }

    @Test
    void derivedAdaptersAndBorrowedRawGlobalChannelsCannotResolveBackIntoTheirOwnBinding() throws Exception {
        ConsoleRecorder selected = ConsoleRecorder.create(Console.builder()
                .from(console(false))
                .input(ConsoleInput.create(new ByteArrayInputStream("answer\n".getBytes(StandardCharsets.UTF_8))))
                .build());
        try (Console.Binding outer = Console.bind(selected)) {
            ConsoleOutput output = Console.global().out();
            ConsoleOutput error = Console.global().err();
            Console derived = Console.builder()
                    .from(Console.global())
                    .input(Console.global().in())
                    .output(lineOutput(output, line -> true, line -> "[" + line + "]"))
                    .error(error)
                    .build();
            assertSame(selected.in(), derived.in());
            try (Console.Binding inner = Console.bind(derived)) {
                Console.global().out().renderLine("line");
                Console.global().err().render("error");
                assertEquals("answer", Console.global().in().readLine());
            }
        }
        assertEquals("[line]" + System.lineSeparator(), selected.stdOut());
        assertEquals("error", selected.stdErr());
    }

    @Test
    void cachedGlobalRecordingChannelsRetainUtf8ProducerStateAcrossWrites() throws Exception {
        ConsoleRecorder recorded;
        try (Console.Binding ignored = Console.bind(console(false))) {
            recorded = ConsoleRecorder.create(Console.builder()
                    .from(Console.global())
                    .build());
        }
        try (OutputStream raw = recorded.out().outputStream()) {
            for (byte value : "é🙂".getBytes(StandardCharsets.UTF_8)) {
                raw.write(value);
                raw.flush();
            }
        }
        assertEquals("é🙂", recorded.stdOut());
    }

    @Test
    void bindingsRejectWrongThreadOrderAndDoubleClosure() throws Exception {
        Console first = console(false);
        Console.Binding outer = Console.bind(first);
        Console.Binding inner = Console.bind(console(true));
        assertEquals("Scope mismatch",
                assertThrows(IllegalStateException.class, outer::close).getMessage());
        AtomicReference<Throwable> failure = new AtomicReference<>();
        Thread thread = new Thread(() -> {
            try {
                inner.close();
            } catch (Throwable e) {
                failure.set(e);
            }
        });
        thread.start();
        thread.join();
        assertTrue(failure.get() instanceof IllegalStateException);
        assertEquals("Scope mismatch", failure.get().getMessage());
        assertTrue(rendersAnsi(Console.global().out()));
        inner.close();
        assertFalse(rendersAnsi(Console.global().out()));
        outer.close();
        assertEquals("Already closed", assertThrows(IllegalStateException.class, outer::close).getMessage());
    }

    @Test
    void currentKeepsProcessSettingsLiveAndReturnsTheBoundConsole() {
        AnsiState.enable();
        try {
            Console captured = Console.current();
            AnsiState.disable();
            assertFalse(rendersAnsi(captured.out()));
            assertFalse(rendersAnsi(Console.global().out()));
            ConsoleRecorder recorded = ConsoleRecorder.create(Console.builder()
                    .from(console(true))
                    .build());
            try (Console.Binding ignored = Console.bind(recorded)) {
                assertSame(recorded, Console.current());
            }
        } finally {
            AnsiState.reset();
        }
    }

    @Test
    void bindingAcceptsTheCurrentConsole() {
        try (Console.Binding outer = Console.bind(console(true));
             Console.Binding inner = Console.bind(Console.global())) {
            assertTrue(rendersAnsi(Console.global().out()));
            assertTrue(rendersAnsi(Console.current().out()));
        }
        Console current = Console.current();
        try (Console.Binding ignored = Console.bind(current)) {
            assertSame(current, Console.current());
            assertEquals(rendersAnsi(current.out()), rendersAnsi(Console.global().out()));
        }
    }

    @Test
    void currentPreservesConsoleDecoratorsAndSettingsAcrossThreads() throws Exception {
        ConsoleRecorder recorded = ConsoleRecorder.create(Console.builder()
                .from(console(true))
                .build());
        Console captured;
        try (Console.Binding ignored = Console.bind(recorded)) {
            captured = Console.current();
        }
        ConsoleRecorder receiving = ConsoleRecorder.create(Console.builder()
                .from(console(false))
                .build());
        CompletableFuture<Void> finished = new CompletableFuture<>();
        Thread thread = new Thread(() -> {
            try (Console.Binding outer = Console.bind(receiving);
                 Console.Binding inner = Console.bind(captured);
                 Logger.Binding logging = Logger.bind(Logger.create(captured.out().printStream(), captured.err().printStream(),
                                                                  Level.INFO, Logger.Formatter.ansi()))) {
                assertTrue(rendersAnsi(Console.global().out()));
                assertSame(recorded, Console.current());
                LOGGER.info("captured");
                finished.complete(null);
            } catch (Throwable e) {
                finished.completeExceptionally(e);
            }
        });
        thread.start();
        finished.get();
        thread.join();
        assertEquals("captured" + System.lineSeparator(), recorded.output());
        assertEquals("", receiving.output());
    }

    @Test
    void processConsoleKeepsItsLiveModeAcrossThreadHandoff() throws Exception {
        AnsiState.enable();
        Console captured = Console.current();
        AnsiState.disable();
        CompletableFuture.runAsync(() -> {
            try (Console.Binding ignored = Console.bind(console(false))) {
                assertFalse(rendersAnsi(captured.out()));
                assertEquals("plain", captured.out().renderText("$(red plain)"));
                AnsiState.enable();
                assertEquals("\033[31mlive\033[m", captured.out().renderText("$(red live)"));
            }
        }).get();
    }

    @Test
    void recordingTheGlobalConsoleKeepsProcessRenderingLive() {
        AnsiState.disable();
        ConsoleRecorder recorder = ConsoleRecorder.create(Console.global());
        AnsiState.enable();
        try (Console.Binding ignored = Console.bind(console(true))) {
            assertTrue(rendersAnsi(recorder.out()));
            assertTrue(rendersAnsi(Console.global().out()));
            AnsiState.disable();
            assertFalse(rendersAnsi(recorder.out()));
            assertTrue(rendersAnsi(Console.global().out()));
        }
    }

    @Test
    void bindingsAreThreadLocalAndNotInherited() throws Exception {
        AnsiState.disable();
        CompletableFuture<Boolean> enabled = new CompletableFuture<>();
        try (Console.Binding ignored = Console.bind(console(true))) {
            Thread thread = new Thread(() -> enabled.complete(rendersAnsi(Console.global().out())));
            thread.start();
            assertFalse(enabled.get());
            thread.join();
            assertTrue(rendersAnsi(Console.global().out()));
        }
    }

    @Test
    void derivationSharesInputAndRecordedChannels() throws Exception {
        ConsoleRecorder source = ConsoleRecorder.create(Console.builder()
                .from(console(true))
                .input(ConsoleInput.create(new ByteArrayInputStream("a\nb\n".getBytes(StandardCharsets.UTF_8))))
                .build());
        Console derived = Console.builder()
                .from(source)
                .build();
        assertSame(source.in(), derived.in());
        assertSame(source.out(), derived.out());
        assertEquals("a", source.in().readLine());
        assertEquals("b", derived.in().readLine());
        source.out().render("$(red ansi)");
        derived.out().render("$(red derived)");
        assertEquals("\033[31mansi\033[m\033[31mderived\033[m", source.output());
    }

    @Test
    void effectiveFormattingAndIndependentFactoriesCaptureModeAndLevel() {
        ConsoleRecorder selected = ConsoleRecorder.create(Console.builder()
                .from(console(true))
                .build());
        Logger captured;
        AnsiState.enable();
        try (Console.Binding ignored = Console.bind(selected)) {
            assertEquals("\033[31mtext\033[m", Ansi.current().render("$(red text)"));
            assertEquals("\033[1;33mwarning: \033[mtext", Logger.Formatter.current().format(Level.WARN, null, "text"));
            captured = Logger.create(selected.out().printStream(), selected.err().printStream(), Level.INFO,
                    Logger.Formatter.ansi());
        }
        AnsiState.disable();
        try (Console.Binding ignored = Console.bind(console(false))) {
            assertEquals("text", Ansi.current().render("$(red text)"));
            captured.info("$(blue captured)");
        }
        assertEquals("\033[34mcaptured\033[m" + System.lineSeparator(), selected.output());
    }

    private static Console console(boolean ansi) {
        return Console.builder()
                .input(ConsoleInput.empty())
                .output(ConsoleOutput.create(new ByteArrayOutputStream(), ansi ? Ansi.ansi() : Ansi.plain()))
                .error(ConsoleOutput.create(new ByteArrayOutputStream(), ansi ? Ansi.ansi() : Ansi.plain()))
                .build();
    }

    private static ConsoleOutput lineOutput(ConsoleOutput source, Predicate<String> filter, Function<String, String> transform) {
        return ConsoleOutput.create(OutputStreams.lines(source.outputStream(), filter, transform), source.renderer());
    }
    private static boolean rendersAnsi(ConsoleOutput output) {
        return output.renderText("$(red text)").startsWith("\033[");
    }
}
