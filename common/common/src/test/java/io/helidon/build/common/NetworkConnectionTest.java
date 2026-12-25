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

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.SocketException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.is;

class NetworkConnectionTest {
    @Test
    void testUsesRetryDelay() throws IOException {
        var retries = new ArrayList<Integer>();
        var connections = new AtomicInteger();
        try (var input = NetworkConnection.builder()
                .url("http://localhost")
                .maxRetries(3)
                .connector((url, connectTimeout, readTimeout) -> {
                    if (connections.incrementAndGet() < 3) {
                        throw new SocketException("retry");
                    }
                    return new ByteArrayInputStream(new byte[]{42});
                })
                .retryDelay((attempt, maxAttempts) -> {
                    assertThat(maxAttempts, is(3));
                    retries.add(attempt);
                })
                .open()) {
            assertThat(input.read(), is(42));
        }
        assertThat(retries, is(List.of(1, 2)));
    }
}
