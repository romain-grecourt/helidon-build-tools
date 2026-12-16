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

import java.io.PrintStream;

import io.helidon.build.common.PrintStreams;
import io.helidon.build.common.ansi.AnsiState;
import io.helidon.build.common.ansi.RichText;
import io.helidon.build.common.logging.Logger;
import io.helidon.build.common.logging.Logger.Level;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.sameInstance;

/**
 * Tests process fallback initialization.
 */
@SuppressWarnings("SpellCheckingInspection")
class GlobalConsoleTest {

    private static final String LEGACY_FORCE_PROPERTY = "jansi.force";

    private String configValue;
    private String legacyForceValue;

    @BeforeEach
    void saveConfiguration() {
        configValue = System.getProperty(Console.ANSI_PROPERTY);
        legacyForceValue = System.getProperty(LEGACY_FORCE_PROPERTY);
        AnsiState.reset();
    }

    @AfterEach
    void restoreConfiguration() {
        restoreProperty(Console.ANSI_PROPERTY, configValue);
        restoreProperty(LEGACY_FORCE_PROPERTY, legacyForceValue);
        AnsiState.reset();
    }

    @Test
    void testConfiguredEnabled() {
        configure("TrUe", null);
        assertThat(Console.global().ansi(), is(true));
    }

    @Test
    void testConfiguredDisabled() {
        configure("FaLsE", null);
        assertThat(Console.global().ansi(), is(false));
    }

    @Test
    void testUnsetConfigurationUsesSystemConsole() {
        configure(null, null);
        assertThat(Console.global().ansi(), is(System.console() != null));
    }

    @Test
    void testInvalidConfigurationUsesSystemConsole() {
        configure("invalid", "invalid");
        assertThat(Console.global().ansi(), is(System.console() != null));
    }

    @Test
    void testLegacyForceEnablesAndTakesPrecedence() {
        configure("false", "true");
        assertThat(Console.global().ansi(), is(true));
    }

    @Test
    void testLegacyFalseDoesNotOverrideConfiguration() {
        configure("true", "false");
        assertThat(Console.global().ansi(), is(true));
    }

    @Test
    void testLegacyFalseUsesSystemConsoleWhenConfigurationIsUnset() {
        configure(null, "false");
        assertThat(Console.global().ansi(), is(System.console() != null));
    }

    @Test
    void testResolvedConfigurationIsCached() {
        configure("true", null);
        assertThat(Console.global().ansi(), is(true));

        System.setProperty(Console.ANSI_PROPERTY, "false");
        assertThat(Console.global().ansi(), is(true));

        AnsiState.reset();
        assertThat(Console.global().ansi(), is(false));
    }

    @Test
    void testScopedCopiesCaptureTheConfiguredModeAndSurviveReconfiguration() {
        configure("true", null);
        Console enabled = Console.builder().from(Console.global()).build();
        configure("false", null);
        Console disabled = Console.builder().from(Console.global()).build();
        configure("true", null);
        assertThat(Console.global().detach().render("$(red fresh)"), is("\033[31mfresh\033[m"));
        assertThat(enabled.render("$(red captured)"), is("\033[31mcaptured\033[m"));
        assertThat(disabled.render("$(red captured)"), is("captured"));
    }

    @Test
    void testProcessChannelsAndLoggerStayLiveWhileScopedSettingsAreFixed() {
        Console fallback = GlobalConsole.current();
        try {
            AnsiState.enable();
            Console detached = Console.builder().from(Console.global()).build();
            Logger logger = Logger.create(PrintStreams.STDOUT, PrintStreams.STDERR, Logger.global().level(), AnsiState.enabled());
            assertThat(fallback.out().renderText("$(red live)"), is("\033[31mlive\033[m"));
            assertThat(fallback.err().renderText("$(red live)"), is("\033[31mlive\033[m"));
            AnsiState.disable();
            assertThat(fallback.out().renderText("$(red live)"), is("live"));
            assertThat(fallback.err().renderText("$(red live)"), is("live"));
            assertThat(detached.out().renderText("$(red fixed)"), is("\033[31mfixed\033[m"));
            assertThat(detached.err().renderText("$(red fixed)"), is("\033[31mfixed\033[m"));
            try (Logger.Recorder recorder = Logger.recorder(Level.INFO).start()) {
                Logger.global().info("$(red live)");
                logger.info("$(red fixed)");
                assertThat(recorder.output(), is("live" + System.lineSeparator()
                        + "\033[31mfixed\033[m" + System.lineSeparator()));
            }
            logger.level(Level.DEBUG);
        } finally {
            AnsiState.reset();
        }
    }

    @Test
    void testStateTransitions() {
        configure("true", null);
        assertThat(Console.global().ansi(), is(true));

        AnsiState.disable();
        assertThat(Console.global().ansi(), is(false));

        AnsiState.enable();
        assertThat(Console.global().ansi(), is(true));

        System.setProperty(Console.ANSI_PROPERTY, "false");
        AnsiState.reset();
        assertThat(Console.global().ansi(), is(false));

        AnsiState.enable();
        assertThat(Console.global().ansi(), is(true));

        AnsiState.disable();
        assertThat(Console.global().ansi(), is(false));

        System.setProperty(Console.ANSI_PROPERTY, "true");
        AnsiState.reset();
        assertThat(Console.global().ansi(), is(true));
    }

    @Test
    void testInitializationLeavesSystemStreamsUnchanged() {
        PrintStream out = System.out;
        PrintStream err = System.err;
        configure("true", null);

        Console.global().detach();
        assertThat(Console.global().ansi(), is(true));
        assertThat(System.out, sameInstance(out));
        assertThat(System.err, sameInstance(err));
    }

    @Test
    void testConfiguredRenderingTracksAnsiState() {
        AnsiState.enable();
        assertThat(RichText.current().render("$(red example)"), is("\033[31mexample\033[m"));

        AnsiState.disable();
        assertThat(RichText.current().render("$(red example)"), is("example"));

        AnsiState.enable();
        assertThat(RichText.current().render("$(red example)"), is("\033[31mexample\033[m"));
    }

    private static void configure(String config, String legacyForce) {
        restoreProperty(Console.ANSI_PROPERTY, config);
        restoreProperty(LEGACY_FORCE_PROPERTY, legacyForce);
        AnsiState.reset();
    }

    private static void restoreProperty(String name, String value) {
        if (value == null) {
            System.clearProperty(name);
        } else {
            System.setProperty(name, value);
        }
    }
}
