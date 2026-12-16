/*
 * Copyright (c) 2021, 2026 Oracle and/or its affiliates.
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
import java.io.InputStream;
import java.net.SocketException;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Properties;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;

import io.helidon.build.common.ansi.AnsiState;
import io.helidon.build.common.console.Console;
import io.helidon.build.common.console.ConsoleInput;
import io.helidon.build.common.console.ConsoleRecorder;
import io.helidon.build.common.logging.Logger;
import io.helidon.build.common.logging.Logger.Level;
import io.helidon.build.common.logging.Logger.Recorder;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static io.helidon.build.common.ansi.AnsiEscapes.strip;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LoggingUtilitiesTest {

    @TempDir
    private Path directory;

    @Test
    void testStaticDiagnosticsUseAmbientConsole() throws Exception {
        Files.createFile(directory.resolve("logging-test-command"));
        Files.createFile(directory.resolve("logging-test-command.exe"));
        Console console = Console.builder()
                .input(ConsoleInput.empty())
                .output(PrintStreams.DEVNULL)
                .error(PrintStreams.DEVNULL)
                .ansi(false)
                .recorder(ConsoleRecorder.create())
                .build();
        try (Console.Binding ignored = Console.bind(console);
             Logger.Binding logging = Logger.bind(
                     Logger.create(console.out().printStream(), console.err().printStream(), Level.DEBUG, console.ansi()))) {
            assertTrue(PathFinder.find("logging-test-command", List.of(directory)).isPresent());
            assertTrue(PathFinder.find("logging-test-command", List.of(Optional.of(directory)), List.of()).isPresent());
            Properties properties = new Properties();
            properties.setProperty("http.proxyHost", "existing");
            Proxies.setProxyPropertiesFrom(Map.of("HTTP_PROXY", "http://proxy:8080", "NO_PROXY", ".example.com"), properties);
            assertEquals("existing", properties.getProperty("http.proxyHost"));
            assertEquals("8080", properties.getProperty("http.proxyPort"));
            assertEquals("*.example.com", properties.getProperty("https.nonProxyHosts"));
        }
        assertTrue(console.recorder().output().contains("Searching for cmd: logging-test-command in " + directory));
        assertTrue(console.recorder().output().contains("Already set to \"existing\""));
    }

    @Test
    void testProcessMonitorUsesConsoleForDiagnostics() throws Exception {
        Console console = Console.builder()
                .input(ConsoleInput.empty())
                .output(PrintStreams.DEVNULL)
                .error(PrintStreams.DEVNULL)
                .ansi(false)
                .recorder(ConsoleRecorder.create())
                .build();
        try (Logger.Binding logging = Logger.bind(
                Logger.create(console.out().printStream(), console.err().printStream(), Level.DEBUG, console.ansi()))) {
            ProcessMonitor.builder()
                .processBuilder(new ProcessBuilder(
                        Path.of(System.getProperty("java.home"), "bin", "java").toString(), "-version"))
                .console(console)
                .build()
                .execute(30, TimeUnit.SECONDS);
        }
        assertTrue(console.recorder().output().contains("Executing command: "));
        assertTrue(console.recorder().output().contains("Process ID: "));
    }

    @Test
    void testBuiltInRetriesUseScopedLoggerForProgressAndVerbosity() throws Exception {
        Logger scoped = Logger.create(PrintStreams.STDOUT, PrintStreams.STDERR, Level.ERROR, AnsiState.enabled());
        AtomicInteger attempts = new AtomicInteger();
        try (Logger.Binding logging = Logger.bind(scoped);
             Recorder recorder = Logger.recorder(Level.DEBUG).start()) {
            try (InputStream input = NetworkConnection.builder()
                    .url(new URL("http://localhost/scoped-test"))
                    .connector((url, connectTimeout, readTimeout) -> {
                        if (attempts.incrementAndGet() == 1) {
                            throw new SocketException("retry");
                        }
                        return new ByteArrayInputStream(new byte[]{42});
                    })
                    .retryDelay(new NetworkConnection.LinearRetryDelay(0, 0))
                    .open()) {
                assertEquals(42, input.read());
            }
            assertEquals(List.of("attempting to open http://localhost/scoped-test", "  retry 1 of 5",
                    "opened http://localhost/scoped-test"),
                    recorder.entries().stream().map(s -> strip(s)).collect(Collectors.toList()));
            scoped.level(Level.VERBOSE);
            attempts.set(0);
            try (InputStream ignored = NetworkConnection.builder()
                    .url("http://localhost/scoped-test")
                    .connector((url, connectTimeout, readTimeout) -> {
                        if (attempts.incrementAndGet() == 1) {
                            throw new SocketException("retry");
                        }
                        return InputStream.nullInputStream();
                    })
                    .retryDelay(new NetworkConnection.LinearRetryDelay(0, 0))
                    .open()) {
                assertTrue(recorder.entries().stream().map(s -> strip(s))
                        .anyMatch(s -> s.contains("sleeping for 0.0 seconds")));
            }
        }
    }

    @Test
    void testCustomRetryDelayContractIsUnchanged() throws Exception {
        List<Integer> attempts = new ArrayList<>();
        AtomicInteger connections = new AtomicInteger();
        try (InputStream input = NetworkConnection.builder()
                .url("http://localhost/custom-test")
                .maxRetries(3)
                .connector((url, connectTimeout, readTimeout) -> {
                    assertEquals(500, connectTimeout);
                    assertEquals(500, readTimeout);
                    if (connections.incrementAndGet() < 3) {
                        throw new SocketException("retry");
                    }
                    return InputStream.nullInputStream();
                })
                .retryDelay((attempt, maxAttempts) -> {
                    attempts.add(attempt);
                    assertEquals(3, maxAttempts);
                })
                .open()) {
            assertEquals(-1, input.read());
        }
        assertEquals(List.of(1, 2), attempts);
    }
}
