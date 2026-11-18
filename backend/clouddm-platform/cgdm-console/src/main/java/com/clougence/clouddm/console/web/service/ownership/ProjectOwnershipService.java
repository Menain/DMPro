package com.clougence.clouddm.console.web.service.ownership;

import java.util.Map;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Objects;
import java.util.Collections;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.beans.BeanUtils;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.transaction.annotation.Transactional;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.clougence.clouddm.api.common.exception.ErrorMessageException;
import com.clougence.clouddm.console.web.global.i18n.DmI18nUtils;
import com.clougence.clouddm.console.web.component.approval.model.ApprovalMO;
import com.clougence.clouddm.console.web.model.fo.ownership.OwnershipConfigFO;
import com.clougence.clouddm.console.web.model.fo.ownership.OwnershipFilterFO;
import com.clougence.clouddm.console.web.model.vo.ownership.ProjectOwnershipVO;
import com.clougence.clouddm.platform.dal.mapper.ownership.DmGovProjectMapper;
import com.clougence.clouddm.platform.dal.mapper.ownership.DmGovProjectGroupMapper;
import com.clougence.clouddm.platform.dal.mapper.approval.DmApprovalMapper;
import com.clougence.clouddm.platform.dal.model.ownership.DmGovProjectDO;
import com.clougence.clouddm.platform.dal.model.ownership.DmGovProjectGroupDO;
import com.clougence.clouddm.platform.dal.model.approval.DmApprovalDO;
import com.clougence.utils.JsonUtils;
import jakarta.annotation.Resource;

@Service
public class ProjectOwnershipService {
    @Resource private DmGovProjectMapper projectMapper;
    @Resource private DmGovProjectGroupMapper groupMapper;
    @Resource private DmApprovalMapper approvalMapper;

    public Map<String, Object> dictionary() {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("projects", projectMapper.selectList(new LambdaQueryWrapper<DmGovProjectDO>().orderByAsc(DmGovProjectDO::getId)));
        result.put("groups", groupMapper.selectList(new LambdaQueryWrapper<DmGovProjectGroupDO>().orderByAsc(DmGovProjectGroupDO::getId)));
        return result;
    }

    @Transactional(rollbackFor = Throwable.class)
    public void saveProject(OwnershipConfigFO fo) {
        if (fo.getId() != null && projectMapper.selectById(fo.getId()) == null) {
            throw error("OWNERSHIP_NOT_FOUND");
        }
        DmGovProjectDO row = new DmGovProjectDO();
        row.setId(fo.getId());
        row.setCode(fo.getCode().trim());
        row.setName(fo.getName().trim());
        row.setEnabled(fo.getEnabled());
        try {
            if (row.getId() == null) projectMapper.insert(row);
            else projectMapper.updateById(row);
        } catch (DuplicateKeyException e) {
            throw error("OWNERSHIP_DUPLICATE");
        }
    }

    @Transactional(rollbackFor = Throwable.class)
    public void saveGroup(OwnershipConfigFO fo) {
        if (fo.getProjectId() == null || projectMapper.selectById(fo.getProjectId()) == null) {
            throw error("OWNERSHIP_NOT_FOUND");
        }
        if (fo.getId() != null) {
            DmGovProjectGroupDO current = groupMapper.selectById(fo.getId());
            if (current == null) throw error("OWNERSHIP_NOT_FOUND");
            // A stable group ID always identifies the same parent project.
            if (!Objects.equals(current.getProjectId(), fo.getProjectId())) throw error("OWNERSHIP_PARENT_IMMUTABLE");
        }
        DmGovProjectGroupDO row = new DmGovProjectGroupDO();
        row.setId(fo.getId());
        row.setProjectId(fo.getProjectId());
        row.setCode(fo.getCode().trim());
        row.setName(fo.getName().trim());
        row.setEnabled(fo.getEnabled());
        try {
            if (row.getId() == null) groupMapper.insert(row);
            else groupMapper.updateById(row);
        } catch (DuplicateKeyException e) {
            throw error("OWNERSHIP_DUPLICATE");
        }
    }

    public ProjectOwnershipVO resolve(Long groupId, boolean requireEnabled) {
        if (groupId == null) {
            throw error("OWNERSHIP_REQUIRED");
        }
        DmGovProjectGroupDO group = groupMapper.selectById(groupId);
        if (group == null) throw error("OWNERSHIP_NOT_FOUND");
        DmGovProjectDO project = projectMapper.selectById(group.getProjectId());
        if (project == null) throw error("OWNERSHIP_NOT_FOUND");
        return toOwnership(project, group, requireEnabled);
    }

    /** Exact current names; group names are resolved only within the selected project. */
    public ProjectOwnershipVO resolveNames(String projectName, String projectGroupName, boolean requireEnabled) {
        if (projectName == null || projectName.trim().isEmpty()
                || projectGroupName == null || projectGroupName.trim().isEmpty()) {
            throw error("OWNERSHIP_REQUIRED");
        }
        String parentName = projectName.trim();
        String groupName = projectGroupName.trim();
        // Enforce exact names even when the database collation is case/accent insensitive.
        List<DmGovProjectDO> projects = projectMapper.selectList(new LambdaQueryWrapper<DmGovProjectDO>()
            .eq(DmGovProjectDO::getName, parentName)).stream()
            .filter(row -> parentName.equals(row.getName())).toList();
        if (projects.isEmpty()) throw error("OWNERSHIP_NOT_FOUND");
        if (projects.size() != 1) throw error("OWNERSHIP_NAME_AMBIGUOUS");
        DmGovProjectDO project = projects.get(0);
        List<DmGovProjectGroupDO> groups = groupMapper.selectList(new LambdaQueryWrapper<DmGovProjectGroupDO>()
            .eq(DmGovProjectGroupDO::getProjectId, project.getId())
            .eq(DmGovProjectGroupDO::getName, groupName)).stream()
            .filter(row -> Objects.equals(project.getId(), row.getProjectId()) && groupName.equals(row.getName())).toList();
        if (groups.isEmpty()) throw error("OWNERSHIP_NOT_FOUND");
        if (groups.size() != 1) throw error("OWNERSHIP_NAME_AMBIGUOUS");
        return toOwnership(project, groups.get(0), requireEnabled);
    }

    private ProjectOwnershipVO toOwnership(DmGovProjectDO project, DmGovProjectGroupDO group, boolean requireEnabled) {
        if (requireEnabled && (!Boolean.TRUE.equals(group.getEnabled()) || !Boolean.TRUE.equals(project.getEnabled()))) {
            throw error("OWNERSHIP_DISABLED");
        }
        ProjectOwnershipVO vo = new ProjectOwnershipVO();
        vo.setProjectId(project.getId());
        vo.setProjectName(project.getName());
        vo.setProjectGroupId(group.getId());
        vo.setProjectGroupName(group.getName());
        vo.setProjectEnabled(project.getEnabled());
        vo.setGroupEnabled(group.getEnabled());
        return vo;
    }

    /** Mapping ownership can stop at the main project; ticket ownership still requires a group. */
    public ProjectOwnershipVO resolveMapping(Long projectId, Long groupId, boolean requireEnabled) {
        if (projectId == null) throw error("DB_PAIR_PROJECT_REQUIRED");
        if (groupId != null) {
            ProjectOwnershipVO vo = resolve(groupId, requireEnabled);
            if (!projectId.equals(vo.getProjectId())) throw error("OWNERSHIP_FILTER_CONFLICT");
            return vo;
        }
        DmGovProjectDO project = projectMapper.selectById(projectId);
        if (project == null) throw error("OWNERSHIP_NOT_FOUND");
        if (requireEnabled && !Boolean.TRUE.equals(project.getEnabled())) throw error("OWNERSHIP_DISABLED");
        ProjectOwnershipVO vo = new ProjectOwnershipVO();
        vo.setProjectId(project.getId()); vo.setProjectName(project.getName()); vo.setProjectEnabled(project.getEnabled());
        return vo;
    }

    public List<Long> enabledMappingGroupIds(Long projectId) {
        return groupMapper.selectList(new LambdaQueryWrapper<DmGovProjectGroupDO>()
            .eq(DmGovProjectGroupDO::getProjectId, projectId).eq(DmGovProjectGroupDO::getEnabled, true))
            .stream().map(DmGovProjectGroupDO::getId).collect(Collectors.toList());
    }

    public void requireMapping(com.clougence.clouddm.platform.dal.model.dbpair.DmDbPairDO pair, ProjectOwnershipVO ownership) {
        if (pair == null || ownership == null || pair.getProjectId() == null
            || !Objects.equals(pair.getProjectId(), ownership.getProjectId())
            || (pair.getProjectGroupId() != null && !Objects.equals(pair.getProjectGroupId(), ownership.getProjectGroupId()))) {
            throw error("DB_PAIR_OWNERSHIP_MISMATCH");
        }
        resolveMapping(pair.getProjectId(), pair.getProjectGroupId(), true);
    }

    public void assign(DmApprovalDO ticket, ApprovalMO mo, ProjectOwnershipVO ownership) {
        ticket.setProjectGroupId(ownership.getProjectGroupId());
        mo.setProjectId(ownership.getProjectId());
        mo.setProjectName(ownership.getProjectName());
        mo.setProjectGroupName(ownership.getProjectGroupName());
    }

    public ProjectOwnershipVO snapshot(DmApprovalDO ticket) {
        ProjectOwnershipVO vo = new ProjectOwnershipVO();
        vo.setProjectGroupId(ticket.getProjectGroupId());
        if (ticket.getProjectGroupId() != null) {
            ApprovalMO mo = JsonUtils.toObj(ticket.getTicketInfo(), ApprovalMO.class);
            if (mo != null) {
                vo.setProjectId(mo.getProjectId());
                vo.setProjectName(mo.getProjectName());
                vo.setProjectGroupName(mo.getProjectGroupName());
            }
        }
        return vo;
    }

    public void project(DmApprovalDO ticket, Object target) {
        BeanUtils.copyProperties(snapshot(ticket), target);
    }

    /** Null means no filter. Empty means no candidates; callers must not issue IN (). */
    public List<Long> candidateTicketIds(OwnershipFilterFO filter) {
        if (filter == null) return null;
        boolean unassigned = Boolean.TRUE.equals(filter.getUnassignedOnly());
        Long parent = filter.getProjectId();
        Long group = filter.getProjectGroupId();
        if (unassigned && (parent != null || group != null)) throw error("OWNERSHIP_FILTER_CONFLICT");
        if (!unassigned && parent == null && group == null) return null;
        if (group != null) {
            ProjectOwnershipVO ownership = resolve(group, false);
            if (parent != null && !parent.equals(ownership.getProjectId())) throw error("OWNERSHIP_FILTER_CONFLICT");
        }
        LambdaQueryWrapper<DmApprovalDO> query = new LambdaQueryWrapper<>();
        query.select(DmApprovalDO::getId);
        if (unassigned) query.isNull(DmApprovalDO::getProjectGroupId);
        else if (group != null) query.eq(DmApprovalDO::getProjectGroupId, group);
        else {
            List<Long> ids = groupMapper.selectList(new LambdaQueryWrapper<DmGovProjectGroupDO>()
                .eq(DmGovProjectGroupDO::getProjectId, parent)).stream().map(DmGovProjectGroupDO::getId).collect(Collectors.toList());
            if (ids.isEmpty()) return Collections.emptyList();
            query.in(DmApprovalDO::getProjectGroupId, ids);
        }
        return approvalMapper.selectList(query).stream().map(DmApprovalDO::getId).collect(Collectors.toList());
    }

    public static ErrorMessageException error(String key) {
        return new ErrorMessageException(DmI18nUtils.getMessage(key));
    }
}
