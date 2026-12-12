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

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.LoggerContext;

/**
 * Patrol executor threads already write to patrol.log; only their third-party INFO
 * chatter is dropped. WARN/ERROR and every non-patrol thread stay untouched.
 */
public class PatrolLogQuietFilterTest {

    private static final String DS_MANAGER = "com.clougence.clouddm.console.web.component.resource.ds.AbstractDsResourceManager";

    @Test
    public void suppressesInfoFromSchemaPatrolThreads() {
        assertTrue(PatrolLogQuietFilter.shouldSuppress("SchemaPatrol-exec-1", DS_MANAGER, Level.INFO));
        assertTrue(PatrolLogQuietFilter.shouldSuppress("SchemaPatrolTick-1", DS_MANAGER, Level.DEBUG));
    }

    @Test
    public void suppressesInfoFromPocPatrolThreads() {
        assertTrue(PatrolLogQuietFilter.shouldSuppress("PocPatrol-1", DS_MANAGER, Level.INFO));
        assertTrue(PatrolLogQuietFilter.shouldSuppress("PocPatrolTick-1", DS_MANAGER, Level.INFO));
    }

    @Test
    public void keepsPatrolLoggerLines() {
        assertFalse(PatrolLogQuietFilter.shouldSuppress("SchemaPatrol-exec-1", "patrol-logger", Level.INFO));
    }

    @Test
    public void keepsWarnAndErrorOnPatrolThreads() {
        assertFalse(PatrolLogQuietFilter.shouldSuppress("SchemaPatrol-exec-1", DS_MANAGER, Level.WARN));
        assertFalse(PatrolLogQuietFilter.shouldSuppress("SchemaPatrol-exec-1", DS_MANAGER, Level.ERROR));
    }

    @Test
    public void keepsNonPatrolThreads() {
        assertFalse(PatrolLogQuietFilter.shouldSuppress("http-nio-8222-exec-3", DS_MANAGER, Level.INFO));
        assertFalse(PatrolLogQuietFilter.shouldSuppress(null, DS_MANAGER, Level.INFO));
    }

    @Test
    public void registrarAddsFilterOnce() {
        LoggerContext context = new LoggerContext();

        PatrolLogQuietFilterRegistrar.ensureRegistered(context);
        PatrolLogQuietFilterRegistrar.ensureRegistered(context);

        assertEquals(1, context.getTurboFilterList().size());
        assertTrue(context.getTurboFilterList().get(0) instanceof PatrolLogQuietFilter);
    }

    @Test
    public void registrarDoesNotDuplicateXmlRegisteredFilter() {
        LoggerContext context = new LoggerContext();
        context.addTurboFilter(new PatrolLogQuietFilter());

        PatrolLogQuietFilterRegistrar.ensureRegistered(context);

        assertEquals(1, context.getTurboFilterList().size());
    }
}