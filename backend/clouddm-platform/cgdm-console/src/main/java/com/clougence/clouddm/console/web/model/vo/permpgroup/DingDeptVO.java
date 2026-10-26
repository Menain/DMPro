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

import lombok.Getter;
import lombok.Setter;

/**
 * DingTalk department view row — serves both the read-only dictionary endpoint (R8, with
 * lastSeen) and a group's binding echo (PermGroupVO.dingDepts, lastSeen null; deptName null when
 * the dictionary has no row for a manually entered id — the frontend then shows the bare id).
 */
@Getter
@Setter
public class DingDeptVO {

    private String deptId;
    private String deptName;
    private Date   lastSeen;
}
