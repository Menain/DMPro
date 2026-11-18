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
package com.clougence.clouddm.console.web.component.governance;

import java.io.StringReader;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Service;

import com.clougence.clouddm.console.web.component.analysis.AnalysisRuleOptions;
import com.clougence.clouddm.console.web.component.analysis.QueryAnalysisService;
import com.clougence.clouddm.console.web.component.detectrule.SecRulesCheckResult;
import com.clougence.clouddm.console.web.component.dsconfig.DmDsConfigService;
import com.clougence.clouddm.platform.dal.access.DataSourceDal;
import com.clougence.clouddm.platform.dal.model.secrule.WarnLevel;
import com.clougence.clouddm.sdk.service.secrules.Requester;
import com.clougence.clouddm.sdk.service.secrules.RuleLevel;

import jakarta.annotation.Resource;

/**
 * Production security-rule check of release SQL (same blocking semantics as ticket submission).
 * Static analysis only — it never reads the production schema, so it is cheap enough to run
 * before every execution unit.
 */
@Service
public class ReleaseRuleCheckService {

    @Resource
    private DataSourceDal          dsDal;
    @Resource
    private DmDsConfigService      configService;
    @Resource
    private QueryAnalysisService   analysisService;

    /** @return the blocking rule messages, or null when the SQL passes */
    public String check(long prodDsId, String prodDbName, String uid, String sql) {
        var ds = dsDal.dsMapper().queryDsIdentityById(prodDsId);
        var config = configService.fetchDsConfigFromExists(prodDsId);
        var levels = configService.parseLevels(List.of(ds.getDsEnvId().toString(), ds.getId().toString(), prodDbName));
        var options = AnalysisRuleOptions.builder()
            .currentUid(uid).dsId(prodDsId).levels(levels.levelsParam())
            .requester(Requester.TICKET).unsupportedLevel(WarnLevel.FAILURE).build();
        SecRulesCheckResult result = new SecRulesCheckResult();
        try (var reader = new StringReader(sql);
             var results = analysisService.analysisRulesStream(config, reader, List.of(), 1, 0, options)) {
            results.forEachOrdered(result::merge);
        }
        List<String> failures = new ArrayList<>();
        for (Map.Entry<String, RuleLevel> entry : result.getChecked().entrySet()) {
            if (entry.getValue() == RuleLevel.FAILURE || entry.getValue() == RuleLevel.TICKET) {
                String msg = result.getMessageMap().get(entry.getKey());
                failures.add(entry.getKey() + ": " + (msg != null ? msg : entry.getValue()));
            }
        }
        return failures.isEmpty() ? null : String.join("; ", failures);
    }
}
