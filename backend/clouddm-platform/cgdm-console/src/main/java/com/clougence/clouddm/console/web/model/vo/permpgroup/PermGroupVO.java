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
package com.clougence.clouddm.console.web.model.vo.permpgroup;

import java.util.Date;
import java.util.List;

import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
public class PermGroupVO {

    private Long   id;
    private String groupCode;
    private String groupName;
    private String description;
    private String status;
    private String creatorUid;
    private Date   gmtCreate;
    private int    memberCount;
    private int    resourceCount;

    /** Bound DingTalk departments; deptName is null when the dictionary has no row (bare id). */
    private List<DingDeptVO> dingDepts;
}
