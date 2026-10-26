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
package com.clougence.clouddm.platform.dal.mapper.dingdept;

import java.util.Date;
import java.util.List;

import org.apache.ibatis.annotations.Param;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.clougence.clouddm.platform.dal.model.dingdept.DmDingtalkDeptDO;

public interface DmDingtalkDeptMapper extends BaseMapper<DmDingtalkDeptDO> {

    /**
     * Login-time passive precipitation (dm_ds_meta_data insertOrUpdate precedent): a single
     * atomic INSERT … ON DUPLICATE KEY UPDATE over uk_tenant_dept. A null deptName never erases
     * the previously precipitated name (COALESCE keeps it); last_seen always refreshes.
     */
    int upsertOnLogin(@Param("creatorUid") String creatorUid, @Param("deptId") String deptId,
                      @Param("deptName") String deptName, @Param("lastSeen") Date lastSeen);

    List<DmDingtalkDeptDO> listByTenant(@Param("creatorUid") String creatorUid);

    /** deptIds must be non-empty (caller-guarded). */
    List<DmDingtalkDeptDO> listByTenantAndDeptIds(@Param("creatorUid") String creatorUid, @Param("deptIds") List<String> deptIds);
}
