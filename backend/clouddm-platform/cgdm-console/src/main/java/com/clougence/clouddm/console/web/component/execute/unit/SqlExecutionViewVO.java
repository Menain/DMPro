package com.clougence.clouddm.console.web.component.execute.unit;

import java.util.List;

import com.clougence.clouddm.platform.dal.model.executionunit.DmSqlExecutionAttemptDO;
import com.clougence.clouddm.platform.dal.model.executionunit.DmSqlExecutionVerificationDO;
import com.clougence.clouddm.platform.dal.model.executionunit.DmSqlExecutionRevisionDO;

import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
public class SqlExecutionViewVO {
    private Long planId;
    private Integer revision;
    private String executionScope;
    private String status;
    private String activeAttemptId;
    private String fullSql;
    private String lockedSql;
    private String editableSql;
    private String resumeFromUnitId;
    private String executionUnitProgress;
    private int successfulUnits;
    private int verifiedUnits;
    private int totalUnits;
    private boolean verificationAllowed;
    private List<SqlExecutionUnitViewVO> units;
    private List<DmSqlExecutionAttemptDO> attempts;
    private List<DmSqlExecutionVerificationDO> verifications;
    private List<DmSqlExecutionRevisionDO> revisions;
}
