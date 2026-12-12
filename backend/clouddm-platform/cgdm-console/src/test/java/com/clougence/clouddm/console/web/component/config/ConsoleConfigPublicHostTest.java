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
package com.clougence.clouddm.console.web.component.config;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

/**
 * clougence.rdp.deploy.context-path is the single source of truth for the public address;
 * clouddm.upgrade.server / clouddm.report.server are derived from its host when not set explicitly.
 */
public class ConsoleConfigPublicHostTest {

    private ConsoleConfig config(String contextPath, String upgradeServer, String reportServer) {
        ConsoleConfig config = new ConsoleConfig();
        config.setDeployContextPath(contextPath);
        config.setUpgradeServer(upgradeServer);
        config.setReportServer(reportServer);
        config.init();
        return config;
    }

    @Test
    public void derivesUpgradeAndReportHostFromContextPath() {
        ConsoleConfig config = config("https://dbms.redbearai-inc.com/", null, null);

        assertEquals("dbms.redbearai-inc.com", config.getUpgradeServer());
        assertEquals("dbms.redbearai-inc.com", config.getReportServer());
    }

    @Test
    public void keepsPortFromContextPath() {
        ConsoleConfig config = config("https://dbms.redbearai-inc.com:8443/", null, null);

        assertEquals("dbms.redbearai-inc.com:8443", config.getUpgradeServer());
        assertEquals("dbms.redbearai-inc.com:8443", config.getReportServer());
    }

    @Test
    public void acceptsContextPathWithoutSchemeAndIgnoresPath() {
        ConsoleConfig config = config("dbms.redbearai-inc.com/console/", null, null);

        assertEquals("dbms.redbearai-inc.com", config.getUpgradeServer());
        assertEquals("dbms.redbearai-inc.com", config.getReportServer());
    }

    @Test
    public void explicitOverridesWin() {
        ConsoleConfig config = config("https://dbms.redbearai-inc.com/", "upgrade.example.com", "report.example.com");

        assertEquals("upgrade.example.com", config.getUpgradeServer());
        assertEquals("report.example.com", config.getReportServer());
    }

    @Test
    public void derivesOnlyTheMissingOverride() {
        ConsoleConfig config = config("https://dbms.redbearai-inc.com/", null, "report.example.com");

        assertEquals("dbms.redbearai-inc.com", config.getUpgradeServer());
        assertEquals("report.example.com", config.getReportServer());
    }

    @Test
    public void fallsBackToDefaultPublicHostWhenContextPathMissing() {
        ConsoleConfig config = config(null, null, null);

        assertEquals("dbms.redbearai-inc.com", config.getUpgradeServer());
        assertEquals("dbms.redbearai-inc.com", config.getReportServer());
    }

    @Test
    public void fallsBackToDefaultPublicHostOnInvalidContextPath() {
        ConsoleConfig config = config("https://bad host/", null, null);

        assertEquals("dbms.redbearai-inc.com", config.getUpgradeServer());
        assertEquals("dbms.redbearai-inc.com", config.getReportServer());
    }
}