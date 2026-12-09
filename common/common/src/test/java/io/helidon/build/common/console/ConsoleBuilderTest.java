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
import java.net.URL;
import java.net.URLClassLoader;
import java.time.Duration;
import java.util.Properties;

import io.helidon.build.common.logging.Logger;
import io.helidon.build.common.logging.Logger.Level;

import org.junit.jupiter.api.Test;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ConsoleBuilderTest {
    @Test
    void bareConstructionDoesNotLoadGlobalStateOrReadGlobalConfiguration() throws Exception {
        Properties original = System.getProperties();
        Properties guarded = new Properties(original) {
            @Override
            public String getProperty(String key) {
                if (key.equals(Console.ANSI_PROPERTY) || key.equals("jansi.force") || key.equals(Logger.LEVEL_PROPERTY)) {
                    throw new AssertionError("standalone construction read " + key);
                }
                return super.getProperty(key);
            }
        };
        URL classes = Console.class.getProtectionDomain().getCodeSource().getLocation();
        try (URLClassLoader loader = new URLClassLoader(new URL[]{classes}, ClassLoader.getPlatformClassLoader()) {
            @Override
            protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
                if (name.startsWith("io.helidon.build.common.console.GlobalConsole")
                        || name.equals("io.helidon.build.common.console.AnsiState")) {
                    throw new AssertionError("standalone construction loaded " + name);
                }
                return super.loadClass(name, resolve);
            }
        }) {
            System.setProperties(guarded);
            Class<?> consoleType = loader.loadClass(Console.class.getName());
            Object builder = consoleType.getMethod("builder").invoke(null);
            Object console = loader.loadClass(Console.Builder.class.getName()).getMethod("build").invoke(builder);
            assertEquals(false, consoleType.getMethod("ansi").invoke(console));
            assertSame(console, consoleType.getMethod("detach").invoke(console));
            Object input = consoleType.getMethod("in").invoke(console);
            Class<?> inputType = loader.loadClass(ConsoleInput.class.getName());
            assertEquals(true, inputType.getMethod("exhausted").invoke(input));
            assertEquals(-1, inputType.getMethod("read").invoke(input));
            Object output = consoleType.getMethod("out").invoke(console);
            loader.loadClass(ConsoleOutput.class.getName()).getMethod("render", String.class).invoke(output, "$(red discarded)");
        } finally {
            System.setProperties(original);
        }
    }

    @Test
    void loggingAdaptersDoNotInitializeGlobalConfiguration() throws Exception {
        Properties original = System.getProperties();
        Properties guarded = new Properties(original) {
            @Override
            public String getProperty(String key) {
                if (key.equals(Console.ANSI_PROPERTY) || key.equals("jansi.force") || key.equals(Logger.LEVEL_PROPERTY)) {
                    throw new AssertionError("standalone logging read " + key);
                }
                return super.getProperty(key);
            }
        };
        URL classes = Console.class.getProtectionDomain().getCodeSource().getLocation();
        try (URLClassLoader loader = new URLClassLoader(new URL[]{classes}, ClassLoader.getPlatformClassLoader())) {
            System.setProperties(guarded);
            Class<?> consoleType = loader.loadClass(Console.class.getName());
            Object builder = consoleType.getMethod("builder").invoke(null);
            Object console = loader.loadClass(Console.Builder.class.getName()).getMethod("build").invoke(builder);
            Class<?> loggerType = loader.loadClass(Logger.class.getName());
            Class<?> levelType = loader.loadClass(Level.class.getName());
            Class<?> outputType = loader.loadClass(ConsoleOutput.class.getName());
            Object logger = loggerType.getMethod("create", consoleType, levelType)
                    .invoke(null, console, levelType.getField("INFO").get(null));
            Object output = outputType.getMethod("logging", loggerType, levelType)
                    .invoke(null, logger, levelType.getField("INFO").get(null));
            outputType.getMethod("println", String.class).invoke(output, "independent");
        } finally {
            System.setProperties(original);
        }
    }

    @Test
    void defaultChannelsAreIndependentForEveryBuild() throws Exception {
        Console.Builder builder = Console.builder();
        Console first = builder.build();
        Console second;
        try (Console.Binding ignored = Console.bind(source(true, "bound", ConsoleRecorder.create()))) {
            second = builder.build();
            assertFalse(second.ansi());
            assertEquals("", second.recorder().output());
        }
        assertNotSame(first.in(), second.in());
        assertNotSame(first.out(), second.out());
        assertNotSame(first.err(), second.err());
        assertNotSame(first.out(), first.err());
        try (InputStream held = first.in().stream()) {
            assertTimeoutPreemptively(Duration.ofSeconds(1), () -> assertEquals(-1, second.in().read()));
            assertEquals(-1, held.read());
        }
        assertTrue(first.in().exhausted());
        assertFalse(first.in().inheritable());
        first.out().print("discarded");
        second.err().print("discarded");
        assertEquals("", first.recorder().output());
        assertEquals("", second.recorder().output());
    }

    @Test
    void mutatingTheBuilderKeepsEarlierChannelsRecorderAnsiAndLevel() throws Exception {
        ByteArrayOutputStream firstOutput = new ByteArrayOutputStream();
        ByteArrayOutputStream firstError = new ByteArrayOutputStream();
        ConsoleRecorder recorder = ConsoleRecorder.create();
        Console.Builder builder = Console.builder()
                .input(new ByteArrayInputStream("first".getBytes(UTF_8)))
                .output(firstOutput)
                .error(firstError)
                .ansi(true)
                .recorder(recorder);
        Console first = builder.build();
        Console second = builder.input(InputStream.nullInputStream())
                .output(new ByteArrayOutputStream())
                .error(new ByteArrayOutputStream())
                .ansi(false)
                .recorder(ConsoleRecorder.empty())
                .build();
        assertEquals("first", first.in().readLine());
        assertEquals(-1, second.in().read());
        first.out().render("$(red out)");
        first.err().print("err");
        second.out().print("second");
        assertEquals("\033[31mout\033[m", firstOutput.toString(UTF_8));
        assertEquals("err", firstError.toString(UTF_8));
        assertEquals("\033[31mout\033[merr", recorder.output());
        assertSame(first, first.detach());
        assertSame(second, second.detach());
    }

    @Test
    void initialLevelRejectsNull() {
        Console.Builder builder = Console.builder();
    }

    @Test
    void fromReplacesAllPriorConfigurationImmediately() throws Exception {
        ConsoleRecorder inherited = ConsoleRecorder.create();
        Console source = source(true, "source", inherited);
        Console other = source(false, "other", ConsoleRecorder.create());
        Console.Builder builder = Console.builder()
                .from(other)
                .ansi(false)
                .input(ConsoleInput.empty())
                .output(new ByteArrayOutputStream())
                .error(new ByteArrayOutputStream())
                .recorder(ConsoleRecorder.empty())
                .from(source);
        Console captured = builder.build();
        Console repeated = builder.build();
        assertTrue(captured.ansi());
        assertSame(source.in(), captured.in());
        assertSame(inherited, captured.recorder());
        assertEquals("source", captured.in().readLine());
        captured.out().print("out");
        captured.err().print("err");
        assertEquals("outerr", inherited.output());
        assertEquals("", other.recorder().output());

        Console replacement = builder.from(other)
                .build();
        assertFalse(replacement.ansi());
        assertSame(other.in(), replacement.in());
        assertSame(other.recorder(), replacement.recorder());
        replacement.out().print("other");
        assertEquals("other", other.recorder().output());
        assertEquals("outerr", inherited.output());
    }

    @Test
    void settersAfterFromOverrideEachCapturedValue() throws Exception {
        Console source = source(true, "source", ConsoleRecorder.create());
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        ConsoleRecorder recorder = ConsoleRecorder.create();
        Console console = Console.builder()
                .from(source)
                .input(new ByteArrayInputStream("replacement".getBytes(UTF_8)))
                .output(out)
                .error(err)
                .ansi(false)
                .recorder(recorder)
                .build();
        assertEquals("replacement", console.in().readLine());
        assertFalse(console.ansi());
        assertSame(recorder, console.recorder());
        console.out().render("$(red out)");
        console.err().print("err");
        assertEquals("out", out.toString(UTF_8));
        assertEquals("err", err.toString(UTF_8));
        assertEquals("outerr", recorder.output());
        assertEquals("", source.recorder().output());
    }

    @Test
    void fromCapturesTheBindingAtTheCallInsteadOfAtBuildTime() {
        Console first = source(true, "first", ConsoleRecorder.create());
        Console second = source(false, "second", ConsoleRecorder.create());
        Console.Builder builder = Console.builder();
        try (Console.Binding ignored = Console.bind(first)) {
            builder.from(Console.global());
        }
        try (Console.Binding ignored = Console.bind(second)) {
            Console captured = builder.build();
            assertTrue(captured.ansi());
            assertSame(first.in(), captured.in());
            captured.out().render("$(red first)");
            builder.from(Console.global());
        }
        Console captured = builder.build();
        assertFalse(captured.ansi());
        assertSame(second.in(), captured.in());
        captured.out().print("second");
        assertEquals("\033[31mfirst\033[m", first.recorder().output());
        assertEquals("second", second.recorder().output());
    }

    @Test
    void recorderSelectionIsAppliedAtBuildTimeAndTheLastSetterWins() {
        ConsoleRecorder first = ConsoleRecorder.create();
        ConsoleRecorder second = ConsoleRecorder.create();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        Console.Builder builder = Console.builder()
                .recorder(first)
                .output(out)
                .error(err)
                .recorder(second);
        Console console = builder.build();
        console.out().print("out");
        console.err().print("err");
        assertEquals("", first.output());
        assertEquals("outerr", second.output());
        builder.recorder(ConsoleRecorder.empty())
                .build().out().print("unrecorded");
        builder.recorder(first)
                .build().err().print("new");
        assertEquals("new", first.output());
        assertEquals("outerr", second.output());
        assertEquals("outunrecorded", out.toString(UTF_8));
        assertEquals("errnew", err.toString(UTF_8));
    }

    @Test
    void repeatedBuildsShareTheRecorderAndRestoringItRetainsCollectedText() {
        ConsoleRecorder recorder = ConsoleRecorder.create();
        Console.Builder builder = Console.builder()
                .recorder(recorder);
        Console first = builder.build();
        Console second = builder.build();
        assertSame(recorder, first.recorder());
        assertSame(recorder, second.recorder());
        first.out().print("first");
        second.err().print("second");
        builder.recorder(ConsoleRecorder.empty())
                .build().out().print("omitted");
        builder.recorder(recorder)
                .build().out().print("restored");
        assertEquals("firstsecondrestored", recorder.output());
    }

    @Test
    void emptyAndReplacementRecordersPreserveDownstreamRecording() {
        ConsoleRecorder inherited = ConsoleRecorder.create();
        Console source = source(false, "", inherited);
        source.out().print("before");
        Console empty = Console.builder()
                .from(source)
                .recorder(ConsoleRecorder.empty())
                .build();
        empty.out().print("borrowed");
        assertEquals("", empty.recorder().output());
        ConsoleRecorder replacement = ConsoleRecorder.create();
        Console replaced = Console.builder()
                .from(empty)
                .recorder(replacement)
                .build();
        replaced.out().print("new");
        Console restored = Console.builder()
                .from(source)
                .recorder(inherited)
                .build();
        restored.out().print("restored");
        assertEquals("beforeborrowednewrestored", inherited.output());
        assertEquals("new", replacement.output());
        assertSame(inherited, restored.recorder());
    }

    private static Console source(boolean ansi, String input, ConsoleRecorder recorder) {
        return Console.builder()
                .input(new ByteArrayInputStream(input.getBytes(UTF_8)))
                .ansi(ansi)
                .recorder(recorder)
                .build();
    }
}
