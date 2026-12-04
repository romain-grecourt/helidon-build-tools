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
package io.helidon.build.common.logging;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.is;

/**
 * Guards the intentionally narrow production {@link Logger#global()} boundary.
 */
class LoggerGlobalUsageTest {

    private static final Set<String> ALLOWED_SOURCES = Set.of(
            "archetype/engine-v2/src/main/java/io/helidon/build/archetype/engine/v2/ScriptCompiler.java",
            "cli/impl/src/main/java/io/helidon/build/cli/impl/CommonOptions.java",
            "cli/impl/src/main/java/io/helidon/build/cli/impl/Metadata.java",
            "cli/impl/src/main/java/io/helidon/build/cli/impl/Plugins.java",
            "common/common/src/main/java/io/helidon/build/common/FileChanges.java",
            "common/common/src/main/java/io/helidon/build/common/FileUtils.java",
            "common/common/src/main/java/io/helidon/build/common/NetworkConnection.java",
            "common/common/src/main/java/io/helidon/build/common/PathFinder.java",
            "common/common/src/main/java/io/helidon/build/common/Proxies.java",
            "common/maven/src/main/java/io/helidon/build/common/maven/MavenCommand.java",
            "dev-loop/dev-loop/src/main/java/io/helidon/build/devloop/Project.java",
            "dev-loop/dev-loop/src/main/java/io/helidon/build/devloop/maven/MavenProjectSupplier.java",
            "ide-support/lsp/lsp-server/src/main/java/io/helidon/lsp/server/util/LanguageClientLogUtil.java",
            "linker/src/main/java/io/helidon/build/linker/Jar.java",
            "linker/src/main/java/io/helidon/build/linker/JavaDependencies.java",
            "maven-plugins/enforcer-maven-plugin/src/main/java/io/helidon/build/maven/enforcer/FileFinder.java",
            "maven-plugins/enforcer-maven-plugin/src/main/java/io/helidon/build/maven/enforcer/GitCommands.java",
            "maven-plugins/enforcer-maven-plugin/src/main/java/io/helidon/build/maven/enforcer/GitIgnore.java",
            "maven-plugins/enforcer-maven-plugin/src/main/java/io/helidon/build/maven/enforcer/copyright/Copyright.java",
            "maven-plugins/enforcer-maven-plugin/src/main/java/io/helidon/build/maven/enforcer/copyright/Validator.java",
            "maven-plugins/enforcer-maven-plugin/src/main/java/io/helidon/build/maven/enforcer/"
                    + "inclusivenaming/InclusiveNamingRule.java",
            "maven-plugins/enforcer-maven-plugin/src/main/java/io/helidon/build/maven/enforcer/typo/TyposRule.java",
            "maven-plugins/sitegen-maven-plugin/src/main/java/io/helidon/build/maven/sitegen/Site.java",
            "maven-plugins/sitegen-maven-plugin/src/main/java/io/helidon/build/maven/sitegen/SiteServer.java");

    @Test
    void testGlobalLoggerSourceAllowlist() throws IOException {
        Path root = repositoryRoot();
        Set<String> actual;
        try (Stream<Path> files = Files.walk(root)) {
            actual = files.filter(Files::isRegularFile)
                    .filter(LoggerGlobalUsageTest::isProductionJavaSource)
                    .filter(LoggerGlobalUsageTest::usesGlobalLogger)
                    .map(root::relativize)
                    .map(LoggerGlobalUsageTest::portablePath)
                    .collect(Collectors.toSet());
        }
        assertThat(actual, is(ALLOWED_SOURCES));
    }

    private static Path repositoryRoot() {
        Path candidate = Path.of("").toAbsolutePath().normalize();
        while (candidate != null) {
            if (Files.isRegularFile(candidate.resolve("pom.xml"))
                    && Files.isDirectory(candidate.resolve("common/common"))) {
                return candidate;
            }
            candidate = candidate.getParent();
        }
        throw new IllegalStateException("Unable to locate repository root");
    }

    private static boolean isProductionJavaSource(Path path) {
        String value = portablePath(path);
        return value.endsWith(".java")
                && value.contains("/src/main/java/")
                && !value.contains("/target/");
    }

    private static boolean usesGlobalLogger(Path path) {
        try {
            return Files.readString(path).contains("Logger.global()");
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }

    private static String portablePath(Path path) {
        return path.toString().replace(path.getFileSystem().getSeparator(), "/");
    }
}
