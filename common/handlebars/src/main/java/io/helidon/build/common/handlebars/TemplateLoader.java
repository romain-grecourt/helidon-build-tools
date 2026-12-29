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

package io.helidon.build.common.handlebars;

import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.Objects;

/**
 * Opens named templates and partials.
 */
@FunctionalInterface
public interface TemplateLoader {
    /**
     * Open a template source. The engine closes the reader.
     *
     * @param name logical template name
     * @return source reader
     * @throws IOException if the source cannot be opened
     */
    Reader open(String name) throws IOException;

    /**
     * Create a loader for UTF-8 resources relative to an anchor class's package.
     *
     * @param anchor class used to find resources
     * @param suffix suffix appended to names, for example {@code .hbs}
     * @return classpath loader
     */
    static TemplateLoader classpath(Class<?> anchor, String suffix) {
        Objects.requireNonNull(anchor, "anchor");
        Objects.requireNonNull(suffix, "suffix");
        return name -> {
            String resource = name + suffix;
            InputStream source = anchor.getResourceAsStream(resource);
            if (source == null) {
                throw new FileNotFoundException(resource + " relative to " + anchor.getName());
            }
            return new InputStreamReader(source, StandardCharsets.UTF_8);
        };
    }
}
