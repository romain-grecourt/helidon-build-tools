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
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicReference;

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
    void cachedGlobalReferencesFollowNestedBindingsAndRestoreAfterExceptions() {
        Console global = Console.global();
        ConsoleOutput output = global.out();
        ConsoleOutput raw = output;
        Logger logger = Logger.global();
        Console first = Console.builder()
                .from(console(false))
                .recorder(ConsoleRecorder.create())
                .build();
        Console second = Console.builder()
                .from(console(true))
                .recorder(ConsoleRecorder.create())
                .build();
        assertSame(global, Console.global());
        assertSame(logger, Logger.global());
        try (Console.Binding outer = Console.bind(first)) {
            output.render("$(red first)");
            raw.print(" raw");
            logger.info("log");
            assertThrows(IllegalArgumentException.class, () -> {
                try (Console.Binding inner = Console.bind(second)) {
                    assertTrue(global.ansi());
                    assertSame(second.recorder(), global.recorder());
                    logger.info("$(blue second)");
                    throw new IllegalArgumentException("unwind");
                }
            });
            assertFalse(global.ansi());
            raw.print(" after");
            assertEquals("first rawlog" + System.lineSeparator() + " after", first.recorder().output());
            assertEquals("\033[34msecond\033[m" + System.lineSeparator(), second.recorder().output());
        }
    }

    @Test
    void derivedAdaptersAndBorrowedRawGlobalChannelsCannotResolveBackIntoTheirOwnBinding() throws Exception {
        Console selected = Console.builder()
                .from(console(false))
                .input(new ByteArrayInputStream("answer\n".getBytes(StandardCharsets.UTF_8)))
                .recorder(ConsoleRecorder.create())
                .build();
        ConsoleOutput output = Console.global().out();
        ConsoleOutput error = Console.global().err();
        try (Console.Binding outer = Console.bind(selected)) {
            Console derived = Console.builder()
                    .from(Console.global())
                    .input(Console.global().in())
                    .output(output.lines(line -> true, line -> "[" + line + "]"))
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
    void fallbackDetachmentCopiesSettingsWhileBoundDetachmentKeepsIdentity() {
        AnsiState.enable();
        try {
            Console captured = Console.global().detach();
            AnsiState.disable();
            assertTrue(captured.ansi());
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
                 Console.Binding inner = Console.bind(detached)) {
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
    void unboundDetachmentCapturesFallbackMode() throws Exception {
        AnsiState.enable();
        Console detached = Console.global().detach();
        Level saved = Logger.global().level();
        try {
            AnsiState.disable();
            Console later = Console.global().detach();
            CompletableFuture.runAsync(() -> {
                try (Console.Binding ignored = Console.bind(console(false))) {
                    assertFalse(Console.global().ansi());
                    assertTrue(detached.ansi());
                    assertEquals("\033[31mcaptured\033[m", detached.render("$(red captured)"));
                    assertEquals("\033[31mcaptured\033[m", detached.render("$(red captured)"));
                    AnsiState.enable();
                    assertFalse(later.ansi());
                    assertEquals("plain", later.render("$(red plain)"));
                    assertSame(detached, detached.detach());
                }
            }).get();
            assertEquals(saved, Logger.global().level());
        } finally {
            Logger.global().level(saved);
        }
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
                .input(new ByteArrayInputStream("a\nb\n".getBytes(StandardCharsets.UTF_8)))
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
            assertEquals("\033[1;33mwarning: \033[mtext", Logger.Formatter.current().format(Level.WARN, null, "text"));
            captured = Logger.create();
        }
        try (Console.Binding ignored = Console.bind(console(false))) {
            assertEquals("text", RichText.current().render("$(red text)"));
            captured.info("$(blue captured)");
        }
        assertEquals("\033[34mcaptured\033[m" + System.lineSeparator(), selected.recorder().output());
    }

    private static Console console(boolean ansi) {
        return Console.builder()
                .input(InputStream.nullInputStream())
                .output(new ByteArrayOutputStream())
                .error(new ByteArrayOutputStream())
                .ansi(ansi)
                .build();
    }
}
