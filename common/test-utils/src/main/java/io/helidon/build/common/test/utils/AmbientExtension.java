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
package io.helidon.build.common.test.utils;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

import io.helidon.build.common.Ambient;
import io.helidon.build.common.PrintStreams;
import io.helidon.build.common.ansi.AnsiState;
import io.helidon.build.common.console.Console;
import io.helidon.build.common.console.ConsoleRecorder;
import io.helidon.build.common.logging.Logger;
import io.helidon.build.common.logging.Logger.Level;
import io.helidon.build.common.logging.LoggerRecorder;

import org.junit.jupiter.api.extension.ExtensionContext;
import org.junit.jupiter.api.extension.ExtensionContext.Namespace;
import org.junit.jupiter.api.extension.InvocationInterceptor;
import org.junit.jupiter.api.extension.ParameterContext;
import org.junit.jupiter.api.extension.ParameterResolver;
import org.junit.jupiter.api.extension.ReflectiveInvocationContext;

/**
 * Bind a recording console, a recording logger, and an isolated ANSI state for each test invocation.
 * JUnit uses the public no-argument constructor for {@link org.junit.jupiter.api.extension.ExtendWith} registration.
 */
public class AmbientExtension implements InvocationInterceptor, ParameterResolver {
    private static final Namespace NAMESPACE = Namespace.create(AmbientExtension.class);

    @Override
    public ExtensionContextScope getTestInstantiationExtensionContextScope(ExtensionContext rootContext) {
        return ExtensionContextScope.TEST_METHOD;
    }

    @Override
    public void interceptBeforeAllMethod(Invocation<Void> invocation,
                                         ReflectiveInvocationContext<Method> invocationContext,
                                         ExtensionContext extensionContext) throws Throwable {
        Ambient.runWith(Ambient.of(classAnsiState(extensionContext)), invocation::proceed);
    }

    @Override
    public void interceptTestMethod(Invocation<Void> invocation,
                                    ReflectiveInvocationContext<Method> invocationContext,
                                    ExtensionContext extensionContext) throws Throwable {
        intercept(invocation, extensionContext);
    }

    @Override
    public void interceptTestTemplateMethod(Invocation<Void> invocation,
                                            ReflectiveInvocationContext<Method> invocationContext,
                                            ExtensionContext extensionContext) throws Throwable {
        intercept(invocation, extensionContext);
    }

    @Override
    public boolean supportsParameter(ParameterContext parameterContext, ExtensionContext extensionContext) {
        Class<?> type = parameterContext.getParameter().getType();
        return type == ConsoleRecorder.class || type == LoggerRecorder.class || type == Bindings.class;
    }

    @Override
    public Object resolveParameter(ParameterContext parameterContext, ExtensionContext extensionContext) {
        Recording recording = recording(extensionContext);
        Class<?> type = parameterContext.getParameter().getType();
        if (type == Bindings.class) {
            return recording.bindings;
        }
        return type == ConsoleRecorder.class ? recording.console : recording.logger;
    }

    private static void intercept(Invocation<Void> invocation, ExtensionContext context) throws Throwable {
        Recording recording = recording(context);
        List<Object> values = new ArrayList<>(List.of(recording.console, recording.logger, classAnsiState(context).copy()));
        values.addAll(recording.bindings.values);
        Ambient.runWith(Ambient.of(values.toArray()), invocation::proceed);
    }

    private static AnsiState classAnsiState(ExtensionContext context) {
        while (context.getTestMethod().isPresent()) {
            context = context.getParent().orElseThrow();
        }
        return context.getStore(NAMESPACE).getOrComputeIfAbsent(context.getRequiredTestClass(),
                key -> AnsiState.create(),
                AnsiState.class);
    }

    private static Recording recording(ExtensionContext context) {
        return context.getStore(Namespace.create(AmbientExtension.class, context.getUniqueId()))
                .getOrComputeIfAbsent(Recording.class, key -> new Recording(), Recording.class);
    }

    /**
     * Additional values to bind for a test invocation. Accept this parameter in a
     * {@code @BeforeEach} method to register values before the test runs.
     */
    public static final class Bindings {
        private final List<Object> values = new ArrayList<>();

        private Bindings() {
        }

        /**
         * Registers a value for the test invocation.
         *
         * @param value The value to bind.
         */
        public void add(Object value) {
            values.add(Objects.requireNonNull(value));
        }
    }

    private static final class Recording {
        private final ConsoleRecorder console = ConsoleRecorder.create(Console.current());
        private final LoggerRecorder logger;
        private final Bindings bindings = new Bindings();

        private Recording() {
            Logger.Formatter formatter = Logger.Formatter.global();
            Console.Output out = console.out();
            Console.Output err = console.err();
            Logger delegate = Logger.create(PrintStreams.delegate(out::print, out::flush),
                    PrintStreams.delegate(err::print, err::flush),
                    Level.DEBUG,
                    formatter);
            logger = LoggerRecorder.create(delegate, formatter, Level.DEBUG);
        }
    }
}
