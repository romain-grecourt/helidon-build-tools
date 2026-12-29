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
import java.io.Writer;
import java.lang.reflect.Array;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.ListIterator;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.regex.Pattern;

final class RenderContext {
    private static final int MAX_PARTIAL_DEPTH = 64;
    private static final Pattern NUMBER = Pattern.compile("-?\\d+(?:\\.\\d+)?");

    private final Handlebars engine;
    private final Scope scope;
    private final int partialDepth;

    private RenderContext(Handlebars engine, Scope scope, int partialDepth) {
        this.engine = engine;
        this.scope = scope;
        this.partialDepth = partialDepth;
    }

    static RenderContext create(Handlebars engine, List<?> scopes) {
        Scope scope = null;
        ListIterator<?> iterator = scopes.listIterator(scopes.size());
        while (iterator.hasPrevious()) {
            scope = new Scope(iterator.previous(), scope, null);
        }
        return new RenderContext(engine, scope, 0);
    }

    void render(List<TemplatePart> parts, Writer writer) throws IOException {
        for (TemplatePart part : parts) {
            part.write(this, writer);
        }
    }

    void interpolate(String name, List<String> arguments, boolean escape, Writer writer) throws IOException {
        Helper helper = engine.mustache() ? null : engine.helper(name);
        Object value;
        if (helper != null) {
            List<Object> values = new ArrayList<>(arguments.size());
            for (String argument : arguments) {
                values.add(argument(argument));
            }
            value = helper.apply(Collections.unmodifiableList(values));
        } else {
            if (!arguments.isEmpty()) {
                throw new TemplateException("Unknown helper: " + name);
            }
            value = resolve(name);
        }
        if (value != null) {
            String text = engine.resolver().stringify(value);
            writer.write(escape ? engine.escaping().escape(text) : text);
        }
    }

    void partial(String name, String argument, String indent, Writer writer) throws IOException {
        if (partialDepth == MAX_PARTIAL_DEPTH) {
            throw new TemplateException("Partial nesting limit exceeded: " + name);
        }
        CompiledTemplate template;
        try {
            template = engine.loadTemplate(name);
        } catch (IOException e) {
            throw new TemplateException("Could not load partial " + name, e);
        }
        Scope partialScope = argument == null ? scope : new Scope(argument(argument), scope, null);
        RenderContext context = new RenderContext(engine, partialScope, partialDepth + 1);
        if (indent.isEmpty()) {
            template.render(context, writer);
            return;
        }
        StringWriter buffer = new StringWriter();
        template.render(context, buffer);
        String text = buffer.toString();
        int offset = 0;
        while (offset < text.length()) {
            int newline = text.indexOf('\n', offset);
            int end = newline < 0 ? text.length() : newline + 1;
            writer.append(indent).append(text, offset, end);
            offset = end;
        }
    }

    void section(String path, List<TemplatePart> body, List<TemplatePart> inverse, Writer writer) throws IOException {
        Object value = resolve(path);
        Iterator<?> items = iterator(value);
        if (items != null) {
            writeItems(items, false, body, inverse, writer);
        } else if (truthy(value, false)) {
            RenderContext context = !engine.mustache() && Boolean.TRUE.equals(value) ? this : child(value, null);
            context.render(body, writer);
        } else {
            render(inverse, writer);
        }
    }

    void each(Object value, List<TemplatePart> body, List<TemplatePart> inverse, Writer writer) throws IOException {
        boolean map = value instanceof Map;
        Iterator<?> items = map ? ((Map<?, ?>) value).entrySet().iterator() : iterator(value);
        writeItems(items, map, body, inverse, writer);
    }

    Object resolve(String path) {
        if (engine.mustache()) {
            return path.equals(".") ? (scope == null ? null : scope.model) : resolvePath(scope, path, false);
        }
        Scope selected = scope;
        boolean explicit = false;
        while (path.startsWith("../")) {
            path = path.substring(3);
            explicit = true;
            if (selected == null) {
                return null;
            }
            selected = selected.parent;
        }
        if (selected == null) {
            return null;
        }
        if (path.equals(".") || path.equals("this")) {
            return selected.model;
        }
        if (path.startsWith("this.")) {
            path = path.substring(5);
            explicit = true;
        } else if (path.startsWith("./")) {
            path = path.substring(2);
            explicit = true;
        } else if (path.startsWith("@")) {
            return loopValue(selected, path);
        }

        return resolvePath(selected, path, explicit);
    }

    private Object resolvePath(Scope selected, String path, boolean explicit) {
        ValueResolver resolver = engine.resolver();
        return resolver.resolvePath(new PathLookup(selected, path, explicit, resolver)).value();
    }

    Object argument(String token) {
        char first = token.charAt(0);
        if (first == '"' || first == '\'') {
            return stringLiteral(token);
        }
        switch (token) {
            case "true":
                return true;
            case "false":
                return false;
            case "null":
            case "undefined":
                return null;
            default:
                if (NUMBER.matcher(token).matches()) {
                    return new BigDecimal(token);
                }
                return resolve(token);
        }
    }

    static boolean truthy(Object value, boolean handlebars) {
        if (value == null || Boolean.FALSE.equals(value)
                || (value instanceof CharSequence && ((CharSequence) value).length() == 0)) {
            return false;
        }
        if (handlebars && value instanceof Number && ((Number) value).doubleValue() == 0) {
            return false;
        }
        Iterator<?> items = iterator(value);
        return items == null || items.hasNext();
    }

    private RenderContext child(Object model, Loop loop) {
        return new RenderContext(engine, new Scope(model, scope, loop), partialDepth);
    }

    private void writeItems(Iterator<?> items,
                            boolean map,
                            List<TemplatePart> body,
                            List<TemplatePart> inverse,
                            Writer writer) throws IOException {
        if (items == null || !items.hasNext()) {
            render(inverse, writer);
            return;
        }
        int index = 0;
        boolean more;
        do {
            Object item = items.next();
            Object key = null;
            if (map) {
                Map.Entry<?, ?> entry = (Map.Entry<?, ?>) item;
                key = entry.getKey();
                item = entry.getValue();
            }
            more = items.hasNext();
            child(item, new Loop(key, index++, !more)).render(body, writer);
        } while (more);
    }

    private static Object loopValue(Scope selected, String name) {
        for (Scope scope = selected; scope != null; scope = scope.parent) {
            Loop loop = scope.loop;
            if (loop != null) {
                switch (name) {
                    case "@key":
                        return loop.key;
                    case "@index":
                        return loop.index;
                    case "@first":
                        return loop.index == 0;
                    case "@last":
                        return loop.last;
                    default:
                        return null;
                }
            }
        }
        return null;
    }

    private static String stringLiteral(String token) {
        StringBuilder text = new StringBuilder(token.length() - 2);
        for (int i = 1; i < token.length() - 1; i++) {
            char c = token.charAt(i);
            if (c == '\\') {
                c = token.charAt(++i);
            }
            text.append(c);
        }
        return text.toString();
    }

    private static Iterator<?> iterator(Object value) {
        if (value instanceof Iterable) {
            return ((Iterable<?>) value).iterator();
        }
        if (value != null && value.getClass().isArray()) {
            return new ArrayIterator(value);
        }
        return null;
    }

    private static final class Scope {
        private final Object model;
        private final Scope parent;
        private final Loop loop;

        private Scope(Object model, Scope parent, Loop loop) {
            this.model = model;
            this.parent = parent;
            this.loop = loop;
        }
    }

    private static final class Loop {
        private final Object key;
        private final int index;
        private final boolean last;

        private Loop(Object key, int index, boolean last) {
            this.key = key;
            this.index = index;
            this.last = last;
        }
    }

    private static final class ArrayIterator implements Iterator<Object> {
        private final Object array;
        private final int length;
        private int index;

        private ArrayIterator(Object array) {
            this.array = array;
            this.length = Array.getLength(array);
        }

        @Override
        public boolean hasNext() {
            return index < length;
        }

        @Override
        public Object next() {
            if (!hasNext()) {
                throw new NoSuchElementException();
            }
            return Array.get(array, index++);
        }
    }

    private static final class PathLookup implements ValueResolver.Lookup {
        private final Scope scope;
        private final String path;
        private final boolean explicit;
        private final ValueResolver resolver;

        private PathLookup(Scope scope, String path, boolean explicit, ValueResolver resolver) {
            this.scope = scope;
            this.path = path;
            this.explicit = explicit;
            this.resolver = resolver;
        }

        @Override
        public String path() {
            return path;
        }

        @Override
        public List<?> scopes() {
            List<Object> models = new ArrayList<>();
            for (Scope current = scope; current != null; current = current.parent) {
                models.add(current.model);
            }
            return Collections.unmodifiableList(models);
        }

        @Override
        public Resolution resolveProperties() {
            String[] components = path.split("\\.", -1);
            for (Scope current = scope; current != null; current = current.parent) {
                Resolution resolution = property(current.model, components[0]);
                if (resolution.found()) {
                    for (int i = 1; i < components.length && resolution.value() != null; i++) {
                        resolution = property(resolution.value(), components[i]);
                    }
                    return resolution;
                }
                if (explicit) {
                    break;
                }
            }
            return Resolution.missing();
        }

        private Resolution property(Object model, String name) {
            if (model == null) {
                return Resolution.missing();
            }
            Resolution resolution = resolver.resolveProperty(model, name);
            if (!resolution.found() && model instanceof Map) {
                Map<?, ?> map = (Map<?, ?>) model;
                if (map.containsKey(name)) {
                    return Resolution.found(map.get(name));
                }
            }
            return resolution;
        }
    }
}
