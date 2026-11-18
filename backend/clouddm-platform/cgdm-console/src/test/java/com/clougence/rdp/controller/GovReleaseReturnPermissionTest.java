package com.clougence.rdp.controller;

import static org.junit.Assert.*;
import static org.mockito.Mockito.*;

import org.junit.Before;
import org.junit.Test;
import org.springframework.test.util.ReflectionTestUtils;

import com.clougence.clouddm.api.common.exception.ErrorMessageException;
import com.clougence.clouddm.console.web.global.jwtsession.RequestAuth;
import com.clougence.clouddm.console.web.model.fo.prodrelease.ProdReleaseReturnFO;
import com.clougence.clouddm.console.web.service.auth.RdpUserService;
import com.clougence.clouddm.console.web.service.governance.ProdReleaseService;

import jakarta.servlet.http.HttpServletRequest;

public class GovReleaseReturnPermissionTest {
    private GovReleaseController controller;
    private ProdReleaseService service;
    private HttpServletRequest request;
    private ProdReleaseReturnFO form;

    @Before
    public void setUp() {
        controller = new GovReleaseController();
        service = mock(ProdReleaseService.class);
        request = mock(HttpServletRequest.class);
        ReflectionTestUtils.setField(controller, "prodReleaseService", service);
        when(request.getAttribute(RdpUserService.PUID)).thenReturn("tenant");
        form = new ProdReleaseReturnFO();
        form.setReleaseId(42L);
        form.setReason("autoOps withdrawal event was not synchronized");
    }

    /** JUnit 4.12 has no assertThrows; keep the assertion local instead of bumping the pinned version. */
    private static void assertThrows(Class<? extends Throwable> type, Runnable action) {
        try {
            action.run();
        } catch (Throwable actual) {
            if (type.isInstance(actual)) return;
            fail("Expected " + type.getSimpleName() + " but got " + actual);
            return;
        }
        fail("Expected " + type.getSimpleName() + " but nothing was thrown");
    }

    @Test
    public void endpointEnforcesAdministratorInsideTheMethod() throws Exception {
        // The annotation admits any authenticated session; primary/maintainer is checked in the body so
        // the rejection is an explicit business error instead of a 406 from the auth interceptor.
        var method = GovReleaseController.class.getDeclaredMethod("returnRelease", ProdReleaseReturnFO.class, HttpServletRequest.class);
        assertEquals(RequestAuth.AuthStrategy.RefAnyOnes, method.getAnnotation(RequestAuth.class).strategy());
    }

    @Test
    public void applicantCannotReturnReleaseEvenWhenCallingControllerDirectly() {
        when(request.getAttribute(RdpUserService.UID)).thenReturn("applicant");
        when(request.getAttribute(RdpUserService.IS_MAINTAINER)).thenReturn(false);
        assertThrows(ErrorMessageException.class, () -> controller.returnRelease(form, request));
        verifyNoInteractions(service);
    }

    @Test
    public void missingIdentityCannotReturnRelease() {
        when(request.getAttribute(RdpUserService.IS_MAINTAINER)).thenReturn(true);
        assertThrows(ErrorMessageException.class, () -> controller.returnRelease(form, request));
        verifyNoInteractions(service);
    }

    @Test
    public void missingTenantCannotReturnRelease() {
        when(request.getAttribute(RdpUserService.PUID)).thenReturn(null);
        when(request.getAttribute(RdpUserService.UID)).thenReturn("admin");
        when(request.getAttribute(RdpUserService.IS_MAINTAINER)).thenReturn(true);
        assertThrows(ErrorMessageException.class, () -> controller.returnRelease(form, request));
        verifyNoInteractions(service);
    }

    @Test
    public void primaryCanReturnReleaseWithAuthenticatedTenantAndOperator() {
        when(request.getAttribute(RdpUserService.UID)).thenReturn("tenant");
        assertTrue(controller.returnRelease(form, request).isSuccess());
        verify(service).returnRelease("tenant", "tenant", 42L, form.getReason());
    }

    @Test
    public void maintainerCanReturnReleaseWithAuthenticatedTenantAndOperator() {
        when(request.getAttribute(RdpUserService.UID)).thenReturn("admin");
        when(request.getAttribute(RdpUserService.IS_MAINTAINER)).thenReturn(true);
        assertTrue(controller.returnRelease(form, request).isSuccess());
        verify(service).returnRelease("tenant", "admin", 42L, form.getReason());
    }
}
