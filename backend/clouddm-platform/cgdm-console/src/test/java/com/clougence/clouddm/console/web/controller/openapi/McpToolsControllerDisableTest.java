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
package com.clougence.clouddm.console.web.controller.openapi;

import static org.junit.Assert.fail;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import org.junit.Test;

import com.clougence.clouddm.api.common.exception.ErrorMessageException;
import com.clougence.clouddm.console.web.global.mcp.model.request.McpRequest;
import com.clougence.clouddm.console.web.service.auth.RdpUserService;

import jakarta.servlet.http.HttpServletRequest;

/**
 * Pins the temporary MCP kill switch: while {@code clouddm.mcp.enabled} is false, every JSON-RPC
 * method is rejected before the tenant preference is even read.
 */
public class McpToolsControllerDisableTest {

    @Test
    public void handle_globalSwitchOff_rejectsRequest() {
        McpToolsController controller = new McpToolsController();
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute(RdpUserService.PUID)).thenReturn("puid-test");

        try {
            controller.handle(new McpRequest(), request);
            fail("MCP must be rejected while clouddm.mcp.enabled=false");
        } catch (ErrorMessageException expected) {
            // expected: the global switch rejects before tenant config is read
        }
    }
}