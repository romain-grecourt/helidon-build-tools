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
import io.helidon.build.common.ansi.AnsiState;
import io.helidon.build.common.ansi.RichText;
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
    @AfterEach
    void reset() {
        AnsiState.reset();
    }

    @Test
    void globalFacadesFollowNestedBindingsAndRestoreAfterExceptions() {
        Console global = Console.global();
        Logger logger = Logger.global();
        Console first = Console.builder().from(console(false)).recorder(ConsoleRecorder.create()).build();
        Console second = Console.builder().from(console(true)).recorder(ConsoleRecorder.create()).build();
        try (Console.Binding outer = Console.bind(first);
             Logger.Binding logging = Logger.bind(
                     Logger.create(first.out().printStream(), first.err().printStream(), Level.INFO))) {
            global.out().render("$(red first)");
            logger.info("log");
            assertThrows(IllegalArgumentException.class, () -> {
                try (Console.Binding inner = Console.bind(second);
                     Logger.Binding nested = Logger.bind(Logger.create(second.out().printStream(), second.err().printStream(),
                                                                      Level.INFO, true))) {
                    assertTrue(global.ansi());
                    assertSame(second.recorder(), global.recorder());
                    logger.info("$(blue second)");
                    throw new IllegalArgumentException("unwind");
                }
            });
            assertFalse(global.ansi());
            global.out().print(" after");
            assertEquals("firstlog" + System.lineSeparator() + " after", first.recorder().output());
            assertEquals("\033[34msecond\033[m" + System.lineSeparator(), second.recorder().output());
        }
    }

    @Test
    void derivedAdaptersAndBorrowedRawGlobalChannelsCannotResolveBackIntoTheirOwnBinding() throws Exception {
        Console selected = Console.builder()
                .from(console(false))
                .input(ConsoleInput.create(new ByteArrayInputStream("answer\n".getBytes(StandardCharsets.UTF_8))))
                .recorder(ConsoleRecorder.create())
                .build();
        try (Console.Binding outer = Console.bind(selected)) {
            ConsoleOutput output = Console.global().out();
            ConsoleOutput error = Console.global().err();
            Console derived = Console.builder()
                    .from(Console.global())
                    .input(Console.global().in())
                    .recorder(ConsoleRecorder.empty())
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
        assertEquals("[line]" + System.lineSeparator(), selected.recorder().stdOut());
        assertEquals("error", selected.recorder().stdErr());
    }

    @Test
    void cachedGlobalRecordingChannelsRetainUtf8ProducerStateAcrossWrites() throws Exception {
        Console recorded;
        try (Console.Binding ignored = Console.bind(console(false))) {
            recorded = Console.builder()
                    .from(Console.global())
                    .recorder(ConsoleRecorder.create())
                    .build();
        }
        try (OutputStream raw = recorded.out().outputStream()) {
            for (byte value : "é🙂".getBytes(StandardCharsets.UTF_8)) {
                raw.write(value);
                raw.flush();
            }
        }
        assertEquals("é🙂", recorded.recorder().stdOut());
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
        assertTrue(Console.global().ansi());
        inner.close();
        assertFalse(Console.global().ansi());
        outer.close();
        assertEquals("Already closed", assertThrows(IllegalStateException.class, outer::close).getMessage());
    }

    @Test
    void detachmentKeepsProcessSettingsLiveAndBoundConsoleIdentity() {
        AnsiState.enable();
        try {
            Console captured = Console.global().detach();
            AnsiState.disable();
            assertFalse(captured.ansi());
            assertFalse(Console.global().ansi());
            Console recorded = Console.builder()
                    .from(console(true))
                    .recorder(ConsoleRecorder.create())
                    .build();
            try (Console.Binding ignored = Console.bind(recorded)) {
                Console current = Console.global().detach();
                assertSame(recorded.recorder(), current.recorder());
            }
        } finally {
            AnsiState.reset();
        }
    }

    @Test
    void bindingNormalizesGlobalAndAcceptsDetachedConsoles() {
        try (Console.Binding outer = Console.bind(console(true));
             Console.Binding inner = Console.bind(Console.global())) {
            assertTrue(Console.global().ansi());
            assertTrue(Console.global().detach().ansi());
        }
        Console detached = Console.global().detach();
        try (Console.Binding ignored = Console.bind(detached)) {
            assertSame(detached, GlobalConsole.current());
            assertEquals(detached.ansi(), Console.global().ansi());
        }
    }

    @Test
    void boundDetachmentPreservesSelectionDecoratorsAndSettingsAcrossThreads() throws Exception {
        Console recorded = Console.builder()
                .from(console(true))
                .recorder(ConsoleRecorder.create())
                .build();
        Console detached;
        try (Console.Binding ignored = Console.bind(recorded)) {
            detached = Console.global().detach();
        }
        Console receiving = Console.builder()
                .from(console(false))
                .recorder(ConsoleRecorder.create())
                .build();
        CompletableFuture<Void> finished = new CompletableFuture<>();
        Thread thread = new Thread(() -> {
            try (Console.Binding outer = Console.bind(receiving);
                 Console.Binding inner = Console.bind(detached);
                 Logger.Binding logging = Logger.bind(Logger.create(detached.out().printStream(), detached.err().printStream(),
                                                                  Level.INFO, detached.ansi()))) {
                assertTrue(Console.global().ansi());
                assertSame(recorded.recorder(), Console.global().recorder());
                Logger.global().info("captured");
                finished.complete(null);
            } catch (Throwable e) {
                finished.completeExceptionally(e);
            }
        });
        thread.start();
        finished.get();
        thread.join();
        assertEquals("captured" + System.lineSeparator(), recorded.recorder().output());
        assertEquals("", receiving.recorder().output());
    }

    @Test
    void processConsoleKeepsItsLiveModeAcrossThreadHandoff() throws Exception {
        AnsiState.enable();
        Console detached = Console.global().detach();
        AnsiState.disable();
        CompletableFuture.runAsync(() -> {
            try (Console.Binding ignored = Console.bind(console(false))) {
                assertFalse(detached.ansi());
                assertEquals("plain", detached.render("$(red plain)"));
                AnsiState.enable();
                assertEquals("\033[31mlive\033[m", detached.render("$(red live)"));
                assertSame(detached, detached.detach());
            }
        }).get();
    }

    @Test
    void recordingAfterUnboundDetachmentKeepsCapturedFallbackModeAndRecorder() {
        AnsiState.disable();
        Console detached = Console.builder()
                .from(Console.global().detach())
                .recorder(ConsoleRecorder.create())
                .build();
        ConsoleRecorder recorder = detached.recorder();
        AnsiState.enable();
        try (Console.Binding ignored = Console.bind(console(true))) {
            assertFalse(detached.ansi());
            assertTrue(Console.global().ansi());
            Console captured = detached.detach();
            assertSame(recorder, captured.recorder());
            assertSame(captured, captured.detach());
        }
    }

    @Test
    void bindingsAreThreadLocalAndNotInherited() throws Exception {
        AnsiState.disable();
        CompletableFuture<Boolean> enabled = new CompletableFuture<>();
        try (Console.Binding ignored = Console.bind(console(true))) {
            Thread thread = new Thread(() -> enabled.complete(Console.global().ansi()));
            thread.start();
            assertFalse(enabled.get());
            thread.join();
            assertTrue(Console.global().ansi());
        }
    }

    @Test
    void derivationSharesInputDestinationsAndRecordingButOwnsItsLevel() throws Exception {
        Console source = Console.builder()
                .from(console(true))
                .input(ConsoleInput.create(new ByteArrayInputStream("a\nb\n".getBytes(StandardCharsets.UTF_8))))
                .recorder(ConsoleRecorder.create())
                .build();
        Console derived = Console.builder()
                .from(source)
                .ansi(false)
                .build();
        assertSame(source.in(), derived.in());
        assertSame(source.recorder(), derived.recorder());
        assertEquals("a", source.in().readLine());
        assertEquals("b", derived.in().readLine());
        source.out().render("$(red ansi)");
        derived.out().render("$(red plain)");
        assertEquals("\033[31mansi\033[mplain", source.recorder().output());
    }

    @Test
    void effectiveFormattingAndIndependentFactoriesCaptureModeAndLevel() {
        Console selected = Console.builder()
                .from(console(true))
                .recorder(ConsoleRecorder.create())
                .build();
        Logger captured;
        try (Console.Binding ignored = Console.bind(selected)) {
            assertEquals("\033[31mtext\033[m", RichText.current().render("$(red text)"));
            assertEquals("\033[1;33mwarning: \033[mtext", Logger.Formatter.of(selected.ansi()).format(Level.WARN, null, "text"));
            captured = Logger.create(selected.out().printStream(), selected.err().printStream(), Level.INFO, selected.ansi());
        }
        try (Console.Binding ignored = Console.bind(console(false))) {
            assertEquals("text", RichText.current().render("$(red text)"));
            captured.info("$(blue captured)");
        }
        assertEquals("\033[34mcaptured\033[m" + System.lineSeparator(), selected.recorder().output());
    }

    private static Console console(boolean ansi) {
        return Console.builder()
                .input(ConsoleInput.empty())
                .output(new ByteArrayOutputStream())
                .error(new ByteArrayOutputStream())
                .ansi(ansi)
                .build();
    }

    private static ConsoleOutput lineOutput(ConsoleOutput source, Predicate<String> filter, Function<String, String> transform) {
        return ConsoleOutput.rendering(ConsoleOutput.create(OutputStreams.lines(source.outputStream(), filter, transform)),
                source::ansi);
    }
}
