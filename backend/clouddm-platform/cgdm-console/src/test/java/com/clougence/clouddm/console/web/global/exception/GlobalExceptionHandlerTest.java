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
package com.clougence.clouddm.console.web.global.exception;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.lang.reflect.Method;

import org.junit.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.servlet.resource.NoResourceFoundException;

import com.clougence.clouddm.api.common.rpc.ResWebData;

/**
 * Pins the expected-404 path: liveness probes fall through to the static-resource handler while
 * the backend runs in initialization / upgrade mode. The response must keep a real 404 status
 * (instead of the generic 200 error envelope) and the handler must not go through
 * {@code logAndSaveExc}, which would log an ERROR stack trace and report to Sentry.
 */
public class GlobalExceptionHandlerTest {

    @Test
    public void handleNoResourceFound_respondsWith404Status() throws Exception {
        Method method = GlobalExceptionHandler.class.getMethod("handleNoResourceFound", NoResourceFoundException.class);
        ResponseStatus responseStatus = method.getAnnotation(ResponseStatus.class);

        assertNotNull("NoResourceFoundException must map to an explicit HTTP status", responseStatus);
        assertEquals(HttpStatus.NOT_FOUND, responseStatus.value());
    }

    @Test
    public void handleNoResourceFound_returnsNotFoundErrorBody() {
        GlobalExceptionHandler handler = new GlobalExceptionHandler();
        NoResourceFoundException exception = mock(NoResourceFoundException.class);
        when(exception.getMessage()).thenReturn("No static resource healthcheck for request '/healthcheck'.");

        ResWebData<?> result = handler.handleNoResourceFound(exception);

        assertEquals("404", result.getCode());
        assertEquals("No static resource healthcheck for request '/healthcheck'.", result.getMsg());
    }
}