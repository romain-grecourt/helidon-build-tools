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

package io.helidon.build.cli.impl;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import io.helidon.build.cli.common.ArchetypesData;
import io.helidon.build.cli.harness.Command;
import io.helidon.build.cli.harness.CommandContext;
import io.helidon.build.cli.harness.Creator;
import io.helidon.build.cli.impl.InitOptions.BuildSystem;
import io.helidon.build.common.Lists;
import io.helidon.build.common.ansi.Ansi;
import io.helidon.build.common.ansi.AnsiException;
import io.helidon.build.common.console.Console;
import io.helidon.build.common.console.Prompter;
import io.helidon.build.common.maven.MavenVersion;
import io.helidon.build.common.maven.VersionRange;

import static io.helidon.build.cli.common.CliProperties.HELIDON_VERSION_PROPERTY;
import static io.helidon.build.cli.impl.CommandRequirements.requireMinimumMavenVersion;
import static io.helidon.build.common.Requirements.failed;

/**
 * The {@code init} command.
 */
@Command(name = "init", description = "Generate a new project")
public final class InitCommand extends BaseCommand {

    private static final Console CONSOLE = Console.global();

    private final CommonOptions commonOptions;
    private final InitOptions initOptions;
    private final UserConfig config;
    private final boolean batch;

    @Creator
    InitCommand(CommonOptions commonOptions, InitOptions initOptions) {
        super(commonOptions, initOptions.helidonVersion() != null);
        this.commonOptions = commonOptions;
        this.initOptions = initOptions;
        this.batch = initOptions.batch();
        this.config = UserConfig.current();
    }

    @Override
    protected void assertPreconditions() {
        if (initOptions.build() == BuildSystem.MAVEN) {
            requireMinimumMavenVersion();
        } else {
            throw new AnsiException("$(red Gradle is not yet supported.)");
        }
    }

    @Override
    protected void invoke(CommandContext context) throws Exception {
        // Make sure we have a valid Helidon version
        String helidonVersion = initOptions.helidonVersion();
        if (helidonVersion == null) {
            ArchetypesData archetypesData = metadata().archetypesData();
            String helidonVersionPropValue = context.properties().getProperty(HELIDON_VERSION_PROPERTY);
            if (helidonVersionPropValue != null) {
                helidonVersion = resolveHelidonVersion(helidonVersionPropValue);
            } else if (batch) {
                helidonVersion = archetypesData.defaultVersion().toString();
                CONSOLE.out().renderLine("Using Helidon version " + helidonVersion);
            } else {
                helidonVersion = promptHelidonVersion(archetypesData, true);
            }
            initOptions.helidonVersion(helidonVersion);
        } else {
            helidonVersion = resolveHelidonVersion(helidonVersion);
            initOptions.helidonVersion(helidonVersion);
        }

        CONSOLE.out().render("%n$(bold Helidon version: )$(bold,blue %s)%n", helidonVersion);
        CONSOLE.out().flush();

        ArchetypeInvoker archetypeInvoker = ArchetypeInvoker
                .builder()
                .metadata(metadata())
                .initOptions(initOptions)
                .userConfig(config)
                .onResolved(() -> CONSOLE.out().println())
                .initProperties(context.properties())
                .projectDir(this::initProjectDir)
                .build();

        Path projectDir = archetypeInvoker.invoke();

        CONSOLE.out().render("Switch directory to $(bold,bright,cyan %s) to use CLI%n", Ansi.escape(projectDir.toString()));
        CONSOLE.out().flush();

        if (!batch) {
            CONSOLE.out().println();
            boolean startDev = Prompter.promptYesNo("Start development loop?", false);
            if (startDev) {
                CommonOptions commonOptions = new CommonOptions(projectDir, this.commonOptions);
                DevCommand devCommand = new DevCommand(commonOptions);
                devCommand.execute(context);
            }
        }
    }

    private String promptHelidonVersion(ArchetypesData archetypesData, boolean showLatest) {
        List<String> versions = archetypesData.versions();
        if (showLatest) {
            versions = archetypesData.latestMajorVersions();
        }
        int defaultOption = archetypesData.defaultVersionIndex(versions);
        if (showLatest) {
            versions.add("Show all versions");
        }
        var result = versions.get(Prompter.prompt("Helidon versions", versions, defaultOption));
        if (showLatest && "Show all versions".equals(result)) {
            return promptHelidonVersion(archetypesData, false);
        }
        return result;
    }

    private Path initProjectDir(String name) {
        boolean projectDirSpecified = commonOptions.projectSpecified();
        Path projectDir = commonOptions.project();

        String projectName = name;
        if (projectName == null || projectName.isEmpty()) {
            projectName = initOptions.projectName();
        }

        if (!projectDirSpecified) {
            projectDir = projectDir.resolve(projectName);
        }
        if (Files.exists(projectDir)) {
            String escapedPath = Ansi.escape(projectDir.toString());
            if (projectDirSpecified || config.failOnProjectNameCollision()) {
                throw new AnsiException("$(red Directory $(plain %s) already exists)", escapedPath);
            }
            CONSOLE.err().render("$(italic,yellow Directory $(plain %s) already exists, generating unique name)%n",
                    escapedPath);
            Path parentDirectory = projectDir.getParent();
            for (int i = 2; i < 128; i++) {
                Path newProjectDir = parentDirectory.resolve(projectName + "-" + i);
                if (!Files.exists(newProjectDir)) {
                    return newProjectDir;
                }
            }
            failed("Too many existing directories named %s-NN", projectName);
        }
        return projectDir;
    }

    private String resolveHelidonVersion(String helidonVersion) throws Metadata.UpdateFailed {
        ArchetypesData data = metadata().archetypesData();
        MavenVersion resolved = VersionRange.wildcard(helidonVersion)
                .matchVersion(Lists.map(data.versions(), MavenVersion::toMavenVersion));
        if (resolved != null) {
            return resolved.toString();
        }
        throw new AnsiException("$(italic Helidon version $(red %s) not found.)", Ansi.escape(helidonVersion));
    }
}
