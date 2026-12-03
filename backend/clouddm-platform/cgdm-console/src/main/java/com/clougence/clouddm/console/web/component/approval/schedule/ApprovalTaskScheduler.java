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
package com.clougence.clouddm.console.web.component.approval.schedule;

import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

import org.springframework.context.ApplicationContext;
import org.springframework.stereotype.Service;

import com.clougence.clouddm.console.web.component.approval.ApprovalFlowService;
import com.clougence.clouddm.console.web.component.approval.impl.ApprovalProviderServiceImpl;
import com.clougence.clouddm.console.web.global.i18n.DmI18nUtils;
import com.clougence.clouddm.console.web.global.i18n.I18nRdpMsgKeys;
import com.clougence.clouddm.console.web.service.datasource.DmDsWebService;
import com.clougence.clouddm.platform.dal.access.ApprovalDal;
import com.clougence.clouddm.platform.dal.model.LifeCycleState;
import com.clougence.clouddm.platform.dal.model.approval.ApprovalBiz;
import com.clougence.clouddm.platform.dal.model.approval.ApprovalStatus;
import com.clougence.clouddm.platform.dal.model.approval.ApprovalType;
import com.clougence.clouddm.platform.dal.model.approval.DmApprovalDO;
import com.clougence.clouddm.platform.dal.model.datasource.DmDsDO;
import com.clougence.clouddm.sdk.model.exception.ThirdPartyApiErrorType;
import com.clougence.clouddm.sdk.model.exception.ThirdPartyApiException;
import com.clougence.utils.ExceptionUtils;
import com.clougence.utils.ThreadUtils;

import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@Service
public class ApprovalTaskScheduler {
    private static final int            THREAD_COUNT_MULTIPLIER = 2;
    private static final int            QUEUE_SIZE_MULTIPLIER   = 3;
    /** DingTalk bridge outbound compensation sweep throttle (task 10-09, design §4): the finest
     *  backoff slot is 1 minute, so a 30s round granularity adds no meaningful delay while
     *  keeping the FAILED-row query off the 1s hot tick. */
    private static final long           OUTBOUND_SWEEP_INTERVAL_MS = 30_000L;

    @Resource
    private ApprovalDal                 approvalDal;
    @Resource
    private ApprovalFlowService         approvalFlowService;
    @Resource
    private ApprovalTaskProcessor       taskProcessor;
    @Resource
    private DmDsWebService              dsService;
    @Resource
    private ApprovalProviderServiceImpl approvalProviderServiceImpl;
    @Resource
    private ApplicationContext          applicationContext;

    ThreadPoolExecutor                  threadPoolExecutor;
    private Thread                      scheduleWorkThread;
    private Set<Long>                   taskInQueueSet;
    private Set<Long>                   controlTaskInQueueSet;
    /** last outbound-sweep round timestamp (throttle state, single dispatcher thread). */
    private volatile long               lastOutboundSweepAt;
    /** one-round-at-a-time guard of the outbound sweep on the worker pool (concurrency state,
     *  not a data cache — taskInQueueSet precedent). */
    private final AtomicBoolean         outboundSweepInFlight = new AtomicBoolean(false);

    public void start() {
        int threadCount = Runtime.getRuntime().availableProcessors() * THREAD_COUNT_MULTIPLIER;
        this.threadPoolExecutor = createExecutor(threadCount);
        ClassLoader classLoader = this.applicationContext.getClassLoader();
        this.taskInQueueSet = Collections.newSetFromMap(new ConcurrentHashMap<>());
        this.controlTaskInQueueSet = Collections.newSetFromMap(new ConcurrentHashMap<>());
        this.scheduleWorkThread = ThreadUtils.daemonThread(classLoader, this::loopSchedule);
        this.scheduleWorkThread.setName("TicketTask-Dispatcher");
        this.scheduleWorkThread.start();
        log.info("TicketTaskScheduleServiceImpl started");
    }

    private void loopSchedule() {
        while (true) {
            try {
                doSchedule();
                if (Thread.currentThread().isInterrupted()) {
                    log.warn("[TicketTask] thread exit, (" + Thread.currentThread().getName() + ")");
                    return;
                }
                ThreadUtils.safeSleep(1000);
            } catch (Throwable e) {
                log.error("[TicketTask] error " + e.getMessage(), e);
            }
        }
    }

    private void doSchedule() {
        // This poll only submits bounded work; no remote precheck runs on the dispatcher.
        try {
            applicationContext.getBean(com.clougence.clouddm.console.web.service.govticket.GovSubmissionService.class).poll();
        } catch (RuntimeException e) {
            log.error("Governance submission polling failed", e);
        }
        // DingTalk bridge outbound compensation sweep (task 10-09, design §4): throttled duty on
        // this existing tick — runs BEFORE the empty-ticket-list early return so outbound retries
        // are independent of ticket traffic; never throws into the dispatch loop. The round itself
        // executes on the worker pool, NEVER inline here (see submitOutboundSweep).
        long now = System.currentTimeMillis();
        if (now - this.lastOutboundSweepAt >= OUTBOUND_SWEEP_INTERVAL_MS) {
            this.lastOutboundSweepAt = now;
            submitOutboundSweep();
        }

        List<Long> ticketList = this.approvalDal.approvalMapper().listUnFinishTicketIdList();

        // there is nothing to do.
        if (ticketList.isEmpty()) {
            ThreadUtils.sleep(5, TimeUnit.SECONDS);
            return;
        }

        int submitted = 0;
        for (Long tickId : ticketList) {
            if (trySchedule(tickId)) {
                submitted++;
            }
        }
        if (submitted > 0) {
            // DEBUG: this fires on every sweep round (~5s) while any ticket is
            // in flight — routine heartbeat noise at INFO level.
            log.debug("[Rdp TicketTask] submitted " + submitted + " task.");
        }
    }

    /**
     * DingTalk bridge outbound sweep dispatch (task 10-09, design §4/§12 red line "outbound must
     * never hang the main chain"): the round runs on the EXISTING worker pool — NEVER inline on
     * this dispatcher thread. A round can carry up to SWEEP_BATCH_LIMIT bridge HTTP calls, and a
     * slow/down bridge (exactly when retries accrue) would otherwise stall the whole ticket
     * dispatch loop for minutes (PRE_INIT / approval instance creation / execution progress all
     * ride this single thread). The in-flight flag caps pool occupancy at ONE sweep round; a
     * rejected submission (full queue) or an in-flight round simply skips the window — the next
     * 30s tick retries. Kill switch off = the round is a single KV read (service-level gate).
     */
    private void submitOutboundSweep() {
        ThreadPoolExecutor executor = this.threadPoolExecutor;
        if (executor == null) {
            // defensive: pre-start()/legacy test wiring — no pool exists to occupy
            this.taskProcessor.sweepOutboundRetry();
            return;
        }
        if (!this.outboundSweepInFlight.compareAndSet(false, true)) {
            return; // previous round still in flight (slow bridge) — skip this window
        }
        try {
            executor.execute(() -> {
                try {
                    this.taskProcessor.sweepOutboundRetry();
                } catch (Throwable t) {
                    // sweepOutboundRetry is never-throw by contract; belt-and-suspenders so the
                    // in-flight guard can never latch on a pool thread
                    log.warn("[DingBridge] outbound sweep round crashed", t);
                } finally {
                    this.outboundSweepInFlight.set(false);
                }
            });
        } catch (RejectedExecutionException e) {
            this.outboundSweepInFlight.set(false); // queue full — skip this round
        }
    }

    public boolean trySchedule(Long approvalId) {
        ThreadPoolExecutor executor = this.threadPoolExecutor;
        if (executor == null || this.taskInQueueSet == null) {
            return false;
        }
        try {
            // is running or on queue， avoid repeat ticket task
            if (!this.taskInQueueSet.add(approvalId)) {
                return false;
            }
            executor.submit(() -> {
                try {
                    this.approvalDal.approvalMapper().updateModified(approvalId);
                    runApproval(approvalId);
                } finally {
                    this.taskInQueueSet.remove(approvalId);
                }
            });
            return true;
        } catch (RejectedExecutionException e) {
            // queue full
            this.taskInQueueSet.remove(approvalId);
            return false;
        }
    }

    public boolean submitControlTask(Long approvalId, Runnable task) {
        ThreadPoolExecutor executor = this.threadPoolExecutor;
        if (executor == null || this.controlTaskInQueueSet == null) {
            return false;
        }
        if (!this.controlTaskInQueueSet.add(approvalId)) {
            return false;
        }
        try {
            executor.execute(() -> {
                try {
                    task.run();
                } finally {
                    this.controlTaskInQueueSet.remove(approvalId);
                }
            });
            return true;
        } catch (RejectedExecutionException e) {
            this.controlTaskInQueueSet.remove(approvalId);
            return false;
        }
    }

    private void submitTask(Runnable task) {
        ThreadPoolExecutor executor = this.threadPoolExecutor;
        if (executor == null) {
            return;
        }
        try {
            executor.execute(task);
        } catch (RejectedExecutionException e) {
            // The PRE_INIT activity remains INIT and is submitted again by the next scheduler scan.
        }
    }

    private ThreadPoolExecutor createExecutor(int threadCount) {
        LinkedBlockingQueue<Runnable> queue = new LinkedBlockingQueue<>(threadCount * QUEUE_SIZE_MULTIPLIER);
        ThreadFactory threadFactory = ThreadUtils.daemonThreadFactory(this.getClass().getClassLoader(), "Ticket-task-%s");
        return new ThreadPoolExecutor(threadCount, threadCount, 1, TimeUnit.MINUTES, queue, threadFactory, new ThreadPoolExecutor.AbortPolicy());
    }

    private void runApproval(Long approvalId) {
        DmApprovalDO approvalDO = this.approvalDal.approvalMapper().queryById(approvalId);
        String puid = approvalDO.getPrimaryUid();
        DmApprovalDO afterCheck = this.approvalCheck(approvalDO, puid);
        if (afterCheck == null) {
            //            this.finishTask(FINISH_MSG);
            return;
        }

        this.approvalDal.approvalMapper().updateModified(afterCheck.getId());

        switch (afterCheck.getTicketStatus()) {
            case PRE_INIT_WAIT: {
                try {
                    if (this.taskProcessor.preparePreInit(afterCheck.getId())) {
                        DmApprovalDO ado = this.approvalDal.approvalMapper().queryById(afterCheck.getId());
                        this.taskProcessor.submitPreInitChildren(ado, this::submitTask);
                    }
                } catch (Exception e) {
                    Throwable rootException = ExceptionUtils.getRootCause(e);
                    log.error("processExplain failed msg:" + rootException.getMessage(), rootException);
                    String message = DmI18nUtils.getMessage(I18nRdpMsgKeys.TICKET_STATUS_EXPLAIN_FAILED_MESSAGE.name()) + rootException.getMessage();
                    this.approvalFlowService.failTicket(afterCheck.getId(), message, puid);
                }
                break;
            }
            case PRE_INIT_RUN: {
                try {
                    this.taskProcessor.submitPreInitChildren(afterCheck, this::submitTask);
                    this.taskProcessor.processPreInitRun(afterCheck.getId());
                } catch (Exception e) {
                    Throwable rootException = ExceptionUtils.getRootCause(e);
                    log.error("processExplain check failed msg:" + rootException.getMessage(), rootException);
                    String message = DmI18nUtils.getMessage(I18nRdpMsgKeys.TICKET_STATUS_EXPLAIN_FAILED_MESSAGE.name()) + rootException.getMessage();
                    this.approvalFlowService.failTicket(afterCheck.getId(), message, puid);
                }
                break;
            }
            case WAIT_APPROVAL: {
                try {
                    this.taskProcessor.processWaitApproval(afterCheck);
                } catch (ThirdPartyApiException e) {
                    if (e.getErrorType() == ThirdPartyApiErrorType.APPROVAL_TEMPLATE_NOT_EXISTS) {
                        this.approvalFlowService.failTicket(approvalId, DmI18nUtils.getMessage(e.getMessageKey(), e.getMessageArgs()), approvalDO.getPrimaryUid());
                        this.approvalDal.templateMapper().deleteByPrimaryUid(approvalDO.getPrimaryUid(), approvalDO.getApproType());
                    } else {
                        this.approvalFlowService.failTicket(approvalDO.getId(), DmI18nUtils.getMessage(e.getMessageKey(), e.getMessageArgs()), puid);
                    }
                    log.error(e.getMessage());
                } catch (Exception e) {
                    this.approvalFlowService
                        .failTicket(approvalDO.getId(), DmI18nUtils.getMessage(I18nRdpMsgKeys.TICKET_APPROVAL_NOT_SUPPORT.name(), approvalDO.getApproType().name()), puid);
                    log.error("processWaitApproval failed msg:" + e.getMessage(), e);
                }
                break;
            }
            case WAIT_EXEC: {
                try {
                    this.taskProcessor.processWaitExec(afterCheck);
                } catch (Exception e) {
                    log.error("processWaitApproval failed msg:" + e.getMessage(), e);
                }
                break;
            }
            case WAIT_CONFIRM: {
                try {
                    this.taskProcessor.processWaitConfirm(afterCheck);
                } catch (Exception e) {
                    log.error("processWaitConfirm failed, ticketId=" + afterCheck.getId(), e);
                }
                break;
            }
            case RUNNING:
            case EXEC_PAUSE:
            case FAILED: {
                try {
                    this.taskProcessor.processRunningCheck(afterCheck);
                } catch (Exception e) {
                    // The executor submits runApproval without observing the Future, so an
                    // uncaught exception here used to leave the ticket silently stuck.
                    log.error("processRunningCheck failed, ticketId=" + afterCheck.getId(), e);
                }
                break;
            }
            case REJECTED: {
                this.taskProcessor.processReject(afterCheck);
                break;
            }
            case CANCELED: {
                this.taskProcessor.processCanceled(afterCheck);
                break;
            }
            case EXEC_FAIL:
            case CLOSED:
            case FINISHED: {
                break;
            }
            default:
                String msg = "processWorker ticket status '" + afterCheck.getTicketStatus() + "' unsupport.";
                log.error(msg);
                throw new IllegalStateException(msg);
        }
    }

    //
    private DmApprovalDO approvalCheck(DmApprovalDO ticketDO, String puid) {
        DmDsDO dataSourceDO = this.dsService.queryById(ticketDO.getBindDsId());
        if ((dataSourceDO == null || dataSourceDO.getLifeCycleState() == LifeCycleState.DELETED) && ticketDO.getApproBiz() != ApprovalBiz.DATA_SOURCE_AUTH) {
            // ds is deleted
            this.approvalFlowService.failTicket(ticketDO.getId(), DmI18nUtils.getMessage(I18nRdpMsgKeys.TICKET_STATUS_DS_IS_DELETE.name()), puid);
            return null;
        }

        boolean externalApproval = ticketDO.getApproType() != ApprovalType.Internal;
        boolean waitingForApproval = ticketDO.getTicketStatus() == ApprovalStatus.PRE_INIT_WAIT || //
                                     ticketDO.getTicketStatus() == ApprovalStatus.PRE_INIT_RUN ||  //
                                     ticketDO.getTicketStatus() == ApprovalStatus.WAIT_APPROVAL;
        if (externalApproval && waitingForApproval) {
            if (!this.approvalProviderServiceImpl.checkEnableApproval(puid, ticketDO.getApproType().getProviderType())) {
                String failMsg = DmI18nUtils.getMessage(I18nRdpMsgKeys.TICKET_APPROVAL_NOT_SUPPORT.name(), ticketDO.getApproType().name());
                this.approvalFlowService.failTicket(ticketDO.getId(), failMsg, puid);
                return null;
            }
        }

        if (ApprovalStatus.isEndStatus(ticketDO.getTicketStatus())) {
            return null;
        }

        return ticketDO;
    }
}
