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

import io.helidon.build.common.ansi.Ansi;
import io.helidon.build.common.ansi.AnsiState;
import io.helidon.build.common.logging.Logger;
import io.helidon.build.common.logging.Logger.Level;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.sameInstance;

/**
 * Tests logger rendering.
 */
@SuppressWarnings("SpellCheckingInspection")
class LoggerRenderingTest {

    @AfterEach
    void resetAnsi() {
        AnsiState.reset();
    }

    @Test
    void testGlobalFormatterIsStable() {
        assertThat(Logger.global(), sameInstance(Logger.global()));
    }

    @Test
    void testPrefixesFollowStateTransitions() {
        AnsiState.disable();
        Logger formatter = Logger.global();
        assertThat(entry(formatter, Level.WARN, null, "message"), is("WARNING: message"));
        assertThat(entry(formatter, Level.ERROR, null, "message"), is("ERROR: message"));

        AnsiState.enable();
        assertThat(entry(formatter, Level.WARN, null, "message"),
                   is("\033[1;33mwarning: \033[mmessage"));
        assertThat(entry(formatter, Level.ERROR, null, "message"),
                   is("\033[31merror: \033[m\033[3;31mmessage\033[m"));

        AnsiState.disable();
        assertThat(entry(formatter, Level.WARN, null, "message"), is("WARNING: message"));
        assertThat(entry(formatter, Level.ERROR, null, "message"), is("ERROR: message"));
    }

    @Test
    void testThrowableFormattingInPlainAndAnsiModes() {
        RuntimeException failure = new RuntimeException("failure");
        String tracePrefix = "message" + System.lineSeparator() + "java.lang.RuntimeException: failure";

        AnsiState.disable();
        Logger formatter = Logger.global();
        String plain = entry(formatter, Level.DEBUG, failure, "message");
        assertThat(plain.startsWith(tracePrefix), is(true));
        assertThat(Ansi.isStyled(plain), is(false));
        assertThat(entry(formatter, Level.VERBOSE, failure, "message"),
                   is("message" + System.lineSeparator() + failure));

        AnsiState.enable();
        String ansi = entry(formatter, Level.DEBUG, failure, "message");
        assertThat(ansi.startsWith("\033[3m" + tracePrefix), is(true));
        assertThat(ansi.endsWith("\033[m"), is(true));
        assertThat(entry(formatter, Level.VERBOSE, failure, "message"),
                   is("\033[3mmessage" + System.lineSeparator() + failure + "\033[m"));
    }
    private static String entry(Logger logger, Level level, Throwable thrown, String message) {
        try (Logger.Recorder recorder = Logger.recorder(Level.DEBUG).start()) {
            logger.log(level, thrown, message);
            return recorder.entries().get(0);
        }
    }
}
