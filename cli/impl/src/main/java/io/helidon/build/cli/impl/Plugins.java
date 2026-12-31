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

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import io.helidon.build.cli.common.ImageInfo;
import io.helidon.build.cli.plugin.Plugin;
import io.helidon.build.common.JavaInvocation;
import io.helidon.build.common.ProcessInvocation.Monitor;
import io.helidon.build.common.ProcessInvocation.ProcessFailedException;
import io.helidon.build.common.ProcessInvocation.ProcessTimeoutException;
import io.helidon.build.common.Proxies;
import io.helidon.build.common.ansi.Ansi;
import io.helidon.build.common.ansi.AnsiState;
import io.helidon.build.common.console.Console;
import io.helidon.build.common.logging.Logger;
import io.helidon.build.common.logging.Logger.Level;

import static io.helidon.build.cli.impl.CommandRequirements.unsupportedJavaVersion;
import static java.util.Objects.requireNonNull;

/**
 * Utility to execute plugins.
 */
public class Plugins {

    private static final Logger LOGGER = Logger.global();
    private static final String DEBUG_PORT_PROPERTY = "plugin.debug.port";
    private static final int DEFAULT_DEBUG_PORT = Integer.getInteger(DEBUG_PORT_PROPERTY, 0);
    private static final String DEBUG_ARG_PREFIX = "-agentlib:jdwp=transport=dt_socket,server=y,suspend=y,address=*:";
    private static final boolean FORK = Boolean.getBoolean("plugin.fork");
    private static final String JIT_LEVEL_ONE = "-XX:TieredStopAtLevel=1";
    private static final String JIT_TWO_COMPILER_THREADS = "-XX:CICompilerCount=2";
    private static final String TIMED_OUT_SUFFIX = " timed out";
    private static final String UNSUPPORTED_CLASS_VERSION_ERROR = UnsupportedClassVersionError.class.getSimpleName();

    private Plugins() {
    }

    static Path pluginJar() {
        final String cliVersion = BuildProperties.buildRevision();
        final String jarName = "cli-plugins-" + cliVersion + ".jar";
        Path pluginJar = UserConfig.current().pluginsDir().resolve(jarName).toAbsolutePath();
        if (!Files.exists(pluginJar)) {
            final String resourcePath = "plugins" + "/" + jarName;
            final ClassLoader loader = Plugins.class.getClassLoader();
            LOGGER.debug("unpacked %s", pluginJar);
            try (InputStream input = requireNonNull(loader.getResourceAsStream(resourcePath), resourcePath + " not found!")) {
                Files.copy(input, pluginJar);
            } catch (IOException ex) {
                throw new UncheckedIOException(ex);
            }
        }
        return pluginJar;
    }

    /**
     * Execute a plugin and wait for it to complete.
     * In a native executable, the plugin runs in a child JVM.
     *
     * @param pluginName     The plugin name.
     * @param pluginArgs     The plugin args.
     * @param maxWaitSeconds The maximum number of seconds to wait for completion.
     * @param output         The destination for plugin standard output.
     * @throws PluginFailed if the execution fails
     */
    public static void execute(String pluginName, List<String> pluginArgs, int maxWaitSeconds, Console.Output output)
            throws PluginFailed {
        requireNonNull(pluginName, "pluginName is null");
        requireNonNull(pluginArgs, "pluginArgs is null");
        requireNonNull(output, "output is null");
        if (FORK || ImageInfo.inImageRuntimeCode()) {
            spawned(pluginName, pluginArgs, maxWaitSeconds, output);
        } else {
            embedded(pluginName, pluginArgs, LOGGER.level(), output);
        }
    }

    private static List<String> pluginArgs(String pluginName, List<String> pluginArgs, Level level) {
        List<String> args = new ArrayList<>();
        args.add(pluginName);
        if (level == Level.DEBUG && !pluginArgs.contains("--debug")) {
            args.add("--debug");
        } else if (level == Level.VERBOSE && !pluginArgs.contains("--verbose")) {
            args.add("--verbose");
        }
        args.addAll(pluginArgs);
        return args;
    }

    private static List<String> ansiArgs() {
        boolean ansi = AnsiState.enabled();
        return List.of(
                "-D" + AnsiState.PROPERTY + "=" + ansi,
                "-Djansi.force=" + ansi);
    }

    private static void embedded(String pluginName, List<String> pluginArgs, Level level, Console.Output output)
            throws PluginFailed {
        try {
            List<String> command = pluginArgs(pluginName, pluginArgs, level);
            Plugin.execute(command.toArray(new String[0]), output::println);
        } catch (Plugin.Failed ex) {
            if (ex.getCause() != null) {
                throw new PluginFailed(ex.getCause());
            } else {
                throw new PluginFailed(ex);
            }
        } catch (Exception ex) {
            throw new PluginFailed(ex);
        }
    }

    private static void spawned(String pluginName, List<String> pluginArgs, int maxWaitSeconds, Console.Output output)
            throws PluginFailed {

        Console.BufferedOutput stderr = Console.Output.buffered(Ansi.plain());
        JavaInvocation invocation = JavaInvocation.create()
                .jvmArgs(JIT_LEVEL_ONE, JIT_TWO_COMPILER_THREADS)
                .jar(pluginJar())
                .args(pluginArgs(pluginName, pluginArgs, LOGGER.level()))
                .output(output)
                .error(stderr);
        if (DEFAULT_DEBUG_PORT > 0) {
            invocation.jvmArgs(DEBUG_ARG_PREFIX + DEFAULT_DEBUG_PORT);
        }
        invocation.jvmArgs(Proxies.javaProxyArgs()).jvmArgs(ansiArgs());

        try (Monitor monitor = invocation.start()) {
            monitor.await(Duration.ofSeconds(maxWaitSeconds));
        } catch (ProcessFailedException error) {
            String message = stderr.text().stripTrailing();
            if (message.contains(UNSUPPORTED_CLASS_VERSION_ERROR)) {
                unsupportedJavaVersion();
            }
            throw new PluginFailedUnchecked(message.isEmpty()
                    ? pluginName + " failed with exit code " + error.exitCode()
                    : message);
        } catch (ProcessTimeoutException error) {
            throw new PluginFailed(pluginName + TIMED_OUT_SUFFIX);
        } catch (Exception e) {
            String message = stderr.text();
            if (message.isEmpty()) {
                throw new PluginFailed(e);
            } else {
                throw new PluginFailed(message, e);
            }
        }
    }

    /**
     * Failure reported by a forked plugin that exited with a nonzero status.
     *
     * @see PluginFailed for the checked variant
     */
    public static class PluginFailedUnchecked extends RuntimeException {

        private PluginFailedUnchecked(String message) {
            super(message);
        }
    }

    /**
     * A checked plugin failure. Callers can report or recover from a failed plugin execution.
     */
    public static class PluginFailed extends Exception {
        private PluginFailed(String message) {
            super(message);
        }

        private PluginFailed(Throwable cause) {
            super(cause.getMessage(), cause);
        }

        private PluginFailed(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
