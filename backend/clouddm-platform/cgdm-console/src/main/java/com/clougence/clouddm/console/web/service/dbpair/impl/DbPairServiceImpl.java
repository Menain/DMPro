/*
 * Copyright 2026 杭州城北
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
package com.clougence.clouddm.console.web.service.dbpair.impl;

import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.clougence.clouddm.api.common.exception.ErrorMessageException;
import com.clougence.clouddm.console.web.model.fo.dbpair.DbPairCreateFO;
import com.clougence.clouddm.console.web.model.fo.dbpair.DbPairListFO;
import com.clougence.clouddm.console.web.model.fo.dbpair.DbPairUpdateFO;
import com.clougence.clouddm.console.web.model.vo.dbpair.DbPairVO;
import com.clougence.clouddm.console.web.service.dbpair.DbPairService;
import com.clougence.clouddm.console.web.service.ownership.ProjectOwnershipService;
import com.clougence.clouddm.platform.dal.access.DbPairDal;
import com.clougence.clouddm.platform.dal.access.DataSourceDal;
import com.clougence.clouddm.platform.dal.access.SystemDal;
import com.clougence.clouddm.platform.dal.mapper.dbpair.DmDbPairMapper;
import com.clougence.clouddm.platform.dal.mapper.datasource.DmDsMapper;
import com.clougence.clouddm.platform.dal.mapper.system.DmSysEnvMapper;
import com.clougence.clouddm.platform.dal.model.datasource.DmDsDO;
import com.clougence.clouddm.platform.dal.model.dbpair.DmDbPairDO;
import com.clougence.clouddm.platform.dal.model.system.DmSysEnvDO;
import com.clougence.utils.CollectionUtils;
import com.clougence.utils.StringUtils;

import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;

@Service
@Slf4j
public class DbPairServiceImpl implements DbPairService {

    private static final String STATUS_ENABLED  = "ENABLED";
    private static final String STATUS_DISABLED = "DISABLED";

    @Resource
    private DbPairDal       dbPairDal;
    @Resource
    private DataSourceDal   dsDal;
    @Resource
    private SystemDal      systemDal;
    @Resource
    private ProjectOwnershipService ownershipService;

    // ==================== Pair CRUD ====================

    @Override
    public List<DbPairVO> pairList(String puid, DbPairListFO fo) {
        DmDbPairMapper pairMapper = dbPairDal.pairMapper();
        List<DmDbPairDO> pairs = pairMapper.selectList(
            new LambdaQueryWrapper<DmDbPairDO>().orderByDesc(DmDbPairDO::getGmtCreate));

        List<DbPairVO> result = pairs.stream().map(this::toDbPairVO).collect(Collectors.toList());
        String keyword = fo != null ? fo.getKeyword() : null;
        if (StringUtils.isBlank(keyword)) return result;
        String kw = keyword.trim().toLowerCase(Locale.ROOT);
        return result.stream().filter(pair -> java.util.stream.Stream.of(pair.getPreDbName(), pair.getProdDbName(),
            pair.getRemark(), pair.getProjectName(), pair.getProjectGroupName())
            .filter(Objects::nonNull).anyMatch(value -> value.toLowerCase(Locale.ROOT).contains(kw)))
            .collect(Collectors.toList());
    }

    @Transactional(rollbackFor = Throwable.class, propagation = Propagation.REQUIRED)
    @Override
    public DbPairVO pairCreate(String puid, String uid, DbPairCreateFO fo) {
        // validate: prod side required
        if (fo.getProdDsId() == null || StringUtils.isBlank(fo.getProdDbName())) {
            throw new ErrorMessageException("Production datasource and database name are required");
        }
        // validate: pre side must have both or neither
        boolean preDsNull = fo.getPreDsId() == null;
        boolean preDbBlank = StringUtils.isBlank(fo.getPreDbName());
        if (preDsNull != preDbBlank) {
            throw new ErrorMessageException("Pre-production datasource and database name must both be set or both be empty");
        }

        ownershipService.resolveMapping(fo.getProjectId(), fo.getProjectGroupId(), true);
        DmDbPairDO pairDO = new DmDbPairDO();
        pairDO.setProjectId(fo.getProjectId());
        pairDO.setProjectGroupId(fo.getProjectGroupId());
        pairDO.setPreDsId(fo.getPreDsId());
        pairDO.setPreDbName(fo.getPreDbName());
        pairDO.setPreSchemaName(normalizeSchema(fo.getPreSchemaName()));
        pairDO.setProdDsId(fo.getProdDsId());
        pairDO.setProdDbName(fo.getProdDbName());
        pairDO.setProdSchemaName(normalizeSchema(fo.getProdSchemaName()));
        pairDO.setStatus(STATUS_ENABLED);
        pairDO.setRemark(fo.getRemark());
        try {
            dbPairDal.pairMapper().insert(pairDO);
        } catch (DuplicateKeyException e) {
            String msg = buildConflictMessage(fo.getPreDsId(), fo.getPreDbName(),
                fo.getProdDsId(), fo.getProdDbName());
            throw new ErrorMessageException(msg);
        }

        return toDbPairVO(pairDO);
    }

    @Transactional(rollbackFor = Throwable.class, propagation = Propagation.REQUIRED)
    @Override
    public void pairUpdate(String puid, String uid, DbPairUpdateFO fo) {
        DmDbPairDO pair = requirePair(fo.getId());
        ownershipService.resolveMapping(fo.getProjectId(), fo.getProjectGroupId(), true);
        pair.setProjectId(fo.getProjectId());
        pair.setProjectGroupId(fo.getProjectGroupId());
        // Database endpoints remain immutable.
        if (fo.getRemark() != null) {
            pair.setRemark(fo.getRemark());
        }
        if (StringUtils.isNotBlank(fo.getStatus())) {
            if (!STATUS_ENABLED.equals(fo.getStatus()) && !STATUS_DISABLED.equals(fo.getStatus())) {
                throw new ErrorMessageException("Invalid status: " + fo.getStatus());
            }
            pair.setStatus(fo.getStatus());
        }
        dbPairDal.pairMapper().updateById(pair);
    }

    @Transactional(rollbackFor = Throwable.class, propagation = Propagation.REQUIRED)
    @Override
    public void pairDelete(String puid, String uid, long pairId) {
        requirePair(pairId);
        dbPairDal.pairMapper().deleteById(pairId);
    }

    // ==================== Helpers ====================

    private DmDbPairDO requirePair(long pairId) {
        DmDbPairDO pair = dbPairDal.pairMapper().selectById(pairId);
        if (pair == null) {
            throw new ErrorMessageException("DB pair not found: " + pairId);
        }
        return pair;
    }

    private String buildConflictMessage(Long preDsId, String preDbName, Long prodDsId, String prodDbName) {
        // check which side conflicts
        if (preDsId != null && StringUtils.isNotBlank(preDbName)) {
            DmDbPairDO existing = dbPairDal.pairMapper().selectOne(
                new LambdaQueryWrapper<DmDbPairDO>()
                    .eq(DmDbPairDO::getPreDsId, preDsId)
                    .eq(DmDbPairDO::getPreDbName, preDbName));
            if (existing != null) {
                String status = existing.getStatus();
                if (STATUS_DISABLED.equals(status)) {
                    return "A disabled mapping already exists for pre-production datasource + database, please re-enable it instead of creating a new one (pairId=" + existing.getId() + ")";
                }
                return "Pre-production datasource + database name already mapped (pairId=" + existing.getId() + ")";
            }
        }
        DmDbPairDO existingProd = dbPairDal.pairMapper().selectOne(
            new LambdaQueryWrapper<DmDbPairDO>()
                .eq(DmDbPairDO::getProdDsId, prodDsId)
                .eq(DmDbPairDO::getProdDbName, prodDbName));
        if (existingProd != null) {
            String status = existingProd.getStatus();
            if (STATUS_DISABLED.equals(status)) {
                return "A disabled mapping already exists for production datasource + database, please re-enable it instead of creating a new one (pairId=" + existingProd.getId() + ")";
            }
            return "Production datasource + database name already mapped (pairId=" + existingProd.getId() + ")";
        }
        return "DB pair already exists with the same datasource + database name";
    }

    /** Schema columns are NOT NULL with a '' default so the unique keys keep MySQL semantics. */
    private static String normalizeSchema(String schema) {
        return StringUtils.isBlank(schema) ? "" : schema.trim();
    }

    private DbPairVO toDbPairVO(DmDbPairDO pair) {
        DbPairVO vo = new DbPairVO();
        vo.setId(pair.getId());
        vo.setPreDsId(pair.getPreDsId());
        vo.setPreDbName(pair.getPreDbName());
        vo.setPreSchemaName(pair.getPreSchemaName());
        vo.setProdDsId(pair.getProdDsId());
        vo.setProdDbName(pair.getProdDbName());
        vo.setProdSchemaName(pair.getProdSchemaName());
        vo.setStatus(pair.getStatus());
        vo.setRemark(pair.getRemark());
        vo.setGmtCreate(pair.getGmtCreate());

        // resolve DS names and env names
        DmDsMapper dsMapper = dsDal.dsMapper();
        DmSysEnvMapper envMapper = systemDal.envMapper();

        if (pair.getPreDsId() != null) {
            DmDsDO preDs = dsMapper.queryDsIdentityById(pair.getPreDsId());
            if (preDs != null) {
                vo.setPreDsName(preDs.getInstanceDesc() != null ? preDs.getInstanceDesc() : preDs.getInstanceId());
                if (preDs.getDsEnvId() != null) {
                    DmSysEnvDO preEnv = envMapper.selectById(preDs.getDsEnvId());
                    if (preEnv != null) {
                        vo.setPreEnvName(preEnv.getEnvName());
                    }
                }
            }
        }

        DmDsDO prodDs = dsMapper.queryDsIdentityById(pair.getProdDsId());
        if (prodDs != null) {
            vo.setProdDsName(prodDs.getInstanceDesc() != null ? prodDs.getInstanceDesc() : prodDs.getInstanceId());
            // additive (task 10-09 R6): expose the prod env id so the v2 submit page can resolve
            // the env's approval channel via the existing fetchTicketParamForSec chain
            vo.setProdEnvId(prodDs.getDsEnvId());
            if (prodDs.getDsEnvId() != null) {
                DmSysEnvDO prodEnv = envMapper.selectById(prodDs.getDsEnvId());
                if (prodEnv != null) {
                    vo.setProdEnvName(prodEnv.getEnvName());
                }
            }
        }

        vo.setProjectId(pair.getProjectId());
        vo.setProjectGroupId(pair.getProjectGroupId());
        if (pair.getProjectId() != null) {
            var ownership = ownershipService.resolveMapping(pair.getProjectId(), pair.getProjectGroupId(), false);
            vo.setProjectName(ownership.getProjectName());
            vo.setProjectGroupName(ownership.getProjectGroupName());
        }

        return vo;
    }

    // ==================== V2 ticket read-only queries ====================

    @Override
    public DmDbPairDO findEnabledByPreDs(long preDsId, String preDbName) {
        if (preDsId <= 0 || StringUtils.isBlank(preDbName)) {
            return null;
        }
        return dbPairDal.pairMapper().selectOne(
            new LambdaQueryWrapper<DmDbPairDO>()
                .eq(DmDbPairDO::getPreDsId, preDsId)
                .eq(DmDbPairDO::getPreDbName, preDbName)
                .eq(DmDbPairDO::getStatus, STATUS_ENABLED));
    }

    @Override
    public List<DbPairVO> availablePairs(String puid, String side, Long projectId, Long projectGroupId) {
        if (projectId == null && projectGroupId == null) return Collections.emptyList();
        if (projectGroupId != null) {
            var ownership = ownershipService.resolve(projectGroupId, true);
            if (projectId != null && !projectId.equals(ownership.getProjectId())) {
                throw ProjectOwnershipService.error("OWNERSHIP_FILTER_CONFLICT");
            }
            projectId = ownership.getProjectId();
        }
        ownershipService.resolveMapping(projectId, projectGroupId, true);
        var query = new LambdaQueryWrapper<DmDbPairDO>()
            .eq(DmDbPairDO::getStatus, STATUS_ENABLED)
            .eq(DmDbPairDO::getProjectId, projectId);
        if (projectGroupId != null) {
            final Long selectedGroupId = projectGroupId;
            query.and(scope -> scope.isNull(DmDbPairDO::getProjectGroupId).or().eq(DmDbPairDO::getProjectGroupId, selectedGroupId));
        } else {
            List<Long> enabledGroups = ownershipService.enabledMappingGroupIds(projectId);
            query.and(scope -> {
                scope.isNull(DmDbPairDO::getProjectGroupId);
                if (!enabledGroups.isEmpty()) scope.or().in(DmDbPairDO::getProjectGroupId, enabledGroups);
            });
        }
        List<DmDbPairDO> pairs = dbPairDal.pairMapper().selectList(query.orderByDesc(DmDbPairDO::getGmtCreate));

        // Match the tenant boundary checked again at submission admission.
        pairs = pairs.stream().filter(pair -> {
            Long dsId = "PRE".equalsIgnoreCase(side) ? pair.getPreDsId() : pair.getProdDsId();
            if (dsId == null) return false;
            DmDsDO ds = dsDal.dsMapper().queryDsIdentityById(dsId);
            return ds != null && Objects.equals(puid, ds.getUid());
        }).collect(Collectors.toList());

        // PRE side requires both preDsId and preDbName; PROD side is always present
        if ("PRE".equalsIgnoreCase(side)) {
            pairs = pairs.stream()
                .filter(p -> p.getPreDsId() != null && StringUtils.isNotBlank(p.getPreDbName()))
                .collect(Collectors.toList());
        }

        if (CollectionUtils.isEmpty(pairs)) {
            return Collections.emptyList();
        }

        return pairs.stream().map(this::toDbPairVO).collect(Collectors.toList());
    }

    @Override
    public Set<Long> prodDsIdsReachableThrough(Collection<Long> authedDsIds) {
        if (CollectionUtils.isEmpty(authedDsIds)) {
            return Collections.emptySet();
        }
        List<DmDbPairDO> pairs = dbPairDal.pairMapper().selectList(
            new LambdaQueryWrapper<DmDbPairDO>()
                .eq(DmDbPairDO::getStatus, STATUS_ENABLED)
                .in(DmDbPairDO::getPreDsId, authedDsIds));
        if (CollectionUtils.isEmpty(pairs)) {
            return Collections.emptySet();
        }
        Set<Long> reachable = new HashSet<>();
        for (DmDbPairDO pair : pairs) {
            if (pair.getPreDsId() != null && authedDsIds.contains(pair.getPreDsId()) && pair.getProdDsId() != null) {
                reachable.add(pair.getProdDsId());
            }
        }
        return reachable;
    }

    @Override
    public List<Long> preDsIdsPairedToProd(long prodDsId) {
        List<DmDbPairDO> pairs = dbPairDal.pairMapper().selectList(
            new LambdaQueryWrapper<DmDbPairDO>()
                .eq(DmDbPairDO::getStatus, STATUS_ENABLED)
                .eq(DmDbPairDO::getProdDsId, prodDsId)
                .isNotNull(DmDbPairDO::getPreDsId));
        if (CollectionUtils.isEmpty(pairs)) {
            return Collections.emptyList();
        }
        return pairs.stream().map(DmDbPairDO::getPreDsId).distinct().collect(Collectors.toList());
    }

}
