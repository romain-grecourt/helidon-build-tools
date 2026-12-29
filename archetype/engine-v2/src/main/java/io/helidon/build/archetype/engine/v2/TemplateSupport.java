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

package io.helidon.build.archetype.engine.v2;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.io.UncheckedIOException;
import java.io.Writer;
import java.nio.charset.Charset;
import java.time.Instant;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import io.helidon.build.archetype.engine.v2.TemplateModel.Value;
import io.helidon.build.common.handlebars.Escaping;
import io.helidon.build.common.handlebars.Handlebars;
import io.helidon.build.common.handlebars.Resolution;
import io.helidon.build.common.handlebars.Template;
import io.helidon.build.common.handlebars.ValueResolver;

/**
 * Template support for mustache/handlebars.
 */
public class TemplateSupport {

    private final Context context;
    private final TemplateModel scope;
    private final Handlebars handlebars;
    private final Map<String, Template> cache = new HashMap<>();

    /**
     * Test if the given template engine is supported.
     *
     * @param engine engine
     * @return {@code true} if supported.
     */
    static boolean isSupported(String engine) {
        if (engine != null) {
            switch (engine) {
                case "mustache":
                case "handlebars":
                    return true;
                default:
            }
        }
        return false;
    }

    /**
     * Create a new instance.
     *
     * @param scope   scope
     * @param context context
     */
    TemplateSupport(TemplateModel scope, Context context) {
        this.context = context;
        this.scope = scope;
        this.handlebars = Handlebars.builder()
                .mustache()
                .escaping(Escaping.RAW)
                .valueResolver(new ModelHandler())
                .build();
    }

    /**
     * Render a template.
     *
     * @param is         input stream
     * @param name       name of the template, may be {@code null}
     * @param charset    charset for the written characters
     * @param os         output stream
     * @param extraScope extra scope, may be {@code null}
     */
    public void render(InputStream is, String name, Charset charset, OutputStream os, Node extraScope) {
        Template template = name == null ? compile(is) : cache.computeIfAbsent(name, n -> compile(is));
        try (Writer writer = new OutputStreamWriter(os, charset)) {
            if (extraScope != null) {
                template.renderScopes(List.of(resolveModel(extraScope).root(), scope.root()), writer);
            } else {
                template.render(scope.root(), writer);
            }
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }

    private Template compile(InputStream template) {
        try {
            return handlebars.compile(new InputStreamReader(template));
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }

    private String preprocess(Value value) {
        String content = value.value();
        if (isSupported(value.template())) {
            return handlebars.compile(content).render(scope.root());
        }
        return content;
    }

    private TemplateModel resolveModel(Node scope) {
        TemplateModel model = new TemplateModel(context);
        ScriptInvoker.invoke(scope, context, new InputResolver.BatchResolver(context), model);
        return model;
    }

    private final class ModelHandler implements ValueResolver {

        @Override
        public Resolution resolveProperty(Object model, String property) {
            return Resolution.missing();
        }

        @Override
        public Resolution resolvePath(Lookup lookup) {
            String name = lookup.path();
            Object result = builtInModel(name);
            if (result != null) {
                return Resolution.found("false".equals(result) ? null : result);
            }
            for (Object model : lookup.scopes()) {
                if (model instanceof TemplateModel.Element) {
                    TemplateModel.Element<?> element = (TemplateModel.Element<?>) model;
                    switch (name) {
                    case "first":
                        return Resolution.found(element.first());
                    case "last":
                        return Resolution.found(element.last());
                    case "index":
                        return Resolution.found(element.index());
                    default:
                    }
                }
                if (model instanceof TemplateModel.ModelNode) {
                    result = ((TemplateModel.ModelNode) model).get(name);
                    if (result instanceof Value) {
                        String value = preprocess((Value) result);
                        return Resolution.found("false".equals(value) ? null : value);
                    }
                    if (result != null) {
                        return Resolution.found(result);
                    }
                }
            }
            return Resolution.missing();
        }

        private String builtInModel(String name) {
            if (name.equals("current-date")) {
                return Date.from(Instant.now()).toString();
            }
            if (scope.root().get(name) == null) {
                return context.scope().get(name).value()
                        .filter(value -> value.scope().isModel())
                        .map(String::valueOf)
                        .orElse(null);
            }
            return null;
        }

        @Override
        public String stringify(Object object) {
            if (object instanceof TemplateModel.Element) {
                object = ((TemplateModel.Element<?>) object).wrapped();
            }
            if (object instanceof Value) {
                return preprocess((Value) object);
            }
            if (object instanceof String) {
                return (String) object;
            }
            throw new IllegalArgumentException("Cannot stringify: " + object);
        }
    }
}
