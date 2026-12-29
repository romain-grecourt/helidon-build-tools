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
import java.io.Writer;
import java.util.List;

interface TemplatePart {
    void write(RenderContext context, Writer writer) throws IOException;

    enum BlockKind {
        SECTION,
        INVERTED,
        IF,
        UNLESS,
        EACH
    }

    final class Text implements TemplatePart {
        private final String text;

        Text(String text) {
            this.text = text;
        }

        @Override
        public void write(RenderContext context, Writer writer) throws IOException {
            writer.write(text);
        }
    }

    final class Value implements TemplatePart {
        private final String name;
        private final List<String> arguments;
        private final boolean escape;

        Value(String name, List<String> arguments, boolean escape) {
            this.name = name;
            this.arguments = arguments;
            this.escape = escape;
        }

        @Override
        public void write(RenderContext context, Writer writer) throws IOException {
            context.interpolate(name, arguments, escape, writer);
        }
    }

    final class Partial implements TemplatePart {
        private final String name;
        private final String argument;
        private final String indent;

        Partial(String name, String argument, String indent) {
            this.name = name;
            this.argument = argument;
            this.indent = indent;
        }

        @Override
        public void write(RenderContext context, Writer writer) throws IOException {
            context.partial(name, argument, indent, writer);
        }
    }

    final class Block implements TemplatePart {
        private final BlockKind kind;
        private final String argument;
        private final List<TemplatePart> body;
        private final List<TemplatePart> inverse;

        Block(BlockKind kind, String argument, List<TemplatePart> body, List<TemplatePart> inverse) {
            this.kind = kind;
            this.argument = argument;
            this.body = body;
            this.inverse = inverse;
        }

        @Override
        public void write(RenderContext context, Writer writer) throws IOException {
            switch (kind) {
                case SECTION:
                    context.section(argument, body, inverse, writer);
                    break;
                case INVERTED:
                    context.render(RenderContext.truthy(context.resolve(argument), false) ? inverse : body, writer);
                    break;
                case IF:
                case UNLESS:
                    boolean test = RenderContext.truthy(context.argument(argument), true);
                    context.render(test ^ (kind == BlockKind.UNLESS) ? body : inverse, writer);
                    break;
                case EACH:
                    context.each(context.argument(argument), body, inverse, writer);
                    break;
                default:
                    throw new IllegalStateException("Unexpected block kind " + kind);
            }
        }
    }
}
