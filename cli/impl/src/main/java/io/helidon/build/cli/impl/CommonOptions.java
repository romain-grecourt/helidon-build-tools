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

import io.helidon.build.cli.harness.CommandContext;
import io.helidon.build.cli.harness.CommandContext.Verbosity;
import io.helidon.build.cli.harness.CommandFragment;
import io.helidon.build.cli.harness.Creator;
import io.helidon.build.cli.harness.Option.Argument;
import io.helidon.build.cli.harness.Option.Flag;
import io.helidon.build.cli.harness.Option.KeyValue;
import io.helidon.build.common.Requirements;
import io.helidon.build.common.Strings;
import io.helidon.build.common.logging.Logger;
import io.helidon.build.common.maven.MavenVersion;

import static io.helidon.build.common.FileUtils.cwd;
import static io.helidon.build.common.maven.MavenVersion.toMavenVersion;

/**
 * Common options.
 */
@CommandFragment
final class CommonOptions {

    private static final Logger GLOBAL_LOG = Logger.global();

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
    private CommandContext context;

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
        this.context = options.context;
    }

    void context(CommandContext context) {
        this.context = context;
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
                    logger().debug("clearing plugins and metadata cache");
                    config.clearCache();
                    config.clearPlugins();
                } catch (Exception e) {
                    logger().warn("reset failed: ", e);
                }
            }
            if (!metadataUrl.equals(Metadata.DEFAULT_URL)) {
                logger().debug("using metadata url %s", metadataUrl);
            }
            metadata = Metadata.builder()
                               .url(metadataUrl)
                               .debugPlugin(context != null && context.verbosity() == Verbosity.DEBUG)
                               .pluginStdOut(context != null && context.verbosity() == Verbosity.DEBUG
                                       ? context.console().out().raw()
                                       : null)
                               .logger(logger())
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
                StringBuilder output = new StringBuilder(System.lineSeparator());
                if (releaseNotes.isEmpty()) {
                    output.append(String.format("$(bold Version %s of this CLI is now available.)%n", newCliVersion));
                } else {
                    output.append(String.format("$(bold Version %s of this CLI is now available:)%n%n", newCliVersion));
                    int maxWidth = releaseNotes.keySet().stream()
                            .mapToInt(key -> key.toString().length())
                            .max()
                            .orElse(0);
                    releaseNotes.forEach((key, value) -> output.append(String.format(
                            "$(italic %s) %s $(plain %s)%n",
                            key,
                            " ".repeat(maxWidth - key.toString().length()),
                            value)));
                    output.append(System.lineSeparator());
                }
                output.append(String.format("Please see $(blue %s) to update.%n%n", UPDATE_URL));
                context.console().out().print(output.toString());
            } else {
                logger().debug("no update available");
            }
        } catch (Plugins.PluginFailedUnchecked ignore) {
            // debug message has already been logged
        } catch (Exception e) {
            logger().debug("check for updates failed: %s", e.toString());
        }
    }

    private Map<Object, Object> releaseNotes(MavenVersion helidonVersion) {
        try {
            Map<Object, Object> notes = new LinkedHashMap<>();
            metadata().cliReleaseNotesOf(helidonVersion, sinceCliVersion).forEach((v, m) -> notes.put("    " + v, m));
            return notes;
        } catch (Plugins.PluginFailedUnchecked e) {
            logger().debug("accessing release notes for %s failed: %s", helidonVersion, e.getMessage());
        } catch (Exception e) {
            logger().debug("accessing release notes for %s failed: %s", helidonVersion, e.toString());
        }
        return Collections.emptyMap();
    }

    private Logger logger() {
        return context == null ? GLOBAL_LOG : context.logger();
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
