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

import io.helidon.build.common.ansi.RichText;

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
        GlobalConsole.resetConfiguration();
    }

    @AfterEach
    void restoreConfiguration() {
        restoreProperty(Console.ANSI_PROPERTY, configValue);
        restoreProperty(LEGACY_FORCE_PROPERTY, legacyForceValue);
        GlobalConsole.resetConfiguration();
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

        GlobalConsole.resetConfiguration();
        assertThat(Console.global().ansi(), is(false));
    }

    @Test
    void testStateTransitions() {
        configure("true", null);
        assertThat(Console.global().ansi(), is(true));

        GlobalConsole.disable();
        assertThat(Console.global().ansi(), is(false));

        GlobalConsole.enable();
        assertThat(Console.global().ansi(), is(true));

        System.setProperty(Console.ANSI_PROPERTY, "false");
        GlobalConsole.resetConfiguration();
        assertThat(Console.global().ansi(), is(false));

        GlobalConsole.enable();
        assertThat(Console.global().ansi(), is(true));

        GlobalConsole.disable();
        assertThat(Console.global().ansi(), is(false));

        System.setProperty(Console.ANSI_PROPERTY, "true");
        GlobalConsole.resetConfiguration();
        assertThat(Console.global().ansi(), is(true));
    }

    @Test
    void testInitializationLeavesSystemStreamsUnchanged() {
        PrintStream out = System.out;
        PrintStream err = System.err;
        configure("true", null);

        Console.current();
        assertThat(Console.global().ansi(), is(true));
        assertThat(System.out, sameInstance(out));
        assertThat(System.err, sameInstance(err));
    }

    @Test
    void testConfiguredRenderingTracksAnsiState() {
        GlobalConsole.enable();
        assertThat(RichText.current().render("$(red example)"), is("\033[31mexample\033[m"));

        GlobalConsole.disable();
        assertThat(RichText.current().render("$(red example)"), is("example"));

        GlobalConsole.enable();
        assertThat(RichText.current().render("$(red example)"), is("\033[31mexample\033[m"));
    }

    private static void configure(String config, String legacyForce) {
        restoreProperty(Console.ANSI_PROPERTY, config);
        restoreProperty(LEGACY_FORCE_PROPERTY, legacyForce);
        GlobalConsole.resetConfiguration();
    }

    private static void restoreProperty(String name, String value) {
        if (value == null) {
            System.clearProperty(name);
        } else {
            System.setProperty(name, value);
        }
    }
}
