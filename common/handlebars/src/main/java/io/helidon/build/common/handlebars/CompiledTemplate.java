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

import java.io.IOException;
import java.io.StringWriter;
import java.io.UncheckedIOException;
import java.io.Writer;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

/**
 * The executable form of a template.
 */
final class CompiledTemplate implements Template {
    private final Handlebars engine;
    private final String name;
    private final List<TemplatePart> parts;

    CompiledTemplate(Handlebars engine, String name, List<TemplatePart> parts) {
        this.engine = engine;
        this.name = name;
        this.parts = parts;
    }

    @Override
    public String render(Object model) {
        StringWriter destination = new StringWriter();
        try {
            render(model, destination);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return destination.toString();
    }

    @Override
    public void render(Object model, Writer destination) throws IOException {
        renderScopes(Collections.singletonList(model), destination);
    }

    @Override
    public void renderScopes(List<?> scopes, Writer destination) throws IOException {
        Objects.requireNonNull(scopes, "scopes");
        Objects.requireNonNull(destination, "destination");
        render(RenderContext.create(engine, scopes), destination);
    }

    void render(RenderContext context, Writer destination) throws IOException {
        try {
            context.render(parts, destination);
        } catch (TemplateException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new TemplateException("Could not render template " + name, e);
        }
    }
}
