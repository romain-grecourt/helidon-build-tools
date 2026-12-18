/*
 * Copyright (c) 2019, 2026 Oracle and/or its affiliates.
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
package io.helidon.build.linker;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermission;
import java.util.Set;

import io.helidon.build.common.console.Console;
import io.helidon.build.common.console.ConsoleRecorder;
import io.helidon.build.common.logging.Logger;
import io.helidon.build.common.logging.Logger.Level;
import io.helidon.build.common.test.utils.ConfigurationParameterSource;
import io.helidon.build.common.test.utils.JUnitLauncher;

import org.junit.jupiter.api.MethodOrderer.OrderAnnotation;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.TestMethodOrder;
import org.junit.jupiter.api.condition.EnabledForJreRange;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.condition.JRE;
import org.junit.jupiter.params.ParameterizedTest;

import static io.helidon.build.common.FileUtils.listFiles;
import static io.helidon.build.common.FileUtils.requireDirectory;
import static io.helidon.build.common.FileUtils.requireFile;
import static io.helidon.build.common.FileUtils.sizeOf;
import static io.helidon.build.common.OSType.CURRENT_OS;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.lessThan;
import static org.hamcrest.Matchers.not;

/**
 * Integration test for class {@link Linker}.
 */
@Order(4)
@TestMethodOrder(OrderAnnotation.class)
@EnabledIfSystemProperty(named = JUnitLauncher.IDENTITY_PROP, matches = "true")
class LinkerTestIT {

    private static final Logger LOGGER = Logger.global();

    @Tag("se")
    @Order(1)
    @ParameterizedTest
    @ConfigurationParameterSource("basedir")
    void testQuickstartSeNoCDS(String basedir) throws Exception {
        var mainJar = Path.of(basedir).resolve("target/quickstart-se.jar");
        var targetDir = mainJar.getParent();
        var config = Configuration.builder()
                .jriDirectory(targetDir.resolve("se-jri-no-cds"))
                .mainJar(mainJar)
                .replace(true)
                .verbose(true)
                .cacheType(Configuration.CacheType.NONE)
                .build();
        var console = ConsoleRecorder.create(Console.quiet());
        var linker = Linker.linker(config, console);
        var logger = Logger.create(console.out().printStream(), console.err().printStream(), Level.INFO);
        var jri = Logger.callWith(logger, () -> {
            var image = linker.link();
            assertThat(console.stdOut(), containsString("Creating base image:"));
            assertThat(LOGGER.level(), is(Level.INFO));
            assertThat(console.stdOut(), not(containsString("Application classpath:")));
            return image;
        });

        requireDirectory(jri);
        assertApplication(jri, mainJar.getFileName().toString());
        assertCdsArchive(jri, false);
        assertAotCache(jri, false);
        assertScript(jri);
    }

    @Tag("se")
    @Order(2)
    @ParameterizedTest
    @ConfigurationParameterSource("basedir")
    void testQuickstartSeNoCDSStripDebug(String basedir) throws Exception {
        var mainJar = Path.of(basedir).resolve("target/quickstart-se.jar");
        var targetDir = mainJar.getParent();
        var config = Configuration.builder()
                .jriDirectory(targetDir.resolve("se-jri-no-cds-or-debug"))
                .mainJar(mainJar)
                .additionalModules("jdk.crypto.ec")
                .replace(true)
                .verbose(true)
                .cacheType(Configuration.CacheType.NONE)
                .stripDebug(true)
                .build();
        var caller = ConsoleRecorder.create(Console.quiet());
        Path jri;
        try (var ignored = Console.bind(caller)) {
            var logger = Logger.create(caller.out().printStream(), caller.err().printStream(), Level.ERROR);
            jri = Logger.callWith(logger, () -> {
                var image = Linker.linker(config).link();
                assertThat(LOGGER.level(), is(Level.ERROR));
                return image;
            });
        }
        assertThat(caller.stdOut(), containsString("Application classpath:"));

        requireDirectory(jri);
        assertApplication(jri, mainJar.getFileName().toString());
        assertCdsArchive(jri, false);
        assertAotCache(jri, false);
        assertScript(jri);
        var origSize = sizeOf(mainJar);
        var copySize = sizeOf(jri.resolve("app").resolve(mainJar.getFileName()));
        assertThat(copySize, is(lessThan(origSize)));
    }

    @Tag("se")
    @Order(3)
    @ParameterizedTest
    @ConfigurationParameterSource("basedir")
    void testQuickstartSe(String basedir) throws Exception {
        var mainJar = Path.of(basedir).resolve("target/quickstart-se.jar");
        var targetDir = mainJar.getParent();
        var config = Configuration.builder()
                .jriDirectory(targetDir.resolve("se-jri"))
                .mainJar(mainJar)
                .replace(true)
                .verbose(false)
                .cacheType(Configuration.CacheType.CDS)
                .build();
        var jri = Linker.linker(config).link();

        requireDirectory(jri);
        assertApplication(jri, mainJar.getFileName().toString());
        assertCdsArchive(jri, true);
        assertAotCache(jri, false);
        assertScript(jri);
    }

    @Tag("mp")
    @Order(4)
    @ParameterizedTest
    @ConfigurationParameterSource("basedir")
    void testQuickstartMp(String basedir) throws Exception {
        var mainJar = Path.of(basedir).resolve("target/quickstart-mp.jar");
        var targetDir = mainJar.getParent();
        var config = Configuration.builder()
                .jriDirectory(targetDir.resolve("mp-jri"))
                .mainJar(mainJar)
                .replace(true)
                .cacheType(Configuration.CacheType.CDS)
                .build();
        var jri = Linker.linker(config).link();

        requireDirectory(jri);
        assertApplication(jri, mainJar.getFileName().toString());
        assertCdsArchive(jri, true);
        assertAotCache(jri, false);
        assertScript(jri);
    }

    @Tag("mp")
    @Order(5)
    @ParameterizedTest
    @ConfigurationParameterSource("basedir")
    void testQuickstartMpNoCds(String basedir) throws Exception {
        var mainJar = Path.of(basedir).resolve("target/quickstart-mp.jar");
        var targetDir = mainJar.getParent();
        var config = Configuration.builder()
                .jriDirectory(targetDir.resolve("mp-jri-no-cds"))
                .mainJar(mainJar)
                .replace(true)
                .cacheType(Configuration.CacheType.NONE)
                .build();
        var jri = Linker.linker(config).link();

        requireDirectory(jri);
        assertApplication(jri, mainJar.getFileName().toString());
        assertCdsArchive(jri, false);
        assertAotCache(jri, false);
        assertScript(jri);
    }

    @Tag("mp")
    @Order(7)
    @ParameterizedTest
    @ConfigurationParameterSource("basedir")
    @EnabledForJreRange(min = JRE.JAVA_25)
    void testQuickstartMpAot25(String basedir) throws Exception {
        var mainJar = Path.of(basedir).resolve("target/quickstart-mp.jar");
        var targetDir = mainJar.getParent();
        var config = Configuration.builder()
                .jriDirectory(targetDir.resolve("mp-jri-aot-25"))
                .mainJar(mainJar)
                .cacheType(Configuration.CacheType.AOT)
                .replace(true)
                .build();
        var jri = Linker.linker(config).link();

        requireDirectory(jri);
        assertApplication(jri, mainJar.getFileName().toString());
        assertCdsArchive(jri, false);
        assertAotCache(jri, true);
        assertScript(jri);
    }

    @Tag("se")
    @Order(8)
    @ParameterizedTest
    @ConfigurationParameterSource("basedir")
    @EnabledForJreRange(min = JRE.JAVA_25)
    void testQuickstartSeAot25(String basedir) throws Exception {
        var mainJar = Path.of(basedir).resolve("target/quickstart-se.jar");
        var targetDir = mainJar.getParent();
        var config = Configuration.builder()
                .jriDirectory(targetDir.resolve("se-jri-aot-25"))
                .mainJar(mainJar)
                .cacheType(Configuration.CacheType.AOT)
                .replace(true)
                .build();
        var jri = Linker.linker(config).link();

        requireDirectory(jri);
        assertApplication(jri, mainJar.getFileName().toString());
        assertCdsArchive(jri, false);
        assertAotCache(jri, true);
        assertScript(jri);
    }

    private static void assertApplication(Path jri, String mainJarName) throws IOException {
        requireDirectory(jri);
        var appDir = requireDirectory(jri.resolve("app"));
        var mainAppJar = requireFile(appDir.resolve(mainJarName));
        assertReadOnly(mainAppJar);
        var appLibDir = requireDirectory(appDir.resolve("libs"));
        for (var file : listFiles(appLibDir, (path, attrs) -> attrs.isRegularFile())) {
            assertReadOnly(file);
        }
    }

    private static void assertScript(Path jri) throws IOException {
        var binDir = requireDirectory(jri.resolve("bin"));
        var scriptFile = requireFile(binDir.resolve(CURRENT_OS.withScriptExtension("start")));
        assertExecutable(scriptFile);
    }

    private static void assertCdsArchive(Path jri, boolean archiveExists) {
        var libDir = requireDirectory(jri.resolve("lib"));
        var archiveFile = libDir.resolve("start.jsa");
        assertThat(Files.exists(archiveFile), is(archiveExists));
    }

    private static void assertAotCache(Path jri, boolean cacheExists) {
        var libDir = requireDirectory(jri.resolve("lib"));
        var archiveFile = libDir.resolve("start.aot");
        assertThat(Files.exists(archiveFile), is(cacheExists));
    }

    private static void assertReadOnly(Path file) throws IOException {
        if (CURRENT_OS.isPosix()) {
            var perms = Files.getPosixFilePermissions(file);
            assertThat(file.toString(), perms, is(Set.of(PosixFilePermission.OWNER_READ,
                    PosixFilePermission.OWNER_WRITE,
                    PosixFilePermission.GROUP_READ,
                    PosixFilePermission.OTHERS_READ)));
        }
    }

    private static void assertExecutable(Path file) throws IOException {
        if (CURRENT_OS.isPosix()) {
            var perms = Files.getPosixFilePermissions(file);
            assertThat(file.toString(), perms, is(Set.of(PosixFilePermission.OWNER_READ,
                    PosixFilePermission.OWNER_EXECUTE,
                    PosixFilePermission.OWNER_WRITE,
                    PosixFilePermission.GROUP_READ,
                    PosixFilePermission.GROUP_EXECUTE,
                    PosixFilePermission.OTHERS_READ,
                    PosixFilePermission.OTHERS_EXECUTE)));
        }
    }
}
