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

import io.helidon.build.common.logging.Logger;
import io.helidon.build.common.logging.Logger.Level;
import io.helidon.build.common.logging.LoggerRecorder;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.sameInstance;

/**
 * Tests {@link LogRecordExtension}.
 */
@ExtendWith(LogRecordExtension.class)
class LogRecordExtensionTest {

    private static final Logger LOGGER = Logger.global();

    private final LoggerRecorder recorder;
    private Logger previousLogger;

    LogRecordExtensionTest(LoggerRecorder recorder) {
        this.recorder = recorder;
    }

    @BeforeEach
    void setUp() {
        previousLogger = Logger.current();
    }

    @AfterEach
    void tearDown() {
        assertThat(Logger.current(), sameInstance(previousLogger));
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
        assertRecord(methodRecorder, message);
    }

    @Test
    void testNestedRecorder(LoggerRecorder methodRecorder) {
        var nestedRecorder = LoggerRecorder.create(Logger.current(), Logger.Formatter.plain(), Level.WARN);
        Logger.runWith(nestedRecorder, () -> {
            LOGGER.debug("outer recorder message");
            LOGGER.warn("both recorders message");

            assertThat(nestedRecorder.entries(), contains(containsString("both recorders message")));
        });
        assertThat(methodRecorder.entries(), contains(
                containsString("outer recorder message"),
                containsString("both recorders message")));
    }

    private void assertRecord(LoggerRecorder methodRecorder, String message) {
        assertThat(methodRecorder, sameInstance(recorder));
        assertThat(Logger.current(), sameInstance(recorder));

        LOGGER.debug("%s", message);

        assertThat(recorder.entries(), contains(containsString(message)));
    }
}
