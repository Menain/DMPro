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
package com.clougence.clouddm.platform.dal.mapper.govarchive;

import java.util.List;

import org.apache.ibatis.annotations.Param;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.clougence.clouddm.platform.dal.model.govarchive.DmGovSchemaArchiveItemDO;

public interface DmGovSchemaArchiveItemMapper extends BaseMapper<DmGovSchemaArchiveItemDO> {

    /**
     * Bulk insert one batch of archived tables.
     */
    int batchInsert(@Param("rows") List<DmGovSchemaArchiveItemDO> rows);

    /**
     * One page of archived tables of a batch — summary columns only; the structure
     * JSON and DDL are loaded per row through {@link #queryDetailById(long)}.
     *
     * @param pairId optional db-mapping filter; null means every mapping in the batch
     */
    List<DmGovSchemaArchiveItemDO> queryByRunIdPage(@Param("archiveRunId") long archiveRunId,
                                                    @Param("pairId") Long pairId,
                                                    @Param("offset") int offset, @Param("pageSize") int pageSize);

    long countByRunId(@Param("archiveRunId") long archiveRunId, @Param("pairId") Long pairId);

    /**
     * One row per db mapping with archived tables in this batch.
     */
    List<DmGovSchemaArchiveItemDO> queryPairsByRunId(@Param("archiveRunId") long archiveRunId);

    /**
     * Full row, including structure JSON and DDL.
     */
    DmGovSchemaArchiveItemDO queryDetailById(@Param("id") long id);
}
