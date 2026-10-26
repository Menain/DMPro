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
package com.clougence.clouddm.platform.dal.mapper.permpgroup;

import java.util.List;

import org.apache.ibatis.annotations.Param;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.clougence.clouddm.platform.dal.model.permpgroup.DmPermGroupMemberDO;

public interface DmPermGroupMemberMapper extends BaseMapper<DmPermGroupMemberDO> {

    List<DmPermGroupMemberDO> listByGroupId(@Param("groupId") long groupId);

    int deleteByGroupId(@Param("groupId") long groupId);

    /**
     * R16 login-time reconcile — reverse lookup of the user's CURRENT group memberships
     * (the member table has no such query yet; served by idx_member_uid). uid is globally
     * unique so no tenant column is needed here — matched groups are tenant-filtered
     * downstream via the group rows themselves.
     */
    List<Long> listGroupIdsByUid(@Param("uid") String uid);
}
