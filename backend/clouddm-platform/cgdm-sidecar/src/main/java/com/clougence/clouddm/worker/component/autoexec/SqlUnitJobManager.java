package com.clougence.clouddm.worker.component.autoexec;

import java.util.ArrayList;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import org.springframework.context.ApplicationContext;
import org.springframework.stereotype.Service;

import com.clougence.clouddm.api.common.boot.UnifiedPostConstruct;
import com.clougence.clouddm.api.console.autoexec.ExecJobRService;
import com.clougence.clouddm.api.console.autoexec.SqlUnitResultRService;
import com.clougence.clouddm.api.console.configs.ConfigRService;
import com.clougence.clouddm.api.sidecar.autoexec.SqlUnitJobDTO;
import com.clougence.clouddm.comm.model.auth.WorkerIdentity;
import com.clougence.clouddm.worker.component.report.ReportUtils;
import com.clougence.clouddm.worker.component.resource.TaskDsResourceManager;
import com.clougence.clouddm.worker.component.session.SessionAgent;
import com.clougence.clouddm.worker.component.session.SessionManager;
import com.clougence.utils.ThreadUtils;

import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@Service
public class SqlUnitJobManager implements UnifiedPostConstruct {
    @Resource
    private ApplicationContext applicationContext;
    @Resource
    private ConfigRService configService;
    @Resource
    private SessionManager sessionManager;
    @Resource
    private TaskDsResourceManager resourceManager;
    @Resource
    private ExecJobRService execService;
    @Resource
    private SqlUnitResultRService resultService;
    private final Map<Long, SqlUnitJob> active = new ConcurrentHashMap<>();
    private final java.util.Set<String> stoppedAttempts = ConcurrentHashMap.newKeySet();
    private final AtomicBoolean initialized = new AtomicBoolean();
    @Resource
    private SqlExecutionExecutor executor;
    private ScheduledThreadPoolExecutor reporter;

    @Override
    public void init() {
        if (!this.initialized.compareAndSet(false, true)) {
            return;
        }
        ThreadFactory factory = ThreadUtils.daemonThreadFactory(this.getClass().getClassLoader(), "SqlUnitWorker-%s");
        this.reporter = new ScheduledThreadPoolExecutor(1, factory);
        this.reporter.scheduleWithFixedDelay(this::heartbeat, 10, 10, TimeUnit.SECONDS);
    }

    public synchronized void submit(SqlUnitJobDTO job) {
        if (!Integer.valueOf(2).equals(job.getModelVersion())) {
            throw new IllegalArgumentException("Unsupported SQL execution model.");
        }
        if (this.stoppedAttempts.contains(job.getJobId() + ":" + job.getAttemptId())) {
            return;
        }
        SqlUnitJob execution = this.applicationContext.getBean(SqlUnitJob.class);
        if (this.active.putIfAbsent(job.getJobId(), execution) != null) {
            return;
        }
        try {
            this.executor.execute(job.getDsId(), () -> this.run(job, execution));
        } catch (RejectedExecutionException e) {
            this.active.remove(job.getJobId(), execution);
            throw e;
        }
    }

    private void run(SqlUnitJobDTO job, SqlUnitJob execution) {
        boolean sessionCreated = false;
        try {
            WorkerIdentity identity = ReportUtils.getIdentity();
            SessionAgent session = this.sessionManager.createSession(this.resourceManager,
                this.configService.fetchDsConfig(job.getDsId()), job.getContextDTO());
            sessionCreated = true;
            execution.execute(job, session, identity);
        } catch (Exception e) {
            log.error("Cannot start SQL execution unit job, jobId: " + job.getJobId(), e);
            try {
                String status = "FAILED";
                if (sessionCreated) {
                    status = "UNKNOWN";
                }
                this.resultService.finishUnitJob(ReportUtils.getIdentity(), job.getJobId(), job.getAttemptId(), status, e.getMessage());
            } catch (Exception reportFailure) {
                log.error("Cannot report SQL unit preparation failure, jobId: " + job.getJobId(), reportFailure);
            }
        } finally {
            this.active.remove(job.getJobId(), execution);
        }
    }

    /** Fences a delayed duplicate before proving that no local worker can still run the attempt. */
    public synchronized boolean isStopped(Long jobId, String attemptId) {
        if (this.active.containsKey(jobId)) {
            return false;
        }
        this.stoppedAttempts.add(jobId + ":" + attemptId);
        return true;
    }

    public void pause(Long jobId) {
        SqlUnitJob execution = this.active.get(jobId);
        if (execution != null) {
            execution.pause();
        }
    }

    private void heartbeat() {
        if (this.active.isEmpty()) {
            return;
        }
        try {
            this.execService.reportActiveJobs(ReportUtils.getIdentity(), new ArrayList<>(this.active.keySet()));
        } catch (Exception e) {
            log.error("Cannot report active SQL unit jobs", e);
        }
    }

    @Override
    public void stop() {
        if (this.initialized.compareAndSet(true, false)) {
            this.active.values().forEach(SqlUnitJob::pause);
            this.reporter.shutdown();
        }
    }
}
