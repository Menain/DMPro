/*
 * Copyright 2026 杭州开云集致科技有限公司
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
package com.clougence.clouddm.platform.dal.mapper.govpatrol;

import java.util.List;

import org.apache.ibatis.annotations.Param;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.clougence.clouddm.platform.dal.model.govpatrol.DmGovSchemaPatrolItemDO;

public interface DmGovSchemaPatrolItemMapper extends BaseMapper<DmGovSchemaPatrolItemDO> {

    /**
     * Batch-insert patrol item rows.
     */
    int batchInsert(@Param("rows") List<DmGovSchemaPatrolItemDO> rows);

    /**
     * One page of items for a run, ordered by pair_id then table_name.
     * {@code pairId} narrows the page to one db mapping; null means the whole run.
     */
    List<DmGovSchemaPatrolItemDO> queryByRunIdPage(@Param("runId") long runId, @Param("pairId") Long pairId,
                                                   @Param("offset") int offset, @Param("pageSize") int pageSize);

    /**
     * Total number of items for a run (or one of its db mappings), for the detail pager.
     */
    long countByRunId(@Param("runId") long runId, @Param("pairId") Long pairId);

    /**
     * The db mappings that actually produced items in this run, for the detail filter.
     */
    List<DmGovSchemaPatrolItemDO> queryPairsByRunId(@Param("runId") long runId);

    /**
     * Rows needed to assemble the PRE→PROD alignment script, ordered
     * CREATE → ALTER → DROP and then by pair / table name.
     */
    List<DmGovSchemaPatrolItemDO> queryAlignSql(@Param("runId") long runId, @Param("pairId") Long pairId);

    /**
     * Delete all items for runs older than the keep threshold.
     */
    int deleteItemsByOldRuns(@Param("keepCount") int keepCount);
}
