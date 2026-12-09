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

import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import io.helidon.build.common.console.Console;
import io.helidon.build.common.console.ConsoleInput;

/**
 * Standalone resource diagnostic; run with the common main and test classes on the classpath.
 */
public final class ProcessMonitorDiagnostic {
    private ProcessMonitorDiagnostic() {
    }

    /**
     * Run the diagnostic, or a child workload when an argument is supplied.
     *
     * @param args child workload
     * @throws Exception if a workload fails
     */
    public static void main(String[] args) throws Exception {
        if (args.length > 0) {
            if (args[0].equals("busy")) {
                for (int i = 0; i < 50; i++) {
                    System.out.println(System.currentTimeMillis());
                    Thread.sleep(20);
                }
            } else {
                Thread.sleep(60_000);
            }
            return;
        }
        System.out.printf("OS=%s %s; JDK=%s; CPUs=%d; maxHeap=%d%n", System.getProperty("os.name"),
                System.getProperty("os.version"), System.getProperty("java.version"),
                Runtime.getRuntime().availableProcessors(), Runtime.getRuntime().maxMemory());
        Class.forName(ProcessMonitor.class.getName());
        sample("before registration", 500);
        Console nativeInput = Console.builder()
                .from(Console.global())
                .output(OutputStream.nullOutputStream())
                .error(OutputStream.nullOutputStream())
                .ansi(false)
                .build();
        Path file = Files.createTempFile("process-monitor-input", ".txt");
        try {
            workload("native", nativeInput, child("quiet"));
            workload("file", nativeInput, child("quiet").redirectInput(file.toFile()));
            ConsoleInput empty;
            try {
                empty = (ConsoleInput) ConsoleInput.class.getMethod("empty").invoke(null);
            } catch (NoSuchMethodException e) {
                empty = Console.builder()
                        .from(nativeInput)
                        .input(InputStream.nullInputStream())
                        .build().in();
            }
            workload("empty", Console.builder()
                    .from(nativeInput)
                    .input(empty)
                    .build(), child("quiet"));
            CountDownLatch release = new CountDownLatch(1);
            Console coordinated = Console.builder()
                    .from(nativeInput)
                    .input(new InputStream() {
                        @Override
                        public int read() {
                            try {
                                release.await();
                                return -1;
                            } catch (InterruptedException e) {
                                Thread.currentThread().interrupt();
                                return -1;
                            }
                        }
                    })
                    .build();
            try {
                workload("coordinated", coordinated, child("quiet"));
            } finally {
                release.countDown();
            }
            List<Long> latency = new ArrayList<>();
            Console timed = Console.builder()
                    .from(nativeInput)
                    .output(nativeInput.out().lines(line -> {
                        latency.add(System.currentTimeMillis() - Long.parseLong(line));
                        return true;
                    }, line -> line))
                    .build();
            List<ProcessMonitor> quiet = new ArrayList<>();
            for (int i = 0; i < 3; i++) {
                quiet.add(start(nativeInput, child("quiet")));
            }
            try {
                start(timed, child("busy")).waitForCompletion(10, TimeUnit.SECONDS);
                System.out.printf("mixed output: samples=%d meanLatencyMs=%.1f maxLatencyMs=%d%n", latency.size(),
                        latency.stream().mapToLong(Long::longValue).average().orElse(0),
                        latency.stream().mapToLong(Long::longValue).max().orElse(0));
            } finally {
                for (ProcessMonitor monitor : quiet) {
                    monitor.stop();
                }
            }
            sample("empty after completion", 1500);
        } finally {
            Files.delete(file);
        }
    }

    private static void workload(String name, Console console, ProcessBuilder builder) throws Exception {
        ProcessMonitor monitor = start(console, builder);
        try {
            Thread.sleep(500);
            sample(name, 1500);
        } finally {
            monitor.stop();
        }
        sample(name + " released", 250);
    }

    private static ProcessMonitor start(Console console, ProcessBuilder builder) throws Exception {
        return ProcessMonitor.builder()
                .console(console)
                .processBuilder(builder)
                .build()
                .start();
    }

    private static ProcessBuilder child(String mode) {
        return new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-cp", System.getProperty("java.class.path"), ProcessMonitorDiagnostic.class.getName(), mode);
    }

    private static void sample(String phase, long millis) throws Exception {
        Object bean = Class.forName("java.lang.management.ManagementFactory").getMethod("getThreadMXBean").invoke(null);
        Class<?> api = Class.forName("com.sun.management.ThreadMXBean");
        Class<?> infoApi = Class.forName("java.lang.management.ThreadInfo");
        if (!(boolean) api.getMethod("isThreadCpuTimeSupported").invoke(bean)
                || !(boolean) api.getMethod("isThreadAllocatedMemorySupported").invoke(bean)) {
            throw new UnsupportedOperationException("Thread CPU and allocation counters are required");
        }
        api.getMethod("setThreadCpuTimeEnabled", boolean.class).invoke(bean, true);
        api.getMethod("setThreadAllocatedMemoryEnabled", boolean.class).invoke(bean, true);
        Thread worker = null;
        List<String> helpers = new ArrayList<>();
        for (Thread thread : Thread.getAllStackTraces().keySet()) {
            if (thread.getName().equals("process-output-monitor")) {
                worker = thread;
            } else if (thread.getName().startsWith("process-input-") || thread.getName().equals("console-input")) {
                helpers.add(thread.getName() + ":" + thread.getState());
            }
        }
        if (worker == null) {
            System.out.printf("%s: no worker; inputHelpers=%s%n", phase, helpers);
            Thread.sleep(millis);
            return;
        }
        long id = worker.getId();
        long cpu = (long) api.getMethod("getThreadCpuTime", long.class).invoke(bean, id);
        long allocated = (long) api.getMethod("getThreadAllocatedBytes", long.class).invoke(bean, id);
        Object before = api.getMethod("getThreadInfo", long.class).invoke(bean, id);
        long waits = (long) infoApi.getMethod("getWaitedCount").invoke(before);
        Thread.sleep(millis);
        Object info = api.getMethod("getThreadInfo", long.class).invoke(bean, id);
        long parks = (long) infoApi.getMethod("getWaitedCount").invoke(info) - waits;
        long cpuNanos = (long) api.getMethod("getThreadCpuTime", long.class).invoke(bean, id) - cpu;
        long allocatedBytes = (long) api.getMethod("getThreadAllocatedBytes", long.class).invoke(bean, id) - allocated;
        System.out.printf("%s: worker=%d %s parks=%d cpuMs=%.3f allocatedBytes=%d inputHelpers=%s%n", phase, id,
                infoApi.getMethod("getThreadState").invoke(info), parks, cpuNanos / 1_000_000.0, allocatedBytes, helpers);
    }
}
