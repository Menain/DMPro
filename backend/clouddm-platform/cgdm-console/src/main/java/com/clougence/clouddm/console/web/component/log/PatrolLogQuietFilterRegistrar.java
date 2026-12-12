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

import org.slf4j.ILoggerFactory;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.classic.turbo.TurboFilter;
import jakarta.annotation.PostConstruct;

/**
 * Registers {@link PatrolLogQuietFilter} on the running logback context.
 * <p>
 * Deployed installations keep a persisted {@code conf/logback.xml} that is not overwritten
 * on upgrade, so a new {@code <turboFilter>} entry in the packaged config never reaches
 * existing deployments and patrol threads keep flooding the docker console. Registering the
 * filter from code makes the suppression effective regardless of the on-disk logback config;
 * the XML entry stays for contexts started before Spring.
 */
@Component
public class PatrolLogQuietFilterRegistrar {

    @PostConstruct
    public void register() {
        ILoggerFactory factory = LoggerFactory.getILoggerFactory();
        if (factory instanceof LoggerContext context) {
            ensureRegistered(context);
        }
    }

    static void ensureRegistered(LoggerContext context) {
        for (TurboFilter filter : context.getTurboFilterList()) {
            if (filter instanceof PatrolLogQuietFilter) {
                return;
            }
        }
        context.addTurboFilter(new PatrolLogQuietFilter());
    }
}