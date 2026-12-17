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
import java.io.PrintStream;
import java.net.URL;
import java.net.URLClassLoader;
import java.time.Duration;
import java.util.Properties;

import io.helidon.build.common.ansi.Ansi;
import io.helidon.build.common.ansi.AnsiState;
import io.helidon.build.common.logging.Logger;
import io.helidon.build.common.logging.Logger.Level;

import org.junit.jupiter.api.Test;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

class ConsoleBuilderTest {
    @Test
    void bareConstructionDoesNotLoadGlobalStateOrReadGlobalConfiguration() throws Exception {
        Properties original = System.getProperties();
        Properties guarded = new Properties(original) {
            @Override
            public String getProperty(String key) {
                if (key.equals(AnsiState.PROPERTY) || key.equals("jansi.force") || key.equals(Logger.LEVEL_PROPERTY)) {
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
                        || name.equals("io.helidon.build.common.ansi.AnsiState")) {
                    throw new AssertionError("standalone construction loaded " + name);
                }
                return super.loadClass(name, resolve);
            }
        }) {
            System.setProperties(guarded);
            Class<?> consoleType = loader.loadClass(Console.class.getName());
            Object builder = consoleType.getMethod("builder").invoke(null);
            Object console = loader.loadClass(Console.Builder.class.getName()).getMethod("build").invoke(builder);
            Object output = consoleType.getMethod("out").invoke(console);
            assertEquals("plain", output.getClass().getMethod("renderText", String.class).invoke(output, "$(red plain)"));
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
                if (key.equals(AnsiState.PROPERTY) || key.equals("jansi.force") || key.equals(Logger.LEVEL_PROPERTY)) {
                    throw new AssertionError("standalone logging read " + key);
                }
                return super.getProperty(key);
            }
        };
        URL classes = Console.class.getProtectionDomain().getCodeSource().getLocation();
        try (URLClassLoader loader = new URLClassLoader(new URL[]{classes}, ClassLoader.getPlatformClassLoader())) {
            System.setProperties(guarded);
            Class<?> loggerType = loader.loadClass(Logger.class.getName());
            Class<?> levelType = loader.loadClass(Level.class.getName());
            Class<?> outputType = loader.loadClass(ConsoleOutput.class.getName());
            PrintStream discard = new PrintStream(OutputStream.nullOutputStream());
            Object logger = loggerType.getMethod("create", PrintStream.class, PrintStream.class, levelType)
                    .invoke(null, discard, discard, levelType.getField("INFO").get(null));
            Object output = outputType.getMethod("create", OutputStream.class).invoke(null, discard);
            loggerType.getMethod("info", String.class, Object[].class).invoke(logger, "diagnostic", new Object[0]);
            outputType.getMethod("println", String.class).invoke(output, "independent");
        } finally {
            System.setProperties(original);
        }
    }

    @Test
    void defaultChannelsAreIndependentOfTheAmbientConsole() throws Exception {
        Console.Builder builder = Console.builder();
        Console first = builder.build();
        Console second;
        try (Console.Binding ignored = Console.bind(source(true, "bound"))) {
            second = builder.build();
            assertEquals("plain", second.out().renderText("$(red plain)"));
        }
        assertSame(first.in(), second.in());
        assertNotSame(first.out(), first.err());
        try (InputStream held = first.in().stream()) {
            assertTimeoutPreemptively(Duration.ofSeconds(1), () -> assertEquals(-1, second.in().read()));
            assertEquals(-1, held.read());
        }
    }

    @Test
    void mutatingTheBuilderKeepsEarlierChannelsAndRenderers() throws Exception {
        ByteArrayOutputStream firstOutput = new ByteArrayOutputStream();
        ByteArrayOutputStream firstError = new ByteArrayOutputStream();
        Console.Builder builder = Console.builder()
                .input(ConsoleInput.create(new ByteArrayInputStream("first".getBytes(UTF_8))))
                .output(ConsoleOutput.create(firstOutput, Ansi.ansi()))
                .error(ConsoleOutput.create(firstError, Ansi.ansi()));
        Console first = builder.build();
        Console second = builder.input(ConsoleInput.empty())
                .output(ConsoleOutput.create(OutputStream.nullOutputStream()))
                .error(ConsoleOutput.create(OutputStream.nullOutputStream()))
                .build();
        assertEquals("first", first.in().readLine());
        assertEquals(-1, second.in().read());
        first.out().render("$(red out)");
        first.err().print("err");
        assertEquals("\033[31mout\033[m", firstOutput.toString(UTF_8));
        assertEquals("err", firstError.toString(UTF_8));
        assertEquals("plain", second.out().renderText("$(red plain)"));
    }

    @Test
    void fromCapturesTheBindingAtTheCallInsteadOfAtBuildTime() throws Exception {
        ConsoleRecorder first = source(true, "first");
        ConsoleRecorder second = source(false, "second");
        Console.Builder builder;
        try (Console.Binding ignored = Console.bind(first)) {
            builder = Console.builder().from(Console.global());
        }
        try (Console.Binding ignored = Console.bind(second)) {
            Console captured = builder.build();
            assertSame(first.out(), captured.out());
            assertSame(first.err(), captured.err());
            assertEquals("first", captured.in().readLine());
            captured.out().render("$(red first)");
            Console replacement = builder.from(Console.global()).build();
            assertEquals("second", replacement.in().readLine());
            replacement.out().render("$(red second)");
        }
        assertEquals("\033[31mfirst\033[m", first.output());
        assertEquals("second", second.output());
    }

    @Test
    void borrowedDestinationOverrideRetainsTheRenderer() {
        ConsoleRecorder source = source(true, "source");
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        Console console = Console.builder().from(source).output(output).build();
        console.out().render("$(red styled)");
        assertEquals("\033[31mstyled\033[m", output.toString(UTF_8));
        assertEquals("", source.output());
        assertSame(source.err(), console.err());
    }

    private static ConsoleRecorder source(boolean ansi, String input) {
        return ConsoleRecorder.create(Console.builder()
                .input(ConsoleInput.create(new ByteArrayInputStream(input.getBytes(UTF_8))))
                .output(ConsoleOutput.create(OutputStream.nullOutputStream(), ansi ? Ansi.ansi() : Ansi.plain()))
                .build());
    }
}
