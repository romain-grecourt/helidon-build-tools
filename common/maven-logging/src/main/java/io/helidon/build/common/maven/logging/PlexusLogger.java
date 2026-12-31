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
package io.helidon.build.common.maven.logging;

import java.util.Objects;
import java.util.regex.Pattern;

import io.helidon.build.common.ansi.Ansi;
import io.helidon.build.common.logging.DefaultLogger;
import io.helidon.build.common.logging.Logger;

/**
 * {@link Logger} adapter for {@link org.codehaus.plexus.logging.Logger}.
 */
final class PlexusLogger extends DefaultLogger {

    private final org.codehaus.plexus.logging.Logger logger;

    /**
     * Create a new instance.
     *
     * @param logger logger
     */
    PlexusLogger(org.codehaus.plexus.logging.Logger logger) {
        super(new WriterImpl(logger), formatter(Ansi.current()));
        this.logger = logger;
    }

    @Override
    public Level level() {
        return level(logger);
    }

    @Override
    public Logger level(Level level) {
        Objects.requireNonNull(level, "level is null");
        switch (level) {
            case DEBUG:
            case VERBOSE:
                logger.setThreshold(org.codehaus.plexus.logging.Logger.LEVEL_DEBUG);
                break;
            case INFO:
                logger.setThreshold(org.codehaus.plexus.logging.Logger.LEVEL_INFO);
                break;
            case WARN:
                logger.setThreshold(org.codehaus.plexus.logging.Logger.LEVEL_WARN);
                break;
            case ERROR:
                logger.setThreshold(org.codehaus.plexus.logging.Logger.LEVEL_ERROR);
                break;
            default:
                throw new IllegalArgumentException("Unsupported level: " + level);
        }
        return this;
    }

    private static Formatter formatter(Ansi ansi) {
        return (level, thrown, message, args) -> ansi.render(message);
    }

    private static Level level(org.codehaus.plexus.logging.Logger logger) {
        if (logger.isDebugEnabled()) {
            return Level.DEBUG;
        } else if (logger.isInfoEnabled()) {
            return Level.INFO;
        } else if (logger.isWarnEnabled()) {
            return Level.WARN;
        }
        return Level.ERROR;
    }

    private static final class WriterImpl implements Writer {
        private static final Pattern LINE_BREAK = Pattern.compile("\\R");

        private final org.codehaus.plexus.logging.Logger logger;

        WriterImpl(org.codehaus.plexus.logging.Logger logger) {
            this.logger = Objects.requireNonNull(logger, "logger is null");
        }

        @Override
        public void write(Logger.Level level, Throwable thrown, String message) {
            if (thrown != null) {
                writeMessage(level, thrown, message);
                return;
            }
            for (String line : LINE_BREAK.split(message, -1)) {
                writeMessage(level, null, line);
            }
        }

        void writeMessage(Logger.Level level, Throwable thrown, String message) {
            switch (level) {
                case DEBUG:
                case VERBOSE:
                    if (thrown == null) {
                        logger.debug(message);
                    } else {
                        logger.debug(message, thrown);
                    }
                    break;
                case INFO:
                    if (thrown == null) {
                        logger.info(message);
                    } else {
                        logger.info(message, thrown);
                    }
                    break;
                case WARN:
                    if (thrown == null) {
                        logger.warn(message);
                    } else {
                        logger.warn(message, thrown);
                    }
                    break;
                case ERROR:
                    if (thrown == null) {
                        logger.error(message);
                    } else {
                        logger.error(message, thrown);
                    }
                    break;
                default:
                    throw new Error();
            }
        }
    }
}
