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
package io.helidon.build.common.test.utils;

import io.helidon.build.common.Ambient;
import io.helidon.build.common.ansi.AnsiState;
import io.helidon.build.common.console.Console;
import io.helidon.build.common.console.ConsoleRecorder;
import io.helidon.build.common.logging.Logger;
import io.helidon.build.common.logging.LoggerRecorder;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.sameInstance;

/**
 * Tests {@link AmbientExtension}.
 */
@ExtendWith(AmbientExtension.class)
class AmbientExtensionTest {

    private static final Console CONSOLE = Console.global();
    private static final Logger LOGGER = Logger.global();

    private final ConsoleRecorder console;
    private final LoggerRecorder recorder;
    private final TestBinding binding = new TestBinding();
    private Console previousConsole;
    private Logger previousLogger;
    private AnsiState previousAnsi;

    AmbientExtensionTest(ConsoleRecorder console, LoggerRecorder recorder) {
        this.console = console;
        this.recorder = recorder;
    }

    @BeforeAll
    static void plainOutput() {
        AnsiState.disable();
    }

    @BeforeEach
    void setUp(AmbientExtension.Bindings bindings) {
        previousConsole = Console.current();
        previousLogger = Logger.current();
        previousAnsi = AnsiState.current();
        bindings.add(binding);
    }

    @AfterEach
    void tearDown() {
        assertThat(Console.current(), sameInstance(previousConsole));
        assertThat(Logger.current(), sameInstance(previousLogger));
        assertThat(AnsiState.current(), sameInstance(previousAnsi));
        assertThat(Ambient.current().get(TestBinding.class).isEmpty(), is(true));
        LOGGER.info("outside the recording scope");
        assertThat(recorder.entries(), empty());
    }

    @Test
    void testRecord(LoggerRecorder methodRecorder) {
        assertRecord(methodRecorder, "recorded message");
    }

    @ParameterizedTest
    @ValueSource(strings = {"first template message", "second template message"})
    void testRecordTemplate(String message, LoggerRecorder methodRecorder) {
        assertThat(AnsiState.enabled(), is(false));
        assertRecord(methodRecorder, message);
        AnsiState.enable();
    }

    @Test
    void testRecordsConsoleAndLogs(ConsoleRecorder methodConsole, LoggerRecorder methodRecorder) {
        assertThat(methodConsole, sameInstance(console));
        assertThat(methodRecorder, sameInstance(recorder));
        assertThat(Console.current(), sameInstance(console));

        CONSOLE.out().renderLine("$(bold first)");
        LOGGER.info("recorded message");
        CONSOLE.err().renderLine("$(red last)");

        String eol = System.lineSeparator();
        assertThat(console.output(), is("first" + eol + "recorded message" + eol + "last" + eol));
        assertThat(recorder.entries(), contains("recorded message"));
    }

    private void assertRecord(LoggerRecorder methodRecorder, String message) {
        assertThat(methodRecorder, sameInstance(recorder));
        assertThat(Logger.current(), sameInstance(recorder));
        assertThat(Ambient.current().get(TestBinding.class).orElseThrow(), sameInstance(binding));

        LOGGER.debug("%s", message);

        assertThat(recorder.entries(), contains(containsString(message)));
    }

    private static final class TestBinding {
    }
}
