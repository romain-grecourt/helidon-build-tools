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
import java.io.Reader;
import java.io.StringWriter;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

/**
 * A configured Handlebars and Mustache template engine.
 */
public final class Handlebars {
    private final Escaping escaping;
    private final boolean mustache;
    private final TemplateLoader loader;
    private final ValueResolver resolver;
    private final Map<String, Helper> helpers;
    private final ConcurrentMap<String, CompiledTemplate> namedTemplates = new ConcurrentHashMap<>();

    private Handlebars(Builder builder) {
        escaping = builder.escaping;
        mustache = builder.mustache;
        loader = builder.loader;
        resolver = builder.resolver;
        helpers = Map.copyOf(builder.helpers);
    }

    /**
     * Create an engine builder.
     *
     * @return engine builder
     */
    public static Builder builder() {
        return new Builder();
    }

    /**
     * Compile an inline template.
     *
     * @param source template text
     * @return compiled template
     */
    public Template compile(String source) {
        return compile(source, "<inline>");
    }

    /**
     * Compile a template from a reader. The caller retains ownership of the reader.
     *
     * @param source template source
     * @return compiled template
     * @throws IOException if reading fails
     */
    public Template compile(Reader source) throws IOException {
        return compile(read(source));
    }

    /**
     * Load and compile a named template.
     *
     * @param name logical template name
     * @return compiled template
     * @throws IOException if opening or reading the template fails
     */
    public Template load(String name) throws IOException {
        return loadTemplate(name);
    }

    CompiledTemplate loadTemplate(String name) throws IOException {
        CompiledTemplate existing = namedTemplates.get(name);
        if (existing != null) {
            return existing;
        }
        if (loader == null) {
            throw new FileNotFoundException("No loader for template " + name);
        }
        CompiledTemplate loaded;
        try (Reader reader = loader.open(name)) {
            loaded = compile(read(reader), name);
        }
        existing = namedTemplates.putIfAbsent(name, loaded);
        return existing == null ? loaded : existing;
    }

    boolean mustache() {
        return mustache;
    }

    Escaping escaping() {
        return escaping;
    }

    ValueResolver resolver() {
        return resolver;
    }

    Helper helper(String name) {
        return helpers.get(name);
    }

    private CompiledTemplate compile(String source, String name) {
        return new CompiledTemplate(this, name, TemplateParser.parse(Objects.requireNonNull(source, "source"), name, mustache));
    }

    private static String read(Reader source) throws IOException {
        StringWriter text = new StringWriter();
        source.transferTo(text);
        return text.toString();
    }

    /**
     * Configures a template engine.
     */
    public static final class Builder {
        private final Map<String, Helper> helpers = new HashMap<>();
        private Escaping escaping = Escaping.HTML;
        private boolean mustache;
        private TemplateLoader loader;
        private ValueResolver resolver = (model, name) -> Resolution.missing();

        private Builder() {
        }

        /**
         * Use Mustache syntax and standalone-line handling. By default the engine uses Handlebars syntax.
         *
         * @return this builder
         */
        public Builder mustache() {
            this.mustache = true;
            return this;
        }

        /**
         * Set the policy for ordinary interpolation. Unescaped template tags bypass this policy.
         *
         * @param escaping escaping policy
         * @return this builder
         */
        public Builder escaping(Escaping escaping) {
            this.escaping = Objects.requireNonNull(escaping, "escaping");
            return this;
        }

        /**
         * Set the loader for named templates and partials.
         *
         * @param loader template loader
         * @return this builder
         */
        public Builder loader(TemplateLoader loader) {
            this.loader = Objects.requireNonNull(loader, "loader");
            return this;
        }

        /**
         * Register an inline helper.
         *
         * @param name helper name
         * @param helper implementation
         * @return this builder
         */
        public Builder helper(String name, Helper helper) {
            helpers.put(Objects.requireNonNull(name, "name"), Objects.requireNonNull(helper, "helper"));
            return this;
        }

        /**
         * Set the application model resolver.
         *
         * @param resolver value resolver
         * @return this builder
         */
        public Builder valueResolver(ValueResolver resolver) {
            this.resolver = Objects.requireNonNull(resolver, "resolver");
            return this;
        }

        /**
         * Build an engine with the current configuration.
         *
         * @return template engine
         */
        public Handlebars build() {
            return new Handlebars(this);
        }
    }
}
