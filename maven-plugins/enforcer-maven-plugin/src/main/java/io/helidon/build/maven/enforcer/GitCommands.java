/*
 * Copyright (c) 2021, 2026 Oracle and/or its affiliates.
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

package io.helidon.build.maven.enforcer;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.Charset;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import io.helidon.build.common.CommandInvocation;
import io.helidon.build.common.ProcessInvocation.Monitor;
import io.helidon.build.common.logging.Logger;

/**
 * Utility class for git commands.
 */
public final class GitCommands {
    private static final Logger LOGGER = Logger.global();
    private static final Pattern DATE_PATTERN = Pattern.compile("(\\d\\d\\d\\d)-\\d\\d-\\d\\d");

    private GitCommands() {
    }

    /**
     * Get the root of the git repository.
     *
     * @param checkPath path within a repository
     * @return root of the repository
     */
    static Path repositoryRoot(Path checkPath) {
        // git rev-parse --show-toplevel
        // /a/b/c/repo-root
        Path path = Paths.get(singleLine(checkPath,
                                         "find git repository root",
                                         "rev-parse",
                                         "--show-toplevel"));

        if (!Files.exists(path)) {
            throw new EnforcerException("Git root path does not exist: " + path.toAbsolutePath());
        }

        return path;
    }

    /**
     * Get all files in a directory tracked by the repository.
     * This may return files that were locally deleted.
     *
     * @param root      root of the repository
     * @param checkPath path to check (within the repository)
     * @return set of files tracked within the checkPath
     */
    static Set<FileRequest> gitTracked(Path root, Path checkPath) {

        GitLog history = new GitLog(root);
        run(root, "get tracked files", history::parse, List.of(),
            "log", "--pretty=%cd", "--date=short", "--name-status", "--reverse");
        Map<String, Integer> fileToYear = history.fileToYear;

        List<FileRequest> files = new LinkedList<>();
        fileToYear.forEach((found, year) -> files.add(FileRequest.create(root, found, String.valueOf(year))));

        // changed files are relative to the root, we need to filter our changed files outside of check path
        String prefix = root.relativize(checkPath).toString();

        return files.stream()
                .filter(fr -> fr.relativePath().startsWith(prefix))
                .collect(Collectors.toSet());
    }

    /**
     * Files locally modified.
     * Ignores deleted files - the user of these methods must consider files that no longer exist to be locally deleted.
     *
     * @param root        the root directory
     * @param checkPath   directory of interest
     * @param currentYear current year
     * @param renamed     a list to which this method adds the original paths of files that were renamed
     * @return set of files in the directory of interest that were locally modified
     */
    static Set<FileRequest> locallyModified(Path root, Path checkPath, String currentYear, List<Path> renamed) {

        Set<String> changedFiles = multiLine(root,
                                             "get locally modified files",
                                             s -> !s.startsWith("??") && !s.startsWith("D"),
                                             s -> {
                                                 int firstSpace = s.indexOf(' ');
                                                 if (firstSpace < 0) {
                                                     throw new EnforcerException("Cannot parse status line: " + s);
                                                 }
                                                 String fileLocation = s.substring(firstSpace).trim().replace('\\', '/');
                                                 // moved files
                                                 if (s.startsWith("R")) {
                                                     // renamed
                                                     // relative/path.java -> new/relative/path.java
                                                     int arrow = fileLocation.indexOf(" -> ");
                                                     if (arrow < 0) {
                                                         throw new EnforcerException("Cannot parse renamed status line. " + s);
                                                     }

                                                     // We keep track of old names so we can reliably ignore them
                                                     String oldName = fileLocation.substring(0, arrow).trim();
                                                     renamed.add(Path.of(root.toString(), oldName));

                                                     fileLocation = fileLocation.substring(arrow + 4).trim();
                                                 }
                                                 return fileLocation;
                                             },
                                             "status", "-s");

        // changed files are relative to the root, we need to filter our changed files outside of check path
        String prefix = root.relativize(checkPath).toString();

        return changedFiles.stream()
                .filter(relativePath -> relativePath.startsWith(prefix))
                .map(relativePath -> FileRequest.create(root, relativePath, currentYear))
                .collect(Collectors.toSet());
    }

    private static void run(Path path,
                            String message,
                            Consumer<String> readLine,
                            List<String> output,
                            String... command) {
        try (Monitor process = CommandInvocation.create("git")
                .directory(path)
                .args(command)
                .mergeError()
                .outputLines(Charset.defaultCharset(), readLine)
                .start()) {
            int exitCode = process.awaitExit();
            if (exitCode != 0) {
                throw new EnforcerException("Failed to " + message + ", git exit code: " + exitCode
                                                    + ", process output: " + output);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new EnforcerException("Git process was interrupted", e);
        } catch (IOException e) {
            throw new EnforcerException("Failed to start git process to " + message, e);
        } catch (IllegalStateException e) {
            if (e.getCause() instanceof EnforcerException) {
                throw (EnforcerException) e.getCause();
            }
            throw new EnforcerException("Failed to read git output to " + message, e);
        }
    }

    private static Set<String> multiLine(Path path,
                                         String message,
                                         Predicate<String> predicate,
                                         Function<String, String> mapper,
                                         String... command) {
        List<String> output = new LinkedList<>();
        run(path, message, output::add, output, command);
        Set<String> wantedOutput = new LinkedHashSet<>();
        for (String line : output) {
            String trimmed = line.trim();
            if (predicate.test(trimmed)) {
                wantedOutput.add(mapper.apply(trimmed));
            }
        }
        return wantedOutput;
    }

    private static String singleLine(Path path, String message, String... command) {
        List<String> output = new LinkedList<>();
        run(path, message, output::add, output, command);
        if (output.isEmpty()) {
            throw new EnforcerException("Failed to " + message + ", no output for command"
                                                + " \"" + String.join(" ", command) + "\" in directory " + path.toAbsolutePath());
        }
        if (output.size() != 1 || output.get(0).isBlank()) {
            throw new EnforcerException(
                    "Failed to " + message + ", expected single line output for command"
                            + " \"" + String.join(" ", command) + "\" in directory " + path.toAbsolutePath()
                            + ", but got: " + output);
        }
        return output.get(0).trim();
    }

    private static void rename(Map<String, Integer> fileToYear, String relativePath, int lastYear) {
        int i = relativePath.indexOf('\t');
        if (i < 0) {
            throw new EnforcerException("Failed to process renamed for path: " + relativePath);
        }
        String first = relativePath.substring(0, i).trim();
        String second = relativePath.substring(i + 1).trim();
        fileToYear.remove(first);
        fileToYear.put(second, lastYear);
    }

    private static void copy(Map<String, Integer> fileToYear, String relativePath, int lastYear) {
        int i = relativePath.indexOf('\t');
        if (i < 0) {
            throw new EnforcerException("Failed to process copy for path: " + relativePath);
        }
        String second = relativePath.substring(i + 1).trim();
        fileToYear.put(second, lastYear);
    }

    private static String stripGitOp(String line) {
        int index = line.indexOf('\t');
        if (index < 1) {
            throw new EnforcerException("Failed to strip git op for line " + line);
        }
        return line.substring(index).trim();
    }

    private static GitOperation gitOp(String line) {
        if (line.startsWith("A\t")) {
            return GitOperation.ADD;
        }
        if (line.startsWith("D\t")) {
            return GitOperation.DELETE;
        }
        if (line.startsWith("M\t")) {
            return GitOperation.MODIFY;
        }
        if (line.startsWith("C\t")) {
            return GitOperation.COPY;
        }
        if (line.startsWith("R")) {
            return GitOperation.RENAME;
        }
        if (line.startsWith("T\t")) {
            return GitOperation.CHANGED;
        }
        if (line.startsWith("U\t")) {
            return GitOperation.UNMERGED;
        }
        if (line.startsWith("X\t")) {
            return GitOperation.UNKNOWN;
        }
        throw new EnforcerException("Could not parse line " + line);
    }

    /**
     * Return all files read from inputStream.
     *
     * @param root root path
     * @param inputStream git log process input
     * @return file name with year
     */
    static Map<String, Integer> gitLog(Path root, InputStream inputStream) {
        GitLog history = new GitLog(root);
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(inputStream))) {
            String line;
            while ((line = reader.readLine()) != null) {
                history.parse(line);
            }
        } catch (IOException e) {
            throw new EnforcerException("Failed to read output when getting tracked files", e);
        }
        return history.fileToYear;
    }

    private static final class GitLog {
        private final Path root;
        private final Map<String, Integer> fileToYear = new HashMap<>();
        private int lastYear = -1;

        GitLog(Path root) {
            this.root = root;
        }

        void parse(String line) {
            if (line.isBlank()) {
                return;
            }
            Matcher matcher = DATE_PATTERN.matcher(line);
            if (matcher.matches()) {
                lastYear = Integer.parseInt(matcher.group(1));
                return;
            }
            if (lastYear == -1) {
                throw new EnforcerException("Failed to parse output, expecting date to be present");
            }

            GitOperation gitOp = gitOp(line);
            String relativePath = stripGitOp(line);

            switch (gitOp) {
                case DELETE:
                    fileToYear.remove(relativePath);
                    break;
                case RENAME:
                    rename(fileToYear, relativePath, lastYear);
                    break;
                case COPY:
                    copy(fileToYear, relativePath, lastYear);
                    break;
                case UNKNOWN:
                    LOGGER.warn(String.format("Unknown git operation for file: %s, ignored.", root.resolve(relativePath)));
                    break;
                case CHANGED:
                case UNMERGED:
                case ADD:
                case MODIFY:
                default:
                    fileToYear.put(relativePath, lastYear);
                    break;
            }
        }
    }

    private enum GitOperation {
        ADD,
        DELETE,
        MODIFY,
        RENAME,
        COPY,
        CHANGED,
        UNMERGED,
        UNKNOWN
    }
}
