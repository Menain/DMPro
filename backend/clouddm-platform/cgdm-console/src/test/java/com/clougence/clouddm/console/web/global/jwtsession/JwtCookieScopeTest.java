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
package com.clougence.clouddm.console.web.global.jwtsession;

import static org.junit.Assert.*;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.util.ReflectionTestUtils;

import com.auth0.jwt.interfaces.DecodedJWT;
import com.clougence.clouddm.console.web.component.config.ConsoleConfig;
import com.clougence.clouddm.console.web.util.RdpWebUtils;
import com.clougence.clouddm.platform.dal.model.auth.DmAuthUserDO;

import jakarta.servlet.http.Cookie;

/**
 * 登录 token cookie 的作用域一致性。
 * <p>
 * 登录用 RdpWebUtils.newCookie 写入 Domain=部署域名 的 cookie；刷新（每个已登录请求都会执行）
 * 必须写入同样的作用域。否则浏览器会按 RFC 6265bis 把 host-only 与带 Domain 的同名 cookie
 * 存成两条，注销只删掉其中一条，用户仍然处于登录态。
 */
public class JwtCookieScopeTest {

    private static final String DOMAIN = "dbms.example.com";
    private static final int    MAX_AGE = 7200;

    private ConsoleConfig          config;
    private JwtServiceImpl         jwtService;
    private MockHttpServletRequest request;

    @Before
    public void setUp() {
        ReflectionTestUtils.setField(RdpWebUtils.class, "config", null);

        config = new ConsoleConfig();
        config.setDeployContextPath("https://" + DOMAIN + "/");
        config.setLoginExpireTimeSec(MAX_AGE);

        jwtService = new JwtServiceImpl();
        ReflectionTestUtils.setField(jwtService, "config", config);
        ReflectionTestUtils.setField(jwtService, "secret", "test-secret-for-jwt-cookie-scope");

        request = new MockHttpServletRequest();
        RdpWebUtils.initLocal(config, request);
    }

    @After
    public void tearDown() {
        RdpWebUtils.cleanLocal();
    }

    @Test
    public void refreshCookiePeriodOfValidity_usesLoginCookieScope() {
        request.setCookies(new Cookie(JwtService.jwtTokenName, "incoming-token"));
        MockHttpServletResponse response = new MockHttpServletResponse();

        jwtService.refreshCookiePeriodOfValidity(request, response);

        Cookie written = response.getCookie(JwtService.jwtTokenName);
        assertNotNull(written);
        assertEquals(DOMAIN, written.getDomain());
        assertEquals("/", written.getPath());
        assertEquals("incoming-token", written.getValue());
        assertEquals(MAX_AGE, written.getMaxAge());
    }

    @Test
    public void refreshJwtTokenPeriodOfValidity_usesLoginCookieScope() {
        DmAuthUserDO user = new DmAuthUserDO();
        user.setUid("uid-1");
        user.setUsername("alice");
        user.setEmail("alice@example.com");
        user.setAccessKey("ak-1");
        request.setCookies(new Cookie(JwtService.jwtTokenName, jwtService.genJwtToken(user)));
        MockHttpServletResponse response = new MockHttpServletResponse();

        jwtService.refreshJwtTokenPeriodOfValidity(request, response, user);

        Cookie written = response.getCookie(JwtService.jwtTokenName);
        assertNotNull(written);
        assertEquals(DOMAIN, written.getDomain());
        assertEquals("/", written.getPath());
        assertEquals(MAX_AGE, written.getMaxAge());

        DecodedJWT decoded = jwtService.verifyJwtToken(written.getValue());
        assertNotNull(decoded);
        assertEquals("uid-1", decoded.getId());
    }

    @Test
    public void clearCookie_clearsDomainAndHostOnlyVariants() {
        MockHttpServletResponse response = new MockHttpServletResponse();

        RdpWebUtils.clearCookie(response, JwtService.jwtTokenName);

        Cookie[] cookies = response.getCookies();
        assertEquals(2, cookies.length);

        assertEquals(JwtService.jwtTokenName, cookies[0].getName());
        assertEquals(DOMAIN, cookies[0].getDomain());
        assertEquals("/", cookies[0].getPath());
        assertEquals(0, cookies[0].getMaxAge());

        assertEquals(JwtService.jwtTokenName, cookies[1].getName());
        assertNull(cookies[1].getDomain());
        assertEquals("/", cookies[1].getPath());
        assertEquals(0, cookies[1].getMaxAge());
    }

    @Test
    public void clearCookie_withoutConfiguredDomain_clearsSingleCookie() {
        config.setDeployContextPath(null);
        config.setLoginCookieDomain(null);
        RdpWebUtils.initLocal(config, request);
        MockHttpServletResponse response = new MockHttpServletResponse();

        RdpWebUtils.clearCookie(response, JwtService.jwtTokenName);

        Cookie[] cookies = response.getCookies();
        assertEquals(1, cookies.length);
        assertNull(cookies[0].getDomain());
        assertEquals("/", cookies[0].getPath());
        assertEquals(0, cookies[0].getMaxAge());
    }
}