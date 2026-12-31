/*
 * Copyright (c) 2023, 2026 Oracle and/or its affiliates.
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
package io.helidon.build.maven.enforcer.nativeimage;

import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.file.Path;
import java.util.LinkedList;
import java.util.List;
import java.util.Optional;

import io.helidon.build.common.CommandInvocation;
import io.helidon.build.common.PathFinder;
import io.helidon.build.common.ProcessInvocation.Monitor;
import io.helidon.build.common.maven.MavenVersion;
import io.helidon.build.maven.enforcer.EnforcerException;
import io.helidon.build.maven.enforcer.RuleFailure;

import static io.helidon.build.common.maven.MavenVersion.toMavenVersion;

/**
 * Native image version rule.
 */
public class NativeImageRule {

    private static final String NATIVE_IMAGE = "native-image";
    private static final String GRAALVM_HOME = "GRAALVM_HOME";
    private static final String JAVA_HOME = "JAVA_HOME";
    private final List<VersionConfig> versionConfigs;

    /**
     * Create a new native-image rule.
     *
     * @param config native-image configuration
     */
    public NativeImageRule(NativeImageConfig config) {
        this.versionConfigs = config.rules();
    }

    /**
     * Check native-image version.
     *
     * @return list of errors
     */
    public List<RuleFailure> check() {
        List<RuleFailure> failures = new LinkedList<>();
        Path nativeImage = findNativeImage();
        if (nativeImage == null || !nativeImage.toFile().exists()) {
            throw new EnforcerException("native-image executable not found.");
        }

        List<String> versions = new LinkedList<>();
        try (Monitor process = CommandInvocation.create(nativeImage.toString(), "--version")
                .mergeError()
                .outputLines(Charset.defaultCharset(), line -> {
                    if (line.startsWith("GraalVM")) {
                        versions.add(line);
                    }
                })
                .start()) {
            process.awaitExit();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new EnforcerException("Interrupted running native-image --version", e);
        } catch (IOException | IllegalStateException e) {
            throw new EnforcerException("Fail to run native-image --version", e);
        }
        versions.forEach(line -> checkVersion(failures, line.split(" ")));
        return failures;
    }

    private void checkVersion(List<RuleFailure> failures, String[] elements) {
        if (elements.length < 1) {
            return;
        }
        MavenVersion version = toMavenVersion(elements[1]);
        for (VersionConfig rule : versionConfigs) {
            rule.checkVersion(version, failures);
        }
    }

    private Path findNativeImage() {
        return PathFinder.find(NATIVE_IMAGE,
                        List.of(Optional.ofNullable(System.getenv(GRAALVM_HOME))
                                .map(Path::of)
                                .map(p -> p.resolve("bin"))),
                        List.of(Optional.ofNullable(System.getenv(JAVA_HOME))
                                .map(Path::of)
                                .map(p -> p.resolve("bin"))))
                .orElseThrow(() -> new IllegalStateException("Unable to find " + NATIVE_IMAGE));
    }

}
