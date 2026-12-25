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
package io.helidon.build.common;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.sameInstance;
import static org.junit.jupiter.api.Assertions.assertThrows;

class AmbientTest {
    @Test
    void testSelectsLastCompatibleValueInNearestFrame() {
        var alternate = new StringBuilder("alternate");
        var first = "first";
        var last = "last";
        var outer = Ambient.of(first, alternate, last);

        assertThat(outer.get(CharSequence.class).orElseThrow(), sameInstance(last));
        assertThat(outer.get(StringBuilder.class).orElseThrow(), sameInstance(alternate));

        Ambient.runWith(outer, () -> {
            Ambient.runWith(Ambient.of(alternate), () -> {
                assertThat(Ambient.current().get(CharSequence.class).orElseThrow(), sameInstance(alternate));
                assertThat(Ambient.current().get(String.class).orElseThrow(), sameInstance(last));
            });
            assertThat(Ambient.current().get(CharSequence.class).orElseThrow(), sameInstance(last));
        });
    }

    @Test
    void testRestoresBindingsAfterFailure() {
        var previous = Ambient.current();
        var failure = new Throwable("failed");
        var original = assertThrows(Throwable.class, () -> Ambient.runWith(Ambient.of("outer", 42), () -> {
            var thrown = assertThrows(Throwable.class, () -> Ambient.callWith(Ambient.of("inner"), () -> {
                assertThat(Ambient.current().get(String.class).orElseThrow(), is("inner"));
                assertThat(Ambient.current().get(Integer.class).orElseThrow(), is(42));
                throw failure;
            }));
            assertThat(thrown, sameInstance(failure));
            assertThat(Ambient.current().get(String.class).orElseThrow(), is("outer"));
            throw thrown;
        }));
        assertThat(original, sameInstance(failure));
        assertThat(Ambient.current(), sameInstance(previous));
    }

    @Test
    void testBindingsStayOnTheirThread() throws Exception {
        var childHasBinding = new CompletableFuture<Boolean>();
        Ambient.runWith(Ambient.of("parent"), () -> {
            new Thread(() -> childHasBinding.complete(Ambient.current().get(String.class).isPresent())).start();
            assertThat(childHasBinding.get(5, TimeUnit.SECONDS), is(false));
        });
    }
}
