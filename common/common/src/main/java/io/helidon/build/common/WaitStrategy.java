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

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Predicate;

import io.helidon.build.common.ProcessInvocation.Monitor;

import static java.util.Objects.requireNonNull;

/**
 * A readiness probe evaluated on the thread awaiting a process.
 */
public final class WaitStrategy {
    private final String description;
    private final Probe probe;

    private WaitStrategy(String description, Probe probe) {
        this.description = requireNonNull(description);
        this.probe = requireNonNull(probe);
    }

    /**
     * Create a custom readiness strategy.
     *
     * @param description description of the condition for diagnostics
     * @param probe readiness probe
     * @return strategy
     */
    public static WaitStrategy create(String description, Probe probe) {
        return new WaitStrategy(description, probe);
    }

    /**
     * Wait for a TCP connection to succeed on the loopback interface.
     *
     * @param port port
     * @return strategy
     */
    public static WaitStrategy waitForPort(int port) {
        InetSocketAddress address = new InetSocketAddress(InetAddress.getLoopbackAddress(), port);
        return create("TCP port " + port, (process, timeout) -> {
            if (!process.isAlive() || timeout.isZero()) {
                return false;
            }
            try (Socket socket = new Socket()) {
                socket.connect(address, Math.toIntExact(Math.max(1, timeout.toMillis())));
                return true;
            } catch (IOException e) {
                return false;
            }
        });
    }

    /**
     * Wait for an HTTP 200 response with a body that matches a predicate.
     *
     * @param url URL to request
     * @param predicate response body predicate
     * @return strategy
     */
    public static WaitStrategy waitForUrl(String url, Predicate<String> predicate) {
        URI uri = URI.create(requireNonNull(url));
        requireNonNull(predicate);
        return create("HTTP response from " + uri, (process, timeout) ->
                process.isAlive() && !timeout.isZero() && matchesResponse(uri, predicate, timeout));
    }

    /**
     * Wait for any of the expected strings to appear in plain captured output.
     *
     * @param fromIndex offset in {@link Monitor#plainOutput()}
     * @param expected strings to look for
     * @return strategy
     */
    public static WaitStrategy waitForOutput(int fromIndex, String... expected) {
        List<String> matches = List.of(expected);
        if (fromIndex < 0 || matches.isEmpty()) {
            throw new IllegalArgumentException("An output wait requires a nonnegative offset and expected text");
        }
        return create("output " + matches, (process, timeout) -> {
            String plain = process.plainOutput();
            return matches.stream().anyMatch(match -> plain.indexOf(match, fromIndex) >= 0);
        });
    }

    String description() {
        return description;
    }

    boolean ready(Monitor process, Duration timeout) throws InterruptedException {
        return probe.ready(process, timeout);
    }

    private static boolean matchesResponse(URI uri, Predicate<String> predicate, Duration timeout) throws InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(uri).timeout(timeout).build();
        CompletableFuture<HttpResponse<String>> response = Http.CLIENT.sendAsync(request, HttpResponse.BodyHandlers.ofString());
        try {
            HttpResponse<String> result = response.get(timeout.toNanos(), TimeUnit.NANOSECONDS);
            return result.statusCode() == 200 && predicate.test(result.body());
        } catch (ExecutionException | TimeoutException e) {
            return false;
        } finally {
            if (!response.isDone()) {
                response.cancel(true);
            }
        }
    }

    /**
     * Check whether a process has reached a condition.
     * A probe can propagate interruption to the thread waiting for readiness.
     */
    @FunctionalInterface
    public interface Probe {
        /**
         * Evaluate readiness once, within the supplied time budget.
         *
         * @param process running process
         * @param timeout time available for this probe
         * @return whether the condition is satisfied
         * @throws InterruptedException if interrupted
         */
        boolean ready(Monitor process, Duration timeout) throws InterruptedException;
    }

    private static final class Http {
        private static final HttpClient CLIENT = HttpClient.newHttpClient();
    }
}
