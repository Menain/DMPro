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

import org.apache.ibatis.annotations.Param;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.clougence.clouddm.platform.dal.model.govarchive.DmGovSchemaArchiveRunDO;

public interface DmGovSchemaArchiveRunMapper extends BaseMapper<DmGovSchemaArchiveRunDO> {

    /**
     * Insert a new archive batch and return the generated id.
     */
    int insertRun(DmGovSchemaArchiveRunDO row);

    /**
     * Find a batch by id.
     */
    DmGovSchemaArchiveRunDO queryById(@Param("id") long id);

    /**
     * Paginated list ordered by snapshot date desc.
     */
    IPage<DmGovSchemaArchiveRunDO> listRuns(Page<?> page);

    /**
     * Any batch left RUNNING — used on startup to fail batches whose process died.
     */
    DmGovSchemaArchiveRunDO queryRunning();

    /**
     * Update batch status and counters once the archive finished.
     */
    int updateStatus(@Param("id") long id, @Param("status") String status,
                     @Param("pairsDone") int pairsDone, @Param("tablesArchived") int tablesArchived,
                     @Param("error") String error);
}
