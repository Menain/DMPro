/*
 * Copyright 2026 杭州开云集致科技有限公司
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
package com.clougence.clouddm.console.web.component.execute.impl;

import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Set;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

import org.springframework.stereotype.Service;

import com.clougence.clouddm.api.common.boot.UnifiedPostConstruct;
import com.clougence.clouddm.console.web.component.config.ConsoleConfig;
import com.clougence.clouddm.console.web.component.execute.AutoExecService;
import com.clougence.clouddm.console.web.component.execute.unit.SqlExecutionStateService;
import com.clougence.clouddm.platform.dal.model.execution.DmExecAutoJobDO;
import com.clougence.clouddm.console.web.global.notify.DmWorkerRegisterNotify;
import com.clougence.clouddm.platform.dal.access.ExecutionDal;
import com.clougence.utils.ExceptionUtils;
import com.clougence.utils.ThreadUtils;

import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@Service
public class AutoExecScheduleService implements UnifiedPostConstruct, DmWorkerRegisterNotify {

    @Resource
    private ExecutionDal                executionDal;
    @Resource
    private ConsoleConfig               config;
    @Resource
    private AutoExecService             autoExecService;
    @Resource
    private SqlExecutionStateService     sqlExecutionStateService;

    private ThreadPoolExecutor          threadPoolExecutor;
    private ScheduledThreadPoolExecutor scheduledThreadPoolExecutor;
    private Set<Long>                   taskInQueueSet;
    private final AtomicBoolean         inited = new AtomicBoolean();

    @Override
    public void init() {
        if (!inited.compareAndSet(false, true)) {
            return;
        }

        LinkedBlockingQueue<Runnable> queue = new LinkedBlockingQueue<>(this.config.getAsyncTaskQueueSize());
        ThreadFactory threadFactory = ThreadUtils.daemonThreadFactory(this.getClass().getClassLoader(), "AutoExec-job-%s");
        // if queue is full, ignore the latest additions
        this.threadPoolExecutor = new ThreadPoolExecutor(10, 10, 1, TimeUnit.MINUTES, queue, threadFactory, new ThreadPoolExecutor.AbortPolicy());

        this.taskInQueueSet = Collections.newSetFromMap(new ConcurrentHashMap<>());
        this.scheduledThreadPoolExecutor = new ScheduledThreadPoolExecutor(2, threadFactory);
        this.scheduledThreadPoolExecutor.scheduleWithFixedDelay(this::scanPendingJob, 5, 5, TimeUnit.SECONDS);
        this.scheduledThreadPoolExecutor.scheduleWithFixedDelay(this::updateOverOutJob, 0, 1, TimeUnit.MINUTES);
        log.info("TicketTaskScheduleServiceImpl started");
    }

    @Override
    public void stop() {

    }

    private void updateOverOutJob() {
        try {
            Date date = new Date(new Date().getTime() - 5 * 60 * 1000);
            this.executionDal.autoJobMapper().updateOverOutJob(date);
            for (DmExecAutoJobDO job : this.executionDal.autoJobMapper().queryStalledUnitJobs(date)) {
                this.sqlExecutionStateService.markLostAttempt(job.getId(), "Worker result heartbeat unavailable");
                this.executionDal.autoJobMapper().pauseJobIfActive(job.getId());
            }
        } catch (Exception e) {
            log.error("updateOverOutJob failed, msg:" + ExceptionUtils.getRootCauseMessage(e), e);
        }
    }

    private void scanPendingJob() {
        Date date = new Date();
        date = new Date(date.getTime() - 5 * 1000);

        try {
            List<Long> doList = this.executionDal.autoJobMapper().listUnFinishJobIdList(date);

            // schedule task
            for (Long id : doList) {
                submitTask(id);
            }
        } catch (Exception e) {
            log.warn("scan and submit failed,msg:" + ExceptionUtils.getRootCauseMessage(e), e);
        }
    }

    private void submitTask(Long id) {
        try {
            // is running or on queue， avoid repeat ticket task
            if (!this.taskInQueueSet.add(id)) {
                return;
            }
            threadPoolExecutor.execute(() -> {
                try {
                    autoExecService.dispatchJob(id);
                } catch (RuntimeException e) {
                    // dispatchJob has already recorded the failure on job/plan; without this log the
                    // thread pool would swallow the rethrow and leave the console side silent.
                    log.error("dispatch auto exec job failed, jobId: " + id + ", msg:" + ExceptionUtils.getRootCauseMessage(e), e);
                } finally {
                    this.taskInQueueSet.remove(id);
                }
            });
        } catch (RejectedExecutionException e) {
            // queue full
            log.warn("reject job id:" + id + ", msg:" + ExceptionUtils.getRootCauseMessage(e));
            this.taskInQueueSet.remove(id);
        }
    }

    @Override
    // Each state-service transaction must finish before updating the job row: callbacks lock job before plan.
    public void notifyRegister(String wsn) {
        // Registration is not proof that a previously dispatched SQL did not execute.
        // Preserve its active attempt until the recovery path proves executor quiescence.
        for (DmExecAutoJobDO job : this.executionDal.autoJobMapper().queryUnitJobsByWorker(wsn)) {
            this.sqlExecutionStateService.markLostAttempt(job.getId(), "Worker registered with unresolved SQL attempt");
            this.executionDal.autoJobMapper().pauseJobIfActive(job.getId());
        }
        this.executionDal.autoJobMapper().updateWorkerErrorJob(wsn);
        this.executionDal.autoJobMapper().updateWorkerWaitExecuteJob(wsn);
    }
}
