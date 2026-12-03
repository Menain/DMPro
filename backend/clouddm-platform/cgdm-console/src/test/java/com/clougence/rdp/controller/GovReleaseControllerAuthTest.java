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
package com.clougence.rdp.controller;

import static org.junit.Assert.*;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.lang.reflect.Method;

import org.junit.Test;

import com.clougence.clouddm.console.web.controller.openapi.DbChangeOpenApi;
import com.clougence.clouddm.console.web.global.jwtsession.RequestAuth;
import com.clougence.clouddm.console.web.global.mcp.model.McpTool;
import com.clougence.clouddm.console.web.model.fo.prodrelease.ProdReleaseCancelFO;
import com.clougence.clouddm.console.web.model.fo.prodrelease.ProdReleaseResubmitFO;
import com.clougence.clouddm.console.web.model.fo.prodrelease.ProdReleaseReturnFO;

/**
 * Auth annotation reflection tests for the new R1-R4 release endpoints.
 * Verifies @RequestAuth strategies and @McpTool presence match the design.
 */
public class GovReleaseControllerAuthTest {

    @Test
    public void consoleAndGovernanceControllersCanBeScannedTogether() {
        var registry = new org.springframework.beans.factory.support.DefaultListableBeanFactory();
        var scanner = new org.springframework.context.annotation.ClassPathBeanDefinitionScanner(registry, false);
        scanner.addIncludeFilter(new org.springframework.core.type.filter.AnnotationTypeFilter(
            org.springframework.web.bind.annotation.RestController.class));
        scanner.scan("com.clougence.clouddm.console.web.controller", "com.clougence.rdp.controller");

        assertEquals(com.clougence.clouddm.console.web.controller.system.SqlExecutionController.class.getName(),
            registry.getBeanDefinition("sqlExecutionManagementController").getBeanClassName());
        assertEquals(SqlExecutionController.class.getName(),
            registry.getBeanDefinition("sqlExecutionController").getBeanClassName());
    }

    @Test
    public void executionManagementRequiresAdministratorOnEveryEndpoint() {
        var controller = com.clougence.clouddm.console.web.controller.system.SqlExecutionController.class;
        int endpoints = 0;
        for (Method method : controller.getDeclaredMethods()) {
            if (method.getAnnotation(org.springframework.web.bind.annotation.PostMapping.class) == null) continue;
            endpoints++;
            assertEquals(RequestAuth.AuthStrategy.RefPrimaryOrMaintainer, method.getAnnotation(RequestAuth.class).strategy());
        }
        assertEquals(3, endpoints);
    }

    @Test
    public void executionConcurrencyValidatesBoundsAndRejectsMissingValue() {
        try (var factory = jakarta.validation.Validation.buildDefaultValidatorFactory()) {
            var validator = factory.getValidator();
            var form = new com.clougence.clouddm.console.web.controller.system.SqlExecutionController.ConcurrencyFO();
            assertFalse(validator.validate(form).isEmpty());
            form.setQueueCapacity(200);
            form.setGhostConcurrency(2);
            for (int limit : new int[]{0, -1, Integer.MIN_VALUE}) {
                form.setConcurrency(limit);
                assertFalse(validator.validate(form).isEmpty());
            }
            for (int limit : new int[]{1, 15, 20, 21, 30, 100, Integer.MAX_VALUE}) {
                form.setConcurrency(limit);
                assertTrue(validator.validate(form).isEmpty());
            }
            for (int capacity : new int[]{0, 10001, -1}) {
                form.setQueueCapacity(capacity);
                assertFalse(validator.validate(form).isEmpty());
            }
            for (int capacity : new int[]{1, 200, 10000}) {
                form.setQueueCapacity(capacity);
                assertTrue(validator.validate(form).isEmpty());
            }
            for (int limit : new int[]{0, 201, -1}) {
                form.setGhostConcurrency(limit);
                assertFalse(validator.validate(form).isEmpty());
            }
            for (int limit : new int[]{1, 2, 200}) {
                form.setGhostConcurrency(limit);
                assertTrue(validator.validate(form).isEmpty());
            }
        }
    }

    @Test
    public void executionConcurrencyWritesSystemRootSettingAndAudit() {
        var controller = new com.clougence.clouddm.console.web.controller.system.SqlExecutionController();
        var auth = org.mockito.Mockito.mock(com.clougence.clouddm.platform.dal.access.AuthDal.class);
        var configs = org.mockito.Mockito.mock(com.clougence.clouddm.console.web.component.config.UserConfigService.class);
        var audit = org.mockito.Mockito.mock(com.clougence.rdp.service.RdpOpAuditService.class);
        var request = org.mockito.Mockito.mock(jakarta.servlet.http.HttpServletRequest.class);
        var root = new com.clougence.clouddm.platform.dal.model.auth.DmAuthUserDO();
        root.setUid("system-root");
        org.mockito.Mockito.when(auth.queryRootUser()).thenReturn(root);
        org.mockito.Mockito.when(request.getAttribute("puid")).thenReturn("tenant");
        org.mockito.Mockito.when(request.getAttribute("uid")).thenReturn("admin");
        org.mockito.Mockito.when(configs.upsertConfigValue(org.mockito.ArgumentMatchers.eq("system-root"), org.mockito.ArgumentMatchers.any()))
            .thenReturn(java.util.List.of());
        org.springframework.test.util.ReflectionTestUtils.setField(controller, "authDal", auth);
        org.springframework.test.util.ReflectionTestUtils.setField(controller, "userConfigService", configs);
        org.springframework.test.util.ReflectionTestUtils.setField(controller, "auditService", audit);
        var form = new com.clougence.clouddm.console.web.controller.system.SqlExecutionController.ConcurrencyFO();
        form.setConcurrency(5);
        form.setQueueCapacity(300);
        form.setGhostConcurrency(4);
        assertTrue(controller.configure(form, request).isSuccess());
        var capture = org.mockito.ArgumentCaptor.forClass(com.clougence.clouddm.console.web.model.fo.UpsertUserConfigFO.class);
        org.mockito.Mockito.verify(configs).upsertConfigValue(org.mockito.ArgumentMatchers.eq("system-root"), capture.capture());
        assertEquals("5", capture.getValue().getUpdateConfigs().get("sqlExecutionConcurrency"));
        assertEquals("300", capture.getValue().getUpdateConfigs().get("sqlExecutionQueueCapacity"));
        assertEquals("4", capture.getValue().getUpdateConfigs().get("ghostExecutionConcurrency"));
        org.mockito.Mockito.verify(audit).logAndAddOperationAudit(org.mockito.ArgumentMatchers.eq("tenant"), org.mockito.ArgumentMatchers.eq("admin"),
            org.mockito.ArgumentMatchers.isNull(), org.mockito.ArgumentMatchers.isNull(), org.mockito.ArgumentMatchers.eq("admin"),
            org.mockito.ArgumentMatchers.anyList(), org.mockito.ArgumentMatchers.eq(com.clougence.clouddm.platform.dal.model.monitor.SecurityLevel.HIGH),
            org.mockito.ArgumentMatchers.eq(com.clougence.clouddm.platform.dal.model.monitor.AuditType.UPDATE_SYSTEM_CONFIG),
            org.mockito.ArgumentMatchers.eq(com.clougence.clouddm.platform.dal.model.ResourceType.ACCOUNT));
    }

    @Test
    public void executionLoadCannotProbeAnotherTenantsDatasource() {
        var controller = new com.clougence.clouddm.console.web.controller.system.SqlExecutionController();
        var dsDal = org.mockito.Mockito.mock(com.clougence.clouddm.platform.dal.access.DataSourceDal.class);
        var dsMapper = org.mockito.Mockito.mock(com.clougence.clouddm.platform.dal.mapper.datasource.DmDsMapper.class);
        var status = org.mockito.Mockito.mock(com.clougence.clouddm.api.sidecar.status.WorkerStatusRService.class);
        var request = org.mockito.Mockito.mock(jakarta.servlet.http.HttpServletRequest.class);
        org.mockito.Mockito.when(request.getAttribute("puid")).thenReturn("tenant");
        org.mockito.Mockito.when(dsDal.dsMapper()).thenReturn(dsMapper);
        org.mockito.Mockito.when(dsMapper.listByOwnerAndIds("tenant", java.util.List.of(7L))).thenReturn(java.util.List.of());
        org.springframework.test.util.ReflectionTestUtils.setField(controller, "dsDal", dsDal);
        org.springframework.test.util.ReflectionTestUtils.setField(controller, "workerStatus", status);
        var form = new com.clougence.clouddm.console.web.controller.system.SqlExecutionController.DatasourceFO();
        form.setDsId(7L);
        assertThrows(com.clougence.clouddm.api.common.exception.ErrorMessageException.class, () -> controller.databaseLoad(form, request));
        org.mockito.Mockito.verifyNoInteractions(status);
    }

    @Test
    public void create_hasRefAnyOnes() throws Exception {
        Method method = GovReleaseController.class.getDeclaredMethod("create",
            com.clougence.clouddm.console.web.model.fo.prodrelease.ProdReleaseCreateFO.class,
            jakarta.servlet.http.HttpServletRequest.class);
        RequestAuth auth = method.getAnnotation(RequestAuth.class);
        assertNotNull("create must have @RequestAuth", auth);
        assertEquals("create must use RefAnyOnes (R1: open to all)",
            RequestAuth.AuthStrategy.RefAnyOnes, auth.strategy());
    }

    @Test
    public void returnRelease_admitsAnyAuthenticatedSessionWithInMethodAdminCheck() throws Exception {
        Method method = GovReleaseController.class.getDeclaredMethod("returnRelease",
            ProdReleaseReturnFO.class, jakarta.servlet.http.HttpServletRequest.class);
        RequestAuth auth = method.getAnnotation(RequestAuth.class);
        assertNotNull("returnRelease must have @RequestAuth", auth);
        // 主账号/维护者由方法体内的业务校验判定，以便返回明确业务错误而不是认证拦截器的 406。
        assertEquals("returnRelease admits any authenticated session (admin/primary checked in method)",
            RequestAuth.AuthStrategy.RefAnyOnes, auth.strategy());
    }

    @Test
    public void resubmit_hasRefAnyOnes() throws Exception {
        Method method = GovReleaseController.class.getDeclaredMethod("resubmit",
            ProdReleaseResubmitFO.class, jakarta.servlet.http.HttpServletRequest.class);
        RequestAuth auth = method.getAnnotation(RequestAuth.class);
        assertNotNull("resubmit must have @RequestAuth", auth);
        assertEquals("resubmit must use RefAnyOnes (applicant self-service)",
            RequestAuth.AuthStrategy.RefAnyOnes, auth.strategy());
    }

    @Test
    public void cancelRelease_hasRefAnyOnes() throws Exception {
        Method method = GovReleaseController.class.getDeclaredMethod("cancelRelease",
            ProdReleaseCancelFO.class, jakarta.servlet.http.HttpServletRequest.class);
        RequestAuth auth = method.getAnnotation(RequestAuth.class);
        assertNotNull("cancelRelease must have @RequestAuth", auth);
        assertEquals("cancelRelease must use RefAnyOnes (applicant self-service)",
            RequestAuth.AuthStrategy.RefAnyOnes, auth.strategy());
    }

    @Test
    public void retryStmt_hasRefPrimaryOrMaintainer() throws Exception {
        Method method = GovReleaseController.class.getDeclaredMethod("retryStmt",
            com.clougence.clouddm.console.web.model.fo.prodrelease.ProdReleaseRetryStmtFO.class,
            jakarta.servlet.http.HttpServletRequest.class);
        RequestAuth auth = method.getAnnotation(RequestAuth.class);
        assertNotNull("retryStmt must have @RequestAuth", auth);
        assertEquals("retryStmt must use RefPrimaryOrMaintainer (D4: not relaxed)",
            RequestAuth.AuthStrategy.RefPrimaryOrMaintainer, auth.strategy());
    }

    @Test
    public void openApiReleaseReturn_hasIgnoreAndMcpTool() throws Exception {
        Method method = DbChangeOpenApi.class.getDeclaredMethod("releaseReturn",
            com.clougence.clouddm.console.web.model.fo.openapi.DbChangeReleaseReturnFO.class,
            jakarta.servlet.http.HttpServletRequest.class);
        RequestAuth auth = method.getAnnotation(RequestAuth.class);
        assertNotNull("releaseReturn must have @RequestAuth", auth);
        assertEquals("releaseReturn must use Ignore (openapi convention)",
            RequestAuth.AuthStrategy.Ignore, auth.strategy());
        McpTool mcpTool = method.getAnnotation(McpTool.class);
        assertNotNull("releaseReturn must have @McpTool", mcpTool);
    }
}
