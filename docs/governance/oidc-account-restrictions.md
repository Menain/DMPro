# OIDC 账号的本地密码与 MFA 限制

## 规则

OIDC 账号**只允许通过 OIDC 单点登录认证**，平台内不再保留第二套认证材料：

- 不展示、不允许设置或修改登录密码；
- 不允许使用账号 + 密码登录；
- 不允许在平台内开启 MFA —— 二次认证由身份提供方（IdP）负责。

判定口径：`dm_auth_user.bind_type = 'OIDC'`（`AccountBindType.OIDC`）。其他绑定类型（LDAP、AD、钉钉、飞书、企业微信）不受此规则影响，仍可按 `allow_local` 使用本地账号密码与平台 MFA。

## 前端

| 位置 | 行为 |
|------|------|
| 设置 → 个人资料 → 账户信息 | `bindType === 'OIDC'` 时不渲染「登录密码」行（`UserCenter.vue` 的 `isOidcAccount`） |
| 设置 → 安全 | 同一判定下不渲染「多因子认证」区块；AK/SK 等其他安全项不受影响 |
| 子账号管理 → 修改 | `subaccount/index.vue` 中 OIDC 账号隐藏「允许使用本地账号登录」开关与本地账号/密码字段；初始 `allowLocal` 一律按 `false` 处理 |

OIDC 账号的「来源」「关联账号」展示保持不变。

## 后端强制

仅隐藏 UI 不足以形成约束，服务端在各入口同时拒绝：

| 入口 | 处理 |
|------|------|
| `LoginServiceImpl.loginByLocal` | 命中 OIDC 账号直接返回登录失败（`LOGIN_FAIL_OIDC_PASSWORD_DISABLED`），且**不累计密码错误次数、不锁定账号**，避免影响正常的 SSO 登录 |
| `LoginServiceImpl.loginDone` | OIDC 账号跳过平台本地 MFA 挑战，直接签发 Token；即使历史数据 `use_mfa = 1` 同样跳过 |
| `RdpUserServiceImpl.resetPwdWithOriginPwd` | 个人修改密码返回失败（`USER_OIDC_PASSWORD_DISABLED`） |
| `RdpUserServiceImpl.resetPassword` | 验证码重置密码（管理端 / 找回密码）对 OIDC 账号返回 `USER_OIDC_PASSWORD_DISABLED`，不写入密码 |
| `RdpUserServiceImpl.updateSubAccount` | 管理端修改 OIDC 子账号时强制 `allow_local = false`，忽略请求中的 `allowLocal`，同时不写入请求携带的密码 |
| `LoginMFAServiceImpl.initMFA/resetMFA` | OIDC 账号开启或重置 MFA 抛出 `MFA_OIDC_NOT_SUPPORTED` |

关闭 MFA（`closeMfaSettings`）仍然开放，用于清理历史遗留的已开启 MFA 数据。

### 历史数据

上线前已存在的 OIDC 账号可能带有 `allow_local = 1` 或 `use_mfa = 1`：

- 密码登录被 `loginByLocal` 的 bindType 校验拦截，`allow_local` 不再是放行条件；
- 登录不再触发本地 MFA 挑战；
- 管理员下次编辑该账号时，`allow_local` 会被后台重置为 `false`。

## 文案

新增 i18n key（`I18nRdpMsgKeys` + `rdp/static/i18n/msg*.properties`）：

- `LOGIN_FAIL_OIDC_PASSWORD_DISABLED`
- `USER_OIDC_PASSWORD_DISABLED`
- `MFA_OIDC_NOT_SUPPORTED`

## 改动文件

| 端 | 文件 |
|----|------|
| 前端 | `frontend/src/views/system/UserCenter.vue`、`frontend/src/views/system/subaccount/index.vue` |
| 后端 | `LoginServiceImpl.java`、`LoginMFAServiceImpl.java`、`RdpUserServiceImpl.java` |
| 资源 | `global/i18n/I18nRdpMsgKeys.java`、`rdp/static/i18n/msg.properties`、`msg_zh_CN.properties`、`msg_en_US.properties` |

## 验证

- 后端：`./gradlew :cgdm-console:compileJava --offline`
- 前端：`npx eslint src/views/system/UserCenter.vue src/views/system/subaccount/index.vue`

改动涉及后端与前端资源，需重启后端、重新构建前端后生效。
