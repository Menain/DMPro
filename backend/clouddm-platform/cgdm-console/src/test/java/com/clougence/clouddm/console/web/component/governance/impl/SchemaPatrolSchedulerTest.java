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
package com.clougence.clouddm.console.web.component.governance.impl;

import static org.junit.Assert.*;
import static org.mockito.Mockito.*;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Date;

import org.junit.Before;
import org.junit.Test;
import org.springframework.test.util.ReflectionTestUtils;

import com.clougence.clouddm.console.web.component.governance.SchemaPatrolService;
import com.clougence.clouddm.platform.dal.access.GovSchemaPatrolDal;
import com.clougence.clouddm.platform.dal.access.SystemDal;
import com.clougence.clouddm.platform.dal.mapper.govpatrol.DmGovSchemaPatrolRunMapper;
import com.clougence.clouddm.platform.dal.model.govpatrol.DmGovSchemaPatrolRunDO;

/**
 * Unit tests for SchemaPatrolScheduler (sub-task C, layer: tick lifecycle).
 * <p>
 * Pins: weekly Sunday 22:00 window, disabled / RUNNING / already-ran-this-week gates,
 * all-pass starts AUTO run, exception never escapes.
 */
public class SchemaPatrolSchedulerTest {

    /** 2026-12-06 is a Sunday; 22:05 is inside the scheduled hour. */
    private static final LocalDateTime SUNDAY_2205 = LocalDateTime.of(2026, 12, 6, 22, 5);

    private SchemaPatrolScheduler        scheduler;
    private SchemaPatrolService          patrolService;
    private GovSchemaPatrolDal           patrolDal;
    private DmGovSchemaPatrolRunMapper   runMapper;
    private SystemDal                    systemDal;

    @Before
    public void setUp() {
        scheduler = new SchemaPatrolScheduler();
        patrolService = mock(SchemaPatrolService.class);
        patrolDal = mock(GovSchemaPatrolDal.class);
        runMapper = mock(DmGovSchemaPatrolRunMapper.class);
        systemDal = mock(SystemDal.class);

        when(patrolDal.runMapper()).thenReturn(runMapper);

        ReflectionTestUtils.setField(scheduler, "patrolService", patrolService);
        ReflectionTestUtils.setField(scheduler, "patrolDal", patrolDal);
        ReflectionTestUtils.setField(scheduler, "systemDal", systemDal);
    }

    @Test
    public void tick_outsideSundayWindow_doesNotStartRun() {
        scheduler.tickAt(LocalDateTime.of(2026, 12, 6, 21, 30));

        verify(patrolService, never()).startRun(any(), any(), any());
    }

    @Test
    public void tick_disabled_doesNotStartRun() {
        when(systemDal.fetchSystemConf(eq("govSchemaPatrolEnabled"), eq(Boolean.class), any()))
            .thenReturn(false);

        scheduler.tickAt(SUNDAY_2205);

        verify(runMapper, never()).queryRunning();
        verify(patrolService, never()).startRun(any(), any(), any());
    }

    @Test
    public void tick_runningExists_doesNotStartRun() {
        when(systemDal.fetchSystemConf(eq("govSchemaPatrolEnabled"), eq(Boolean.class), any()))
            .thenReturn(true);
        DmGovSchemaPatrolRunDO running = new DmGovSchemaPatrolRunDO();
        running.setId(1L);
        running.setStatus("RUNNING");
        when(runMapper.queryRunning()).thenReturn(running);

        scheduler.tickAt(SUNDAY_2205);

        verify(runMapper, never()).queryLatestAuto();
        verify(patrolService, never()).startRun(any(), any(), any());
    }

    @Test
    public void tick_alreadyRanThisWeek_doesNotStartRun() {
        when(systemDal.fetchSystemConf(eq("govSchemaPatrolEnabled"), eq(Boolean.class), any()))
            .thenReturn(true);
        when(runMapper.queryRunning()).thenReturn(null);

        DmGovSchemaPatrolRunDO lastAuto = new DmGovSchemaPatrolRunDO();
        lastAuto.setId(1L);
        lastAuto.setGmtCreate(toDate(SUNDAY_2205));
        when(runMapper.queryLatestAuto()).thenReturn(lastAuto);

        scheduler.tickAt(SUNDAY_2205.plusMinutes(10));

        verify(patrolService, never()).startRun(any(), any(), any());
    }

    @Test
    public void tick_noAutoRunThisWeek_startsRun() {
        when(systemDal.fetchSystemConf(eq("govSchemaPatrolEnabled"), eq(Boolean.class), any()))
            .thenReturn(true);
        when(runMapper.queryRunning()).thenReturn(null);
        when(runMapper.queryLatestAuto()).thenReturn(null);
        when(patrolService.startRun(eq("AUTO"), eq("SYSTEM"), isNull()))
            .thenReturn(42L);

        scheduler.tickAt(SUNDAY_2205);

        verify(patrolService).startRun("AUTO", "SYSTEM", null);
    }

    @Test
    public void tick_lastAutoFromPreviousWeek_startsRun() {
        when(systemDal.fetchSystemConf(eq("govSchemaPatrolEnabled"), eq(Boolean.class), any()))
            .thenReturn(true);
        when(runMapper.queryRunning()).thenReturn(null);

        DmGovSchemaPatrolRunDO lastAuto = new DmGovSchemaPatrolRunDO();
        lastAuto.setId(1L);
        lastAuto.setGmtCreate(toDate(SUNDAY_2205.minusDays(7)));
        when(runMapper.queryLatestAuto()).thenReturn(lastAuto);
        when(patrolService.startRun(eq("AUTO"), eq("SYSTEM"), isNull()))
            .thenReturn(43L);

        scheduler.tickAt(SUNDAY_2205);

        verify(patrolService).startRun("AUTO", "SYSTEM", null);
    }

    @Test
    public void tick_exceptionDoesNotPropagate() {
        // fetchSystemConf throws — fetchConfig catches and returns default (true),
        // so the tick continues but other mocks return defaults (null = no RUNNING,
        // null = no lastAuto). The key pin: exception does not escape tickAt().
        when(systemDal.fetchSystemConf(eq("govSchemaPatrolEnabled"), eq(Boolean.class), any()))
            .thenThrow(new RuntimeException("config read error"));
        when(runMapper.queryRunning()).thenReturn(null);
        when(runMapper.queryLatestAuto()).thenReturn(null);

        scheduler.tickAt(SUNDAY_2205);
    }

    @Test
    public void tick_startRunReturnsNegative_doesNotThrow() {
        when(systemDal.fetchSystemConf(eq("govSchemaPatrolEnabled"), eq(Boolean.class), any()))
            .thenReturn(true);
        when(runMapper.queryRunning()).thenReturn(null);
        when(runMapper.queryLatestAuto()).thenReturn(null);
        when(patrolService.startRun(eq("AUTO"), eq("SYSTEM"), isNull()))
            .thenReturn(-1L);

        scheduler.tickAt(SUNDAY_2205);
    }

    private static Date toDate(LocalDateTime time) {
        return Date.from(time.atZone(ZoneId.systemDefault()).toInstant());
    }
}