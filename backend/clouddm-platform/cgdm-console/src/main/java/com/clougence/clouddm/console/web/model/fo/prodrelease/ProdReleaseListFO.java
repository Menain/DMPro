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
package com.clougence.clouddm.console.web.model.fo.prodrelease;

import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
public class ProdReleaseListFO {

    private String  status;
    private Integer days;
    /** true = 已完结 (DONE/REJECTED/CANCELLED/RETURNED), false = 未完结, null = 两者都要. */
    private Boolean finished;
    private int     page  = 1;
    private int     size  = 20;
}
