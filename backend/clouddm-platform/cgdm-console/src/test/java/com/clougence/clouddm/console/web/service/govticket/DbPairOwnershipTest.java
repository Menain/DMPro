package com.clougence.clouddm.console.web.service.govticket;

import static org.junit.Assert.*;
import static org.mockito.Mockito.*;

import java.util.List;
import org.junit.Before;
import org.junit.Test;
import org.springframework.test.util.ReflectionTestUtils;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.clougence.clouddm.api.common.exception.ErrorMessageException;
import com.clougence.clouddm.console.web.service.dbpair.impl.DbPairServiceImpl;
import com.clougence.clouddm.console.web.service.ownership.ProjectOwnershipService;
import com.clougence.clouddm.console.web.model.fo.dbpair.DbPairListFO;
import com.clougence.clouddm.console.web.model.fo.dbpair.DbPairUpdateFO;
import com.clougence.clouddm.console.web.model.vo.ownership.ProjectOwnershipVO;
import com.clougence.clouddm.platform.dal.access.*;
import com.clougence.clouddm.platform.dal.mapper.dbpair.DmDbPairMapper;
import com.clougence.clouddm.platform.dal.mapper.ownership.*;
import com.clougence.clouddm.platform.dal.model.dbpair.DmDbPairDO;
import com.clougence.clouddm.platform.dal.model.datasource.DmDsDO;
import com.clougence.clouddm.platform.dal.model.ownership.*;

public class DbPairOwnershipTest {
    private static void assertThrows(Class<? extends Throwable> expected, Runnable action) {
        try { action.run(); }
        catch (Throwable failure) {
            if (expected.isInstance(failure)) return;
            throw new AssertionError("Unexpected failure", failure);
        }
        fail("Expected " + expected.getSimpleName());
    }

    private ProjectOwnershipService ownership;
    private DmGovProjectMapper projects;
    private DmGovProjectGroupMapper groups;
    private DmGovProjectDO project;
    private DmGovProjectGroupDO group;
    private DbPairServiceImpl service;
    private DmDbPairMapper pairs;
    private DataSourceDal datasources;

    @Before
    public void setUp() {
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), "pairs"), DmDbPairDO.class);
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), "projects"), DmGovProjectDO.class);
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), "groups"), DmGovProjectGroupDO.class);
        ownership = new ProjectOwnershipService();
        projects = mock(DmGovProjectMapper.class);
        groups = mock(DmGovProjectGroupMapper.class);
        ReflectionTestUtils.setField(ownership, "projectMapper", projects);
        ReflectionTestUtils.setField(ownership, "groupMapper", groups);
        project = new DmGovProjectDO(); project.setId(1L); project.setName("Main"); project.setEnabled(true);
        group = new DmGovProjectGroupDO(); group.setId(11L); group.setProjectId(1L); group.setName("Line"); group.setEnabled(true);
        when(projects.selectById(1L)).thenReturn(project);
        when(groups.selectById(11L)).thenReturn(group);
        when(groups.selectList(any())).thenReturn(List.of(group));
        service = new DbPairServiceImpl();
        DbPairDal dal = mock(DbPairDal.class);
        pairs = mock(DmDbPairMapper.class);
        when(dal.pairMapper()).thenReturn(pairs);
        datasources = mock(DataSourceDal.class, RETURNS_DEEP_STUBS);
        ReflectionTestUtils.setField(service, "dbPairDal", dal);
        ReflectionTestUtils.setField(service, "dsDal", datasources);
        ReflectionTestUtils.setField(service, "systemDal", mock(SystemDal.class, RETURNS_DEEP_STUBS));
        ReflectionTestUtils.setField(service, "ownershipService", ownership);
        DmDsDO ds = new DmDsDO(); ds.setUid("tenant"); ds.setInstanceId("prod");
        when(datasources.dsMapper().queryDsIdentityById(20L)).thenReturn(ds);
        when(datasources.dsMapper().queryDsIdentityById(10L)).thenReturn(ds);
    }

    private DmDbPairDO mapping(Long groupId) {
        DmDbPairDO pair = new DmDbPairDO(); pair.setId(7L); pair.setProjectId(1L); pair.setProjectGroupId(groupId);
        pair.setProdDsId(20L); pair.setProdDbName("prod_db"); pair.setStatus("ENABLED");
        return pair;
    }

    @Test
    public void namesResolveExactlyAndGroupLookupIsRestrictedToMainProject() {
        project.setName("灵启 & 数据");
        group.setName("订单产品线");
        DmGovProjectGroupDO other = new DmGovProjectGroupDO();
        other.setId(22L); other.setProjectId(2L); other.setName(group.getName()); other.setEnabled(true);
        when(projects.selectList(any())).thenAnswer(call -> {
            LambdaQueryWrapper<DmGovProjectDO> query = call.getArgument(0);
            assertTrue(query.getSqlSegment().contains("name ="));
            assertTrue(query.getParamNameValuePairs().containsValue("灵启 & 数据"));
            return List.of(project);
        });
        when(groups.selectList(any())).thenAnswer(call -> {
            LambdaQueryWrapper<DmGovProjectGroupDO> query = call.getArgument(0);
            assertTrue(query.getSqlSegment().contains("project_id ="));
            assertTrue(query.getSqlSegment().contains("name ="));
            assertTrue(query.getParamNameValuePairs().containsValue(1L));
            assertTrue(query.getParamNameValuePairs().containsValue("订单产品线"));
            return List.of(other, group);
        });
        ProjectOwnershipVO selected = ownership.resolveNames(" 灵启 & 数据 ", " 订单产品线 ", false);
        assertEquals(Long.valueOf(1), selected.getProjectId());
        assertEquals(Long.valueOf(11), selected.getProjectGroupId());
        assertEquals("灵启 & 数据", selected.getProjectName());
        assertEquals("订单产品线", selected.getProjectGroupName());
    }

    @Test
    public void missingAndInexactNamesCannotFallBackToAnotherScope() {
        assertThrows(ErrorMessageException.class, () -> ownership.resolveNames(null, "Line", false));
        assertThrows(ErrorMessageException.class, () -> ownership.resolveNames("Main", " ", false));
        verify(projects, never()).selectList(any());
        assertThrows(ErrorMessageException.class, () -> ownership.resolveNames("Missing", "Line", false));
        when(projects.selectList(any())).thenReturn(List.of(project));
        assertThrows(ErrorMessageException.class, () -> ownership.resolveNames("main", "Line", false));
        assertThrows(ErrorMessageException.class, () -> ownership.resolveNames("Main", "line", false));
        when(groups.selectList(any())).thenReturn(List.of());
        assertThrows(ErrorMessageException.class, () -> ownership.resolveNames("Main", "Line", false));
        group.setProjectId(2L);
        when(groups.selectList(any())).thenReturn(List.of(group));
        assertThrows(ErrorMessageException.class, () -> ownership.resolveNames("Main", "Line", false));
    }

    @Test
    public void ambiguousNamesAreRejectedInsteadOfSelectingFirstMatch() {
        DmGovProjectDO duplicate = new DmGovProjectDO(); duplicate.setId(2L); duplicate.setName("Main");
        when(projects.selectList(any())).thenReturn(List.of(project, duplicate));
        assertThrows(ErrorMessageException.class, () -> ownership.resolveNames("Main", "Line", false));
        when(projects.selectList(any())).thenReturn(List.of(project));
        DmGovProjectGroupDO duplicateGroup = new DmGovProjectGroupDO();
        duplicateGroup.setId(12L); duplicateGroup.setProjectId(1L); duplicateGroup.setName("Line");
        when(groups.selectList(any())).thenReturn(List.of(group, duplicateGroup));
        assertThrows(ErrorMessageException.class, () -> ownership.resolveNames("Main", "Line", false));
    }

    @Test
    public void nameReadsPreserveDisabledOwnershipPolicy() {
        when(projects.selectList(any())).thenReturn(List.of(project));
        group.setEnabled(false);
        assertEquals(Long.valueOf(11), ownership.resolveNames("Main", "Line", false).getProjectGroupId());
        assertThrows(ErrorMessageException.class, () -> ownership.resolveNames("Main", "Line", true));
        group.setEnabled(true); project.setEnabled(false);
        assertThrows(ErrorMessageException.class, () -> ownership.resolveNames("Main", "Line", true));
    }

    @Test
    public void sharedMappingWorksForAllSiblingGroupsAndDedicatedMappingOnlyForItsOwnGroup() {
        ProjectOwnershipVO selected = ownership.resolve(11L, true);
        ownership.requireMapping(mapping(null), selected);
        ownership.requireMapping(mapping(11L), selected);
        selected.setProjectGroupId(12L);
        ownership.requireMapping(mapping(null), selected);
        assertThrows(ErrorMessageException.class, () -> ownership.requireMapping(mapping(11L), selected));
        selected.setProjectId(2L);
        assertThrows(ErrorMessageException.class, () -> ownership.requireMapping(mapping(null), selected));
    }

    @Test
    public void missingUnassignedWrongParentAndDisabledOwnershipAreRejected() {
        assertThrows(ErrorMessageException.class, () -> ownership.resolveMapping(null, null, true));
        assertThrows(ErrorMessageException.class, () -> ownership.resolveMapping(2L, 11L, true));
        DmDbPairDO unassigned = mapping(null); unassigned.setProjectId(null);
        assertThrows(ErrorMessageException.class, () -> ownership.requireMapping(unassigned, ownership.resolve(11L, true)));
        ProjectOwnershipVO selected = ownership.resolve(11L, true);
        group.setEnabled(false);
        assertThrows(ErrorMessageException.class, () -> ownership.requireMapping(mapping(11L), selected));
        project.setEnabled(false);
        assertThrows(ErrorMessageException.class, () -> ownership.requireMapping(mapping(null), selected));
        assertEquals("Main", ownership.resolveMapping(1L, 11L, false).getProjectName());
    }

    @Test
    public void updatingDedicatedMappingToSharedPersistsExplicitNullGroup() {
        DmDbPairDO pair = mapping(11L);
        when(pairs.selectById(7L)).thenReturn(pair);
        DbPairUpdateFO fo = new DbPairUpdateFO(); fo.setId(7L); fo.setProjectId(1L); fo.setProjectGroupId(null);
        service.pairUpdate("tenant", "admin", fo);
        verify(pairs).updateById(pair);
        assertNull(pair.getProjectGroupId());
        String update = TableInfoHelper.getTableInfo(DmDbPairDO.class).getAllSqlSet(false, "et.");
        // An optional group must be clearable even under MyBatis' default NOT_NULL strategy.
        String groupAssignment = update.substring(update.indexOf("project_group_id="));
        assertTrue(groupAssignment.startsWith("project_group_id=#{et.projectGroupId}"));
    }

    @Test
    public void noOwnershipReturnsNoCandidatesAndConflictingFiltersFailBeforeQuery() {
        assertTrue(service.availablePairs("tenant", "PROD", null, null).isEmpty());
        assertThrows(ErrorMessageException.class, () -> service.availablePairs("tenant", "PROD", 2L, 11L));
        verifyNoInteractions(pairs);
    }

    @Test
    public void groupQueryIncludesSharedMappingsAndParentQueryRestrictsToEnabledGroups() {
        when(pairs.selectList(any())).thenAnswer(call -> {
            LambdaQueryWrapper<DmDbPairDO> query = call.getArgument(0);
            String sql = query.getSqlSegment();
            assertTrue(sql.contains("project_id ="));
            assertTrue(sql.contains("project_group_id IS NULL OR"));
            assertTrue(query.getParamNameValuePairs().containsValue(1L));
            assertTrue(query.getParamNameValuePairs().containsValue(11L));
            assertTrue(query.getParamNameValuePairs().containsValue("ENABLED"));
            return List.of(mapping(null));
        });
        assertEquals(1, service.availablePairs("tenant", "PROD", 1L, 11L).size());
        assertEquals(1, service.availablePairs("tenant", "PROD", 1L, null).size());
    }

    @Test
    public void preCandidatesRequirePreEndpointAndCandidatesExcludeOtherTenant() {
        DmDbPairDO prodOnly = mapping(null);
        DmDbPairDO full = mapping(11L); full.setId(8L); full.setPreDsId(10L); full.setPreDbName("pre_db");
        when(pairs.selectList(any())).thenReturn(List.of(prodOnly, full));
        assertEquals(1, service.availablePairs("tenant", "PRE", 1L, 11L).size());
        assertEquals(2, service.availablePairs("tenant", "PROD", 1L, 11L).size());
        assertTrue(service.availablePairs("other-tenant", "PROD", 1L, 11L).isEmpty());
    }

    @Test
    public void managementSearchMatchesOwnershipNames() {
        when(pairs.selectList(any())).thenReturn(List.of(mapping(11L)));
        DbPairListFO fo = new DbPairListFO(); fo.setKeyword("line");
        assertEquals(1, service.pairList("tenant", fo).size());
        fo.setKeyword("MAIN"); assertEquals(1, service.pairList("tenant", fo).size());
        fo.setKeyword("absent"); assertTrue(service.pairList("tenant", fo).isEmpty());
    }
}
