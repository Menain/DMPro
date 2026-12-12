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
package com.clougence.clouddm.console.web.component.governance;

import java.util.List;

import com.clougence.clouddm.console.web.model.vo.govarchive.GovArchiveRunDetailVO;
import com.clougence.clouddm.console.web.model.vo.govarchive.GovArchiveRunVO;
import com.clougence.clouddm.console.web.model.vo.govarchive.GovArchiveTableDetailVO;

/**
 * Long-term archive of production table structures, produced at the end of every
 * schema patrol run.
 * <p>
 * The weekly patrol already walks and fetches every production table, so the
 * archive stores those same structures instead of issuing a second metadata pass.
 * Rows live independently of patrol-run retention — they are the record used for
 * later data audits, not operational history.
 */
public interface SchemaArchiveService {

    /**
     * Persist the production structures collected by one patrol run as a single
     * archive batch. Idempotent per patrol run (a patrol run is archived at most
     * once). Never throws: archiving is a side record and must not turn a finished
     * patrol into a failure.
     */
    void archivePatrolRun(SchemaArchiveBatch batch);

    /** Archived batches, newest snapshot first. */
    List<GovArchiveRunVO> listRuns(int page, int size);

    /**
     * Batch detail: summary plus one page of archived tables.
     *
     * @param pairId optional db-mapping filter; null means every mapping in the batch
     */
    GovArchiveRunDetailVO runDetail(long archiveRunId, int page, int size, Long pairId);

    /** One archived table with its DDL text and canonical structure JSON. */
    GovArchiveTableDetailVO tableDetail(long itemId);
}
