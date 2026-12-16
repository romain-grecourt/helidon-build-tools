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

import java.nio.file.Path;
import java.util.Arrays;

import io.helidon.build.common.console.Console;
import io.helidon.build.common.maven.MavenCommand;
import io.helidon.build.devloop.BuildExecutor;
import io.helidon.build.devloop.BuildMonitor;

/**
 * A {@link BuildExecutor} that forks a Maven process.
 */
public class ForkedMavenExecutor extends BuildExecutor {

    private final int maxBuildWaitSeconds;
    private final Console console;

    /**
     * Constructor.
     *
     * @param projectDir The project directory.
     * @param monitor The build monitor, which provides the output console.
     * @param maxBuildWaitSeconds The maximum number of seconds to wait for a build to complete.
     */
    public ForkedMavenExecutor(Path projectDir, BuildMonitor monitor, int maxBuildWaitSeconds) {
        this(projectDir, monitor, maxBuildWaitSeconds, Console.global());
    }

    /**
     * Constructor with a scoped diagnostic log.
     *
     * @param projectDir The project directory.
     * @param monitor The build monitor.
     * @param maxBuildWaitSeconds The maximum number of seconds to wait for a build to complete.
     * @param console process console
     */
    public ForkedMavenExecutor(Path projectDir, BuildMonitor monitor, int maxBuildWaitSeconds, Console console) {
        super(projectDir, monitor);
        this.maxBuildWaitSeconds = maxBuildWaitSeconds;
        this.console = java.util.Objects.requireNonNull(console, "console is null");
    }

    @Override
    public boolean willFork() {
        return true;
    }

    @Override
    public void execute(String... args) throws Exception {
        Console output = monitor().console();
        MavenCommand.builder()
                    .inheritInput()
                    .directory(projectDirectory())
                    .arguments(Arrays.asList(args))
                    .console(Console.builder()
                            .from(console)
                            .output(output.out())
                            .error(output.err())
                            .build())
                    .maxWaitSeconds(maxBuildWaitSeconds)
                    .build()
                    .execute();
    }
}
