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

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static java.util.Objects.requireNonNull;

/**
 * Configures a Java subprocess.
 */
public final class JavaInvocation extends ProcessInvocation<JavaInvocation> {
    private final List<String> jvmArgs = new ArrayList<>();
    private Path executable;
    private List<String> target;

    private JavaInvocation() {
    }

    /**
     * Create a Java invocation.
     *
     * @return Java invocation
     */
    public static JavaInvocation create() {
        return new JavaInvocation();
    }

    /**
     * Set the Java executable. By default Java is found on PATH or under JAVA_HOME.
     *
     * @param value Java executable
     * @return this invocation
     */
    public JavaInvocation executable(Path value) {
        executable = requireNonNull(value);
        return this;
    }

    /**
     * Add JVM arguments before the target.
     *
     * @param values JVM arguments
     * @return this invocation
     */
    public JavaInvocation jvmArgs(String... values) {
        return jvmArgs(List.of(values));
    }

    /**
     * Add JVM arguments before the target.
     *
     * @param values JVM arguments
     * @return this invocation
     */
    public JavaInvocation jvmArgs(List<String> values) {
        jvmArgs.addAll(List.copyOf(values));
        return this;
    }

    /**
     * Select a JAR as the execution target.
     *
     * @param value JAR path
     * @return this invocation
     */
    public JavaInvocation jar(Path value) {
        target = List.of("-jar", requireNonNull(value).toString());
        return this;
    }

    /**
     * Select a main class as the execution target.
     *
     * @param value fully qualified class name
     * @return this invocation
     */
    public JavaInvocation mainClass(String value) {
        target = List.of(value);
        return this;
    }

    /**
     * Select a module as the execution target.
     *
     * @param value module or module and main class separated by a slash
     * @return this invocation
     */
    public JavaInvocation module(String value) {
        target = List.of("-m", value);
        return this;
    }

    @Override
    protected JavaInvocation self() {
        return this;
    }

    @Override
    protected List<String> prepare(Map<String, String> environment) {
        if (target == null) {
            throw new IllegalStateException("Missing Java invocation target");
        }
        Path java = executable;
        if (java == null) {
            Optional<Path> onPath = FileUtils.javaExecutableInPath();
            java = onPath.orElseGet(FileUtils::requireJavaExecutable);
            if (onPath.isEmpty()) {
                prependPath(environment, java.getParent());
            }
        }
        List<String> command = new ArrayList<>();
        command.add(java.toString());
        command.addAll(jvmArgs);
        command.addAll(target);
        command.addAll(arguments());
        return command;
    }
}
