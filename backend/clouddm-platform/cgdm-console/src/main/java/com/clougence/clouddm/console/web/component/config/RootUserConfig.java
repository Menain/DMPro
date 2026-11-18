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
package com.clougence.clouddm.console.web.component.config;

import com.clougence.clouddm.base.metadata.ds.ConfigValType;
import com.clougence.clouddm.console.web.constants.LoginAuthType;
import com.clougence.clouddm.console.web.global.i18n.I18nUserConfigMsgKeys;
import com.clougence.clouddm.platform.dal.model.system.ConfBelong;
import com.clougence.clouddm.platform.dal.model.system.UserConfigTagType;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import lombok.Getter;
import lombok.Setter;
import lombok.experimental.FieldNameConstants;

/**
 * @author bucketli 2022/1/10 18:34:57
 */
@Getter
@Setter
@FieldNameConstants
@JsonIgnoreProperties(ignoreUnknown = true)
public class RootUserConfig {

    /**
     * System config
     */
    private String        installReport;

    /**
     * Account config
     */

    @UserConfigDef(name = "accountPwdExpireDays", descKey = I18nUserConfigMsgKeys.USER_RDP_SUB_ACCOUNT_PWD_EXPIRED_DAYS, configTagType = UserConfigTagType.SECURITY, confBelong = ConfBelong.Common)
    private Integer       accountPwdExpireDays;
    @UserConfigDef(name = "accountPwdStrongPolicy", defaultValue = "false", descKey = I18nUserConfigMsgKeys.USER_RDP_SUB_ACCOUNT_PWD_STRONG_POLICY, configTagType = UserConfigTagType.SECURITY, confBelong = ConfBelong.Common, kvConfWebOp = ConfigValType.BOOLEAN)
    private Boolean       accountPwdStrongPolicy;
    @UserConfigDef(name = "accountPwdMinLength", defaultValue = "8", descKey = I18nUserConfigMsgKeys.USER_RDP_SUB_ACCOUNT_PWD_MIN_LENGTH, configTagType = UserConfigTagType.SECURITY, confBelong = ConfBelong.Common)
    private Integer       accountPwdMinLength;
    @UserConfigDef(name = "accountAuthType", defaultValue = "PASSWORD", descKey = I18nUserConfigMsgKeys.USER_RDP_SUB_ACCOUNT_AUTH_TYPE, valueRange = "PASSWORD / LDAP / AD / DingTalk / Feishu / Wechat / OIDC", configTagType = UserConfigTagType.SECURITY, confBelong = ConfBelong.Common)
    private LoginAuthType accountAuthType;
    @UserConfigDef(name = "defaultLanguage", defaultValue = "zh_CN", descKey = I18nUserConfigMsgKeys.USER_RDP_DEFAULT_LANGUAGE, valueRange = "en_US / zh_CN", configTagType = UserConfigTagType.COMMON, confBelong = ConfBelong.Common)
    private String        defaultLanguage;

    /**
     * Account Login
     */

    @UserConfigDef(name = "ldapHost", descKey = I18nUserConfigMsgKeys.LDAP_CONFIG_HOST, configTagType = UserConfigTagType.LDAP_CONFIG, confBelong = ConfBelong.Common)
    private String        ldapHost;
    @UserConfigDef(name = "ldapPort", descKey = I18nUserConfigMsgKeys.LDAP_CONFIG_PORT, valueRange = "LDAP:389 /AD:3268", configTagType = UserConfigTagType.LDAP_CONFIG, confBelong = ConfBelong.Common)
    private String        ldapPort;
    @UserConfigDef(name = "ldapNetBIOSRoute", descKey = I18nUserConfigMsgKeys.LDAP_CONFIG_NET_BIOS_ROUTE, valueRange = "Name=IP;Name=IP;", configTagType = UserConfigTagType.LDAP_CONFIG, confBelong = ConfBelong.Common)
    private String        ldapNetBIOSRoute;
    @UserConfigDef(name = "ldapSoTimeout", defaultValue = "3000", descKey = I18nUserConfigMsgKeys.LDAP_CONFIG_SOCKET_TIMEOUT, configTagType = UserConfigTagType.LDAP_CONFIG, confBelong = ConfBelong.Common)
    private String        ldapSoTimeout;
    @UserConfigDef(name = "ldapBase", descKey = I18nUserConfigMsgKeys.LDAP_CONFIG_BASE, configTagType = UserConfigTagType.LDAP_CONFIG, confBelong = ConfBelong.Common)
    private String        ldapBase;
    @UserConfigDef(name = "ldapUser", descKey = I18nUserConfigMsgKeys.LDAP_CONFIG_USER, configTagType = UserConfigTagType.LDAP_CONFIG, confBelong = ConfBelong.Common)
    private String        ldapUser;
    @UserConfigDef(name = "ldapPassword", descKey = I18nUserConfigMsgKeys.LDAP_CONFIG_PASSWORD, configTagType = UserConfigTagType.LDAP_CONFIG, confBelong = ConfBelong.Common)
    private String        ldapPassword;
    @UserConfigDef(name = "ldapDomain", descKey = I18nUserConfigMsgKeys.LDAP_CONFIG_DOMAIN, configTagType = UserConfigTagType.LDAP_CONFIG, confBelong = ConfBelong.Common)
    private String        ldapDomain;
    @UserConfigDef(name = "ldapRoleMap", defaultValue = "Developers", descKey = I18nUserConfigMsgKeys.LDAP_CONFIG_ROLE_MAP, configTagType = UserConfigTagType.LDAP_CONFIG, confBelong = ConfBelong.Common)
    private String        ldapRoleMap;
    @UserConfigDef(name = "ldapUserObjectClass", defaultValue = "posixAccount,sambaSamAccount", descKey = I18nUserConfigMsgKeys.LDAP_CONFIG_USER_OBJECT_CLASS, valueRange = "posixAccount / sambaSamAccount / ", configTagType = UserConfigTagType.LDAP_CONFIG, confBelong = ConfBelong.Common)
    private String        ldapUserObjectClass;
    @UserConfigDef(name = "ldapFieldLogin", defaultValue = "cn", descKey = I18nUserConfigMsgKeys.LDAP_FIELD_LOGIN, valueRange = "cn / userPrincipalName / ...", configTagType = UserConfigTagType.LDAP_CONFIG, confBelong = ConfBelong.Common)
    private String        ldapFieldLogin;
    @UserConfigDef(name = "ldapFieldUser", defaultValue = "sn", descKey = I18nUserConfigMsgKeys.LDAP_FIELD_USER, valueRange = "sn / displayName / ...", configTagType = UserConfigTagType.LDAP_CONFIG, confBelong = ConfBelong.Common)
    private String        ldapFieldUser;
    @UserConfigDef(name = "ldapFieldEmail", defaultValue = "mail", descKey = I18nUserConfigMsgKeys.LDAP_FIELD_EMAIL, valueRange = "mail / ...", configTagType = UserConfigTagType.LDAP_CONFIG, confBelong = ConfBelong.Common)
    private String        ldapFieldEmail;
    @UserConfigDef(name = "ldapFieldPhone", defaultValue = "mobile", descKey = I18nUserConfigMsgKeys.LDAP_FIELD_PHONE, valueRange = "mobile / telephoneNumber / ...", configTagType = UserConfigTagType.LDAP_CONFIG, confBelong = ConfBelong.Common)
    private String        ldapFieldPhone;
    //
    @UserConfigDef(name = "adHost", descKey = I18nUserConfigMsgKeys.LDAP_CONFIG_HOST, configTagType = UserConfigTagType.LDAP_CONFIG, confBelong = ConfBelong.Common)
    private String        adHost;
    @UserConfigDef(name = "adPort", descKey = I18nUserConfigMsgKeys.LDAP_CONFIG_PORT, valueRange = "LDAP:389 /AD:3268", configTagType = UserConfigTagType.LDAP_CONFIG, confBelong = ConfBelong.Common)
    private String        adPort;
    @UserConfigDef(name = "adNetBIOSRoute", descKey = I18nUserConfigMsgKeys.LDAP_CONFIG_NET_BIOS_ROUTE, valueRange = "Name=IP;Name=IP;", configTagType = UserConfigTagType.LDAP_CONFIG, confBelong = ConfBelong.Common)
    private String        adNetBIOSRoute;
    @UserConfigDef(name = "adSoTimeout", defaultValue = "3000", descKey = I18nUserConfigMsgKeys.LDAP_CONFIG_SOCKET_TIMEOUT, configTagType = UserConfigTagType.LDAP_CONFIG, confBelong = ConfBelong.Common)
    private String        adSoTimeout;
    @UserConfigDef(name = "adBase", descKey = I18nUserConfigMsgKeys.LDAP_CONFIG_BASE, configTagType = UserConfigTagType.LDAP_CONFIG, confBelong = ConfBelong.Common)
    private String        adBase;
    @UserConfigDef(name = "adUser", descKey = I18nUserConfigMsgKeys.LDAP_CONFIG_USER, configTagType = UserConfigTagType.LDAP_CONFIG, confBelong = ConfBelong.Common)
    private String        adUser;
    @UserConfigDef(name = "adPassword", descKey = I18nUserConfigMsgKeys.LDAP_CONFIG_PASSWORD, configTagType = UserConfigTagType.LDAP_CONFIG, confBelong = ConfBelong.Common)
    private String        adPassword;
    @UserConfigDef(name = "adDomain", descKey = I18nUserConfigMsgKeys.LDAP_CONFIG_DOMAIN, configTagType = UserConfigTagType.LDAP_CONFIG, confBelong = ConfBelong.Common)
    private String        adDomain;
    @UserConfigDef(name = "adRoleMap", defaultValue = "Developers", descKey = I18nUserConfigMsgKeys.LDAP_CONFIG_ROLE_MAP, configTagType = UserConfigTagType.LDAP_CONFIG, confBelong = ConfBelong.Common)
    private String        adRoleMap;
    @UserConfigDef(name = "adUserObjectClass", defaultValue = "posixAccount,sambaSamAccount", descKey = I18nUserConfigMsgKeys.LDAP_CONFIG_USER_OBJECT_CLASS, valueRange = "posixAccount / sambaSamAccount / ", configTagType = UserConfigTagType.LDAP_CONFIG, confBelong = ConfBelong.Common)
    private String        adUserObjectClass;
    @UserConfigDef(name = "adFieldLogin", defaultValue = "cn", descKey = I18nUserConfigMsgKeys.LDAP_FIELD_LOGIN, valueRange = "cn / userPrincipalName / ...", configTagType = UserConfigTagType.LDAP_CONFIG, confBelong = ConfBelong.Common)
    private String        adFieldLogin;
    @UserConfigDef(name = "adFieldUser", defaultValue = "sn", descKey = I18nUserConfigMsgKeys.LDAP_FIELD_USER, valueRange = "sn / displayName / ...", configTagType = UserConfigTagType.LDAP_CONFIG, confBelong = ConfBelong.Common)
    private String        adFieldUser;
    @UserConfigDef(name = "adFieldEmail", defaultValue = "mail", descKey = I18nUserConfigMsgKeys.LDAP_FIELD_EMAIL, valueRange = "mail / ...", configTagType = UserConfigTagType.LDAP_CONFIG, confBelong = ConfBelong.Common)
    private String        adFieldEmail;
    @UserConfigDef(name = "adFieldPhone", defaultValue = "mobile", descKey = I18nUserConfigMsgKeys.LDAP_FIELD_PHONE, valueRange = "mobile / telephoneNumber / ...", configTagType = UserConfigTagType.LDAP_CONFIG, confBelong = ConfBelong.Common)
    private String        adFieldPhone;
    //
    @UserConfigDef(name = "dingLoginConfigAk", descKey = I18nUserConfigMsgKeys.DING_CONFIG_LOGIN_AK, configTagType = UserConfigTagType.DINGTALK, confBelong = ConfBelong.Common)
    private String        dingLoginConfigAk;
    @UserConfigDef(name = "dingLoginConfigSk", descKey = I18nUserConfigMsgKeys.DING_CONFIG_LOGIN_SK, configTagType = UserConfigTagType.DINGTALK, confBelong = ConfBelong.Common)
    private String        dingLoginConfigSk;
    @UserConfigDef(name = "dingLoginRoleMap", defaultValue = "Developers", descKey = I18nUserConfigMsgKeys.DING_CONFIG_LOGIN_ROLE_MAP, configTagType = UserConfigTagType.DINGTALK, confBelong = ConfBelong.Common)
    private String        dingLoginRoleMap;
    //
    @UserConfigDef(name = "feishuLoginAppID", descKey = I18nUserConfigMsgKeys.FEISHU_CONFIG_LOGIN_APP_ID, configTagType = UserConfigTagType.FEISHU, confBelong = ConfBelong.Common)
    private String        feishuLoginAppID;
    @UserConfigDef(name = "feishuLoginAppSecret", descKey = I18nUserConfigMsgKeys.FEISHU_CONFIG_LOGIN_APP_SECRET, configTagType = UserConfigTagType.FEISHU, confBelong = ConfBelong.Common)
    private String        feishuLoginAppSecret;
    @UserConfigDef(name = "feishuLoginApiTimeoutSec", defaultValue = "5", descKey = I18nUserConfigMsgKeys.FEISHU_CONFIG_LOGIN_API_TIMEOUTSEC, configTagType = UserConfigTagType.FEISHU, confBelong = ConfBelong.Common)
    private Integer       feishuLoginApiTimeoutSec;
    @UserConfigDef(name = "feishuLoginRoleMap", defaultValue = "Developers", descKey = I18nUserConfigMsgKeys.FEISHU_CONFIG_LOGIN_ROLE_MAP, configTagType = UserConfigTagType.FEISHU, confBelong = ConfBelong.Common)
    private String        feishuLoginRoleMap;
    //
    @UserConfigDef(name = "wechatLoginCorpId", descKey = I18nUserConfigMsgKeys.WECHAT_CONFIG_LOGIN_CORP_ID, configTagType = UserConfigTagType.WECHAT, confBelong = ConfBelong.Common)
    private String        wechatLoginCorpId;
    @UserConfigDef(name = "wechatLoginSecret", descKey = I18nUserConfigMsgKeys.WECHAT_CONFIG_LOGIN_SECRET, configTagType = UserConfigTagType.WECHAT, confBelong = ConfBelong.Common)
    private String        wechatLoginSecret;
    @UserConfigDef(name = "wechatLoginAgentId", descKey = I18nUserConfigMsgKeys.WECHAT_CONFIG_LOGIN_AGENT_ID, configTagType = UserConfigTagType.WECHAT, confBelong = ConfBelong.Common)
    private String        wechatLoginAgentId;
    @UserConfigDef(name = "wechatLoginRoleMap", defaultValue = "Developers", descKey = I18nUserConfigMsgKeys.WECHAT_CONFIG_LOGIN_ROLE_MAP, configTagType = UserConfigTagType.WECHAT, confBelong = ConfBelong.Common)
    private String        wechatLoginRoleMap;
    //
    @UserConfigDef(name = "oidcLoginWellKnownUrl", descKey = I18nUserConfigMsgKeys.OIDC_CONFIG_LOGIN_WELL_KNOWN_URL, configTagType = UserConfigTagType.OIDC, confBelong = ConfBelong.Common)
    private String        oidcLoginWellKnownUrl;
    @UserConfigDef(name = "oidcLoginClientId", descKey = I18nUserConfigMsgKeys.OIDC_CONFIG_LOGIN_CLIENT_ID, configTagType = UserConfigTagType.OIDC, confBelong = ConfBelong.Common)
    private String        oidcLoginClientId;
    @UserConfigDef(name = "oidcLoginClientSecret", descKey = I18nUserConfigMsgKeys.OIDC_CONFIG_LOGIN_CLIENT_SECRET, configTagType = UserConfigTagType.OIDC, confBelong = ConfBelong.Common)
    private String        oidcLoginClientSecret;
    @UserConfigDef(name = "oidcLoginScope", defaultValue = "openid email phone roles", descKey = I18nUserConfigMsgKeys.OIDC_CONFIG_LOGIN_SCOPE, configTagType = UserConfigTagType.OIDC, confBelong = ConfBelong.Common)
    private String        oidcLoginScope;
    @UserConfigDef(name = "oidcLoginRedirectUri", defaultValue = "", valueRange = "http(s)://host[:port][/path]; blank = use the current callback URL", descKey = I18nUserConfigMsgKeys.OIDC_CONFIG_LOGIN_REDIRECT_URI, configTagType = UserConfigTagType.OIDC, confBelong = ConfBelong.Common)
    private String        oidcLoginRedirectUri;
    @UserConfigDef(name = "oidcLoginRoleMap", defaultValue = "Developers", descKey = I18nUserConfigMsgKeys.OIDC_CONFIG_LOGIN_ROLE_MAP, configTagType = UserConfigTagType.OIDC, confBelong = ConfBelong.Common)
    private String        oidcLoginRoleMap;
    // dept→permGroup mapping fallback (task 10-25-dept-permgroup-mapping, design §7): dm_perm_group.id
    // of the group a first-provision OIDC user lands in when NO bound group matches the dept claims.
    // Unset/blank = feature off (no fallback grant); maintained on the SSO settings page.
    @UserConfigDef(name = "oidcDeptDefaultPermGroupId", descKey = I18nUserConfigMsgKeys.OIDC_CONFIG_DEPT_DEFAULT_PERM_GROUP, configTagType = UserConfigTagType.OIDC, confBelong = ConfBelong.Common)
    private String        oidcDeptDefaultPermGroupId;

    //    /**
    //     * RDP Email config
    //     */
    //
    //    @UserConfigDef(name = "emailHost", descKey = I18nUserConfigMsgKeys.EMAIL_CONFIG_SMTP_HOST, valueRange = "smtp.gmail.com / smtp.office365.com / ...", configTagType = UserConfigTagType.EMAIL_CONFIG, confBelong = ConfBelong.Common)
    //    private String        emailHost;
    //    @UserConfigDef(name = "emailPort", descKey = I18nUserConfigMsgKeys.EMAIL_CONFIG_SMTP_PORT, valueRange = "25 / 465 / 587", configTagType = UserConfigTagType.EMAIL_CONFIG, confBelong = ConfBelong.Common)
    //    private Integer       emailPort;
    //    @UserConfigDef(name = "emailUserName", descKey = I18nUserConfigMsgKeys.EMAIL_CONFIG_SENDER_USERNAME, configTagType = UserConfigTagType.EMAIL_CONFIG, confBelong = ConfBelong.Common)
    //    private String        emailUserName;
    //    @UserConfigDef(name = "emailPwd", descKey = I18nUserConfigMsgKeys.EMAIL_CONFIG_SENDER_PASSWORD, configTagType = UserConfigTagType.EMAIL_CONFIG, confBelong = ConfBelong.Common)
    //    private String        emailPwd;
    //    @UserConfigDef(name = "emailDisplay", descKey = I18nUserConfigMsgKeys.EMAIL_CONFIG_SENDER_DISPLAY, configTagType = UserConfigTagType.EMAIL_CONFIG, confBelong = ConfBelong.Common)
    //    private String        emailDisplay;
    //    @UserConfigDef(name = "emailFrom", descKey = I18nUserConfigMsgKeys.EMAIL_CONFIG_SENDER_FROM, configTagType = UserConfigTagType.EMAIL_CONFIG, confBelong = ConfBelong.Common)
    //    private String        emailFrom;
    //    @UserConfigDef(name = "emailSmtpAuth", descKey = I18nUserConfigMsgKeys.EMAIL_CONFIG_SMTP_AUTH, valueRange = "true / false", configTagType = UserConfigTagType.EMAIL_CONFIG, confBelong = ConfBelong.Common, kvConfWebOp = ConfigValType.BOOLEAN)
    //    private Boolean       emailSmtpAuth;
    //    @UserConfigDef(name = "emailEnableTls", descKey = I18nUserConfigMsgKeys.EMAIL_CONFIG_SMTP_ENABLE_TLS, valueRange = "true / false", configTagType = UserConfigTagType.EMAIL_CONFIG, confBelong = ConfBelong.Common, kvConfWebOp = ConfigValType.BOOLEAN)
    //    private Boolean       emailEnableTls;
    //    @UserConfigDef(name = "emailRequiredTls", descKey = I18nUserConfigMsgKeys.EMAIL_CONFIG_SMTP_REQUIRED_TLS, valueRange = "true / false", configTagType = UserConfigTagType.EMAIL_CONFIG, confBelong = ConfBelong.Common, kvConfWebOp = ConfigValType.BOOLEAN)
    //    private Boolean       emailRequiredTls;
    //    @UserConfigDef(name = "emailEnableSsl", descKey = I18nUserConfigMsgKeys.EMAIL_CONFIG_SMTP_ENABLE_SSL, valueRange = "true / false", configTagType = UserConfigTagType.EMAIL_CONFIG, confBelong = ConfBelong.Common, kvConfWebOp = ConfigValType.BOOLEAN)
    //    private Boolean       emailEnableSsl;
    //    @UserConfigDef(name = "emailProtocol", descKey = I18nUserConfigMsgKeys.EMAIL_CONFIG_TRANSFER_PROTOCOL, valueRange = "smtps / smtp", configTagType = UserConfigTagType.EMAIL_CONFIG, confBelong = ConfBelong.Common)
    //    private String        emailProtocol;

    /**
     * Approval
     */

    @UserConfigDef(name = "updateApprovalStatusIntervalTime", descKey = I18nUserConfigMsgKeys.APPROVAL_UPDATE_INTERVAL_TIME, defaultValue = "86400", configTagType = UserConfigTagType.COMMON, confBelong = ConfBelong.Common, valueRange = "0 - 2592000")
    private String        updateApprovalStatusIntervalTime;
    //
    @UserConfigDef(name = "dingEnableApprovalService", defaultValue = "false", descKey = I18nUserConfigMsgKeys.DING_ENABLE_APPROVAL_SERVICE, configTagType = UserConfigTagType.DINGTALK, confBelong = ConfBelong.Common, kvConfWebOp = ConfigValType.BOOLEAN)
    private String        dingEnableApprovalService;
    @UserConfigDef(name = "dingApprovalConfigAk", descKey = I18nUserConfigMsgKeys.DING_CONFIG_APPROVAL_AK, configTagType = UserConfigTagType.DINGTALK, confBelong = ConfBelong.Common)
    private String        dingApprovalConfigAk;
    @UserConfigDef(name = "dingApprovalConfigSk", descKey = I18nUserConfigMsgKeys.DING_CONFIG_APPROVAL_SK, configTagType = UserConfigTagType.DINGTALK, confBelong = ConfBelong.Common)
    private String        dingApprovalConfigSk;
    //
    @UserConfigDef(name = "feishuEnableApprovalService", defaultValue = "false", descKey = I18nUserConfigMsgKeys.FEISHU_ENABLE_APPROVAL_SERVICE, configTagType = UserConfigTagType.FEISHU, confBelong = ConfBelong.Common, kvConfWebOp = ConfigValType.BOOLEAN)
    private String        feishuEnableApprovalService;
    @UserConfigDef(name = "feishuApprovalAppID", descKey = I18nUserConfigMsgKeys.FEISHU_CONFIG_APPROVAL_APP_ID, configTagType = UserConfigTagType.FEISHU, confBelong = ConfBelong.Common)
    private String        feishuApprovalAppID;
    @UserConfigDef(name = "feishuApprovalAppSecret", descKey = I18nUserConfigMsgKeys.FEISHU_CONFIG_APPROVAL_APP_SECRET, configTagType = UserConfigTagType.FEISHU, confBelong = ConfBelong.Common)
    private String        feishuApprovalAppSecret;
    @UserConfigDef(name = "feishuApprovalApiTimeoutSec", defaultValue = "5", descKey = I18nUserConfigMsgKeys.FEISHU_CONFIG_APPROVAL_API_TIMEOUTSEC, configTagType = UserConfigTagType.FEISHU, confBelong = ConfBelong.Common)
    private Integer       feishuApprovalApiTimeoutSec;
    @UserConfigDef(name = "feishuApprovalTemplateList", descKey = I18nUserConfigMsgKeys.FEISHU_CONFIG_APPROVAL_TEMPLATE_CODE, configTagType = UserConfigTagType.FEISHU, confBelong = ConfBelong.Common)
    private String        feishuApprovalTemplateList;
    //
    @UserConfigDef(name = "wechatEnableApprovalService", defaultValue = "false", descKey = I18nUserConfigMsgKeys.WECHAT_ENABLE_APPROVAL_SERVICE, configTagType = UserConfigTagType.WECHAT, confBelong = ConfBelong.Common, kvConfWebOp = ConfigValType.BOOLEAN)
    private String        wechatEnableApprovalService;
    @UserConfigDef(name = "wechatApprovalCorpId", descKey = I18nUserConfigMsgKeys.WECHAT_APPROVAL_CORP_ID, configTagType = UserConfigTagType.WECHAT, confBelong = ConfBelong.Common)
    private String        wechatApprovalCorpId;
    @UserConfigDef(name = "wechatApprovalSecret", descKey = I18nUserConfigMsgKeys.WECHAT_APPROVAL_SECRET, configTagType = UserConfigTagType.WECHAT, confBelong = ConfBelong.Common)
    private String        wechatApprovalSecret;
    @UserConfigDef(name = "wechatApprovalAgentId", descKey = I18nUserConfigMsgKeys.WECHAT_APPROVAL_AGENT_ID, configTagType = UserConfigTagType.WECHAT, confBelong = ConfBelong.Common)
    private String        wechatApprovalAgentId;
    @UserConfigDef(name = "wechatApprovalToken", descKey = I18nUserConfigMsgKeys.WECHAT_APPROVAL_TOKEN, configTagType = UserConfigTagType.WECHAT, confBelong = ConfBelong.Common)
    private String        wechatApprovalToken;
    @UserConfigDef(name = "wechatApprovalEncodingAesKey", descKey = I18nUserConfigMsgKeys.WECHAT_APPROVAL_ENCODING_AES_KEY, configTagType = UserConfigTagType.WECHAT, confBelong = ConfBelong.Common)
    private String        wechatApprovalEncodingAesKey;
    @UserConfigDef(name = "wechatApprovalTemplateList", descKey = I18nUserConfigMsgKeys.WECHAT_APPROVAL_TEMPLATE_LIST, configTagType = UserConfigTagType.WECHAT, confBelong = ConfBelong.Common)
    private String        wechatApprovalTemplateList;
    @UserConfigDef(name = "wechatApprovalTemplateLang", descKey = I18nUserConfigMsgKeys.WECHAT_APPROVAL_TEMPLATE_LANG, configTagType = UserConfigTagType.WECHAT, confBelong = ConfBelong.Common)
    private String        wechatApprovalTemplateLang;

    /**
     * CI/CD
     */

    @UserConfigDef(name = "defaultCicdWorkspace", defaultValue = "default", descKey = I18nUserConfigMsgKeys.CICD_DEFAULT_WORKSPACE, valueRange = "absolute path or relative path (APP_HOME)", configTagType = UserConfigTagType.CICD, confBelong = ConfBelong.CloudDM)
    private String        defaultCicdWorkspace;
    @UserConfigDef(name = "defaultCicdTempSpace", defaultValue = "temporary", descKey = I18nUserConfigMsgKeys.CICD_DEFAULT_TEMP_SPACE, valueRange = "absolute path or relative path (APP_HOME)", configTagType = UserConfigTagType.CICD, confBelong = ConfBelong.CloudDM)
    private String        defaultCicdTempSpace;
    @UserConfigDef(name = "cicdMaxFailedTimes", defaultValue = "3", descKey = I18nUserConfigMsgKeys.CICD_SCM_MAX_FAILED_TIMES, valueRange = "max retry times.", configTagType = UserConfigTagType.CICD, confBelong = ConfBelong.CloudDM)
    private Integer       cicdMaxFailedTimes;

    /**
     * SQL Console
     */

    @UserConfigDef(name = "dmEnableMCP", defaultValue = "false", descKey = I18nUserConfigMsgKeys.AI_DM_ENABLE_MCP, valueRange = "true / false", configTagType = UserConfigTagType.COMMON, confBelong = ConfBelong.CloudDM)
    private Boolean       dmEnableMCP;
    @UserConfigDef(name = "sqlAuditRetentionDays", defaultValue = "30", descKey = I18nUserConfigMsgKeys.SQL_AUDIT_RETENTION_DAYS, valueRange = "1 - 60", configTagType = UserConfigTagType.COMMON, confBelong = ConfBelong.CloudDM)
    private String        sqlAuditRetentionDays;

    /**
     * C8 M1 (task 10-13-audit-chain-enhancement, design D2 — 裁决 4 audit-retention mechanization):
     * operation-audit (dm_mon_op_audit) retention in days — long retention by default (compliance
     * face of the audit chain). Read discipline mirrors sqlAuditRetentionDays: fail-safe (missing /
     * unparsable → the default) + defensive clamping into 30-3650 at cleanup time; {@code <= 0}
     * DISABLES the cleanup (permanent retention — the "no deletion before the pilot sign-off"
     * escape hatch, plan L228). Consumed by the AuditServiceImpl 30-min scheduler, per primary
     * account (owner_uid scope), LIMIT-500 batches.
     */
    @UserConfigDef(name = "opAuditRetentionDays", defaultValue = "365", descKey = I18nUserConfigMsgKeys.OP_AUDIT_RETENTION_DAYS, valueRange = "30 - 3650, <=0 disables cleanup", configTagType = UserConfigTagType.COMMON, confBelong = ConfBelong.CloudDM)
    private Integer       opAuditRetentionDays;

    /**
     * C8 M1 (design D2): dm_mon_biz_log retention in days — short retention by default (high-
     * frequency process/forensics/observation rows: AUTO_EXEC_JOB/TASK, DML_BATCH_TASK,
     * MASKING_NOT_BOUND/MASKING_ROOT_EXEMPT — the C6 storm-protection ruling keeps writing them
     * per query, this KV is the mechanized answer to their unbounded growth). Same read/clamp
     * discipline (7-3650, {@code <= 0} disables). The table has NO owner column, so the cleanup
     * is platform-global: it runs with the MOST CONSERVATIVE resolution across primary accounts
     * (any primary disabling it disables the leg; otherwise the largest effective day count wins
     * — a row is deleted only when every tenant's retention window has passed).
     */
    @UserConfigDef(name = "bizLogRetentionDays", defaultValue = "90", descKey = I18nUserConfigMsgKeys.BIZ_LOG_RETENTION_DAYS, valueRange = "7 - 3650, <=0 disables cleanup", configTagType = UserConfigTagType.COMMON, confBelong = ConfBelong.CloudDM)
    private Integer       bizLogRetentionDays;
    @UserConfigDef(name = "approvalSqlFileMaxMegaByte", defaultValue = "20", descKey = I18nUserConfigMsgKeys.APPROVAL_SQL_FILE_MAX_MB, valueRange = "1 ~ 20 MB", configTagType = UserConfigTagType.COMMON, confBelong = ConfBelong.CloudDM)
    private Integer       approvalSqlFileMaxMegaByte;
    @UserConfigDef(name = "approvalDmlExplainMaxStatements", defaultValue = "100", descKey = I18nUserConfigMsgKeys.APPROVAL_DML_EXPLAIN_MAX_STATEMENTS, valueRange = "1 ~ 10000", configTagType = UserConfigTagType.COMMON, confBelong = ConfBelong.CloudDM)
    private Integer       approvalDmlExplainMaxStatements;
    @UserConfigDef(name = "approvalDmlExplainMaxStatementMegaByte", defaultValue = "1", descKey = I18nUserConfigMsgKeys.APPROVAL_DML_EXPLAIN_MAX_STATEMENT_MB, valueRange = "1 ~ 20 MB", configTagType = UserConfigTagType.COMMON, confBelong = ConfBelong.CloudDM)
    private Integer       approvalDmlExplainMaxStatementMegaByte;
    @UserConfigDef(name = "hideStandardTicketEntry", defaultValue = "false", descKey = I18nUserConfigMsgKeys.HIDE_STANDARD_TICKET_ENTRY, configTagType = UserConfigTagType.COMMON, confBelong = ConfBelong.CloudDM, kvConfWebOp = ConfigValType.BOOLEAN)
    private Boolean       hideStandardTicketEntry;
    @UserConfigDef(name = "defaultColumnDisplayChars", defaultValue = "250", valueRange = "10~500, default 250", descKey = I18nUserConfigMsgKeys.SQL_RESULT_COL_MAXIMUM_DISPLAY_SIZE, configTagType = UserConfigTagType.QUERY_RESULT, confBelong = ConfBelong.CloudDM)
    private Integer       defaultColumnDisplayChars;
    @UserConfigDef(name = "consoleMetadataCache", defaultValue = "true", valueRange = "true, false", descKey = I18nUserConfigMsgKeys.SQL_RESULT_METADATA_CACHE, configTagType = UserConfigTagType.QUERY_RESULT, confBelong = ConfBelong.CloudDM)
    private Boolean       consoleMetadataCache;
    //
    @UserConfigDef(name = "languageMaxRequests", defaultValue = "50", valueRange = "50 ~ 200", descKey = I18nUserConfigMsgKeys.LANGUAGE_MAX_REQUESTS, configTagType = UserConfigTagType.COMMON, confBelong = ConfBelong.CloudDM)
    private Integer       languageMaxRequests;
    @UserConfigDef(name = "languageMaxRequestsByUser", defaultValue = "2", valueRange = "1 ~ 3", descKey = I18nUserConfigMsgKeys.LANGUAGE_MAX_REQUESTS_BY_USER, configTagType = UserConfigTagType.COMMON, confBelong = ConfBelong.CloudDM)
    private Integer       languageMaxRequestsByUser;
    @UserConfigDef(name = "languageMaxRequestKiloByte", defaultValue = "1024", valueRange = "64 ~ 16384 KiB", descKey = I18nUserConfigMsgKeys.LANGUAGE_MAX_REQUEST_KB, configTagType = UserConfigTagType.COMMON, confBelong = ConfBelong.CloudDM)
    private Integer       languageMaxRequestKiloByte;

    /**
     * Query Result
     */

    @UserConfigDef(name = "onlineSelectRewriteDisable", defaultValue = "false", valueRange = "true, false", descKey = I18nUserConfigMsgKeys.SQL_RESULT_SELECT_REWRITE_DISABLE, configTagType = UserConfigTagType.QUERY_RESULT, confBelong = ConfBelong.CloudDM)
    private Boolean       onlineSelectRewriteDisable;
    @UserConfigDef(name = "onlineResultCacheCapacityMegaByte", defaultValue = "1024", valueRange = "0 ~ 1048576 MB", descKey = I18nUserConfigMsgKeys.SQL_RESULT_CACHE_CAPACITY_MB, configTagType = UserConfigTagType.QUERY_RESULT, confBelong = ConfBelong.CloudDM)
    private Integer       onlineResultCacheCapacityMegaByte;
    //
    @UserConfigDef(name = "onlineMaxRecordCount", defaultValue = "1000", valueRange = "1 ~ 1000000, default 10000 records.", descKey = I18nUserConfigMsgKeys.SQL_RESULT_ONLINE_MAX_RECORD_COUNT, configTagType = UserConfigTagType.QUERY_RESULT, confBelong = ConfBelong.CloudDM)
    private Integer       onlineMaxRecordCount;
    @UserConfigDef(name = "onlineMaxResultSetMegaByte", defaultValue = "60", valueRange = "4~1024 MB, default 60MB", descKey = I18nUserConfigMsgKeys.SQL_RESULT_ONLINE_MAX_RESULT_SET_MB, configTagType = UserConfigTagType.QUERY_RESULT, confBelong = ConfBelong.CloudDM)
    private Integer       onlineMaxResultSetMegaByte;
    @UserConfigDef(name = "onlineMaxColumnMegaByte", defaultValue = "1", valueRange = "1~16 MB, default 1MB", descKey = I18nUserConfigMsgKeys.SQL_RESULT_ONLINE_MAX_COLUMN_MB, configTagType = UserConfigTagType.QUERY_RESULT, confBelong = ConfBelong.CloudDM)
    private Integer       onlineMaxColumnMegaByte;
    @UserConfigDef(name = "onlineMaxElementMegaByte", defaultValue = "1", valueRange = "1~16 MB, 'default 1MB", descKey = I18nUserConfigMsgKeys.SQL_RESULT_ONLINE_MAX_ELEMENT_MB, configTagType = UserConfigTagType.QUERY_RESULT, confBelong = ConfBelong.CloudDM)
    private Integer       onlineMaxElementMegaByte;
    //
    @UserConfigDef(name = "taskMaxRecordCount", defaultValue = "-1", valueRange = "'-1' wont limit, default no limit.", descKey = I18nUserConfigMsgKeys.SQL_RESULT_TASK_MAX_RECORD_COUNT, configTagType = UserConfigTagType.QUERY_RESULT, confBelong = ConfBelong.CloudDM)
    private Integer       taskMaxRecordCount;
    @UserConfigDef(name = "taskMaxResultSetMegaByte", defaultValue = "1024", valueRange = "-1 ~ 2147483647 MB, '-1' wont limit, default 1GB", descKey = I18nUserConfigMsgKeys.SQL_RESULT_TASK_MAX_RESULT_SET_MB, configTagType = UserConfigTagType.QUERY_RESULT, confBelong = ConfBelong.CloudDM)
    private Integer       taskMaxResultSetMegaByte;
    @UserConfigDef(name = "taskMaxColumnMegaByte", defaultValue = "4", valueRange = "-1 ~ 2147483647 MB, '-1' wont limit, default 4MB", descKey = I18nUserConfigMsgKeys.SQL_RESULT_TASK_MAX_COLUMN_MB, configTagType = UserConfigTagType.QUERY_RESULT, confBelong = ConfBelong.CloudDM)
    private Integer       taskMaxColumnMegaByte;
    @UserConfigDef(name = "taskMaxElementMegaByte", defaultValue = "1", valueRange = "-1 ~ 2147483647 MB, '-1' wont limit, default 1MB", descKey = I18nUserConfigMsgKeys.SQL_RESULT_TASK_MAX_ELEMENT_MB, configTagType = UserConfigTagType.QUERY_RESULT, confBelong = ConfBelong.CloudDM)
    private Integer       taskMaxElementMegaByte;

    /**
     * Lock-free DDL (gh-ost, B6): size/row thresholds above which the platform suggests running a
     * large-table ALTER through the lock-free (gh-ost) path instead of a direct ALTER (prd R4 —
     * suggestion only, the user makes the final choice; both keys are admin-tunable here because
     * RootUserConfig is the platform's live admin KV mechanism, while the tool-level
     * GhostPluginConfig ConfigDefs have no persistence path yet).
     */

    @UserConfigDef(name = "ghostSizeThresholdMb", defaultValue = "1024", valueRange = "1 ~ 1048576 MB", descKey = I18nUserConfigMsgKeys.USER_GH_OST_SIZE_THRESHOLD_MB, configTagType = UserConfigTagType.COMMON, confBelong = ConfBelong.CloudDM)
    private Integer       ghostSizeThresholdMb;

    @UserConfigDef(name = "sqlExecutionConcurrency", defaultValue = "15", valueRange = "1 ~ 2147483647", descKey = I18nUserConfigMsgKeys.USER_SQL_EXECUTION_CONCURRENCY, configTagType = UserConfigTagType.COMMON, confBelong = ConfBelong.CloudDM)
    private Integer       sqlExecutionConcurrency;
    @UserConfigDef(name = "sqlExecutionQueueCapacity", defaultValue = "200", valueRange = "1 ~ 10000", descKey = I18nUserConfigMsgKeys.USER_SQL_EXECUTION_QUEUE_CAPACITY, configTagType = UserConfigTagType.COMMON, confBelong = ConfBelong.CloudDM)
    private Integer       sqlExecutionQueueCapacity;
    @UserConfigDef(name = "ghostExecutionConcurrency", defaultValue = "2", valueRange = "1 ~ 200", descKey = I18nUserConfigMsgKeys.USER_GHOST_EXECUTION_CONCURRENCY, configTagType = UserConfigTagType.COMMON, confBelong = ConfBelong.CloudDM)
    private Integer       ghostExecutionConcurrency;
    @UserConfigDef(name = "ghostRowThreshold", defaultValue = "10000000", valueRange = "1 ~ 100000000000 rows", descKey = I18nUserConfigMsgKeys.USER_GH_OST_ROW_THRESHOLD, configTagType = UserConfigTagType.COMMON, confBelong = ConfBelong.CloudDM)
    private Long          ghostRowThreshold;

    /**
     * B6 M1 (auto-route, design §6.7): admin-level gh-ost default options — a JSON object over
     * the 13 task-level {@code GhostOptionsDTO} parameters (e.g. {@code {"chunkSize":2000}}).
     * Runtime merge contract: ticket scene carries no user options → these admin defaults →
     * the plugin {@code GhostPluginConfig} @ConfigDef compile-time fallback. Blank/unset = the
     * plugin defaults apply; malformed JSON is tolerated at read time (fallback + warn log).
     */
    @UserConfigDef(name = "ghostDefaultOptions", defaultValue = "", valueRange = "JSON object of gh-ost options, e.g. {\"chunkSize\":2000,\"verbose\":true}", descKey = I18nUserConfigMsgKeys.USER_GH_OST_DEFAULT_OPTIONS, configTagType = UserConfigTagType.COMMON, confBelong = ConfBelong.CloudDM)
    private String        ghostDefaultOptions;

    /**
     * B6 M1 auto-route kill switch (design §6.7): {@code false} → PRE_DDL precheck performs no
     * ghost evaluation / marking / segment alerting at all — every ALTER goes through the
     * direct chain (status-quo behavior). In-flight dispatched sessions are NOT affected.
     */
    @UserConfigDef(name = "ghostAutoRoute", defaultValue = "true", valueRange = "true / false", descKey = I18nUserConfigMsgKeys.USER_GHOST_AUTO_ROUTE, configTagType = UserConfigTagType.COMMON, confBelong = ConfBelong.CloudDM, kvConfWebOp = ConfigValType.BOOLEAN)
    private Boolean       ghostAutoRoute;

    /**
     * B6 alert-push switch (design §6.2): {@code false} → {@code AlertPushService} silently
     * skips every scene (also serves as the test-environment misfire gate). Send degradation
     * (no messenger configured) is independent of this switch.
     */
    @UserConfigDef(name = "alertPushEnable", defaultValue = "true", valueRange = "true / false", descKey = I18nUserConfigMsgKeys.USER_ALERT_PUSH_ENABLE, configTagType = UserConfigTagType.COMMON, confBelong = ConfBelong.CloudDM, kvConfWebOp = ConfigValType.BOOLEAN)
    private Boolean       alertPushEnable;

    /**
     * Lock-free DML (B7, task 09-17-lockfree-dml): FLAT six-KV parameter plane (裁决 #19 — NO
     * JSON dmlDefaultOptions layer: B7 has no plugin @ConfigDef compile-time fallback tier, so a
     * JSON merge chain would only add tolerance surface). Effective-parameter SNAPSHOTS of these
     * KVs are frozen into each batch task's configData at dispatch (auditability/reproduction,
     * B6 effectiveOptions discipline). Defaults mirror the org spec §9.8.2 (单批 ≤5000 行,
     * 主从延迟 >10s 暂停评估). Read discipline: fail-safe (null/exception → the defaultValue
     * below) + defensive clamping into the WhiteList ranges at resolve time.
     */
    @UserConfigDef(name = "dmlRowThreshold", defaultValue = "1000000", valueRange = "1 ~ 1000000000 rows", descKey = I18nUserConfigMsgKeys.USER_DML_ROW_THRESHOLD, configTagType = UserConfigTagType.COMMON, confBelong = ConfBelong.CloudDM)
    private Long          dmlRowThreshold;
    @UserConfigDef(name = "dmlBatchSize", defaultValue = "5000", valueRange = "1000 ~ 50000 rows", descKey = I18nUserConfigMsgKeys.USER_DML_BATCH_SIZE, configTagType = UserConfigTagType.COMMON, confBelong = ConfBelong.CloudDM)
    private Integer       dmlBatchSize;
    @UserConfigDef(name = "dmlBatchIntervalMs", defaultValue = "1000", valueRange = "0 ~ 60000 ms", descKey = I18nUserConfigMsgKeys.USER_DML_BATCH_INTERVAL_MS, configTagType = UserConfigTagType.COMMON, confBelong = ConfBelong.CloudDM)
    private Integer       dmlBatchIntervalMs;
    @UserConfigDef(name = "dmlLagThresholdSec", defaultValue = "10", valueRange = "1 ~ 3600 s", descKey = I18nUserConfigMsgKeys.USER_DML_LAG_THRESHOLD_SEC, configTagType = UserConfigTagType.COMMON, confBelong = ConfBelong.CloudDM)
    private Integer       dmlLagThresholdSec;
    @UserConfigDef(name = "dmlBatchTimeoutSec", defaultValue = "300", valueRange = "10 ~ 3600 s", descKey = I18nUserConfigMsgKeys.USER_DML_BATCH_TIMEOUT_SEC, configTagType = UserConfigTagType.COMMON, confBelong = ConfBelong.CloudDM)
    private Integer       dmlBatchTimeoutSec;

    /**
     * B7 auto-route kill switch (ghostAutoRoute semantics verbatim): {@code false} → the precheck
     * performs NO DML batch evaluation / marking / segmentation / no-key rejection at all — every
     * DML goes through the direct chain (status-quo behavior). In-flight dispatched batch tasks
     * are NOT affected (they run to completion through the chain + sweep).
     */
    @UserConfigDef(name = "dmlBatchAutoRoute", defaultValue = "true", valueRange = "true / false", descKey = I18nUserConfigMsgKeys.USER_DML_BATCH_AUTO_ROUTE, configTagType = UserConfigTagType.COMMON, confBelong = ConfBelong.CloudDM, kvConfWebOp = ConfigValType.BOOLEAN)
    private Boolean       dmlBatchAutoRoute;

    /**
     * DingTalk approval bridge outbound (task 10-09-dingtalk-approval-bridge, design §3.2): the
     * bridge service holds the ONLY DingTalk app + Stream connection; open-cdm calls it to
     * create/cancel approval flow instances for External-channel approval rows (PROD_DML DIRECT
     * tickets + DM_PROD_RELEASE approval tickets). Read discipline: fail-safe (null/exception →
     * the defaultValue below) + defensive clamping of the timeout into the WhiteList Range; the
     * enable switch fails CLOSED — an unreadable switch means NO outbound at all (pure pull-mode
     * fallback, 09-16 architecture stays fully functional through the inbound open commands).
     */
    @UserConfigDef(name = "dingBridgeBaseUrl", defaultValue = "", valueRange = "http(s)://host[:port][/prefix] of the bridge service; blank = outbound skipped", descKey = I18nUserConfigMsgKeys.USER_DING_BRIDGE_BASE_URL, configTagType = UserConfigTagType.COMMON, confBelong = ConfBelong.CloudDM)
    private String        dingBridgeBaseUrl;
    @UserConfigDef(name = "dingBridgePublicBaseUrl", defaultValue = "", valueRange = "https://public-domain; blank = no public release link", descKey = I18nUserConfigMsgKeys.USER_DING_BRIDGE_PUBLIC_BASE_URL, configTagType = UserConfigTagType.COMMON, confBelong = ConfBelong.CloudDM)
    private String        dingBridgePublicBaseUrl;
    @UserConfigDef(name = "dingBridgeAuthToken", defaultValue = "", valueRange = "token sent as the X-Bridge-Auth header on outbound bridge calls", descKey = I18nUserConfigMsgKeys.USER_DING_BRIDGE_AUTH_TOKEN, configTagType = UserConfigTagType.COMMON, confBelong = ConfBelong.CloudDM, isSecret = true)
    private String        dingBridgeAuthToken;
    @UserConfigDef(name = "dingOaLedgerApiSecret", defaultValue = "", descKey = I18nUserConfigMsgKeys.USER_DING_OA_LEDGER_API_SECRET, configTagType = UserConfigTagType.COMMON, confBelong = ConfBelong.CloudDM, isSecret = true)
    private String        dingOaLedgerApiSecret;
    @UserConfigDef(name = "dingOaLedgerAccessKey", defaultValue = "", descKey = I18nUserConfigMsgKeys.USER_DING_OA_LEDGER_ACCESS_KEY, configTagType = UserConfigTagType.COMMON, confBelong = ConfBelong.CloudDM)
    private String        dingOaLedgerAccessKey;
    @UserConfigDef(name = "dingBridgeTimeoutMs", defaultValue = "10000", valueRange = "1000 ~ 60000 ms", descKey = I18nUserConfigMsgKeys.USER_DING_BRIDGE_TIMEOUT_MS, configTagType = UserConfigTagType.COMMON, confBelong = ConfBelong.CloudDM)
    private Integer       dingBridgeTimeoutMs;

    /**
     * Bridge outbound kill switch (dmlBatchAutoRoute semantics verbatim): {@code false} → EVERY
     * outbound call is skipped (flows/create, flows/cancel, compensation sweep) and applicable
     * rows stay at NOT_STARTED — behavior degrades to the 09-16 pure pull-mode (the bridge
     * reconciles through the open read endpoints). In-flight local flows are NOT affected, and
     * the inbound open command plane is completely independent of this switch. Default false =
     * zero-behavior-change rollout (design §11).
     */
    @UserConfigDef(name = "dingBridgeOutboundEnable", defaultValue = "false", valueRange = "true / false", descKey = I18nUserConfigMsgKeys.USER_DING_BRIDGE_OUTBOUND_ENABLE, configTagType = UserConfigTagType.COMMON, confBelong = ConfBelong.CloudDM, kvConfWebOp = ConfigValType.BOOLEAN)
    private Boolean       dingBridgeOutboundEnable;

    /**
     * Strict flow-binding tier for inbound external commands (ADR-012 Decision 3, task
     * 10-11-approval-round-binding — RESERVATION, default false): when true, a three-state
     * command (approve/reject/cancel) MISSING externalFlowId or externalRound is rejected
     * (FLOW_ID_MISSING / ROUND_MISSING) instead of skipping the consistency check. The default
     * (and read-failure fallback) is the TOLERANT tier — "missing ⇒ reject" would breach the
     * frozen openapi-orchestration §5.4 "ticketId-only minimal call" contract, so flipping this
     * switch is a gray-release decision that requires bridge-upgrade integration-test evidence
     * (the §10.6 "events may precede the outbound response" boundary). Mismatch rejections
     * (FLOW_ID_MISMATCH / ROUND_MISMATCH) are ALWAYS on and independent of this switch.
     */
    @UserConfigDef(name = "govExternalCommandStrictFlow", defaultValue = "false", valueRange = "true / false", descKey = I18nUserConfigMsgKeys.USER_GOV_EXTERNAL_COMMAND_STRICT_FLOW, configTagType = UserConfigTagType.COMMON, confBelong = ConfBelong.CloudDM, kvConfWebOp = ConfigValType.BOOLEAN)
    private Boolean       govExternalCommandStrictFlow;

    /**
     * Schema gate fail-closed master switches (ADR-011 M6, task 10-11-schema-gate-fail-closed):
     * registration brings the two formerly HIDDEN global switches (root-owned dm_sys_user_conf
     * rows editable only by direct DB writes — no UI, no audit) into the @UserConfigDef
     * whitelist, so they gain the existing upsertUserConfigs channel (UI + UPDATE_SYSTEM_CONFIG
     * HIGH audit). Keys/names unchanged — the engine read points (fetchSystemConf) are untouched.
     * Semantics REDEFINED: true (default; null/read failure also fail closed) = fail-closed —
     * an UNVERIFIABLE gate conclusion denies dispatch. false = platform-level break-glass —
     * UNVERIFIABLE degrades to the legacy WARN_SKIP pass-with-event behavior. Confirmed
     * BLOCK violations are NEVER degraded by these switches (the old escape hatch that could
     * silence proven violations is removed). Per-release precision is the override table's job
     * (dm_gov_schema_gate_override + GOV_SCHEMA_GATE_OVERRIDE label).
     */
    @UserConfigDef(name = "govReleaseSchemaPrecheckBlock", defaultValue = "true", valueRange = "true / false", descKey = I18nUserConfigMsgKeys.USER_GOV_SCHEMA_PRECHECK_FAIL_CLOSED, configTagType = UserConfigTagType.COMMON, confBelong = ConfBelong.CloudDM, kvConfWebOp = ConfigValType.BOOLEAN)
    private Boolean       govReleaseSchemaPrecheckBlock;
    @UserConfigDef(name = "govReleaseSchemaDiffBlock", defaultValue = "true", valueRange = "true / false", descKey = I18nUserConfigMsgKeys.USER_GOV_SCHEMA_DIFF_FAIL_CLOSED, configTagType = UserConfigTagType.COMMON, confBelong = ConfBelong.CloudDM, kvConfWebOp = ConfigValType.BOOLEAN)
    private Boolean       govReleaseSchemaDiffBlock;

    /**
     * Tencent Cloud (DBbrain)
     */

    @UserConfigDef(name = "tencentCloudSecretId", descKey = I18nUserConfigMsgKeys.TENCENT_CLOUD_SECRET_ID, valueRange = "Tencent Cloud sub-account SecretId (QcloudDBBRAINReadOnlyAccess)", configTagType = UserConfigTagType.TENCENT_CLOUD, confBelong = ConfBelong.Common, isSecret = true, secretEcho = true)
    private String        tencentCloudSecretId;
    @UserConfigDef(name = "tencentCloudSecretKey", descKey = I18nUserConfigMsgKeys.TENCENT_CLOUD_SECRET_KEY, valueRange = "Tencent Cloud sub-account SecretKey", configTagType = UserConfigTagType.TENCENT_CLOUD, confBelong = ConfBelong.Common, isSecret = true)
    private String        tencentCloudSecretKey;

    //    /**
    //     * CloudCanal IM config
    //     */
    //
    //    @UserConfigDef(name = "alertImType", descKey = I18nUserConfigMsgKeys.USER_CONFIG_ALERT_IM_TYPE, valueRange = "dingtalk / weixin / feishu / slack / discord / custom", configTagType = UserConfigTagType.CC_IM_ALERT, confBelong = ConfBelong.CloudCanal)
    //    private AlertImType           alertImType;
    //    @UserConfigDef(name = "defaultImAlertUrl", descKey = I18nUserConfigMsgKeys.USER_CONFIG_DEFAULT_IM_ALERT_URL, configTagType = UserConfigTagType.CC_IM_ALERT, confBelong = ConfBelong.CloudCanal)
    //    private String                defaultImAlertUrl;
    //    @UserConfigDef(name = "criticalImAlertUrl", descKey = I18nUserConfigMsgKeys.USER_CONFIG_CRITICAL_IM_ALERT_URL, configTagType = UserConfigTagType.CC_IM_ALERT, confBelong = ConfBelong.CloudCanal)
    //    private String                criticalImAlertUrl;
    //    @UserConfigDef(name = "webHookProxyHost", descKey = I18nUserConfigMsgKeys.USER_CONFIG_WEBHOOK_PROXY_HOST, configTagType = UserConfigTagType.CC_IM_ALERT, confBelong = ConfBelong.CloudCanal)
    //    private String                webHookProxyHost;
    //    @UserConfigDef(name = "imAlertAtAll", defaultValue = "false", descKey = I18nUserConfigMsgKeys.USER_CONFIG_IM_ALERT_AT_ALL, configTagType = UserConfigTagType.CC_IM_ALERT, confBelong = ConfBelong.CloudCanal, kvConfWebOp = ConfigValType.BOOLEAN)
    //    private Boolean               imAlertAtAll;
    //
    //    /**
    //     * CloudCanal SMS config
    //     */
    //
    //    @UserConfigDef(name = "alertSmsType", defaultValue = "alibaba_cloud", descKey = I18nUserConfigMsgKeys.USER_CONFIG_ALERT_SMS_TYPE, valueRange = "alibaba_cloud", configTagType = UserConfigTagType.CC_SMS_ALERT, confBelong = ConfBelong.CloudCanal)
    //    private AlertSmsType          alertSmsType;
    //    @UserConfigDef(name = "smsSignName", descKey = I18nUserConfigMsgKeys.USER_CONFIG_SMS_SIGN_NAME, valueRange = "Certified sms sender name", configTagType = UserConfigTagType.CC_SMS_ALERT, confBelong = ConfBelong.CloudCanal)
    //    private String                smsSignName;
    //    @UserConfigDef(name = "taskErrorSmsTc", descKey = I18nUserConfigMsgKeys.USER_CONFIG_TASK_ERROR_SMS_TC, valueRange = "SMS template code, content e.g.,CloudCanal DataJob error,message:${errMsg}", configTagType = UserConfigTagType.CC_SMS_ALERT, confBelong = ConfBelong.CloudCanal)
    //    private String                taskErrorSmsTc;
    //    @UserConfigDef(name = "taskRecoverSmsTc", descKey = I18nUserConfigMsgKeys.USER_CONFIG_TASK_RECOVER_SMS_TC, valueRange = "SMS template code, content e.g.,CloudCanal DataJob recover,message:${msg}", configTagType = UserConfigTagType.CC_SMS_ALERT, confBelong = ConfBelong.CloudCanal)
    //    private String                taskRecoverSmsTc;
    //    @UserConfigDef(name = "smsAccessKey", descKey = I18nUserConfigMsgKeys.USER_CONFIG_SMS_ACCESS_KEY, valueRange = "Access key for SMS service", configTagType = UserConfigTagType.CC_SMS_ALERT, confBelong = ConfBelong.CloudCanal)
    //    private String                smsAccessKey;
    //    @UserConfigDef(name = "smsSecretKey", descKey = I18nUserConfigMsgKeys.USER_CONFIG_SMS_SECRET_KEY, valueRange = "Secret key for SMS service", configTagType = UserConfigTagType.CC_SMS_ALERT, confBelong = ConfBelong.CloudCanal, isSecret = true)
    //    private String                smsSecretKey;
    //
    //    /**
    //     * CloudCanal Voice config
    //     */
    //
    //    @UserConfigDef(name = "alertMobileType", defaultValue = "alibaba_cloud", descKey = I18nUserConfigMsgKeys.USER_CONFIG_ALERT_MOBILE_TYPE, valueRange = "alibaba_cloud", configTagType = UserConfigTagType.CC_MOBILE_ALERT, confBelong = ConfBelong.CloudCanal)
    //    private AlertVoiceType        alertMobileType;
    //    @UserConfigDef(name = "taskErrorMobileTc", descKey = I18nUserConfigMsgKeys.USER_CONFIG_TASK_ERROR_MOBILE_TC, valueRange = "Mobile template code, content e.g.,CloudCanal DataJob delay ${delaySecond} seconds,numberic ID:${jobId}", configTagType = UserConfigTagType.CC_MOBILE_ALERT, confBelong = ConfBelong.CloudCanal)
    //    private String                taskErrorMobileTc;
    //    @UserConfigDef(name = "taskRecoverMobileTc", descKey = I18nUserConfigMsgKeys.USER_CONFIG_TASK_RECOVER_MOBILE_TC, valueRange = "Mobile template code, content e.g.,CloudCanal DataJob recovery from delay,numberic ID:${jobId}", configTagType = UserConfigTagType.CC_MOBILE_ALERT, confBelong = ConfBelong.CloudCanal)
    //    private String                taskRecoverMobileTc;
    //    @UserConfigDef(name = "mobileAccessKey", descKey = I18nUserConfigMsgKeys.USER_CONFIG_MOBILE_ACCESS_KEY, valueRange = "Access key for mobile service", configTagType = UserConfigTagType.CC_MOBILE_ALERT, confBelong = ConfBelong.CloudCanal)
    //    private String                mobileAccessKey;
    //    @UserConfigDef(name = "mobileSecretKey", descKey = I18nUserConfigMsgKeys.USER_CONFIG_MOBILE_SECRET_KEY, valueRange = "Secret key for mobile service", configTagType = UserConfigTagType.CC_MOBILE_ALERT, confBelong = ConfBelong.CloudCanal, isSecret = true)
    //    private String                mobileSecretKey;
    //    @UserConfigDef(name = "mobileProxyAddr", descKey = I18nUserConfigMsgKeys.USER_CONFIG_MOBILE_PROXY_ADDR, valueRange = "http://ip:port or https://ip:port", configTagType = UserConfigTagType.CC_MOBILE_ALERT, confBelong = ConfBelong.CloudCanal)
    //    private String                mobileProxyAddr;
}
