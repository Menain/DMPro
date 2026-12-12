/*
 * Copyright 2026 杭州城北
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package com.clougence.clouddm.console.web.component.log;

import org.slf4j.Marker;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.turbo.TurboFilter;
import ch.qos.logback.core.spi.FilterReply;

/**
 * Keeps patrol threads' third-party INFO chatter out of the console / main log.
 * <p>
 * Patrol work (schema patrol / POC patrol) drives the shared datasource session and
 * resource managers, which log at INFO under their own logger names — those lines used
 * to flood stdout and {@code console.log} while every patrol log line was already
 * routed to the dedicated {@code patrol.log}. This filter drops only INFO (and lower)
 * from patrol executor threads; WARN/ERROR stay visible, and the patrol loggers
 * ({@code patrol-logger}) are never touched.
 * <p>
 * Referenced from the packaged logback.xml files as:
 * {@code <turboFilter class="com.clougence.clouddm.console.web.component.log.PatrolLogQuietFilter"/>}
 * and also registered from code by {@link PatrolLogQuietFilterRegistrar}, because deployed
 * installations keep a persisted {@code conf/logback.xml} that upgrades do not replace.
 */
public class PatrolLogQuietFilter extends TurboFilter {

    static final String   PATROL_LOGGER = "patrol-logger";

    static final String[] PATROL_THREAD_PREFIXES = { "SchemaPatrol-exec-", "SchemaPatrolTick-", "PocPatrol-",
                                                     "PocPatrolTick-" };

    @Override
    public FilterReply decide(Marker marker, Logger logger, Level level, String format, Object[] params, Throwable t) {
        if (shouldSuppress(Thread.currentThread().getName(), logger.getName(), level)) {
            return FilterReply.DENY;
        }
        return FilterReply.NEUTRAL;
    }

    static boolean shouldSuppress(String threadName, String loggerName, Level level) {
        if (PATROL_LOGGER.equals(loggerName)) {
            return false;
        }
        if (level == null || level.isGreaterOrEqual(Level.WARN)) {
            return false;
        }
        if (threadName == null) {
            return false;
        }
        for (String prefix : PATROL_THREAD_PREFIXES) {
            if (threadName.startsWith(prefix)) {
                return true;
            }
        }
        return false;
    }
}