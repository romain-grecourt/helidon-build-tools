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

import java.util.LinkedList;
import java.util.List;

import io.helidon.build.common.Lists;
import io.helidon.build.common.Strings;

/**
 * Default log recorder implementation.
 */
final class DefaultRecorder implements Logger.Recorder {

    private static final String EOL = System.lineSeparator();

    private final List<String> entries = new LinkedList<>();
    private final Logger.Level level;

    /**
     * Create a new instance.
     *
     * @param level level
     */
    DefaultRecorder(Logger.Level level) {
        this.level = level;
    }

    /**
     * Start recording.
     *
     * @return this instance
     */
    public Logger.Recorder start() {
        LoggerSupport.start(this);
        return this;
    }

    /**
     * Get the level.
     *
     * @return level
     */
    public Logger.Level level() {
        return level;
    }

    /**
     * Add an entry to this recorder.
     *
     * @param entry entry
     */
    public void addEntry(String entry) {
        entries.add(entry);
    }

    /**
     * Returns the captured entries.
     *
     * @return entries.
     */
    public List<String> entries() {
        return Lists.drain(entries);
    }

    /**
     * Get the captured lines.
     *
     * @return lines
     */
    public List<String> lines() {
        return Lists.flatMap(entries(), Strings::lines);
    }

    /**
     * Get the captured raw output.
     *
     * @return output
     */
    public String output() {
        String output = String.join(EOL, entries());
        if (!output.isEmpty()) {
            return output + EOL;
        }
        return output;
    }

    @Override
    public void close() {
        LoggerSupport.stop(this);
    }
}
