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

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import io.helidon.build.common.console.Console;
import io.helidon.build.devloop.BuildRoot;
import io.helidon.build.devloop.BuildStep;
import io.helidon.build.devloop.DirectoryType;

import static java.nio.file.StandardCopyOption.REPLACE_EXISTING;

/**
 * A build step that copies resources.
 */
public class CopyResources implements BuildStep {
    private static final Console CONSOLE = Console.global();

    @Override
    public void incrementalBuild(BuildRoot.Changes changes) throws Exception {
        if (!changes.isEmpty()) {
            final var sources = changes.root();
            if (sources.buildType().directoryType() == DirectoryType.Resources) {
                final var component = sources.component();
                final var srcDir = sources.path();
                final var outDir = component.outputRoot().path();

                // Copy any changes

                final var changed = changes.addedOrModified();
                if (!changed.isEmpty()) {
                    CONSOLE.out().println("Copying " + changed.size() + " resource files");
                    CONSOLE.out().flush();
                    for (final var srcFile : changed) {
                        final var outFile = toOutputFile(srcDir, srcFile, outDir);
                        copy(srcFile, outFile);
                    }
                }

                // Remove any removed files

                final var removed = changes.removed();
                if (!removed.isEmpty()) {
                    for (final var srcFile : removed) {
                        final var outFile = toOutputFile(srcDir, srcFile, outDir);
                        remove(outFile);
                    }
                }
            }
        }
    }

    private void copy(Path srcFile, Path outFile) throws IOException {
        CONSOLE.out().println("Copying resource " + srcFile);
        CONSOLE.out().flush();
        Files.copy(srcFile, outFile, REPLACE_EXISTING);
    }

    private void remove(Path outFile) throws IOException {
        if (Files.exists(outFile)) {
            CONSOLE.out().println("Removing resource " + outFile);
            CONSOLE.out().flush();
            Files.delete(outFile);
        }
    }

    private Path toOutputFile(Path srcDir, Path srcFile, Path outDir) {
        final var relativePath = srcDir.relativize(srcFile);
        return outDir.resolve(relativePath);
    }

    @Override
    public String toString() {
        return "CopyResources{}";
    }
}
