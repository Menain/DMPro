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
package com.clougence.clouddm.console.web.component.pocsync;

import java.util.List;
import java.util.Objects;

import org.springframework.stereotype.Service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.clougence.clouddm.api.common.exception.ErrorMessageException;
import com.clougence.clouddm.console.web.model.fo.pocsync.PocSyncBindingFO;
import com.clougence.clouddm.console.web.service.dbpair.DbPairService;
import com.clougence.clouddm.platform.dal.access.DataSourceDal;
import com.clougence.clouddm.platform.dal.access.PocSyncDal;
import com.clougence.clouddm.platform.dal.model.datasource.DmDsDO;
import com.clougence.clouddm.platform.dal.model.pocsync.DmPocSyncBindingDO;
import com.clougence.utils.StringUtils;

import jakarta.annotation.Resource;

/**
 * Admin configuration of the standalone POC sync feature: the direct source (PROD) → target (POC)
 * binding. Collection and execution live in {@link PocReleaseCaptureService} /
 * {@link PocReleaseService}.
 */
@Service
public class PocSyncService {

    @Resource
    private PocSyncDal     pocSyncDal;
    @Resource
    private DataSourceDal  dsDal;
    @Resource
    private PocSyncAuth    pocSyncAuth;
    @Resource
    private DbPairService  dbPairService;

    // ==================== binding ====================

    public List<DmPocSyncBindingDO> listBindings(String puid) {
        LambdaQueryWrapper<DmPocSyncBindingDO> q = Wrappers.lambdaQuery(DmPocSyncBindingDO.class)
            .eq(DmPocSyncBindingDO::getPrimaryUid, puid)
            .orderByDesc(DmPocSyncBindingDO::getId);
        return this.pocSyncDal.bindingMapper().selectList(q);
    }

    public DmPocSyncBindingDO createBinding(String puid, String uid, PocSyncBindingFO fo) {
        requireAdmin(uid);
        requireDs(puid, fo.getSourceDsId(), fo.getSourceDbName(), "source");
        requireDs(puid, fo.getTargetDsId(), fo.getTargetDbName(), "target");
        if (Objects.equals(fo.getSourceDsId(), fo.getTargetDsId())
            && StringUtils.equals(fo.getSourceDbName(), fo.getTargetDbName())) {
            throw new ErrorMessageException("Source and target database must differ");
        }
        // The target must not be the governed pre side of an enabled db pair: that interception
        // rejects every DDL from the console data path.
        if (this.dbPairService.findEnabledByPreDs(fo.getTargetDsId(), fo.getTargetDbName()) != null) {
            throw new ErrorMessageException("The target database is a governed pre-release database; choose the POC database instead");
        }
        DmPocSyncBindingDO duplicate = this.pocSyncDal.bindingMapper().selectOne(
            Wrappers.lambdaQuery(DmPocSyncBindingDO.class)
                .eq(DmPocSyncBindingDO::getPrimaryUid, puid)
                .eq(DmPocSyncBindingDO::getSourceDsId, fo.getSourceDsId())
                .eq(DmPocSyncBindingDO::getSourceDbName, fo.getSourceDbName())
                .eq(DmPocSyncBindingDO::getTargetDsId, fo.getTargetDsId())
                .eq(DmPocSyncBindingDO::getTargetDbName, fo.getTargetDbName()));
        if (duplicate != null) {
            throw new ErrorMessageException("A binding for this source and target already exists");
        }

        DmPocSyncBindingDO row = new DmPocSyncBindingDO();
        row.setPrimaryUid(puid);
        row.setSourceDsId(fo.getSourceDsId());
        row.setSourceDbName(fo.getSourceDbName());
        row.setSourceSchemaName(normalizeSchema(fo.getSourceSchemaName()));
        row.setTargetDsId(fo.getTargetDsId());
        row.setTargetDbName(fo.getTargetDbName());
        row.setTargetSchemaName(normalizeSchema(fo.getTargetSchemaName()));
        row.setStatus(normalizeStatus(fo.getStatus()));
        row.setRemark(fo.getRemark());
        this.pocSyncDal.bindingMapper().insert(row);
        return row;
    }

    public DmPocSyncBindingDO updateBinding(String puid, String uid, PocSyncBindingFO fo) {
        requireAdmin(uid);
        DmPocSyncBindingDO row = requireBinding(puid, fo.getId());
        requireDs(puid, fo.getSourceDsId(), fo.getSourceDbName(), "source");
        requireDs(puid, fo.getTargetDsId(), fo.getTargetDbName(), "target");
        if (Objects.equals(fo.getSourceDsId(), fo.getTargetDsId())
            && StringUtils.equals(fo.getSourceDbName(), fo.getTargetDbName())) {
            throw new ErrorMessageException("Source and target database must differ");
        }
        if (this.dbPairService.findEnabledByPreDs(fo.getTargetDsId(), fo.getTargetDbName()) != null) {
            throw new ErrorMessageException("The target database is a governed pre-release database; choose the POC database instead");
        }
        DmPocSyncBindingDO duplicate = this.pocSyncDal.bindingMapper().selectOne(
            Wrappers.lambdaQuery(DmPocSyncBindingDO.class)
                .eq(DmPocSyncBindingDO::getPrimaryUid, puid)
                .eq(DmPocSyncBindingDO::getSourceDsId, fo.getSourceDsId())
                .eq(DmPocSyncBindingDO::getSourceDbName, fo.getSourceDbName())
                .eq(DmPocSyncBindingDO::getTargetDsId, fo.getTargetDsId())
                .eq(DmPocSyncBindingDO::getTargetDbName, fo.getTargetDbName())
                .ne(DmPocSyncBindingDO::getId, row.getId()));
        if (duplicate != null) {
            throw new ErrorMessageException("A binding for this source and target already exists");
        }
        row.setSourceDsId(fo.getSourceDsId());
        row.setSourceDbName(fo.getSourceDbName());
        row.setSourceSchemaName(normalizeSchema(fo.getSourceSchemaName()));
        row.setTargetDsId(fo.getTargetDsId());
        row.setTargetDbName(fo.getTargetDbName());
        row.setTargetSchemaName(normalizeSchema(fo.getTargetSchemaName()));
        row.setStatus(normalizeStatus(fo.getStatus()));
        row.setRemark(fo.getRemark());
        this.pocSyncDal.bindingMapper().updateById(row);
        return row;
    }

    public void deleteBinding(String puid, String uid, long id) {
        requireAdmin(uid);
        requireBinding(puid, id);
        this.pocSyncDal.bindingMapper().deleteById(id);
    }

    // ==================== internals ====================

    private DmPocSyncBindingDO requireBinding(String puid, long id) {
        DmPocSyncBindingDO row = this.pocSyncDal.bindingMapper().selectById(id);
        if (row == null || !StringUtils.equals(row.getPrimaryUid(), puid)) {
            throw new ErrorMessageException("POC sync binding not found: " + id);
        }
        return row;
    }

    private void requireDs(String puid, Long dsId, String dbName, String side) {
        DmDsDO ds = this.dsDal.dsMapper().queryByOwnerAndId(puid, dsId);
        if (ds == null) {
            throw new ErrorMessageException("Datasource not found for " + side + ": " + dsId);
        }
        if (StringUtils.isBlank(dbName)) {
            throw new ErrorMessageException("Database name is required for " + side);
        }
        if (ds.getDsEnvId() == null) {
            throw new ErrorMessageException("Datasource " + dsId + " is not bound to an environment");
        }
    }

    private void requireAdmin(String uid) {
        this.pocSyncAuth.requireAdmin(uid);
    }

    private static String normalizeStatus(String status) {
        if (StringUtils.equalsIgnoreCase(status, PocSyncDef.STATUS_DISABLED)) {
            return PocSyncDef.STATUS_DISABLED;
        }
        return PocSyncDef.STATUS_ENABLED;
    }

    /** Schema columns are NOT NULL with a '' default so the unique keys keep MySQL semantics. */
    private static String normalizeSchema(String schema) {
        return StringUtils.isBlank(schema) ? "" : schema.trim();
    }
}