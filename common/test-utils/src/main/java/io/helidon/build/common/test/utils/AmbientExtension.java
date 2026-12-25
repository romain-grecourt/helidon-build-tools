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
        return type == ConsoleRecorder.class || type == LoggerRecorder.class;
    }

    @Override
    public Object resolveParameter(ParameterContext parameterContext, ExtensionContext extensionContext) {
        Recording recording = recording(extensionContext);
        return parameterContext.getParameter().getType() == ConsoleRecorder.class ? recording.console : recording.logger;
    }

    private static void intercept(Invocation<Void> invocation, ExtensionContext context) throws Throwable {
        Recording recording = recording(context);
        Ambient.runWith(Ambient.of(recording.console, recording.logger, classAnsiState(context).copy()), invocation::proceed);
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

    private static final class Recording {
        private final ConsoleRecorder console = ConsoleRecorder.create(Console.current());
        private final LoggerRecorder logger;

        private Recording() {
            Logger.Formatter formatter = Logger.Formatter.global();
            Logger delegate = Logger.create(PrintStreams.unchecked(console.out().destination()),
                                            PrintStreams.unchecked(console.err().destination()),
                                            Level.DEBUG,
                                            formatter);
            logger = LoggerRecorder.create(delegate, formatter, Level.DEBUG);
        }
    }
}
