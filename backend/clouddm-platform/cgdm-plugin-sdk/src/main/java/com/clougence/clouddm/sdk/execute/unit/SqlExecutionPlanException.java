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
package com.clougence.clouddm.sdk.execute.unit;

import com.clougence.clouddm.sdk.model.exception.ThirdPartyApiErrorType;
import com.clougence.clouddm.sdk.model.exception.ThirdPartyApiException;

import lombok.Getter;

/** Structural plan rejection without exposing SQL text in its message. */
@Getter
public class SqlExecutionPlanException extends ThirdPartyApiException {

    private final String reason;
    private final int statementOrder;
    private final int line;
    private final int column;
    /** The source line the rejection points at, so the applicant can locate it without guessing. */
    private final String offendingLine;

    public SqlExecutionPlanException(String reason, int statementOrder, int line, int column) {
        this(reason, statementOrder, line, column, null);
    }

    public SqlExecutionPlanException(String reason, int statementOrder, int line, int column, String offendingLine) {
        super(null, reason, ThirdPartyApiErrorType.OTHER, "GOV_EXECUTION_PLAN_INVALID",
            reason, statementOrder, line, column);
        this.reason = reason;
        this.statementOrder = statementOrder;
        this.line = line;
        this.column = column;
        this.offendingLine = offendingLine;
    }
}
