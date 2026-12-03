package com.clougence.clouddm.console.web.global.mcp;

import static com.clougence.clouddm.console.web.global.mcp.McpConstants.*;

import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HashMap;
import java.util.Map;

import org.springframework.web.servlet.HandlerInterceptor;

import com.clougence.clouddm.api.common.crypt.CryptService;
import com.clougence.clouddm.console.web.service.auth.RdpUserService;
import com.clougence.clouddm.platform.dal.model.auth.AccountType;
import com.clougence.clouddm.platform.dal.model.auth.DmAuthUserDO;
import com.clougence.rdp.component.openapi.CachedBodyHttpServletRequest;
import com.clougence.rdp.component.openapi.OpenApiSigner;
import com.clougence.rdp.component.openapi.SignatureNonceGuard;
import com.clougence.utils.StringUtils;
import com.clougence.utils.io.IOUtils;
import com.fasterxml.uuid.Generators;

import jakarta.annotation.Resource;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * @author bucketli 2021/10/11 19:29
 */
public class McpSessionManager implements HandlerInterceptor {

    private static final int COMMON_PARAMS_HAS_EMTPY = 499;

    private static final int USER_NOT_EXIST          = 498;

    private static final int SIGNATURE_ERROR         = 497;

    /** 与开放 API 一致：客户端时间戳允许 ±5 分钟偏差。 */
    private static final long MAX_TIMESTAMP_SKEW_MILLIS = 5L * 60 * 1000;

    private final String     MCP_URI_PREFIX;

    @Resource
    private RdpUserService   rdpUserService;

    public McpSessionManager(String mcpUriPrefix){
        this.MCP_URI_PREFIX = mcpUriPrefix;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) throws Exception {
        String uri = request.getRequestURI();
        if (!uri.startsWith(MCP_URI_PREFIX)) {
            return true;
        }

        String ak = request.getParameter("AccessKeyId");
        String signature = request.getParameter("Signature");
        String signatureMethod = request.getParameter("SignatureMethod");
        String signatureNonce = request.getParameter("SignatureNonce");
        String timestamp = request.getParameter("Timestamp");
        String bodyDigest = request.getParameter("BodyDigest");

        if (StringUtils.isBlank(ak) || StringUtils.isBlank(signature) || StringUtils.isBlank(signatureMethod)
                || StringUtils.isBlank(signatureNonce) || StringUtils.isBlank(timestamp) || StringUtils.isBlank(bodyDigest)) {
            // also support get parameter from header
            ak = request.getHeader("AccessKeyId");
            signature = request.getHeader("Signature");
            signatureMethod = request.getHeader("SignatureMethod");
            signatureNonce = request.getHeader("SignatureNonce");
            timestamp = request.getHeader("Timestamp");
            bodyDigest = request.getHeader("BodyDigest");
        }

        if (StringUtils.isBlank(ak) || StringUtils.isBlank(signature) || StringUtils.isBlank(signatureMethod)
                || StringUtils.isBlank(signatureNonce) || StringUtils.isBlank(timestamp) || StringUtils.isBlank(bodyDigest)) {
            responseSystemError(response, COMMON_PARAMS_HAS_EMTPY);
            return false;
        }

        DmAuthUserDO userDO = rdpUserService.getUserByAk(ak);
        if (userDO == null) {
            responseSystemError(response, USER_NOT_EXIST);
            return false;
        }

        String sk = CryptService.INSTANCE.decryptUseDefaultKeyAndSalt(userDO.getSecretKey());

        // MCP 入站签名与开放 API 对齐：Timestamp/BodyDigest 防过期与篡改，HttpMethod/Path
        // 由服务端从真实请求推导，签名不能换成其他方法或路径重放。
        Map<String, String> paramToSign = new HashMap<>();
        paramToSign.put("SignatureMethod", signatureMethod);
        paramToSign.put("SignatureNonce", signatureNonce);
        paramToSign.put("AccessKeyId", ak);
        paramToSign.put("Timestamp", timestamp);
        paramToSign.put("BodyDigest", bodyDigest);
        paramToSign.put("HttpMethod", request.getMethod());
        paramToSign.put("Path", request.getRequestURI());

        String paramStr = OpenApiSigner.composeStringToSign(paramToSign);
        String regenSignature = OpenApiSigner.signString(paramStr, sk);

        if (!MessageDigest.isEqual(signature.getBytes(StandardCharsets.UTF_8), regenSignature.getBytes(StandardCharsets.UTF_8))) {
            responseSystemError(response, SIGNATURE_ERROR);
            return false;
        }

        if (!OpenApiSigner.isTimestampFresh(timestamp, MAX_TIMESTAMP_SKEW_MILLIS)) {
            responseSystemError(response, SIGNATURE_ERROR);
            return false;
        }

        byte[] body;
        if (request instanceof CachedBodyHttpServletRequest cached) {
            body = cached.getCachedBody();
        } else {
            // MCP 请求体未缓存则无法校验摘要，按签名失败处理。
            responseSystemError(response, SIGNATURE_ERROR);
            return false;
        }

        if (!OpenApiSigner.bodyDigestMatches(bodyDigest, body)) {
            responseSystemError(response, SIGNATURE_ERROR);
            return false;
        }

        if (!SignatureNonceGuard.accept("mcp", ak, signatureNonce)) {
            responseSystemError(response, SIGNATURE_ERROR);
            return false;
        }

        request.setAttribute(RdpUserService.UID, userDO.getUid());
        request.setAttribute(RdpUserService.USER_ROLE, userDO.getRoleId());
        request.setAttribute(RdpUserService.IS_MAINTAINER, userDO.isMaintainer());

        if (userDO.getAccountType() == AccountType.PRIMARY_ACCOUNT) {
            request.setAttribute(RdpUserService.PUID, userDO.getUid());
        } else {
            DmAuthUserDO primaryUser = this.rdpUserService.getUserById(userDO.getParentId());
            request.setAttribute(RdpUserService.PUID, primaryUser.getUid());
        }

        request.setAttribute(MCP_API_REQUEST_ID, generateRequestId());
        request.setAttribute(MCP_API_REQUEST_AK, ak);
        request.setAttribute(MCP_API_REQUEST_SK, CryptService.INSTANCE.decryptUseDefaultKeyAndSalt(userDO.getSecretKey()));
        return true;
    }

    protected void responseSystemError(HttpServletResponse response, int code) throws Exception {
        response.setStatus(code);
        PrintWriter writer = null;
        try {
            writer = response.getWriter();
            writer.write("{}");
            writer.flush();
        } finally {
            IOUtils.closeQuietly(writer);
        }
    }

    protected String generateRequestId() {
        return Generators.timeBasedGenerator().generate().toString();
    }
}
