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
package com.clougence.clouddm.console.web.component.auth;

import org.springframework.stereotype.Service;

import com.clougence.clouddm.api.common.exception.ErrorMessageException;
import com.clougence.clouddm.platform.dal.access.AuthDal;
import com.clougence.clouddm.platform.dal.model.auth.AccountType;
import com.clougence.clouddm.platform.dal.model.auth.DmAuthUserDO;

import jakarta.annotation.Resource;

/**
 * Shared administrator gate: the tenant primary account or a maintainer. Used by features whose
 * read surfaces are open to every console user while write / trigger operations stay admin-only.
 */
@Service
public class RdpAdminAuth {

    @Resource
    protected AuthDal authDal;

    public boolean isAdmin(String uid) {
        if (uid == null) {
            return false;
        }
        DmAuthUserDO user = this.authDal.userMapper().queryByUid(uid);
        if (user == null) {
            return false;
        }
        return user.getAccountType() == AccountType.PRIMARY_ACCOUNT || user.isMaintainer();
    }

    public void requireAdmin(String uid) {
        if (!isAdmin(uid)) {
            throw new ErrorMessageException("The operation requires an administrator account (primary account or maintainer)");
        }
    }
}