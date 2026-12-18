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
package io.helidon.build.common.logging;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import io.helidon.build.common.PrintStreams;
import io.helidon.build.common.logging.Logger.Level;

import org.junit.jupiter.api.Test;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.sameInstance;
import static org.junit.jupiter.api.Assertions.assertThrows;

class GlobalLoggerTest {
    private static final Logger LOGGER = Logger.global();

    @Test
    void testRestoresNestedBinding() {
        var original = Logger.current();
        var first = Logger.create(PrintStreams.DEVNULL, PrintStreams.DEVNULL, Level.DEBUG);
        var second = Logger.create(PrintStreams.DEVNULL, PrintStreams.DEVNULL, Level.ERROR);
        try (var outer = Logger.bind(first)) {
            assertThat(outer.value(), sameInstance(first));
            assertThat(Logger.detach(LOGGER), sameInstance(first));
            assertThat(Logger.detach(second), sameInstance(second));
            assertThrows(IllegalArgumentException.class, () -> {
                try (var captured = Logger.bind(LOGGER)) {
                    assertThat(Logger.current(), sameInstance(first));
                    try (var inner = Logger.bind(second)) {
                        assertThat(captured.value(), sameInstance(first));
                        assertThat(inner.value(), sameInstance(second));
                        assertThat(Logger.current(), sameInstance(second));
                        assertThat(LOGGER.level(Level.WARN), sameInstance(LOGGER));
                        assertThat(second.level(), is(Level.WARN));
                    }
                    assertThat(Logger.current(), sameInstance(first));
                    throw new IllegalArgumentException("failure");
                }
            });
            assertThat(Logger.current(), sameInstance(first));
            assertThat(LOGGER.level(), is(Level.DEBUG));
        }
        assertThat(Logger.current(), sameInstance(original));
        assertThrows(NullPointerException.class, () -> Logger.detach(null));
        assertThrows(NullPointerException.class, () -> Logger.bind(null));
    }

    @Test
    void testRejectsInvalidBindingClosure() throws Exception {
        var original = Logger.current();
        var outer = Logger.bind(Logger.create(PrintStreams.DEVNULL, PrintStreams.DEVNULL, Level.INFO));
        var inner = Logger.bind(Logger.create(PrintStreams.DEVNULL, PrintStreams.DEVNULL, Level.ERROR));
        try {
            assertThrows(IllegalStateException.class, outer::close);
            CompletableFuture.runAsync(() -> assertThrows(IllegalStateException.class, inner::close))
                    .get(10, TimeUnit.SECONDS);
            assertThat(LOGGER.level(), is(Level.ERROR));
        } finally {
            inner.close();
            outer.close();
        }
        assertThrows(IllegalStateException.class, outer::close);
        assertThat(Logger.current(), sameInstance(original));
    }

    @Test
    void testBindingsStayOnTheirThread() throws Exception {
        var original = Logger.current();
        var backend = Logger.create(PrintStreams.DEVNULL, PrintStreams.DEVNULL, Level.DEBUG);
        var inherited = new CompletableFuture<Logger>();
        try (var logging = Logger.bind(backend)) {
            new Thread(() -> inherited.complete(Logger.current())).start();
            assertThat(inherited.get(5, TimeUnit.SECONDS), sameInstance(original));
        }
    }
}
