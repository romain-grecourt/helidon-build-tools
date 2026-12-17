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

import io.helidon.build.common.ansi.Ansi;
import io.helidon.build.common.ansi.AnsiState;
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
        configValue = System.getProperty(AnsiState.PROPERTY);
        legacyForceValue = System.getProperty(LEGACY_FORCE_PROPERTY);
        AnsiState.reset();
    }

    @AfterEach
    void restoreConfiguration() {
        restoreProperty(AnsiState.PROPERTY, configValue);
        restoreProperty(LEGACY_FORCE_PROPERTY, legacyForceValue);
        AnsiState.reset();
    }

    @Test
    void testConfiguredEnabled() {
        configure("TrUe", null);
        assertThat(AnsiState.enabled(), is(true));
    }

    @Test
    void testConfiguredDisabled() {
        configure("FaLsE", null);
        assertThat(AnsiState.enabled(), is(false));
    }

    @Test
    void testUnsetConfigurationUsesSystemConsole() {
        configure(null, null);
        assertThat(AnsiState.enabled(), is(System.console() != null));
    }

    @Test
    void testInvalidConfigurationUsesSystemConsole() {
        configure("invalid", "invalid");
        assertThat(AnsiState.enabled(), is(System.console() != null));
    }

    @Test
    void testLegacyForceEnablesAndTakesPrecedence() {
        configure("false", "true");
        assertThat(AnsiState.enabled(), is(true));
    }

    @Test
    void testLegacyFalseDoesNotOverrideConfiguration() {
        configure("true", "false");
        assertThat(AnsiState.enabled(), is(true));
    }

    @Test
    void testLegacyFalseUsesSystemConsoleWhenConfigurationIsUnset() {
        configure(null, "false");
        assertThat(AnsiState.enabled(), is(System.console() != null));
    }

    @Test
    void testResolvedConfigurationIsCached() {
        configure("true", null);
        assertThat(AnsiState.enabled(), is(true));

        System.setProperty(AnsiState.PROPERTY, "false");
        assertThat(AnsiState.enabled(), is(true));

        AnsiState.reset();
        assertThat(AnsiState.enabled(), is(false));
    }

    @Test
    void testProcessChannelsAndFormatterStayLiveWhileScopedSettingsAreFixed() {
        Console fallback = Console.current();
        try {
            AnsiState.enable();
            Console copy = Console.builder().from(Console.global()).build();
            Logger.Formatter process = Logger.Formatter.global();
            Logger.Formatter fixed = Logger.Formatter.current();
            assertThat(process.format(Level.INFO, null, "$(red live)"), is("\033[31mlive\033[m"));
            assertThat(fallback.out().renderText("$(red live)"), is("\033[31mlive\033[m"));
            assertThat(fallback.err().renderText("$(red live)"), is("\033[31mlive\033[m"));
            AnsiState.disable();
            assertThat(fallback.out().renderText("$(red live)"), is("live"));
            assertThat(fallback.err().renderText("$(red live)"), is("live"));
            assertThat(copy.out().renderText("$(red live)"), is("live"));
            assertThat(copy.err().renderText("$(red live)"), is("live"));
            assertThat(process.format(Level.INFO, null, "$(red live)"), is("live"));
            assertThat(fixed.format(Level.INFO, null, "$(red fixed)"), is("\033[31mfixed\033[m"));
        } finally {
            AnsiState.reset();
        }
    }

    @Test
    void testStateTransitions() {
        configure("true", null);
        assertThat(AnsiState.enabled(), is(true));

        AnsiState.disable();
        assertThat(AnsiState.enabled(), is(false));

        AnsiState.enable();
        assertThat(AnsiState.enabled(), is(true));

        System.setProperty(AnsiState.PROPERTY, "false");
        AnsiState.reset();
        assertThat(AnsiState.enabled(), is(false));

        AnsiState.enable();
        assertThat(AnsiState.enabled(), is(true));

        AnsiState.disable();
        assertThat(AnsiState.enabled(), is(false));

        System.setProperty(AnsiState.PROPERTY, "true");
        AnsiState.reset();
        assertThat(AnsiState.enabled(), is(true));
    }

    @Test
    void testInitializationLeavesSystemStreamsUnchanged() {
        PrintStream out = System.out;
        PrintStream err = System.err;
        configure("true", null);

        Console.current();
        assertThat(AnsiState.enabled(), is(true));
        assertThat(System.out, sameInstance(out));
        assertThat(System.err, sameInstance(err));
    }

    @Test
    void testForwardingAndFixedRenderers() {
        String text = "$(red example)";
        String styled = "\033[31mexample\033[m";
        AnsiState.enable();
        Ansi snapshot = Ansi.current();
        Ansi forwarding = Ansi.global();
        assertThat(snapshot, sameInstance(Ansi.ansi()));
        assertThat(forwarding.render(text), is(styled));

        AnsiState.disable();
        assertThat(Ansi.current(), sameInstance(Ansi.plain()));
        assertThat(Ansi.global(), sameInstance(forwarding));
        assertThat(forwarding.render(text), is("example"));
        assertThat(snapshot.render(text), is(styled));
        assertThat(Ansi.ansi().render(text), is(styled));

        AnsiState.enable();
        assertThat(forwarding.render(text), is(styled));
        assertThat(Ansi.plain().render(text), is("example"));
    }

    private static void configure(String config, String legacyForce) {
        restoreProperty(AnsiState.PROPERTY, config);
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
