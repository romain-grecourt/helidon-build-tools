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

import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

import io.helidon.build.cli.harness.CommandFragment;
import io.helidon.build.cli.harness.Creator;
import io.helidon.build.cli.harness.Option.Argument;
import io.helidon.build.cli.harness.Option.Flag;
import io.helidon.build.cli.harness.Option.KeyValue;
import io.helidon.build.common.OutputStreams;
import io.helidon.build.common.Requirements;
import io.helidon.build.common.Strings;
import io.helidon.build.common.ansi.AnsiTable;
import io.helidon.build.common.console.Console;
import io.helidon.build.common.logging.Logger;
import io.helidon.build.common.maven.MavenVersion;

import static io.helidon.build.common.FileUtils.cwd;
import static io.helidon.build.common.maven.MavenVersion.toMavenVersion;

/**
 * Common options.
 */
@CommandFragment
final class CommonOptions {

    private static final Console CONSOLE = Console.global();
    private static final Logger LOGGER = Logger.global();

    /**
     * Where to look for CLI update information.
     */
    private static final String UPDATE_URL = "https://github.com/oracle/helidon-build-tools/blob/master/cli/CHANGELOG.md";

    private final boolean projectDirSpecified;
    private final Path projectDir;
    private final String metadataUrl;
    private final boolean resetCache;
    private final MavenVersion sinceCliVersion;
    private Metadata metadata;

    @Creator
    CommonOptions(@Argument(description = "project_dir") File projectDirArgument,
                  @KeyValue(name = "project", description = "Project directory") File projectDirOption,
                  @KeyValue(name = "url", description = "Metadata base URL", visible = false) String metadataUrl,
                  @Flag(name = "reset", description = "Reset metadata cache", visible = false) boolean resetCache,
                  @KeyValue(name = "since", description = "Check for updates since this version",
                          visible = false) String since) {
        this.projectDirSpecified = projectDirOption != null || projectDirArgument != null;
        this.projectDir = projectDir(projectDirOption, projectDirArgument);
        this.metadataUrl = Strings.isValid(metadataUrl) ? metadataUrl : UserConfig.current().updateUrl();
        this.resetCache = resetCache || since != null;
        this.sinceCliVersion = toMavenVersion(since == null ? BuildProperties.buildVersion() : since);
    }

    CommonOptions(Path projectDir, CommonOptions options) {
        this.projectDirSpecified = options.projectDirSpecified;
        this.projectDir = projectDir;
        this.metadataUrl = options.metadataUrl;
        this.resetCache = false; // Don't do it again
        this.sinceCliVersion = options.sinceCliVersion;
        this.metadata = options.metadata;
    }

    boolean projectSpecified() {
        return projectDirSpecified;
    }

    Path project() {
        return projectDir;
    }

    Metadata metadata() {
        if (metadata == null) {
            UserConfig config = UserConfig.current();
            if (resetCache) {
                try {
                    LOGGER.debug("clearing plugins and metadata cache");
                    config.clearCache();
                    config.clearPlugins();
                } catch (Exception e) {
                    LOGGER.warn("reset failed: ", e);
                }
            }
            if (!metadataUrl.equals(Metadata.DEFAULT_URL)) {
                LOGGER.debug("using metadata url %s", metadataUrl);
            }
            metadata = Metadata.builder()
                               .url(metadataUrl)
                               .debugPlugin(LOGGER.isEnabled(Logger.Level.DEBUG))
                               .updateFrequency(config.checkForUpdatesIntervalHours())
                               .build();
        }
        return metadata;
    }

    void checkForUpdates(boolean quiet) {
        try {
            Optional<MavenVersion> cliUpdate = metadata().checkForCliUpdate(sinceCliVersion, quiet);
            if (cliUpdate.isPresent()) {
                MavenVersion newCliVersion = cliUpdate.get();
                MavenVersion helidonVersion = metadata().defaultVersion();
                Map<Object, Object> releaseNotes = releaseNotes(helidonVersion);
                var out = CONSOLE.out();
                var buf = new StringBuilder();
                var block = Console.Output.create(OutputStreams.text(buf), out.renderer());
                block.println();
                if (releaseNotes.isEmpty()) {
                    block.renderLine("$(bold Version %s of this CLI is now available.)", newCliVersion);
                } else {
                    var table = new AnsiTable<Map.Entry<Object, Object>>()
                            .column(entry -> String.valueOf(entry.getKey()), col -> col.styles("italic"))
                            .column(entry -> String.valueOf(entry.getValue()), col -> col.styles("plain"));
                    block.renderLine("$(bold Version %s of this CLI is now available:)%n", newCliVersion);
                    block.renderLine(table.format(releaseNotes.entrySet()));
                    block.println();
                }
                block.renderLine("Please see $(blue %s) to update.%n", UPDATE_URL);
                out.print(buf.toString());
            } else {
                LOGGER.debug("no update available");
            }
        } catch (Plugins.PluginFailedUnchecked ignore) {
            // the command can continue if the update check fails
        } catch (Exception e) {
            LOGGER.debug("check for updates failed: %s", e.toString());
        }
    }

    private Map<Object, Object> releaseNotes(MavenVersion helidonVersion) {
        try {
            Map<Object, Object> notes = new LinkedHashMap<>();
            metadata().cliReleaseNotesOf(helidonVersion, sinceCliVersion).forEach((v, m) -> notes.put("    " + v, m));
            return notes;
        } catch (Plugins.PluginFailedUnchecked e) {
            LOGGER.debug("accessing release notes for %s failed: %s", helidonVersion, e.getMessage());
        } catch (Exception e) {
            LOGGER.debug("accessing release notes for %s failed: %s", helidonVersion, e.toString());
        }
        return Collections.emptyMap();
    }

    private static Path projectDir(File projectDirOption, File projectDirArgument) {
        if (projectDirOption != null) {
            if (projectDirArgument != null) {
                // Both were passed, make sure they are equal
                try {
                    if (!projectDirOption.getCanonicalPath().equals(projectDirArgument.getCanonicalPath())) {
                        Requirements.failed("Different project directories provided: '--project %s' and '%s'",
                                projectDirOption, projectDirArgument);
                    }
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
            }
            return projectDirOption.toPath().toAbsolutePath();
        } else if (projectDirArgument != null) {
            return projectDirArgument.toPath().toAbsolutePath();
        } else {
            return cwd();
        }
    }
}
