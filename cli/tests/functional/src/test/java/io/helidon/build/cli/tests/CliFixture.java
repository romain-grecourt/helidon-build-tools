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
package io.helidon.build.cli.tests;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;

import io.helidon.build.common.CommandInvocation;
import io.helidon.build.common.ProcessInvocation;
import io.helidon.build.common.console.Console;

import static io.helidon.build.common.FileUtils.ensureDirectory;
import static io.helidon.build.common.FileUtils.unique;

final class CliFixture {
    private CliFixture() {
    }

    static CommandInvocation cli(Path executable, Path directory) throws IOException {
        ensureDirectory(directory);
        return logged(CommandInvocation.create(executable.toString()).directory(directory), unique(directory, "cli", ".log"));
    }

    static <I extends ProcessInvocation<I>> I logged(I invocation, Path file) throws IOException {
        var log = Files.newOutputStream(file);
        Console.Output destination = Console.Output.create(log);
        return invocation.output(destination)
                .error(destination)
                .closeAfterOutput(log)
                .captureOutput()
                .timeout(Duration.ofMinutes(10));
    }
}
