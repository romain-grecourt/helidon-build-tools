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
package io.helidon.build.common.ansi;

import io.helidon.build.common.Ambient;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.is;

/**
 * Tests {@link AnsiState}.
 */
@SuppressWarnings("SpellCheckingInspection")
class AnsiStateTest {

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
    void testDefaultsToTerminalDetection() {
        configure(null, null);
        assertThat(AnsiState.enabled(), is(System.console() != null));
    }

    @Test
    void testInvalidConfigUsesTerminal() {
        configure("invalid", "invalid");
        assertThat(AnsiState.enabled(), is(System.console() != null));
    }

    @Test
    void testLegacyForceWins() {
        configure("false", "true");
        assertThat(AnsiState.enabled(), is(true));
    }

    @Test
    void testLegacyFalseKeepsConfig() {
        configure("true", "false");
        assertThat(AnsiState.enabled(), is(true));
    }

    @Test
    void testLegacyFalseUsesTerminal() {
        configure(null, "false");
        assertThat(AnsiState.enabled(), is(System.console() != null));
    }

    @Test
    void testCachesResolvedMode() {
        configure("true", null);
        assertThat(AnsiState.enabled(), is(true));

        System.setProperty(AnsiState.PROPERTY, "false");
        assertThat(AnsiState.enabled(), is(true));

        AnsiState.reset();
        assertThat(AnsiState.enabled(), is(false));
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
    void testUsesActiveState() {
        configure("false", null);
        Ambient.runWith(Ambient.of(AnsiState.create(true)), () -> {
            assertThat(AnsiState.enabled(), is(true));
            AnsiState.disable();
            assertThat(AnsiState.enabled(), is(false));
            AnsiState.enable();
        });
        assertThat(AnsiState.enabled(), is(false));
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
