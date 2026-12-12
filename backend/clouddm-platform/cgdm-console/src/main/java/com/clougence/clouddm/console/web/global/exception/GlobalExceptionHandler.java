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
package com.clougence.clouddm.console.web.global.exception;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

import org.springframework.context.support.DefaultMessageSourceResolvable;
import org.springframework.http.HttpStatus;
import org.springframework.validation.ObjectError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.ResponseBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.web.servlet.resource.NoResourceFoundException;

import com.clougence.clouddm.api.common.exception.ConsoleRuntimeException;
import com.clougence.clouddm.api.common.exception.DmErrorCode;
import com.clougence.clouddm.api.common.exception.ErrorMessageException;
import com.clougence.clouddm.api.common.rpc.ResWebData;
import com.clougence.clouddm.api.common.rpc.ResWebDataUtils;
import com.clougence.clouddm.console.web.global.i18n.DmI18nUtils;
import com.clougence.clouddm.console.web.global.handler.RequestLogContext;
import com.clougence.clouddm.console.web.component.auth.DmUserService;
import com.clougence.clouddm.sdk.model.exception.ThirdPartyApiException;
import com.clougence.utils.ExceptionUtils;
import com.clougence.utils.JsonUtils;

import io.sentry.Sentry;
import lombok.extern.slf4j.Slf4j;

/**
 * @author bucketli 2021/1/29 11:20
 */
@ControllerAdvice
@Slf4j
public class GlobalExceptionHandler {

    /**
     * Missing static resource / unmapped path. This is expected in initialization and upgrade
     * mode: there are no business controllers yet, so liveness probes such as
     * {@code GET /healthcheck} fall through to the static-resource handler. Keep it at DEBUG and
     * out of Sentry so expected 404 probes do not flood the error log with stack traces, and let
     * the response carry a real 404 status so probes can still tell "not ready" from "ready".
     */
    @ExceptionHandler(value = NoResourceFoundException.class)
    @ResponseStatus(HttpStatus.NOT_FOUND)
    @ResponseBody
    public ResWebData<?> handleNoResourceFound(NoResourceFoundException e) {
        var attributes = RequestContextHolder.getRequestAttributes();
        if (attributes instanceof ServletRequestAttributes servlet) {
            var request = servlet.getRequest();
            log.debug("[HttpRequest] resource not found, method={}, path={}", request.getMethod(),
                RequestLogContext.text(request.getRequestURI()));
        } else {
            log.debug("[HttpRequest] resource not found, msg:{}", ExceptionUtils.getRootCauseMessage(e));
        }
        return ResWebDataUtils.buildError(String.valueOf(HttpStatus.NOT_FOUND.value()), e.getMessage());
    }

    @ExceptionHandler(value = ThirdPartyApiException.class)
    @ResponseBody
    public ResWebData<?> handleNormalException(ThirdPartyApiException e) {
        logAndSaveExc(e);
        String i18nMsg = DmI18nUtils.getMessage(e.getMessageKey(), e.getMessageArgs());
        return ResWebDataUtils.buildError(DmErrorCode.COMM_SYSTEM_ERROR.code(), i18nMsg);
    }

    @ExceptionHandler(value = Exception.class)
    @ResponseBody
    public ResWebData<?> handleNormalException(Exception e) {
        logAndSaveExc(e);
        List<String> errorMsgs = new ArrayList<>();
        errorMsgs.add(e.getMessage());
        String msgs = JsonUtils.toJson(errorMsgs);
        return ResWebDataUtils.buildError(DmErrorCode.COMM_SYSTEM_ERROR.code(), msgs);
    }

    @ExceptionHandler(value = MethodArgumentNotValidException.class)
    @ResponseBody
    public ResWebData<?> handleMethodArgumentException(MethodArgumentNotValidException e) {
        logAndSaveExc(e);
        List<ObjectError> errors = e.getBindingResult().getAllErrors();
        List<String> errorMsgs = errors.stream().map(DefaultMessageSourceResolvable::getDefaultMessage).collect(Collectors.toList());
        String msgs = JsonUtils.toJson(errorMsgs);
        return ResWebDataUtils.buildError(msgs);
    }

    @ExceptionHandler(value = ErrorMessageException.class)
    @ResponseBody
    public ResWebData<?> handleNormalException(ErrorMessageException e) {
        logAndSaveExc(e);
        return ResWebDataUtils.buildError(e.getErrorCode(), e.getErrorMessage());
    }

    @ExceptionHandler(value = ConsoleRuntimeException.class)
    @ResponseBody
    public ResWebData<?> handleNormalException(ConsoleRuntimeException e) {
        logAndSaveExc(e);
        return ResWebDataUtils.buildError(e.getErrorCode().getCode(), DmI18nUtils.getMessage(e.getErrorCode(), e.getParams()));
    }

    protected void logAndSaveExc(Throwable e) {
        // Binding exceptions contain rejected values in their message and stack representation.
        boolean validationFailure = e instanceof MethodArgumentNotValidException;
        String errMsg = validationFailure ? "request validation failed (rejected values omitted)"
            : "msg:" + ExceptionUtils.getRootCauseMessage(e);
        Throwable loggedException = validationFailure ? null : e;
        var attributes = RequestContextHolder.getRequestAttributes();
        if (attributes instanceof ServletRequestAttributes servlet) {
            var request = servlet.getRequest();
            request.setAttribute(RequestLogContext.FAILED, true);
            log.error("[HttpRequest] exception requestId={}, method={}, path={}, uid={}, params={}, body={}, {}",
                RequestLogContext.id(request), request.getMethod(), RequestLogContext.text(request.getRequestURI()),
                request.getAttribute(DmUserService.UID), RequestLogContext.parameters(request),
                RequestLogContext.body(request), errMsg, loggedException);
        } else {
            log.error(errMsg, loggedException);
        }
        if (validationFailure) return;
        try {
            Sentry.captureException(e);
        } catch (Exception exception) {
            String msg = "save exception to sentry failed, msg:" + ExceptionUtils.getRootCauseMessage(exception);
            log.error(msg, exception);
        }
    }
}
