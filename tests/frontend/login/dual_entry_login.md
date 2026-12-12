# 登录双入口:选择页 /dologin 与 OIDC 直跳页 /login

## Purpose

验证登录拆分为两个 URL 入口后的行为:`#/dologin` 完整保留本地账密 + OIDC 选择登录页全部功能;`#/login` 无回调参数时自动发起一次 OIDC 跳转且不渲染账密表单/提供方切换按钮,带 `token` / `mfa=1` / `error` 回调参数时复用补全 / MFA / 错误处理且不自动跳转。主要防止的回归:直跳页泄露账密表单或选择按钮、自动跳转重复触发或死循环重试、回调三形态被直跳劫持、选择页「重新登录」误跳直跳页、退出登录后仍处于登录态或落点错误、401 会话过期落点错误、`#/dologin` 直达被 bootstrap 的 getUserInfo 探测 401 劫持回 `#/login`。

## Scope

- 页面与路由:`#/dologin`(name `DoLogin`)、`#/login`(name `Login`,route meta `directOidc`),同一组件 `frontend/src/views/login/index.vue` 双路由复用。
- 入口:直接输入 URL / 刷新、后端 SSO 回调重定向(`CallbackController` → `#/login?token=…` / `#/login?mfa=1&…` / `#/login?error=…`)、退出登录、Logo 点击、401 会话过期。
- 关联接口与状态:`/globalSettings`、`/api/entry/dmGlobalSettings`(loginDef / loginDefault / personal / publicKey)、`/requestJumpUrl`、`/login`、`/loginMfaValid`、`/checkSupplement`、`/api/entry/user/queryLoginUser`(bootstrap 探测)。
- 关联源码:`frontend/src/router/index.js`、`frontend/src/views/login/index.vue`、`frontend/src/App.vue`(登录入口 hash 快速路径)、`components/layout/AppUserActions.vue`(退出后跳 `#/dologin`);零改动约束文件:`frontend/src/services/http/request.js`(`SELF_HANDLED_ERROR_URLS` 与 401 跳转)、`components/DmLogoHeader.vue`、`views/system/UserCenter.vue`。
- 后端退出链路(2026-12-05 起):`DmHomeController` / `CallbackController` 退出后重定向 `#/login`,并清理 `dm_jwt_token` 的全部作用域(带 Domain 与 host-only 两种,见部署文档 §7.3);`#/dologin` 不作为对外入口,只由登录页回退链接进入。401 会话过期同样由前端跳 `#/login`。
- 不覆盖:后端 `CallbackController` 回调生成逻辑、IdP 侧认证流程本身、初始化页(`#/initialization`)、桌面端(isDesktop)分支、注册补全字段的后端校验规则。

## Preconditions

- 后端单机模式运行于 `http://localhost:8222`(启动 cwd 必须为 `backend/`,由用户自行启停);前端使用 `npm run serve:dm` 或经 `cd package && ./all_build.sh web` 打包后由后端托管访问。
- 账号:一个可账密登录的子账号(凭据由测试执行者在浏览器中输入,不在本文档记录);覆盖退出/过期场景需该账号处于已登录状态。
- OIDC:覆盖「直跳成功」场景需环境已配置可用 OIDC 提供方(`dmGlobalSettings.loginDef` 含 `loginType=OIDC` 且 `available=true`);覆盖「回退链接」场景需 OIDC 缺失或不可用的环境(或按 Skip Conditions 用失败替代)。
- 稳定初始状态:每个场景开始前确认当前登录态(已登录/未登录)与目标 URL hash;浏览器测试标签页放入 `codex` 分组,复用用户 Chrome 已有登录态,不读取 Cookie/Token 等认证数据。
- 允许的数据写入范围:仅登录/登出动作与表单提交;不创建、修改、删除任何业务数据。

## Test Data

| 编号  | 数据说明 | 构造方式 | 唯一标识 | 清理方式 |
|-----|------|------|------|------|
| D01 | 可账密登录的子账号 | 环境已有账号,凭据由执行者掌握 | 不记录 | 无需清理 |
| D02 | 模拟 error 回调 URL | 手工构造 hash:`#/login?error=codex_test_error&error_description=dual_entry_simulated` | `codex_test_error` | 无需清理(URL 即数据) |
| D03 | 模拟 mfa 回调 URL(无效/缺失 token) | 手工构造 hash:`#/login?mfa=1` 与 `#/login?mfa=1&mfaPreActionToken=codex_invalid_token` | `codex_invalid_token` | 无需清理 |
| D04 | 模拟 token 补全回调 URL(无效 token) | 手工构造 hash:`#/login?token=codex_invalid_token&account=codex_user` | `codex_invalid_token` | 无需清理 |

真实边界说明:回调三形态的参数名(`token` / `mfa=1` + `mfaPreActionToken` / `error` + `error_description`)来自后端 `CallbackController` 重定向与前端 `applyCallbackQuery` 的现有实现;直跳触发条件(`loginDef` 中 `loginType === 'OIDC'` 且 `available`)来自 `views/login/index.vue` 当前代码。带**有效** `token` / `mfaPreActionToken` 的回调无法脱离真实 IdP/后端会话构造,见 Skip Conditions。

## Suites

### DUAL-SMOKE-01 选择页 #/dologin 未登录直达

- 风险/目的:P0,确认 `#/dologin` 新鲜加载不被 bootstrap 的 getUserInfo 401 探测劫持到 `#/login`,且功能与旧版 `#/login` 一致。
- 初始路由与状态:未登录(如已登录先执行退出),地址栏直接输入 `http://localhost:8222/#/dologin` 并刷新。
- 测试数据:D01(仅观察页面,不提交)。
- 准备方法:确认 Network 面板开启,保留本次加载记录。
- Chrome 操作:
    1. 地址栏输入 `#/dologin` 完整 URL 并回车/刷新。
    2. 观察面板标题、副标题、表单控件与 Network 请求。
- 预期结果:
    1. URL 保持 `#/dologin`,未变成 `#/login`,未发起 OIDC 跳转。
    2. 面板标题为「欢迎回来」(en: Welcome back),副标题「登录到您的工作空间」可见。
    3. 账号、密码输入框与「登录」主按钮可见;`loginDef` 多于 1 项时提供方切换按钮排可见。
    4. Network 中无 `/requestJumpUrl` 自动调用;无 401 重定向到 `#/login` 的跳转。
- 恢复/清理:无。

### DUAL-SMOKE-02 直跳页 #/login 无参数自动跳转

- 风险/目的:P0,确认 `#/login` 无回调参数时只显示跳转态并自动发起一次 OIDC 跳转,任何时刻不渲染账密表单/提供方切换/大跳转按钮。
- 初始路由与状态:未登录;环境已配置可用 OIDC(D01 环境前提)。
- 测试数据:无。
- 准备方法:开启 Network 面板并过滤 `requestJumpUrl`。
- Chrome 操作:
    1. 地址栏输入 `http://localhost:8222/#/login` 并回车。
    2. 观察页面渲染与 Network。
- 预期结果:
    1. 面板标题为「统一认证登录」,面板内只有加载动画与「正在跳转统一认证…」文案。
    2. 不出现账号/密码输入框、登录按钮、提供方切换按钮、大跳转按钮。
    3. Network 中 `/requestJumpUrl` 恰好出现 1 次(请求体 `type=OIDC`),随后浏览器开始跳转 IdP(URL 变为 IdP 地址)。
    4. 等待跳转期间无全屏遮罩堆叠,页面可正常渲染左侧 hero。
- 恢复/清理:跳转 IdP 后返回 about:blank 或重新导航到本地地址,不完成 IdP 登录。

### DUAL-MAIN-01 选择页账密登录主流程

- 风险/目的:P0,确认迁移后选择页账密登录(含 MFA 账号分支)与旧版一致。
- 初始路由与状态:未登录,位于 `#/dologin`。
- 测试数据:D01。
- 准备方法:无。
- Chrome 操作:
    1. 输入 D01 账号密码,点击「登录」。
    2. 若账号开启 MFA,输入 6 位验证码并提交。
- 预期结果:
    1. 登录成功后离开登录页,进入工作台(默认 `/sql` 或 defaultRedirectUrl)。
    2. 全程 URL 未出现 `#/login` 直跳态。
    3. 密码错误时出现错误 Toast,停留在 `#/dologin`,表单不丢失焦点状态。
- 恢复/清理:退出登录回到未登录态(退出落到 `#/login`,见 DUAL-MAIN-07)。

### DUAL-MAIN-02 选择页提供方切换与大跳转按钮

- 风险/目的:P1,确认选择页 OIDC 手动跳转链路未被直跳改造破坏。
- 初始路由与状态:未登录,位于 `#/dologin`,`loginDef` 含 OIDC 且 available。
- 测试数据:无。
- 准备方法:开启 Network 过滤 `requestJumpUrl`。
- Chrome 操作:
    1. 点击提供方切换按钮中的 OIDC 项。
    2. 点击面板中的大跳转按钮。
- 预期结果:
    1. 切换后账密表单隐藏,出现带提供方图标/名称的大跳转按钮。
    2. 点击大跳转按钮后 `/requestJumpUrl` 调用 1 次并跳转 IdP。
    3. 切回账密提供方,表单恢复,输入框为空。
- 恢复/清理:不完成 IdP 登录,返回本地 `#/dologin`。

### DUAL-MAIN-03 回调形态一:error 参数

- 风险/目的:P0,确认 `#/login?error=…` 不触发自动跳转,错误以 Toast + 面板错误态呈现,并有且仅有一个「使用账号密码登录」回退链接。
- 初始路由与状态:未登录。
- 测试数据:D02。
- 准备方法:开启 Network 过滤 `requestJumpUrl`。
- Chrome 操作:
    1. 地址栏输入 D02 的完整 URL 并回车。
    2. 观察 Toast 与面板;点击「使用账号密码登录」链接。
- 预期结果:
    1. Network 中无 `/requestJumpUrl` 调用,不发生 IdP 跳转。
    2. 出现错误 Toast,内容含 `codex_test_error:dual_entry_simulated`;面板同时显示该错误文案(红色)。
    3. 面板无账密表单、无提供方切换按钮;有且仅有一个「使用账号密码登录」链接。
    4. 点击链接后 URL 变为 `#/dologin`(SPA 切换、页面不整刷),显示完整账密表单,「欢迎回来」标题与副标题可见。
- 恢复/清理:无。

### DUAL-MAIN-04 回调形态二:mfa=1 参数

- 风险/目的:P0,确认 `#/login?mfa=1&…` 不触发自动跳转、MFA UI 正常,且直跳页「重新登录」重新进 OIDC 而非回退账密表单;缺失/无效 token 时错误呈现且不死循环。
- 初始路由与状态:未登录;环境已配置可用 OIDC。
- 测试数据:D03。
- 准备方法:开启 Network 过滤 `requestJumpUrl`。
- Chrome 操作:
    1. 访问 `#/login?mfa=1&mfaPreActionToken=codex_invalid_token`。
    2. 观察 URL 与 MFA UI;输入任意 6 位数字提交,观察失败 Toast;点击「重新登录」。
    3. 重新访问 `#/login?mfa=1`(不带 token)。
- 预期结果:
    1. 步骤 1 后地址栏 query 被清空(URL 变为 `#/login`),但**不**发起自动 OIDC 跳转,面板显示「多因子认证验证码」标题与 MFA 输入框,无提供方切换按钮。
    2. 提交无效 token 后出现错误 Toast,停留 MFA UI;Network 无 `requestJumpUrl`。
    3. 点击「重新登录」后:MFA UI 消失,面板显示「正在跳转统一认证…」,`/requestJumpUrl` 新调用 1 次并跳转 IdP(不回退到账密表单)。
    4. 步骤 3(缺失 token)访问后:Toast「MFA 登录状态无效,请重新登录。」,面板显示同文案错误态 + 「使用账号密码登录」链接;`/requestJumpUrl` 调用 0 次,无循环刷新。
- 恢复/清理:不完成 IdP 登录,返回本地页面。

### DUAL-MAIN-05 回调形态三:token 补全参数

- 风险/目的:P0,确认 `#/login?token=…` 不触发自动跳转,补全表单复用现有逻辑且无选择按钮。
- 初始路由与状态:未登录。
- 测试数据:D04。
- 准备方法:开启 Network 过滤 `requestJumpUrl`。
- Chrome 操作:
    1. 地址栏输入 D04 的完整 URL 并回车。
    2. 观察补全表单;点击「补全信息并登录」提交无效 token;点击「返回」。
- 预期结果:
    1. Network 无 `/requestJumpUrl` 调用;面板显示补全表单(用户名/手机号(可选)/邮箱(可选)),账号输入框预填 `codex_user`。
    2. 无提供方切换按钮、无账密表单。
    3. 提交后出现后端错误 Toast(无效 token),停留补全表单。
    4. 点击「返回」后:补全表单消失,面板显示「正在跳转统一认证…」并发起 1 次 `/requestJumpUrl`(直跳页语义:回到 IdP,不回退账密表单);环境 OIDC 不可用时则显示错误态 + 回退链接。
- 恢复/清理:不完成 IdP 登录。

### DUAL-MAIN-06 OIDC 不可用回退链接

- 风险/目的:P0,确认 OIDC 缺失/不可用/跳转失败时直跳页显示错误信息 + 回退链接,不死循环重试。
- 初始路由与状态:未登录;环境未配置 OIDC,或 `loginDef` 中 OIDC `available=false`,或 `/requestJumpUrl` 返回失败。
- 测试数据:无。
- 准备方法:开启 Network 过滤 `requestJumpUrl`。
- Chrome 操作:
    1. 访问 `#/login`。
    2. 观察面板;点击「使用账号密码登录」链接;再用浏览器后退。
- 预期结果:
    1. 面板显示错误文案(OIDC 缺失时为「统一认证登录不可用」;`available=false` 且有 errorInfo 时为格式化后的 errorInfo;接口失败时为接口错误信息)+ 「使用账号密码登录」链接;无账密表单。
    2. `/requestJumpUrl` 至多调用 1 次,无重复重试、无循环刷新。
    3. 点击链接落到 `#/dologin`,账密表单完整可用。
    4. 后退回到 `#/login` 时重新进入直跳逻辑(重新判定一次,仍失败则再次显示错误态,不循环)。
- 恢复/清理:无。

### DUAL-MAIN-07 退出登录落点与登录态清除

- 风险/目的:P0,确认退出登录后固定落到唯一对外入口 `#/login` 且不再处于登录态;防止旧版本 logout 响应里刷新逻辑写出第二条 host-only cookie,导致「点了注销又回到系统里」。
- 初始路由与状态:D01 已登录,位于工作台任意页。
- 测试数据:D01。
- 准备方法:开启 Network 面板;本地退出与 OIDC 退出各执行一次(账号绑定方式决定走哪条分支)。
- Chrome 操作:
    1. 通过用户菜单执行「退出登录」。
    2. 观察落点 URL、页面与 Network 中的 `/logout`、`/callback/logout` 响应。
    3. 在落点页按浏览器刷新;再新开一个标签页访问站点根地址。
- 预期结果:
    1. 退出后 URL 为 `#/login`(不是 `#/dologin`):OIDC 可用时显示「正在跳转统一认证…」并自动发起 1 次 `/requestJumpUrl`;OIDC 不可用时显示错误态 + 回退链接。
    2. `/logout` 与 `/callback/logout` 均为 302,`Location` 指向 IdP 退出地址或 `<部署地址>/#/login`,不出现跳回工作台的整页刷新。
    3. 落点页刷新后仍按 `#/login` 直跳逻辑处理;新标签访问根地址进入登录页而不是工作台,期间无 `queryLoginUser` 成功返回用户信息的认证态。
    4. 不出现自动 `#/dologin` 落点;`#/dologin` 只由登录页回退链接进入。
    5. 观察期间不读取 Cookie / Token 等认证数据,只依据 URL、页面与接口认证结果判断。
- 恢复/清理:保持未登录态或按需重新登录。

### DUAL-FAILURE-01 401 会话过期落点

- 风险/目的:P1,确认会话过期时 request.js 的 `name:'Login'` 跳转落到直跳页(该文件零 diff)。
- 初始路由与状态:D01 已登录,停留在工作台页面;使会话失效(等待过期或由用户在另一标签退出)。
- 测试数据:D01。
- 准备方法:与用户协调会话失效方式,不伪造/读取 Token。
- Chrome 操作:
    1. 会话失效后在工作台触发任一接口请求(切换页面或刷新数据)。
- 预期结果:
    1. 出现会话过期提示后跳转到 `#/login`,随后按直跳页逻辑处理(自动 OIDC 跳转或错误回退态)。
    2. 不落在 `#/dologin`。
- 恢复/清理:重新登录 D01。

### DUAL-REPEAT-01 直跳只触发一次与双击防护

- 风险/目的:P1,确认组件复用与快速重复导航下自动跳转不重复触发。
- 初始路由与状态:未登录;OIDC 可用或不可用均可(不可用时观察判定次数)。
- 测试数据:无。
- 准备方法:开启 Network 过滤 `requestJumpUrl`,清空记录。
- Chrome 操作:
    1. 访问 `#/dologin`,等待页面就绪。
    2. 点击页内 Logo(DmLogoHeader,`name:'Login'` 调用点)切到 `#/login`。
    3. 在错误态时点击回退链接回 `#/dologin`,再点 Logo 回 `#/login`,快速重复 3 次。
- 预期结果:
    1. 每次进入 `#/login`(SPA 切换,组件实例复用、页面不整刷)恰好新发起 1 次 `/requestJumpUrl`,无同一次进入内的重复调用,无二次跳转竞态。
    2. 每次回到 `#/dologin` 均显示账密表单,无跳转态残留。
- 恢复/清理:停留在 `#/dologin`。

### DUAL-LIFECYCLE-01 刷新、前进后退与两入口互跳

- 风险/目的:P1,确认生命周期操作后模式判定正确(直跳页刷新仍直跳、选择页刷新仍显示表单)。
- 初始路由与状态:未登录。
- 测试数据:无。
- 准备方法:无。
- Chrome 操作:
    1. 在 `#/dologin` 刷新页面。
    2. 导航到 `#/login`(Logo 或地址栏),再浏览器后退、前进。
    3. 在 `#/login` 错误态(如适用)刷新页面。
- 预期结果:
    1. `#/dologin` 刷新后仍为选择页表单,不自动跳转。
    2. 后退回 `#/dologin` 显示表单;前进到 `#/login` 重新进入直跳逻辑(重新判定 1 次)。
    3. `#/login` 刷新后重新走一次直跳判定,无叠加的重复请求。
- 恢复/清理:停留在 `#/dologin`。

### Boundaries / Extreme / Permission / State Consistency

- Boundaries:不适用——本流程无用户输入的数值/长度边界;回调参数为枚举形态(token/mfa/error),已由 DUAL-MAIN-03/04/05 覆盖,组合畸形参数(如 `mfa=0`、空 `token=`)按「无该回调参数」处理,可在执行时顺带观察(应走自动跳转分支)。
- Extreme:不适用——登录页为固定单面板布局,无列表/分页/大数据;窄视口布局沿用现有登录页响应式(≤1024px 隐藏 hero),非本次改动范围。
- Permission:登录页本身无权限码;`requiredAuth` 路由守卫不受本次改动影响。登录失效场景由 DUAL-FAILURE-01 覆盖。
- State Consistency:由 DUAL-REPEAT-01 / DUAL-LIFECYCLE-01 覆盖(复用实例的模式状态、守卫重置、刷新一致性)。

## Cleanup

1. 本流程不创建业务数据,无需删除;关闭测试中打开的多余标签页,保留 `codex` 分组。
2. 若测试结束时处于已登录状态且需交还环境,执行退出登录;若停在 IdP 页面,直接关闭或导航回本地地址,不修改 IdP 侧任何配置。
3. 确认 Network 面板无仍在轮询的 `requestJumpUrl` 重试(本流程设计上不应产生)。

## Skip Conditions

- 环境无可用测试 IdP(未配置 OIDC 或 IdP 不可达)时:
  - DUAL-SMOKE-02 / DUAL-MAIN-04 步骤 2-3 / DUAL-MAIN-05 步骤 4 中「实际跳转 IdP」改为替代验证——观察 Network 中 `/requestJumpUrl` 恰好 1 次调用与请求体 `type=OIDC`,以及失败时的错误态 + 回退链接;覆盖缺口:IdP 真实重定向后回到 `#/login?token/mfa/error` 的端到端闭环未验证。
  - 带**有效** `token` / `mfaPreActionToken` 的真实回调(补全成功入库、MFA 验证通过进工作台)无法构造,标记 SKIP;替代验证为 D04/D03 无效 token 的表单呈现与失败 Toast;覆盖缺口:补全成功与 MFA 通过的 `redirectToHome` 链路依赖真实 IdP 联调。
- 环境 OIDC 始终可用时,DUAL-MAIN-06 的「OIDC 缺失」分支可 SKIP(不修改系统登录配置来构造缺失);替代验证:观察 `#/login?error=…`(DUAL-MAIN-03)的错误态面板与回退链接渲染。
- 401 会话过期(DUAL-FAILURE-01)若无法安全使会话失效(不读取/篡改认证数据),SKIP 并以 DUAL-MAIN-07 退出登录落点作为 `name:'Login'` 调用点落点的替代验证;覆盖缺口:request.js 401 分支的实际触发未验证(该文件零 diff,风险低)。
