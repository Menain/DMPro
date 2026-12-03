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
package com.clougence.clouddm.console.web.component.governance.impl;

import java.io.StringReader;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

import org.springframework.stereotype.Service;

import com.clougence.clouddm.api.common.exception.ErrorMessageException;
import com.clougence.clouddm.base.metadata.ds.DataSourceConfig;
import com.clougence.clouddm.console.web.component.analysis.QueryAnalysisService;
import com.clougence.clouddm.console.web.component.governance.GovSqlHashUtils;
import com.clougence.clouddm.console.web.component.governance.GovSplitResult;
import com.clougence.clouddm.console.web.component.governance.GovStmtRow;
import com.clougence.clouddm.console.web.component.governance.GovStmtSplitService;
import com.clougence.clouddm.platform.dal.model.dbchange.ChangeType;
import com.clougence.clouddm.sdk.execute.session.QueryArg;
import com.clougence.clouddm.sdk.sql.parser.SplitQueryType;
import com.clougence.clouddm.sdk.sql.parser.SplitScript;

import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@Service
public class GovStmtSplitServiceImpl implements GovStmtSplitService {

    @Resource
    private QueryAnalysisService queryAnalysisService;

    @Override
    public GovSplitResult split(DataSourceConfig dsConfig, String sqlText) {
        List<SplitScript> scripts;
        try (StringReader reader = new StringReader(sqlText);
             Stream<SplitScript> stream = this.queryAnalysisService.analysisSplitStream(
                 dsConfig, reader, Collections.<QueryArg>emptyList(), 1, 0)) {
            scripts = stream.toList();
        } catch (Exception e) {
            log.error("Governance SQL split failed", e);
            throw new ErrorMessageException("SQL split failed: " + e.getMessage());
        }

        if (scripts.isEmpty()) {
            throw new ErrorMessageException("Governance ticket requires at least one DDL or DML statement");
        }

        List<GovStmtRow> rows = new ArrayList<>(scripts.size());
        boolean hasDdl = false;
        boolean hasDml = false;

        for (SplitScript script : scripts) {
            Set<SplitQueryType> types = script.getType();
            boolean stmtIsDml = false;
            boolean stmtIsDdl = false;
            boolean stmtIsReadOnly = false;

            if (types != null) {
                for (SplitQueryType type : types) {
                    if (isDmlType(type)) {
                        stmtIsDml = true;
                    } else if (isDdlType(type)) {
                        stmtIsDdl = true;
                    } else if (isMetadataReadType(type)) {
                        stmtIsReadOnly = true;
                    } else {
                        throw new ErrorMessageException(
                            "Governance ticket only accepts DDL, DML and metadata read statements, rejected statement type: " + type.name());
                    }
                }
            }

            if (stmtIsDml) {
                hasDml = true;
            }
            if (stmtIsDdl) {
                hasDdl = true;
            }

            GovStmtRow row = new GovStmtRow();
            row.setStmtIndex((int) script.getIndex() + 1);
            row.setStmtText(script.getScript());
            row.setStmtHash(GovSqlHashUtils.hash(script.getScript()));
            if (stmtIsDml && stmtIsDdl) {
                row.setChangeType(ChangeType.MIXED);
            } else if (stmtIsDml) {
                row.setChangeType(ChangeType.DML);
            } else if (stmtIsDdl) {
                row.setChangeType(ChangeType.DDL);
            } else {
                // A pure metadata read makes no change: label it read-only instead of claiming a
                // DDL/DML change the statement cannot make. Its changeType stays null — the
                // read-only rows are the ticket's companions, the DDL/DML rows classify it.
                row.setReadOnly(true);
            }
            rows.add(row);
        }

        // A read-only statement only ever accompanies a change: with no DDL and no DML the ticket
        // would be a plain query executed through the change process.
        if (!hasDdl && !hasDml) {
            throw new ErrorMessageException("Governance ticket requires at least one DDL or DML statement");
        }

        GovSplitResult result = new GovSplitResult();
        result.setStmts(rows);
        if (hasDml && hasDdl) {
            result.setChangeType(ChangeType.MIXED);
        } else if (hasDml) {
            result.setChangeType(ChangeType.DML);
        } else {
            result.setChangeType(ChangeType.DDL);
        }
        return result;
    }

    /**
     * The DML/DQL family a ticket may carry: SELECT alongside INSERT/UPDATE/DELETE/MERGE.
     * <p>
     * SELECT is a query, not a change, so {@code changeType} alone cannot distinguish a read from a
     * write — that is what {@link GovStmtRow#isReadOnly()} and the per-statement type set are for.
     * Grouping it here keeps this predicate identical to the risk assessor's (which has always
     * counted SELECT as DML), instead of two classifications drifting apart. One consumer means
     * something else by "DML": {@code groupCarriesSessionState} asks whether a statement can carry
     * connection state, and SELECT can ({@code SELECT ... INTO @v}), so it checks SELECT explicitly.
     */
    public static boolean isDmlType(SplitQueryType type) {
        return switch (type) {
            case SELECT, INSERT, UPDATE, DELETE, MERGE -> true;
            default -> false;
        };
    }

    public static boolean isDdlType(SplitQueryType type) {
        if (isDmlType(type)) {
            return false;
        }
        if (type == SplitQueryType.ADMIN_PERFORMANCE) {
            return false;
        }
        String name = type.name();
        return name.startsWith("CREATE_")
            || name.startsWith("ALTER_")
            || name.startsWith("DROP_")
            || name.startsWith("RENAME_")
            || name.startsWith("COMMENT_")
            || name.startsWith("TRUNCATE_")
            || name.startsWith("ADD_")
            || name.startsWith("ADMIN_")
            || type == SplitQueryType.GRANT
            || type == SplitQueryType.REVOKE
            || type == SplitQueryType.TRANSFER_PRIVILEGE;
    }

    /**
     * Read-only statements a ticket may carry alongside its DDL/DML: the METADATA class only
     * (DESC/DESCRIBE TABLE, SHOW COLUMNS/TABLES/CREATE/INDEX/…). It changes nothing on the
     * database, so it neither counts as a change nor lets a ticket exist without one.
     * <p>
     * Deliberately narrow: SHOW GRANTS / SHOW PRIVILEGES parse as {@code PRIVILEGE_READ}, and
     * SHOW PROCESSLIST and friends parse as PERFORMANCE/LOG_READ — the excluded families stay
     * outside the ticket.
     */
    public static boolean isMetadataReadType(SplitQueryType type) {
        return type == SplitQueryType.METADATA;
    }
}
