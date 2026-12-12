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
package com.clougence.clouddm.console.web.component.governance;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import com.clougence.clouddm.sdk.sql.parser.SplitScript;

/**
 * The submit-precheck estimation scale caps: a statement is deferred (never analyzed or EXPLAINed)
 * once the walk reached the statement cap or the statement alone exceeds the per-statement size
 * cap. Disabled caps (0 / MAX_VALUE) must never defer anything.
 */
public class SqlRowEstimatorEstimateLimitTest {

    private static final long ONE_MB = 1024L * 1024L;

    @Test
    public void statementCountCapDefersTheRest() {
        assertFalse(SqlRowEstimator.isBeyondEstimationLimits(script(10), 99, 100, ONE_MB));
        assertTrue(SqlRowEstimator.isBeyondEstimationLimits(script(10), 100, 100, ONE_MB));
        assertTrue(SqlRowEstimator.isBeyondEstimationLimits(script(10), 150, 100, ONE_MB));
    }

    @Test
    public void statementSizeCapDefersOnlyOversizedStatements() {
        assertFalse(SqlRowEstimator.isBeyondEstimationLimits(script(1024), 0, 100, 1024));
        assertTrue(SqlRowEstimator.isBeyondEstimationLimits(script(1025), 0, 100, 1024));
    }

    @Test
    public void disabledCapsNeverDefer() {
        assertFalse(SqlRowEstimator.isBeyondEstimationLimits(script(10), 500, Integer.MAX_VALUE, Long.MAX_VALUE));
        assertFalse(SqlRowEstimator.isBeyondEstimationLimits(script(10), 500, 0, 0));
    }

    @Test
    public void nullScriptIsNotOversized() {
        SplitScript empty = new SplitScript();
        assertFalse(SqlRowEstimator.isBeyondEstimationLimits(empty, 0, 100, 1024));
    }

    private static SplitScript script(int bytes) {
        SplitScript script = new SplitScript();
        script.setScript("x".repeat(bytes));
        return script;
    }
}
