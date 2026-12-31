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
package io.helidon.build.cli.impl;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;

import io.helidon.build.common.JavaInvocation;
import io.helidon.build.common.console.Console;

import static io.helidon.build.common.FileUtils.ensureDirectory;
import static io.helidon.build.common.FileUtils.location;
import static io.helidon.build.common.FileUtils.unique;

final class CliFixture {
    private CliFixture() {
    }

    static JavaInvocation cli(Path directory) throws IOException {
        ensureDirectory(directory);
        Path jar = location(CliFixture.class).resolve("../helidon-cli.jar").normalize();
        var log = Files.newOutputStream(unique(directory, "cli", ".log"));
        Console.Output output = Console.Output.create(log);
        return JavaInvocation.create()
                .directory(directory)
                .jar(jar)
                .jvmArgs("-Xmx128M", "-Duser.home=" + directory)
                .captureOutput()
                .output(output)
                .error(output)
                .closeAfterOutput(log)
                .timeout(Duration.ofMinutes(10));
    }

    static JavaInvocation cli(Path directory, String stdin) throws IOException {
        ensureDirectory(directory);
        Path input = Files.writeString(directory.resolve("stdin.txt"), stdin);
        return cli(directory).input(input);
    }
}
