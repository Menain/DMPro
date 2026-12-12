/*
 * Copyright 2026 杭州城北
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * http://apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package com.clougence.clouddm.console.web.component.patrol;

import java.time.DayOfWeek;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.temporal.TemporalAdjusters;
import java.util.Date;

/**
 * Weekly automatic patrol schedule shared by the PRE↔PROD and PROD↔POC patrols.
 * <p>
 * Auto patrol starts every Sunday at 22:00 local time. PRE↔PROD runs first; PROD↔POC waits
 * until the weekly PRE↔PROD run is no longer RUNNING (or is disabled), then starts.
 */
public final class PatrolSchedule {

    public static final DayOfWeek DAY_OF_WEEK = DayOfWeek.SUNDAY;
    public static final int         START_HOUR  = 22;

    private PatrolSchedule(){
    }

    /** The most recent scheduled start at or before {@code now}. */
    public static LocalDateTime cycleStart(LocalDateTime now) {
        return now.toLocalDate().with(TemporalAdjusters.previousOrSame(DAY_OF_WEEK)).atTime(START_HOUR, 0);
    }

    /** PRE↔PROD triggers only inside the scheduled hour, once per week. */
    public static boolean inStartWindow(LocalDateTime now) {
        return now.getDayOfWeek() == DAY_OF_WEEK && now.getHour() == START_HOUR;
    }

    /** PROD↔POC follows the PRE↔PROD run and may catch up later in the same weekly cycle. */
    public static boolean atOrAfterCycleStart(LocalDateTime now) {
        return !now.isBefore(cycleStart(now));
    }

    /**
     * Scheduled Sunday night through Monday early morning. Used by PROD↔POC as the fallback
     * window when PRE↔PROD is disabled or its weekly run never starts.
     */
    public static boolean withinNightWindow(LocalDateTime now) {
        LocalDateTime start = cycleStart(now);
        return !now.isBefore(start) && now.isBefore(start.plusHours(8));
    }

    /** Whether {@code gmtCreate} belongs to the current weekly cycle. */
    public static boolean startedThisCycle(Date gmtCreate, LocalDateTime now) {
        if (gmtCreate == null) {
            return false;
        }
        LocalDateTime created = gmtCreate.toInstant().atZone(ZoneId.systemDefault()).toLocalDateTime();
        return !created.isBefore(cycleStart(now));
    }
}