/*
 * Copyright (c) 2020, 2026 Oracle and/or its affiliates.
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

package io.helidon.build.devloop.maven;

import java.io.PrintStream;
import java.lang.reflect.Method;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicReference;

import io.helidon.build.common.console.ConsoleOutput;
import io.helidon.build.devloop.BuildExecutor;
import io.helidon.build.devloop.BuildMonitor;

/**
 * A {@link BuildExecutor} that executes within the current process. Uses reflection to avoid build time
 * dependencies, so assume usage within a maven plugin or some equivalent that sets up the thread context
 * {@code ClassLoader} correctly.
 * Output producers remain owned until the build loop closes this executor, because incremental goals retain Maven logging.
 */
public class EmbeddedMavenExecutor extends BuildExecutor {
    private static final AtomicReference<Object> MAVEN_CLI = new AtomicReference<>();
    private static final AtomicReference<Method> DO_MAIN_METHOD = new AtomicReference<>();
    private static final String MAVEN_CLI_CLASS_NAME = "org.apache.maven.cli.MavenCli";
    private static final String DO_MAIN_METHOD_NAME = "doMain";

    private final ConsoleOutput out;
    private final ConsoleOutput err;
    private final boolean inheritLogging;
    private Streams streams;

    /**
     * Constructor.
     *
     * @param projectDir The project directory.
     * @param monitor The build monitor. All output is written to {@link BuildMonitor#stdOut()} and
     * {@link BuildMonitor#stdErr()}.
     */
    public EmbeddedMavenExecutor(Path projectDir, BuildMonitor monitor) {
        this(projectDir, monitor, false);
    }

    /**
     * Create an executor with optional inheritance of the enclosing Maven logging destinations.
     * Native Maven console adapters must retain those destinations to avoid routing the backend into itself.
     *
     * @param projectDir project directory
     * @param monitor build monitor
     * @param inheritLogging whether to leave native Maven output destinations in place
     */
    public EmbeddedMavenExecutor(Path projectDir, BuildMonitor monitor, boolean inheritLogging) {
        super(projectDir, monitor);
        initialize();
        this.out = monitor.stdOut();
        this.err = monitor.stdErr();
        this.inheritLogging = inheritLogging;
    }

    @Override
    public boolean willFork() {
        return false;
    }

    @Override
    public void execute(String... args) throws Exception {
        final Object mavenCli = MAVEN_CLI.get();
        final Method doMain = DO_MAIN_METHOD.get();
        final ClassLoader origLoader = Thread.currentThread().getContextClassLoader();
        Thread.currentThread().setContextClassLoader(mavenCli.getClass().getClassLoader());
        try {
            if (!inheritLogging && streams == null) {
                // keep streams usable for incremental Maven goals after doMain returns
                streams = new Streams(out, err);
            }
            Object result = doMain.invoke(mavenCli, args, projectDirectory().toString(),
                    streams == null ? null : streams.out, streams == null ? null : streams.err);
            int exitValue = ((Number) result).intValue();
            if (exitValue != 0) {
                throw new Exception("Build failed");
            }
        } finally {
            Thread.currentThread().setContextClassLoader(origLoader);
        }
    }

    @Override
    public void close() {
        Streams current = streams;
        streams = null;
        if (current != null) {
            try (Streams ignored = current) {
                restoreLogging();
            }
        }
    }

    private static void restoreLogging() {
        try {
            ClassLoader loader = MAVEN_CLI.get().getClass().getClassLoader();
            Class<?> loggerFactory = loader.loadClass("org.slf4j.LoggerFactory");
            Class<?> factoryType = loader.loadClass("org.slf4j.ILoggerFactory");
            Object factory = loggerFactory.getMethod("getILoggerFactory").invoke(null);
            Object configuration = loader.loadClass("org.apache.maven.cli.logging.Slf4jConfigurationFactory")
                    .getMethod("getConfiguration", factoryType).invoke(null, factory);
            loader.loadClass("org.apache.maven.cli.logging.Slf4jConfiguration").getMethod("activate").invoke(configuration);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Unable to restore Maven logging", e);
        }
    }

    private static final class Streams implements AutoCloseable {
        private final PrintStream out;
        private final PrintStream err;

        private Streams(ConsoleOutput out, ConsoleOutput err) {
            this.out = out.printStream();
            try {
                this.err = err.printStream();
            } catch (RuntimeException | Error e) {
                try (PrintStream ignored = this.out) {
                    throw e;
                }
            }
        }

        @Override
        public void close() {
            try (PrintStream ignored = out) {
                err.close();
            }
        }
    }

    private static void initialize() {
        if (MAVEN_CLI.get() == null) {
            try {
                final ClassLoader loader = Thread.currentThread().getContextClassLoader();
                final Class<?> cliClass = loader.loadClass(MAVEN_CLI_CLASS_NAME);
                MAVEN_CLI.set(cliClass.getDeclaredConstructor().newInstance());
                final Class<?>[] parameterTypes = {String[].class, String.class, PrintStream.class, PrintStream.class};
                DO_MAIN_METHOD.set(cliClass.getMethod(DO_MAIN_METHOD_NAME, parameterTypes));
            } catch (Exception e) {
                throw new RuntimeException(e);
            }
        }
    }
}
