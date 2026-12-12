package com.clougence.clouddm.console.web.service.opsdefaults.impl;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.fail;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import org.junit.Before;
import org.junit.Test;
import org.springframework.test.util.ReflectionTestUtils;

import com.clougence.clouddm.api.common.exception.ErrorMessageException;
import com.clougence.clouddm.console.web.model.vo.ops.OpsDiagnosticsDefaultsVO;
import com.clougence.clouddm.platform.dal.access.AuthDal;
import com.clougence.clouddm.platform.dal.access.DataSourceDal;
import com.clougence.clouddm.platform.dal.access.SystemDal;
import com.clougence.clouddm.platform.dal.mapper.datasource.DmDsMapper;
import com.clougence.clouddm.platform.dal.mapper.system.DmSysUserConfMapper;
import com.clougence.clouddm.platform.dal.model.datasource.DmDsDO;
import com.clougence.clouddm.platform.dal.model.system.DmSysUserConfDO;
import com.clougence.utils.JsonUtils;

public class OpsDefaultsServiceImplTest {

    private SystemDal             systemDal;
    private DmSysUserConfMapper   userConfMapper;
    private DataSourceDal         dsDal;
    private DmDsMapper            dsMapper;
    private OpsDefaultsServiceImpl service;

    @Before
    public void setUp() {
        systemDal = mock(SystemDal.class);
        userConfMapper = mock(DmSysUserConfMapper.class);
        dsDal = mock(DataSourceDal.class);
        dsMapper = mock(DmDsMapper.class);
        when(systemDal.userConfMapper()).thenReturn(userConfMapper);
        when(dsDal.dsMapper()).thenReturn(dsMapper);
        service = new OpsDefaultsServiceImpl();
        ReflectionTestUtils.setField(service, "systemDal", systemDal);
        ReflectionTestUtils.setField(service, "dsDal", dsDal);
    }

    @Test
    public void getDefaults_absentRow_returnsEmpty() {
        when(userConfMapper.queryByUidAndConfigName(AuthDal.ROOT_USER_UID, OpsDefaultsServiceImpl.CONFIG_NAME)).thenReturn(null);

        OpsDiagnosticsDefaultsVO defaults = service.getDefaults();

        assertNull(defaults.getSlowSqlDsId());
        assertNull(defaults.getSlowSqlTimeRangeMinutes());
        assertNull(defaults.getSessionDsId());
        assertNull(defaults.getLockAnalysisDsId());
        assertNull(defaults.getSpaceDsId());
    }

    @Test
    public void getDefaults_parsesStoredJson() {
        OpsDiagnosticsDefaultsVO stored = new OpsDiagnosticsDefaultsVO();
        stored.setSlowSqlDsId(11L);
        stored.setSlowSqlTimeRangeMinutes(1440);
        stored.setSessionDsId(12L);
        stored.setLockAnalysisDsId(13L);
        stored.setSpaceDsId(14L);
        DmSysUserConfDO row = new DmSysUserConfDO();
        row.setConfigValue(JsonUtils.toJson(stored));
        when(userConfMapper.queryByUidAndConfigName(AuthDal.ROOT_USER_UID, OpsDefaultsServiceImpl.CONFIG_NAME)).thenReturn(row);

        OpsDiagnosticsDefaultsVO defaults = service.getDefaults();

        assertEquals(Long.valueOf(11L), defaults.getSlowSqlDsId());
        assertEquals(Integer.valueOf(1440), defaults.getSlowSqlTimeRangeMinutes());
        assertEquals(Long.valueOf(12L), defaults.getSessionDsId());
        assertEquals(Long.valueOf(13L), defaults.getLockAnalysisDsId());
        assertEquals(Long.valueOf(14L), defaults.getSpaceDsId());
    }

    @Test
    public void saveDefaults_invalidDatasource_rejected() {
        OpsDiagnosticsDefaultsVO defaults = new OpsDiagnosticsDefaultsVO();
        defaults.setSlowSqlDsId(99L);
        when(dsMapper.queryDsIdentityById(99L)).thenReturn(null);

        try {
            service.saveDefaults(defaults);
            fail("expected ErrorMessageException");
        } catch (ErrorMessageException expected) {
            // expected
        }
        verify(userConfMapper, never()).insertUserConfig(anyString(), anyString(), anyString());
        verify(userConfMapper, never()).updateUserConfig(anyString(), anyString(), anyString());
    }

    @Test
    public void saveDefaults_invalidTimeRange_rejected() {
        OpsDiagnosticsDefaultsVO defaults = new OpsDiagnosticsDefaultsVO();
        defaults.setSlowSqlTimeRangeMinutes(7);

        try {
            service.saveDefaults(defaults);
            fail("expected ErrorMessageException");
        } catch (ErrorMessageException expected) {
            // expected
        }
        verify(userConfMapper, never()).insertUserConfig(anyString(), anyString(), anyString());
    }

    @Test
    public void saveDefaults_insertsWhenAbsent() {
        OpsDiagnosticsDefaultsVO defaults = new OpsDiagnosticsDefaultsVO();
        defaults.setSlowSqlDsId(11L);
        defaults.setSlowSqlTimeRangeMinutes(1440);
        when(dsMapper.queryDsIdentityById(11L)).thenReturn(new DmDsDO());
        when(userConfMapper.queryByUidAndConfigName(AuthDal.ROOT_USER_UID, OpsDefaultsServiceImpl.CONFIG_NAME)).thenReturn(null);

        service.saveDefaults(defaults);

        verify(userConfMapper).insertUserConfig(eq(AuthDal.ROOT_USER_UID), eq(OpsDefaultsServiceImpl.CONFIG_NAME),
            eq(JsonUtils.toJson(defaults)));
        verify(userConfMapper, never()).updateUserConfig(anyString(), anyString(), anyString());
    }

    @Test
    public void saveDefaults_updatesWhenPresent() {
        OpsDiagnosticsDefaultsVO defaults = new OpsDiagnosticsDefaultsVO();
        defaults.setSpaceDsId(14L);
        when(dsMapper.queryDsIdentityById(14L)).thenReturn(new DmDsDO());
        when(userConfMapper.queryByUidAndConfigName(AuthDal.ROOT_USER_UID, OpsDefaultsServiceImpl.CONFIG_NAME))
            .thenReturn(new DmSysUserConfDO());

        service.saveDefaults(defaults);

        verify(userConfMapper).updateUserConfig(eq(AuthDal.ROOT_USER_UID), eq(OpsDefaultsServiceImpl.CONFIG_NAME),
            eq(JsonUtils.toJson(defaults)));
        verify(userConfMapper, never()).insertUserConfig(anyString(), anyString(), anyString());
    }
}