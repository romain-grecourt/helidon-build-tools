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
import java.util.concurrent.locks.ReentrantLock;

import io.helidon.build.common.PrintStreams;
import io.helidon.build.common.console.Console;
import io.helidon.build.devloop.BuildExecutor;
import io.helidon.build.devloop.BuildMonitor;

/**
 * A {@link BuildExecutor} that executes within the current process. Uses reflection to avoid build time
 * dependencies, so assume usage within a maven plugin or some equivalent that sets up the thread context
 * {@code ClassLoader} correctly.
 */
public class EmbeddedMavenExecutor extends BuildExecutor {
    private static final Console CONSOLE = Console.global();
    private static final ReentrantLock MAVEN_LOCK = new ReentrantLock();
    private static final AtomicReference<Object> MAVEN_CLI = new AtomicReference<>();
    private static final AtomicReference<Method> DO_MAIN_METHOD = new AtomicReference<>();
    private static final String MAVEN_CLI_CLASS_NAME = "org.apache.maven.cli.MavenCli";
    private static final String DO_MAIN_METHOD_NAME = "doMain";

    // Maven can cache these streams and write to them from worker threads
    private static volatile PrintStream activeOut =
            PrintStreams.delegate(text -> CONSOLE.out().print(text), () -> CONSOLE.out().flush());
    private static volatile PrintStream activeErr =
            PrintStreams.delegate(text -> CONSOLE.err().print(text), () -> CONSOLE.err().flush());
    private static final PrintStream MAVEN_OUT = PrintStreams.forwarding(() -> activeOut);
    private static final PrintStream MAVEN_ERR = PrintStreams.forwarding(() -> activeErr);

    /**
     * Constructor.
     *
     * @param projectDir The project directory.
     * @param monitor The build monitor.
     */
    public EmbeddedMavenExecutor(Path projectDir, BuildMonitor monitor) {
        super(projectDir, monitor);
        MAVEN_LOCK.lock();
        try {
            initialize();
        } finally {
            MAVEN_LOCK.unlock();
        }
    }

    @Override
    public boolean willFork() {
        return false;
    }

    @Override
    public void execute(String... args) throws Exception {
        invoke(projectDirectory(), args);
    }

    private static void invoke(Path projectDirectory, String[] args) throws Exception {
        MAVEN_LOCK.lock();
        try {
            Object mavenCli = MAVEN_CLI.get();
            Method doMain = DO_MAIN_METHOD.get();
            Thread thread = Thread.currentThread();
            ClassLoader previousLoader = thread.getContextClassLoader();
            PrintStream previousOut = activeOut;
            PrintStream previousErr = activeErr;
            Console console = Console.current();

            try (PrintStream stdout = console.out().printStream();
                 PrintStream stderr = console.err().printStream()) {
                thread.setContextClassLoader(mavenCli.getClass().getClassLoader());
                activeOut = stdout;
                activeErr = stderr;
                try {
                    Object result = doMain.invoke(mavenCli, args, projectDirectory.toString(), MAVEN_OUT, MAVEN_ERR);
                    int exitValue = ((Number) result).intValue();
                    if (exitValue != 0) {
                        throw new Exception("Build failed");
                    }
                } finally {
                    activeOut = previousOut;
                    activeErr = previousErr;
                }
            } finally {
                thread.setContextClassLoader(previousLoader);
            }
        } finally {
            MAVEN_LOCK.unlock();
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
                throw new IllegalStateException(e);
            }
        }
    }
}
