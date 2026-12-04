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
import java.io.PrintStream;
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
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ConsoleContextTest {
    @AfterEach
    void reset() {
        GlobalConsole.resetConfiguration();
    }

    @Test
    void cachedGlobalReferencesFollowNestedBindingsAndRestoreAfterExceptions() {
        Console global = Console.global();
        Console.Output output = global.out();
        PrintStream raw = output.raw();
        Logger logger = Logger.global();
        Console first = console(false).recording();
        Console second = console(true).recording();
        assertSame(global, Console.global());
        assertSame(logger, Logger.global());
        try (Console.Binding outer = Console.bind(first)) {
            output.print("$(red first)");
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
        Console selected = Console.builder(console(false))
                .input(new ByteArrayInputStream("answer\n".getBytes(StandardCharsets.UTF_8))).build().recording();
        Console.Output output = Console.global().out();
        PrintStream error = Console.global().err().raw();
        try (Console.Binding outer = Console.bind(selected)) {
            Console derived = Console.builder(Console.global()).input(Console.global().in().raw())
                    .output(output.lines(line -> true, line -> "[" + line + "]")).error(error).build();
            assertSame(selected.in(), derived.in());
            try (Console.Binding inner = Console.bind(derived)) {
                Console.global().out().println("line");
                Console.global().err().print("error");
                assertEquals("answer", Console.global().in().readLine());
            }
        }
        assertEquals("[line]" + System.lineSeparator(), selected.recorder().stdOut());
        assertEquals("error", selected.recorder().stdErr());
    }

    @Test
    void cachedGlobalRecordingChannelsRetainUtf8ProducerStateAcrossWrites() throws Exception {
        Console recorded = Console.global().recording();
        PrintStream raw = recorded.out().raw();
        try (Console.Binding ignored = Console.bind(console(false))) {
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
        assertThrows(IllegalStateException.class, outer::close);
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
        inner.close();
        assertFalse(Console.global().ansi());
        outer.close();
        assertThrows(IllegalStateException.class, outer::close);
    }

    @Test
    void currentSnapshotsModeButSharesLoggerSettingsAndRecorder() {
        GlobalConsole.enable();
        Console captured = Console.current();
        Level saved = Console.global().logger().level();
        try {
            GlobalConsole.disable();
            assertTrue(captured.ansi());
            assertFalse(Console.global().ansi());
            captured.logger().level(Level.WARN);
            assertEquals(Level.WARN, Logger.global().level());
            Console recorded = console(true).recording();
            try (Console.Binding ignored = Console.bind(recorded)) {
                Console current = Console.current();
                assertSame(recorded.recorder(), current.recorder());
                current.logger().level(Level.DEBUG);
                assertEquals(Level.DEBUG, recorded.logger().level());
            }
        } finally {
            Console.global().logger().level(saved);
        }
    }

    @Test
    void bindingNormalizesGlobalAndDetachedForwarders() {
        try (Console.Binding outer = Console.bind(console(true));
             Console.Binding inner = Console.bind(Console.global())) {
            assertTrue(Console.global().ansi());
            assertTrue(Console.current().ansi());
        }
        Console detached = Console.global().detach();
        try (Console.Binding ignored = Console.bind(detached)) {
            assertEquals(GlobalConsole.ansiEnabled(), Console.global().ansi());
        }
    }

    @Test
    void boundDetachmentPreservesSelectionDecoratorsAndSettingsAcrossThreads() throws Exception {
        Console recorded = console(true).recording();
        Console detached;
        try (Console.Binding ignored = Console.bind(recorded)) {
            detached = Console.global().detach();
        }
        recorded.logger().level(Level.DEBUG);
        Console receiving = console(false).recording();
        CompletableFuture<Void> finished = new CompletableFuture<>();
        Thread thread = new Thread(() -> {
            try (Console.Binding outer = Console.bind(receiving);
                 Console.Binding inner = Console.bind(detached)) {
                assertTrue(Console.global().ansi());
                assertEquals(Level.DEBUG, Logger.global().level());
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
    void unboundDetachmentIgnoresReceivingBindingAndFollowsMutableFallback() throws Exception {
        Console detached = Console.global().detach();
        Level saved = Logger.global().level();
        try {
            GlobalConsole.disable();
            Console.global().logger().level(Level.WARN);
            try (Console.Binding ignored = Console.bind(console(true))) {
                assertTrue(Console.global().ansi());
                assertFalse(detached.ansi());
                assertEquals(Level.WARN, detached.logger().level());
                GlobalConsole.enable();
                assertTrue(detached.ansi());
            }
        } finally {
            Logger.global().level(saved);
        }
    }

    @Test
    void recordingAfterUnboundDetachmentKeepsFollowingFallbackAndIgnoresReceivingBinding() {
        Console detached = Console.global().detach().recording();
        Console.Recorder recorder = detached.recorder();
        GlobalConsole.enable();
        try (Console.Binding ignored = Console.bind(console(false))) {
            assertTrue(detached.ansi());
            assertFalse(Console.global().ansi());
            GlobalConsole.disable();
            assertFalse(detached.ansi());
            assertSame(recorder, detached.detach().recorder());
        }
    }

    @Test
    void bindingsAreThreadLocalAndNotInherited() throws Exception {
        GlobalConsole.disable();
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
        Console source = Console.builder(console(true)).input(new ByteArrayInputStream("a\nb\n".getBytes(StandardCharsets.UTF_8)))
                .level(Level.DEBUG).build().recording();
        Console derived = Console.builder(source).ansi(false).level(Level.WARN).build();
        assertSame(source.in(), derived.in());
        assertSame(source.recorder(), derived.recorder());
        assertNotSame(source.logger(), derived.logger());
        assertEquals("a", source.in().readLine());
        assertEquals("b", derived.in().readLine());
        source.out().print("$(red ansi)");
        derived.out().print("$(red plain)");
        source.logger().level(Level.INFO);
        assertEquals(Level.WARN, derived.logger().level());
        assertEquals("\033[31mansi\033[mplain", source.recorder().output());
    }

    @Test
    void effectiveFormattingAndIndependentFactoriesCaptureModeAndLevel() {
        Console selected = console(true).recording();
        Logger captured;
        try (Console.Binding ignored = Console.bind(selected)) {
            assertEquals("\033[31mtext\033[m", RichText.current().render("$(red text)"));
            assertEquals("\033[1;33mwarning: \033[mtext", Logger.Formatter.current().format(Level.WARN, null, "text"));
            captured = Logger.create();
        }
        selected.logger().level(Level.ERROR);
        try (Console.Binding ignored = Console.bind(console(false))) {
            assertEquals("text", RichText.current().render("$(red text)"));
            captured.info("$(blue captured)");
        }
        assertEquals("\033[34mcaptured\033[m" + System.lineSeparator(), selected.recorder().output());
    }

    private static Console console(boolean ansi) {
        return Console.builder().input(InputStream.nullInputStream()).output(new ByteArrayOutputStream())
                .error(new ByteArrayOutputStream()).ansi(ansi).level(Level.INFO).build();
    }
}
