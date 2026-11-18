# 全项目代码执行逻辑审查台账

> 状态：进行中；基线：32255e1c（2026-10-24 复核未变）；最近更新：2026-10-24。此台账定义全仓审查范围与逐步结论，不以 E1–E9 治理 UAT 代替全项目审查。

## 审查边界

审查当前仓库内自有实现：Java/Gradle 平台、启动与初始化、DAO/Mapper、通用工具、所有已注册插件、Vue 前端、配置/脚本/打包部署和测试。排除依赖源码、生成物及构建输出。按用户 2026-10-23 最新指示，CICD 功能流程和 Flyway 迁移流程均暂缓逐项审查：此前已记录的相关发现保留，但未审部分不计入本轮待完成量；待这些功能实际改造后，再以届时版本重新确定审查基线。其余功能，包括不属于上述流程的查询、会话、权限、工单/审批和 MySQL/PostgreSQL 执行，继续逐项追踪入口到权限/租户校验、业务状态、事务/持久化、异步副作用、错误处理和测试证据。

## 仓库规模基线

- Gradle 注册模块：80。
- Java 源文件（含测试）：约 6,097；Vue：166；JavaScript：160；XML：366；SQL：10。
- 后端 controller 类：57（Console 54，Initialization 3）；前端 view 文件：124、service 文件：43。
- 后端测试源文件：335；Flyway 初始化/升级脚本：87。
- 工作区存在用户未跟踪文件，审查期间保持原样。

## 全仓分阶段清单

| 阶段 | 模块/功能面 | 状态 | 审查重点 |
|---|---|---|---|
| 0 | 基线、仓库规则、模块/入口/测试盘点 | 完成（仅盘点） | HEAD、工作区、80 个 Gradle 模块、主要入口和源文件规模。 |
| 1 | 启动、配置、认证/授权、租户、会话与插件加载 | 进行中 | 已走查 JWT/MFA/login、部分跨用户读取接口、CSRF 配置、密码重置后的 JWT 有效期与查询数据源授权边界；新增 F-391（full 模式配置范围校验反转）、F-392（未知配置键假成功）、F-393（最短密码长度服务端无边界）、F-394（失败登录提前启动有效期）、F-395（MFA 失败审计缺口）、F-396（跨挑战重试预算缺失）。其余控制器和启动/插件加载未完成。 |
| 2 | 数据源、连接池/驱动、元数据/schema、查询执行、结果/导出 | 进行中 | 已跟踪查询 WebSocket 请求→权限/规则→解析→队列→worker→结果轮询/缓存终态；发现 F-06~F-10、F-12~F-15、F-31~F-33、F-35~F-40；F-37 轮询异常无 Done，F-38 队列限制非原子，F-39 timer 未停止；F-40 预发 gate 对已知非 DDL 副作用语句缺 allowlist；新增 F-378（结果文件上限异常类型不匹配，截断警告不可达）、F-403（失败文件仍可直接下载）、F-404（100% 进度早于文件完成）、F-405（下载短读仍报 100%）、F-415（数据源环境 ID 未验证并使旧版工单失败）。SQL parser 方言覆盖、worker/result 深层状态、连接池驱动覆盖、导出格式与方言仍未完成。 |
| 3 | SQL 解析/预检/规则、脱敏、数据编辑、文件转换/模拟数据 | 进行中（掩码缓存/长字段/导出路径局部） | 已核对结果页、长字段读取与 XLSX/JSON/SQL 转换掩码入口；F-41 涉 row-mode 长字段，新增 F-397（SQL 文本字面量）、F-398（SQL 二进制值）、F-399（SQL 文件头注释边界）、F-402（XLSX NULL 保真）导出缺陷；F-13/F-15 仍适用。其他掩码出站路径、转换格式细节、parser 边界/拒绝策略/插件降级、数据编辑和模拟数据未逐项完成。 |
| 4 | 工单、审批、外部 Provider、CICD/DevOps/开放 API | 进行中；CICD 暂缓 | 已发现自动执行日志跨租户查询 F-16，调度生命周期 F-17/F-19，审批并发决定竞争 F-18，CICD 只读接口暴露 trigger/webhook secret F-20；外部 callback 任意目的地址有 F-21 条件性 SSRF 风险、F-22 Response 未关闭；通用 IM 配置新增 F-411（同请求部分保存）。核对了 webhook 请求体上限、SCM provider 签名验证入口、delivery 去重收据、trigger service 行锁/事务及自动任务 DB claim。DingTalk 回调及多数 Provider 尚未完成；CICD 未覆盖部分不在当前队列。 |
| 5 | 数据库变更：DML 分批、gh-ost/在线 DDL、发布/巡检/回滚材料 | 进行中（frozen-plan 门禁与回滚材料生成已覆盖） | 已核对 route/schema gate override 发放、过期、单次消费与迁移索引保障，发现 F-23/F-24；已核对 ADR-013 frozen-plan 完整性门禁 `passPlanGate` 四种组合均 fail-closed、plan-hash 行序由 hash 内排序与 mapper `ORDER BY seg_idx` 双重保证、`segIdx` 为原生 int 且列 NOT NULL 加唯一键，该门禁未发现缺陷；新增 F-298（回滚材料生成器六项文本级解析缺陷，含同表备份名冲突与错表提取，接在工单提交/重提交/审批真实写入路径上）。剩余：预检到执行全链的其余 gate 点、DML 分批/gh-ost 执行与巡检、override 之外的恢复能力未完成。 |
| 6 | 审计、权限管理、告警、诊断、会话/锁/慢 SQL/空间 | 进行中（权限组/操作审计/诊断核心路径局部） | 已追踪权限组管理和操作审计读/导出到服务与 mapper；新增 F-25（权限组可将资源授权写给其他租户用户，进一步能否访问数据库仍需连接链验证）与 F-26（按用户名查询忽略用户名、返回整个租户匹配页）。操作审计详情按 `owner_uid` 校验且内容先脱敏；分页/导出 mapper 共用租户过滤条件。子账号修改/删除/重置角色和密码入口复用当前租户/对象归属校验；角色 CRUD 服务核验 owner。会话 kill 在服务端重查目标并保护自身/系统/复制线程、ID 限纯数字、数据源按 puid+状态+类型白名单校验；新增 F-27（operation-level timeout 可取消不了轮询线程且延迟释放诊断 session）。锁分析服务已走查 MySQL 8/PG 分支、权限失败/部分降级、数据源 owner/状态/类型；空间 SQL 限支持类型并对输入标识符做长度/NUL校验。告警配置另发现 F-28（worker 开关 mapper method 无 XML statement，调用失败）；告警事件列表缺少 uid 过滤为既有 F-01。慢 SQL 底层、诊断其余错误/超时路径、告警事件全链、保留清理和外部依赖仍未完成。 |
| 7 | 数据源插件、SQL 方言插件、认证 Provider、特性插件、RPC/Schema/DSL 工具 | 进行中（插件加载器、driver lease、连接资源计数及 MySQL/PG 基础 session 局部） | 已走查 `PluginLoadHelper` 扫描/激活/ready 状态、`PluginManager` SPI 缓存、`DsMeta`/`DsDriverBindingHolder` driver binding lease/过期退休、`AbstractDsResourceManager` JDBC 资源计数及 `DefaultRdbSession` 部分事务/结果/取消路径；F-29/F-30 为连接额度问题，F-31 为 commit/rollback 错误吞掉，新增 F-376（MySQL/PG 建连后设置失败未关闭原始 JDBC 连接）与 F-377（MySQL 取消提前清执行标志并吞掉中止错误）。插件激活异常仍会被吞成日志并置 ready，缺少 sidecar resource-manager 测试。其他默认 session 状态机、MySQL/PG 专属 hooks、2,600 余个插件 Java 源文件、dialect/parser/security SPI 差异、RPC/Schema/DSL 和 provider 未逐项完成。 |
| 8 | DAO、MyBatis XML、87 个初始化/升级脚本、缓存、异步任务/worker | 进行中；Flyway 迁移逐条审查暂缓 | 已检查通用 Flyway Java safeExecute 错误码策略、版本重复情况（未发现重复 version）和 V202610130004 关键索引迁移；发现 F-23/F-24，新增 F-295（多子句 ALTER × 语句级错误码忽略导致部分应用被记为成功，涉 5 个脚本）。已对 67 个 mapper XML 的 607 条语句做全量形态扫描：UPDATE/DELETE 中无 WHERE 仅 1 条、WHERE 全可选 0 条（扫描器经 SELECT 命中 12 条对照验证有效），新增 F-296（5 个零调用死方法，含唯一一条无 WHERE 的 UPDATE 且指向不存在的表）与 F-297（-parameters 已全局开启，255 个无 @Param 多参方法不构成缺陷）。剩余：事务/CAS 语义、缓存一致性、worker 重试；其余 Flyway 迁移未逐条核查且当前暂缓。 |
| 9 | 前端路由/权限、服务契约、124 个 view、共享组件、国际化、主题/响应式 | 进行中（查询结果、角色详情、偏好设置等局部） | 已跟踪 SQL WebSocket 结果、缓存分页、角色只读入口、退出后的权限缓存、偏好设置密钥输入/首配默认值/保存交错，以及 F-400/F-401 的 PAGE_FULL/STREAM 导出范围错配；对应 F-33/F-35/F-36、F-385~F-390 等。其余页面、路由/表单状态、i18n、响应式及浏览器行为未逐项完成。 |
| 10 | package/build/deploy/config、全量跨模块回归与缺陷收敛 | 进行中（打包与容器入口首轮） | 已查 all_build/package/Docker 构建与 YAML 渲染、compose/K8s 模板、三个容器入口、部分 catalina 生命周期和 gh-ost 打包；版本提示缓存路径新增 F-412。F-64 参数契约、F-65 ARM64 工具架构、F-66 容器与 JVM 生命周期脱节；完整 profile/target/升级、默认配置和跨模块验收未完成。 |

## 结论纪律

- 每项结论标记为：确认缺陷 / 条件性风险 / 已知能力边界 / 未发现问题（限于具体检查路径）/ 未检查。
- 只报告可复现或能由执行链证明的 concern；未检查、静态推断和真实环境验收分开标注。
- 本阶段没有运行测试/构建或连接任何数据库、worker、身份 Provider、钉钉等外部系统。
- 前一份 E1–E9 记录仅覆盖治理迭代及相关专项，不构成全项目审查完成证明。
- 本轮继续检查 PostgreSQL/Greenplum schema 切换路径，确认两者均将未经转义的请求 schema 拼入普通 Statement，新增 F-32（条件性 SQL 注入）；MySQL 此路径通过 dialect 格式化转义反引号。Oracle、DB2、HANA 等其他方言及插件、前端全量审查仍未完成。
- 本轮开始前后端查询 WebSocket 契约核对，新增 F-33（超过 4 MiB 或慢客户端时 DROP 策略可无告警丢失结果消息，UI 无完整性检测）；静态确认执行链，未做浏览器/慢网络动态测试。
- 阶段 9 表格已更新为进行中；当前仅覆盖 SQL 查询 WebSocket 的部分前后端契约，其余页面仍需逐项检查。
- 本轮进一步核对 MySQL 与 PostgreSQL parser 对 CALL/DO/COPY/LOAD/EXPLAIN ANALYZE/设置函数的实际分类，确认已知副作用类型会落入 F-40 的非 DDL 放行支路；两个 SQL 方言模块测试中未找到 split/type policy 矩阵。未运行 parser/rules 矩阵；其余前述结论范围不变，阶段 2、3、7、9 仍进行中。

## 2026-10-16 逐项审查补充

| 功能/执行路径 | 本轮证据和结论 | 覆盖边界及后续验证 |
|---|---|---|
| 配对预发库 SQL 拦截 | 补录 F-42：默认库匹配未使用真实 DDL 目标；重新读取 specialCheck 与 findEnabledByPreDs | MySQL 跨库目标静态路径已查；PG pair 数据库/schema 语义需继续核实，未运行 SQL |
| 结果文件下载 | F-43：downloadResult 允许内部原始缓存，角色和归属检查无法替代脱敏授权；已追到 RandomAccessFile 字节读取 | 限本人缓存与导出权限前提；未实发 HTTP 请求，需原始/导出 ID、权限、状态矩阵 |
| 异步导出建档/通知 | F-44：先派发后插入 Pending，完成/失败回调早到会丢终态；拒绝提交返回 null | 已查 console→sidecar→notify→mapper；需可控回调时序/拒绝注入 |
| 结果文件资源生命周期 | F-45：cg-com-results-file 和 cg-utils 的文件输入/输出流没有确定性关闭底层 RandomAccessFile | 活跃分页/长字段/导出/缓存调用已查；未测 fd 压力与 GC 回收时机 |
| JSON 导出字符串编码 | F-46：转义顺序和属性名编码缺陷 | 已读完整 JsonRowData；需标准 JSON parser round-trip，未运行测试 |
| JSON 导出掩码类型 | F-47：数字/布尔掩码后没有转成字符串输出 | 已核对类型生成、mask 和序列化；需列/行脱敏矩阵 |

- 本轮阶段 2、3、5、7、8 的覆盖增加，均未因此标为全模块完成；其他已列未检查项保留。
- 已重新核对工作区，业务源码 diff 为空；仅维护两份审查文件。未新增测试类，未执行构建、服务启动或数据库操作。
- 测试检索仅作为验证缺口定位：不能凭模块内搜索未命中断言全仓或外部测试完全不存在。

### 数据编辑执行链补充

- 已走查 DataEditorController 的 fetchData/fetchCount/generateDml/saveData，DsDataEditorServiceImpl 主流程、MySQL/PG data editor SPI、共享 DML builder 和 syncExecuteQuery→worker 路径。已确认目标数据源租户与目标表操作权限存在；generateDml 自身只生成文本，不将其错误列为写库入口。
- 新增 F-48：保存入口没有执行控制台环境只读/审核策略；F-49：筛选条件/排序中的额外资源没有被解析授权；F-50：PG ctid 输入被直接拼入 UPDATE/DELETE 谓词。记录均区分平台权限与底层 DB 账号约束。
- 未完成项：前端逐行保存状态、零影响行/并发冲突、PG RETURNING 的值和脱敏传递、分区表行定位、其他方言 editor SPI、生成列/默认值/LOB/主键变更、数据编辑审计完整性。尚未做动态或浏览器验证，不宣称数据编辑模块全部完成。
- 继续核对前后端保存契约后新增 F-51（结果转换无条件抛错，普通取数/计数阻断）、F-52（嵌套业务失败判断错误，保存继续并清编辑状态）、F-53（公共 HTTP trim 改变数据库值/字段名）。已查 LuckySheetDataView 注册入口、取数和保存循环、HTTP 请求/响应封装以及 EditorConvertUtils。
- F-49 随新证据收窄：额外资源可到达数据库执行，但受 F-51 影响，未证实当前接口可正常回显 COUNT；不再将计数泄露写成已实现事实。其余尚未检查项保留，未运行前端构建/测试或实际 SQL。

### 表结构编辑与对象动作入口补充

- 已走查 TableEditorController 的定义/初始化/脚本生成/执行/引用列入口、tableEditorSave 的实际执行、StructView 的生成与保存请求，以及 ActionController 的 genAction/doAction 和 ActionServiceImpl 的模板分派/执行。未把仅生成 SQL 的接口当成执行接口。
- 新增 F-54（table 授权与 sqlList 目标不绑定）、F-55（结构保存/右键动作遗漏配对预发治理）、F-56（结构页保存未提交 table，表级权限用户遭拒绝）。对象右键 SQL 来自服务端模板，与接受任意 sqlList 的表结构保存区别记录。
- 已查部分错误路径差异：右键执行发现 Error Message 会抛错并停止；tableEditorSave 逐条收集结果后继续遍历，前端结构页对 data[0].success=false 会停止后续单条请求。后端批量请求的停止契约及前端外层错误/网络失败仍需单独核实，暂不新增结论。
- 未覆盖完整：各类对象模板与重命名目标授权、建表 schema diff 的所有方言、跨 DDL 的原子性/重试、编译对象与 DBLink、前端保存失败后的表结构刷新。未运行构建、浏览器或数据库操作；全仓审查仍进行中。

### 模拟数据功能首轮

- 已读 FakerController 全部入口、FakerServiceImpl（配置转换/预览/启动/日志/暂停恢复/关闭/配置读取）、FakerAsyncTask、ToolsService 会话归属与调用路径、FakerTools 配置加载/动作分派、FakerEngine 启停及 WriteWorker。检索未找到对应控制器授权/批事务故障的专项测试，不代表全仓无任何 faker 测试。
- F-57：执行缺数据源归属/逐表 DML 授权；F-58：配置读取与暂停恢复通过无归属 bizId 查询越权；F-59：BatchUpdateException 被吞且事务异常路径无 rollback。前两者已追到任务/配置 mapper 或 JDBC 写入端，保留需要有效 ID、插件和数据库权限的前提。
- 已确认防护：initFaker 检查归属和表 DML；工具会话正常 invoke 按 uid 查询；producer/writer 使用 1~10 Bean Validation 上下限。但这些不能替代 execute 入口授权或后续异步任务归属检查。
- 待查：preview 是否读取原始样本及脱敏、生成器所有种子/脚本类型、队列批次截断/退出条件、pause/resume 状态竞态、启动后建档失败补偿、取消时句柄与事务释放、前端日志/完成状态、不同方言 writer 支持。模拟数据模块未完成；未运行任务/SQL。
- 第二轮已查 EventQueue、ProducerWorker/LogWorker、ConditionForFull、FakerRepository 批次生成、InsertAction/UpdateAction 的模板选择和 FakerEngine 恢复顺序；新增 F-60 恢复竞态、F-61 超额生成、F-62 队列尾部丢弃、F-63 不同 SQL 模板复用首条 PreparedStatement。未做并发/随机生成测试。
- preview 的 buildPreview 当前调用 buildValue→FakerColumn.generatorData 生成展示 oldValue/newValue，所查方法没有从 data loader 读取真实样本，不能因字段名 oldValue 便报告明文泄露；各 seed 的实现仍待逐项检查。增量更新/删除的 data loader 确有数据库读取用途，与该预览方法分别记录。
- 已发现 plus-faker 内有 seed、配置、比例以及多个 realdb 测试文件；未运行，且这些文件存在不证明恢复竞态、事件守恒、目标数量和模板混合已覆盖。待查建档失败补偿、全部 seed、取消释放及前端终态，模块仍进行中。

### 构建部署首轮

- 已读 package/all_build.sh、package.sh、docker/build-docker.sh、build-docker-yml.sh、compose/K8s 两种形态模板、三个服务 entrypoint、alone/sidecar 打包配置及部分 catalina 和 sidecar checker；没有执行脚本。新增 F-64~F-66。
- 配置默认值风险：模板/镜像/发行配置含固定 JWT secret 和演示数据库密码，部署指南明确要求生产替换。JwtService 使用配置 secret 做 HMAC，JwtManager 还验证用户存在、禁用状态和 accessKey，因此不能仅凭固定 secret 宣称任意 UID 就可直接登录。需进一步核实初始化强制替换、已持久化配置的密钥轮换与安装验收；本轮不另编号为已复现登录绕过，文档不复制凭证值。
- 已见升级保护：entrypoint 对 conf 只补缺失默认文件，version 作为镜像元数据单独更新；alone 对内嵌 MySQL 有 SIGTERM/EXIT 清理和已有配置恢复流程。但尚未验证 Java 与 MySQL 退出顺序、配置转义、已有卷升级、并发副本/RWO 行为、证书与端口安全。
- 下一步覆盖尚未完成的启动初始化/升级与身份配置、其余 provider/DAO/前端模块；本轮业务源码 diff 为空，目标仍为全仓只读审查。

### 启动初始化与配置边界首轮

- 已追踪 alone/console launcher 的状态分派、InitDBStatusDetector、InitApplication 与正式 FullAppConfig 扫描范围、InitController 四个接口、SysInitService 配置应用/管理员更新/重启、SysInitDefService 配置加载、JwtManager/JwtInterceptor 对 Ignore 的实际语义。
- 新增 F-67：正式模式仍注册初始化写接口，普通登录账号通过角色检查；维护模式缺独立保护。F-68：配置定义接口原样返回运行时敏感值。F-69：properties 值未编码、写前缺候选验证与失败恢复。没有调用任何接口或读取实际运行密码。
- 重要纠正边界：Ignore 在正式模式不是跳过登录，不能宣称正式模式匿名直达；init 模式则未加载正式 JWT 管理器。已有库的管理员 update 不受 bootstrapAdmin 限制。
- 尚待核对：并发初始化共享 System properties 与日志、Flyway 锁/失败恢复、全部迁移、初始化字段缺失/首次账号策略、SSO/LDAP 等 provider、维护窗口网络约束。当前没有启动 Spring/跑测试，不代表启动运行时已验证。

### LDAP/AD 认证 Provider 首轮

- 已追踪共用 BaseLoginProviderSpi 的搜索、属性映射和 bind；LDAP/AD loginCtx/buildQuery、ConfigHelper 配置读取/校验、平台 LoginServiceImpl 的 provider 登录与后续用户状态/MFA，以及 Sm2Utils 的空字符串处理。
- 新增 F-70（用户空密码缺少拒绝，条件性匿名 bind 被当作认证成功）与 F-71（固定 ldap:// simple bind，未实现 TLS 传输）。均未连接目录/尝试登录，记录明确服务器策略和网络部署前提。
- 已确认防护：eqFilter 转义反斜杠、星号、括号、NUL；搜索与单用户解析检查重复结果；NamingEnumeration/DirContext 主搜索路径 finally 关闭；AD 检查禁用标志和部分 bind 错误码；平台后续有账号禁用/锁定与 MFA 检查。仅表示这些具体路径已查，不等于 provider 全量验收。
- 待核实：连接超时（目前只见 read timeout）、外部身份绑定/角色变更同步、账号重命名/删除重建、并发停启配置缓存、邮箱/手机号改动时再次验密契约、其他认证 Provider。模块测试目录当前仅见一个名称为 FeiShuTest 的文件，未据此声称目录认证行为已被测试覆盖。
- 本轮补查联系方式更新 controller→checkPassword→LDAP 返回契约，新增 F-72；已区分普通登录明确拒绝空用户和再次验密仅检查 success 的差别。正常登录下没有把 success=true/user=null 直接当作可签发 JWT。
- 开始检查 SSO callback 与临时 token，新增 F-73（pullToken 非原子消费且读取无过期判断）。已查 CsrfTokenServiceImpl/mapper、CallbackController.auth 和 LoginServiceImpl 的调用点；provider token/code 校验、state 的浏览器/用途绑定及完整回调重放面未完成，不以本地竞态推断所有 OAuth code 都可重用。
- 其余 provider、角色映射同步、任务清理生命周期仍待查；本轮只更新审查文档，未执行外部认证或修改联系方式。

### OIDC 与 SSO 回调首轮

- 已读 OidcLoginProviderSpi、OidcApi、OidcClient、OidcIdTokenVerifier；核对 requestJumpUrl→state 保存→CallbackController→LoginService→MFA/登录 cookie，及 OidcApiPhoneClaimTest（只测 claim 提取，不证明认证验证覆盖）。新增 F-74 浏览器绑定缺失、F-75 已保存 token 复用不重新验证、F-76 JWKS 轮换无法刷新。
- 已确认授权码交换结果调用签名/issuer verifier，支持限定的 RSA/HMAC/EC 算法；回调 needMfa 分支转到挑战而不直接写登录 cookie，redirectToHome 也拒绝 needMfa/needMore/空平台 token。不能把 decode-only 提取方法单独描述为所有 OIDC 登录均无签名验证。
- 验证缺口：verifier 没有 audience/azp 校验或显式必需 exp/iat 约束；需用不满足这些 claim 的受控签名 token 验证，不推断标准 IdP 会自然返回其他客户端 token。表单使用 addEncoded 传原始 secret/code/redirect URI 的特殊字符编码亦待核对依赖实现。
- 未运行 OAuth 流程、未连接 IdP、未执行测试。其他 provider（钉钉/飞书/微信）与 provider 管理权限、审批回调仍未全量完成。

### 钉钉审批与桥接首轮

- 已读旧 DingApprovalProviderSpi/StreamHandler、ApprovalProviderServiceImpl.refreshTicket/updateActivity、ApprovalStarter、DingClient 错误重试；当前新配置已将 DingTalk/Feishu/Wechat 直连选项禁用，但 checkEnableApproval 仍读取旧配置，不能把旧实现当作完全不可达，也不能直接等同当前主流程。
- 当前桥接主路径已追踪 DingBridgeClient、DingBridgeOutboundService 的触发/撤销/手动重发/重试/claim/回写和 DmApprovalMapper outbound SQL；新增 F-77 崩溃后 STARTING 无恢复、F-78 缺 flowId 仍记成功。读过对应 service/sweep 测试的成功、回写故障、STARTING 拒绝与响应分类场景，未执行测试。
- 已确认保护：outbound 开关默认关闭、External 通道限制、手动重发租户归属检查、CAS claim 防并发、业务提交后发送、DB 阶段使用独立事务、HTTP Response finally 关闭、失败有分类与有限重试。上述不覆盖进程退出后的未知状态恢复。
- 待确认：旧 stream 启动失败留下 clientMap 的状态、取消活动先到时 originTask 空值、时间格式解析、完整 inbound command 签名/幂等/轮次与执行收敛、桥接独立项目的实现。本轮未调用钉钉/桥接、未审批工单、未修改业务源码。

### Open API 身份与外部命令首轮

- 已读 OpenApiSessionManager、OpenApiSigner、body caching filter/wrapper；核对用户 AK 查询与禁用更新、DbChangeOpenApi 的命令入口、GovOpenApiServiceImpl 三态命令/execute、applyExternalApprovalResult 行锁与状态/通道/flow/round 守卫。新增 F-79 请求路径未签名、F-80 API 认证漏禁用检查、F-81 鉴权前无界 body 缓存。
- 已确认 body SHA-256 与时间窗校验、旧三参数请求拒绝；审批三态命令有 selectForUpdate、WAIT_APPROVAL/External 限制，携带 flowId/round 不匹配时拒绝并留事件。缺省 round/flow 在容忍模式跳过是当前显式契约，不单凭字段 optional 新增 bug。
- SignatureNonce 被签入但未查到去重存储；同一动作的重复执行须结合各业务状态机判断，当前不声称全部重放会产生重复 SQL。executeTicket 的系统确认链与完整业务幂等仍需继续检查。
- 测试阅读：OpenApiSignerTest 覆盖摘要/时间/必填签名参数，不覆盖路径替换、禁用账号与超大 body；未执行测试/命令或连接数据库。业务源码 diff 为空。

### 外部执行命令与任务派发补充

- 已追踪 executeTicket→confirmTicketBySystem→WAIT_EXEC 事务→submitControlTask→prepareExecJobAsSystemAsync，及人工确认对应路径、v2 分组 dispatch/清理、WAIT_EXEC 的 change/release handler、GovPipelineScheduler 扫描范围。新增 F-82：提交确认后进程退出会丢失内存派发任务，现有完成补偿不能补建任务。
- 已确认并发与失败保护：确认重读使用 selectByIdForUpdate；重复确认的 WAIT_CONFIRM 守卫拒绝；队列拒绝会恢复确认态；v2 组清理使用 deleteJobIfNotDispatched，已经派发的任务不盲目删除；生产发布 startExecution 有 APPROVED→EXECUTING 状态转移和 hash/plan/schema gates。未凭这些局部保护宣称全链幂等完成。
- 待核查：组派发循环中的部分提交/终态竞争、非分段生产链的断点恢复、事件写入失败与 API 响应一致性、confirmTicketBySystemForV2 的外层事务参与、自动推进的重启恢复。未执行 SQL/任务或故障注入，业务代码未改动。

### 生产发布串行链补充

- 已读 startExecution/aggregateIfAllTerminal/retryReleaseStmt、handleReleaseJobCompletion/advanceReleaseChainUnderLock/recoverReleaseCompletionIfDue/redriveStalledReleaseChains、release stmt mapper 的 next/first PENDING 查询及分段首次派发/重试准备入口。新增 F-83 失败前序+PENDING 后继的失败汇总缺口、F-84 手动重试缺同库前序守卫。
- 阅读测试发现 failure_doesNotChain 只验证停链，未验证有 PENDING 后继时汇总状态；已存在全部终态聚合测试，不把它误计为上述边界通过。未运行测试、重试接口或 SQL。
- 对照早期 E1–E9 记录发现其 E2“原始下载仅授权用户可达”的表述不充分，已加更正指向 F-43：普通导出授权不等同敏感原文授权。R-01/R-02 仍是独立早期记录，未重复编号。

### 自动执行回调与 worker 生命周期补充

- 已检查 ExecJobRServiceProvider 整体消息分派、job/task 状态处理、start/readPackage/heartbeat、AbstractBasicProvider 身份检查、job mapper 终态 CAS，以及 AutoExecJob 的事务/报告/暂停/finally 和 manager 队列管理。新增 F-85 worker→job 归属遗漏、F-86 同步报告无限重试使事务/资源滞留。
- 重复回调疑点已收窄：jobFinish/jobFailed 受 finishJobIfActive/markJobFailedIfActive 条件更新保护，报告批次也在事务中；因此没有仅凭 handleReleaseJobCompletion 下层无幂等守卫就新增“普通重复回调重复执行”的结论。仍需查任务级乱序和失败消息重试。
- F-31 补充自动执行/生产发布影响：commit 异常被吞且后续刷新成功时，仍可能发 TRANSACTION_FINISH/JOB_FINISH。属于既有根因扩展，不重复编号；未做故障注入。
- 已阅读 ExecJobRServiceProviderTest，确认内部 handler 重复终态用例存在；它没有替代 worker RPC 归属测试。业务源码 diff 为空，未操作 worker 或数据库。

### MySQL/PostgreSQL 事务错误策略补充

- 追踪 AutoExecJob.jobWrap/jobRunItem、AbstractDsSession 错误路径、PgSession 保存点和 MySession、两类 session factory、自动作业配置投递及 transactionCommit mapper。新增 F-87 hook 异常未上报、F-88 MySQL 整事务回滚后仅重试单条。
- 已确认 PostgreSQL 为事务内每个 QueryRequest 建立保存点，普通失败尝试 rollback(savepoint)，不能把 PG RETRY/SKIP 一律列为不可用。保存点创建失败、rollback/release SQLException 被忽略及资源回收仍需故障测试；本轮无真库/构建/测试执行。
- 本轮限定 RETRY/SKIP 的 MySQL 结论，不扩展到明确配置 ErrorStrategy.NONE 的生产发布默认链。下一步需继续查方言错误分类与恢复、不同执行入口的事务限制及完整验收矩阵。

### MCP 入口与内部转发首轮

- 已查 McpSessionManager、McpToolsController 工具注册/分派、OpenApiHttpClient、McpRequest、路径常量与 WebConfigurer 拦截器注册。新增 F-89（内部客户端与新签名协议不一致）、F-90（MCP 入口无时间/请求体绑定）；禁用账号问题补到 F-80，不重复编号。
- 已确认默认 dmEnableMCP=false、开启前 handle 拒绝；未知工具名拒绝；重复工具名在加载时报错；内部 HTTP Response 在 finally 关闭；工具调用仍转到实际 Open API 控制器，不能说它完全绕过下层租户/业务校验。
- 待核实：getServerName/getServerPort 构造回调 host 的代理信任与目的地址边界、固定 http 对 TLS/context path 部署的兼容、openApiTimeout 字段未应用、JSON-RPC id/通知/错误契约、工具 schema 与实际参数一致性。没有连接 MCP 客户端、发送请求或执行工具；业务源码未修改，全仓覆盖仍未完成。

### SSH 配置、凭据与隧道首轮

- 已读 SshConfigController 全部入口、SshConfigServiceImpl 测试/保存/探测/删除/路由、DmConvertUtils 的详情屏蔽和运行配置合并、SSH FO/DO/SDK 模型、SshRServiceProvider、SshConnectionManager、SshTunnelManager，以及 SessionManagerImpl 创建/失败/关闭路径。前端静态核对 sshConfig/index.vue 的认证切换、构造请求、测试与指纹更新链；未启动浏览器。
- 新增 F-91：只读测试可将保存密码带到新目的地址；F-92：strict 缺指纹自动不校验探测且 READ 路径可持久化信任；F-93：切换认证类型仍保留并使用旧凭据；F-94：远程私钥下载无大小/总耗时边界；F-95：连接失败遗留 known_hosts 临时文件。每项已记录触发前提、精确代码位置和回归验收建议，未把条件性影响写成动态复现结果。
- 已确认保护/收窄：详情仅输出秘密是否配置标志；普通成功返回的 SSH session 在测试 finally 断开，端口转发失败与数据库会话关闭有隧道回收；发行 setenv.sh 有 JVM 默认网络超时，故不声称全部部署网络无超时；公钥认证不传输私钥原文。
- SSH 配置没有 owner 字段、服务层未使用 uid，但当前可能是全局共享配置语义，未仅凭这些事实新增跨租户漏洞。IPv6/多主机地址的 split(':')、显式 worker 与集群绑定、删除引用检查/缓存失效、数据源配置原地 host 改写的共享对象风险仍待上下游契约核实，不列为已确认。
- 相邻会话路径已读 SessionRServiceProvider.create/close、SessionManagerImpl 注册/移除与 SessionAgent.close；同 ID 并发创建、并发关闭计数和清理异常路径需要继续追踪调用并发及底层关闭语义。通知服务只读了相关部分，不算审计持久队列全量覆盖。
- 检索未发现专门引用 SSH manager/配置合并方法的源码测试，不据此断言全仓没有相关集成覆盖；没有运行构建、单测、SSH、代理、数据库或压力验证。只更新两份全项目审查文档，基线仍为 32255e1c，全仓审查进行中。

### 会话并发与 SQL 审计持久化补充

- 完整追踪 SessionManagerImpl 会话计数/注册/移除/idle 与 SessionAgent submit→getOrNextBatch→doQuery→close，核对 DefaultRdbSession、DsObject、ResultListenerContainer 和 ExecutesManager 的清理/异步契约。新增 F-96（取消/审计异常阻止底层 close）、F-97（并发关闭重复扣全局额度）、F-98（判空与 running 复位间漏调度）。
- 重新核对 F-12：原记录称可等 idle 回收不准确；tryIdle 要求 executing=false，拒绝调度后该条件不满足，已更正。底层 DsObject 的 CAS 只能防物理资源重复关闭，不能防 F-97 的上层重复扣额度；不能据此将全链判断为幂等。
- 已完整读 SidecarSqlNotifyServiceImpl 缓存格式/force/批次读取/确认 offset/尾部截断恢复/停止；读 SqlAuditRServiceProvider、AuditServiceImpl 的 prepare/record/start/worker-register、mapper 状态更新及 BehaviorCallBackServiceImpl。新增 F-99（注册改 ERROR 与迟到终态冲突）、F-100（部分写失败污染后续帧）、F-101（持续报告失败时无法停止）。
- 已确认正常保护：缓存追加有同步锁和 force；报告成功后才确认 offset；offset 使用临时文件+原子替换优先；仅末尾残缺且未继续追加时启动扫描可截断；上报 API 有 worker 身份认证和事务；审计终态 mapper 有状态条件。上述机制不覆盖本轮具体失败窗口，不把它们记为完全无持久化或完全无幂等。
- 覆盖缺口：同 ID 并发创建的入口可达性、建连成功后 agent 构造失败补偿、SQL_START 写审计在 doQuery 的 try 之外时的终态处理、缓存无限积压/磁盘容量、offset 与截断的崩溃一致性、worker 对审计对象归属、行为回填在事务提交失败/重复投递时的副作用、事务确认后 PG DDL 元数据回填、审计保留调度生命周期仍需继续逐项审查。已读工具会话管理器局部，未将其计为完整覆盖。
- 当前 sidecar 源码未见 src/test 目录，console 测试检索未命中本轮持久队列/关闭竞态专项覆盖；不以此否认外部集成测试。仅静态代码与并发交错分析，无构建/测试/服务或数据库操作；基线 32255e1c 未变，审查继续。

### 审计对象归属、事务 DDL 与元数据缓存补充

- 已核对 AbstractBasicProvider 身份检查→SqlAuditRServiceProvider→AuditServiceImpl→审计 mapper 全部状态更新条件；F-85 扩展至审计 START/END/COMMIT/ROLLBACK 对象未绑定 worker，未重复新增编号，明确有效 RPC 身份与已知目标 ID 的前提。
- 已读 BehaviorCallBackServiceImpl 与全部 7 个具体回填 handler、抽象路径计算/删除、MetaDataServiceImpl 和 DmDsMetaDataMapper.xml；追踪 Local/Remote/DsSchemaService 的列表/详情/ETable 缓存入口、BrowseService 转换、对象脚本生成、MySQL/PG 元数据 listLeaf 与公共 DefaultRdbMetaService。新增 F-102 事务 DDL 提交后缺缓存失效、F-104 元数据清理异常后周期停摆。
- 回填不是无条件刷新数据库，而是按对象类型/路径删除指定旧缓存；普通重复 SUCCESS 回调再次删除的影响受 audit.endTime>cache.gmt_modified 限制，当前没有据此宣称重复上报会再次执行 DDL。handler 仅操作平台缓存，不将其等同直接修改业务库。未完成：回填异常吞掉后的可靠重试、时间戳精度/时钟差、资源路径边界和其他对象类型。
- 完成上一轮 SQL_START 故障传播核查，新增 F-103：审计写盘在 doQuery try 外，失败使本条未执行但无明确终态，队列不能自恢复。与 F-12/F-98 区分触发原因；未执行故障注入。
- 建连补偿已确认 RdbSessionFactory 在 newSession/initSession 异常时关闭 DsObject；SessionManager 在 factory 已返回后只关闭 tunnel 的更晚期失败窗口仍需确认现实可触发异常，暂不以 OOM 等笼统假设新增缺陷。同 ID 并发创建可达性仍未完成。
- listLeaf 的 pattern 不进入缓存 key，且 LocalDsSchemaService 不过滤；但已读 MySQL/PG UMI 实现本身忽略 pattern，不能据此声称两者当前已发生“过滤子集写入完整缓存”。需结合 Redis/其他 SPI 和前端筛选契约进一步判断。缓存开关定义默认 true，refreshCache=true 可绕过本地读取，已计入 F-102 边界。
- 检索没有找到本轮事务 DDL 回填/审计对象授权/元数据调度恢复的专项源码测试，不替代测试执行。未修改业务代码、历史 migration 或测试文件，未运行服务/数据库/构建，当前全仓审查仍未完成。

### 数据源 TLS 材料与 SSH 组合首轮

- 已完整读 SslConfigManager、FileResourceManager、LocalCacheComponent、RdbSessionFactory 的材料解析/必填校验，核对 DataSourceConfig lazy 字段、DmDsConfigService 的正式/测试配置构造、ConfigRServiceProvider 取秘密字段、数据源保存与唯一 onDsUpdate 实现、SidecarCacheServiceImpl.stop。新增 F-105：证书缓存忽略 configVersion 且不失效；明确测试使用随机 instanceId+完整材料，不能代表正式连接已完成轮换。
- 已读 MyConfig/PgConfig 的 JDBC 属性映射、两类 factory.create/buildJdbcUrl 和 My/Pg session factory；对照 SSH tunnel 的 host 改写，新增 F-106：严格 TLS 将回环地址当服务器名称验证。当前不宣称 TLS 被静默绕过；这是正常数据库域名证书下组合连接失败。
- 已确认保护：RdbSessionFactory 对 CA/客户端证书等要求已解析文件；SslConfigManager 校验 CA 文件 basicConstraints，显式内容有 SHA-256 命名/缓存；MySQL 设置 fallbackToSystemTrustStore/KeyStore=false；PG 有 sslrootcert 时默认使用 LibPQFactory；支持列表 MySQL 为 TRUST/TRUSTSTORE/KEYSTORE_TRUSTSTORE，PG 为 TRUST/CA/CLIENT_CERT。TRUST 本来是不校验证书的显式模式，不凭 trust-all helper 存在就报告所有模式无验证。
- 已阅读共享 DsSslSupport 的证书集合/私钥解析及 trust/key manager 实现（含 PKCS8、RSA/EC 包装、证书密钥匹配）与测试名称/部分断言；该 helper 注释明确主要用于 Redis/Mongo，不将其当作 MySQL/PG 驱动握手的证据。DsSslSupportTest 覆盖模式、密码、store 类型、文件存在性、trust-all 和不支持算法等局部，未执行测试，也未据此认定证书链/域名/轮换已验收。
- 待查：缓存私钥文件默认权限与部署目录权限、旧材料文件回收/撤销；不支持 TLS mode 的保存边界及 PG default→disable 的可达性；PG timeout 以 Long 放入 Properties 是否被驱动读取、亚秒换算；驱动建连成功后的属性设置异常关闭；IPv6/多地址/URL 参数编码；证书上传下载归属与前端配置字段语义。上述未列为本轮确认项。
- 本轮基线仍 32255e1c，业务源码与暂存 diff 均空；只补充两份审查文档，无网络/数据库/证书读取/构建执行，全仓覆盖尚未完成。

### PostgreSQL 超时契约与数据源测试凭据边界补充

- 完成 PG 数字 Properties 疑点核实：只读 javap 检查当前本地 42.7.10 驱动 Driver.connect/PGProperty/ConnectionFactoryImpl 与 JDK Properties 字符串属性枚举，不运行应用或 connect。新增 F-107：Long 类型超时不被驱动复制，常规配置回退驱动默认值；版本范围与 SQL 超时独立保护已明确。此处仅针对外部协议消费者做定点核实，不将依赖全量反编译列入审查范围。
- 已完整读 UploadService4CertificateImpl，核对上传 controller、LocalFileService.consumeEditing/isEditingOwner/requireEditingFile、UiDataFactory 的证书读取与秘密字段保留。上传限制扩展名和文本/二进制大小，copyWithLimit 调用存在，证书引用读取检查本人 EDITING、有效期和实际文件，未因返回 attachmentId 就报告跨用户读取。底层拷贝/文件恢复/下载控制器尚未全读，不标记附件系统完成。
- 追踪编辑页 connectDs→testConnect→mergeExistingConfig→完整配置解密→临时测试数据源→worker，新增 F-108：缺目标数据源对象授权且可覆盖目的地址代用保存密码。与 SSH F-91 是不同入口/权限面，分别记录；对照保存 updateDs 和既有 ID-only testConnect 的明确授权，未泛化为所有数据源接口均缺权限。
- 没有确认独立“证书下载接口”存在，不虚构下载漏洞；后续将从通用附件/配置读取端点继续追踪。旧证书本地权限/清理、TLS 不支持模式的服务端校验、驱动连接初始化失败释放、URL 编码与多主机仍待查。
- 检索未命中本轮 connectDs 对象授权和 PG timeout 参数消费的专项源码测试，实际动态验证未执行。只更新两份审查文档，HEAD 32255e1c，业务源码不改，全仓审查继续。

### SQL 附件、预览与任务包绑定补充

- 已完整读 LocalFileServiceImpl 的清理、addAsEditing/addAsLocked、consumeLocked/consumeEditing、lock/renew/delete、路径和 staging；读 AbstractUploadService、UploadService4SqlFileImpl、SqlFilePreviewReader、附件 mapper 及相关 FO/controller。已确认流式实际大小上限、UTF-8 校验、路径受管、EDITING 所属/到期校验、锁定行锁+CAS、事务提交后删临时文件、恢复时大小+SHA-256 校验和后台删除条件复核。未将这些已有保护误计为缺失。
- 工单/CICD 预览链与相邻详情授权核对后新增 F-109；有功能权限不等于有目标对象权限。上传临时预览通过 consumeEditing 检查本人，已与工单锁定后预览区别记录。已读 queryTicketDetail 全方法，puid/uid 没有用于授权；后续还需系统盘点其他详情/导出/操作接口的对象校验。
- 补查任务包 readPackage→AutoExecService.read→consumeEditing、JOB_FINISH→deleteRecord，新增 F-110（作业与附件不绑定）。修正此前局部“包下载校验 worker”的充分性理解：确有 worker→job 检查，但缺 job→attachment；下载还受 job.uid 限制，而删除没有同等 owner/type/status 限制，影响分别记录。没有实际读取或删除用户文件。
- 已读 ChangeSqlServiceImpl、CicdSqlFileUtils、ChangeFlowDalImpl.readChangeItemContent、创建审批的文件消费者，新增 F-111（固定 .tmp 并发写/移动冲突）。CicdSqlFileUtilsTest 的 UTF-8/BOM/50MiB 边界测试已读，不代表并发或权限链有覆盖。
- 待查：consumeLocked 已存在缓存不重验摘要与本地信任模型、缓存清理与长时消费竞态、INLINE 工单更新后的缓存失效、附件类型交叉使用、任务包 1 小时 TTL 与长队列恢复、CICD REVIEW 内容不存在时忽略返回 false 的处理、通用插件资源流的授权/关闭路径。SqlFilePreviewReader 每页扫描全文件且 readLine 先分配后截断，但普通上传已限 20MiB、行数至 1000；不将其描述为普通接口无限文件/无限行数漏洞。
- 基线 32255e1c，业务 diff 未变；只写审查台账/发现文档，未执行 API、文件上传下载、构建、服务、数据库或并发测试。全仓审查仍未完成。

### 工单内容版本、下载保真与任务包租期补充

- 追踪 v2 resubmit 的组更新、rawSql 更新、页面刷新和通用 SQL 预览缓存，新增 F-112。已确认 v2 createGroupJob 从新 group.sqlContent 构建，不把预览旧缓存推断为所有执行链均跑旧 SQL；多组通用预览仅显示兼容 rawSql 的语义、外部表单消费者需继续核对。
- 完整检查 ticketDetail 的 SQL 展示/复制/下载请求循环与 SqlFilePreviewReader，新增 F-113：长行截断预览被作为完整下载。前端只是静态阅读，没有源码/UI 改动或浏览器测试。
- 已追踪 console 打包→WAIT_EXEC 派发、worker map/队列/10秒心跳/startJob/本地复用/三次下载、console 附件续期与统一 TTL 清理，新增 F-114：有效排队任务包超过一小时不可读。确认 worker 下载验证大小/MD5、可复用本地包，以及 console WAIT_EXEC 超时重派有心跳条件，不将所有排队或所有下载失败混为同一结论。
- 重提分支仍有待查：并发 resubmit 的行锁/版本控制、组集合去重、保留成功组的风险汇总；External 重提免重审是当前代码明确契约，本轮不因名称自行列为实现 bug，但需与冻结审批安全目标单独对照。打包租约/派发 attempt、console 重启下排队旧 DTO 与新包竞争、暂停排队任务的终态亦未全部覆盖。
- 未执行测试、SQL、工单修改或缓存清理；仅新增发现及覆盖说明，完整审查目标保持进行中。

### 重提并发与本轮执行范围补充

- 已读 GovTicketV2ResubmitFO、controller、resubmitInternal 全流程、修订 mapper/历史建表脚本、组更新/工单状态 mapper、V2GroupDispatch 和 createGroupJob 删除旧任务链；新增 F-115，明确事务不能替代旧状态 CAS/行锁，历史表未提供版本唯一后备。没有修改 migration，也未并发操作工单。
- 已读 RiskAssessmentService、RiskAssessor 的风险三维计算/影响范围输出与 v2 assessRiskFromPrechecks，新增 F-116：部分失败组修改的风险摘要与 External 实际派发集合不同。没有把已成功组的累计风险口径争议当作确认 bug。
- 阅读 GovTicketV2ResubmitExternalTest 的单次 direct-to-WAIT_EXEC、事件、Internal/VIA_RELEASE 和身份分支断言；这是 mock 路径验证，不证明真实数据库事务互斥或历史唯一性。错误派发时 catch 后外层事务是否 rollback-only，需结合具体参与事务的方法逐分支验证，未简单声称 catch 一定允许部分提交。
- 待查：重复 groupId 输入在后续 toMap 抛错（当前看会事务回滚，主要是输入错误契约，未新增严重项）、多标签语句类型被 StmtPreview 单值化、影响表数组填 dbName、部分估算成功的 unknown 表达、重提与发布归集的并发、External 免重审的需求安全取舍。后续继续依据实际调用和产品契约核实。
- 基线仍 32255e1c，当前仅维护审查文档；未运行测试/构建/服务/数据库。全仓审查尚未完成。

### SQL 多类型信号与影响范围首轮

- 已追踪 MySQL/Pg split visitor 的有序类型集合、公共 SplitScript 输出、QueryAnalysisService 分派、v2 StmtPreview 单值转换和持久 JSON、风险函数与 RecoveryTypeInferrer 的输入。新增 F-117：ALTER_TABLE 先于 DROP_COLUMN 导致子类型在转换层丢失，影响风险/恢复分级；未将规则引擎、完整解析器和所有 gate 一概视为失效。
- 已读 RecoveryTypeInferrer 的不可逆优先级、材料来源/路由分支及 groupFromPrecheckJson；RiskAssessorTest/RecoveryTypeInferTest 对删列的函数级断言直接构造完整类型，未覆盖中间 VO 降维。不是缺少评分规则，而是已有规则收不到必要信号。
- 追踪影响范围 tables 参数与文案/详情/发布聚合，新增 F-118：数据库名写进涉及表数组。对象权限是否使用其他关系仍按实际链路分别审查，本项仅确认范围展示/持久化错误。
- SqlRowEstimator 当前 anyEstimated 口径汇总部分成功估算，RiskAssessor 注释明确 rowsEstimated=有估算值（非全部已估算）；本轮保留“如何披露部分未知”验证缺口，不仅凭字段名称判错。后续需核对阈值/路由与未知处理、RiskAssessor 多标签语句计数、实际 EXPLAIN 方言解析与降级。
- 仅静态源码及现有测试断言阅读，未运行 parser/数据库/前端；只更新审查文档。当前覆盖仍为全仓进行中，不能由问题累计数推断完成率。

### EXPLAIN 估算与预分析回写首轮

- 已读 SqlRowEstimator 全流程、MySQL/PG datasource ExplainPlanSpi、rewriteToExplain、ExplainStatementUtils、DmlExplainPreInitHandler 及其并发构建状态类，核对 My/Pg 插件实际注册；SQL 引擎内同名 MyExplainPlanSpi 另有实现，不将它误当 datasource 当前消费者。F-27 扩展到估算 5 秒超时后不响应中断的同步轮询，并修正 ThreadUtils.sleep 实际重载定位。
- 新增 F-119：旧工单最终风险回写使用已去重/可能为空的初始摘要，不使用本轮附件分析结果；具体区分附件 DDL 风险低报与 INLINE 多语句计数失真。已核对 Behavior/RuleCheck 的分析结果独立持久化，未将风险标注错误扩大为预检完全缺失。
- PG ExplainPlanSpi 当前明确拒绝 UPDATE/DELETE/MERGE 原生估算，literal INSERT 可使用 insertRows；DmlExplainPreInitHandlerTest 明确固定未知不伪装零、部分非空估算求和的既定语义。v2 分批路由对未估算 UPDATE/DELETE 会做形状/键/表行数探测，不因 PG 缺原生 DML 估算便认定自动分批必然失效。
- MySQL tabular plan 当前保留 rows/filtered 等字段，但写目标定位先按 action、后按末段名称、单节点回退；别名/同名跨库/多目标与 filtered 的影响需真实计划样本和行为路径继续核实，暂不将模糊映射写成已证实错误数量。已确认普通 rewrite 生成 EXPLAIN 非 ANALYZE；对输入已是 EXPLAIN 的原样返回及带副作用函数边界仍待查。
- 验证缺口：预分析多个解析 future 失败时其余任务收敛、Statement timeout 与操作 deadline 协调、EXPLAIN 计划节点精确映射、RiskLevelConfig 等值边界与文档口径。现有测试断言仅阅读，未运行、未联网、未执行 SQL；只维护审查文档，全仓继续。

### 分批 DML 游标与重试检查点首轮

- 已读 DmlBatchAsyncTask 的入口状态/重启判定、主 tick 的 intent→boundary→range→done、错误分类、SKIP、持久化/终态摘要；核对 DmlBatchCheckpoint、TicketSegmentService 的存活探测/UNRESOLVED 判定/重试约束、seedCheckpoint 继承。新增 F-120：retryPending 未在再次写尝试前清除，使上一尝试的“安全失败”结论错误覆盖本次崩溃未知结果。
- 已读 MySQL/Pg 分批形状分析的 SET 列收集、boundary/range AST 重写、键探测类型/唯一性选择、v2 路由冻结点；新增 F-121：不排除更新分批键。非幂等标志仅供恢复提示，不能阻止正常循环再次选到键已移动的行。
- 已读 DmlBatchLiterals 与部分对应断言，新增 F-122：STRING trim/空白哨兵破坏键比较，明确 PG varchar/C 排序的可推演空批次循环及 MySQL collation 依赖。测试预期本身存在空白字符串拒绝，并不证明支持域正确。
- 已确认保护：NULL 边界而非影响行数为零决定正常完成；键列有标识符白名单；nullable UK 不作为批次键；通信类错误/普通首次 intent 窗口标为 UNRESOLVED；rewrite 失败不直接执行原 SQL；pause 与 SKIP 部分恢复有专门逻辑。DmlBatchAsyncTaskTest 已阅读正常推进、已知失败重试、初次窗口崩溃、done persist 失败等断言，不认定未串联的重试崩溃测试通过。
- 待查：重试错误是否均能证明零副作用（MySQL 非事务表/触发器副作用/错误文本分类）、persistConfig 更新 0 行与 task 消失、done persist 失败后内存 cp 已推进再写的裁决语义、字符转义受 sql_mode/standard_conforming_strings 影响、滞后探测、边界值精度/长字段截断、PG schema 目标、暂停取消与旧执行实例并发。模块尚未全量覆盖，未运行测试、真库或故障注入。
- 基线 32255e1c 未变，只补审查文档；当前不能认定分批执行已通过桌面验收，更不能将上述静态结论写成动态复现。

### 分批控制值与数据库错误前提补充

- 从 boundary executeSingleValue 追到 DiagSession/diagnostic request、fillRequestConfig、worker meta/rows builder、ResultStorage/RowStorage、extractRows，新增 F-123：内部完整键值被 UI 展示阈值裁剪，cacheResult=false 不能规避。RdbSessionSpi 显式 usingValueProcess=false，故未将“内部游标被脱敏”列为确认项；相关结果出口授权另行审查。
- 从 MySQL 版本门槛与键/行数探测追到 DB 错误分类和 retryPending，新增 F-124：未验证事务引擎却依赖语句原子回滚。组织规范允许运维批准的非 InnoDB 特例，按条件性风险记录，不泛化到所有部署或 PostgreSQL。
- 阅读 OpsDiagnosticExecutorTest 的 displayChars/单值断言、DmlBatchAsyncTaskTest 的错误文本分类/重试断言；两者没有组合真实 ResultStorage 转换或目标引擎实际回滚行为，不能据单测存在认定上述边界通过。
- 进一步待查：SQLState/vendor code 在 ResultMessage 中丢失而只能文本分类、数据库取消在提交后到达的错误、MySQL catalog 未应用到无前缀范围 SQL 时是否落默认库、PG search_path 与 probe schema 解析、键长度上界、SQL 模式字符串转义、完成检查点持久化失败后的内存状态。已查 OpsDiagnosticExecutor 的释放与超时边界，不重复编号 F-27/F-96。
- 未读取实际数据库数据、未执行测试/SQL或服务；仅追加两份审查文档，业务源码和历史迁移保持不变，全仓审查继续。

### 分批执行目标库与字符串会话语义补充

- 已追踪 DiagOpts.catalog→OpsDiagnosticExecutor sessionContext→QueryService.sessionConfigOverrides→DsConfigField→MyConfig/JDBC URL/MyHooks USE，新增 F-125：MySQL 仅设 catalog 不能选中工单目标库，无前缀分批 SQL 可落数据源默认库。区分键探测通过 information_schema 显式查目标库和实际 DML 使用默认库；PG catalog 机制未按 MySQL 误判。
- 核对 MySQL/Pg range rewrite 保留原始对象文本、MyMetaService SQL_MODE 参数和会话初始化，新增 F-126：字符串游标固定转义假设与非默认模式不一致。限定实际会话设置与含反斜杠键，不声称默认模式全部失败，也不未加验证便报告任意 SQL 注入。
- 现有 DmlBatchAsyncTaskTest session-shape 断言检查 catalog/autoCommit/TICKET，不能证明 MySQL 最终 USE 到正确库；字面量函数测试也未连接不同模式数据库。均仅阅读，无执行。
- 待查：PG dbName 与 schemaName 分离及 search_path 中第二 schema 命中时的探测；每批新连接继承默认 session 配置的变化；数据库角色/权限在长任务中变更；取消与错误分类、done 持久化失败后的人工裁决仍未完成。
- 当前业务 diff 与暂存 diff 均空，基线 32255e1c；仅更新两份审查文档，全仓审查继续。

### 分批检查点失败补偿与恢复坐标补充

- 将 done 持久化前的内存状态变更、UNKNOWN 补偿保存、summary.intentSeq、resume 继承及 runSkipTick 连起来审查，新增 F-127：补偿写已推进 checkpoint 成功后仍保留单批未知裁决，SKIP 可错跳下一批。已区分补偿成功与持续失败，不只依赖第一条异常是否被 catch。
- 核对 extractDmlBatchDoneCheckpoint、seedCheckpoint、丢任务 sweep 和重试 guard，新增 F-128：已执行历史缺失/坏配置被转换为 null，绕过下游非空解析失败保护并从头恢复。现有测试明确期待 fresh cursor，此测试目标不满足不重放已提交批的业务约束；不把“测试已覆盖此分支”写成安全通过。
- 已读 DmlBatchControlService 的 pause/resume/stop 全部状态条件、租户与组归属、任务定位、事件记录；controller 有 DM_GHOST_EXEC，普通 dock 限制另已有记录。DmlBatchCompletionService 正常路径有工单行锁与 segment/taskId 幂等推进，未凭回调存在就报告普通重复终态重复执行。
- 尚待核对：框架 pauseTask/resumeTask 的 settle 屏障与回调并发、控制器读状态后实际操作之间的竞态、taskId 绑定精度、失败回写与 sweep 谁拥有最终证据、更新 0 行处理及 checkpoint 保留策略。没有找到常规清理必然删除检查点的证据，F-128 明确为记录不可用时的故障恢复问题。
- 无业务代码/数据库/测试修改，无实际任务暂停恢复或故障注入；仅更新审查文档，基线 32255e1c，全仓审查仍在进行。

### AsyncTask 框架暂停屏障与调度唤醒补充

- 已完整读 AsyncTaskServiceImpl 的启动/分发/回调/依赖唤醒/管理操作、ScheduleExecutor、ScheduleTask、AsyncTask；读 CgFutureObj 完成/失败/取消及 listener 调用、对应 mapper 状态转换。新增 F-129：future 取消立即发布数据库终态并释放 map，但 handler 仍运行，正常恢复可与旧执行重叠。
- 新增 F-130：线程队列判空与 park 间入队，wakeUp 依赖 WAITING 快照会漏通知。已区分单线程直接窗口与多线程需其他消费者不可用的前提。未运行线程测试。
- AsyncTaskServiceImpl.stop 为空并入 F-17，ScheduleExecutor.close 缺 timer.stop 并入 F-39，避免相同生命周期根因重复编号。DmExecAsyncTaskMapper 的 WAIT_START→RUNNING CAS 存在，但只能防并发认领同一数据库状态，不证明暂停后旧执行已经退出。
- DmlBatchControlServiceTest 只 mock 框架方法验证权限/状态委托，不能支撑类注释中的“当前批次完成后再暂停”事实。旧 TaskWorker 在 future 已取消后仍会调用 task.run 的路径已查；暂停分支写 checkpoint 和取消分支写终态的进一步组合影响纳入 F-129 回归范围。
- 其余待查：handler 创建/submit 异常发生在 RUNNING 落库之后的补偿、依赖任务完成与子任务 BLOCK 的竞争、future listener 吞异常导致 map 清理与状态写回不一致、同主机初始化重置对多实例的影响、控制操作 CAS 0 行仍发事件。仅文档更新，全仓目标仍进行中。

### AsyncTask 终态持久化与模拟任务结果补充

- 读 AsyncTaskServiceServiceImpl 的建档/激活/依赖字段生成，复核 AsyncTaskServiceImpl 回调与 CgFutureObj listener 异常处理，新增 F-131：终态数据库更新抛错被吞，但 final 仍移除运行实例。现有 FutureTest 只断言正常回调次数，不验证终态持久化失败。
- 追踪 FakerAsyncTask 的 hasInstance→finish、工具会话查询和框架 COMPLETE 写回，新增 F-132：会话丢失误报完成；明确网络抛异常不是这条分支。对比 GhostAsyncTask 的 chain-bound session 丢失标失败保护，不将两者一概等同。
- 依赖链静态疑点：doScheduleOneTask 读前置未 COMPLETE 后，前置恰好完成并执行 BLOCK 唤醒，再由后置更新 BLOCK，会错过唯一唤醒；阻塞通知还错误发送 depTaskDO 而不是子任务 t。storeTask 的 parallel 条件/首子任务依赖、内部自调用 @Transactional 也待契约核对。目前检索未找到生产调用 setSubTask/setParallel，故记录为未证实活跃业务可达的框架风险，不新增确认编号。
- 尚未完成：RUNNING 认领后 bean 创建失败的恢复、事件推送失败对建档/回调的影响、delayActivate 微秒单位与调用契约、同 IP 多 console 与启动 reset、框架队列容量统计。未运行线程/DB/服务，未执行 Faker，业务源码不变，审查继续。

### gh-ost 进程生命周期与发布补偿首轮

- 已读 GhostExecutor 参数组装、spawn、密码 stdin、输出泵、退出判定、标志文件控制/等待/强杀，GhostTools init/start/close/状态/日志及数据源硬检查；新增 F-133：未发布进程的启动线程与 close 无屏障，建档失败清理也可遗漏后启动进程。
- 已确认使用 ProcessBuilder argv 而非 shell、密码不进 argv、console/plugin 双层拒绝 SSH/TLS 数据源；不因 gh-ost 参数缺 SSL 就报告隐式 TLS 降级。正常已发布进程的 close 有等待和强杀，明确缺口是 start/close 交错，不称所有关闭均无清理。
- 对照 GhostAsyncTask、状态捕获、工单与发布两种 sweep，新增 F-134：ABORTED 的 tracker Finish/COMPLETE 与 release sweep 成功推断不一致。工单路径保守失败与发布路径乐观成功分别记录，未将它们混为同一实现。
- 阅读 GhostToolsTest 的正常 spawn/关闭日志测试及 GhostAsyncTaskTicketHookTest 的 ABORTED/发布绑定断言，未运行 fake shell 或真实 gh-ost。测试存在不证明启动关闭竞态、丢失失败回调的发布恢复通过。
- 待查：Ghost tailLog 每页全量读入 LinkedList 的容量/复杂度与前端 endLine 续读契约；pause 中 release-bound tracker 与 ticket-bound 的不同处理；panic 文件清理与退出读取竞争；stop 已到 cut-over 后的真实目标结果；同表并发迁移与旧表删除确认、恢复探测等尚未完成。业务源码未修改，仅维护审查文档，全仓继续。

### gh-ost 目标效果探测与日志读取补充

- 已完整读 GhostResumeProbe、probeAddColumnLanded、columnExistsSql、重试命中后推进链，核对前置快照仅捕获不比较目标定义，新增 F-135。同名列存在测试只证明存在性，不能证明冻结 SQL 的目标结构已实现。
- 已走查 oldTable/drop 的租户归属、终态、名称白名单、已删除标志、限定库 DROP、错误处理和 configData 回写，及 parser 从工具日志捕获旧表名。当前没有证实能任意指定旧表名绕过这些检查；外部重建同名表/并发删除与回写失败、日志名称对应真实 cut-over 状态仍待核对，不草率报告误删。
- 完成 GhostTools.tailLog 与工单 GhostGroupPanel 轮询调用的对照，新增 F-136：服务端每页先全量加载日志。已读40行分页断言，不代表长期大日志压力验证。分页起点0表示最新页是既定契约，不仅因其特殊值就报告错误。
- 继续待查同表并发迁移、旧表删除后的审计/配置回写原子性、release-bound pause 与轮询关闭、cut-over 完成后 stop 的结果语义、状态捕获覆盖 oldTableDropped 的并发。仅静态审查及文档更新，未调用 DROP/重试/日志接口或启动迁移，全仓仍进行中。

### gh-ost 终态清理与配置并发补充

- 已追踪 tracker 终态回调→session release→Future 终态、ToolsService close RPC 与本地删除、worker 工具计数及未启用的清理线程；新增 F-137：业务终态已写回后清理失败无自动重试，终态 sweep 不覆盖。明确 RPC 未送达与仅返回丢失影响不同，未将所有关闭异常都等同 worker 额度泄漏。
- 读 GhostAsyncTaskConfig 的删除标志、tailStatus/tailLog 的读→RPC→整体 JSON 回写、dropOldTable 写入，新增 F-138：过时采样覆盖删除标记与操作者/时间。单线程测试分别验证两者成功，未验证它们相互覆盖。
- 复核链式任务自动关闭会话后 tailLog 返回空数组，keepLog 即使留磁盘也没有经该会话接口重新读取的路径；这是当前文档明确的资源释放/日志留存取舍，暂作为验收缺口，不新增任意文件读取或日志永远可检索的结论。需与审计保留要求后续对照。
- 工具资源计数 acquire/close 共用 ReentrantLock，区别于早期 F-29 的数据源计数回收竞态，不重复报告。终态业务状态与资源释放两种完成条件应分别验收。
- 仅更新两份审查文档，基线 32255e1c，未操作 gh-ost/旧表/接口或运行测试；全仓审查继续。

### 结构快照与 PostgreSQL 生产差异门禁补充

- 追踪 PG 实际元数据转换→属性命名空间→规范化 JSON/指纹→预发快照→生产 diff，新增 F-139：类型与索引访问方法没有进入比较。当前 MySQL 属性夹具不能证明 PG provider 产物受同样保护；没有把长度/精度等已有比较字段误称为全部遗漏。
- 对照采集失败返回、预发派发、发布合并过滤及 diff 空快照分支，新增 F-140：FAILED 不传播导致现代发布被误判 legacy，或部分表静默失去比较。明确“另一 stmt 有快照而当前完全空”的 UNVERIFIABLE 已有保护，以及 shared table/ENGINE/comment 的既定降级策略。
- 已查 extractTables/lastComponent、生产 precheck/liveCache、computeSharedTables 与原 SQL 冻结/任务拆分：限定名会丢库/schema 前缀，快照/预检仍按默认 levels 查同名表；目前继续核对上游可配置规则是否阻止相应输入，以及 PG database/schema levels 实际契约，暂作为未闭环疑点，不以此宣称已证明端到端越权执行。F-42 的控制台预发配对绕过不与本路径混为一谈。
- 另外待查：裸标识符大小写折叠与带引号标识符身份、DROP 多表/PG ALTER ONLY 等语法的对象提取、schema patrol 与回滚生成对指纹/快照的复用、重提 SQL 后 first-capture-wins 的版本关联及失败后补拍时机。所有模块仍按原表标记局部完成，不因本轮覆盖门禁就认定全仓通过。
- 只读源码和现有测试断言，未执行构建/测试/数据库/接口操作；仅维护上述两份审查文档，业务源码和历史迁移未改，基线 32255e1c。

### 顺序结构预检的内存模型补充

- 完整阅读 SchemaDeltaModel，核对 CREATE/RENAME 与 getLiveTable/checkColumnExists，新增 F-141：创建/重命名只标记表存在，后继引用定义内列会误 BLOCK，重复 ADD 原列反而可漏检。现有 CREATE→添加不同列、单条 RENAME 测试不足以覆盖这些序列。
- 对象大小写规则也有明确关注点：列查找是精确 containsKey，索引却 equalsIgnoreCase；MySQL 列名不区分大小写、PG 裸标识符折叠及带引号区分规则没有显式建模。后续需结合真实 provider 装配、解析器和 SQL 序列进一步核验，不在本轮额外编号。
- 本轮新增 F-139～F-141，均附执行链、适用前提、修复方向和回归条件；其余未闭环点继续保留。未执行测试/构建/服务/SQL，未修改业务代码。

### SQL 修订快照与自动备份模板首轮

- 从 resubmit 的版本审计/SQL 原地改写/运行段清空追到 captureIfMissing、schema mapper 与发布传播/diff，新增 F-142：已从 SQL 删除的对象快照仍参与当前发布。不是简单否定 first-capture-wins，也不建议用事后快照覆盖真实 pre-before。
- 完整阅读 RollbackSqlGenerator 与其现有测试，追踪普通工单/v2 提交和重提持久化调用。生成物为 BACKUP_TEMPLATE/人工建议，不自动执行备份，不把它等同已具备自动数据逆向恢复。新增 F-143（限定对象和 PG 标识符身份丢失）、F-144（非顶层 WHERE/别名/RETURNING 被错误转换）。
- 已确认多组输出可分别选择 MySQL/PG 引号，但只解决引用符号选择，不能证明源对象或谓词保真。现有 qualified-name 测试明确允许丢前缀，不能用测试存在作为正确性依据。
- 待进一步核验：同表多条 DML 共用分钟级备份表名的冲突；文本 splitter 对注释、PG dollar-quote、MySQL 转义串及恢复评级逐语句索引的影响；快照首次失败后部分执行再补拍的基线时机；巡检及 UI 恢复说明的完整链路。未将这些未闭环项扩写成已确认端到端事故。
- 基线 32255e1c，业务源码不改，仅补两份审查文档；没有构建、测试、服务、接口、SQL或实际数据读取。全仓审查继续，阶段状态仍为局部覆盖。

### 多语句备份命名与结构巡检核心路径

- 新增 F-145：同组同表 DML 共用一次生成的分钟时间戳，模板中备份表名必然重复；已区别模板执行失败与自动覆盖数据，未把人工模板当作已执行备份。
- 读 SchemaPatrolServiceImpl 全部生命周期、start/stop、列表/详情、pair 扫描、差异分类与保留逻辑；读 Scheduler、controller、run mapper 和历史建表 migration（只读）。新增 F-146：实时 fetch 异常吞为不存在，双侧失败可 DONE 无差异；F-147：统一不区分大小写合并实际不同对象；F-148：check→insert 竞态与单 activeRunId 导致取消假成功。
- 已确认保护：controller 入口有 GOV_DB_PAIR_MANAGE，自动调度检查开关/间隔/运行记录；列表读取错误会令 pair PARTIAL；正常取消信号在 pair/table 边界被检查；single-thread executor 不代表启动认领原子。F-139 的指纹缺字段同样影响巡检，复用根因不另编号。
- RecoveryTypeInferrer 的等级输入/逐语句拼装继续阅读：生成器用独立简化 splitter，再按数组位置与正式 parser 的类型拼接，注释/引号等导致错位的疑点仍待具体输入及调用展示验证，不提前报告已复现。
- 待查巡检管理权限是否明确平台全局（避免把全局管理接口草率报跨租户漏洞）、结果/解释的前端展示、tableLimit 与总时限边界、元数据下层超时、保留清理并发、FAILED/返回工单的解释来源。现有单测只提供局部断言，无动态运行。
- 本轮新增 F-145～F-148；仅审查文档有更新，未改业务源码、历史迁移或测试，未执行构建、服务、SQL或巡检。全仓目标继续，不能据此认定完整验收。

### 巡检前后端契约与实际事务恢复能力

- 已读巡检页面的列表、详情、启动/停止、CSV导出及服务定义，对照 controller/service/分页响应包装，新增 F-149（总数丢失导致历史页不可达）、F-150（旧详情响应覆盖新选择及导出来源）。没有改前端或运行浏览器；界面布局、可访问性及真实响应时间仍未动态验证。
- 沿恢复等级提交持久化→详情→人工确认 UI/服务→jobConfig→worker 事务开关追踪，新增 F-151：DML 分类不能代表人工确认实际开启事务。已读 ProdDmlConfirmV2DispatchTest 的 true/false 透传断言，不能用自动推进默认 true 的文档推翻实际人工路径。
- DbPairServiceImpl 虽接收 puid，却同样使用全局配对/服务清单及 CRUD；GOV_DB_PAIR_MANAGE 为 DBA 权限，当前仅据此不能断定该管理面必须租户隔离。保留待核对产品权限范围的 concern，不另报确认越权。巡检 CSV 的公式解释、返回工单/取消发布的解释来源和保留清理尚未完成。
- 模板 splitter 与恢复逐语句索引错位疑点继续保留，未用没有验证的构造替代正式方言证据。本轮新增 F-149～F-151，基线32255e1c，仅更新审查文档，无业务代码/测试/配置/历史迁移变更，无构建、服务或 SQL 执行。

### 库配对配置身份、引用与仅生产形态

- 完整走查 DbPairServiceImpl 配对/服务 CRUD、关联替换、availablePairs、名称装配及对应 FO/建表；对照 dbPair 页面创建/删除/两端选项。新增 F-152：同一目标可被同时作为预发与生产，正常 PRE_DDL 自动链不复验隔离，配置错误可提前修改生产。未将同实例不同库一概判错。
- 追到工单 group 的 pairId 持久化、重提冻结及发布时重新解析配对，新增 F-153：物理删除不检查现存引用，待发布的已成功预发工单失去关联；重建同名映射不能恢复旧 ID。已冻结发布有独立目标，不声称所有发布均受同样影响。
- 对照允许预发端为空的合法仅生产映射与巡检全量 scope，新增 F-154：Long→long 拆箱导致正常配置每轮 PARTIAL；需明确不适用对象而非改坏仅生产功能。
- 已确认配对两端更新不可变、pre/prod 各自唯一索引、服务删除检查当前关联数；尚待核对关联替换未校验 serviceId 与并发删除、配对跨方言/环境类型验证、停用对在途任务的精确定义、全局管理授权设计。未把这些未闭环问题泛化成越权或任意目标执行。
- 已读 GovAutoAdvanceServiceTest 的类型/状态过滤与推进测试位置，未运行；没有创建/删除/停用映射或访问数据库。基线32255e1c，仅审查文档更新，全仓仍进行中。

### 实际元数据 provider 的完整度与 PG 例程详情

- 沿 realTimeFetchSelectObject 全链追到 worker 和双方言 Umi/AbstractMetadataProvider，新增 F-155：治理把查询用轻量表对象当完整结构，键/索引/外键未加载。loadTables 确实有完整装配，但当前治理未调用，不能用其存在证明字段齐全。预检手工 setIndices 的 mock 也不能代替该链证据。
- 修正 F-139 的索引方法证据范围：convertIndex→canonicalIdx 的字段遗漏仍存在，但当前治理更早被 F-155 的加载缺失挡住；列类型遗漏仍实际可达。两层都应修，避免只改规范化函数而实际数据仍为空。
- 核对 PgMetaProviderDm 例程列表/详情/参数 SQL、转换及 PgUmiServiceDm/detail consumers，新增 F-156：零参数函数/过程可列出但详情整体被丢弃。MySQL 无参过程装配不同，未泛化相同 bug。
- 继续待查：PG OUT/INOUT 参数用 proargtypes 而非 proallargtypes 的位置/类型对应、索引 INCLUDE/partial/expression 语义、MySQL 函数返回值行及过程参数模式、PG materialized 对象详情路径、表元数据多查询间一致性、缓存刷新和版本竞争。仅完成本轮明确路径，不将本来计划的缓存全链标完成。
- 基线32255e1c；只读源码/现有断言，未测试、构建、数据库查询或运行服务；仅修订/追加两份审查文档，全仓继续。

### PostgreSQL 参数与高级索引保真

- 读取 fetchParams/convertParams 与浏览 VO 转换，新增 F-157：proargtypes 输入类型与全参数名称/模式数组错域，OUT/TABLE 参数类型缺失/错配；不将仅元数据错误泛化成已自动执行错误调用。
- 追踪完整表编辑的 provider→RdbTable→EditorHelperDm→EIndex→UI/SPI→TableEditorImpl.diffActions→PgEditorProvider/PgCreateUtils，新增 F-158：部分索引谓词已查询但转换丢弃，重建可意外扩为全表。新增 F-159：INCLUDE 未区分非键列，唯一性定义在重建中改变。
- 对 indexAddColumn 只 CREATE、indexDropColumn 只 DROP 的初看疑点已排除：TableEditorImpl 的正常修改流程明确先 drop 再 add，并传目标完整列清单；不能只凭 helper 名称报告独立 bug。索引 rename helper 的语法及其他直接调用仍待核对。
- 已完整读 PgTableEditorUiDataSpi，发现排序/null排序/opclass 部分读写分支被注释，保留为进一步验证范围；未将函数参数缺省 mode、物化视图、缓存竞争等尚未闭环项目宣称已完成。
- 本轮新增 F-157～F-159；基线32255e1c，仅更新审查文档，不修改业务代码/测试或历史迁移，未运行数据库、构建、服务或浏览器。全仓审查继续。

### PG 结构编辑引用与物化视图详情

- 新增 F-160：pg_get_indexdef 单列字符串被去双引号，fmtColumn 又直接拼文本，普通特殊列名生成错误；明确表达式索引与普通标识符不能用同一种粗暴加引号修复。
- 追踪 PK 元数据、UiPanel 和 CREATE/ALTER 两个生成器，新增 F-161：初始立即/延迟属性丢失，DEFERRABLE INITIALLY IMMEDIATE 重建改成 INITIALLY DEFERRED。未将缺少显式 DEFERRABLE 关键字本身误判成确定 SQL 语法错误。
- 对照 Materialized 对象注册、列表查询、标准浏览 controller/service 与 PgUmiServiceDm.detailLeaf，新增 F-162：详情缺分支抛 Unsupported；独立 loadColumns 支持该类型，未泛化为所有物化视图功能不可用。
- 索引排序/null排序/opclass 的生成分支仍被注释，已记录为后续保真核验；indexRename helper 是否在其他入口直接调用、物化视图定义生成及更深缓存生命周期仍待查。
- 本轮只读源码/测试检索，未运行浏览器、DDL、事务或服务，未改源码/配置/历史迁移；仅更新审查文档，基线32255e1c，全仓审查继续。

### 元数据缓存写回、负向刷新与对象身份

- 完整读取 LocalDsSchemaService、MetaDataServiceImpl，追踪 RemoteDsSchemaService 的列表/详情/ETable 获取和写回、mapper 的 upsert/删除/查询、DDL AlterTable 回调及缓存历史建表。新增 F-163：旧请求可在新刷新/DDL 失效后无条件写回；F-164：ETable 刷新确认不存在不清旧缓存；F-165：斜杠拼接缓存键混淆 PG 合法对象。
- 区分实时治理 fetchSelectObject 不走该缓存，避免用缓存 bug 推导所有治理门禁必然旧读。缓存10天清理/读取不校验时效已见 F-104，不重复编号；生命周期 stop 空方法亦已有记录。
- 尚待查：数据源改地址/默认库后的配置版本失效、pattern 对不同方言列表缓存的作用、缓存底表 collation 对 PG 大小写身份的影响、LIKE 失效路径的通配符处理、其他 DDL 回调覆盖。只读工具未访问真实缓存数据或连接数据库。
- 本轮新增 F-163～F-165；基线32255e1c，源码/测试/配置/迁移均不改，仅维护审查文档，全仓继续。

### 数据源改址与重命名缓存失效

- 追踪 updateDs/persistUpdateDs、全部 onDsUpdate 实现与元数据读键，新增 F-166：配置版本虽递增，console 元数据仍复用旧目标缓存。明确这是同 dsId 改配置后的稳定错误，不依赖 F-163 的并发回填。
- 读取 BehaviorCallBackServiceImpl/BehaviorRelations 与双方言 rename 产物、SQL_END 成功入口，新增 F-167：顶层过滤提前丢 RENAME，后续 DROP/CREATE 展开不可达。PG 示例限定自动提交，区别于已记录的事务提交回调遗漏。
- 排除一个泛化疑点：PG CREATE INDEX 的 relation 带目标 Table，BehaviorRelations.relatedObjectAction 会将关联表映射 ALTER，已有 AlterTable handler 能清理该表详情/ETable；不能仅因没有 IndexBehaviorCallBackHandler 就说所有索引 DDL 都不失效。DROP INDEX 缺关联表、函数/过程等其他对象仍待查。
- 搜索过程中命中过 build/generated-src 的文件名，仅用于定位后已回到 src/main 自有 visitor；未修改或分析生成输出作业务真相。后续仍需核对缓存 collation/LIKE、更多方言对象失效和配置生命周期。
- 本轮新增 F-166～F-167；基线32255e1c，未修改业务代码、配置、测试和 migration，未实际更新数据源或执行 SQL；只维护审查文档，全仓继续。

### MySQL 列编辑与默认值保真首轮

- 追踪 MyMetaService 的实际 builder、MyMetaProviderUtils 列读取、EditorHelperDm、TableEditorImpl diff 与 MyEditorProvider/MyTypeUtils/MyCreateUtils 的不同重载。新增 F-168：ADD/MODIFY 未输出 NULL/NOT NULL；F-169：ADD 默认值及 rename 完整定义整体大写，改变字符串；F-170：数值表达式只存 isFunc 不存文本。
- 明确区分整表 CREATE、ADD、MODIFY、CHANGE rename 的实现；CREATE 的 nullable 正常，MODIFY 的普通默认字符串没有整体大写，不以局部缺陷覆盖所有路径。F-170 同时影响真实元数据经指纹比较，示例限 provider 返回括号表达式。
- 待查：生成列缺少 GENERATION_EXPRESSION 的模型/脚本保真，DEFAULT_GENERATED 与生成列标记混淆；ENUM/SET 用 split(',') 和 JSON 片段拼接的额外问题；注释转义、数值显示宽度/长度限制、MySQL 索引表达式/可见性。以上本轮未新增确认编号，不因读过文件就算完成能力验收。
- 当前 MySQL common 模块无 src/test，但其他模块有 SQL/parser/realdb 测试，不能据此断言全项目无测试。仅静态检查，未运行 SQL/测试/构建/服务，业务文件不改；新增 F-168～F-170 并维护台账，基线32255e1c，全仓继续。

### MySQL 生成列、枚举成员和注释保真

- 新增 F-171：未采集生成表达式/存储方式，直接对象建表脚本退化为普通列，结构指纹也缺表达式；明确修改生成列的实际数据库转换结果需版本验证，不声称所有 MODIFY 均成功。
- 新增 F-172：COLUMN_TYPE 成员被 split 后 JSON 序列化，生成器却仅去方括号再 split/加引号，直接对象脚本路径不经过 UI 纠正。区分 ENUM 可含逗号与 SET 成员限制，避免用不合法输入论证。
- 新增 F-173：列 ALTER 注释拼接未转义，CREATE 路径存在 fmtComment 保护；只按 SQL 正确性问题记录，不推断未证实的权限绕过。
- 已读 TableEditorUiDataUtils 的属性/注释输入透传、MySQL UI/SPI 及对象脚本生成入口，未运行生成器、浏览器、测试或数据库。SQL_MODE 对转义和元数据返回形态仍需动态矩阵；功能索引/可见性、ENUM UI Tags 的实际数组格式和其余方言尚未全量覆盖。
- 基线32255e1c；业务源码/配置/历史迁移保持原样，仅更新问题清单与台账，全仓审查继续。

### MySQL 高级索引元数据与重建

- 追踪 fetchIndexes/fetchPrimaryUnique、转换与多列合并、RdbIndex 空列处理、浏览 VO 和编辑模型消费，新增 F-174：函数索引 EXPRESSION 未读，纯表达式项不能形成有效 columnList，详情/编辑有失败路径。没有固定未验证的首个异常位置。
- 新增 F-175：方向虽查到却未存入 SUB_ORDER，正常重建/复制退回默认 ASC；新增 F-176：IS_VISIBLE 未读取，生成器也无 INVISIBLE，重建改变优化器可见性。三者均是元数据/脚本保真问题，不是所有直接执行原始 SQL 都不支持。
- 索引注释同样直接拼接的现象已见 MyEditorProvider/MyCreateUtils，可作为 F-173 同类转义回归扩展，尚未单列新编号。另发现 fetchPrimaryUnique 对多表使用 = (?,?) 而非 IN，当前 UI 单表请求不触发，需继续定位活跃批量调用再判影响。FULLTEXT 默认追加 NGRAM 的版本/原 parser 保真也待查。
- 基线32255e1c，本轮新增 F-174～F-176；未改业务源码、配置、migration或测试，未运行构建、SQL、服务、浏览器；仅维护审查文档，全仓继续。

### MySQL FULLTEXT 与二进制长度补充

- 核对 MainVersion.isLt 的真实方向与 MySQL 版本枚举，新增 F-177：MySQL 8 重建命名 FULLTEXT 自动改用 NGRAM，原 parser 没有读取/传递，不把显式版本分支误读为只影响旧版。
- 从 provider typed length、RdbColumn、EditorHelperDm、EditorSource.fillAttr 追到类型生成，新增 F-178：BINARY/VARBINARY 长度只在属性字符串中，编辑器所用长度仍为空，输出 BINARY(默认1)/BLOB。区分严格模式拒绝和实际定义变化，不宣称必然数据截断。
- 全仓 src/main 的 loadTables 调用检索中，MySQL Umi 详情仍为单表列表；其他方言存在批量路径但不能直接套用 MySQL SQL。此前 = (?,?) 的批量疑点保持潜在接口问题，暂不编号为用户现有功能故障。
- 本轮新增 F-177～F-178；仅维护审查文档，源码/测试/配置/迁移不变，未运行数据库、测试或服务；基线32255e1c，全仓审查继续。

### 表结构编辑预览版本与执行错误契约

- 重新对照 StructView 的表单 watcher/生成/执行/关闭流程、HTTP统一包装及服务注册、TableEditorController/Save。新增 F-179：生成中修改表单，旧响应无版本检查清除过期标记。新增 F-180：逐条执行只检查嵌套 SQL失败，接口层失败可继续后续 DDL。
- F-54/F-55/F-56 的授权对象、治理入口、table字段遗漏不重复编号；本轮在 schema/全局授权正常可执行前提下分析执行失败与前端状态。backend 批量 sqlList 循环也未 break，但当前页面每次单条，区别记录。
- 已读 tests/frontend/sql/table_editor_dameng_defaults.md 的目的/范围和预览套件，其明确排除立即执行；没有将文档存在写成动态回归通过。本轮不改前端，因此未触发构建或浏览器变更验证。
- 仍待查：初始化接口失败后 tab.init 是否误设成功、执行窗口提前关闭与后续响应、部分成功后的重试坐标、生成时真实 DB结构的版本绑定。仅静态检查和审查文档更新，基线32255e1c，全仓继续。

### 表编辑初始化失败与部分成功恢复

- 核对 StructView 初始化调用与业务错误返回，新增 F-181：定义加载清空表单后真实结构失败不阻断，仍将默认表单设为原始基线/已初始化。列数校验确实可能阻断空表单提交，没有据此直接报告自动删除字段。
- 追踪正常 SQL失败停止、needFetchNewData、关闭结果框和再次点击执行，新增 F-182：部分成功不使原计划失效，整份旧脚本从头重放；用实际索引 DROP→CREATE 生成链说明失败恢复障碍，区别于 F-180 的接口失败后继续执行。
- 已读 CCModal 关闭事件/自定义 footer，确认运行中关闭按钮未禁用；提前关闭可触发初始化刷新同时旧循环继续，尚需进一步核对确切后续写回和交互影响，暂保留待查，不把它与上述两项重复编号。
- 已查后台 generate 用当前缓存结构与完整 UI目标做 diff，但没有客户端基线版本；多用户变更时的丢更新风险仍待完整语义核验。本轮无业务/前端/测试改动，无浏览器/SQL/构建/服务操作，仅新增 F-181～F-182 及台账，基线32255e1c，全仓继续。

### 表编辑并发基线与执行中关闭

- 对照 EditorGenFO/TableEditorUiData、前端提交字段、当前 source 加载、完整目标列替换与 diff 删除分支，新增 F-183：其他人新增列可被旧表单推导为删除。明确预览可见且需用户确认，不称后台无交互自动删除；缓存是否开启不改变缺少基线的根因。
- 核对 CCModal 与局部 sqlList 生命周期，新增 F-184：执行未结束关闭窗口会重载中间结构、清掉原目标，但旧执行循环继续；后续失败又阻止终态刷新。区分隐藏窗口和取消操作，不建议关闭就盲目取消数据库任务。
- 已检查运行期间字段/按钮的实际条件及报错分支，未运行浏览器/两个用户/DDL。后续仍需审查结构差异工具的其他动作组合、前端表单验证及路由卸载；本轮只更新两份审查文档，基线32255e1c，全仓继续。

### 结构差异动作顺序与列位置能力

- 排除表rename后所有语句仍用旧表名的疑点：TableEditorImpl:145-150 已更新 sourceName，后续公共动作使用新名字。特殊 provider 自引用等仍需具体核验，不作广泛通过结论。
- 新增 F-185：已有表行换序未生成位置SQL，却会同步复合PK键序；明确 CREATE 的列顺序有效、PG直接换序能力需限定。
- 核对 FK元数据→ETable→对象建表脚本，新增 F-186：MySQL完整生成路径漏外键。MySQL外键编辑UiPanel为空，不能以空helper单独推断可见编辑功能失败。通用 diff 先列后FK的依赖排序疑点留待有实际可达方言/动作组合时继续确认。
- 本轮只读源码，未执行 SQL、浏览器、构建或测试；基线32255e1c，业务文件未改，仅维护审查文档，全仓继续。

### PG 外键脚本与双方言 CHECK 约束

- 读取 PgCreateUtils.buildCreate 全部流程、PgEditorProvider FK方法、PG实际 fetchForeignKeys、UiPanel继承关系，将 F-186 的对象脚本外键遗漏扩展到 PostgreSQL。两方言该面板都未开放，未把空 helper 单独当 UI 功能 bug。
- 新增 F-187：双方言完整元数据继承空 fetchTableConstraints，CHECK 未进入 RdbTable；建表生成和指纹也缺少相应字段。修 F-155 切完整接口仍不足，需把这些层串起来验证。
- 已核对 ADD CHECK 预检测试只覆盖分类不误拦，不代表完整结构保真已通过。PG索引注释生成另有未引用名称/未转义文本疑点，后续需结合调用动作核对；外键依赖排序未因本轮发现空实现而宣称完成。
- 本轮仅更新审查文档；基线32255e1c，无源码/迁移/测试修改，无 SQL/服务/浏览器/构建执行。全仓审查继续。

### PostgreSQL identity/生成列与列注释

- 从 pg_proc 之外的列元数据读取转向 PgTypeUtils/PgCreateUtils 的真实 CREATE 调用，新增 F-188：identity/生成列规则已读却未被生成器消费；可见高级选项注册被注释，故只按已有表脚本保真缺陷报告。与 MySQL F-171 的采集缺失区别记录。
- 阅读 PgEditorProvider.columnChange 的类型、可空性、默认值、identity及注释分支，新增 F-189：注释自比较永不触发；独立 columnComment 正常不代表 diff调用正常。
- 新的待核验项：safeToPostgresTypes 把所有整数 nextval 默认归为 serial，但 buildDefault 的 isFunc 分支仍可输出原 nextval，可能组合出重复默认声明；identity 修改的 oldAttrMap 实际来自 newInfo，但 UI相关选项不可见，需要核对实际调用前再定结论。序列 ownership/名称/schema和重建独立性未完成。
- 本轮新增 F-188～F-189，仅维护审查文件，未改业务代码/测试/配置或迁移，未运行数据库、构建、服务或浏览器；基线32255e1c，全仓继续。

### PG serial 与默认表达式表示契约

- 新增 F-190：已有 nextval 整数列被归为 serial，同时原 DEFAULT 再次输出，形成重复默认定义。没有把尚不能成功创建的脚本描述成已共享原序列成功。
- 新增 F-191：column_default 是 SQL表达式，生成器却按原始常量二次引用，普通带cast文本/UUID/日期与未识别函数默认失真。明确已特判 NOW/nextval 等不是相同症状。
- 检索未取得 PgTypeUtils/PgMetaProviderUtils 的专项端到端测试证据；没有因此推断全部外部测试缺失。后续继续查类型/domain/数组、序列所有权和各消费路径，不将本轮默认值检查代替整个 PG能力完成。
- 基线32255e1c，本轮仅更新审查文档；未改业务源码/配置/测试或迁移，未执行 SQL、构建、浏览器或服务，全仓继续。

### PG domain 与自定义类型身份

- 从元数据 SQL的domain基础类型替换追到静态OID/名称映射、编辑列生成，新增 F-192：domain身份丢失，复制脚本不保留domain约束语义；区分继承NOT NULL与完整domain约束。
- 核对 PostgresTypes.valueOfCode 的真实抛错契约，新增 F-193：enum/composite不匹配时先抛异常，后面的JDBC通用分类不可达，整表读取被阻断。未将其扩大到所有SELECT；治理读取默认不可验证，与巡检误吞异常根因分开。
- 数组维数拼接已阅读，但PG声明维数本身并不强制实际数组维数，不能仅凭声明变化就报告数据约束破坏。domain数组、类型修饰符、自定义range和扩展类型匹配等继续待查。
- 本轮新增 F-192～F-193；基线32255e1c，仅更新审查文档，未改业务代码/测试/配置/迁移，未运行SQL、构建、服务或浏览器；全仓审查继续。

### PG numeric scale 与时间精度渲染

- 核对 NumberUtils.between 的真实截断行为，新增 F-194：PG15+合法负scale被改为0；没有把生成器错误扩大到仍保留原scale的结构指纹。
- 对照时间类型CREATE与ALTER USING两套渲染和项目grammar，新增 F-195：cast精度被追加到时区短语之后；限定实际发生类型/精度修改的非数组路径。
- 已读数组数值/字符/时间类型生成分支，数组元数据元素修饰符是否完整、BPCHAR_ARRAY映射及interval限定仍待进一步核对；本轮不宣称完整类型矩阵已验收。
- 基线32255e1c，只更新审查文档，未改源码/配置/测试/历史迁移，未执行SQL、构建、服务或浏览器，全仓继续。

### MySQL/PG 分区与 PG 继承结构

- 完整对照双方言CREATE流程、MySQL分区转换、PG relkind/pg_inherits读取及默认空分区provider，新增F-196：脚本不输出分区定义，指纹也不覆盖分区布局。明确仅生成不改原表，直接SQL执行能力不据此判失败。
- 新增F-197：普通继承父表名的元数据格式与生成器期望的方括号格式不一致，直接对象脚本不经过UI数组转换，导致INHERITS遗漏。与声明式分区归属分别记录。
- MySQL分区方式仅写属性而typed字段为空、子分区键拼接等次级问题已见，但当前生成器整体不消费分区，尚未逐个追到其他可达消费功能；避免重复放大同一结果。分区运行维护与查询优化功能仍需独立审查。
- 基线32255e1c，本轮新增F-196～F-197，仅维护两份审查文档；未改业务代码/配置/迁移/测试，未运行SQL、构建、服务或浏览器，全仓审查继续。

### PG 数据编辑行定位与分区作用域

- 完整读取 PgDataEditorSpi，核对通用 UPDATE/DELETE构造、保存API授权、客户端列模型重建、doExecuteDml的影响行数处理；新增F-198：ctid定位未绑定物理表，分区/继承父表可修改多行。纠正先前“无主键才使用ctid”的工作假设：实际PG覆盖分支无条件使用ctid。
- 明确保留F-51的当前页面初次取数阻断，未把静态API可达性当作浏览器正常流程已复现；F-50注入是独立根因，本项即使参数化合法ctid也存在。
- 检查到 PG UPDATE/INSERT RETURNING 后仅用行数构造 ResultCount，返回行数据如何进入后续编辑刷新仍需进一步核对；生成列STORED仅设置insertReadOnly、客户端where/只读属性信任及0行冲突语义也未全部闭环。
- 基线32255e1c，本轮仅更新审查文档，无源码/测试/配置/迁移修改，无SQL、构建、服务或浏览器操作，全仓审查继续。

### 数据编辑零行冲突与回读结果

- 核对 PG RETURNING→ResultCount→Reload.success→保存DTO以及前端刷新消费，新增F-199：旧ctid未命中的UPDATE仍报告保存成功。明确F-51对页面加载的现有阻断，不把静态保存API链当成浏览器复现。
- 对照 MySQL继承的Reload.reload与saveData回读后的状态检查，新增F-200：写入和回读状态混淆，回读失败仍success=true。修复方案必须保留已提交写入事实，不能要求重放DML来恢复显示。
- PG返回行内容确实被转换为空行集合，但服务会标refresh=true，前端关闭执行报告后有整页刷新路径；因此没有单独将其报告为“永远无法获得新ctid”。当前取数转换阻断归F-51，额外整页刷新成本/与分页条件变化的契约留待后续核查。
- 基线32255e1c，本轮仅新增F-199～F-200及台账；源码/配置/迁移/测试不改，未运行SQL、构建、浏览器或服务，全仓继续。

### 数据编辑 NULL/DEFAULT 与 PG 默认行

- 对照新增/修改行构造、右键设置NULL、ChangeRowFO和通用INSERT，新增F-201：显式NULL被有默认值条件转换成DEFAULT；保留未提供/NULL/默认值模式是协议要求，不是仅修文案。
- 核对PG identity只读跳过、空列拼接与RETURNING，新增F-202：全自动生成列的默认行使用MySQL式空括号语法，PG执行失败。明确MySQL允许此语法，不能混用结论。
- 两项均记录F-51对正常页面加载的阻断，以及独立生成/保存API的可达范围；未执行数据库/浏览器。生成列更新只读标记、数值/布尔值编码与脱敏后编辑仍待查。
- 基线32255e1c，仅更新审查文档，无源码/配置/测试/迁移修改，无构建或服务操作，全仓审查继续。

### 数据编辑值编码与可信列定义

- 追踪ExecuteSqlFO/DataEditorColumnVO、服务端重建元数据、双方言数值值构造、QueryRequest及worker执行，新增F-203：普通数字值按原始SQL表达式拼接，额外引用未解析授权。单条标量子查询即可说明边界，不依赖多语句驱动开关；没有实施利用或读取敏感数据。
- 新增F-204：MySQL字符串仅转义单引号，反斜杠在默认模式下改变实际值；限定SQL模式，与HTTP trim根因区分。正确使用PreparedStatement需要绑定参数，不能只看执行对象类名。
- 已读PG的boolean/特殊类型分支，它们部分会引用并cast，不把所有类型都报成原样表达式；数组特例、生成列只读标记和客户端可改where元数据仍需后续核对。F-51对普通页面加载的阻断继续显式保留。
- 基线32255e1c，本轮新增F-203～F-204，仅维护审查文档，无源码/配置/测试/迁移修改，无SQL/接口/浏览器/构建/服务操作，全仓继续。

### 数据编辑敏感原文路径与展示值写回边界

- 从数据查询目标路径追到原文权限查询、mapper前缀匹配及worker值处理，新增F-205：敏感原文判断漏表名，表级授权无法命中。区别于越权泄露，这是合法权限无法落实；保留F-51当前页面返回阻断。
- 已检查 ResultSetValue.mask/complete/moreSize、EditorConvertUtils转换、LuckySheet whereKey/复制行/编辑开关：展示值会作为候选定位和新值，moreSize只画截断提示，mask字段没有出现在当前编辑DTO；但ResultSet实际转换在F-51无条件抛错，不能把修复后的假设流程写成现有浏览器数据损坏复现。该风险必须成为F-51恢复时的联动验收项。
- 后续验证应覆盖掩码主键/UK、无键表定位、截断键、复制含掩码/截断字段的行、用户完整替换字段与未编辑字段区别；避免以展示掩码/前缀充当原始数据，同时不能为编辑方便无授权回传原文。
- 基线32255e1c，仅新增F-205及台账，无源码/配置/迁移/测试修改，无真实数据/权限/SQL/浏览器操作，全仓审查继续。

### SQL审计历史与账号生命周期

- 本轮检索工作台历史/收藏/脚本入口，未定位到独立收藏保存服务，不能凭命名未命中就断言功能完全不存在；转到已确认的SqlAuditController→SqlAuditServiceImpl→mapper及SqlLog.vue历史查询路径。
- 新增F-206：SQL审计归属依赖当前用户表，子账号物理删除后，查询/count和保留期删除都失去该uid。写入虽冻结userName却未冻结租户owner，notifyUser没有历史归属补偿；区分记录仍在库但不可查询与实际删除。
- 已确认SQL审计page/count共用租户条件、按时间+id稳定排序，非凭请求uid即可跨租户；操作审计另按owner_uid过滤。AuditChainColumnTest中的分页断言实际测操作审计mapper，不当作SQL审计账号删除覆盖证据。
- 待查：SYSTEM操作者审计的租户归属、PENDING/ERROR无endTime记录的保留处理、SQL审计分页参数边界和前端请求乱序、历史/收藏的其他潜在实现入口。基线32255e1c，仅更新审查文档，无账号/数据库/接口/构建/服务操作，全仓继续。

### SQL审计SYSTEM归属与准备/失效生命周期

- 补充F-206：沿SYSTEM自动推进→V2GroupDispatch legacy launcher→job.uid→prepareAudit证实，合成操作者没有独立租户归属，page/count及保留删除不能通过当前账号表命中。查明正常UID为16位数字，getUserByUid无SYSTEM映射；不能以加入全局SYSTEM条件修复，否则破坏租户隔离。
- 新增F-207：START清空end_time，注册改ERROR不补生命周期时间，保留删除仅比较end_time。限定为原RUNNING且没有有效后续重试的记录，已有结束时间的WAIT_CONFIRM不一概纳入；与F-99终态补报丢失、F-206账号归属分别记录。
- 新增F-208：定时线程无外层事务逐条提交准备审计，包写入/附件注册失败后只终结任务/工单；已提交审计仍PENDING，worker未接到任务不能补报。后续显式重试可能推进，因此不将该问题描述为所有重试均永久失效。
- 已检查初始建表与ACK迁移的end_time/primary_uid变化、保留任务异常隔离、AuditRetentionTest的mock范围，以及打包失败与job/task删除路径。分页接口仍需继续核对负数pageSize/offset溢出等边界及真实前端调用；未新增未经闭环的分页发现。
- 基线32255e1c，本轮扩展F-206、新增F-207～F-208；仅维护两份审查文档，未改源码/配置/迁移/测试，未运行构建、SQL、任务、浏览器或服务。全仓功能审查仍未完成。

### SQL审计分页契约与页面异步一致性

- 完整检查SqlLog页面逻辑、HTTP服务映射/取消机制、queryAll入参、分页服务及mapper；新增F-209：翻页/操作人切换可以并发，旧响应无版本检查覆盖当前列表和总数，并可提前结束loading。未因通用层存在CancelToken就误判为已防乱序。
- 新增F-210：@Valid没有对应字段约束，pageData缺失可空指针、负pageSize进入LIMIT、int offset乘法可溢出；明确此为异常API入参边界，不是常规控件翻页必然失败，也不将绑定参数误报SQL注入。
- 确认页面请求包含时间/来源/状态/数据源条件，mapper page/count共用条件并以时间+id排序；来源/状态/数据源需点击查询，不将此交互差异直接当作失效。数据源已删除时ObjectCacheDao可返回null，服务已有null分支，VO保留dsDesc，未报告整页必然崩溃。
- DmConvertUtils.convertToSqlAuditVO在endTime非空时直接读取operateTime，潜在空值需先证明合法生产链可达；已检查worker START/END缓存及批次事务顺序，尚未证明正常路径可产生该组合，暂不编号。筛选类型切换后的已提交条件展示、PENDING筛选入口、保留设置加载竞争仍待进一步评估，不以仅见缺少分支即判定重大故障。
- 本轮新增F-209～F-210并维护台账；基线32255e1c，业务源码/配置/迁移/测试未改，未运行构建、SQL、API、浏览器或服务。全仓审查持续，非最终验收通过。

### 审计配置保存与操作审计导出文件隔离

- 阅读RdpUserConfigController、完整UserConfigServiceImpl及RootUserConfig保留配置定义：保存按会话puid、有写配置权限并走服务事务；读取方法为RefAnyOnes，配置返回的秘密遮罩/secretEcho及消费者通知一致性仍需追查。发现写入仅识别已定义key并trim，未按valueRange做通用校验，但SQL保留消费端有默认/夹限，不直接将所有非法配置推断成无界清理。配置链审查尚未完成。
- 转查RdpOpAuditController.export→exportAuditLog→ResultFileWriter/底层流→转换器→HTTP下载/finally，新增F-211：非空exportId进入路径，允许越界写入/清理；只记录受服务进程权限和固定后缀约束的实际影响，没有实施文件操作或推断RCE。
- 新增F-212：即使无路径字符，相同客户端ID仍共用全局文件，覆盖/读回/清理存在跨请求及条件性跨租户串扰。明确SQL查询按owner_uid隔离不能替代文件隔离；前端随机ID降低正常偶发概率，却不是服务端安全边界。
- 新增F-213：导出1000条分批动态OFFSET没有一致快照，开放时间范围下新增日志可重复旧行，清理已读行可跳过未读行；正常默认日期上界只能排除部分新增，不能证明一致性。
- 已确认export入口覆盖客户端puid/requesterUid，存在独立导出权限，且导出列不包含log_info；未报为匿名导出、客户端随意选择租户或必然输出完整敏感详情。底层流close问题沿用F-45，不重复编号。
- 基线32255e1c，本轮新增F-211～F-213，仅更新审查文档；未改业务源码/测试/配置/迁移，未运行导出、接口、SQL、文件破坏性验证或构建服务。全仓审查仍在进行。

### 配置秘密字段与登录Provider事务副作用

- 新增F-214：认证秘密字段缺少isSecret标记，配置VO直接返回值；结合RefAnyOnes真实角色判定、会话puid及LDAP插件绑定消费，确认普通租户子账号可读取未屏蔽的主账号认证密码。只读取字段定义与代码，未读取任何实际凭据；标记正确的secret字段以及标识类secretEcho没有被误报。
- 新增F-215：配置写入事务内同步通知LoginStarter，LDAP先stop再校验start；非法配置导致数据库回滚但configMap/contextMap已移除，原LDAP登录能力未恢复。以单一LoginStarter内部顺序闭环，不依赖多个notify bean的推测顺序。
- 补正前轮配置校验观察：DmUserConfigNotify确实调用WhiteListService数值范围检查，Basic实现对预定义key验证，非匹配key直接通过；不能将upsertOneConfig未内联校验等同所有key无校验。sqlAuditRetentionDays等具体策略仍需结合各模式消费端判断。
- 已读LoginStarter/ApprovalStarter完整实现、ConfigServiceImpl插件配置读取、LDAP start/stop及ConfigHelper；审批Provider启动失败被捕获、秘密值进入UpsertUserConfigLO后审计净化效果、AD/OIDC等Provider的独立生命周期待后续核查。未把LDAP证据泛化为所有登录方式必然中断。
- 基线32255e1c，本轮新增F-214～F-215，仅更新审查文档，无源码/配置/测试/迁移修改，无凭据读取、配置API、登录、SQL、构建或服务操作。全仓审查尚未完成。

### 配置变更审计与历史内容净化

- 完整读取AuditSanitizeUtils与UpsertUserConfigLO，追踪配置保存→审计对象→应用日志/数据库→详情净化/翻译→前端展示及复制；新增F-216：configName作为值的配置结构无法被只检查JSON键名的净化逻辑识别，当前漏标secret的认证配置会把新旧值同时写到应用日志与审计。未来补齐F-214标记也不能保护已存此结构的历史记录。
- 新增F-217：历史含秘密内容若被截断为不可解析JSON，净化和翻译异常分支均返回原文，页面也展示/复制原文。严格限定历史数据前提，没有读取实际日志证明当前部署存在明文；已先净化的内容不会因截断凭空泄露原值。
- 阅读AuditDetailQueryTest的敏感键遮罩、跨租户拒绝、嵌套列表及损坏内容测试；确认现有测试显式要求损坏JSON原样返回，且没有配置名/新旧值结构以及秘密+截断的组合验证。没有执行或修改测试。
- 确认详情按owner_uid检查，导出列排除log_info，不将这些问题扩大为跨租户查询或操作审计导出完整详情。addOperationAudit异常与调用方业务提交的一致性、非配置业务的审计对象净化以及审批Provider故障恢复仍待后续检查。
- 基线32255e1c，本轮新增F-216～F-217并更新台账；仅审查文档有编辑，未读取真实凭据/日志/数据库，未运行接口、测试、构建、登录或服务。全仓审查继续。

### LDAP/AD传输、空密码与连接生命周期

- 完整读取BaseLoginProviderSpi、BaseCtx及双方言Provider关键实现，确认BaseCtx缓存的是配置/环境而非打开的DirContext；搜索、DN解析各自创建连接并在finally关闭，不能凭contextMap名称误报共享连接串扰。eqFilter已转义反斜杠、星号、括号与NUL，不报告普通账号过滤器注入。
- 新增F-218：LDAP/AD及AD NetBIOS路由均固定ldap://+simple，未实现LDAPS/StartTLS；服务绑定和用户绑定均使用该环境。区分平台前端SM2与目录链路加密，限定无外部安全隧道的风险。
- 新增F-219：provider密码认证未拒绝解密后空字符串，服务账号搜索用户后以InitialDirContext构造成功判定认证；在允许未认证绑定的目录上可误认用户第一因素。明确平台账号状态及MFA仍有后续约束，不泛化为所有AD部署或MFA均被绕过。
- 已追到LoginFO、Sm2Utils、DmHomeController.login、LoginServiceImpl的local/provider分支和loginDone。LDAP外部UID未赋值但实际绑定有后续匹配路径，尚未据此判bug；账号映射稳定性、两次查询间目录变更和认证失败限流继续待查。
- 连接仅设置read.timeout，未设置connect.timeout；暂记独立建立连接超时验证缺口，尚未核对平台外层限流/线程边界，不直接报告无界线程创建。AD配置失败移除旧态与F-215同根因，可在后续补充验收范围，不重复编号。
- 基线32255e1c，本轮新增F-218～F-219，仅维护审查文档，无源码/配置/迁移/测试修改，无目录连接、抓包、登录请求或构建服务操作。全仓审查仍在进行。

### LDAP身份绑定连续性与重复发现纠正

- 交叉核对早期认证检查：F-218重复F-71，F-219重复F-70。问题清单已将两项明确标为合并引用，不再计作独立缺陷；保留详细复核证据，避免既有引用失效。上一节的“新增”是当轮记录行为，不应作为净新增缺陷统计。
- 新增F-220：LDAP.mapUser没有外部稳定ID，登录服务退回bindAccount匹配；目录同名重建时可能继承尚有效的平台旧身份及权限。完整追到VO/DO映射、初次落库、已有绑定分支和mapper；AD使用objectGUID，不泛化为双方插件均缺少稳定ID。
- 检查LoginServiceImpl首次注册与已有用户分支：已绑定用户只更新accessToken并检查平台禁用/锁定、MFA，插件返回的角色不自动覆盖旧平台角色；这里作为同名继承的影响证据，不单独将角色不自动同步认定为bug，因为平台可能允许独立管理角色。
- 阅读MfaChallengeServiceImpl，确认challenge有有效期、尝试计数CAS与删除消费；loginMfaValid消费后账号状态重查是否充分仍需结合JWT请求校验和管理员变更流程继续追踪，不仅因缺少同名check调用就报禁用绕过。外部认证失败限流及首次注册并发唯一性也尚未闭环。
- 基线32255e1c，本轮去重两项并新增F-220，仅编辑审查文档；未改业务源码/配置/测试/迁移，未读取凭据或执行登录、目录操作、SQL、构建及服务。全仓审查继续。

### MFA挑战与账号撤销状态一致性

- 新增F-221：第一因素成功挑战不带认证版本，MFA完成后直接按当前用户生成JWT；已确认管理员loginLocked更新不会撤销挑战、validMFA不检查锁定、JwtManager也不拦loginLocked，形成锁定后仍能完成新登录的路径。主账号AK轮换后旧挑战能签出包含新AK的令牌，为同一缺少挑战版本约束的另一场景。
- 对照保留安全边界：JwtManager对disable有实时拒绝，删除用户与无效MFA也有检查，不能将loginMfaValid没调用checkAccountStatus直接扩大为禁用/删除账号均可访问。挑战有效期120秒，acquireAttempt和deleteForConsume带到期/次数条件，只允许一次成功消费；本项不是挑战无限有效或并发重复消费。
- 已检查LoginMFAServiceImpl的有效密钥验证、确认/重置/关闭、账号字段变化失效流程，以及JwtServiceImpl的当前AK claim和resetUserAkSk行为。MFA设置失效时loginDone发普通JWT的恢复设计、TOTP跨挑战复用及逐用户尝试上限仍待后续审查；不以同一验证码可重复出现的表象直接判定全部验证机制缺失。
- 基线32255e1c，本轮只新增F-221及覆盖台账；未改业务源码、配置、迁移或测试，未生成/读取真实凭据，未执行登录、锁定、轮换、接口、SQL、构建或服务。全仓审查仍未完成。

### MFA设置生成与确认的并发一致性

- 新增F-222：确认读取并验证密钥A后，并发生成可覆盖为B，最终仅按id改ACTIVE使B未经对应确认即生效；重置分支则可能用旧A覆盖并清除新B。完整核对service事务、普通查询、无条件更新、FO和页面生成/确认协议，不把事务注解等同串行化。
- 排除时间戳误报：历史建表gmt_modified有ON UPDATE CURRENT_TIMESTAMP，新的密钥更新会刷新设置期限依据，不能仅因mapper没有SET时间字段就认定所有重置立即过期。
- 已读MFA控制器全部入口及初始化/重置/关闭/失效服务；操作按当前UID，没有任意目标用户参数。关闭及重置无需旧因素验证是明确页面交互，仍需结合安全要求和恢复威胁模型进一步评估，不混为本轮已证实的并发状态缺陷。
- 失效恢复中loginDone签普通JWT，页面只引导用户去安全设置；其是否与明确恢复权限要求冲突还需核对规划文档及全局限制。本轮不把产品设计疑问直接记为无条件认证绕过。初次并发初始化的唯一性、旧设置确认状态约束、TOTP尝试/重放边界仍待查。
- 基线32255e1c，本轮仅新增F-222和覆盖记录；未改业务源码/配置/迁移/测试，未生成或读取真实密钥、未运行浏览器/接口/SQL/并发测试或构建服务。全仓审查仍未完成。

### MFA首次初始化唯一性与重复配置影响

- 新增F-223：首次初始化无用户行锁，MFA表uid/user_id只有普通索引，两个请求可同时查空后插入；queryByUid的单对象返回契约无法处理重复行。核对原始建表、表重命名、账号类型字段迁移及相关源码，未发现后续添加唯一约束。结论基于仓库升级路径，未检查真实数据库是否存在部署自加约束。
- 沿重复行影响追到确认/关闭/重新生成、queryLoginUser以及listSubAccounts(String, ListSubAccountsFO)的fillMfaInfo；只有包含异常用户的列表受该问题影响，不泛化为所有租户或所有列表。首次生成尚未开启use_mfa，因此不称密码认证入口必然失败，明确登录后用户信息加载风险。
- 与F-222分开：本项是同一用户多行破坏单行模型；F-222是在单行内验证与更新版本不一致。修确认CAS不能替代数据库唯一约束，用LIMIT1也不能安全修复重复密钥。
- 确认入口对INACTIVE/INVALID/ACTIVE状态转换仍需进一步核对，与资料变更失效、未完成reset密钥保留和通用gmt_modified有效期的联动尚未全部闭环，本轮未据此新增未经确认的状态发现。
- 基线32255e1c，本轮仅更新问题清单和台账，新增F-223；未改业务源码/配置/迁移/测试，未运行SQL、生成密钥、操作MFA或启动服务/构建。全仓审查继续。

### MFA失效与过期待重置设置的顺序恢复

- 新增F-224：资料变更仅置INVALID，旧密钥和reset密钥保留；confirm不核对预期状态，设置期限又复用gmt_modified，因此失效/重新初始化会使旧设置重新进入可确认窗口。分别记录旧生效密钥直接恢复、旧未确认reset超过原期限后复活两条顺序路径，非F-222并发问题。
- 已核对账号/邮箱/手机修改调用、MFA失效文案、页面重新生成设置流程及mapper字段更新。明确当前TOTP仍需有效，不将旧密钥设置复活误写为接受过期验证码；入口仍要求本人会话，不报告匿名改绑。
- 前轮对时间字段的排除结论仍成立：新生成确实更新时间，不会立即过期；本轮发现的是同一个通用更新时间也被其他状态更新刷新，不能承担独立设置期限。正常reset确认会清空reset字段，风险限定为未完成而保留的设置。
- 基线32255e1c，仅新增F-224及台账；未修改业务源码/配置/迁移/测试，未生成密钥、读取真实凭据、变更用户资料、调用接口或运行SQL/构建/服务。全仓审查尚未完成。

### 用户资料与MFA失效的事务边界

- 新增F-225：管理员updateSubAccount没有外层事务，先由独立事务提交MFA失效，再保存用户资料；后一步失败会留下资料未改而MFA已INVALID的状态。追到loginDone的失效恢复分支，明确失败操作可能改变后续认证要求，非仅页面显示差异。
- 对照本人updateUserPhone/updateUserEmail均有REQUIRED外层事务，不能因共享失效服务就一并报告先提交问题。嵌套REQUIRED抛错被外层catch转换成返回对象时的rollback-only响应语义仍需另行验证，未将其说成成功提交部分数据。
- 已读取带密码的联系方式修改入口：WithPwd分支未调用MFA关联字段失效检查，与普通修改分支不同，后续需核对是否仍有前端入口以及服务端保留契约；现有LDAP再次验密缺陷归F-72，不重复编号。邮箱唯一性检查仅查主账号，与管理员按同租户子账号检查不同，仍待追到实际登录/找回消费者确认影响。
- 基线32255e1c，本轮仅新增F-225及审查台账；未修改业务源码/配置/迁移/测试，未执行数据库、接口、登录、资料修改、构建或服务操作。全仓审查尚未完成。

### 个人邮箱保存与登录身份寻址

- 新增F-226：个人邮箱最终保存只查PRIMARY_ACCOUNT，忽略同租户子账号；按email登录却全局LIMIT1，重复值导致验密对象与失败计数归属错误。核对普通/WithPwd保存、mapper、AuthDal查找顺序、LoginService验密和失败计数，未把此缺陷直接扩大成免密接管或邮件找回绕过。
- 读取UserCenter后补充明确边界：页面先执行checkProfileDuplicate，后端预检实际按子账号parentId查重，因此正常顺序页面操作能拦重复；主要风险是最终API缺乏同样规则及预检后的并发窗口。不能忽略已有前端保护，也不能认为预检替代原子写入约束。
- 创建/管理员保存采取租户内联系方式唯一，而本地邮箱/手机号登录全局选择，跨租户合法重复的完整影响还需结合多主账号创建能力继续确认。找回密码服务对子账号按account定位，控制器验证契约尚待查，本轮不新增未闭环的找回发现。
- 基线32255e1c，本轮新增F-226，只维护审查文档；未修改业务源码/配置/迁移/测试，未执行联系方式变更、登录、锁定、SQL、接口、构建或服务。全仓审查继续。

### 管理员密码重置目标与权限对象

- 新增F-227：PRIMARY_ACCOUNT邮箱模式在controller按phone解析并鉴权，service却按email另查实际更新目标；合法邮箱模式不填phone会在入口失败。多主账号时存在对象错位安全风险，但尚未证明当前产品正常多主账号创建入口，因此只按已确认接口缺陷定P2并明确条件风险，不报告既成跨租户接管。
- 核实resetPasswd有RDP_USER_MANAGE权限，不是匿名找回入口；ResetPasswdFO无验证码字段，不能凭EMAIL_VERIFY_CODE枚举名称就当成验证码流程。RdpVerifyServiceImpl.checkVerifyCode为空但本轮检索无调用，不将未使用的占位方法单独报告成可达绕过。
- 对照resetSubAccountPwd另一个入口会验证操作者密码及目标范围，并有操作审计；本轮未将管理重置免验证码直接当缺陷。updatePasswdById会更新last_date_update_pwd，排除所有重置不刷新密码日期的猜测；改密JWT撤销问题沿用F-11。
- RdpVerifyServiceImpl清理线程未保存句柄且stop为空，属于待接入生命周期核对项；其他用户资料/认证功能与全仓其余模块仍需继续，不把本小节当全量身份审查完成。
- 基线32255e1c，仅新增F-227及覆盖台账，无源码/配置/迁移/测试修改，未调用重置/验证码/登录接口、未读取凭据或运行SQL/构建/服务。

### 子账号编辑改密与密码期限

- 新增F-228：当前编辑页面可提交新密码，服务却仅setPassword+通用updateById，不同步lastDateUpdatePwd；登录和用户信息消费旧日期，过期账号即使管理员改密成功仍无法以新密码登录。对照独立updatePasswdById同时刷新日期，不将问题泛化到全部改密入口。
- 已核对实体字段、建表追加日期列及后续引用，未发现自动填充/数据库ON UPDATE补偿；普通gmt_modified的自动更新不能代替密码专用日期。明确有效期关闭、日期原为空等不触发同样现象的边界。
- queryLoginUser对所有子账号计算本地密码剩余时间，是否会误影响外部SSO登录还需追到首次本地登录日期来源及前端登录信息请求；本轮只记录已闭环的编辑改密路径。用户实体整行更新与并发认证字段覆盖也仍需后续审查。
- 基线32255e1c，仅新增F-228及台账；未改业务源码/配置/迁移/测试，未操作密码、账号、登录、SQL、接口、构建或服务。全仓审查尚未完成。

### 子账号局部编辑与认证字段丢失更新

- 新增F-229：页面局部payload到后端变为完整oldUser实体回写，queryByUid含认证字段、通用updateById无版本保护；已闭环显示名更新覆盖并发自助改密，以及use_mfa=false覆盖刚确认开启MFA两条路径。字段本身无需出现在编辑请求中。
- 明确交错窗口在服务端读取之后、保存之前，不将前端表单打开早本身等同复现；数据源/工单先前丢失更新发现是不同表与功能，本项没有重复计入那些编号。F-228是日期遗漏，F-225是独立事务部分完成，均不是此并发整实体回写根因。
- 已核对DO、Mapper列/映射、BaseMapper继承及自助改密/MFA消费者；未发现实体@Version或专门脏字段更新保护。建议定向更新/一致性版本协议，而非仅包事务。其他用户写入路径的并发计数原子性仍待后续核对。
- 基线32255e1c，仅新增F-229及台账；未修改业务源码/配置/迁移/测试，未执行并发请求、数据库、密码/MFA/权限变更、构建或服务。全仓审查继续。

### 登录失败计数与锁定并发

- 新增F-230：local登录失败计数基于最初用户快照计算，mapper无条件赋值；确认并发失败漏计和迟到失败清除新锁定两条路径。与管理员整实体回写F-229根因不同，无资料编辑也可触发。
- 已核对公开登录控制器直接调用、状态检查、默认5次阈值、成功清零与到期解锁共用mapper；正常串行限制存在，不称无限制或错误密码可登录。真实部署网关限流未读取，不能据仓库缺少限流命中直接推断线上攻击容量。
- 本轮检索console测试未定位到该计数更新的针对性覆盖，但未执行测试或将搜索结果视为全仓无测试证明。操作密码计数是否同样非原子、外部Provider失败策略仍需后续检查。
- 基线32255e1c，仅新增F-230及审查台账；未修改业务源码/配置/迁移/测试，未发送登录或爆破请求、未读取真实凭据、未运行SQL/构建/服务。全仓审查尚未完成。

### 操作密码临时凭证的用途与主体绑定

- 新增F-231：操作密码验证与登录JWT共用签名/issuer和通用验证器，JwtManager只检查操作令牌非null，不检查用途或用户ID；可接受普通登录JWT替代操作验证，其他主体令牌也未被绑定检查拒绝。已追到会话kill、授权修改等真实checkOpPassword入口。
- 保留边界：全局oppassword默认关闭、已开启时仍要求当前用户设置操作密码，登录/角色/资源权限继续适用；不将该额外验证绕过等同匿名执行或全部功能权限提升。Cookie优先于header/parameter，回归需明确输入组合，未进行任何令牌实验。
- 已读操作令牌生成、验证、30分钟时效、Cookie写入和RequestAuth默认值；独立改操作密码后的撤销与操作密码失败限制待后续核对。检索测试未发现直接调用verifyOpToken/genOpPwdToken的覆盖，未运行测试，也不以搜索未命中宣称全仓测试不存在。
- 基线32255e1c，仅新增F-231及台账，无源码/配置/迁移/测试修改；未读取/生成真实JWT、访问凭据、调用验证/kill/授权/SQL接口或运行构建服务。全仓审查继续。

### 操作密码设置与验证传输契约

- 新增F-232：设置/验证mixins直接提交输入值，controller却解密；设置FO在解密前强制8～32字符，使正常SM2密文无法通过。追到home事件注册、HTTP 498/499处理、加密mixin及密码组件，明确是当前恢复入口而非孤立代码。前后端需一起修，不能只增加加密调用。
- 已读resetOpPasswd/opPasswdVerify服务：设置直接更新哈希并签操作令牌，未验证原密码；但当前接口被F-232协议阻断，不能无条件宣称已能通过该入口重设并绕过。该恢复授权设计、旧操作令牌撤销和失败次数限制仍需后续综合评估。
- CCPasswordInput定义value/update:value而验证弹窗使用默认v-model，可能有Vue3契约差异，尚需核对JSX编译配置和其他调用；本轮没有将未闭环的组件行为另编号。
- 基线32255e1c，仅新增F-232及台账；无业务源码/配置/迁移/测试修改，无真实密码/JWT读取、设置、验证、浏览器、接口、SQL或构建服务操作。全仓审查尚未完成。

### SSO认证与本地密码有效期交叉

- 新增F-233：queryLoginUser读取loginType却不用于密码期限分流，所有有密码日期的子账号均可能因本地密码过期被清Cookie；追到外部账号启用本地登录、首次本地验密补日期、关闭allowLocal仍保留日期，以及登录后getUserInfo消费，确认条件可由正常流程形成。
- 明确纯外部账号且日期为空不触发、Cookie清除不等于JWT本体撤销；与F-228漏刷新日期独立。通过LDAP表单登录可直接说明调用链，其他SSO需按各回调进入正常App/getUserInfo路径联动回归，未实际连接IdP。
- 前轮密码设置/验证协议待修问题继续保留；本轮转查身份策略边界，没有将未知测试/运行结果写成已验证通过。
- 基线32255e1c，仅新增F-233及审查台账；未改业务源码/配置/迁移/测试，未读取凭据/Cookie、执行登录、修改认证策略或运行接口/SQL/构建/服务。全仓审查继续。

### 角色改名与名称映射契约

- 完整阅读RdpRoleController/RdpRoleServiceImpl，核对角色mapper、创建/修改页面及LDAP按名称映射消费。新增F-234：改名遗漏同租户查重，数据库也无名称唯一约束，按名映射取第一条造成歧义。明确仅首次外部账号绑定可能采用该角色，已有roleId不会仅因同名自动切换。
- 新增F-235：改名仅改role_name而alias_name留旧值，VO与前端优先使用别名，使列表/编辑停留旧名，下一次权限编辑可把名称改回。与重名根因独立，单角色无并发即可发生。
- 已确认角色修改/删除都有归属及innerTag保护，删除前检查当前引用；并发分配与删除的引用一致性、重复删除时controller的旧role引用、未知权限标签保留及内置角色修复路径仍待后续审查，不称角色模块已全量完成。
- 基线32255e1c，本轮新增F-234～F-235，只更新审查文档；无业务源码/配置/迁移/测试修改，无角色/权限/账号操作、接口/SQL/浏览器/构建或服务运行。全仓审查尚未完成。

### 角色删除引用一致性与重试

- 新增F-236：删除前查使用情况与账号分配存在性检查未共享锁/约束，双方成功可留下悬空role_id；核对用户/角色迁移及普通读取方式，明确创建方有事务不等于引用原子性。追到JwtManager查角色拒绝，限定普通子账号RefRoleSet/RefAnyOnes，不泛化Ignore或maintainer。
- 新增F-237：已不存在角色在service返回成功，controller随后取此前null角色名称，导致幂等重试空指针。前端success才刷新列表，响应丢失/多标签旧列表是正常可达情形；未将删除不存在当作又一次真实删除。
- 已确认正常串行已被账号引用角色和内置角色不能删除，归属检查也存在；问题在并发约束和控制器响应契约，而非完全没有保护。权限标签规范化与角色修复/初始化仍需继续核对。
- 基线32255e1c，仅新增F-236～F-237及台账；未改业务源码/配置/迁移/测试，未创建/删除角色或账号、运行接口/SQL/并发/浏览器/构建/服务。全仓审查继续。

### 角色权限规范化与内置角色初始化复核

- 完整读取DmAuthLabelServiceImpl、AuthHelper、GlobalAuthInfoSpi及RdpConvertUtils的角色标签元数据处理，追踪updateRole与JwtManager.testAuth。已知权限保存时展开include依赖，更新时移除本次未保留的已知角色权限并剔除分类标签；选择项元数据带独立前缀，鉴权按实际权限码匹配，不把前缀元数据当作角色授权。未确认新的普通撤权失效问题。
- updateRole保留未知标签是当前显式兼容行为；需要具体可达的已失效权限消费证据才能认定撤权遗漏，本轮没有将这一行为直接写成新安全缺陷。normalizeRoleAuthLabels对直接Auth输入未限定usedOfRole，仍须追到数据权限消费者才能判断其影响，不能仅凭混入标签就声称数据访问越权。
- 沿全backend搜索找到repairRoleForUser真实调用：SysInitService.runFixTasks创建临时上下文→RdpFixUserRole.init先roleService.init，再逐主账号修复。普通console局部搜索未命中调用不代表死代码。init通过updateInnerRoleByName且WHERE inner_tag=1更新，排除默认启动把同名自定义角色直接覆盖的猜测。
- repairRoleForUser已有内置角色更新分支调用的updateRole带inner_tag=0，单看该分支不会更新内置行；但当前真实调用先init已更新内置标签，因此尚无独立失败结果证据，不编号。定制inner-roles、插件注册失败/初始化重试及增量权限include演进仍需另行核对。
- 阅读SecurityAuthTest的范围说明与入口：其反射testAuth测试使用mock角色服务，不可当作数据库持久化、初始化或撤权全链路验收。未运行测试。
- 基线32255e1c，本轮新增覆盖证据及排除项，未新增确认缺陷，问题编号仍止于F-237。仅更新本审查台账，业务源码/配置/迁移/测试未改，未运行SQL、API、权限变更、安装升级、构建或服务。全仓审查未完成。

### 数据授权有效期与PG对象路径身份

- 确认具体资源checkDsAuth消费DmAuthResDO.isEffective，全局授权查询同时约束start_time/end_time，不能将过期权限清理任务延迟直接等同过期授权继续生效。修改授权实际走删旧插新，不因未使用的updateAuthById动态null字段规则就断言无法清除期限。
- 新增F-238：授权写入与请求路径共用未编码的斜杠拼接，PG不同schema/table分量能碰撞；沿独立saveData到按原始对象分量生成SQL确认权限检查目标与执行对象脱节。与F-165缓存碰撞区分安全影响，保留F-51普通页面取数阻断及API独立可达边界。
- SQL LIKE中授权路径的百分号/下划线虽会扩大候选，checkDsAuth后续仍有Java字面前缀检查，因此未简单将通配符候选匹配报作已证明越权；其他只消费SQL候选的调用点、多个全局授权firstGlobalAuth截取及权限组派生授权的撤销一致性仍待进一步核对。
- 基线32255e1c，本轮新增F-238及台账，仅更新审查文档，无源码/配置/迁移/测试修改；未读取真实数据、创建对象、保存数据、授权/撤权、调用接口或运行SQL/构建/服务。全仓审查继续。

### 个人授权与权限组来源隔离

- 新增F-239：批量GRANT合并同期限现有行时未排除组派生来源，个人标签进入组ledger指向的行，组撤销/更新会顺带删除/覆盖个人授权。核对控制器归属保护和当前批量页面调用，限定合法管理操作下的来源一致性错误。
- 新增F-240：个人全局删除/批量REVOKE在检查PERM_GROUP标记之前直接按全局资源删除全部来源，组配置和ledger未同步。随后仅编辑组资源不会补缺失行；重新ACTIVE有清孤儿并展开逻辑，可恢复，未误报永久不可恢复。
- 已读DmAuthServiceForManageTouchpointTest全部相关保护测试：具体资源的删除/追加/部分及全部撤销覆盖存在，批量GRANT和全局短路没有覆盖；未运行或修改测试。组资源更新通过wrapper显式set时间null，不能按默认NOT_NULL策略误报永久授权无法保存。
- 权限组过期后续期的补展开、成员/资源/停用并发、多个全局授权的firstGlobalAuth展示裁剪仍待继续核对；F-25成员租户校验已有记录，不重复编号。
- 基线32255e1c，本轮新增F-239～F-240，仅编辑问题清单和台账；未改业务源码/配置/迁移/测试，未授权/撤权、变更组成员、访问接口/数据库或运行测试/构建/服务。全仓审查尚未完成。

### 权限组续期与资源撤销对象归属

- 新增F-241：正常过期清理删除派生authRes但保留ledger，组资源续期仅更新存在行，不重建缺失；新成员可正常获权而原成员仍缺失。重新ACTIVE确有清孤儿/补展开能力，已保留此恢复边界；不是F-240的个人撤权误删前提。
- 新增F-242：revokeResources只鉴权fo.groupId，实际按独立groupResourceIds删除其他组资源及派生授权，没有resource.groupId一致性检查。核对Controller、FO、服务、mapper和现有测试，记录混合批次必须整体拒绝的验收要求，未执行越界请求。
- 原有过期测试只测试重新启用清孤儿，成员/资源为空，不能替代续期→实际权限恢复验证；资源撤销测试只断言ID删除，没有所属组校验。仅阅读这些测试，未运行或修改。
- 清理器初始延迟120分钟、之后每10分钟运行，异常已有catch；过期授权读取时即拒绝，不把初始延迟当权限延寿。清理器stop为空的生命周期问题以及组状态/成员/资源并发仍待后续核查。
- 基线32255e1c，本轮新增F-241～F-242，只编辑审查文档；无业务源码/配置/迁移/测试修改，无授权、撤权、续期、组成员、接口、SQL、浏览器、构建或服务操作。全仓审查继续。

### 权限组停用与在途展开竞争

- 新增F-243：addMembers先普通读ACTIVE，停用事务可先清理并提交INACTIVE，添加请求再按旧状态插入派生授权。选择已有资源但无成员的组说明最小交错，排除现有授权DELETE锁及重复ledger唯一键对该场景的干扰。
- 核对schema的成员/资源/ledger唯一键只能防重复组合，并不约束组状态；checkDsAuth与全局授权查询只消费派生行/期限，没有运行时组状态兜底。永久派生行不会被到期清理自动撤销，重新停用可恢复，界定安全影响与恢复范围。
- 现有disableGroup_revokesAllExpansions及enableGroup_reExpandsAllMembers测试基于固定mock列表验证串行行为，未覆盖读ACTIVE→停用提交→晚到展开；未执行或新增测试。成员删除、组删除以及同时添加成员/资源的交错仍待后续核对，不以一个并发发现代表全部生命周期已审完。
- 基线32255e1c，本轮新增F-243及台账；仅维护审查文档，未修改源码/配置/迁移/测试，未操作权限组/账号/数据库或运行API/SQL/并发/浏览器/构建/服务。全仓审查尚未完成。

### 权限组组合展开与删除审计

- 扩展F-243：成员/资源两个事务互相看不到未提交记录时，最终两者存在而展开缺失；重复添加成员或编辑资源不补空ledger，重新ACTIVE可恢复。另确认在途添加读完组/资源后，组先删除提交，再添加会遗留孤儿派生授权；明确范围DELETE锁释放后仍可插入的时序，不假设未提交写能任意穿越数据库锁。两项作为同一生命周期并发根因扩展，不新增重复编号。
- 新增F-244：删除组事务提交后，controller审计通过已删除组ID再次取名而空指针。异常位于logOperation catch之外，导致首次正常删除也报错且无本次删除审计；页面仅success刷新。区分F-237角色重复删除，后者正常首次有旧名快照。
- 修正并发结论的表述范围：组删除服务可提交并留下晚到授权，但HTTP响应另受F-244阻断，因此不说该场景两请求都成功返回。既有单元测试只覆盖service与固定集合，不能证明controller审计或跨事务完整性。
- 基线32255e1c，本轮扩展F-243并新增F-244，只维护审查文档；无源码/配置/迁移/测试修改，无实际授权/删除/审计/账号操作，无SQL/API/浏览器/测试/构建/服务运行。全仓审查继续。

### 多来源全局授权与具体资源有效权限展示

- 新增F-245：具体资源权限查询存在任意全局授权即返回首条，实际鉴权却按全部全局来源并继续检查具体资源。通过权限组独立展开可合法形成多条全局授权，且全局QUERY+表DML是无需多条全局记录的另一反例。已追到管理员authDm与个人Permission页面的权限树消费，限定为显示/解释不完整，不推断必然自动扩权。
- resId=0分支返回所有有效全局授权、无全局时具体授权会过滤isEffective，保留这些现有保护。DmAuthServiceForBiz.listDsAuth同样使用firstGlobalAuth，但其所有消费者尚未追完，不将列表问题随意泛化为所有对象浏览被阻断。
- checkBrowseResPath仅过滤标签，未过滤时间；目前定位到availableDataSource使用，并存在前置listResByUser及执行端独立授权，因此还需核对实际可用状态影响，不直接声称过期对象授权可执行SQL。F-10无对象SQL的独立权限遗漏继续沿用旧编号。
- 基线32255e1c，本轮新增F-245及覆盖台账，仅编辑审查文档；未修改源码/配置/迁移/测试，未进行权限配置、接口调用、SQL、浏览器、测试、构建或服务操作。全仓审查尚未完成。

### 浏览授权候选匹配与详情时效

- 完整读取DmResAuthServiceImpl，追踪getAllowBrowseInfo及checkBrowseAuth的实际消费者；新增F-246：LIKE元字符候选未作字面路径复核，schema/库名下划线可放行另一对象列表/详情。明确checkDsAuth执行链另有字面校验，不将元数据越权扩大为已证实的行数据/DML越权。
- 新增F-247：rdbObjectDetail只有不检查时效的checkBrowseAuth，未生效/过期未清理具体授权可取得对象结构。修正此前仅定位availableDataSource的局部观察：详情是独立可达消费者，没有listResByUser前置屏障；列表有后续有效期过滤，边界分别记录。
- filterAuthByUser也缺少时间过滤，但本轮未找到实际调用点，未单独报告已实现功能漏洞。availableDataSource的前置资源列表确实检查有效期，但其他有效标签或全局来源可影响其行为，暂不将状态提示差异再拆新编号。
- 基线32255e1c，本轮新增F-246～F-247，仅更新审查文档；未改业务源码/配置/迁移/测试，未读取真实元数据/行数据、创建对象、修改时间/授权或调用接口/SQL/浏览器/测试/构建/服务。全仓审查继续。

### 对象详情与直接列补全的权限边界

- 新增F-248：沿WebSocket身份填充、语言服务角色检查、MySQL/PG补全策略、ConsoleMetaService实时取列与worker读取闭环，确认指定未授权表列补全不检查目标资源权限。对象名补全有cachedObjectNames权限保护，但直接列策略不经过它；限定列名/补全提示，不扩大成行数据查询成功。
- 阅读BrowseController.detailLevels/rdbObjectDetail及BrowseService详情转换；原计划核对表/函数同名的授权身份差异，但尚需确认产品的按名称授权契约、函数重载标识，暂不编号。detailLevels也使用checkBrowseAuth，F-247时效修复应覆盖其相关路径，不重复新增相同根因。
- MetaService.fetchTableColumns还有SQL血缘等内部消费者，修复必须区分用户补全与可信内部读取，不能未经分析一律按普通用户拒绝系统任务。补全请求已有用户身份覆盖、角色检查及容量控制，不称匿名或任意伪造用户。
- 基线32255e1c，本轮新增F-248及覆盖台账，仅更新审查文档；未改业务源码/配置/迁移/测试，未读取实际列/数据、发送WebSocket或SQL、调用接口、运行浏览器/构建/服务。全仓审查尚未完成。

### 语言服务共享队列与拆分容量控制

- 新增F-249：`SPLIT`与补全/校验共用10线程无界队列，却跳过后两者使用的全局/单用户计数；已登录工作台用户可不受配置并发值约束地积压携带SQL文本的拆分请求，造成共享解析线程饥饿和堆/CPU压力。保留角色、单次文本大小及可能存在容器消息上限，不称匿名或数据库连接耗尽。
- 追到前端500ms拆分防抖、模型版本丢弃旧结果、WebSocket 5秒Promise超时和断连清理；这些都不向服务端传播取消，协议客户端也无需遵守页面节流，因此不能充当服务端容量边界。正常UI下每次编辑仍可能形成超时后继续执行的孤儿请求。
- `ConsoleLanguageTaskExecutor.close`会无限等待正在执行线程终止，解析器若不响应中断可能拖住停机；目前未证明MySQL/PG内置拆分在有限文本下会永久阻塞，暂作为生命周期测试点，不另编号。队列在停止时的未消费请求也没有明确错误回包，但停机期间客户端连接生命周期尚需联合审查。
- 基线32255e1c，本轮新增F-249及台账，仅更新审查文档；无业务源码/配置/迁移/测试修改，未发送WebSocket洪泛、运行压力/并发/浏览器/构建/服务或读取运行指标。全仓审查继续。

### SQL补全标识符、限定作用域与权限诊断

- 新增F-250：对象/列补全把元数据名称直接作为insertText，未按MySQL/PG方言引用；PG quoted混合大小写会折叠到另一个裸标识符。后端及前端又分别按lower/upper label合并，合法大小写不同对象只能保留一个。现有动态测试只比label，资源中声明的insertText/kind/icon没有实际断言。
- 新增F-251：分析器保留了catalog/schema/table，列策略却只传最后一段表名并继续使用当前levels；显式跨库/跨schema引用会读取当前作用域同名表列或空降级。限定名测试缺失，VirtualMetaService支持点分名不等于调用方真的传入。
- 新增F-252：表权限语义校验把受权过滤后的空对象集合和元数据/权限异常都转为空knownTables，再将空解释为不检查；零授权用户引用任意表不会出现不可访问诊断。策略还丢弃catalog/schema并忽略PG quoted大小写。已确认编辑器marker不参与运行按钮门禁，因此限定为提示/预检语义失真，不重复声称执行授权绕过。
- 继续保留现有保护：语言请求身份来自WebSocket属性，入口检查工作台角色和大小限制；语法错误策略优先；对象名补全使用权限过滤的cachedObjectNames；真正SQL执行另有解析、权限和规则链。上述保护不修复补全文本、限定作用域或诊断空状态语义。
- 基线32255e1c，本轮新增F-250～F-252及台账，仅更新审查文档；未改业务源码/配置/迁移/测试，未创建特殊对象、读取元数据、修改权限、发送WebSocket/SQL或运行测试/浏览器/构建/服务。全仓审查尚未完成。

### SQL校验响应代次与语言协议终态

- 新增F-253：校验成功路径最终会检查请求发出时的model/version，但失败状态和Message分支在该检查前直接清空诊断；清空方法重新获取当前model。旧页签或旧版本请求晚到可清掉新页签/新版本marker。限定为诊断显示可靠性，不将Monaco红线等同执行门禁。
- 新增F-254：语言上下文构造与请求反序列化位于服务自身`try/catch`之外；已经解析出requestId的非法levels、类型或插件/数据源异常冒到WebSocket通用catch后只写日志，没有语言响应，前端固定等待5秒超时。区分尚未取得requestId的非法JSON，并将计数恰好释放一次纳入修复约束。
- 对照现有前端复测文档：快速编辑与生命周期场景已要求旧响应不覆盖当前状态，但尚未明确模拟失败/Message响应清空新诊断；后续验收应增加成功/失败交错、跨页签及服务端异常终态断言。未运行浏览器或协议测试。
- 基线32255e1c，本轮新增F-253～F-254及台账，仅编辑审查文档；未修改业务源码/配置/迁移/测试，未发送WebSocket、注入延迟/异常、切换真实页签或运行测试/浏览器/构建/服务。全仓审查继续。

### 会话、锁分析与空间诊断的对象权限和快照一致性

- 新增F-255：三个诊断域仅以角色标签进入，实例列表和详情/kill都只按主账号puid校验租户数据源，不消费当前uid的数据对象授权；自定义角色持有标签后可读取同租户未授权数据源的活动SQL、锁事务、库表容量，并在`DM_SESSION_KILL`路径终止其会话。保留跨租户、操作密码、保护矩阵和数据库账号权限边界，不描述成匿名或任意租户越权。
- 新增F-256：会话与锁页的手动/自动/kill后刷新，以及空间页同目标重复刷新，只比较dsId或dsId+dbName，没有请求代次；同键旧快照晚到可覆盖新状态。跨实例/库已有键检查，问题限定为同目标并发响应乱序。
- 核对现有保护：会话kill会重新查询目标并拒绝平台自身、系统和复制线程，sessionId只接受数字，三个服务均拒绝跨租户及不支持方言；锁与空间使用每语句超时，会话使用整操作超时。上述保护不能替代当前uid对象授权，也不能阻止页面快照倒退。
- 会话`SHOW PROCESSLIST/pg_stat_activity`复查到实际终止之间仍有sessionId复用的理论TOCTOU；MySQL/PG真实复用窗口与产品风险接受尚需环境证明，本轮先列为高危并发测试点，不另编号。诊断器operation-level超时后任务不响应中断的资源泄漏已由F-27覆盖，不重复。
- 基线32255e1c，本轮新增F-255～F-256及台账，仅更新审查文档；未修改业务源码/配置/迁移/测试，未配置角色/数据授权、读取活动SQL/锁/空间数据、终止会话或运行接口/数据库/浏览器/测试/构建/服务。全仓审查继续。

### PostgreSQL诊断SQL结果语义与权限兼容

- 新增F-257：PG活动事务SQL未排除`pg_backend_pid()`；执行该SELECT的诊断JDBC backend自身满足client backend且xact_start非空，因而会被映射成一条活动事务。限定为每次请求期间的伪行，不误报永久事务泄漏。
- 新增F-258：PG库级空间SQL对全部非模板库调用`pg_database_size`，代码和测试误认无需目标库权限；官方契约要求CONNECT或`pg_read_all_stats`，任一隔离库无权限会令单条SQL及整页失败。表级目标连接继续保留严格CONNECT要求。
- 复核MySQL锁分支：版本探针拒绝MariaDB/低于8，performance_schema关闭会显式降级，锁/事务/INNODB STATUS块分别处理错误；deadlock截取测试覆盖完整段、无marker和截断尾部，暂未新增确认缺陷。PG锁等待的多表连接及权限降级仍需真实PG矩阵验收。
- 基线32255e1c，本轮新增F-257～F-258及台账，仅更新审查文档；未改源码/配置/迁移/测试，未连接MySQL/PG、执行诊断SQL、调整CONNECT/统计角色或运行接口/浏览器/测试/构建/服务。全仓审查继续。

### 高风险操作审计的失败语义

- 新增F-259：公共操作审计sink对用户/资源查询、序列化和insert异常统一只记日志，所有调用方都得不到失败信号；会话kill、权限、账号、数据源、治理override、gh-ost等动作可完成并返回成功，却没有可查询审计。区分应用错误日志与合规审计，也不并入独立SQL执行审计链。
- 修复约束已按副作用类型拆分：平台库变更适合事务outbox，外部/数据库不可逆动作需先存意图和唯一操作ID后幂等收尾；简单把异常向上抛会在业务已成功时制造响应不一致。序列化失败也需保留最小结构化审计而非静默丢详情。
- F-237/F-244的删除后资源名读取发生在公共catch之外，会导致接口报错；F-259发生在sink内部并被吞，接口仍成功，两者结果和修复点不同。配置秘密进入审计与日志由F-216/F-217覆盖，不重复计数。
- 基线32255e1c，本轮新增F-259及台账，仅编辑审查文档；未修改业务源码/配置/迁移/测试，未制造审计库故障、调用高风险接口或运行数据库/测试/构建/服务。全仓审查继续。

### 慢SQL前端排序与请求上下文

- 新增F-260：当前页面用Ant Design风格的`change(pagination, filters, sorter)`处理View UI Plus Table，组件实际只发`on-sort-change({column,key,order})`；服务端排序参数和重新查询不会触发。普通`sorter: true`还可能只排序当前页，掩盖跨页全量顺序错误。现有复测需补Network参数与至少两页边界断言。
- 新增F-261：切换数据源只清快捷时间，保留旧列表且不失效在途请求；旧行的SQL/schema与当前新dsId拼成建议请求，列表和建议的迟到响应也可覆盖新上下文。该问题与F-02后端授权遗漏区分，最小场景在同一租户两个合法实例间即可发生。
- 修复验收应采用冻结查询快照、来源dsId与单调请求代次；实例切换立即清理列表/总数/弹窗，只有当前代次可写数据和loading。排序使用View UI Plus真实事件并启用custom远端排序，浏览器回归检查请求参数、跨页结果以及实例/行切换下的响应乱序。
- 基线32255e1c，本轮新增F-260～F-261及台账，仅编辑审查文档；未修改业务源码/配置/迁移/测试，未调用腾讯云DBbrain、发送SQL模板、切换真实实例或运行接口/浏览器/测试/构建/服务。全仓审查继续。

### MySQL/PostgreSQL结果列身份与脱敏

- 新增F-262：SQL血缘层只拒绝大小写完全相同的输出名，`x`/`X`可通过；worker按显示标签而非JDBC位置取值，而当前MySQL与PG驱动都默认以大小写不敏感标签定位列。两个位置会读取同一首列值，再分别按两个来源元数据脱敏，形成敏感值以非敏感列身份输出的条件性绕过，同时破坏结果列正确性。
- 已核对实时ResultSet、结果元数据/缓存写入、分页缓存重新脱敏和前端按columnList组装路径。精确同名通常有分析器拒绝，但大小写差异、驱动规范化及不经过完整血缘的入口仍必须由底层位置身份保证，不能依赖页面或SQL预检兜底。
- 修复验收需把列位置/独立columnId作为全链身份，显示名只用于展示；MySQL/PG真实驱动覆盖大小写、双引号、同名多表列及脱敏权限矩阵，并贯通实时、PAGINATED、导出和长字段。元数据/值/配置位置不一致必须fail closed。
- 基线32255e1c，本轮新增F-262及台账，仅编辑审查文档；只读检查了当前Gradle缓存中的MySQL Connector/J 9.6.0和PostgreSQL JDBC 42.7.10字节码契约，未修改业务代码/依赖、连接数据库、执行SQL、读取数据或运行测试/构建/服务。全仓审查继续。

### Open API同步查询超时与后台执行生命周期

- 排除“正常成功请求遗留查询会话”的初始候选：Open API固定使用auto-commit，查询正常到达worker空闲终态时，`waitResultDown`会关闭worker JDBC session并删除console session行；不能将所有`syncQuery`调用概括为会话泄漏。
- 新增F-263：54秒只约束controller等待本地future，超时和线程中断均不取消异步准备、worker批次或结果轮询。接口允许多语句且每条Statement可各自执行30秒，HTTP已返回timeout后，队列中后续DML仍可启动并auto-commit；调用方没有operation ID、幂等键或结果恢复，重试可能重复已提交前序写入并与旧批次并发。
- 继续保留F-37的独立异常终态：后台自然结束通常会清session，但结果轮询异常会静默丢任务；F-263不把该组合写成每次超时必然泄漏。修复需同时定义请求级deadline、取消/关闭、结果未知、持久operation状态和写请求幂等，或明确把该接口收窄为只读。
- 已继续读取QueryApi、转换默认值、ConsoleQueryService准备/轮询/关闭、QueryTaskExecutor、SessionAgent、worker idle与Statement timeout链；未发送HTTP、断连、等待超时、执行SQL或运行测试。基线32255e1c，仅更新两份审查文档，全仓审查继续。

### Open API多语句结果聚合契约

- 新增F-264：接口明确允许分号分隔多条SQL，但响应VO只有一份resultId/列定义/脚本/计数和一个rows数组；每个新meta覆盖单值字段，所有ResultSet行却持续追加。`SELECT 1 AS a; SELECT 2 AS b`静态可确定会得到最后列`b`配两组混合行，且行本身没有resultId/queryId可供调用方恢复边界。
- 同时确认普通成功终态会关闭auto-commit session，不把F-264误写成资源泄漏；问题是批次/语句/结果集三层身份在Open API聚合时被压扁。update-count与错误当前也主要进入本地化消息，后续还需单独核对顶层成功/失败契约。
- 修复应返回结构化statements/results/resultSets层级，贯通queryId/resultId、列、行、updateCount、错误和缓存引用；若产品暂不支持多结果，则服务端和文档都应明确只接受单语句。MySQL/PG需覆盖不同列数/类型、混合DML和分页缓存。
- 基线32255e1c，本轮新增F-264及台账，仅编辑审查文档；未修改业务代码、执行多语句、连接数据库或运行接口/MCP/测试/构建/服务。全仓审查继续。

### Open API查询业务终态与MCP错误映射

- 新增F-265：语法/权限/规则/队列/建连/数据库执行失败均沿控制台协议发送Error消息后普通Done；Open API只因收到Done就无条件返回`code="1"`成功信封，响应VO没有稳定批次失败字段。自动化按公共信封判定会把未执行或失败误认为成功，多语句部分失败与F-264叠加。
- 文档只把超时、转换异常和非法queryType列为`code="0"`，未声明必须解析本地化`msgList.entities.level`。规则需确认应建模为`NEEDS_CONFIRMATION`，不能把所有消息简单当失败，也不能继续靠文案猜终态。
- MCP当前另有F-89签名阻断；即使修复签名，适配器仍把Open API原始JSON包装成普通text content，没有解析业务code或输出`isError`，F-265的机器误判会延伸到工具调用。修复需统一结构化批次/逐语句状态与MCP错误映射。
- 基线32255e1c，本轮新增F-265及台账，仅更新审查文档；未修改业务源码/协议、发送失败SQL/MCP请求、连接数据库或运行测试/构建/服务。全仓审查继续。

### Worker退役、RSocket身份与配置RPC信任边界

- 新增F-266：结果清理器虽加载全部`dm_exec_file`，但永久跳过非CONNECTED WSN；Worker删除只删Worker/告警行，新Worker使用新随机WSN。普通断线重连可恢复清理，不作为缺陷；永久删除后旧元数据和可能仍在卷上的脱敏前结果缓存才会失去回收通道并退出容量预算。
- 新增F-267：Worker可自行指定反射RPC方法名调用`ConfigRService.fetchDsConfig(dsId)`；该接口没有连接主体参数或owner/cluster校验，直接返回已解密数据库密码。结论限定为持有有效Worker连接凭据并知道/猜中dsId，不称匿名接口；同Provider的SSH/系统设置面纳入后续统一收敛和回归矩阵。
- 新增F-268：握手分别验证合法AK/SK和WSN存在，却不比较两者owner。目标离线或Console重启map为空时，其他租户Worker可注册为受害WSN；注册通知会立即按受害WSN暂停/重置作业并把运行审计置ERROR，DB仍CONNECTED窗口还会把Console下行任务路由到冒名连接。多数上行Provider有owner复核，故不扩大为可伪造所有心跳/上报。
- 新增F-269：前置认证通过后的register/notify/数据库异常会进入`ConnSetupProcessor` catch，并把含AK/SK的原始setup JSON完整写日志。非法密码通常止于更早的SocketAcceptor，记录为条件性后置失败泄漏；修复需禁止记录原始认证payload并核查异常/告警sink。
- 继续保留既有F-85（合法Worker对他人作业上报未绑定）与本轮F-268的区别：F-85发生在已认证上报对象，F-268发生在连接主体建立前且会替换WSN路由/触发注册通知。F-09清理线程不停止也不并入F-266。
- 基线32255e1c，本轮新增F-266～F-269及覆盖台账，仅更新两份审查文档；未修改业务源码/配置/迁移/测试，未删除Worker/文件、读取任何配置或日志、建立伪造RSocket连接、变更作业状态或运行接口/数据库/测试/构建/服务。全仓审查仍在进行中。

### RSocket连接代次与公共分派过载终态

- 新增F-270：认证检查与注册分离且只看数据库CONNECTED+当前map快照；DISCONNECTED下双连接可同时通过并互相覆盖。每个连接关闭都只按WSN无条件remove和写DISCONNECTED，旧连接会删掉仍存活的新连接路由。另确认map.put后notify失败时数据库回滚不回滚内存，且onClose回调尚未安装，可留下无清理句柄的映射。
- 新增F-271：公共RPC池为10～100线程、单元素队列和AbortPolicy；饱和拒绝发生在异步结果回传之前。Console/Worker发送端用无error handler的subscribe忽略即时错误，仍等待已登记Future 60秒，明确拒绝被放大为控制面阻塞并延迟到统一超时。
- 修复方向要求连接主体携带服务端epoch，注册/注销使用条件替换/删除，失败显式补偿；RPC同步接受与异步业务终态需统一requestId和恰好一次Future清理，过载快速返回稳定错误并对心跳/取消等控制面隔离容量。不能只增加线程数或缩短60秒掩盖状态不一致。
- 基线32255e1c，本轮继续新增F-270～F-271；仍只更新两份审查文档，未修改业务代码、建立并发连接、注入notify失败、压满RPC线程池、等待超时或运行测试/构建/服务。全仓审查继续。

### RSocket服务停止与上下文重建

- 新增F-272：Console对RSocket bind结果不保留任何可关闭句柄，stop只调用日志listener；公共Dispatcher线程池和未完成Future也无关闭入口。停止后旧监听/线程/Bean引用可继续存活。API注册表又是静态map且不清理，同JVM第二个上下文扫描会直接因重复方法注册失败。
- 结论限定于Spring上下文关闭、模块热重载、测试复用和进程内重建；完整JVM退出可由OS回收，不把它误写成每次容器重启都永久占端口。验收必须用同JVM两轮启动、真实端口重绑、线程/Future/旧Bean引用检查证明修复，而非只看stop日志。
- 基线32255e1c，本轮新增F-272及台账；只更新审查文档，未启动/停止RSocket、占用端口、刷新ApplicationContext或运行测试/构建/服务。全仓审查仍未完成。

### External审批命令主体授权

- 新增F-273：文档把Open API治理命令描述为服务账号能力，但认证层只解析普通平台账号的AK/SK并设置uid/puid，服务实现没有账号类型、审批角色、外部服务主体或审批人绑定校验。同租户普通账号即可对External工单调用approve/reject/cancel，并在WAIT_CONFIRM后调用execute；flow/round守卫只约束流程一致性，不提供主体授权。
- 与既有问题区分：F-79是签名未绑定URL，F-80是禁用账号仍可通过AK/SK认证；本项在签名正确、账号有效、租户正确的前提下仍成立，核心是命令能力没有按主体收敛。现有External测试覆盖状态和流程守卫，不覆盖普通账号/专用服务账号权限矩阵。
- 修复需先明确服务主体与最小命令权限，再把认证主体绑定到外部流程/工单审批策略；请求体`approver`只能作为展示元数据，不能作为授权依据。验收必须确认普通同租户账号不能改变审批/执行状态。
- 基线32255e1c，本轮新增F-273及覆盖台账；仅更新两份审查文档，未调用Open API、审批或执行任何工单，未修改业务源码、配置、迁移或测试。全仓审查继续。

### 工单详情自动刷新与旧响应

- 新增F-274：工单详情自动刷新、手动刷新及操作后刷新共用`getTicketDetail`，没有请求代次或取消；A慢/B快时旧自动响应会覆盖新状态，并继续触发旧上下文的SQL、任务、groupList和发布摘要加载。`loading`只保护非auto请求，不能阻止自动与手动重叠。
- `TD-REPEAT-01`已经把旧响应不得回退终态写成前端复测标准，但源码没有实现该门禁；这与会话/锁/空间页的F-256、慢SQL实例切换的F-261分别属于不同页面和状态键。后续修复应统一校验主详情及所有嵌套投影的epoch，并覆盖组件卸载和异常解析终态。
- 基线32255e1c，本轮新增F-274及覆盖台账；只更新审查文档，未运行浏览器、注入网络延迟、操作工单或修改业务源码/测试。全仓审查继续。


### 数据源新增归属与集群绑定

- 新增F-275：数据源新增入口用Root UID校验clusterId，而集群创建/所有权检查使用当前puid，造成集群绑定命名空间与Root资源容器模型不一致。该问题不把Root持有数据源本身单独判为错误；需先明确Root容器是否允许绑定租户集群，再确认当前校验是否错误拒绝或造成后续生命周期分裂。
- 该问题影响新增数据源主路径，MySQL/PostgreSQL及其他需Worker集群的数据源都应覆盖；连接测试和更新路径使用puid，不能证明新增路径正确。验收需按明确的容器协议核对clusterId绑定、列表、权限、创建者授权、Worker配置下发、更新和删除，不只看接口返回或单一uid字段。
- 基线32255e1c，本轮新增F-275及覆盖台账；仅更新审查文档，未创建数据源/集群、连接数据库或运行前端/后端测试。全仓审查继续。

### 数据源列表旧响应与筛选上下文

- 新增F-276：数据源列表搜索、刷新、分页和修改后重载共用`getDataSourceList`，无请求epoch或取消；旧筛选响应可以覆盖当前列表，并让删除/编辑等行操作基于错误集合。
- 这与工单详情F-274、慢SQL实例上下文F-261分别属于不同页面；修复与验收需覆盖筛选、分页、删除/改名/改密以及组件离开后的迟到响应。
- 基线32255e1c，本轮新增F-276及覆盖台账；仅更新审查文档，未运行浏览器、注入网络延迟、修改数据源或运行测试。全仓审查继续。


### Faker启动与异步任务建档顺序

- 新增F-277：Faker执行先创建并START工具会话，后写入/激活异步任务；任务建档、事件派发或激活失败时，已启动写入会话可能没有可恢复任务句柄。
- 该问题与F-59～F-63的批次事务、事件守恒和模板执行问题不同，根因是启动副作用早于持久任务意图。修复和验收应覆盖任务失败补偿、operation ID、会话关闭、重试幂等以及MySQL/PostgreSQL FULL/INCREMENT模式。
- 基线32255e1c，本轮新增F-277及覆盖台账；仅更新审查文档，未启动Faker、写入数据库或注入任务/Worker故障。全仓审查继续。

### Open API数据源管理授权

- 当时记录 F-278：数据源 Open API 管理端点只用 `puid` 做资源 owner 校验，未校验当前签名 `uid` 的管理权限。后续已按当前 Root 持有的新数据源可达性降为 P2 条件性，详见 F-278 修正与 F-512；不能将此旧摘要解释为普通子账号现可删除当前新增数据源。
- 该问题与External工单主体授权F-273不同，影响对象是数据源配置、凭证和生命周期；回归必须覆盖主账号、子账号、服务账号及READ/MANAGE权限矩阵，不能只验证 `ownDataSource` 跨租户隔离。
- 基线32255e1c，本轮新增F-278及覆盖台账；仅更新审查文档，未调用Open API、修改数据源、读取凭证或运行测试/构建/服务。全仓审查继续。

### 通用异步任务依赖、建档与激活

- 新增F-279：`dm_exec_async_task`迁移使用`depend_on_biz_id/depend_on_biz_type`，但`queryDepends`查询`biz_depend_on_id/biz_depend_on_type`；顺序子任务完成后的BLOCK→WAIT_START唤醒路径会失败，后继任务可能永久停留BLOCK。
- 新增F-280：`submitTask`通过同类`this.storeTask`调用声明事务方法，Spring自调用绕过代理，多子任务插入失败可留下半组任务；与F-277的Faker外部会话先启动不同。
- 新增F-281：建档提交后逐条激活不检查影响行数，事件又早于激活状态发送；中途DAO/定时回调失败时可出现部分WAIT_START、部分INIT及事件/数据库分裂。
- 新增F-282～F-283：Faker tailLog正数分页存在边界重叠且每次把完整文件载入内存；响应还返回Worker绝对日志路径与主机IP。前者是读取资源/分页契约，后者是面向用户的信息暴露，均不同于F-132会话终态误报。
- 基线32255e1c，本轮新增F-279～F-283及覆盖台账；仅更新审查文档，未运行SQL、任务、Faker、Open API、测试、构建或服务。全仓审查继续。

### 前端路由与后端权限契约

- 新增F-284：`/datasource/add`前端路由按`RDP_DS_READ`放行，但数据源绑定信息、保存、编辑和连接测试接口分别要求数据源MANAGE权限；READ-only用户可进入不可完成的页面并触发必然失败的管理请求。
- 新增F-285：CICD flow详情/配置路由未声明`DM_CICD_FLOW_READ/MANAGE`，`flowDetail.vue`的`flowReadOnly`只看DELETE/ARCHIVE而不看当前账号权限；READ-only用户仍可看到管理操作并尝试调用后端MANAGE接口。
- 两项均是前端守卫/状态契约缺陷，不替代后端授权检查；修复验收必须同时保留服务端拒绝和前端不发起越权请求。
- 基线32255e1c，本轮新增F-284～F-285及覆盖台账；仅更新审查文档，未运行浏览器、前端构建、CICD或数据源接口。全仓审查继续。

### Faker配置输入边界

- 新增F-286：Faker后端未对表`total`、嵌套`columnConfigs`及增删改比例做完整级联和范围校验；比例全零可转换为空操作比，生产线程随后反复异常；FULL的零/负目标还会污染进度/终态。
- 该问题与F-61超额写入、F-59事务错误、F-132会话消失终态误报不同，修复必须在创建Worker会话/异步任务前拒绝非法配置。
- 基线32255e1c，本轮新增F-286及覆盖台账；仅更新审查文档，未提交非法配置或运行Faker。全仓审查继续。

### Faker轮询与日志异常收敛

- 新增F-287：Faker状态RPC返回空结果时，`FakerAsyncTask`直接解引用并让通用Future失败，但没有可靠关闭工具会话；日志读取失败在附件尚未初始化/损坏时又可能被回退路径的空指针覆盖。
- 该问题与F-132会话消失误报完成、F-277启动顺序、F-282分页读取和F-283路径暴露分别属于状态异常收敛、启动补偿、日志分页/资源和响应信息边界。
- 基线32255e1c，本轮新增F-287及覆盖台账；仅更新审查文档，未断开Worker、运行Faker或注入状态/日志故障。全仓审查继续。

### Release GHOST补偿尾流程

- F-288 已于 2026-10-20 修正：完整调用方实际包含 redriveStalledReleaseChains 与 aggregateReleaseCompletion，撤回“没有链推进/聚合”的 P1 判断；仅保留补偿可提交时未补语句终态事件的 P2 条件性缺口。
- 当前补偿写入还被 F-335 的外层 stmt 行锁与内层 REQUIRES_NEW 冲突阻断，不宣称正常路径已成功修复状态；与 F-134 的 ABORTED 误判分别跟踪。回归需同时确认事务收敛、终态事件和已有后继推进至多一次。
- 基线32255e1c，本轮新增F-288及覆盖台账；仅更新审查文档，未运行发布任务或故障注入。全仓审查继续。

### SSH配置与Worker资源访问

- 新增F-289：SSH配置端点只按`DM_SSH_CHANNEL_READ/WRITE`角色授权，服务和mapper不按当前用户/主账号/集群归属过滤；详情、修改、删除、测试和known-host探测可触达其他集群/租户配置及其密码、私钥、代理凭据，并产生Worker SSH副作用。
- 既有F-91/F-92/F-93/F-94/F-95分别覆盖测试参数覆盖、自动known-host信任、认证类型切换、远程私钥URL读取和临时文件清理；F-289记录的是SSH配置资源本身缺少owner/cluster授权，不能由这些路径问题替代。
- 基线32255e1c，本轮新增F-289及覆盖台账；仅更新审查文档，未调用SSH接口、读取凭据或连接Worker。全仓审查继续。

### SCM自定义地址与出站令牌

- 新增F-290：GitLab自定义服务地址只做URL格式校验，不限制目标域名/IP/端口/重定向；Provider会把用户保存的访问令牌放入`PRIVATE-TOKEN`并向该地址请求仓库、版本、分支和目录。可形成条件性SSRF与令牌外发。
- 该问题与F-21的CICD完成回调SSRF不同，影响路径是SCM管理/测试和SCM Token；回归需覆盖私网、loopback、metadata、DNS重绑定和重定向，不得只验证GitLab正常请求。
- 基线32255e1c，本轮新增F-290及覆盖台账；仅更新审查文档，未调用SCM、发送外部请求或读取真实Token。全仓审查继续。

### Kubernetes部署清单与默认秘密

- 新增F-291：`package/docker/k8s-cluster.yml`硬编码MySQL root密码、Console DB密码和应用JWT秘密；清单可直接apply，未通过Secret/ExternalSecret注入，也没有默认值阻断。
- 该问题影响部署供应链和多环境秘密隔离，当前不证明生产已使用默认值；验收需扫描源清单、渲染产物和镜像层，并验证秘密缺失/轮换行为。
- 基线32255e1c，本轮新增F-291及覆盖台账；仅更新审查文档，未应用Kubernetes清单或连接集群。全仓审查继续。

### SSH配置资源授权与Worker副作用

- 新增F-289：SSH配置的读写、详情、删除、测试连接和known-host探测只检查角色，不校验当前用户对配置所属集群/租户的归属；mapper也只按ID/clusterId查询，配置包含加密存储的密码、私钥和代理凭据。
- 该问题影响跨集群/跨租户的秘密读取、配置修改/删除及Worker SSH连接副作用，与F-278的数据源Open API账号边界不同。回归必须验证服务层owner/cluster授权、Worker请求不越界和失败不泄露秘密。
- 基线32255e1c，本轮新增F-289及覆盖台账；仅更新审查文档，未调用SSH接口、读取凭据或连接Worker。全仓审查继续。

### SCM 归档下载链一致性（GitLab / Gitee / GitHub）

- 已核对 `GitlabArchiveService.downloadToLocal()`：`validateDownloadRequest()` 强制 40–64 位十六进制 commit SHA，`resolveArchiveOutput()` 用 `root.resolve(relative).normalize()` 加 `startsWith(root)` 防 zip-slip，`shouldSkipArchiveEntry()` 对 `entry.isUnixSymlink()` 直接拒绝，并有 MAX_FILES=10000、MAX_EXTRACTED_BYTES=2GiB、MAX_SQL_BYTES=50MiB、压缩流 1GiB 双重上限（`contentLength()` 与逐块累计）和 watchdog 中断；失败路径 `FileUtils.deleteQuietly` 清理 saveToLocal、archive 与 tempDir。**该路径未发现缺陷**，与 `plus-provider-gitee` 的 `ZipUtils.unZip()` 防护等级一致。
- Gitee `GiteeDevopsScmProviderSpi.downloadToLocal()` 同样有压缩流上限、watchdog、异常清理与不可变 commit SHA 校验，未发现新增问题。
- 新增 F-294：`plus-provider-github` 整个 SPI 是桩实现（硬编码仓库列表且忽略 accessToken、空分支、恒通过的路径校验、`downloadToLocal` 只 `System.out.println`、`readEvent` 抛裸 `UnsupportedOperationException`），但 `GithubPlugin` 中 `addService` 被注释，`DmScmServiceImpl.init()` 按 SPI 是否存在过滤类型，故当前不可达。按纪律记为 P3 潜在缺陷并给出误启用后的完整降级链与"空下载不得解释为无变更"的通用加固建议。
- 基线 32255e1c，本轮新增 F-294 及覆盖台账；仅更新审查文档，未安装插件、未启用 SPI 注册、未运行 CICD flow 或外部 SCM 请求。全仓审查继续。

### 初始化控制器出站连接与 SQL 拼接

- 新增 F-292：`/init/testDb` 与 `/init/previewScripts` 以请求体提供的 JDBC URL 建连，`SysInitService.java:616` 与 `DmFlywayInit.buildFlyway(jdbcUrl,...)` 保留原始查询参数，模块内无 URL 前缀白名单与驱动参数黑名单；构成 SSRF/内网探测（`testDb` 还回传库存在性、字符集与驱动异常原文）以及恶意 MySQL 服务端可重新开启 `allowLoadLocalInfile`/`autoDeserialize` 等客户端特性的条件性风险。内置驱动为 Connector/J 8.4.0，默认关闭但可被 URL 显式打开。
- 新增 F-293：`updateAdminUser()` 把 `getDatabaseName(jdbcUrl)` 的结果直接拼进 `table_schema='...'` 字面量，而同模块其余 information_schema 查询与紧邻的 `dm_auth_user` 查询均正确使用 PreparedStatement，属单点遗漏；可利用性依赖 F-67 的授权边界，但根因独立。
- 与既有条目的边界：F-67 记录初始化控制器的注册与授权边界，F-68 记录 `defaultConfig` 回传运行时密码与 JWT secret，F-69 记录 properties 写入的编码/换行边界；F-292/F-293 分别记录出站连接目标与驱动参数失控、以及库名拼接注入，四者需分别修复，不可互相替代。
- 本轮同时复核 `InitDBStatusDetector.detectDBStatus()`：其 jdbcUrl 来自配置文件而非请求体，不属于 F-292 的攻击面。
- 基线 32255e1c，本轮新增 F-292/F-293 及覆盖台账；仅更新审查文档，未调用初始化接口、未建立数据库连接、未部署假 MySQL 服务端、未修改任何账号。全仓审查继续。
### 迁移脚本幂等性与错误码忽略策略

- 新增 F-295：`AbstractUpgradeJavaMigration.safeExecute()` 以整条语句为粒度忽略 1050/1054/1060/1061/1062/1072/1091/1146，而 MySQL 8.0 原子 DDL 下多子句 `ALTER TABLE` 任一子句失败只返回一个错误码；混合状态库中一个已应用/已不存在的子句会导致同语句其余子句全部被静默跳过，Flyway 仍记 SUCCESS 且永不重跑。
- 受影响脚本共 5 个：`V202606150001__dm_ssh_config`（`dm_ds` 单条 ALTER 含 18 个 DROP COLUMN 加 1 个 DROP INDEX，另两条含 9 与 7 个以上 DROP COLUMN，均经 `afterMigrate` 的 `safeExecute` 循环执行）、`V202608060002__complete_consolidated_upgrade`（`dm_change_flow`/`dm_change` 的 ADD COLUMN 与 ADD KEY 混在一条语句）、`V202605130001__worker_liveness_unify`（第二条 ADD KEY 依赖第一条新增列，1060 后级联触发 1054 并被同样吞掉）、`V202605070017__init_saas_v2`、`V202606050001__dm_auth_user_account`（username/email/phone 的 MODIFY COLUMN 字符集收敛）。
- 已确认这是遗漏而非设计：`V202610130003__audit_chain_columns` 把 9 个子句拆成 9 条语句，`V202610090001` 每个 ADD COLUMN 独立，且 `V202608060002` 与 `V202606050001` 自身在 DROP 部分就使用逐条写法，同一文件内两种风格并存。
- 与既有条目边界：F-23 是 1062 使 `V202610130004` 唯一索引未创建的单个实例，需升级前 census 与升级后索引校验；F-295 是语句粒度忽略乘多子句 ALTER 的组合缺陷，需拆分语句、收紧忽略码并在 `doUpgradeAndValidate()` 后补结构断言。两者分别修复，不互相替代。
- 附带记录：`safeExecute` 用 `System.out.println` 输出被跳过的完整 SQL，绕过 `@Slf4j` 且把迁移语句原文写入 stdout，跳过事件无结构化审计。
- 历史 migration 不可改写，因此修复须通过新增补齐/校验 migration 或升级后断言完成；本轮未修改任何脚本。
- 基线 32255e1c，本轮新增 F-295 及覆盖台账；仅更新审查文档，未连接数据库、未执行 migration、未运行构建或测试。全仓审查继续。

### DAO 层 MyBatis 语句系统性扫描（阶段 8 租户条件与写语句范围）

- 扫描范围与方法：解析 `cgdm-dao` 全部 67 个 mapper XML 的 607 条语句，展开 `<include refid>` 后统计租户列（`owner_uid`/`primary_uid`/`puid`/`root_uid`）与 WHERE 形态；候选方法再在 `backend/`（含 `src/test`）以固定字符串检索调用点确认可达性。脚本仅写入 `/tmp`，未入仓。
- 新增 F-296：5 个零调用 mapper 方法未清理，其中 `DmDsTagMapper.updateForDesktop` 是全仓 607 条语句中**唯一**一条无 WHERE 的 UPDATE/DELETE，且引用了全仓不存在建表语句的 `data_source_tag`（同 mapper 其余语句均用 `dm_ds_tag`）；另有 `queryByConditionJoinUrlAuth`（完全无租户谓词）、`queryByUidJoinUrlAuth`（仅 uid）、`DmExecSqlAuditMapper.queryByCondition`（无 puid 参数且 uid 可选）、`DmDsMapper.queryCurrentDsTypes`（无 WHERE/无 DISTINCT 全表扫描）。当前均不可达，按纪律记为 P2 死代码遗留而非可利用越权。
- 判定标准来自仓库自身先例：`DmMonOpAuditMapper.xml:105-106` 注释记录了上一轮已按"指向旧表名 + 全仓零调用"删除 `clearData`，本项是同一轮清理的未覆盖残留。
- 已验证为干净的负结果（重要，避免后续重复排查）：
  - **无 WHERE 全表写**：UPDATE/DELETE 中仅 1 条，即上述死方法。
  - **WHERE 条件全部可选的动态写语句**：UPDATE/DELETE 中 **0 条**。该扫描器经对照验证有效——同一规则在 SELECT 上命中 12 条（`DmMonOpAuditMapper` 5 条、`DmSshConfigMapper.queryList`、`DmDsMapper.listByCondition`、`DmExecSqlAuditMapper.queryByCondition`、`DmApprovalMapper` 3 条工单列表、`DmMonAlertEventLogMapper.queryPageAlertEventLogs`），说明 UPDATE/DELETE 的 0 是真阴性而非规则失效。
  - 上述 12 条 SELECT 中，`DmSshConfigMapper.queryList` 已由 F-289 覆盖、`DmMonAlertEventLogMapper` 已由 F-01 覆盖、`DmExecSqlAuditMapper.queryByCondition` 由本轮 F-296 覆盖；`DmMonOpAuditMapper` 的在用语句经 `operationAuditCondition` 片段强制携带 `owner_uid = ?`，并有 `AuditChainColumnTest` 断言保护，属正确形态。
- 新增 F-297（验证缺口已排除）：`cgdm-dao` 有 255 个多参且缺 `@Param` 的 mapper 方法，XML 按名称引用参数；根工程 `backend/build.gradle:1-8` 的 `subprojects` 块已全局注入 `-parameters`，并以 `javap -v -p` 在已编译 `DmExecSqlAuditMapper.class` 上确认 `MethodParameters` 属性存在（`javap -p` 列 11 个声明方法、`javap -v` 中该属性出现 12 处），故命名参数解析可用，**不构成缺陷**。显式记录以免后续误判为 P1 运行期故障。
- 审查纪律纠正：本轮首次排查时以被 `head` 截断的 grep 结果推断"全仓未开启 -parameters"，属证据不足导致的错误结论，已由根 build.gradle 与 javap 复核纠正；后续判定编译器/构建期标志必须同时检查根工程 `subprojects/allprojects` 与 `buildSrc` 约定插件，且不得把截断输出当作"无匹配"。
- 基线 32255e1c，本轮新增 F-296/F-297 及覆盖台账；仅更新审查文档，未执行 SQL、未连接数据库、未运行构建或测试、未修改任何业务源码。全仓审查继续。

### 发布冻结（frozen plan）完整性门禁与回滚材料生成（阶段 5）

- 已核对 ADR-013 frozen-plan 完整性门禁 `ProdReleaseServiceImpl.passPlanGate()`：四种组合（无 pin 无 manifest 放行、无 pin 有 manifest 判漂移、有 pin 空 manifest 判漂移、pin 与重算一致放行）全部 fail-closed，且明确不咨询任何 override 服务（与可被治理豁免的 schema gate 区分）；漂移时写 stmt FAILED 并追加 `RELEASE_PLAN_DRIFT` 事件。
- 行序假设经双重验证成立：`ReleasePlanHashUtils.hash()` 内部按 `segIdx` 排序后再拼接，`DmProdReleaseStmtSegmentMapper.queryByReleaseStmtId` 也带 `ORDER BY seg_idx`；`segIdx` 在 DO 中是原生 `int`、建表为 `NOT NULL` 且有 `uk_rstmt_seg (release_stmt_id, seg_idx)` 唯一键，故 `Comparator.comparingInt` 无拆箱 NPE 风险、同 stmt 内不会出现重复序号。hash 字段刻意排除 `status`（执行期可变），属正确取舍。**该门禁未发现缺陷。**
- 新增 F-298（P1 确认）：`RollbackSqlGenerator` 作为回滚能力的实际生成器接在 `GovTicketV2ServiceImpl:341/1453/3240` 与 `ApprovalControlServiceImpl:1156` 的真实写入路径上，但其文本级解析存在六项缺陷——分钟精度时间戳且未纳入语句序号导致同表多语句备份表名冲突（第二条 CREATE TABLE 必然 1050 失败）、`extractTableName` 固定顺序加非锚定 `find()` 导致从字面量误提取错表、`P_WHERE` 取首个 WHERE 导致子查询前置时生成非法 SQL、`P_JOIN` 不含逗号语法导致 MySQL 多表 UPDATE 漏判、`splitStatements` 未覆盖 `#` 注释与 `/* */` 块注释与反斜杠转义与 PG 美元引用、备份标识符长度未校验（MySQL 64 上限，后缀占 17 字符）。全部以正常文本加肯定性 note 返回，并把 `BACKUP_TEMPLATE` 写入 `RecoveryTypeInferrer` 的逐语句分类，属静默失效。
- 验证缺口：`RollbackSqlGeneratorTest` 29 个用例覆盖正常路径与方言形态，质量较好，但上述六项均无用例；`multiStatement_generatesPerStatementSegments` 使用 t1/t2/t3 三张不同表恰好绕过表名冲突，`delete_multiTableJoin_degradesToFullTableBackup` 使用 JOIN 关键字恰好绕过逗号语法漏判。
- 基线 32255e1c，本轮新增 F-298 及覆盖台账；仅更新审查文档，未运行测试、未连接数据库、未执行任何生成的回滚 SQL、未修改业务源码。全仓审查继续。

### DML 分批 checkpoint 续跑与终态标记一致性（阶段 5）

- 已核对 `DmlBatchAsyncTask.executeTask` 的完整控制流：step 1 取消/暂停（`:155-177`）→ step 2 重启窗口崩溃恢复（`:179-190`）→ step 3 单批 tick（`:192-203`）→ 七个 `TickOutcome` 分派（`:205-281`）。逐分支核对第三实参（`unresolvedIntent`）的取值，与 sweep 侧三处终态做对照。
- 已核对 intent 生命周期与"提交-记账窗口"的物理边界：intent 在批次语句执行前落盘（`:415-426`），done 写入清除（`:546-561`），SAFE_FAILED 显式清 intent（`:222`），UNKNOWN_FAILED 刻意保留 intent（`:230-241`）。窗口崩溃形态定义为 `intent != null && retryPending != TRUE`，`isUnresolvedIntent`（`TicketSegmentService:983-987`）与 step 2 条件字面一致。
- 新增 F-299（P2 条件性）：取消分支 `:162-164` 只传 `skipVerdictPending(cfg)`，漏掉窗口崩溃判定，而 sweep 侧 `:903` 与 `:938-939` 一律用完整析取 `isUnresolvedIntent(cp) || isSkipVerdictPending(cfg)`。这违反 `isUnresolvedSummary` javadoc 自述的"三处终态都冻结标记"契约。触发需进程崩溃叠加毫秒级竞态（`stop()` 已拒 WAIT_START，`:154-160`；future 未启动时被取消则走 sweep 正确补偿），但一旦触发即绕过 `retryGroup` 的人工裁决守卫（`:357`），配合 `extractDmlBatchDoneCheckpoint` 只继承 cursor、剥离 intent 的设计（`:374,401`）造成非幂等 UPDATE 静默双写。段终态由 CAS 推进后 sweep 无法再纠正（`:900-902`），无补偿路径。
- 新增 F-300（P3 死代码）：`TickResult.exhausted`（`:298`）全仓零调用，`case RETRY_EXHAUSTED`（`:243-251`）不可达。真实重试耗尽在 `:524` 抛 `TickFailure(false, ...)` → `toResult()`（`:317-319`）→ SAFE_FAILED，语义正确。重试上界为编译期常量 `maxBatchRetries`（`DmlBatchEffectiveParams:33,53`），**不存在无限重试**。死分支内硬编码 `false` 是后续误改的陷阱。
- 新增 F-301（P3 可观测性）：暂停分支同样排在 step 2 之前且不写终态，而 sweep 对 PAUSE 无条件视为健康（`:922-924`），使窗口崩溃批次能以 PAUSE 无限期静默滞留、不触发 `registerDmlUnresolvedAlert`。恢复与停止两条出口均最终一致（分别经 step 2 与 sweep `:899-911`），故只是可观测性缺口而非正确性缺陷。
- 已排除（负结果）：`ensureEstimatedRows`（`:919-923`）经核实为纯内存赋值、不做 COUNT，因此不构成"取消竞态窗口被放大到秒级"的依据——本轮据此把上一轮暂定的 P1 下调为 P2，并把窗口宽度如实记为毫秒级。`cancelTask` 对 INIT/BLOCK/PAUSE 直接改 DB 为 CANCEL 而不进 executeTask（`AsyncTaskServiceImpl:376-406`），这些路径均由 sweep 用正确析取补偿，不构成缺陷。`retryTask`（`:409-417`）把 CANCEL/FAILURE 改回 WAIT_START 重派发，但不置 `interrupted`，故 step 2 会正常命中并写 UNRESOLVED，绕过守卫的担忧不成立。
- 框架侧状态机已核对：`AsyncTask.interrupted` 是纯内存 `AtomicReference`（`:44,50-56,73-77`），只有 `cancelSchedule` 在任务存在于本机 `scheduleTaskMap` 时才置位（`AsyncTaskServiceImpl:326-347`）；console 启动时 `resetAsyncTaskStatus` 把本机 RUNNING 改为 WAIT_START 重派发、`resetCancelingAsyncTaskStatus` 把 CANCELING 直接落 CANCEL、`resetPausingAsyncTaskStatus` 把 PAUSING 落 PAUSE（`:71-74` + `DmExecAsyncTaskMapper.xml:55-89`）。CANCELING 落终态而不重派发，正是 F-299 无法通过"崩溃前已点停止"触发的原因。
- 基线 32255e1c，本轮新增 F-299/F-300/F-301 及本覆盖段；仅更新审查文档，未运行构建或测试、未连接任何数据库、未触发任何真实取消/暂停/重放、未修改业务源码。阶段 5 剩余：预检→执行全链其余 gate 点与巡检。下一目标为 gh-ost 无锁变更执行链（`GhostAsyncTask` / `GhostServiceImpl` / `GhostGroupCompletionService`，已知 F-134、F-288，缺陷密度最高）。全仓审查继续。

### gh-ost 无锁变更执行链：追踪任务、终止入口与两侧补偿扫描（阶段 5）

- 已核对 `GhostAsyncTask.executeTask`（266 行）的完整判定顺序，这是本轮的关键结构事实：`hasSession`（`:68`）→ 会话丢失三分支（FAILED / 链式绑定判 unknown-FAILED / standalone 乐观 COMPLETE，`:70-90`）→ `tailStatusForTask`（`:93`）→ `isToolTerminal`（`:96-113`）→ `isInterrupted`（`:115-138`）→ `delayTask(1s)`（`:147`）。**工具终态判定先于中断判定**，因此只要轮询能读到 COMPLETED/FAILED/ABORTED，回写就是正确的；`:107` 的 `success = STATUS_COMPLETED.equals(status)` 使 ABORTED 落 FAILED，工单侧不存在"终止被判成功"。
- 已核对 `writeBackTerminal`（`:166-192`）的绑定互斥分派：ticketId+groupId → `onGhostTerminal`；仅 releaseStmtId → `onReleaseGhostTerminal`；两者皆空跳过；两者皆有 warn 跳过。分派本身正确。
- 已核对 `GhostGroupCompletionService.onGhostTerminal`（`:81,106-146`）：先 `selectByIdForUpdate` 取工单行锁、工单已终态即返回，再按 `execSegments` 是否存在分派段形态（段 CAS 由 `completeGhostSegmentUnderLock` 负责，CAS 跳过则**不再驱动聚合尾**，first-writer 独占）或非段形态（组 EXECUTING 的字符串 CAS），最后统一做 all-groups 聚合（anyFailed → failExecution / all SUCCESS → completeExecution）。
- 已排除（负结果）exec_status 枚举错配导致工单永久悬挂的猜测：全仓 console main 源码中 `EXEC_STATUS_*` 字面量只有 PENDING / EXECUTING / SUCCESS / FAILED 四个，`allTerminal` 判定用 SUCCESS|FAILED 已覆盖全部终态，不存在 SKIP/CANCEL 之类被判为非终态的第五值。
- 已排除（负结果）"finishTask 抢跑导致工单段被判成功"的猜测：`TicketSegmentService.probeGhostSegmentUnderLock`（`:1049-1070`）对**任何**终态任务状态一律 `failSegmentUnderLock("ghost completion writeback lost")`，不按 COMPLETE 推断成功，是 fail-closed 的；与 `probeDmlBatchSegmentUnderLock` 会把 COMPLETE 补成 SUCCESS 的语义刻意不同。工单侧因此不存在该类误判。
- 新增 F-302（P1 条件性）：`GhostServiceImpl.stop` 的确定性主回写守卫只认工单绑定（`:1020`），发布绑定形态无任何主回写，而 `GhostAsyncTask` 的 `isInterrupted` 分支按设计也不回写（`:115-138`），于是发布形态的用户终止只剩两个竞态出口，兜底的 `ReleaseSegmentService:660-666` 又会把 COMPLETE 推断为段成功并推进发布链。这使 F-134 的触发**不再需要**"回调抛异常"这一前置条件，其实测概率高于台账原描述。可达性已核实：`/ghost/stop`、`/ghost/close` 只有 `DM_GHOST_EXEC` + 租户校验（`:1476-1483`），无形态守卫；`/ghost/tasks`（`:1165-1172`）与 dock（`:655` showInDock）都会列出发布绑定任务；`cancelRelease` 只能做执行前取消（`ProdReleaseServiceImpl:1049-1090`），无替代终止入口。
- 新增 F-303（P3 审计缺口）：`/ghost/close` 可关闭链式绑定的在飞迁移会话且完全不入审计（控制器自述 "housekeeping, not in the R10 audit set"），与 `/ghost/stop` 的 HIGH 级审计待遇不一致。数据正确性经核实不受影响——`hasSession` 分支先于 `isInterrupted`，链式绑定形态会命中 R3 的 unknown→FAILED 回写，或经 f.cancel 落 CANCEL 后由两侧扫描判 FAILED，两条路径都 fail-closed，故只按可追溯性缺口定级。
- 两侧补偿扫描的语义不一致已定性并交叉引用：工单侧 `TicketSegmentService:1057-1061`（终态一律 FAILED，fail-closed）vs 发布侧 `ReleaseSegmentService:660-671`（COMPLETE→成功、FAILURE/CANCEL→失败）。后者自称 mirror 工单侧实现，实际多出一条成功推断分支，是 F-134 与 F-302 的共同根因；建议一并改为 fail-closed，除非能读到独立的工具终态证据。
- 阶段 5 gh-ost 子链剩余未覆盖：`GhostResumeProbe`（190 行）、`GhostAlterStmtChecker`（134 行）、`GhostServiceImpl` 的 precheck/路由与 oldTable drop（1590 行中约 1000 行未逐行核对）、插件侧 `GhostExecutor`/`GhostTools`/`GhostProgressParser`（约 1100 行）与影子表 cut-over 时序。F-135/F-136/F-137/F-138 已覆盖其中恢复证据、日志放大、容量泄漏与状态回写覆盖四项，后续以 cut-over 与 oldTable 生命周期为优先。
- 基线 32255e1c，本轮新增 F-302/F-303 及本覆盖段；仅更新审查文档，未运行构建或测试、未连接 sidecar 或数据库、未启动任何真实 gh-ost 迁移、未修改业务源码。全仓审查继续。

### gh-ost 插件侧进程生命周期、标志文件控制与 sidecar 并发额度（阶段 5）

- 已核对 `GhostExecutor`（442 行）全类：命令组装（`:116-185`，`--ask-pass` + stdin 喂密码，argv 不含明文）、`startBlocking`（`:192-256`，spawnRejected CAS → initFileDir → 二进制可执行性校验 → ProcessBuilder 直接 exec 无 shell 包装 → redirectErrorStream → feedPassword → pumpOutput → waitFor → 终态三分支：panic 标志存在判 ABORTED、exit 0 且无 FATAL 行判 COMPLETED、其余判 FAILED → finally destroyForcibly）、标志文件控制（`:311-360`）、进程控制辅助（`:380-402`）、`splitHostPort`（`:418-428`）。终态判定顺序正确，`pump.fatalMessage` 参与判定避免了"exit 0 但输出含 FATAL"被误判成功。
- 已核对 `GhostTools`（460 行）的会话生命周期：`init` 创建 executor 与 progress（`:163`）、`invoke` 四路分派（`:170-192`）、`start` 在守护线程上异步执行 `startBlocking` 并**立即返回**（`:283-310`）、`tailLog`（`:200-255`，每页全量读入——已由 F-136 记录，不重复）、`close`（`:257-278`，isAlive → panic → waitForExit(15s) → destroyForcibly → clean → 按 keepLog 删日志）、二进制版本探测（`:425-451`，独立 finally 清理，与迁移进程无关）。
- 新增 F-304（P1 条件性）：sidecar 关闭路径上不存在任何销毁 gh-ost 子进程的代码。`ToolSessionManagerImpl.init()/stop()` 方法体整体被注释（`:50-70`），`doDestroyConstruct` 会调用 `stop()` 但等于空操作；`DmWorkerLauncher.initSpring:75` 显式 `setRegisterShutdownHook(false)`，`doStop:95-98` 直接 `System.exit(1)`；全仓 sidecar 与 plus-online-ddl 内 `addShutdownHook`/`@PreDestroy`/`ContextClosedEvent` 命中为 0；`startBlocking` 的 finally 跑在守护线程上，JVM 退出不保证执行。后果是 worker 重启/升级/被 kill 时孤儿 gh-ost 继续对生产库执行迁移**含 cut-over 换表**，而 console 因 `hasSession` 为 false 判段 FAILED，形成"平台报失败、生产实际已变更"的反向错配；retry 还会在孤儿存活时二次启动，代码自身在 `GhostServiceImpl:664-668` 已警告 `initiallyDropGhostTable` 会让两个进程互删影子表。与 F-133 的区分：F-133 前提是有人调用了 close，本项是根本没有任何 close 被调用，触发条件是常规运维动作而非竞态。
- 新增 F-305（P2 条件性）：gh-ost 全链无停滞判定——两侧 sweep 只判 `hasSession`（`TicketSegmentService:1064-1066`、`ReleaseSegmentService:674-676`），无 DML 侧那样的 `dmlBatchStaleThresholdMillis` 时效阈值；追踪任务 `:147` 无限 1 秒轮询；`startBlocking` 无总时长上限；`GhostProgressState` 无任何时间戳字段。额度侧已核实计数按 `toolName` 单键全局聚合（`AbstractToolsResourceManager:35-36,60-67`）、GHOST 上限硬编码 2（`DmToolConfigServiceImpl:47-54`）、槽位仅在会话关闭时归还（`:72`）且计数不归零就不重置（`:83-95`），故两个卡死迁移即可阻塞该 worker 上所有数据源的在线 DDL。明确区分于 F-137（清理失败泄漏）：本项是活着但永不推进、根本不存在触发清理的判定点。同时明确**不应**加硬性总时长上限——大表迁移合法运行数天，缺的是停滞信号。
- 新增 F-306（P3 确认）：中断分支先写 `updateMessage("interrupt by Pause/Stop/Close")`（`:124,130`）再于 `:134` 调 `updateProcessAndMessage(statusDTO)`，后者第一件事就是 `updateMessage(statusDTO.getMessage())`（`:229-243`，仅 statusDTO 为 null 时提前返回），故终止原因被无条件覆盖；`AsyncTask.updateMessage:79-83` 直接落库，`notifyAsyncEvent` 推送的也是覆盖后的值，dock 与事件两条出站路径都看不到终止原因，且 `finishTask(null)` 的 result 为空。
- 新增 F-307（P3 确认）：`pause()/resume()/stop()` 的标志文件 I/O 失败抛 `IllegalArgumentException`（`:324,341,358`），是本插件内唯一不符合 AGENTS.md 插件异常约定的路径（其余全部用 `GhostToolException`），`GhostTools.invoke:190` 对未定义 methodKey 抛 `IllegalStateException` 同类。后果不止风格：`GhostServiceImpl.stop` 的顺序是 invokeControl → 回写 → cancelTask，第一步抛异常会使后两步全不执行，gh-ost 继续运行而用户只见通用文案。并核实到一条可复现竞态：`start` 立即返回而 `initFileDir()` 只在守护线程的 `startBlocking:197` 内执行，`requireExecutor()` 仅校验 executor 非空（init 阶段已赋值），因此 START 返回后立刻 stop/pause 会对父目录尚不存在的路径 `createNewFile()`。
- 已排除（负结果）"按数据源配置被首个请求者静默覆盖"的猜测：`resourceLimited` 确实按 toolName 缓存 limit、首个请求者胜出、并在计数归零时移除条目（`AbstractToolsResourceManager:47-58,83-95`），但 `fetchToolConfig(String toolName)` 只按工具名分派并返回硬编码值（`DmToolConfigServiceImpl:40-58`），console main 内不存在按数据源持久化覆盖的写入路径（grep `ToolsConfigSerializer|toolsConfig|tool_config` 在 console main 命中 0），因此所有请求者返回同一常量，当前实现下行为无害。记为**潜在风险**：`ToolConfig.onlineMaxConcurrent` 的 `@ConfigDef` 标注 `readOnly = false`，一旦将来引入按数据源覆盖，首个请求者的配置将决定全部数据源的上限，且额度排空后上限会随下一个请求者漂移，届时需改为按 (toolName, dsId) 复合键缓存并支持配置变更失效。
- 已排除（负结果）标志文件 check-then-act 的原子性担忧：`stop()/pause()` 的 `if (f.exists()) return;` 后接 `createNewFile()`，但 `createNewFile()` 自身原子且返回值仅记日志，并发下最坏是重复写一条 warn，不构成缺陷。
- 验证缺口：`splitHostPort`（`GhostExecutor:418-428`）对含多个冒号的 IPv6 主机抛 `CODE_BAD_LAUNCH_CONFIG`，即 gh-ost 路径不支持 IPv6 数据源；对尾随冒号形态（`host:`）会因 `split` 丢弃尾部空串而静默落到默认端口 3306。两点是否构成缺陷取决于平台是否允许配置 IPv6 数据源主机——本轮未查证数据源主机校验链，留作后续验证项，暂不定级。
- 阶段 5 gh-ost 子链剩余未覆盖：`GhostResumeProbe`（190 行）、`GhostAlterStmtChecker`（134 行）、`GhostAlterTableParser`/`GhostProgressParser`（插件侧解析，约 290 行，已有对应测试）、`GhostServiceImpl` 的 precheck/路由探测/oldTable drop（1590 行中约 900 行未逐行核对）、`GhostGroupCompletionService:154-256` 的 sweep 探针与 `completeGhostSegmentUnderLock` 细节。F-135/F-136/F-138 已覆盖恢复证据、日志放大与状态回写覆盖。
- 基线 32255e1c，本轮新增 F-304~F-307 及本覆盖段；仅更新审查文档，未运行构建或测试、未启动 gh-ost、未终止任何 worker、未连接 sidecar 或数据库、未修改业务源码。全仓审查继续，下一目标转向脱敏出站链路（阶段 3），该区域是用户明确列出的核心能力且尚未覆盖。

### 脱敏出站链路、列级 provenance 与 MySQL/PostgreSQL 覆盖（阶段 3）

- 已核对主查询分析链：`QueryAnalysisServiceImpl` 在默认未 skip 的情况下取得 lineage SPI（`:238-239`）、构建 `columnList`（`:324-348`）、开启 masking（`:246,351-388`），再把 `QueryRequest` 送入 worker 的 `SecValueProcessServiceProvider`。worker 侧 `begin` 按 dsId 获取 `SensitiveConfig`（`:61-84`），`processRow` 按列读取 `ColumnConfig` 并执行 checker/algorithm（`:90-146`）。
- 新增 F-308（P2 功能缺口）：只有 MySQL 接入真实 `MyLineageAnalysisSpi`（`MySqlEngineSpi:137-141`）；PostgreSQL `lineageAnalysisSpi` 无条件返回 `LineageAnalysisSpi.EMPTY`（`PgSqlEngineSpi:95-97`），多个其他引擎同样 EMPTY。PG 及这些引擎仍会走 path-based 粗粒度脱敏，默认方向安全但没有列级 provenance、表达式传播和细粒度原文豁免。另确认六个 `*LineageAnalysisSpi` 实现共约 1163 行且全仓零外部引用，属于未注册死代码。
- 新增 F-309（P2 条件性安全默认缺陷）：`ColumnConfig.usingValueProcess` primitive 默认 false；provenance 配置中来源为空时直接 return 或不为该列显式设置，worker 的 `processRow` 又用列级 false 覆盖请求级 true，最终跳过 checker 并返回原值。顶层 `RelationScope` 对无法解析的列还用 `ResolvedColumn(..., List.of())` 哨兵退化，无法区分“合法无来源常量”和“未知来源”。当前并非无条件可复现：纯常量应明文、MySQL visitor 会递归收集函数内列引用、表不存在的实时元数据路径会抛错；但未知来源的安全默认仍是 fail-open。
- 新增 F-310（P3 条件性配置可用性）：敏感规则有效且环境记录缺失时，`ConfigRServiceProvider.fetchSensitiveConfigByDs` 直接解引用 `queryByEnvId` 的 null，sidecar `begin` 经 `@SneakyThrows` 远端抛 NPE，导致该数据源查询均失败。方向是 fail-closed 可用性故障，不是明文泄露；与 `FetchRangeUtils` 对同一 cache miss 显式处理形成对照。
- 已排除（负结果）：未知 algorithm command 已由 `SecValueProcessServiceProvider.doAlgorithm:224-243` fail-closed 到 FULL_MASK；结果集列名与 provenance key 不匹配时 `colConfig == null` 会回落到请求级 `usingValueProcess`，不会因缺少配置而放行；`senRuleList` NPE 当前不可达，因为 RPC 在规则为空时返回 null，且 `SecCheckerRules` 对 null list 归一为空集合；MySQL 表元数据缺失会由 `realTimeFetchSelectObject`/`DS_TABLE_NOT_EXIST_ERROR` 失败，不会直接转成整表明文；表达式包裹敏感列会被 `MyLineageCstVisitor.collectExpressionValues:341-380` 递归遍历，不能据此宣称必然绕过；EXPLAIN 二次分析 skip MASKING 只用于读取 explain queryTypes，主请求仍复制原始 `columnList`/`usingValueProcess`（`ConsoleQueryService:355-374`）。
- 已核对数据编辑器独立出站路径：`DsDataEditorServiceImpl` 在 fetch 前处理 DANGLING binding（`:340-348`），再按表级 `DM_DAUTH_SENSITIVE` 决定是否整次请求关闭 value processing（`:356-365`），原文豁免会写 HIGH 级 console 审计；该路径不是列级脱敏，但没有发现未审计的授权关闭。
- 规则覆盖边界：`SecValueProcessServiceProvider.begin` 使用 `@SneakyThrows`（`:61`），违反仓库异常处理规则；F-310 已把它与环境缺失 NPE 合并记录。当前脱敏算法未知命令的 fail-closed 结构是正向实现，不重复报缺陷。
- 后续验证重点：MySQL 对 `ColumnConfig` 来源为空、顶层未解析列、别名/限定符边界、CTE/相关子查询、实时元数据变更的真实结果集验证；PostgreSQL 需要确认粗粒度 all-or-nothing 语义是否符合产品契约，并补做 PG 的表达式/多表/授权组合回归。所有验证均未运行数据库或服务，当前结论来自静态执行链。
- 基线 32255e1c，本轮新增 F-308~F-310 及本覆盖段；仅更新审查文档，未修改业务源码、配置、迁移或测试。阶段 3 脱敏主链已完成第一轮静态覆盖；下一目标为钉钉审批回调、认证/出站 Provider 与授权边界（阶段 4），全仓审查继续。

### 钉钉审批、外部命令与桥接状态机（阶段 4 继续）

- 复核了 `DingBridgeOutboundService` 的出站创建/撤销、CAS 状态、补偿 sweep、发布重提轮次以及 `ApprovalProviderServiceImpl.applyExternalApprovalResult` 的入站命令状态迁移；F-77/F-78/F-79/F-80/F-81/F-82/F-273 等既有问题已交叉核对，未重复登记。
- 负结果：flow/round 不一致的三态命令已有拒绝+独立审计；External 终态命令不会进入状态迁移；create/cancel 的 2xx body 严格按当前文档契约解析，cancel 失败按设计只告警不重试；本轮未发现新的、证据足够且不重复的钉钉桥接缺陷。
- 本轮保持只读，未运行服务/数据库/桥接或并发测试；全仓审查继续，下一阶段转向认证 Provider、授权边界及未逐项覆盖的前后端功能链。

### 认证 Provider 与外部登录退出（阶段 4 继续）

- 已核对 OIDC、LDAP/AD、钉钉、飞书、微信登录 Provider 的登录/绑定/角色映射/关闭与退出入口；LDAP/AD 空密码、明文 simple bind、身份键复用、OIDC token/JWKS、SSO state 一次性与浏览器绑定、MFA challenge 等既有问题已交叉引用，不重复登记。
- 新增 F-311：钉钉、飞书、微信 Provider 的 `logoutJumpUrl` 直接返回空字符串；平台虽清本地 JWT Cookie，却不会执行远端 Provider 登出，且 GET 可能把空 URL交给 `sendRedirect`。OIDC 的远端退出实现单独存在，不能代表其他 Provider 已覆盖。
- 回归重点：三类外部登录分别验证本地/远端退出、空跳转回退、GET/POST响应、Provider关闭/网络失败和重复回调；未连接外部身份源，结论来自静态执行链。
- 本轮仍只更新审查台账，未修改业务代码、配置或测试，HEAD/业务源码保持不变；全仓审查继续。

### 2026-10-19 Open API 防重放与 MCP 转发/协议（阶段 4、7 继续）

- 当前 HEAD 复核仍为 32255e1c；清理已撤销问题遗留的孤立依据行，保留真正的 F-311。新增 F-312～F-315，未修改业务代码。
- 本轮逐项读完 OpenApiSessionManager、OpenApiSigner、OpenApiHttpClient、OpenApiBodyCachingFilter、McpSessionManager、McpToolsController、MCP 请求/响应模型与方法枚举；核对 WebConfigurer 注册顺序、QueryApi 提交链、getUserByAk 及现有 OpenApiSignerTest 的实际断言。
- F-312：Open API 校验时间/摘要但 nonce 不去重，相同有效请求可再次提交查询；区别于 F-79 的换路径与 F-263 的超时后后台执行。回归需覆盖 MySQL/PG 非幂等写、并发和多实例重放；未执行任何 SQL。
- F-313：MCP 转发地址来自请求 Host/port 且固定 HTTP，形成有认证前提、受网关配置约束的出站目标风险；未发送 SK，签名与工具参数会发送。未检查真实网关，按条件风险登记，不把 F-89 当作出站保护。
- F-314：数字 JSON-RPC id 被转成字符串，初始化通知被返回 METHOD_NOT_FOUND/id="null"；可发生在 tools/call 之前，独立于 F-89。F-315：openApiTimeout 默认 120 但客户端仅保存不使用，需在修复签名时同步验收等待与结果未知契约。
- 交叉复核 F-80（禁用账号）、F-81（鉴权前缓存 body）、F-89/F-90（新旧签名不一致与 MCP 重放）、F-265（业务失败包装），不重复编号。Filter 在 interceptor 前运行，不能把 body 校验写在 interceptor 中当作已限制鉴权前内存占用。
- 登录 Provider 补充：读完 LoginStarter 与 LoginDefService。已实现配置移除时 stop、保留 Provider 重启、配置组变更时 stop→start；不能再按“从不停止 Provider”报缺陷。配置事务回滚与运行态不一致已由 F-215 记录，本轮不新增同根因项。父账号缺失 NPE 仅为候选，未核实正常删除链能否留下可用子账号，暂不定级。
- 验证边界：未运行构建、测试、MCP/HTTP 请求、数据库、外部 Provider 或桌面自动化；本轮为静态源码检查。按文件名未发现专门 MCP 测试类，签名单测仅测试纯函数，不证明端到端调用、去重、Host 或通知契约。
- 尚未完成：MCP schema 生成与参数嵌套、具体工具输入输出契约、账号删除/租户删除链、Provider 并发刷新，以及覆盖表列出的前端和其余模块。本轮未开展所述前端扩展检查，保留为后续任务，不将认证子链或全仓标为完成。

### 2026-10-19 MCP 工具发现、参数 schema 与嵌套对象（阶段 4、7 继续）

- 基线仍为 32255e1c。沿 McpToolsController.initTools → ToolsListResult.ToolDesc → JsonSchemaElementUtils → toMap 检查完整生成链，并对照 21 个 @McpTool 入口：DataSourceApi 5 个、QueryApi 1 个、DbChangeOpenApi 15 个。读取其复用的全部 16 个 openapi FO 文件，核对标量、枚举、List 和两种 GroupInput。
- 新增 F-316（P2）：dsSettings 没有 @RequestBody，生成器将 inputSchema 设为 null；即使序列化忽略 null 也只会变成缺字段，无法形成要求的空 object schema。严格客户端是否拒绝整批需动态验证。
- 新增 F-317（P2）：queryType schema 暴露 8 种 WsQueryType 而服务只允许 2 种；releaseReturn 的 reason 只有 @NotBlank、没有 @McpField，schema 未声明必填；重提 groups 复用要求 pairId 的说明，实际 item schema 与 API 要求 groupId。各项均核对到真实注册入口，未泛化为所有工具都不可用。
- 负结果：当前 List<String>、List<Long>、List<GroupInput> 的泛型实参均为 Class，getActualType 的直接 cast 在这些输入下有效。当前 FO 无继承字段、Map、嵌套泛型 List<List<...>>、自引用类型或 McpField alias，因此这些生成器薄弱点暂不构成当前入口的已确认故障。DataSourceType 没有 toString/JsonValue 重命名，当前枚举值不会因 toString 与 JSON 名称不同而错配。
- 潜在扩展限制（不新增缺陷编号）：生成器只用 getDeclaredFields、只看 McpField.required；嵌套泛型/wildcard 无 Type 解析；递归引用生成时 setDefinitions 始终传 false，未来递归 FO 可能生成缺失 $defs 的引用。应在扩展工具入参时验证，不能把假设类型当作当前启动必失败的证据。
- 参数转发负结果：JacksonHelper 的 SNAKE_CASE 只把外层 name/arguments 转入 ToolCallParams，arguments 为 Map，随后 Json.toJson 原样序列化 map key；没有发现把 groupId/sqlContent 等键自动改成 snake_case 的路径。现有工具端点均接受 POST，OpenApiHttpClient 固定 POST 未与本次 21 个入口的方法声明冲突。
- 回归建议：在修复 F-89 后，对整个工具列表做 schema 校验与 API 接受域对照；覆盖无参、必填缺失、枚举、嵌套组、提交与重提差异、中文英文描述及 MySQL/PG 查询/执行计划。仓库内未检索到引用 JsonSchemaElementUtils/ToolsListResult 的测试；本轮没有执行测试或调用工具。
- 边界与后续：本轮仅补齐 MCP 参数声明这一子链静态覆盖，不代表 21 个业务服务执行路径全部完成；账号删除/租户删除链、Provider 并发刷新、前端其余页面以及主覆盖表未完成项继续保留。只更新两份台账，未修改业务源码、迁移、配置或测试。

### 2026-10-19 将 .trellis 实施方案纳入全仓审查基准

- 审查对象仍为 WSL Debian /home/myan/open-cdm，HEAD=32255e1c；不是 Windows 同名工作副本。本轮只读方案及既有证据，仅修改两份审查台账。
- 已索引 .trellis/tasks 下 85 份 task.json：活跃区 12 项（10 in_progress、2 planning），archive/2026-09 58 项、archive/2026-10 15 项（归档共 73 completed）。配套有 85 份 prd.md、84 份 implement.jsonl、84 份 check.jsonl、49 份 implement.md、46 份 design.md。此为文件/状态盘点，不等于逐条需求已读、实现已复核或验收已通过。
- 本轮重点核对：10-11-db-platform-p0-security-hardening 父 PRD、09-16-gov-open-command-api PRD/design、tests/uat/README.md 与 traceability-matrix.md 的 C 级/17 门槛部分；governance-contracts.md 只核对了历史替代说明及部分章节，未将全篇记为已读。其他任务仍需逐项下钻。

#### 方案解释与结论分类规则

1. 先检查任务是否被后续方案/ADR 替代，再用当前有效需求核对代码；历史归档不是现行契约的当然依据。governance-contracts.md 首部明确 Phase 2–12 的旧治理链路和逻辑库功能已下线，应以 v2 Scenario 和后续 ADR 为准；保留历史表/反序列化枚举本身不算未清理缺陷。
2. 实现偏差：当前有效契约承诺了行为，真实调用链未满足；保留触发条件、代码证据、影响和回归判据。
3. 设计残余风险：实现符合方案，但在公司使用或部署边界下仍有安全/可靠性风险；写清责任方和成立条件，不擅自把推荐的新权限/幂等模型当成现有验收要求。
4. 明确延期/非目标：保留能力差距与上线影响，但不称为本期漏实现。特别是发布侧 DML_BATCH 执行体、真实恢复演练、PG CONCURRENTLY/pg_repack、云厂商 gh-ost 认证。阻断/治理豁免是否真的正确实现仍需审查。
5. 验证缺口：代码完成、归档或文档引用历史测试计数不代表本轮验收。任何浏览器、真库、故障注入、性能和桥接联调结果必须有独立执行证据；本次不运行这些操作。

#### 方案→代码→已有审查的首批关联表

下表是需求追踪的入口，不是逐项完成签字。代码入口采用方案矩阵及已有审查记录，后续须继续对每个 R/A 条目核对实际分支、测试断言和未覆盖路径。

| 方案项 | 主要代码/契约入口 | 已有审查关联与剩余动作 |
|---|---|---|
| 09-16 开放命令 D1/R8 | OpenApiSessionManager、GovOpenApiServiceImpl、QueryApi、MCP 客户端 | F-273/F-312 改为设计风险；F-89 的新旧签名不匹配仍是实际契约问题；继续核对全生命周期及网关责任 |
| C1 凭据审计净化 | AuditSanitizeUtils、DmDsController.updateDs | 对照审计已查记录，继续核对所有写入/详情/导出及存量清理证据，不以新增净化函数代替出口证明 |
| C2 拒绝命令审计 | GovEventType、REQUIRES_NEW 审计、DbChangeOpenApi | 与 C5 一起核对拒绝路径、事务回滚、审计写失败和不泄露资源存在性 |
| C3 PG 估算未知 | DmlExplainPreInitHandler、RiskAssessor、行数展示 | MySQL/PG 分列；未知不等于零，表规模不等于影响行数；逐 R 条核对尚未完成 |
| C4 Schema 门禁 | PrecheckConclusion、SchemaGateOverrideService、三派发点 | 保留 O-C4-1 全快照失败误判 legacy 的已知风险；核对首发/重试/链式推进，不能只查首发 |
| C5 审批轮次绑定 | ApprovalProviderServiceImpl、approval_round、strict 配置 | 验证 flow/round/event 幂等、严格与兼容模式、出站失败重试；桥接真联调未执行 |
| C6 脱敏失败关闭 | QueryAnalysisServiceImpl、SecValueProcessServiceProvider、ResultSetRServiceProvider | F-308/F-309/F-310 为已有出站子链关联；继续元数据、导出、错误、缓存、日志与原文豁免出口 |
| C7 发布冻结路由 | ReleasePlanHashUtils、ProdReleaseServiceImpl、ReleaseSegmentService | frozen plan 门禁子链已静态核对；F-302 与 F-134 关联发布 GHOST 终态推断；DML_BATCH 刻意阻断与错误成功回写须区分 |
| C8 审计链 | 审计详情、DAO、retention、join 字段 | 继续按来源→序列化→存储→检索→导出追踪；观察项“当前不可达”需代码证明，不能直接接受为排除证据 |
| C9 验收集 | tests/uat/ | 是验收文档交付，不是执行验收；矩阵 C9 行仍标进行中、父 PRD 已记交付，按文档状态不同步记录，不据此新增业务 bug |
| C10 恢复分级 | RecoveryTypeInferrer、RollbackSqlGenerator、材料展示 | F-298 是已交付生成器的实际问题，不因“未演练”免责；O-C10-1 真演练、O-C10-2 必填政策、O-C10-4 表单材料差距为已知延期/裁决项 |
| 10-09 钉钉桥接 | DingBridgeOutboundService、DbChangeOpenApi、桥接手册 | 固定表述“代码落库、验收待联调”；不能把 in_progress 当成没实现，也不能把代码提交当成审批闭环通过 |
| 10-10 列宽 | convertTableColumns、DmTable、前端复测流程 | 静态行为与浏览器可用性分列；浏览器复测证据仍待统一联调 |

#### 复用验收清单，但不缩小全仓范围

- tests/uat/ 已有 C 级 12 行、R 级 91 行、17 条验收门槛（9 条 P0、7 条功能/运营、1 条性能）、115 条 UAT 用例。沿用编号建立关联，不重复造一套 E1–E9 清单，也不把这些数字当作全项目功能总数。
- 后续逐项登记字段：任务路径 / R 或 A 编号 / 当前设计或 ADR / 数据库及部署适用范围 / 前端和 API 入口 / 服务与 DAO 或插件执行链 / F 编号或负结果证据 / 静态覆盖状态 / 动态验收缺口。未对照的项标“待核对”，不能默认通过。
- 另外维护原有功能审查线：账号与租户删除、认证 Provider、数据源及连接、SQL 编辑/查询/执行/导出、权限与脱敏、数据库对象管理、运维诊断、任务调度、插件/RPC、迁移/打包/部署、前端路由与交互。这些没有新增任务记录的功能仍在用户要求的全仓范围内。
- MySQL 与 PostgreSQL 均按实际入口分别追踪支持/拒绝/降级；平台元数据库 MySQL 与被管理 PostgreSQL 不可混淆。gh-ost 的 MySQL 能力不能当作 PG 在线 DDL 能力；PG UNKNOWN/不支持必须清晰拒绝或如实展示。

#### 已有结论校正与后续顺序

- F-273：按 D1 修正为租户级授权的条件性设计信任边界风险，撤回“漏实现自然人审批权限”的定性；若收紧权限，需用户另行裁决。
- F-312：按 PRD 非目标及 design §11 修正为去重外置的条件性设计残余风险；网关限流不是防重放，QueryApi 不自动享有审批状态守卫的幂等保证。保留端到端验证要求。
- 历次流水记录保持历史上下文，上述两项的最新定性以 findings 中修订正文为准。问题最大编号仍为 F-317，不能解释为 317 个独立已确认 bug（含条件风险、合并项和排除项）。
- 下一轮先将 C4/C5/C7 与已有问题逐条对照，优先检查生产门禁、审批和执行终态；再下钻其他任务及原有功能。并行补全需求原子清单后才能给出可信的剩余项数，不提供无分母的百分比。
- 本轮未新增业务缺陷编号，未改源码/配置/迁移/测试、未运行构建/服务/测试/SQL/HTTP/Provider。全仓审查尚未完成。

### 2026-10-19 C4 Schema 豁免生命周期与退回重提关联复核（阶段 5）

- 基线 32255e1c。上轮方案索引与结论校正属实际进展；本轮继续读现态而非仅重述计划。完整阅读 C4 PRD 与 ADR-011、SchemaGateOverrideService 接口/实现、mapper 接口/XML、GovRouteOverrideServiceImpl；聚焦阅读发布退回/重提、首发及 passSchemaGate、控制器三入口、前端授权范围和相关测试断言。C4 design 只做相关段落核对，不记全篇完成。
- R3/R5/R6 首批追踪：stmt 归属校验与租户 release 校验存在；grant/list/revoke 均强制 GOV_SCHEMA_GATE_OVERRIDE。PRECHECK/DIFF 域限制存在，hash/plan 门在 Schema gate 之前拒绝，不能借 Schema override 放开。Schema 与 route 两表及服务隔离；route 必填 stmtId，不能按 release 级风险泛化。
- 消费负结果：stmt 级匹配优先且成功后不再查询整单级；CAS 失败后允许尝试另一条整单授权，没有同一授权双消费。consume/revoke 都限制 consumed=0/revoked=0，对已成功撤销的候选消费会失败。授权回收与消费不同事务先后顺序仍需真库并发验证，但不把普通 SELECT+CAS 一概报成重复消费。
- F-24 复核成立：过期检查在 SELECT，consumeCas 无 expire_at/expired 原子谓词；传入 now 的 mock 断言不证明等待跨过期点安全。不重复编号。C8 唯一索引对并发授予的保护依赖迁移真正安装，F-23 仍为相关前置风险，本轮未执行迁移。
- 新增 F-318（P2 条件性设计边界）：整单级 Schema 授权只绑定 releaseId/gateType，发布退回重提保留 releaseId、重建语句和审批对象却未失效旧授权。API 可在 APPROVING/APPROVED 阶段授予，虽 UI 只给 FAILED 行入口，仍可形成“合法早期授权→退回换内容→新审批→旧授权释放新 Schema 拒绝”的顺序。方案未定义是否继承，按需裁决风险记录，不当作匿名或跨租户漏洞。
- F-140 补充方案出处：全量捕获失败误判 legacy 是 design §2 与 O-C4-1 已知近似；与“部分表缺基线”及“一次性无状态”拆开描述。不能用方案已登记风险替代代码缺口或动态验证结论。
- 测试证据强度：SchemaGateOverrideServiceTest 的 release 级 null stmtId、stmt 优先、回退、CAS-0、过期参数测试均为 mapper mock。已读的这些用例没有执行真实 XML、授予/退回并发或重提换 SQL 的生命周期；关联发布测试同样 mock schemaGateOverrideService。未据文件名/历史计数声称全量测试覆盖。
- 下一步：C4 的逐类 PRECHECK/DIFF 判定与三派发点仍需逐项对照；C5 flow/round/event 和 C7 余下段推进仍未完成。此轮只推进豁免子链，不标记整个 C4 完成。
- 只新增 F-318、补充 F-140 与本进度段；未修改业务代码、配置、迁移、测试，未执行真实授权/审批/SQL、构建或服务。全仓审查继续。

### 2026-10-19 C5 审批轮次生成、出站与入站守卫贯通核对（阶段 5）

- HEAD 仍为 32255e1c。上轮 F-318 与方案校正已形成审查证据，属进展；本轮进入 C5，不以归档 PASS 替代当前实现核对。完整读取 ADR-012，读取 C5 PRD 的需求/验收/交付/check 内容，串联 resubmitRelease→createSqlTicket→clearOutboundForNewRound→出站 context.round→applyExternalApprovalResult。
- 新增 F-319（P1 条件性）：发布每次重提均新建默认 round=1 的审批行，再对新行 +1，因此连续轮次 1→2→2；未从旧审批继承轮次。旧 round=2 事件若被桥接映射到第三轮新 ticketId 且 appro_identity 空，会通过轮次比较并反写旧 flowId。此项对应 C5 R3/R4/R5/A3 的跨轮隔离目标，不是单纯字段透传问题。
- 保护已确认：GovOpenApiServiceImpl 三态命令先做 puid 归属校验，再跨 Bean 调用 @Transactional 的 applyExternalApprovalResult；方法首先 selectByIdForUpdate（XML FOR UPDATE）锁定审批行，顺序检查终态/WAIT_APPROVAL/External/flow/round。因此不把 F-18 的 Internal 自然人并发无锁路径直接套到这条 External 命令链。未对所有调用方/handler 锁顺序做完死锁审查。
- 保护边界：旧命令指向旧审批 ID 时，原行取消终态会拒绝；新审批已有不同 identity 时 flow mismatch 拒绝；身份空时携带不同 round 也会拒绝。strict 模式只补缺字段拒绝，不能解决 F-319 的值复用。缺失字段宽松放行与配置读取失败回到宽松是 ADR 明确选择，不能另报为本期漏实现。
- eventId 处置：ADR-012 Decision 6 明确本期不采纳，故不以没有 eventId 列/去重表报告未完成 C5。状态守卫的顺序重放保护已核对；端到端唯一执行仍需结合执行入口和任务 CAS，不能由这一个状态守卫替整个执行链背书。
- 拒绝审计：本次读取的核心用 TransactionTemplate(REQUIRES_NEW) 写事件，非自调用注解事务，避免因外层拒绝抛错而直接回滚同事务事件；失败 catch 后 warn 并保留拒绝语义。没有借本轮静态读取宣称真实连接池耗尽/独立事务故障时审计必达。return 的 catch 只处理 ErrorMessageException 是方案已明确裁量。
- 测试强度核对：ResubmitOutboundResetTest 的顺序 mock 和 XML contains(+1) 不检验新行来源；DingBridgeOutboundServiceTest 手工构造 round=3 只检验透传；ExternalCommandTest 的 round 1/2 对比只检验比较器。连续三轮+空窗回调仍缺生命周期证据。没有运行任何测试，不引用历史 1672 作为本轮结果。
- 后续：C5 尚余执行/退回入口与 handler 状态副作用、桥接出站重试与审批取消竞态的完整对照；C4 三派发点逐类、C7 余下推进及全仓其他模块继续在范围内。此轮不标 C5 或阶段 5 完成。
- 仅新增 F-319 和本进度记录，未改业务代码/配置/迁移/测试，未执行重提/回调/授权/SQL、构建或服务。全仓审查继续。

### 2026-10-19 确认执行、部分派发清理与终态回写组合（阶段 5）

- 基线 32255e1c。上轮 F-319 已落账，本轮继续读取真实代码。检查 confirmTicket/confirmTicketBySystem 的锁内状态复验、SYSTEM prepare、v2 per-group 派发及逆序清理、restoreExecutionConfirmation、普通组完成汇总、close 与 finalizeApproval 的状态条件。
- 已排除“外部 execute 普通读即必然重复派发”：虽然 GovOpenApiServiceImpl 外层普通 queryById，确认层 TransactionTemplate 内 selectByIdForUpdate 后重新要求 WAIT_CONFIRM，已改 WAIT_EXEC 的并发请求会失败。名字含 InNewTransaction 不代表 REQUIRES_NEW，实际模板默认 REQUIRED；本轮没有据方法名推断事务隔离。
- F-82 的确认落库后内存控制任务窗口仍为已有风险；本轮不重复编号。submit 返回 false 会 restore，不等同进程退出也能补偿。F-320 关注另一阶段：已有执行体存活时恢复状态过早。
- 新增 F-320（P2 条件性）：deleteJobIfNotDispatched 的 job 行锁与状态保护正确，但 cleanup 不把存活/未知结果交给 outer restore，后者仍把 WAIT_EXEC 恢复为 WAIT_CONFIRM。close 只拒 WAIT_EXEC/EXEC_FAIL/EXEC_PAUSE，WAIT_CONFIRM 可关闭；普通 v2 completion 不查 ticket 终态，complete/fail 直接更新状态，组成可达的关闭后回写覆盖。证据不泛化到所有 segment handler。
- 方案对照：lockfree-dml design 的失败恢复与 implement 裁决 (g) 的存活保护必须同时成立，不能通过删除正在执行任务“修复”。现有 survive 测试明确固化了 WAIT_CONFIRM 回退，只证明未删除 job/未重置 group，未证明后续关闭和完成回写一致。
- 负结果：普通组过滤保留 SUCCESS、跳过 EXECUTING；清理 CAS 与调度器认领共用 job 状态/行锁，不能把保留 job 直接等同 SQL 双写。group-keyed cleanup 自调用 deleteJobIfNotDispatched 时外部方法本身已有 @Transactional，不能按自调用注解一律判无事务。
- 验证缺口：真实 scheduler claim 与清理交错、markExecutionDispatched 失败后 live job 收敛、关闭与 callback 的组合暂无本轮动态证据；仅核对现有测试源码，不运行构建/测试/服务。后续保留准备期取消窗口、legacy 准备失败清理、C5 其余入口及全仓剩余模块。
- 仅更新 F-320 与本进度段，未改任何业务源码/配置/迁移/测试，未实际确认/关闭工单、执行 SQL 或连接外部服务。全仓目标继续，未完成。

### 2026-10-19 取消工单与定时普通组派发的生命周期复核（阶段 5）

- HEAD=32255e1c；上轮 F-320 已形成新证据，属进展。本轮沿取消→process 清理→handler→调度扫描→job 领取→guard→打包/RPC，检查了取消前后是否共享执行资格。没有把计划中的“状态复验”注释直接当作实现证据。
- 新增 F-321（P1 条件性）：普通 v2 PROD_DML 可定时执行；工单 WAIT_EXEC 下 cancel API 允许写 CANCELED，却不改变 INIT job。到期调度只看 job，group 分支调用实际无条件 PASS 的 guard，后续打包/发送只看 PACKAGING，取消后仍可首次执行。此场景不需要先触发 F-320 的准备异常或毫秒级竞态。
- 方案出处：governance-contracts.md 顶部现行替代说明称状态复验移到 dispatchJob 三分支，但代码中只有 release 分支明确核对 release 状态；group/legacy 仍只调直通 guard。审查建议补现行工单执行资格，不要求恢复已下线的旧 promotion/revision 六门。
- 已排除/限定：取消流程的 cancelAllProcess 不是 job 停止器，EXECUTION 分支直接 break；ChangeApprovalHandler.approvalCanceled 仅改 CICD 关联，普通 v2 无 changeId/owner 时直接返回。SPECIFY_TIME+分段计划被确认层拒绝，故本次场景只使用普通组。job 的 INIT→PACKAGING CAS 可防重复领取，但不能替代工单取消约束。release 分支存在状态守卫，不能笼统写所有派发均完全不查状态。
- 测试核对：完整读 DispatchJobGuardTest，仅两例，分别 mock claim=0 和 guard=DENY；没有接入真实 guard 或取消状态。读取普通确认的定时参数测试及 ProdDmlScheduleGuardTest 的相关契约/夹具；它们证明投影和分段拒绝，不证明取消后零派发。未运行测试。
- 后续：保留 group/legacy 缺失对象时默认继续、取消与最终发送原子边界、旧 attempt 回写及 legacy 准备失败清理作为剩余检查；本轮仅将普通组定时取消链证据闭合，不表示所有执行类型均已完成审查。全仓其他模块范围不变。
- 只新增 F-321 和本台账段；未修改业务源码/配置/迁移/测试，未运行构建/服务/数据库/回调或真实取消。全仓审查继续。

### 2026-10-20 自动执行打包超时、重新领取与旧线程失败回写（阶段 5）

- 基线仍为 32255e1c；git status 保留用户未跟踪文档。上轮取消生命周期已产生证据，属进展。本轮完整读取自动调度器与 job mapper，串联 dispatchJob/create/heartbeat/worker completion，并重读 DispatchJobGuardTest 全类。
- 新增 F-322（P1 条件性）：五分钟超时重置允许另一 Console 接管，但没有 attempt/owner；旧打包线程恢复后 heartbeat=0 抛错，异常补偿按 jobId/nonterminal 把新轮 WAIT_EXEC/EXECUTING 标 FAILED，真实 jobFinish 被终态 CAS 忽略。仅证明跨轮次状态污染，不把普通 INIT CAS 描述成必然双执行。
- 负结果：打包后 buildRSocketSendDTO/prepareJobData 或 markExecutionDispatched 异常不能直接定性永久卡死；PACKAGING/WAIT_EXEC 超时扫描会重置重试。网络派发失败仅日志也不等于没有重试路径。会恢复不代表恢复安全，须与 F-322 区分。
- 待核对：clusterId=null 分支只标 job FAILED，未显式回写父对象；尚未确认该配置经正常数据源/集群生命周期可达，暂不新增缺陷。父对象收敛失败补偿、worker 重连与旧 attempt 回报、任务包重复生成/临时资源生命周期继续保留。
- 方案/测试边界：核对历史 phase7 PRD R3，不把归档 guard 方案当现行六门要求。DispatchJobGuardTest 的 claim=0 仅证明普通竞争分支，不证明超时再领取隔离；未以文件名或历史通过次数当验收证据。
- 仅新增 F-322 和本进度段，未改业务源码、配置、迁移或测试，未运行构建、服务、SQL、RPC、故障注入或测试。全仓及 C4/C5/C7 余下原子项仍未完成，继续保留全部审查范围，不提供无可靠分母的完成百分比。

### 2026-10-20 Worker 启动握手与孤儿执行态恢复（阶段 5）

- HEAD=32255e1c，上轮 F-322 已落账，属于实际进展。本轮检查 AutoExecJobManagerImpl 全类、Worker 派发/暂停 Provider、启动 RPC Provider、客户端 sender/proxy、注册通知、job mapper、工单 AUTOEXEC sweep 及公共 dispatcher 的业务调用/回报边界；完整读 ExecJobRServiceProviderTest。
- 新增 F-323（P2 条件性）：startJob 成功写 EXECUTING，但 Worker 等待业务结果超时后只记录错误并移除本地任务，不执行 SQL；持续正常连接下无注册补偿，过期扫描又不覆盖 EXECUTING，AUTOEXEC sweep 视为 healthy。手动暂停空任务返回成功后写 PAUSING，仍没有 JOB_PAUSE 回报收尾。
- 保护与边界：startJob 确有 WSN+WAIT_EXEC CAS；Worker map.putIfAbsent 对本进程同 jobId 去重，不能说正常重复派发每次都会重复执行。连接重新注册确实会改 EXECUTING/PAUSING 为异常 PAUSE，故结论限定未重新注册的业务回报超时，不描述为任何情况下绝对无法恢复。F-85 的上报主体问题仍独立保留，不因启动入口有 WSN 校验而撤销。
- 方案对照仅核对 lockfree-dml design 中 DML_BATCH 心跳/终态补偿及 AUTOEXEC 对照段；不能把分批任务的陈旧检测当普通 AUTOEXEC 已有能力。其余设计章节未记为本轮新完成。
- 后续：Worker 活体重连被标 PAUSE 后的人工操作、旧 attempt 消息与事务结果、父工单收敛及任务包生命周期仍待贯通；全仓其他功能审查范围不变。本轮只记录已闭合的启动回报窗口，不把候选风险都算确认问题。
- 仅更新两个审查台账；未改源码/配置/迁移/测试，未运行构建、服务、SQL、RPC 或故障注入。全仓审查未完成。

### 2026-10-20 活体 Worker 重连、虚假暂停与结束后继续执行（阶段 5）

- 基线仍为 32255e1c。上轮 F-323 已落账，属进展；本轮完整读取 AutoExecJob、WorkerRSocketClient、ConnSetupProcessor，串联注册通知、mapper、单任务查询/结束/重试服务、task 上报和审批状态回写。仅检索相关方案词条，未将未阅读的 .trellis 章节记为完成。
- 新增 F-324（P1 条件性）：同一 Worker 进程在任务期间重建 Console 通道，注册直接写 PAUSE/normal=0，却不暂停实际执行。保留的单任务 endAutoExecJob 接受该状态直接终止元数据，旧执行仍可启动后续 SQL；迟到 TASK_START 可覆盖已取消 task 并重新写工单 RUNNING。完整接口证据限单任务工单，未泛化到 v2 多组/分段。
- 负结果：正常首次 startJob 有 WSN/status CAS，同 JVM map.putIfAbsent 可抑制同 jobId 重复实例；重连后的 retryJob 不因此必然重复 SQL。normal=false 会显示异常信息，但没有成为 end/retry 的服务层拒绝条件，不能作为停稳保障。RejectedSetupException 才走客户端停止监听，不能把正常重连当进程重启。
- 余项：跨 Worker 重试与事务结果未知、父工单终态/旧消息隔离、任务包资源回收以及 .trellis 其余功能原子项仍待推进。全仓范围保持不变，未宣称全仓或本阶段验收完成。
- 仅新增 F-324 与本进度记录；未改业务源码、配置、迁移、测试，未启动服务、执行 SQL/RPC、运行测试或制造网络断连。

### 2026-10-20 自动任务包、本地缓存与远端回收边界（阶段 5）

- 基线 32255e1c；上轮 F-324 有证据及落账，属进展。本轮完整读取 LocalFileServiceImpl、SidecarFileServiceImpl、FileResourceManager、DmWorkerLauncher 和 AutoExecRService；核对 AutoExecJob 的包下载/复用/终态清理、Console job 删除/结束、RemoteFileService 清理来源与 deleteTemp 引用。
- 新增 F-325（P2）：独立远程 Worker 失败后遗留完整任务包，最终结束、删除 job 或换 Worker 成功均未回收原节点文件。正常成功 finally 会清理，同节点重试成功能回收；不把失败暂存本身一概报错，也不把共享文件系统单机形态直接等同独立 Worker。
- 负结果：Console EDITING 附件有一小时 TTL、十分钟扫描和任务包替换删除，不能报全部附件无限增长。Worker 缓存复用先检查大小及 MD5，不支持“正常重试必然用旧 SQL 包”的推断；下载不匹配重取，正常异常会删除 downloading 文件。MD5 在这里用于缓存一致性，本轮未泛化为攻击者任意篡改漏洞。
- F-114 排队附件过期仍独立成立：Job 心跳不续附件 TTL；本轮不重复编号。打包跨轮次共用文件名与删除时序仍需结合 F-322 深入，不以候选代替确认结论。
- 方案只核对 lockfree-dml PRD R20 与 design 不触碰 sidecar/打包器边界，F-325 按全仓既有功能缺口登记，不要求恢复旧治理设计。测试源码检索未找到包清理专项证据，未运行任何测试、构建、SQL、RPC 或磁盘清理。
- 仅更新两份审查台账；全仓及剩余 .trellis 原子项审查继续，尚未完成。

### 2026-10-20 C6 脱敏方案基线与错误消息双通道（阶段 5）

- HEAD=32255e1c。上轮任务包回收审查有实际证据和落账，属进展。本轮转到 C6，完整阅读 masking-fail-closed 的 prd/design/implement；以当前源码为准，不采信历史 1697/49 用例通过作为本轮验收。完整阅读 DbErrorSanitizer、其测试、MySession/PgSession；聚焦追踪 SQL 错误结果与审计的两条调用链。
- 新增 F-326（P2）：design §7 的“审计净化后前端自动跟随”不成立。真实结果队列/RPC/WsInfoEntity/Open API msgList 不经过 AuditServiceImpl，已知 MySQL/PG 错误中的值仍原样回显。现有纯函数测试只验证净化逻辑，不证明用户出口接入。
- 方案边界明确：NOT_BOUND 放行、root 豁免、有效 spec 零 referer 归 VALID、range 不匹配和脚本 null 保持 ORIGINAL、未知错误形态保守透传均有方案裁决，后续不得作为“本期忘记实现全面拒绝”报告。implement 对 design 的 referer 全禁用措辞有明确偏差说明，按 PRD 红线核对。
- 关联既有项：F-41 的单列 row-mode 重算与 C6 补 doMask 并非矛盾——接入算法不证明输入上下文完整；本轮未重新核完该链，不更改其结论。F-43 的原始二进制下载在 C6 R1/design §1 被明确排除，不能写成 C6 漏改；已有跨权限粒度风险仍需安全裁决，普通导出权限不自动等于敏感原文权限。
- 后续尚需逐项验证 C6 三态解析/合法 skip、算法未知命令、四处豁免审计、用户 cursor 投影等，当前只完成方案阅读和错误回显子链，不标 C6 全部完成。全仓其他模块范围不变。
- 仅新增 F-326 和本进度记录；未修改业务源码、配置、迁移或测试，未执行 SQL、服务、构建或任何测试。

### 2026-10-20 C6 三态绑定、原文授权与部分列豁免审计（阶段 5）

- 基线仍为 32255e1c，继续以 WSL 仓库及 .trellis 为准。核对 SecRulesServiceImpl、SecCheckerRules、共享拒绝入口、查询分析和数据编辑消费方、MaskingAuditUtils；完整读取 SecRulesServiceImplTest，并追踪授权 mapper 与 Worker processRow。重读 C6 PRD，复核 design §5/implement Step 3 的落点边界。
- 三态负结果：两键均空为 NOT_BOUND；新策略失效可回退有效旧策略；有效新策略零 referer 不回退且仍 VALID。无规则时 valid=false 的 identity shell 仍承载 bindingState，查询和编辑器拒绝判断不依赖 isValid，所以不能把空规则壳误判为必然绕过 DANGLING。非整数数字格式的 NumberFormatException 属已有观察，不新增安全绕过结论。
- 授权负结果：listAuthByUser 的短签名虽然没有 label 入参，实现确实过滤 isEffective 与 DM_DAUTH_SENSITIVE，不能报告普通查询权限直接变成原文权限。编辑器完整资源路径遗漏继续归 F-205，不重复编号。root 查询豁免及审计分级按既有方案处理。
- 新增 F-327（P2）：列级授权先单独关闭部分列脱敏，专用原文事件却只在全来源授权时生成。Worker VALUE 模式按列开关输出，未发现下游补记；属于方案落点覆盖不完整，非未授权明文泄露，也不声称无普通 SQL 日志。当前完整链限定 MySQL provenance，PG 未接入问题由 F-308 单列。
- 测试证据边界：13 项绑定测试覆盖三态与双键组合，但没有验证查询/编辑器拒绝后的事件、混合列豁免及真实返回；通用审计字段用例也不等于入口覆盖。历史测试通过数不作为本轮执行结果。
- 后续：C6 未知算法、用户 cursor 投影与合法 skip/自动执行全链仍有待核项；C4/C5/C7 及全仓其他模块继续保留。此轮未宣称 C6 或全仓完成，也不以最高问题编号代替确认缺陷数量或进度分母。
- 仅更新两个审查台账，未改业务源码/配置/迁移/测试，未运行构建、测试、服务、SQL、RPC 或故障注入。

### 2026-10-20 C6 算法归一化与分批游标用户投影（阶段 5）

- 基线 32255e1c；上一轮 F-327 已有闭合证据与落账，属实际进展。本轮完整读取 SenAlgorithm、SenAlgorithmHalfMaskTest，核对 processRow/doCheck/doAlgorithm；追踪 DmlBatch 的 statusMsg、summary、SKIP 证据、sweep 孪生构建、段落库与 groupList 返回。没有运行任何测试。
- 算法负结果：非空未知命令在 chooseAlgorithm 先归一化为 FULL_MASK，再参与列/行规则强度比较；doCheck 的输出经该函数，当前正常链不会将任意短字符串直接交给 substring。dispatcher 的未知分支也返回 FULL_MASK。null 保持抛错是契约，未把它误报成未知命令兜底失败；同强度 HALF_MASK 参数选择沿用既有语义，本轮不额外重定义组合算法。
- 展示负结果：buildStatusMessage 与两侧 summary 的 cursor 均调用同一哈希函数，progressSummary 只有 batches/rows、不含游标。checkpoint/biz_log 原值保留符合功能边界；lastBatchError 写入前已经净化，新增 C8 的通信失败/检查点异常文本亦可见 sanitizer 接入，不沿用早期实现文档中的未扩围观察直接判现状缺陷。尚未据此证明全部错误出口安全。
- 新增 F-328（条件性设计披露风险，非实现遗漏）：SKIP 的 lo/hi 原值经两侧摘要和 execSegments 直接进入工单组响应。初始候选“漏净化”被现行 spec §4.4 和 implement 明确例外否定；保留的是普通详情可见范围与原值取证权限是否等价的安全裁决项，不把方案已选原值保留本身算漏交付。
- 测试边界：26 项算法测试核对了归一化/参数/反射 dispatcher，但不是完整真实查询管道；skip summary 用例只验证 additive key 存在，未证明接口披露权限。哈希碰撞/无盐反推不另报新缺陷，当前句柄定位为展示关联且设计已接受，无证据将其用于身份或执行判定。
- 后续：C6 合法 skip 与自动执行/缓存重读时策略变更边界仍待串联；全仓其他模块及 C4/C5/C7 余项范围不变。本轮未宣称 C6、阶段 5 或全仓已验收。仅更新两份审查台账，业务代码/配置/迁移/测试未改，未执行构建、服务、SQL、RPC 或故障注入。

### 2026-10-20 C6 策略变更与缓存二次读取的三态丢失（阶段 5）

- HEAD=32255e1c；上一轮算法/游标链及 F-328 已形成证据，属进展。本轮核对缓存 Controller→EditorService→RemoteFileService→Worker→配置 RPC→脱敏插件，同时读取策略 force 禁用/删除入口及 mapper，核对原始缓存写入时序。
- 新增 F-329（P1 条件性）：有效策略下产生缓存后，管理员 force 禁用/删除导致 DANGLING；后续正常分页/单元格读取不走查询分析，而配置 RPC 把失效壳折叠成 null，插件解释为 skip 并返回原值。条件与完整链已闭合，不依赖手改元数据库，也不要求用户有导出或策略管理权限。
- 方案核对：C6 明确只在分析期拒绝、sidecar conf=null 不变，因此定位为生命周期覆盖缺口，而非没有遵守局部实现说明。正常新查询会拒绝并不保护旧结果读取。NOT_BOUND、有效零规则、有效旧绑定回退均仍按已裁决语义保留，不混入全面拒绝要求。
- 负结果：文件归属和查询角色检查确实存在；插件缺失会 throw 而不是放行。F-41/F-43 各自根因独立，不重复编号；本项证明的是实际进入 doMask 仍可失守。缓存存原值的依据重新核对，未只引用历史台账结论。
- 测试缺口：三态解析测试不覆盖配置 RPC 的 null-collapse 和缓存用户出口，检索未找到对应直接用例。未执行任何测试/HTTP/RPC/SQL，不使用历史通过数替代端到端证据。
- 后续保留：自动执行、各导出转换器、查询到 worker 开始处理间的变化及历史豁免权限撤销仍待逐项贯通；全仓其他模块继续，不把缓存两出口闭合视为全仓完成。只更新两份审查台账，业务代码、配置、迁移及测试未改。

### 2026-10-20 三格式导出策略时序与 XLSX 列投影（阶段 5）

- HEAD=32255e1c。上轮 F-329 已闭合缓存两出口，属于实际进展。本轮完整读取 JsonFileFormatConvert/FileConvertPlugin/XlsxOption/MsExcelCellWriteHandler，聚焦核对 XLSX/SQL 读取与写出/脱敏方法、公共导出入口、任务派发和 Result.vue 的列配置提交。前端规则重读；未修改前端，不触发改动构建或浏览器复测。
- 扩充 F-329：三格式均从缓存 QueryRequest 进入同一配置 RPC/null-collapse 链，导出前或中途策略失效会返回原值；JSON 逐行、XLSX/SQL 分批 begin 的粒度意味着同一文件可前后不一致。此扩展与原始二进制下载 F-43 区分，不重复开问题编号。尚未把自动执行等未核路径记为完成。
- 新增 F-330（P2）：XLSX 先筛选 header 再按全量 meta.size 取 header.get(c)，合法取消勾选列且存在导出行时确定越界；前端完整 columns 数组传递已核实。显示名查源 metadata 和注释输出索引保留为修复联动注意点，未未经验证扩成额外安全漏洞。
- 负结果：三格式总开关为 true 时插件缺失均抛错，不是完全漏调用脱敏；SQL 对被掩码值修改类型为 String，不能套用 F-47 的 JSON 裸数字问题。exportResult 的普通导出权限/文件归属检查存在，不能描述为匿名任意导出。
- 测试缺口：未找到 plus-file-convert 测试类；未执行转换、创建文件、下载、浏览器、构建或数据源操作。缺少三格式的策略中途失效和 XLSX 选列矩阵动态证据。
- 仅更新两份审查台账，业务代码/配置/迁移/测试未变；全仓审查仍未完成，继续保留自动执行、缓存原文豁免撤销及其余模块范围。

### 2026-10-20 自动执行结果配置与任务日志用户出口（阶段 5）

- HEAD=32255e1c，实际路径仍为 WSL /home/myan/open-cdm；不使用 Windows 工作目录副本。承接上轮三格式导出/XLSX 已确认结论，继续核对自动执行请求分析、模板配置、包内字段、Worker 结果消费及错误日志返回；重新核对 C6 PRD 的用户面净化与取证原文保留边界。
- 新增 F-331（P2）：fillRequestConfig 只加载在线配置，后台分支取不到 taskMax，导致自动执行实际固定使用 3000 行/200 MB/4 MB/1 MB 兜底。配置 provider 的按名称筛选与 Worker 消费已串联，非单凭变量名推断；不把结果读取上限误称为 DML 修改行数限制。
- 扩展 F-326：最终失败的原始 Error 消息经 taskFailMessage→biz_log→autoExecLog 返回普通工单日志；普通用户投影没有净化，不能把内部日志留原值直接等同安全的用户出口。租户校验问题沿用 F-16，不新增重复编号；此净化缺口读取本人工单同样存在。
- 脱敏负结果：自动执行分析只 skip REWRITE，MASKING/LINEAGE 仍开启；每条请求复制分析后的列及 usingValueProcess，不能报告为整体跳过脱敏。默认 cacheResult=false，消费循环只累计 ResultCount、收集 Error，不把 ResultSet 提供给用户；尚无证据将 F-329 直接扩为自动执行结果行泄露。权限撤销/策略快照仍需按真实出口继续核查。
- 测试边界：配置相关检索未发现 taskMax 专项覆盖；未运行测试、构建、服务、SQL、HTTP/RPC 或故障注入。不用纯函数/历史通过数替代运行链验收。仅修改两份审查台账，未改业务源码、配置、历史 migration 或测试。
- 后续仍包括 C4/C5/C7 的未核原子项与全仓其余功能；本轮只收尾上述两条执行链，不宣称 C6/全仓完成，不把最高编号 F-331 当作独立确认缺陷总数或完成率。

### 2026-10-20 缓存原文权限有效期与发布 GHOST 降级异常窗口（阶段 5）

- 当前 HEAD=32255e1c；上一轮 F-331 与 F-326 出口扩展已落账，属实际进展。本轮核对原文授权有效期、撤销落库、查询豁免开关序列化及分页/长字段读取全链，随后转入 C7 发布路由；完整读取 C7 PRD/design，对照 manifest 构建、段派发、override、GHOST 启动与数据库后置操作。
- 新增 F-332（P2 条件性设计风险）：旧缓存保留查询时的原文豁免，授权到期或撤销不改变后续读取。C6 明确允许豁免查询按原值读取，因此不误称明确要求漏实现；需要裁决授权期限是否约束未来缓存交付。已下载数据不可追回与服务端尚未交付内容分开，未无条件扩成跨用户/无限期泄露。
- 新增 F-333（P1 条件性）：GHOST 启动后的任务回读或 manifest/stmt 写回异常被宽泛 catch 当成 launch failure，有合法 route override 时可改派 DIRECT，未先确认旧迁移停止。事务持续失败不必然双执行，明确限定短暂语句失败后可继续提交形态；远端独立进程不受本地事务回滚保护。MySQL 路径已串联，PG 不适用 GHOST 双执行结论。
- 负结果：submitTask 失败已有 closeQuietly 补偿，正常缺能力且尚未启动时的 override 是明确设计，均不报错；段类型未知会 fail-closed，AUTOEXEC 直发按 stmtRange/stmtIndex 筛选并保留全局序号，未发现因本次读取而可认定的整段 fallback。prepareRetry 保留 SUCCESS 段，不能声称重试无条件重跑全部段。
- 验证缺口：现有 GHOST 测试覆盖能力失败→未启动→DIRECT，以及提交追踪任务失败→close 调用，未证明启动后落库故障时执行器互斥。缓存授权生命周期组合测试未找到直接覆盖。未运行构建/测试/SQL/服务/进程/故障注入，仅更新两份台账。
- 后续：C7 剩余 gate/段回调 attempt 身份与失败恢复、C4/C5 余项、全仓其他模块继续；旧 GHOST 回调是否可污染重试段目前仅见可疑接口形态，尚未闭合触发链，不记录为确认缺陷。本轮不标 C6/C7 或全仓完成。

### 2026-10-20 发布 GHOST 重试活跃守卫与旧追踪任务代次（阶段 5）

- HEAD=32255e1c；上轮 F-332/F-333 已落账，属实际进展。本轮闭合上轮保留的旧回调候选：读取 GhostAsyncTask 完整实现、AsyncTask、ScheduleExecutor 的 Delay 再调度、工具会话删除、release 重试/段回调，并对照工单侧 assertNoActiveBody 与相关测试片段。
- 新增 F-334（P1 条件性）：运行中的首段 GHOST 没有 AUTOEXEC job，可经有权限的 retryStmt API 进入重建；旧会话成功关闭并不取消旧追踪任务。新段提交后旧任务观察 session-missing，缺少 sessionId/taskId 的失败回调可把新 EXECUTING 段写成 FAILED；新迁移后续成功又被终态守卫跳过。没有把关闭失败或并行双进程作为必须前提。
- 方案/去重：C7 M2.8 沿用旧 stmt 守卫，O-C7-4 已列旧快照双 retry 风险；本项新增的是明确可达的 GHOST 活跃检查遗漏与跨执行代次回写。与 F-84 同库后继乱序、F-333 启动后异常降级 DIRECT 分开。AUTOEXEC 回调确实按 jobBizId 匹配，工单重试确实检查非终态 GHOST/DML_BATCH，不泛化为所有链都无保护。
- 前端只做定点检索，当前按钮在 FAILED 才显示；没有通读或修改前端，未把 API 可达风险描述为普通页面运行中就能点击。本轮未进行浏览器测试。
- 测试缺口：重复回调测试覆盖已 SUCCESS 状态，session-missing 测试 mock 接收端，重试测试验证 FAILED 段清理；这些分立用例没有证明 A→B 重建后旧 A 回调被拒绝。未运行任何测试、SQL、服务、RPC、重试或故障注入。
- 仅更新两份审查台账；全仓目标保持，C7 其余生命周期/并发项和其他阶段仍未完成。后续继续核对发布重试锁序与 sweep 的事务/状态交接，不以本条证据代表整条发布链已验收。

### 2026-10-20 发布补偿跨事务锁所有权与旧结论修正（阶段 5）

- HEAD=32255e1c；实际仓库仍为 WSL /home/myan/open-cdm。对照 C7 implement M2.7，串联审批扫描入口、外层 release/stmt FOR UPDATE、独立 bean 的 REQUIRES_NEW、内层各终态写入、MyBatis 同数据源事务管理及测试构造。
- 新增 F-335（P1）：外层持 stmt 行锁并等待内层新事务；内层更新同一 stmt 等待外层释放锁，终态补偿可反复超时。已明确正常 GHOST 完成但 hook 写回失败的入口，不依赖数据库篡改或假设原子事务半提交；只读活跃探测和全终态外层聚合不误报。
- 修正 F-288：此前只看到内层没有推进便推断完整链缺失，范围过宽；调用方实际有锁定复读、redrive 和聚合。撤回该 P1 判断，保留补偿提交后逐语句终态事件的 P2 条件性缺口，并标明当前还受 F-335 阻断。同步改写历史进展条目，保留修订原因。
- 测试证据仍仅静态：现有直接 new 服务与 mock mapper 的测试不建立真实 Spring 事务和 MySQL 行锁，不能验证该互等。没有启动测试、构建、数据库、服务、HTTP/RPC 或故障注入；仅修改两份审查台账。
- 全仓审查未完成；最高编号 F-335 不是有效缺陷总数或覆盖率。后续继续发布重试锁序/旧快照与工单侧补偿的真实锁边界，再覆盖其他尚未闭合的功能原子项。

### 2026-10-21 发布并发重试旧快照与工单补偿锁范围（阶段 5）

- HEAD=32255e1c，用户未跟踪文件范围不变。上轮 F-335 与 F-288 修订已落账，属实际进展；本轮检查 retry 的读取/状态 CAS/gate/重置/获取 release 锁全顺序，并对照 O-C7-4 已知观察项。
- 新增 F-336（P1 条件性，映射既有 O-C7-4）：release 初始 EXECUTING、失败 GHOST 段、双请求同时通过 gate 时，后到请求的无条件 UPDATE 与旧 RR manifest 可覆盖先到请求的新绑定，再次启动。明确 PARTIAL_FAILED 状态 CAS 及 AUTOEXEC 唯一作业约束的不同边界，不把所有双击重试都写成必然双执行；与 F-334 旧回调污染分开。
- 工单侧负结果：ChangeApprovalHandler 只锁 approval 行，queryByTicketId 是普通 SELECT；TicketSegmentService.repairGroupUnderLock 与 GhostGroupCompletionService.probeGhostGroupUnderLock 的直接组终态写入不更新外层持有的 approval 行，不能将 F-335 发布侧 stmt 行锁冲突直接推广。其 RR 外层聚合可能下一轮才能看见修复，代码注释明确为接受的下一周期收敛。段派发/afterCommit 的间接调用与其他锁边界尚未全闭合，不宣称整个工单补偿无缺陷。
- 已核测试仍为直接 new/mocks，没有真实双事务快照覆盖；本轮未运行测试、构建、服务、SQL、API 或故障注入，仅更新两份审查台账。
- 全仓目标不变且未完成。后续继续工单补偿内层的段派发/提交后钩子是否间接触及外层锁，以及发布重试与回调锁序；各项需区分确认问题、既有设计裁决和验证缺口。

### 2026-10-21 工单补偿提交后通知与 IM 失败协议（阶段 5）

- HEAD=32255e1c；上一轮 F-336 已落账，属实际进展。本轮继续 TicketSegmentService 的 advance/dispatch/告警注册，完整读取 AlertPushService、ImSenderServiceImpl、DingTalkMsgSendSpi 和 MsgSendResult，并核对 .trellis 的 best-effort/direct-send 契约。
- 新增 F-337（P2）：钉钉非零 errcode 正常返回 MsgSendResult.failed，告警调用方不检查，通用发送记录仍是 TODO，业务拒绝缺少失败可观测性；网络异常有 error 日志，不混称全部静默。pushAlert=true 是 accepted，不将它误报为已送达。
- 新增 F-338（P2 条件性）：工单补偿内层 afterCommit 同步 IM HTTP，外层 approval 锁尚未释放；慢渠道会延迟同工单回调与操作。与 F-335 内外层同一行写冲突不同，也不误称最外层提交后仍持有自身锁或主 dispatcher 必然被阻塞。
- 负结果与边界：AUTOEXEC startJob 只推进作业状态，不直接获取 approval 锁；工单 GHOST/批量派发入口写 group 并委托启动，快照采集读取 pair/ds、写 schema，已读路径不支持直接复制 F-335。事务内启动远端 GHOST 的回滚孤儿窗口已有明确接受说明，本轮不作为新问题重复登记；间接执行体、并发锁序及快照异常路径还需后续专项核验。
- 测试仅阅读：手动调用 afterCommit 的 mock 测试不覆盖真实嵌套事务锁，也未验证 failed 返回值。没有执行测试、构建、SQL、HTTP、通知、服务或故障注入；仅修改两份台账。全仓目标仍未完成，最高编号 F-338 不作为有效缺陷总数或完成率。

### 2026-10-21 发布重试与其他库组完成回调的锁循环（阶段 5）

- HEAD=32255e1c；上轮 F-337/F-338 已落账，属实际进展。本轮核对发布重试→段派发取锁、正常 AUTOEXEC 完成→全语句锁定聚合、Worker 消息重报、首次启动状态转换和单回调锁顺序测试。同步更新台账首页日期，未改变全仓范围。
- 扩展 F-336，不新增编号：release 初始 EXECUTING 时重试先锁 stmtA 后取 release；另一库组 stmtB 完成回调先锁 release 后锁全 stmt，可与前者形成循环。最小例使用 A 无旧 session/job，排除其他资源锁干扰；与 F-335 的挂起父事务自阻塞不同，这里是两个独立并发事务的反向锁顺序。
- 负结果：首次 startExecution 和初始 PARTIAL_FAILED 重试都有 release 状态 UPDATE，不能把它们都写成 stmt-first；Worker reportMessage 失败后保留列表重报，不能把死锁牺牲的回调说成必然永久丢失，也没有证据宣称数据库 SQL 会因消息重报重复执行。
- 验证缺口：已有 Mockito InOrder 只约束单个回调的 release-before-stmt，没有真实并发 retry；补充真实双事务受控交错与回滚/重报验收要求。本轮没有运行测试、SQL、服务、API 或制造死锁。
- 仅更新两份审查台账。全仓审查仍进行中，后续继续尚未闭合的跨入口 job/parent 锁边界及其余功能原子项；最高编号保持 F-338，不把补充证据计为新增独立缺陷。

### 2026-10-21 工单路由标志核验与重提估算空值语义（阶段 4/5）

- HEAD=32255e1c；上轮 F-336 锁顺序补充已落账，属实际进展。继续工单补偿时核对 GhostRouteFlags 的实际宽化语义及提交/重提写入，随后沿重提路径追踪预计行数、风险摘要、MyBatis 更新策略和详情/表单读取。
- 负结果：DML_BATCH-only 并未因 ghostRouteFlags 的旧命名被扫描入口遗漏。buildGhostRouteFlags 与 rebuildGhostRouteFlags 均经 hasRoutedMark 同时接纳 GHOST/DML_BATCH；提交与重提序列化 ticketInfo，DmlBatchRoutePrecheckTest 745 起和 859 附近存在对应断言。分段入口也使用 hasRoutedSegment。此项不新增缺陷；并不以这些 mock 测试证明整个补偿事务已通过运行验收。
- 新增 F-339（P2）：重提新预检全部未知时 updateById 不清 expected_affected_rows，旧 SQL 的数字与新 rowsEstimated=false 并存；单组即可触发，区别于 F-116 漏组汇总。核对 C3 的 NULL 语义与 PRE_INIT 无条件更新差异；评级不升级是明确设计，不误报。
- 读取出口确认详情 VO，审批表单仅在该轮实际生成/预览时受影响，External 重提不新建审批的边界保留。已检查 PG INSERT 行数估算与 UPDATE/DELETE 不支持的差异；MySQL 估算失败降级也可触发。
- job/parent 锁的其他间接交错尚未全部闭合，本轮不凭名称或局部普通读新增并发问题。测试仅阅读，没有执行构建、SQL、服务、接口、审批或浏览器；仅更新两份审查台账。全仓目标未完成，最高编号 F-339 不作为独立确认缺陷总数或覆盖率。

### 2026-10-21 退回修订与在飞组终态回调（阶段 4/5）

- HEAD=32255e1c，工作区业务源码无 diff。上一轮 F-339 已落账，属实际进展；本轮对照 return-revise v1/v2 方案，检查退回守卫、重提父状态要求、v2 TASK_START 状态投影、JOB_FINISH 汇总和 failExecution 最终 mapper。
- 新增 F-340（P2）：A 失败/B 仍执行时可由 WAIT_EXEC 退回 REVISION；B 正常完成后汇总无父状态条件，将工单写回 EXEC_FAIL，正在修订的用户提交被拒。无需双重重提或异常 SQL；方案把 WAIT_EXEC+FAILED 概括成聚合窗口，漏掉仍在飞组，属于方案与跨流程不变量不足。
- 边界：不把 External 重提沿用原审批的明确设计报告为未实现；传统 OA approIdentity 在重提后如何处理仍是候选，尚需核对已停用渠道、存量路径和实际实例恢复，未贸然新增绕审批结论。F-340 不推断浏览器草稿必然丢失，也不把工单平台层问题局限为 MySQL GHOST。
- 测试缺口：退回成功用例使用单 FAILED 组，完成汇总测试没有 REVISION 交错；补充运行中/暂停/排队与全终态矩阵，以及真正事务下的退回/回调/重提验收。仅静态审查，未执行测试、SQL、API、服务、审批或浏览器。
- 仅更新两份台账；全仓审查仍未完成。后续继续修订状态相关的作业生命周期和其他未闭合功能项，最高编号 F-340 不作为独立有效缺陷总数或完成率。

### 2026-10-21 存量直连 OA 重提身份与旧审批结果（阶段 4）

- HEAD=32255e1c；上一轮 F-340 已落账，属实际进展。本轮闭合上轮保留候选，核对显示层渠道弃用与运行链分离、重提字段、人员/process 更新、调度创建条件、详情刷新和钉钉真实状态映射。
- 新增 F-341（P1 条件性）：存量直连钉钉 SQL 修改重提后保留 approIdentity，不创建新实例；正常刷新旧 COMPLETED 实例可把新内容推进 WAIT_CONFIRM，缺少新 OA 内容审批。不是 External D5 的明确沿用审批路径，不把隐藏下拉选项当成运行链已关闭。
- 负结果：重提确实重跑预检、重建人员、重置本地 APPROVAL；这些不能建立新的外部实例。刷新只推进待确认，仍需后续确认，未宣称刷新直接执行 SQL。审批人 RETURN 限 Internal，不妨碍执行失败后的 owner/DBA returnTicket 路径触发本例。
- 验证缺口：既有重提测试只 mock 人员与 process，缺少旧实例刷新/新实例建立的组合验证；按 MySQL/PG 公共审批层与各直连 provider 分开列验收。未访问外部平台、发送消息、运行服务/测试/SQL，仅更新两份审查台账。
- 全仓目标保持未完成；最高编号 F-341 不是独立确认缺陷总数或完成率。后续仍需核对未覆盖的 provider 回调生命周期及其他功能原子项。

### 2026-10-21 直连审批重复完成刷新与执行态回退（阶段 4）

- HEAD=32255e1c；上一轮 F-341 已落账，属实际进展。本轮完整读取钉钉 Stream 入口、实例定位 mapper，核对 refresh/apply/handler 及详情操作状态，复核 phase9 幂等研究和 ApprovalSyncIdempotencyTest。
- 新增 F-342（P1 条件性）：同一 SQL 无需重提，确认派发后重复/迟到 COMPLETED 刷新即可把 WAIT_EXEC/RUNNING 写回 WAIT_CONFIRM；远端读取前后的终态竞态也缺锁内重验。与 F-341 跨修订旧身份复用分开登记；不声称已证明 SQL 重放。
- 测试/方案纠偏：两次 handler 调用之间没有状态推进的“写同值”测试不足以证明跨生命周期幂等；promotion CAS 不保护工单行。External 命令路径已有阶段守卫、刷新前已终态有 early-return，均作为已存在的保护记录。
- 钉钉 handler 未提供 ownerUid 但 mapper 在 null 时省略过滤，故不能误报该字段遗漏必然让回调查不到工单；未证明外部实例 ID 碰撞，不扩为跨租户漏洞。updateActivity 的乱序取消处理仍留待独立闭合。
- 仅修改两份审查台账；未运行构建/测试/SQL/服务、发送回调或访问外部平台。全仓审查未完成，最高编号 F-342 不是独立确认缺陷总数或覆盖率。

### 2026-10-21 直连审批活动取消的重复与乱序处理（阶段 4/7）

- HEAD=32255e1c；上一轮 F-342 已落账，属实际进展。本轮核对 updateActivity 完整分支、活动状态转换、context 行锁/更新、钉钉 CANCEL 映射、Stream ACK 和 getLastInfo 对取消任务的过滤。
- 新增 F-343（P2）：首次 CLOSE 移除 RUNNING task 后，重复 CLOSE 在 originTask=null 分支空指针；Stream 返回 LATER。明确“父活动行存在、仅子任务已被移除”的合法场景，不依赖缺失 process 或数据损坏。
- 边界：不夸大为整单一定失败/供应商无限重投/全部事件阻塞；实例级同步独立存在。建议修复缺失 CLOSE 幂等时同时验证迟到 RUNNING 不复活，不能只加空判断结束协议审查。
- 现有幂等测试关注实例回调而非任务取消，未检索到相应组合覆盖。本轮未执行测试、构建、SQL、回调、服务或外部请求，仅更新两份台账。全仓目标仍未完成，最高编号 F-343 不代表独立确认缺陷总数或完成率。

### 2026-10-21 审批全量同步的缺席活动与详情一致性（阶段 4/7）

- HEAD=32255e1c；上轮 F-343 已落账，属实际进展。本轮串联钉钉 CANCELED 过滤、平台 map 按键覆盖、父终态处理及活动 VO 转换。
- 新增 F-344（P2）：一个活动所有任务取消后不再返回 map 键，平台不清旧 context；父单已取消仍可能返回活动 RUNNING。同活动尚有未取消任务时 map 存在的覆盖路径不误报，不扩大为父审批结果/SQL 执行错误。
- 与 F-343 的增量 CLOSE 异常独立；定期同步存在不等于活动级删除语义完整。旧快照覆盖新回调的并发交错尚未专项闭合。
- 时间解析看到字面量 Z 且无秒的 SimpleDateFormat，但尚缺当前 SDK/外部实际格式与运行时区证据，不登记为确认问题。一次台账写入因 UNC 超时失败，读取确认文件未变后重试。
- 仅更新两份审查台账，未运行测试、构建、SQL、服务、浏览器或外部调用。全仓目标未完成，最高编号 F-344 不代表有效缺陷总数或完成比例。

### 2026-10-21 全量审批快照与实时活动回调的覆盖竞态（阶段 4/7）

- HEAD=32255e1c；上轮 F-344 已落账，属实际进展。本轮闭合此前保留的旧快照候选：读取远端实例详情后仍逐个查用户，期间增量回调可独立提交；平台随后不比较新旧便整段覆盖 context。
- 新增 F-345（P2 条件性）：旧 RUNNING 快照覆盖已提交/ACK 的完成状态、时间和意见。增量 canUpdate 有终态保护，但全量写入绕过；活动行锁只序列化数据库写，不能证明远端快照仍新鲜。选择父实例仍 RUNNING，排除 F-342 父状态回退作为触发前提。
- 边界：后续同步可能修复，不宣称永久丢失、真实 OA 决策被撤销或 SQL 重复执行。F-344 缺席活动与本项陈旧覆盖是两种对账缺口，测试需分别覆盖。
- 现有实例级幂等测试不涵盖实时事件与快照交错；未运行测试、SQL、HTTP、服务或浏览器。仅更新两份台账，全仓审查保持未完成；最高编号 F-345 不作为独立有效缺陷数或完成率。

### 2026-10-21 钉钉 Provider 半启动恢复与手工测试秘密（阶段 1/4/7）

- HEAD=32255e1c；上轮 F-345 已落账，属实际进展。本轮完整检查 ApprovalStarter 启停调用、钉钉 Provider 双缓存/Stream 启动异常边界以及测试性质。
- 新增 F-346（P2 条件性）：API 缓存先发布、Stream 后启动，启动失败留下 OR 状态误报与直接 start 跳过；配置 stop→start 可以恢复，SDK 异常后的实际资源残留列条件风险，不宣称一切故障均不可恢复。
- 新增 F-347（P1 条件性）：已跟踪的手工钉钉测试含硬编码应用秘密及 token 打印。已确认源码存在、未确认凭据有效性；台账不复制秘密，不进行外部验活，不擅自轮换或改历史。类级 Ignore 只阻止常规执行，不消除源码暴露。
- 不将登录 Provider 的 F-215 事务内停启问题直接套到审批：ApprovalStarter 此处 catch 启动异常并继续，其后果和恢复路径单独记录。测试未提供半启动异常覆盖。
- 仅更新两份台账，未改业务/测试代码、未构建或运行服务/SQL/SDK/外部请求。全仓目标未完成，最高编号 F-347 不是独立有效缺陷总数或覆盖率。

### 2026-10-21 直连审批创建成功后的预测与本地登记失败（阶段 4/7）

- HEAD=32255e1c；上轮 F-346/F-347 已落账，属实际进展。本轮核对创建实例→节点预测→handler 建活动→登记 identity 的顺序、异常分类、取消入口与无法关联回调的 ACK 行为。
- 新增 F-348（P2 条件性）：远端实例已返回 ID，独立预测接口失败后 ID 未落库，治理工单 FAILED 而远端待办孤立。不依赖创建结果未知，也不扩称自动重复创建或 SQL 双执行。与 External bridge F-77 分开。
- 测试只模拟 SPI 整体成功/失败，未覆盖创建已成功的后置故障；补充已知成功/未知/未创建三态及登记/取消恢复验收。普通治理 handler 的失败链已闭合，其他审批类型需按其 handler 继续核对。
- 仅更新两份审查台账，未调用外部平台、运行测试/SDK/服务/SQL。全仓目标仍未完成，最高编号 F-348 不作为独立确认缺陷总数或完成率。

### 2026-10-21 飞书主动事件通道与公共审批调度启动隔离（阶段 1/4/7）

- HEAD=32255e1c；上轮 F-348 已落账，属实际进展。本轮转入飞书，完整读取 FeishuApprovalStreamHandler、FeishuClient，重点检查自有 WsClient 的启动/重连/消息处理、WsListener、关闭入口及 ApprovalStarter 调用顺序。
- 新增 F-349（P1 条件性）：首次地址发现持续失败进入默认同步无限重连，阻止公共 ApprovalTaskScheduler 启动。明确 async init 不阻塞 Spring 返回、ClientException 直接抛出和已有其他 Console 的边界，不扩大为所有断线都拖死全平台。
- 负结果：飞书通过主动 WebSocket 收事件，不能仅凭 doWithoutValidation 就报告公网未验签；本轮没有完成整个传输信任边界审计。飞书创建实例前先查模板/节点，不直接套用 F-348 钉钉“创建后预测失败”的具体顺序。
- 其他待核：飞书 WS 关闭期间重连、handler 安装窗口、分片缓存并发和旧连接回调代次尚未全闭合，继续保留。已有手工关闭流程不能替代故障隔离测试。
- 仅更新两份台账，未运行测试、SDK、服务、SQL 或外部请求。全仓目标未完成，最高编号 F-349 不代表有效缺陷总数或完成率。

### 2026-10-21 飞书启停就绪窗口与事件 ACK（阶段 4/7）

- HEAD=32255e1c；上轮 F-349 已落账，属实际进展。本轮核对 WS 异步接收、业务 handler 的安装/解绑、EMPTY 回调、帧 Response(200/500) 和定期同步的恢复边界。
- 新增 F-350（P2 条件性）：连接接收早于 handler 安装、停止解绑早于连接关闭，窗口内事件可由 EMPTY 吞掉却返回 200。网络正常亦可触发，区别于 F-349；同步可恢复但不是可靠即时消费。
- 关闭代码确实设置 autoReconnect=false、inited=false 并 shutdown executor/HTTP，不能报告完全没有清理。已经进入的 reconnect 循环不检查这些标志，及旧 WebSocket 回调是否覆盖新连接尚需继续核对，未把候选直接变成确认资源泄漏。
- 仅修改两份审查台账；未运行测试、构建、服务、SDK、SQL 或外部请求。全仓仍未完成，最高编号 F-350 不代表独立确认缺陷总数或完成率。

### 2026-10-21 飞书事件分片并发组装（阶段 7）

- HEAD=32255e1c；上轮 F-350 已落账，属实际进展。本轮检查每帧入线程池、combine 缓存读改、完整消息派发与 ACK，核对缓存全部使用点。
- 新增 F-351（P2 条件性）：并发首片初始化覆盖导致已收片丢失；已有缓存的最后两片可各自领取完整消息并重复派发。限定多分片有效事件，未证明实际生产分片频率；不夸大为单片普遍失败、永久丢消息或 SQL 双执行。
- 缺口是自有 WsClient 组装协议，线程安全 Cache 不代表数组和复合操作线程安全。既有手工关闭测试不能证明分片并发正确。首次台账补丁因工具输入语法错误未执行，随后以正确补丁重试。
- 仅更新两份台账，未运行测试、构建、SQL、服务、SDK 或外部请求。全仓目标仍未完成；最高编号 F-351 不是独立有效缺陷数或完成率。

### 2026-10-21 飞书异步握手与重连失败交接（阶段 4/7）

- HEAD=32255e1c；承接 F-351，核对 connect 的异步成功边界、onFailure 的 isReconnecting 提前返回、ping 空连接分支、Provider 缓存健康判断及启停恢复入口。对照 .trellis/tasks/10-09-dingtalk-approval-bridge/design.md §7，存量直连仍属应审范围。
- 新增 F-352（P2 条件性）：异步握手快速失败先于重连 finally，失败回调被忽略但调用线程以提交成功退出，造成无连接、无后续重试；明确晚失败仍会重试、同步地址发现失败属 F-349、定期审批对账可缓解、stop→start 可恢复。
- F-347 补充飞书手工 main 测试中的同类硬编码凭据证据，git ls-files 已确认跟踪；不另编号，不复制凭据、不验活，不把 probe 占位符或 main 误报为常规自动测试。
- 仍待核：onClosing 的 super 行为与 SDK 关闭握手、旧连接回调误关新连接的具体可达交错、关闭时已进入重连循环的终止性。本轮没有把这些候选直接登记为已确认 bug。
- 仅更新两份审查台账，未改业务/测试/配置，未构建、运行服务、SDK、测试、SQL 或外部请求。全仓目标未完成；最高编号 F-352 不代表独立有效缺陷数或覆盖率。

### 2026-10-21 飞书服务端关闭握手与心跳恢复（阶段 7）

- HEAD=32255e1c；上一轮 F-352 已落账，属实际进展。本轮读取现有 Gradle 缓存 oapi-sdk:2.7.1 jar 的字节码，核实上一轮保留的 onClosing 父类行为，不执行 SDK、不下载依赖。
- 新增 F-353（P2）：父类 onClosing 空实现，服务端先行 Close 时项目不回复关闭帧；SDK 读取循环正常退出，但 onClosed 所需的本地 Close 未发生。明确应用心跳没有 PONG 超时，默认协议级 ping 未启用；后续写异常可能恢复，不扩大为所有连接永久泄漏。
- 已核 SDK onReadClose、loopReader、writeOneFrame、RealWebSocket$1.onResponse 及 Builder 默认配置；首次含 $ 的类名被 WSL shell 展开，只读命令重试改用 --exec 后取得正确内部类，未产生文件修改。
- 待核：已进入重连循环在禁用/停止后的终止性，以及旧连接回调代次的具体交错；没有把未闭合候选计为确认缺陷。存量直连仍按 .trellis 10-09 design §7 纳入覆盖，未缩减全仓目标。
- 仅更新两份台账，未改业务/测试/配置或依赖，未构建、运行服务/测试、执行 SQL 或外部请求。全仓审查未完成，最高编号 F-353 不代表有效缺陷总数或完成比例。

### 2026-10-21 飞书停止期间在途重连的取消语义（阶段 7）

- HEAD=32255e1c；上一轮 F-353 已落账，属实际进展。本轮闭合停止时已有 reconnect 的候选，核对回调线程、sleep 中断、循环条件、Provider map 移除、HTTP 清理及同步执行的 SDK 字节码。
- 新增 F-354（P2 条件性）：停止不终止旧重连循环，旧任务仍可发起同步地址发现。使用已运行 Provider 的断线重连场景，区别于 F-349 初次启动阻塞；有限重试只是继续剩余尝试，长期残留限定负数配置与持续失败，不泛称每次关闭都无限泄漏。
- SDK RealCall.execute/Dispatcher.executed/cancelAll 确认关闭异步 executor 和取消当前请求不会阻止未来同步请求，因此不能用现有 shutdownNow 反驳该路径。未执行 SDK 或发起真实请求。
- 旧连接迟到回调误清新连接仍缺具体可达交错，暂不编号；后续应继续核对并转入其他未覆盖 Provider 功能，不能把数项生命周期问题当作整个插件或全仓审查完成。
- 仅更新两份审查台账，未修改源码/配置/测试/依赖，未构建、运行测试/服务、执行 SQL 或外部请求。全仓目标未完成，最高编号 F-354 不是有效缺陷总数或完成率。

### 2026-10-21 飞书审批状态查询与用户信息降级（阶段 4/7）

- HEAD=32255e1c；上一轮 F-354 已落账，属实际进展。本轮由 WS 生命周期转向创建/查询/取消/模板订阅 API，闭合 getLastInfo→姓名补全→callApi 异常转换→平台状态迁移的路径。
- 新增 F-355（P2 条件性）：用户不存在的预定降级捕获原始异常，但内层已包装为 ThirdPartyApiException，导致整个状态查询失败；周期同步仍走同一路径。限定实际返回预定错误码、工单尚未本地终态，不宣称所有离职用户必然阻断。
- 同根模板错误 catch 也不可达，作为 F-355 补充；内层已映射 1390002，不误报该码完全无处理。创建实例前已有模板/节点查询，未把钉钉创建后预测失败 F-348 原样套用。
- 待核：模板订阅解除的多环境/在途实例引用关系、节点列表裁剪的供应商契约、其他状态枚举。旧 WS 代次候选仍未闭合，不作为确认缺陷。
- 仅更新两份审查台账，未改业务/测试/配置，未构建、运行测试/服务/SDK、执行 SQL 或外部请求。全仓目标未完成，最高编号 F-355 不代表有效缺陷总数或覆盖率。

### 2026-10-21 飞书模板共享订阅与环境参数生命周期（阶段 4/7）

- HEAD=32255e1c；上一轮 F-355 已落账，属实际进展。本轮闭合环境 bind/unbind→useTemplate→模板级 unsubscribe，检查删除模板列表的同类路径、权限入口与周期同步恢复。
- 新增 F-356（P2 条件性）：单个环境/用途解绑直接取消应用级模板订阅，没有其他配置及在途工单引用保护；A/B 共享同模板即可触发，不依赖网络失败。区分取消订阅与取消审批，周期查询可补回，不宣称永久丢单或 SQL 重复。
- 读取 SDK 请求结构确认只有 approvalCode，无 envId/实例维度；只读静态检查未确认实际外部投递延迟。现有已跟踪测试未检索到对应订阅引用覆盖。
- 后续待核节点列表截取、状态枚举和其他 Provider；WS 旧代次候选不强行编号。仅更新两份台账，未改业务/配置/测试，未构建、运行服务/测试、执行 SQL 或外部请求。全仓目标未完成，最高编号 F-356 不代表独立有效缺陷总数或完成率。

### 2026-10-21 飞书授权表单多行映射与实际授予范围（阶段 2/4/7）

- HEAD=32255e1c；上一轮 F-356 已落账，属实际进展。本轮读取表单转换及状态枚举，沿授权表单发现串联环境分单、原单保存、远端载荷、审批通过和 appendUserAuth 执行。
- 新增 F-357（P1）：各行共用同一批可变 child，序列化全部显示最后一条，但落库执行使用原始完整申请；确认同环境多条合法申请可达，不把问题降为纯 UI 重复，也不夸称无审批直接授权。
- 状态枚举的空值/未知值与节点列表减二截取仍需供应商有效输入契约，不能仅看可能 null 或数组位置就定性 bug；本轮没有把这些候选编号。表单截断长度同样未凭猜测判失败。
- 未检索到该飞书表单转换的单测；补充逐行载荷与真实授权范围一致性验收。仅更新两份审查台账，未改业务/测试/配置、未运行测试/服务/SDK、未执行 SQL 或外部请求。全仓审查未完成；最高编号 F-357 不作为有效缺陷总数或覆盖率。

### 2026-10-21 企业微信审批 Provider 首轮业务链检查（阶段 4/7）

- HEAD=32255e1c；上一轮 F-357 已落账，属实际进展。本轮读取企微 Provider 创建、表单、查询、取消、回调入口，以及 WechatApi/Client 的异常转换与缓存。
- F-355 扩展至企微：60111 离职用户降级被内层包装截断，仍可阻断实例结果应用；手机号、实例、模板错误的外层特化分支同根失效。按既有根因合并，不新增编号。
- 负结果：企微授权明细逐行创建 TextValue/列表，没有飞书共用 child 的同一错误；回调调用密码学校验入口，不能仅因公网回调就报告未验签。企微 useTemplate 为 no-op，不能套用飞书 F-356 订阅误解除。
- 待核：节点只取首个 subNode 与供应商多审批人契约、取消不支持时平台入口行为、手工 token 与 SDK 缓存身份、timer 和 SDK 资源生命周期。没有把尚未核实的依赖行为记作确认缺陷。
- 仅更新两份台账，未改业务/配置/测试，未构建、运行服务/测试、执行 SQL 或外部调用。最高编号仍为 F-357，全仓目标未完成，本轮补充证据不计作新的独立缺陷。

### 2026-10-21 企业微信登录客户端计时器与手工测试凭据（阶段 1/7）

- HEAD=32255e1c；上一轮 F-355 的企微扩展已落账，属实际进展。本轮闭合登录取 token→newTimeout 启动 timer→Provider stop/close 未回收路径。
- F-39 补充 WechatClient：默认非 daemon worker 启动后直到 stop 才退出，超时任务执行完亦持续；明确必须已有取 token 排期，不能将未启动 timer 或审批专用 client 直接报告为活线程泄漏。不重复编号，分别记录不同组件线程配置与验证要求。
- F-347 补充 Git 跟踪的 WechatTest 工厂硬编码 secret 证据，确认类级 Disabled；不复制值、不验活、不擅自轮换。
- token 缓存 secret/agentId 两种调用需进一步核实 SDK 使用方，不能仅凭参数名断言无效 token 重试清错缓存；多审批人及取消入口仍待核。
- 仅更新两份台账，未修改源码/配置/测试，未运行构建、服务、测试、SQL、登录或外部请求。最高编号仍为 F-357，全仓审查未完成。

### 2026-10-21 企业微信 SDK 缓存契约反证与关闭分支界定（阶段 1/4/7）

- HEAD=32255e1c；上一轮已扩展 F-39/F-347，属实际进展。本轮读取现有 wecom-objects:1.2.9 jar 的 AbstractTokenApi、TokenInterceptor 字节码；只反汇编，不执行 SDK、不下载依赖。
- 排除候选：SDK AbstractTokenApi.getToken/clearToken 都使用 corpId+agentId；WechatClient.retryCall 的 40014 分支也清这一键，因此不能据手工 getAccessToken 的 corpId+secret 参数宣称 SDK 重试清错缓存。TokenInterceptor 在 42001 响应（header/body）时会 clearToken、关闭旧 response 并重新请求，不能将 WechatCache 无本地 TTL 直接认定为 SDK 令牌永不过期且永不恢复。手工登录 HTTP 路径与 SDK 路径需要分开核对。
- 关闭分支已界定：详情 canClose 只看工单状态/用户身份；closeTicket→cancelAllProcess 会跳过 FINISH 阶段，cancelProcess 的 APPROVAL 分支还要求 stageContext 非空且非 Internal，cancelApprovalInst 再要求 approIdentity 非空，才会进入企微固定“不支持关闭”异常。因此不能报告所有企微 close 都必败，也不能反向假定本地关闭一定已取消远端实例。
- 下一步需要沿具体建单/阶段上下文写入核实上述组合可达性，并确定平台预期究竟是本地关闭还是必须远端撤销；暂不将候选编号。证据：ApprovalControlServiceImpl.java:474-483；ApprovalFlowServiceImpl.java:102-134,319-365；ApprovalProviderServiceImpl.java:363-379；WechatApprovalProviderSpi.java:333-335；.trellis 10-09 bridge design §7 的存量保留边界。
- 本轮无新增确认缺陷，完成一项反证并缩小一项验证范围，最高编号仍为 F-357。只更新本进度台账，未改业务/配置/测试，未运行测试/服务、SQL 或外部调用；全仓目标仍未完成。

### 2026-10-21 企业微信取消限制闭合与多审批人记录（阶段 4/7）

- HEAD=32255e1c；上轮完成 SDK 缓存反证并落账，属实际进展。本轮继续关闭路径并检查多审批人 DTO 与详情转换。
- 关闭候选界定：createProcess 为 APPROVAL 写入非空 JSON；正常企微授权单已创建远端实例且仍 WAIT_APPROVAL 时，关闭可进入不支持分支并回滚。wechat_zh_CN.properties 明确要求到企微关闭后刷新，故不将远端取消能力缺失本身报告为 bug；canClose 未表达该能力限制为体验/契约完善点。审批已 FINISH 或尚无实例 ID 的分支不同，不泛称所有企微工单都无法关闭。
- 新增 F-358（P2 条件性）：一个节点只取首个子审批人，造成多人的会签记录漏失；SDK 明确提供 ALL/OR/SEQ 与每人的 spYj/speech/sptime。父实例状态单独映射，不夸大为自动错误放行。记录逐人投影、节点聚合与排序变化的回归要求。
- 仅读取当前源码及本地 SDK 元数据，未执行 SDK/测试/网络或 SQL；仅更新两份台账。全仓审查未完成，最高编号 F-358 不代表独立有效缺陷总数或完成率。

### 2026-10-21 企业微信回调信任边界与机器人正文编码（阶段 4/7）

- HEAD=32255e1c；上轮 F-358 已落账，属实际进展。核对 callback controller→验签/解密/corpId→租户实例查询→远端结果刷新，读取 WXBizJsonMsgCrypt 完整实现。
- 负结果：签名、接收企业 ID 校验以及 puid 查询过滤存在，不能直接报告匿名伪造或跨租户修改。VerifyURL 不消费 nonce/时效，但回调会查询真实远端结果；合法重复回调进入 F-342 同一 meta=null 状态迁移路径，不另算新根因。证据：CallbackController.java:94-132；WechatApprovalCallbackSpi.java:46-99；DmApprovalMapper.xml:489-505；ApprovalProviderServiceImpl.java:148-156,382-416,449 起；WechatApprovalProviderSpi.java:233-260。
- 新增 F-359（P2）：机器人正文直接替换进 JSON 引号，正常多行退回通知生成非法载荷；与 F-337 失败结果忽略独立。对照 .trellis 09-13 通知研究，补充逐字符载荷验收。
- 首次补丁因工具输入语法错误未执行，随后重试。仅更新两份台账，未改业务/配置/测试，未运行测试/服务、发送回调/IM 或执行 SQL。全仓目标未完成，最高编号 F-359 不代表有效缺陷总数或覆盖率。

### 2026-10-21 三种机器人请求编码与配置测试边界（阶段 7）

- HEAD=32255e1c；上轮 F-359 已落账，属实际进展。本轮完整读取钉钉/飞书消息适配器和 DmImServiceImpl，核对公共 JsonUtils、配置测试文案及删除机器人的 DAO 更新。
- F-359 补充单行测试消息盲区：实际退回通知含换行，固定测试消息不含，配置测试成功不是业务载荷正确的证据。测试入口检查 success=false，不能将 F-337 的忽略失败结论泛化到这里。
- 编码负结果：钉钉使用 OapiRobotSendRequest.Text.setContent，不存在企微同一处手工 JSON 拼接。飞书外层使用标准 Jackson 序列化，外层 JSON 不因正文换行而直接损坏；但 content 为字符串且内部手拼 text JSON，没有 JsonRawValue/自定义序列化。机器人 webhook 对 content 的对象/字符串契约尚未在本地资料闭合，保留协议疑点，不把外层双重编码径直定为确认 bug。
- 配置负结果：deleteImById 后调用名字为 disableByOwnerAndImId 的 mapper，实际只 SET enable_msg=0，不会禁用整个 flow；不能仅凭方法名报告发布流程被误停。非事务的两步操作故障一致性仍是待核边界，不把没有事务注解直接当成确定业务破坏。
- 依据：FeishuMsgSendSpi.java:createRequest/RequestContent；DingTalkMsgSendSpi.java:textMessage；JsonUtils.java:35-58；DmImServiceImpl.java:add/update/delete/test；DmChangeFlowMapper.xml:426-438。未调用外部文档/API、未执行测试或构建，仅更新两份台账；全仓目标未完成，最高编号仍为 F-359。

### 2026-10-21 机器人编辑的秘密保持与测试草稿契约（阶段 6/7）

- HEAD=32255e1c；上轮补充 F-359 测试边界，属实际进展。本轮读取前端规则及 im/form.vue，串联路由表单值→API→controller→service→mapper，并检查只读返回转换。
- 新增 F-360（P2）：secret 不回显但编辑保存无条件发送空值，mapper 覆盖原密钥；普通改名即可触发，明确 force 引用检查及无签名机器人边界。
- 新增 F-361（P2）：编辑测试带 imId 后后端全面回填旧配置，当前草稿未被测试却显示结果；新增页测试走不同分支。补充实际请求目标/签名材料与草稿版本一致性验收。
- 权限负结果：add/update/delete/test 要求 DM_IM_MANAGE，读取及更新 owner 过滤存在，不将上述问题归为跨租户越权。前端没有任何改动，因此不运行构建/浏览器，也不新增复测流程文件。
- 仅更新两份审查台账，未改业务/配置/测试，未运行测试/服务、发送消息或执行 SQL。全仓目标未完成，最高编号 F-361 不代表独立有效缺陷总数或覆盖率。

### 2026-10-21 机器人只读列表的 webhook 凭据边界（阶段 2/6/7）

- HEAD=32255e1c；上轮 F-360/F-361 已落账，属实际进展。本轮检查 IM 列表 UI、VO 转换、角色权限标签、查询作用域与各发送适配器的凭据使用。
- 新增 F-362（P1 条件性）：DM_IM_READ 即取得完整 webhook，包含外部发送凭据；secret 不回显不能保护 URL 内的 token/key。远端有签名/IP 等附加限制时直接发送能力受限，不称匿名/跨租户或 SQL 执行绕过。
- 前端列表新增/编辑/测试/删除控件没有本地权限条件，但后端管理权限仍有效，不把按钮可见误报为成功越权写入；路由最终权限补全还需独立核对。普通只读响应披露问题不依赖 UI 导航是否可达。
- 补充接口级脱敏与编辑保持语义的联合验收，避免修复列表泄露后使 F-360/F-361 更难处理。未检索到对应 VO/列表组合测试。
- 仅更新两份台账，未改业务/配置/测试，未运行浏览器/测试/服务、未调用接口/外部机器人或 SQL。全仓目标未完成，最高编号 F-362 不代表有效缺陷总数或完成率。

### 2026-10-21 IM 路由权限与配置测试结果生命周期（阶段 6/7）

- HEAD=32255e1c；上轮 F-362 已落账，属实际进展。本轮检查全局/附加路由守卫、父布局、表单输入与测试结果、HTTP 转换及历史表结构。
- 修正 F-360 细节：页面空字符串经 transformRequest 变为 null，允许落库；飞书此时跳过签名而非空串签名。核心清空缺陷保持，历史 migration 仅读取未修改。
- F-361 补充新增页/编辑页草稿变更后沿用旧测试结果；测试 loading 不阻止修改输入。F-285 补充 IM 路由与按钮缺少 READ/MANAGE 区分，后端仍拒绝越权管理。按同根合并，不新增编号。
- 未将未证实的 route component 复用写错目标直接编号；已核布局无 keyed router-view，但还需明确导航交错与视图身份证据。本轮无前端源码变更，不执行构建/浏览器。
- 仅更新两份台账，未修改业务/配置/测试，未运行测试/服务、外部请求或 SQL。最高编号仍 F-362，全仓审查未完成。

### 2026-10-21 Git 集成配置更新与并发验证（阶段 4/7）

- HEAD=32255e1c；上轮台账纠偏/扩展完成，属实际进展。本轮转入 SCM controller/service/mapper、devops/form.vue 和 DmScmServiceImplTest。
- 负结果：SCM 空 token 保留旧值，测试仅补空字段、不覆盖用户新值，不能套用 IM F-360/F-361 的具体后端缺陷；URL 更改禁用关联 flow 是显式实现，测试亦确认此行为，不按 IM 语义误报。
- 新增 F-363（P2 条件性）：并发 URL+token 与 token-only 更新分别验证旧快照、无 CAS 合并写出未验证的新组合。事务仅保证各自提交，不能保证跨请求的验证绑定。现有单请求 mock 测试不覆盖。
- SCM 对已有秘密跨目的地址继承为显式测试行为，是否应限制需结合管理权限产品语义，不直接套用只读 SSH 凭据使用风险。GitLab API 已禁自动跨源重定向，也不能据可配置地址就宣称重定向泄露。
- 仅更新两份台账，未改业务/配置/测试，未运行测试/服务/SQL、未调用 Git 或外部仓库 API。全仓目标未完成，最高编号 F-363 不代表独立有效缺陷总数或完成率。

### 2026-10-22 GitLab 分页、目录校验与归档验证证据（阶段 4/7）

- HEAD=32255e1c；上一轮 F-363 已落账，属实际进展。本轮读取 GitlabApiClient 列表/分支/目录/HTTP 分支、GitlabArchiveService 全文、离线 Provider 测试及真实环境 smoke，追踪下载调用方 watchdog。
- 已核保护：PAT 放 PRIVATE-TOKEN 头；禁自动重定向后只跟随同 scheme/host/port 且最多 5 次；429/502/503/504 最多额外 2 次重试，等待有 10s 上限且中断重新置位；响应 try-with-resources 或重试前关闭。归档固定 SHA、不接受分支名，拒绝脚本路径经过子模块；输出 normalize 后 startsWith(root)，拒绝选中路径内 symlink；压缩 1GiB、解压累计 2GiB、单 SQL 50MiB、文件数量 10000 的限制存在，按读取字节累计而非仅信任 Content-Length。
- 已核测试范围：离线测试覆盖项目 ID/命名空间、URL 规范化、PAT 不入 URL、版本、单页精确分支、单页目录、坏树响应、有限重试和跨源拒绝、基本归档/Zip Slip/symlink。真实 GitLab 测试显式依赖环境变量，检查读取与目录，不下载归档；不读取环境秘密、不执行任何测试，不宣称集成已通过。
- 验证缺口：多页/10000 边界、X-Next-Page 缺失/非法/重复游标、大小上限与中断/截断 ZIP、非根脚本目录真实归档布局、失败清理、LFS/submodule 实际仓库行为未被所读测试覆盖。当前分页只信任 X-Next-Page，无单调性判断；异常服务器重复游标风险暂列边界 concern，未证明正常 GitLab 返回该值，不直接编号为生产必现问题。
- 下载 watchdog 在流读取/解压块间调用，但路径树预检/HTTP 等待前未调用；调用方依赖该回调续约 dm_change.version/schedule_time。需继续结合 ChangeScheduleServiceImpl 的领取间隔和旧执行体防护核实风险，不能仅凭暂停回调就断言双执行。SQL 扫描与计数均大小写归一，未发现大写 SQL 后缀契约冲突。
- 本轮完成具体保护与测试范围核对，无新增确认缺陷，最高编号仍 F-363。仅更新本进度台账，未改业务/配置/测试/迁移，未运行构建、服务、SQL 或外部仓库请求。全仓审查未完成。

### 2026-10-22 CICD 下载续约与跨节点领取锁边界（阶段 4/8）

- HEAD=32255e1c；上一轮明确保护/测试范围并落账，属实际进展。本轮串联 scanner→claim→Spring action bean→doCommonAction 更新→下载 watchdog→mapper。
- 新增 F-364（P2 条件性）：普通 INIT 动作事务跨下载持行锁，其他 Console 读取旧已提交调度时间后在扫描线程同步 UPDATE 等待，阻塞本轮后续工作。明确是等待/超时风险，不是已经证明的双执行，单节点本地 set 保护仍存在。
- 修正候选方向：watchdog 暂停并不自动证明已被接管；本动作前置 UPDATE 的行锁提供重要排他保护。INIT_SNAPSHOT 无同一事务注解，需分开核查。按 flowUid 共用 tempPath（不含 change/attempt）已经定位，但不同变更并行可达性尚未完成，不把路径相同直接编号。
- 建议验证采用真实两连接事务与可控离线 provider，不能用仅方法调用断言替代锁行为。仅更新两份台账，未改业务/配置/测试，未运行测试/服务/SQL/外部请求。全仓目标未完成，最高编号 F-364 不是有效缺陷总数或完成率。

### 2026-10-22 CICD 初始化快照的原子性与失败恢复（阶段 4/8）

- HEAD=32255e1c；上轮 F-364 已落账，属实际进展。本轮完整读取 INIT_SNAPSHOT action、创建入口、基线 mapper、UTF-8 读取函数及下游差异算法，检查事务注解继承/调用边界。
- 新增 F-365（P1 条件性）：无事务的先删后插基线替换，固定提交中一个非法 UTF-8 文件可留下空/部分基线；重试不恢复旧值，后续缺失文件被按新 SQL 纳入差异。限定后续审批/执行仍独立，不称已确认 SQL 双执行。
- 普通 INIT 与快照事务不同，F-364 行锁反证不能套用至快照。快照 lockStatus=true 与 queryUnlockedChange 过滤进一步说明已有未完成变更查询不等价于基线发布门禁；多快照并行及共享 temp 竞态仍待独立核对。
- 已有 CicdSqlFileUtilsTest 证明作者考虑编码拒绝，但不覆盖快照更新失败原子性；建议完整候选校验+短事务发布，不把外部下载放进长锁事务。仅更新两份台账，未修改业务/测试/配置，未运行测试/服务/SQL/外部请求。全仓目标未完成，最高编号 F-365 不代表有效缺陷总数或完成率。

### 2026-10-22 重复快照触发与 GitLab 临时文件所有权（阶段 4/7/8）

- HEAD=32255e1c；上一轮 F-365 已落账，属实际进展。本轮闭合前几轮保留的共用 tempPath 候选：快照插入时 lockStatus=true 导致门禁漏看，同节点按 changeId 去重不能阻止同流程多快照并行。
- 新增 F-366（P1 条件性）：不同 commit 的快照共用固定 ZIP，A 完成下载后 B 覆盖、A 再打开可读取 B 内容却保留 A commit 身份；finally 清理也会干扰另一下载。明确需要交错且仅闭合 GitLab，不泛称所有 provider 或立即执行错误 SQL。
- 读取 migration 确认 change commit 索引非唯一、receipt 唯一键不覆盖直接快照 insert；没有修改历史 migration。无需并发两个触发请求，第一次提交后再次触发仍可创建在途快照，随后下载才需并行交错。
- 与 F-365 无事务的失败破坏不同，本项可在两份合法归档下发生，需独立 attempt 文件所有权和流程级快照发布协议。仅更新两份台账，未改业务/测试/配置，未执行测试、文件下载、SQL 或外部请求。全仓目标未完成，最高编号 F-366 不代表有效缺陷总数或覆盖率。

### 2026-10-22 CICD 差异插入块顺序与 SQL 边界（阶段 3/4）

- HEAD=32255e1c；上轮 F-366 已落账，属实际进展。本轮读取 diffAlgorithm/diffKeepLastAppend、完成阶段基线替换及 REVIEW→SQL 文件→审批消费者。
- 新增 F-367（P1 条件性）：多个 INSERT delta 被逆序且无块分隔拼接，产生顺序改变或行注释吞语句；本地依赖字节码确认 getDeltas 的 source.position 升序。限定多处新增，单末尾追加不误报；若仅允许尾追加应拒绝非法形态而非静默产出。
- ChangeActionForFinish 的基线删除+insertFromChangeItems 在 REQUIRED 内，与 F-365 快照无事务不同，不重复报告同一原子性缺陷。修改/删除的产品支持范围及跨目录同名文件排序仍待契约核对。
- 仅更新两份台账；未执行生产算法、测试、服务、SQL 或外部请求。全仓目标未完成，最高编号 F-367 不代表独立有效缺陷总数或完成率。

### 2026-10-22 CICD 审批创建事务与关联失败重试（阶段 4/8）

- HEAD=32255e1c；上轮 F-367 已落账，属实际进展。本轮完整检查 ChangeActionForApproval 创建链、consumer 回调事务边界、附件/阶段独立事务和调度 catch。
- 新增 F-368（P1 条件性）：this.createApproval 绕过事务代理，附件/阶段失败可留下半工单；建单后关联/WAIT 异常可使调度重试创建第二份完整工单。两类窗口按建单一致性问题合并，修复必须包含后置关联，不只移动一个事务注解。
- 反向 handler 确实核对 TICKET item 的当前 ticketId，不能误称旧工单必然覆盖最新 change；该保护并不取消旧工单。后续是否执行仍受审批约束，不夸大成无审批双执行。
- 已有 F-111 缓存文件并发准备问题本轮未重复编号；此处缺陷不依赖它，独立附件读失败/关联写失败即可。仅更新两份台账，未改源码/配置/测试，未运行服务、测试、SQL 或外部请求。全仓目标未完成，最高编号 F-368 不代表有效缺陷总数或覆盖率。

### 2026-10-22 CICD 审批建单的跨 Console 代次隔离（阶段 4/8）

- HEAD=32255e1c；上一轮 F-368 已落账，属实际进展。本轮继续核对 scheduler 5 秒资格窗口、APPROVAL action 领取后无续约、关联删除条件和最终 CAS 返回值。
- F-368 补充无异常并发路径：A 暂停、B 领取并建单到 WAIT、A 恢复创建第二工单并覆盖 TICKET 关联，最终旧版本 UPDATE 返回 0 被忽略。区分 F-364 的 INIT 事务行锁；不把所有 action 一概归为同一锁行为。
- 细化已有反向 ticketId 保护：保护不能约束无代次的关联写入，正确 B 的回调可因迟到 A 覆盖而失配；未宣称无审批执行或已验证 SQL 双写。修复需将创建、关联与 owner/attempt 一起原子收敛。
- 仅更新两份台账，未改业务/配置/测试，未执行测试/服务/SQL 或外部请求。最高编号仍 F-368，补充同根证据不计新增独立缺陷；全仓审查未完成。

### 2026-10-22 CICD 迟到异常与失败计数的代次边界（阶段 4/8）

- HEAD=32255e1c；上轮 F-368 并发补充已落账，属实际进展。本轮闭合 doChange catch→重新读取当前 version→increTryTimes→FAILED，以及快照 watchdog 拒绝旧版本后的异常上抛。
- 新增 F-369（P1 条件性）：旧快照任务失权后失败，异常收敛却使用新代次版本；在旧次数达阈值时可回退 B 已提交 FINISH。限定无外层事务的快照与跨 Console，独立本地目录即可，不依赖共享 ZIP 或数据库报错。
- 未达阈值只确认失败计数/诊断污染，不泛称每次迟到异常都改终态。阈值是否应计首次尝试与重试次数不凭配置名称新增 off-by-one 问题，记录实际旧值比较作为可达条件。
- 仅更新两份台账，未改业务/测试/配置，未执行测试、服务、SQL 或外部请求。全仓审查未完成，最高编号 F-369 不代表有效缺陷总数或完成率。








### 2026-10-23 审查范围调整与查询结果导出/下载链路第一轮（阶段 2/3 继续）

- 用户指示：CICD（GitLab 链路）与 Flyway 迁移逐条核对暂时挂起，当前无相关功能改造；阶段 4 的 CICD 未覆盖候选与阶段 8 的其余迁移脚本逐项移出当前队列，已完成的 F-364~F-369 结论保留不动。HEAD 复核 32255e1c。
- 本轮覆盖数据导出/下载链：QueryEditorController.exportResult/downloadResult 的 ownership+角色双检、DsQueryEditorServiceImpl.resultSetFileSaveAs、RemoteFileServiceImpl submit/clear、worker ResultSetRServiceProvider.convertFile/doConvertFile、NotifyRServiceProvider 状态回写、清理链路对导出产物与非法行处理。
- F-370/F-371 原先误记为新增独立缺陷，2026-10-23 复核后合并到既有 F-44：异步转换完成/拒绝均早于状态行插入，已有 F-44 描述。F-08 已覆盖 Pending+文件存在无法进入容量清理候选的后果。保留原编号的更正记录以供追溯，不计入新增缺陷数。
- 更正 F-371 影响：dm_exec_file.file_uri 列为 NOT NULL，池拒绝返回 null 后，插入行会先发生约束错误，不会留下 NULL-uri 垃圾行，也不会到达控制器 createFileUri(null)；旧文所述“参数错误”与“永久垃圾行”撤回。
- 更正脱敏结论：ImplResultSetRowsBuild.receiveRow 在 doMask 前把 JDBC 原值写入内部结果缓存；downloadResult 可直接下载该缓存，既有 F-43 仍成立。转换器侧另有掩码处理，不能用这一事实推论普通下载安全。
- 已确认的局部边界：downloadResult 读取 DB fileUri 而非用户输入，downloadFileName 仅入审计，Content-Disposition 用 DB 侧 originalFileName；doConvertFile 拒绝覆盖已存在目标文件；loadFilesByWorker 对 URI 解析异常逐行跳过，不中断整轮清理。
- 边界记录（不编号）：downloadResult 仅在流式传输成功后写 DOWNLOAD_QUERY_RESULT 审计，断开的下载无审计记录；resultSetFileSaveAs 的 dstFileName/autoName=false 分支当前唯一调用方未使用。
- 仅更新两份台账，未改业务/配置/测试，未执行构建、测试、SQL 或外部请求。全仓审查未完成，最高编号 F-371 不代表有效缺陷总数或完成率。下一阶段优先：数据编辑与模拟数据（阶段 3）、慢 SQL/告警事件链（阶段 6）。

### 2026-10-23 台账复核与模拟数据增量执行（阶段 3 继续）

- HEAD=32255e1c，范围仍按用户要求暂缓 CICD 和 Flyway 迁移逐条审查。复核既有 F-43/F-44/F-08 后确认上一轮 F-370/F-371 是重复编号，已标为“合并 F-44”；F-08 已覆盖 Pending 导出文件不进容量清理。保留编号和更正说明供追溯，后续统计独立缺陷必须排除 F-370/F-371。
- 撤回上一轮“worker 结果文件落盘在 doMask 后、导出继承脱敏内容，下载安全”的错误结论：receiveRow 先把原值写入 RowStorage，doMask 仅处理返回给客户端的行；普通 downloadResult 可读内部原始缓存，既有 F-43 的 P1 脱敏绕过成立。导出转换器是否掩码应按各格式逐项核对，已有 F-46/F-47 等问题。
- 更正上一轮池拒绝路径：dm_exec_file.file_uri NOT NULL，返回 null 后插入先失败，不可能形成 NULL-uri Pending 垃圾行，也不会走到 createFileUri(null) 的参数报错。拒绝被映射为数据库异常这一影响仍属于 F-44。
- 核对 FakerController.preview→FakerServiceImpl.dataPreview→FakerTools.preview→FakerTable.buildPreview：预览通过列种子 generatorData 生成新旧值，不调用 DataLoader.loadSomeData/readData，不读取数据库原始样本；此预览路径未发现“原始样本脱敏”问题。仍有 F-57 的 execute 对目标数据源和表权限缺失，预览入口的元数据与权限边界待继续检查。
- 新增 F-372（P2）：增量 UPDATE/DELETE 的 WHERE 全由随机种子生成，预设的 RandomQuery 数据加载器没有被 Action 调用；零行命中仍以 executeBatch 结果数组长度增加“成功/影响行数”统计。MySQL/PG 正常运行时可能显示更新/删除成功但目标表无变化。已检查默认 WHERE=KeyCol、TypeProcessor 种子来源及现有测试未覆盖该统计/表状态矩阵。
- 本轮只更正审查台账并增加 F-372，未修改业务源码或测试，未执行构建、测试、服务、SQL、浏览器或外部请求。阶段 3 仍进行中；下一步继续 Faker 任务退出/资源释放及 Stage 6 慢 SQL/告警事件链。

### 2026-10-23 慢 SQL 云客户端生命周期与实例映射（阶段 6 继续）

- HEAD=32255e1c；本轮对照 `.trellis/tasks/archive/2026-09/09-16-tencent-slow-sql/prd.md` 的 R1/R3/R5 与 design §3，走查 SlowSqlController 三入口、SlowSqlServiceImpl 的实例列表/映射/凭据读取/SDK 请求/异常解析、DbbrainClientProvider 缓存和 SlowSqlServiceTest。CICD 与 Flyway 迁移逐条审查仍按用户指示暂缓。
- 新增 F-373（P2）：SDK client 缓存仅以 region+SecretId 为键，系统配置轮换同一 SecretId 的 SecretKey 后请求仍使用旧 client，旧密钥失效时慢 SQL 持续鉴权失败。`clearCache` 无生产调用，现有测试 mock Provider 未覆盖轮换。
- 新增 F-374（P2）：实例列表只要求腾讯云实例 ID，缺地域的映射仍展示；实际列表/建议请求统一要求双字段，选中该项后必失败，与 PRD R3 不符。
- 既有问题未重复编号：F-02 已覆盖接口无数据源租户/权限过滤，F-04 已覆盖负 offset；F-260/261 已覆盖前端排序事件与实例切换的响应串用。局部正常路径：sortBy/orderBy/limit 有服务端白名单与范围校验；时间窗恰 7 天被拒；SDK AuthFailure/LimitExceeded 等有统一异常映射；这些均已有相应单测，本轮未运行。
- 剩余：慢 SQL 云请求超时/重试与资源占用的实际 SDK profile、无效时间格式错误映射、前端分页和优化建议连续点击的浏览器行为、告警事件全链及保留清理。仅更新两份审查台账，未改业务源码/配置/测试，未启动服务、连接云或运行测试。全仓审查仍进行中。

### 2026-10-23 告警事件查询与场景化 IM 推送（阶段 6 继续）

- HEAD=32255e1c；核对 RdpAlertEventController→RdpAlertEventLogServiceImpl→DmMonAlertEventLogMapper 查询链、建表时间精度、AlertPushService 场景化推送及现有 AlertPushServiceTest。F-01 已覆盖读取 uid=null 的跨用户暴露，F-337 已覆盖 IM 业务失败结果被忽略；本轮不重复编号。
- 新增 F-375（P2）：事件查询以 gmt_create DESC、同时间 ID ASC 排序，翻页却用 id<startId，表时间只有秒精度。同秒三行分页会重复低 ID 并漏高 ID；与授权问题独立。未找到该端点的专项分页测试或当前前端调用，故用户界面实际暴露范围待确认，后端 API 的契约缺陷已由 mapper 确认。
- 负结果/范围：ListAlertEventsFO 将 pageSize 限于 1..MAX_PAGE_SIZE，startId 限非负；告警事件写入服务的 sendUids 分支可逐 uid 建行，但仓内未查到生产 save 调用点，不能把旧 event log 与 AlertPushService 场景化 IM 推送误当成一条完整投递流水线。场景化推送已经用 afterCommit 隔离事务回滚，机器人按 puid 查询且过滤 enable；业务拒绝结果不被消费见 F-337。
- 剩余：告警事件真实生产来源与清理策略、旧 event log 是否仍为活跃功能、场景化推送重复触发/失联恢复、各 IM Provider 返回契约。仅更新两份台账，未运行服务、数据库、测试或外部 IM 发送；CICD/Flyway 仍按用户指示暂缓，全仓审查继续。

### 2026-10-23 MySQL/PostgreSQL 连接与会话生命周期（阶段 7 继续）

- 已追踪 MySQL/PG `DsFactory` 建连及会话参数设置、`RdbSessionFactory` 返回对象后的异常清理、`DefaultRdbSession` 执行/取消/结果接收、`AbstractDsSession` 状态机与 `SessionAgent` 任务收敛。新增 F-376：两种驱动建连后、封装成 `DsObject` 前的未捕获初始化异常均缺连接关闭；新增 F-377：MySQL 取消线程提前清 executing 且吞掉 abort 错误。`SessionAgent` 仍有独立执行状态守卫，普通 API 是否可并发插入新查询未证实。
- 去重：MySQL 取消信号提前复位、部分结果误成功见 F-35；PG `setSavepoint` 前置失败被上层吞掉见 F-87；commit/rollback 错误吞掉见 F-31。`DefaultRdbSession.execQuery` 末尾的状态刷新失败同属 F-87 所述“执行/后置异常没有失败协议”的传播缺口，`rdbCancelSignal` 未复位是其附带后果，未单独编号。PG 保存点回滚/释放异常被吞的具体后果仍需真实 PG 故障注入，不凭静态代码另立结论。
- 局部负结果：MySQL `Driver.connect` 正常返回为 Connector/J 的连接实现，当前不以强转为必现缺陷；`RdbSessionFactory.newSession` 失败会关闭已取得的 `DsObject`，与 F-376 的建连工厂内部窗口不同。尚未核完全部 `getMoreResults`、分页/字节限额、所有方言 session 与前端结果终态。
- 本轮仅维护两份台账，未改业务源码/配置/测试，未运行构建、服务、SQL、浏览器或外部请求。CICD 和 Flyway 逐项审查继续暂缓，全仓审查尚未完成。

### 2026-10-23 MySQL/PostgreSQL 多结果与结果文件边界（阶段 2/7 继续）

- 核对 `RdbSessionSpi.createQueryRequest` 默认启用 `fetchMoreResult`，`DefaultRdbSession.handleRs` 对 `getMoreResults`/更新计数循环、三种接收模式、行数与字节限额、worker 结果写入及前端结果行数。发现 F-378：实际结果文件溢出异常来自组件包，worker 捕获的是 utils 包同名异常；配置字节上限触发后不能按设计置 `fetcherOverflow` 并给 Warn，而转为查询 Error。该结论限启用缓存且触及文件上限，尚需 MySQL/PG 动态验证各写入位置和文件清理。
- 本轮曾怀疑溢出行导致 `fetchCount` 虚增，核对异常实际类型后撤回该推断：真实组件异常不会进入 worker 的“吞异常后继续”分支，不能把虚增行数当作已证实问题。另确认 `fetchMoreResult=true` 为 RDB 默认配置，当前未发现常规多结果被固定跳过的证据；多结果实际驱动行为及不同接收模式仍需验证。
- 只维护两份审查台账，业务源码及测试不变；未执行构建、测试、数据库或浏览器操作。CICD/Flyway 逐项审查继续暂缓，全仓审查仍进行中。

### 2026-10-23 查询结果前后端分批契约与失败收尾（阶段 2/9 继续）

- 基线 HEAD=32255e1c 未变。新增 F-379：合法配置 onlineResultCacheCapacityMegaByte=0 会令普通查询使用 PAGE_FULL；后端每 30 行分批，前端逐批覆盖结果，31 行只保留最后一行。已追到配置范围、请求填充、worker 分批、消息转换、SqlViewer 更新；不同于 F-264 的 Open API 跨结果混合。
- 新增 F-380：ResultSet 中途读取/写缓存失败时，局部行 builder 没有失败收尾，DefaultResultBuilder.finished 也不释放其 storage；外层 finally 仍发成功 FinishReceive，Console 把 query 下文件写 Ready。F-378 的“缓存进入失败清理”旧描述撤回并替换为实际行为。F-36/F-08 分别是 flush 吞错和 Pending 回收，与本项区别记录。
- STREAM 候选待补可达性：SqlViewer 对 rowSetStream 用累计 streamData.length-30 反复 slice，Result.getCellValueMeta 又给已裁剪数组加累计偏移；getCellRowNumber 对 STREAM 则直接用屏幕行号。这可能错配长字段/掩码元数据，但本轮未找到正常 UI 发起 STREAM 的入口，不升级为新独立缺陷。后续应先定位实际调用方/数据源是否会强制该模式，再决定产品影响。
- 验证边界：读取了 frontend/AGENTS.md，未修改前端，未执行浏览器、构建、测试或 SQL。所检索 frontend/tests 与 tests/frontend 未找到 PAGE_FULL 分批/STREAM 元数据用例，仅作为覆盖缺口线索。后续继续结果文件格式、无缓存大小限制、多结果集及其他页面；CICD/Flyway 仍暂缓，不能用本轮结果表示全仓完成。

### 2026-10-23 二进制缓存保真与长字段复制（阶段 2/9 继续）

- HEAD=32255e1c；读 ResultFileReader、ResultSetInputStream 的 NULL/header/stream/字符偏移逻辑，核对 ResultSetRServiceProvider 的分页/单元格消费与 MySQL/PG 类型映射。新增 F-381：Bytes 的 readAsString 忽略 NULL 标记，把 SQL NULL 变为空字符串，实时首屏与后续缓存页不一致。基础 readBytes 正确保留 NULL 不能证明包装层正确。
- 新增 F-382：complete 表示源缓存完整，普通长字符串虽仅展示前缀仍为 true；Result.handleCellCopy 却仅在 !complete 时补取，导致正常长值复制为前缀并提示成功。后续需覆盖长字段详情弹窗、hex 字节 offset 与字符 offset 区分、多块加载的停止条件。
- 局部负结果：String readAsString 检查 NULL，跳过 offset 与读取 length 都经 Reader 使用字符单位，并持续读取余数来计算 moreSize；本轮不因 UTF-8 多字节就断言此字符串接口按字节错位。二进制使用字节 offset 是不同契约，前端是否换算需继续核对。
- 验证缺口：cg-utils ResultSetTest 仅基础流，同名组件包没有本地 src/test；检索未找到 ResultFileReader.readAsString 的端到端测试，不代表外部测试不存在。只维护两份审查台账，未改源码、运行构建/测试/浏览器或 SQL；CICD/Flyway 继续暂缓，全仓尚未完成。

### 2026-10-23 二进制详情分块续读（阶段 2/9 继续）

- HEAD 仍为 32255e1c。新增 F-383：MySQL BLOB/VARBINARY 与 PG bytea 的实时预览按十六进制显示，每个原始字节变为两个字符；home 单元格详情弹窗却用已展示字符数作为后端原始字节流的 offset。已追踪结果表发事件、home 自动补取、Console 权限/服务透传、worker 文件读取与 IOUtils 字节 skip，确认 D 字节预览后会从 2D 字节处续读。
- 与 F-381/F-382 区分：F-381 是二进制 NULL 在缓存读取变空串；F-382 是复制按钮跳过完整缓存长字符串的补取；F-383 即使直接打开详情且缓存存在也会缺失二进制中段或加载失败。文本 String 走 Reader 字符偏移，不把这个问题扩展到文本 Unicode。
- 验证缺口：未运行 MySQL/PG 数据库、浏览器或文件读写测试；需覆盖 D+1 到 2D 的跳过超尾、>2D 的静默缺段、分页首屏/后续页与长值分块。仍只维护两份审查台账，业务源码、配置和测试没有改动；CICD/Flyway 按用户要求继续暂缓。

### 2026-10-23 单元格详情关闭与异步响应代次（阶段 9 继续）

- 基线 HEAD=32255e1c。已读 `frontend/AGENTS.md` 的审查/测试约束及 `tests/frontend/sql/query_result_grid.md`，核对 Result.vue 事件入口、home 详情弹窗的打开/关闭/自动与手动补取/复制链、后端返回对象。新增 F-384：关闭 A 长字段弹窗会清空状态但未使在途请求失效，随后打开 B 时 A 的迟到响应可追加到 B 并改写余量和 loading；同一用户内可见串值，复制也会带错内容。
- 此项与 F-383 的二进制偏移独立，普通文本长字段即可触发。`query_result_grid.md` 当前覆盖结果页签切换，未覆盖详情弹窗异步代次；这是验证缺口，不把文档缺场景当作运行测试失败。用户约束为只读审查，未更新 tests/frontend 流程或前端源码。
- 待查：通过遮罩或 ESC 关闭 CCModal 是否调用显式清理、详情长字段多块续读与网络失败后的可恢复性、结果页关闭和组件卸载时的在途请求。仅更新两份审查台账，未运行浏览器、数据库、构建或外部请求；CICD/Flyway 继续暂缓。

### 2026-10-23 弹窗关闭入口与结果分页请求交错（阶段 9 继续）

- 复核 `CCModal.vue`：默认 `maskClosable=false`；右上角/ESC 触发 cancel，组件仅 emit `on-cancel`，home 的详情弹窗没有订阅该事件。是否还经 Ant Modal 的 `update:open` 同步 `v-model` 需浏览器核对，不能在静态审查中断言右上角必然关闭且清理缺失。F-384 已有明确“关闭”按钮可达，结论不依赖这条候选。
- 新增 F-385：Result.vue 默认 PAGINATED 模式 `changePage` 发出第 2/3 页请求后，迟到的旧页响应无条件覆写 `showData`，页码仍指当前页；缓存的原始 `rowSetCache[当前页]` 还可能与屏幕行错配。已追到前端 Page 控件、请求函数和后端缓存页接口，区别于 F-379 的 PAGE_FULL 分批覆盖。
- 参照 `tests/frontend/sql/query_result_grid.md`：已有宽表、空表、结果页签切换与加载态场景，缺少分页请求乱序、详情弹窗旧响应和结果行元数据一致性场景。本轮只标记验证缺口，不修改流程文档或执行浏览器测试。
- 业务源码无改动，未运行构建/服务/SQL/外部请求。CICD/Flyway 继续暂缓；前端其余页面、后端其余功能与全量验收仍未完成。

### 2026-10-23 前端路由权限与角色详情入口（阶段 9 继续）

- HEAD=32255e1c。读取 router/index.js 与 system.js、buildSidebarMenu、Vuex 的权限加载/菜单构建、角色列表和编辑页及 RdpRoleController。新增 F-386：角色 READ 用户可走列表和直接详情路由/接口，且详情页有只读模式，但列表“查看”按钮误要求 MANAGE，合法只读账号无法经 UI 进入权限详情。此为可用性/权限契约错配，不称作后端越权。
- 局部边界：`RDP_ROLE_MANAGE` 标签包含 READ，写接口仍要求 HIGH+MANAGE；角色详情服务按 owner 校验。多数未标 requiredAuth 的页面需结合后端权限逐个核对，不能只看路由就宣称可执行越权写入。已有 F-284/F-285 记录数据源及 CICD 特定错配，避免重复编号。
- 验证缺口：检索 tests/frontend 未找到角色 READ-only 详情专项流程；前端仍有大量路由/按钮/菜单与 API 契约未核完。未运行浏览器/接口测试，未改业务代码或测试。CICD/Flyway 仍依用户指示暂缓。

### 2026-10-23 前端退出、权限缓存与路由守卫（阶段 1/9 继续）

- HEAD=32255e1c。跟踪 AppUserActions 正常退出、Vuex UPDATE_USERINFO/UPDATE_MY_AUTH/UPDATE_MY_CATALOG、登录页成功后的 getUserInfo、router.beforeEach 的 fetchMyAuthIfNeeded，以及后端 listMyAuth。新增 F-387：退出只清用户资料，旧 myAuth/myCatLog 仍在内存，非空旧权限让路由守卫跳过重新取权；另在新账号资料成功、权限请求业务失败时，action 也保留旧数组并继续构造菜单。影响限前端菜单/路由/已有页面内容，后端受控接口仍独立鉴权，不能说旧权限能执行写操作。
- 局部正常路径：新账号普通登录成功且 listMyAuth 成功会覆盖旧权限；旧权限数组为空时守卫会尝试读取。OIDC 链接退出为整页导航，当前 SPA 残留交错不直接适用。`tests/frontend` 检索未找到账号切换及权限请求失败的专项流程，本轮只记录覆盖缺口。
- 本轮仍仅更新两份审查台账，未改业务源码/测试、未运行浏览器、服务、SQL 或外部认证。CICD 与 Flyway 逐项审查暂缓；前端路由/权限与其余全仓功能均未审完。
- 续查 F-387：普通退出后端清 JWT Cookie，但前端仅清 userInfo；公共 HTTP 层在业务码 10005 和 HTTP 401 时也只跳转登录页，未清权限/菜单。已将会话失效同页导航加入回归边界。/callback/logout 属另一回调路由，不混同普通退出；无新增后端越权结论。

### 2026-10-23 偏好设置与腾讯云凭据（阶段 9 继续）

- 追踪 Preference 页签加载、草稿/保存、字段渲染到 RdpUserConfigController、UserConfigServiceImpl 和 RdpConvertUtils。新增 F-388：后端不回显已存的腾讯云 SecretKey，但偏好设置把新输入的 SecretKey 渲染为普通文本框，屏幕上可直接看到输入内容。与既有后端配置密钥属性问题分开记录，不称后端已存密钥被该页面回显。
- 已核对同页的读写权限和保存接口路径：页面按写权限禁用编辑，服务端 upsert 要求 HIGH + RDP_PRI_USER_KV_CONF_W；本次问题是输入控件的显示方式。其他页签字段和配置通知副作用尚未全面覆盖。
- 仍为静态只读审查，未改业务代码、未调用配置写接口或腾讯云；未运行浏览器/构建/测试。CICD 与 Flyway 迁移流程继续暂缓。

### 2026-10-23 偏好设置首配默认值与保存校验（阶段 9 继续）

- 继续追踪账号页默认值：后端 RootUserConfig 的 accountPwdExpireDays 默认空字符串，经配置 VO 返回；前端只对 null/undefined 使用预设 0，空字符串解析为 null，但整页数字字段验证要求整数。新增 F-389（触发条件为缺配置或空值）：首次修改其他密码策略时，空过期天数会阻断保存；View UI Plus 1.3.19 的全字段校验已在后续组件源码复核。已有非空配置和直接 API 写其他键不在该结论内。
- 对 UserConfigServiceImpl 的事务保存与 notifyServices 顺序复核，既有 F-215 已记录 Provider 运行态回滚不一致，本轮不重复编号。账号页实际浏览器验证、首次初始化数据分布以及配置通知的其他消费端仍待查。
- 未运行构建、表单浏览器测试或配置写入。审查仅维护台账；CI/CD 与 Flyway 迁移流程继续暂缓。

### 2026-10-23 偏好设置保存与路由页签交错（阶段 9 继续）

- 新增 F-390：保存前捕获配置值和状态，但成功后按当前 activeTab 强制加载；保存中普通标签按钮被禁用，直接变更 URL 的 tab 查询参数仍能通过 beforeRouteUpdate，确认丢弃后切到新页签。旧页签保存成功会刷新新页签，旧页签保持 loaded 且旧值，返回时跳过加载。结论限前端缓存/提示错配，不声称服务端写入失败。
- 复核同一配置保存链的审计：公共审计落库异常吞掉、写入凭据进入日志已有 F-259/F-216，不重复编号。服务端保存成功后页面刷新失败、路由竞态的实际浏览器表现仍需回归；本轮没有调用写接口、运行浏览器/测试或修改业务源码。
- CI/CD 与 Flyway 迁移逐条审查仍暂缓，其余全仓功能继续逐项核对。

### 2026-10-23 系统数值配置校验与 full 模式（阶段 1/8/9 继续）

- 新增 F-391：WhiteListServiceForFull 对登记数值键返回“越界为 true”，与通知方“true 即通过”的契约反向；full 模式合法值被回滚、越界值可提交。basic 模式的区间内判断正确，默认 mode=basic，因此记录为 full 模式条件性缺陷，不泛化到全部安装。
- 路径已追至 ConsoleConfig 模式选择、WhiteListServiceImpl 分派、两种实现、DmUserConfigNotify、UserConfigServiceImpl 事务写入和 RdpUserConfigController。数值范围的各下游消费端、full 模式真实部署和 MySQL/PG 联调仍待验证，不能从配置被接受直接推断执行层越权。
- 已对照 F-215 的通知失败运行态风险与 F-389 的前端默认值问题，F-391 属独立的布尔契约反转。只读静态审查，未改业务代码、调用写接口或运行测试；CI/CD 与 Flyway 迁移流程仍暂缓。

### 2026-10-23 配置接口未知键与部分写入（阶段 1/8/9 继续）

- 新增 F-392：配置写接口仅检查请求 Map 非空；UserConfigServiceImpl 遇到当前账号配置定义之外的键直接跳过，全未知键仍返回成功，合法/未知混合请求只保存合法部分且无逐键失败反馈。普通偏好页使用内置键，不将该结论泛化到正常页面提交；直接 API/自动化或版本错配场景可达。
- 已追踪主/子账号注册定义、upsertOneConfig 的未知键分支、事务内通知、Controller 审计和成功响应。需对全合法/全未知/混合键、同一键双 Map 以及重试做接口回归。只读静态检查，未修改业务代码或调用写接口；CI/CD 与 Flyway 仍暂缓。

### 2026-10-23 最短密码长度配置到实际校验（阶段 1/8/9 继续）

- 新增 F-393：accountPwdMinLength 在偏好页限 1～128，但后端注册配置的写路径及 basic/full 数值校验表均未为该键设范围；直接管理 API 可提交极端整数。实际消费从固定 root 的 fetchSystemConf 读取，负数/0 被 Math.max 降至 1，超大正数使正常新密码无法通过长度校验。仅 root 系统配置写入对该消费链生效，不把其他主账号同名配置的效果混入本项；无权限用户不在触发条件内。
- 已对照 F-391：full 模式布尔反转只影响登记的数值键，accountPwdMinLength 未登记，因此 F-393 独立。需补 basic/full、root/其他账号、创建/重置/自助改密的上下界回归；本轮未修改配置、密码或业务源码，未运行测试。CI/CD 与 Flyway 继续暂缓。

### 2026-10-23 配置作用域复核（阶段 1/8 继续）

- 已核对配置 API 以会话 PUID 读取/写入、JwtManager 对主账号将 PUID 设为当前 UID；SystemDalImpl.fetchSystemConf 则固定查询 AuthDal.ROOT_USER_UID（存在 root 用户时为其 UID）。RootUserConfig 的定义可用于 parentId 为空的主账号。若部署另有非 root 主账号且允许使用该偏好页，其保存值和全局消费值可能不一致；但所查初始化只明确创建固定 root 管理账号，尚未找到当前产品流程创建其他主账号及其独立配置承诺，所以暂列能力/部署模型待确认，不新增缺陷编号。
- 已核对 accountPwdMinLength 的消费者实际调用 fetchSystemConf，F-393 的可达影响因此限定为写入 root 系统配置；没有将其他主账号的同名保存直接推导为已确认的密码策略变化。后续应针对实际部署的账号来源、root 与非 root 主账号的配置读写及跨租户语义做受控验证。
- 仍只读，没有修改业务源码、配置或数据库，也未运行测试。CI/CD 和 Flyway 迁移逐条审查继续暂缓。

### 2026-10-23 空密码更新日期与失败登录（阶段 1/8 继续）

- 新增 F-394：本地子账号在启用正数密码有效期且 lastDateUpdatePwd 为空时，checkByPassword 先写 NOW()，随后才解密、比对密码；非空错误密码走 loginFailed 返回错误，但日期已单独持久化。未见覆盖这条路径的事务回滚；影响限定空日期的账号，后续失败不反复刷新。失败计数并发覆盖已有 F-230，管理员编辑新密码不刷新日期已有 F-228，均不重复。
- 回归需覆盖空/非空日期、错误/正确密码、MFA完成前后、策略开关及并发首次登录，确认有效期起点只由可信事件更新。未发送登录请求、改账号或运行测试；CICD 与 Flyway 仍暂缓。

### 2026-10-23 MFA 第二阶段与登录操作审计（阶段 1/6 继续）

- 新增 F-395：loginMfaValid 的挑战校验/次数/错误码/消费失败均抛 ErrorMessageException，绕过 commonLoginResult 的 LOGIN_FAIL 审计分支；全局异常处理仅记应用错误日志/异常监控。可信挑战下的错误验证码会原子消耗一次三次尝试额度，却没有按账号归属的登录失败操作审计。第一阶段待 MFA 不记 LOGIN_SUCCESS 是合理边界，最终成功仍记成功；未知挑战须另定义匿名安全事件，不伪造 UID。
- 已对照 F-221 的挑战身份版本问题与 F-259 的公共审计 sink 可靠性问题；本项是 MFA 失败根本未调用操作审计，独立记录。需补正确/错误/次数耗尽/过期/并发消费的响应与审计矩阵；未发起登录、生成验证码或修改业务源码。CICD、Flyway 继续暂缓。

### 2026-10-23 MFA 跨挑战重试预算（阶段 1/8 继续）

- 新增 F-396：三次错误验证码限制只作用于单个挑战；已知正确本地密码者可重复调用第一阶段登录，每次 loginDone 先清零账号登录失败计数、再新建 retryCount=0 的挑战，因此没有从所查应用路径看到跨挑战账号级 MFA 失败预算。单挑战 CAS、120 秒过期仍有效；网关/WAF 等外围限速未核实，不把结果描述为无限实际吞吐或必然猜中验证码。
- 该项与 F-221（身份版本绑定）、F-395（失败审计缺失）分别属于不同控制面。后续需多挑战/多节点、冷却与外部限流联调，且仅能在隔离账号按受控速率验证；本轮未运行登录、数据库写入或测试，未改业务代码。CI/CD 与 Flyway 继续暂缓。

### 2026-10-23 SQL 结果导出字面量（阶段 2/3/7/9 继续）

- 导出格式盘点：FileConvertPlugin 注册 XLSX、JSON、SQL，没有独立 CSV/TSV 转换器；本轮不把未实现 CSV 误列为已实现流程的编码 bug，CSV 能力是否列为产品缺口由需求验收决定。
- 新增 F-397：SQL 导出对 MySQL/PG 使用 DefaultValueHandler，普通文本仅拼接两侧单引号；ResultFileReader 返回未预转义文本。带内部单引号的值生成非法/不保真的 INSERT；MySQL 反斜杠、PG 字符串模式及二进制等作为额外往返矩阵，不在静态已确认最小场景上扩大结论。SQL 导出与真实执行权限分离，不称经导出直接写生产。
- 已追前端导出选项→结果导出接口参数→文件转换插件→结果文件读取→脱敏→方言 handler→SQL 文件输出；相关测试需用隔离 MySQL 8/PG 执行导出脚本并逐值比对。未运行导出、数据库或测试，未修改业务源码；CICD/Flyway 仍暂缓。

### 2026-10-23 SQL 结果导出二进制类型（阶段 2/3/7 继续）

- 新增 F-398：MySQL/PG 的 Bytes 缓存值被 ResultFileReader 转成纯十六进制展示串，SQL 默认 handler 对 Bytes 走原样分支，INSERT 输出裸 `00FF` 等文本，没有 MySQL 十六进制字面量或 PG bytea 表达式。此为非 NULL 二进制值的独立类型编码缺陷；NULL 被读成空串的既有 F-381 需在同一导出回归中验证，但不重复编号。
- 后续用隔离 MySQL 8/PG 对 NULL、空、纯数字、含 A-F、长二进制、掩码及多批次进行脚本执行与逐字节往返。未运行导出/数据库/测试，业务源码无改动；CI/CD 与 Flyway 仍暂缓。

### 2026-10-23 SQL 导出文件头与源查询（阶段 2/3/7 继续）

- 新增 F-399：结果缓存中的 QueryRequest.queryBody 被 SQL 转换器原样嵌入 `/* ... */` 文件头；合法源查询的字符串/注释中若含 `*/`，导出脚本的注释会提前关闭，人工回放时语句边界不再受控。该问题是产物完整性，不称平台自动执行额外 SQL；与 F-397/F-398 的行值编码独立。
- 后续需用隔离 MySQL/PG 解析与回放验证合法查询中注释结束符、换行和分号的组合，并明确是否保留源 SQL 原文的产品契约。未运行导出或数据库，未改业务源码；CI/CD 与 Flyway 继续暂缓。

### 2026-10-23 PAGE_FULL 单页结果导出范围（阶段 2/3/9 继续）

- 新增 F-400：通用导出弹窗可选择“单页”，PAGE_FULL 页面显示 50 行，但 confirmExportOption 传 offset=(page-1)*50、limit=30；JSON/XLSX/SQL 后端均以 30 为本次上限，完整页尾 20 行缺失。PAGINATED 的 30 行页面不在该缺陷范围。
- SQL 专用弹窗还包含另一处 PAGE_FULL 单行 offset=30 的候选，但全局定向检索没有找到将 showSqlExportOptionModal 设 true 的入口，本轮不把不可达候选写成已发生。需用浏览器+导出文件逐 ID 对比当页 50 行、尾页及模式切换。未运行浏览器、导出或数据库，未改业务源码；CI/CD、Flyway 继续暂缓。

### 2026-10-23 STREAM 可见窗口与单页导出（阶段 2/3/9 继续）

- 新增 F-401：STREAM 结果页累计所有到达行、只显示最新 30 行；通用导出弹窗仍提供单页选项，其 STREAM 分支却固定 offset=0/limit=30，导出最早 30 行。超过 30 行时产物与屏幕错位；单行分支使用尾窗起点，F-400 的 PAGE_FULL 限制错配与本项独立。
- 需核对流式结果文件是否完整缓存、导出确认期间新行到达及取消/终态，再以 MySQL/PG 结果逐 ID 比对单页/单行/全部产物。仅静态源码审查，没有运行浏览器、SQL 或导出，没有修改业务源码。CI/CD 与 Flyway 暂缓。

### 2026-10-23 F-389 表单组件校验复核（阶段 9 继续）

- 本地安装的 View UI Plus 1.3.19 源码确认 Form.validate 遍历所有注册的 FormItem，FormItem 使用 model 中的 null 调用自定义规则；InputNumber 不会在挂载时自动把 null 改成 0。F-389 在“该配置缺失/为空”条件下的保存阻断已由前端+组件源码闭合，不再依赖对组件行为的猜测；仍需浏览器验证真实提示与交互。已有非空值和直接 API 写其他配置不受此结论覆盖。
- 未执行浏览器、构建或写接口，未改业务源码；CI/CD 与 Flyway 迁移继续暂缓。

### 2026-10-23 本轮范围确认与 PostgreSQL 会话异常恢复（阶段 7 继续）

- 按用户最新范围确认，CICD 功能流程与 Flyway 迁移流程均暂缓；既有 F 编号和审查证据不删除，未审余量从本轮待完成量中剔除。这不代表两块已经验收，也不改变其余全仓审查仍在进行中的状态。
- 继续核对 PgSession 每条非自动提交 SQL 前建立 savepoint、成功释放及失败回滚的路径，并追至 AbstractDsSession.executeQuery 和 DefaultRdbSession 的错误消息、连接状态与 commit/rollback。savepoint 回滚或释放失败的 SQLException 被吞掉，后续会话可能仍在失败事务状态；但已记录的 F-31（提交/回滚异常吞掉）及 F-87（savepoint 建立前置失败错误上报）覆盖主要用户可见后果，目前没有足够独立的新缺陷证据，不重复编号。
- 后续应在隔离 PostgreSQL 中注入 savepoint 建立/释放/回滚失败，检查错误消息、事务状态、下一条 SQL、commit 和连接关闭；本轮仅静态只读审查，没有运行数据库、测试或改动业务源码。

### 2026-10-23 XLSX 导出空值保真（阶段 3 继续）

- 继续跟踪全列 XLSX 导出从结果文件读取、列值格式化、批写入到工作簿。新增 F-402：普通 SQL NULL 被 Java 字符串拼接写成文本 null，与真实文本值混淆；二进制 NULL 还受既有 F-381 读取缺失标志影响，与空字节均可成为 0x。该项无需取消选列，因此区别于 F-330 的部分列越界。
- 同路径发现二进制最大读取长度按原始字节而非十六进制展示字符设置，可能超过 Excel 单元格限制；虽然本地 POI CellBase 对超长文本明确抛异常，FastExcel 的写入/包装行为及实际可达上限仍待验证。本轮只列验证缺口，不追加确认缺陷。
- 后续以隔离 MySQL/PG 的 NULL、文本 null、空字节和长 BLOB/bytea 生成 XLSX，读取单元格与转换任务终态比对；全列与选列分别验证。未运行数据库、导出或工作簿测试，未修改业务源码；CI/CD 与 Flyway 仍按用户要求暂缓。

### 2026-10-23 导出任务失败与完成信号（阶段 2/3/9 继续）

- 追踪结果导出从 Console 建档、worker 转换、进度/失败/完成通知、物理文件读取到前端下载按钮。新增 F-403：转换失败可能留下非空部分文件；服务端下载仅检查归属、导出权限和大小，不检查 Ready，因此有权限客户端可直接下载 Failed 产物。前端普通失败态隐藏下载入口，已在缺陷边界中区分。
- 新增 F-404：转换器最后一次进度 100% 先于最终 flush/finish/close，尤其 XLSX 的 writer.finish 尚未运行；前端仅凭 percent=100 开放正常下载入口，服务端亦未拦 Pending。与 F-403 的已失败文件路径不同，涉及正常 UI 在未完成窗口读取文件。两项均需文件级故障/慢写测试，静态审查不宣称所有导出必然损坏。
- 长二进制 Excel 单元格上限仍作为待核实验证缺口，不混入本轮已确认缺陷。未运行服务、浏览器、转换或数据库，未修改业务源码；CI/CD 与 Flyway 流程继续暂缓，全仓仍未审完。

### 2026-10-23 下载短读与 DML EXPLAIN 设计边界（阶段 2/3/5 继续）

- 新增 F-405：下载入口先取大小、每 256 KiB 重新打开物理文件读取；若文件在中途缩短但仍存在，worker 返回 EOF=null，控制器直接 break，却继续写下载 100% 和成功审计。已追到容量清理候选重查与物理删除、heartbeat 更新及文件读取实现；清理删除导致异常还是短读取决于时序，缺陷最小场景明确限定文件缩短仍存在。
- 对照 .trellis/09-17-sql-precheck-risk-levels 设计与现代码，PostgreSQL DML 的 ExplainPlanSpi 明确不支持原生 DML EXPLAIN，处理器把无法估算的行数保留 null/rowsEstimated=false，评级跳过行数维度且不阻断提交。这是已声明的能力边界，不把“PG DML 没有行估算”直接编号为实现 bug；但审批详情对未知量的展示、是否依赖其他风险维度、MySQL/PG 大表 DML 的实际门禁仍需验收。旧归档研究曾记为 0，与当前 sumEstimatedAffectedRows 的 null 保留实现不同，以当前源码为准。
- 未运行下载/文件删除、SQL、浏览器或服务；只更新审查台账，没有修改业务源码。CI/CD 与 Flyway 流程继续暂缓，其余预检/优化功能和全仓仍未完成。

### 2026-10-23 腾讯云慢 SQL 与优化建议复核（阶段 6/9 继续）

- 从 SlowSqlController 三个入口复查 listInstances→元库映射、listTopSqls/sqlAdvice→配置凭据→DbbrainClientProvider→腾讯云 SDK→VO，再核对慢 SQL 页的实例选择、时间窗、排序、建议弹窗及 SlowSqlServiceTest。未发现足以脱离既有 F-02、F-04、F-260、F-261、F-373/F-374（云凭据缓存/映射完整性）另立编号的确定缺陷；需以后续动态证据核对这些既有项的真实影响。
- 当前正向边界：服务端限定排序字段/方向、limit 与小于七天的时间窗，建议 SQL 有 8 KiB 上限；请求只携 dsId，由服务端读取云映射与凭据；供应商错误映射到 ThirdPartyApiException。已读测试覆盖 7 天边界、参数组装、建议 JSON 三分支、未配置凭据与部分 SDK 错误。测试未覆盖跨租户/无数据源授权、负 offset、凭据轮换、前端实例切换乱序及真实云 API，不能以现有单测数量证明这些风险已解决。
- 产品能力边界：.trellis/spec/backend/cloud-integration.md 明确腾讯云 DBbrain 使用 Product=mysql（CDB），不能把 PostgreSQL 缺该云优化面当作这条已实现功能的执行 bug；MySQL/PG 共同的预检、EXPLAIN 与优化体验仍须分别验收。未调用云接口、运行测试或浏览器，也未改业务源码。CI/CD 与 Flyway 继续暂缓，全仓审查仍在进行。

### 2026-10-23 v2 多语句 DML 行数估算完整性（阶段 3/5 继续）

- 跟踪 SqlRowEstimator 的逐语句解析、字面 INSERT/原生 EXPLAIN、超时降级与 EstimationResult 聚合，再追至 GovTicketV2ServiceImpl 的预检 GroupResult、提交/重提行数回写、风险评级和前端呈现。新增 F-406：同组一条有估算、一条未知时，anyEstimated 被用作 rowsEstimated=true，部分和又被当作完整组总数参与评级；这与 VO 注释“任一失败则 false”和设计的单语句降级语义不一致。
- 已核对 perStatement 仍保留未知语句的 null，可供 DML 分批路由的独立回退；该事实不修复组总数的完整性标志。全未知返回 null/false、单条有估算正常，问题限定混合组。RiskAssessorTest 覆盖纯 null/0，但不能证明混合组评级正确；需以 MySQL/PG 多语句全成功/全未知/部分失败、超时、顺序互换及真实风险提示做回归。
- 已有 F-27 记录预检超时后线程/会话不收敛，F-339 记录重提旧行数未清；本项不重复其根因。仅静态只读审查，没有运行 SQL、工单、测试或浏览器，也未修改业务源码。CI/CD 和 Flyway 继续暂缓，全仓其他预检规则/插件功能仍未审完。

### 2026-10-23 F-406 组间扩展及分批路由消费复核（阶段 3/5 继续）

- 继续从 v2 预检的 EstimationResult.perStatement 追至 evaluateDmlBatchRoute。候选 UPDATE/DELETE 使用自己的 stmtIndex 读取估算值；有未知候选时不会进入“全候选已估算且总数低于阈值”的快捷放行，而是经形状分析/表行数探测兜底。此局部路径未发现 F-406 的错误汇总直接造成分批路由误判；路由的表统计精度、键探测降级及执行计划冻结仍需继续审。
- F-406 的同根因范围扩展：assessRiskFromPrechecks 跨组聚合只要任意组有 estimatedRows 就把部分和交给 RiskAssessor，忽略其他组 rowsEstimated=false。提交和重提对 expected_affected_rows 也按非 null 组求和。已在 F-406 增加跨组回归矩阵，不另编号。
- 另发现 v2 创建页的 TicketEditor 被固定传 data-source-type=MySQL，包含 SQL 编辑区和回滚 SQL 编辑区；目前只确认编辑器语法高亮输入恒为 MySQL，尚未证明 PG SQL 会被错误提交或执行，先列为前端方言体验待核验项。该页数据源 pair 的类型是否在响应中可用、Monaco 的 PG 语言映射及浏览器表现需进一步核对。全仓仍未完成，CI/CD/Flyway 暂缓；本轮未运行浏览器/数据库/测试，业务源码无改动。

### 2026-10-23 v2 工单编辑器方言（阶段 9 继续）

- 新增 F-407：v2 创建页的每组主 SQL 和回滚 SQL TicketEditor 均固定传 MySQL；TicketEditor 把该值用于 Monaco 语言模式，getLanguage 对 PostgreSQL 本可返回 pgsql。availablePairs 接口未限制 pair 必须是 MySQL，DbPairVO 也不返回类型，因此 PG 配对页面仍用 MySQL 编辑器配置。影响限定语法高亮和编辑提示，不扩称后端以 MySQL 解析/执行 PG SQL。
- 待验：MySQL、PostgreSQL 和混合方言 pair 的 Monaco 实际 languageId、关键字资源、切换配对后的草稿保留；回滚脚本的目标方言需产品确认。仅静态审查，未运行浏览器或数据库，未修改业务源码；CI/CD 与 Flyway 继续暂缓。

### 2026-10-23 v2 创建页预检快照与提交边界（阶段 5/9 继续）

- 从 GovTicketV2Create 的 Monaco 草稿、buildCheckData、handleCheck、预检结果渲染、buildSubmitData/handleSubmit 追至 GovTicketV2Controller 与 GovTicketV2ServiceImpl。新增 F-408：SQL 编辑后旧 PASS/规则/无锁或分批执行计划仍留在当前页面；预检在途时改草稿或配对，迟到响应也可恢复旧结果。影响是提交前人工看到的预览与真正提交 SQL 不一致。
- 已确认服务端 submit 对请求中的每组 SQL 重新运行 runPrecheck，并在 FAIL 时拒绝整个工单；前端旧 checkResult 不作为服务端授权或执行依据，不把 F-408 写成预检绕过。FO 对 groups 非空和标题/SQL 非空设校验，但组内 pairId 未设非空、重复 pairId 也未在当前 submit/check 循环统一拒绝；其具体业务后果需要结合组建档和执行器继续核对，暂不编号。
- 参照 tests/frontend/governance/proddml_via_release.md，现有复测流程包含预检通过后提交的顺序，未覆盖“预检后编辑”“请求中切换配对/类型”“迟到响应”与页面计划版本一致性。本轮仅静态检查，未提交工单或运行浏览器/数据库；业务源码及测试文档未改，CI/CD 和 Flyway 继续暂缓。

### 2026-10-23 v2 重复配对组的执行次数（阶段 5/8 继续）

- 新增 F-409：有权限的直接 submit 请求可提交两个相同 pairId 的组；服务端逐项权威预检、逐项落组，确认时按每个 group.id 建独立任务并派发。重复 SQL 可能被执行两次或第二次因数据库约束失败。普通创建页的多选通常不会构造重复 ID；问题在 API/自动化入参边界，不是前端普通多选流程。
- 入参目前只校验 groups 非空及 SQL 非空，未统一校验 pairId 去重；元库组表定义只按 ticket_id 建普通索引。此次仅为确认当前约束读取相关历史建表定义，没有展开 Flyway 迁移流程审查，也没有修改迁移。后续需先明确“同配对多组 SQL”是否允许；无论选择拒绝或显式支持，预检、审批展示、任务数及重提均须同一契约。
- 仍未调用提交、执行或数据库测试，MySQL/PG 重复组、DIRECT/VIA_RELEASE 与不同事务配置均需隔离回归。只更新两份审查台账；CI/CD 与 Flyway 流程继续暂缓，全仓尚未完成。

### 2026-10-23 PROD_DML 类型纯度与配对范围（阶段 3/5/8 继续）

- 新增 F-410：v2 runPrecheck 将非 DML/非 DDL 的已知语句类型既不计 DML 也不计 DDL；无 DDL 即把组定为 DML，PROD_DML 纯度守卫只看 hasDdl。规则插件/规则缺失时 Step 3 可为空；普通 AutoExec 任务又按原 SQL 建档执行。MySQL CALL/LOAD 与 PostgreSQL CALL/COPY FROM 的 parser 分类已对照方言 visitor；是否实际写库仍取决于规则配置、过程体及数据库账号。审批流程仍存在，不称未审批直接写生产。
- 配对归属链首轮：DmDbPairDO 没有 owner 字段，availablePairs/resolvePair 按全局 pair ID；DbPair 管理接口有 GOV_DB_PAIR_MANAGE 权限，v2 check/submit 有 RDP_WORKER_ORDER_REQUEST 权限。由于元库配对可能是全局配置模型，本轮没有仅凭无 owner 字段就认定跨租户越权；仍需追目标数据源身份校验、规则读取及会话建立，特别是非 root 主账号使用其他账号配对时的真实门禁。
- F-409 重复配对确认链与 F-410 类型纯度缺口分别在请求结构和每句类型判断，不重复。后续 MySQL/PG 的 CALL、导入、SELECT、UNKNOWN/多类型集合及合法 DML 做 /check→/submit→审批/执行矩阵，并覆盖规则插件缺失。只读静态审查，未运行 SQL/数据库/浏览器/测试，业务源码无改动；CI/CD 与 Flyway 继续暂缓。

### 2026-10-23 v2 配对租户边界复核（阶段 1/5/8 继续）

- 继续追配对列表/创建/删除、v2 runPrecheck、数据源配置/levels、规则引擎与 AutoExec 建连。DmDbPairDO 没有 owner 字段，DbPairServiceImpl.pairList/availablePairs 取全表，resolvePair 只按 id；runPrecheck 对目标 dsDO 没有显式 puid 归属校验。DmDsConfigServiceImpl.parseLevels/fetchDsConfigFromExists 也不接受会话 puid；QueryServiceImpl.createSession 以调用 uid 建会话但不在该层核对 ds owner。规则引擎在启用且有效规则时按 dsCache.ownerUid 读规则，规则缺失时可禁用，不是通用的租户屏障。
- 尚未把这一链直接编号为跨租户生产执行：配对是否被产品定义为全局、平台是否实际允许非 root 主账号、后续审批/执行者角色及 worker 数据源连接的最终校验，都须以部署模型和隔离账号联调闭合。现有 F-02 的慢 SQL 跨租户路径不自动证明工单路径可利用。下一步查 DbPair 管理角色的发放边界、非 root 主账号创建来源、v2 提交到执行的身份传播，再决定是否列为确认缺陷；本轮仅记录条件风险与验证缺口。
- 只读静态审查，未读取生产连接配置值、运行 SQL/审批/测试或修改业务源码。CI/CD 与 Flyway 迁移流程继续暂缓。

### 2026-10-23 PRE_DDL 类型门禁与主账号模型复核（阶段 1/3/5 继续）

- F-410 扩展到 PRE_DDL（同根因不另编号）：PRE_DDL 也调用 runPrecheck，非 DDL/非 DML 的已知类型不会被本地纯度判断拒绝；GovAutoAdvanceServiceImpl 对进入 WAIT_APPROVAL 的 PRE_DDL 仅按 ticketType/status 自动审批、确认、按组派发，不再复验每句类型。因此在规则及数据库账号允许时，非预期的 CALL/导入等语句可能在预发配对库自动执行。没有将其无条件描述成生产绕过；同目标误配的生产后果另见 F-152。
- 配对租户线继续审计可达部署模型：当前定向检索到 SysInitService 创建固定 PRIMARY_ACCOUNT，RdpUserServiceImpl 的用户创建路径明确设置 SUB_ACCOUNT；未找到普通管理 API 创建第二个 PRIMARY_ACCOUNT 的路径。这不证明数据库绝无外部导入/多主账号，但削弱“默认单机安装即跨主账号可利用”的推断。配对无 owner 的事实仍保留为条件风险，后续需结合实际部署账号来源、角色授权及隔离账号验证；本轮不新增越权编号。
- 本轮仅静态只读检查，未运行预发自动执行、审批、SQL 或账号创建测试，未修改业务源码；CI/CD 与 Flyway 流程继续暂缓。

### 2026-10-23 配对提单权限的设计契约（阶段 1/5 继续）

- 对照 .trellis/tasks/archive/2026-09/09-11-gov-ticket-v2/design.md §11 与 research/04-permission-split.md §5–6：v2 提单侧刻意只校验 RDP_WORKER_ORDER_REQUEST，不要求目标数据源的 DM_DAUTH_TICKET；纳管配对作为提交范围，PRE 自动执行由 SYSTEM 账号推进，审批/执行/转产处理侧保留独立权限。因此同一主账号下普通子账号缺少数据源资源授权但能提交纳管库工单，不按“未授权越权”新编号。
- 这使 F-410 的 PRE_DDL 非 DDL/DML 类型缺口更关键：提交人的数据源资源授权不是该路径的补充防线；仍须规则引擎实际配置及底层数据库账号允许才能产生副作用。默认初始化仅确认固定主账号，跨主账号/外部导入场景的配对隔离仍列验证缺口，不用同租户设计结论证明跨租户安全。
- 本轮仅阅读当前代码与实施设计，没有调用接口、自动推进、数据库或测试；未改业务源码。CI/CD 与 Flyway 流程继续暂缓，全仓审查进行中。

### 2026-10-23 环境参数与外部审批订阅失败恢复（阶段 1/4/8 继续）

- 从 DmEnvParamController.bind/unbind 追至 DmEnvParamServiceImpl.processTicketEnvParam、元库参数 Mapper 和飞书 useTemplate/subscribe/unsubscribe。F-356 补充同链失败时序：T→U 先退订 T、再订阅 U，最后更新元库；若订阅 U 失败，元库仍引用 T 而 T 已退订；若远端成功但 Mapper 失败，也可发生反向错配。此为既有远端订阅生命周期问题的失败恢复扩展，不另编号。需要外部失败或元库写入失败前提，未宣称每次变更都会丢事件。
- bind/unbind 目前按 puid 读写参数，但未在服务层以 envId 对 dm_sys_env 做归属/存在性校验；参数表定义只有自身主键、没有环境 FK。其可造成孤儿参数或跨 owner 环境 ID 下的无效配置记录，不过当前列表按当前 owner 的环境集合呈现，尚未闭合跨租户读取/执行影响，因此暂记数据完整性验证缺口，不作为确认越权新增编号。另看到 DmSysEnvMapper.queryListByParameterKey 直接拼接 puid；当前定向调用检索仅见 DmEnvParamServiceImpl.queryListByParamKey 包装方法，未见业务调用，不能仅凭危险 SQL 形态宣称可从 HTTP 注入；后续仍需全局调用复核。
- 定向测试检索未见 bindEnvParam/useTemplate 的故障组合测试。后续用隔离元库和飞书 SPI 桩覆盖 T→U、远端/数据库分别失败、重复保存、两个环境共享模板、无效/异主环境 ID；不得调用真实审批或生产库。本轮没有运行服务、测试、网络或 SQL，业务源码未改。CI/CD 与 Flyway 仍暂缓，全仓审查仍在进行。

### 2026-10-23 IM 机器人配置原子性与证书上传链（阶段 2/4/8 继续）

- 审查通用 IM 机器人配置的 update 控制器→服务→两条 Mapper 写入，新增 F-411：同一请求先更新名称，再校验/写 webhook；非法 URL 或第二条写入失败时，接口失败但名称已经持久化，且控制器/服务没有事务边界。按 owner_uid 查询和更新仍存在，未发现这条链的跨租户写入；与成功保存时空密钥覆盖 F-360、测试旧配置 F-361 分开。该通用通知配置面不等同于暂缓的 CICD 功能流程。
- 证书上传初轮追至 UploadService4CertificateImpl、LocalFileServiceImpl 的 EDITING 文件归属/一小时 TTL、UI 配置转换与 DmDsWebServiceImpl 的 add/update 事务及提交后临时记录清理。证书读取使用 consumeEditing(uid,id) 并检查归属和状态；成功的数据源保存后才清理上传记录。未发现仅凭已读路径足以新增编号的问题；清理任务与读取并发、多个证书中途失败、元库提交后物理删除失败需故障注入和隔离数据源测试。没有运行上传、数据库、服务或浏览器，也未修改业务源码。
- F-411 的回归需覆盖名称+非法 URL、两次 Mapper 写入间故障、成功组合与跨 owner ID，失败后重读元库确认全不变。MySQL/PG 是业务目标库，IM 配置原子性发生在 MySQL 元库，两个目标方言共享该通知能力。CI/CD 与 Flyway 继续暂缓，其他全仓功能仍未审完。

### 2026-10-23 版本提示远端数据与本地缓存边界（阶段 1/9/10 继续）

- 从 VersionPromptController 的 check/detail/ignore 追至 VersionPromptServiceImpl 的 HTTPS 响应解析、本地 releaseinfo 缓存读写和前端 home 页展示。新增 F-412：远端发布说明 map 的版本键未做单文件名/目录范围校验，即用于 new File(cacheDir, version + .html)，FileUtils.write 可创建父目录并覆写；当升级服务配置不可信、被接管或上游数据被污染时，含 ../ 的键可越出缓存目录写 HTML 文件。普通用户只能触发拉取，不能直接控制版本键；风险明确依赖远端异常响应和进程文件权限。
- check 当前固定返回 newVersion=false、prompt=false，故不会因常规进入首页自动拉取详情；前端手动检查版本传 showDetailModal=true 仍会请求 detail。发布正文直接通过 v-html 渲染，是否存在浏览器端脚本执行及有效 CSP 需单独隔离验证，未合并为 F-412 的已确认影响。版本服务也没有响应大小/版本数量上限与并发快照保护，待压力/契约测试，不从静态形态直接推断必然故障。
- 证书链复核确认 consumeEditing 不删除文件，测试连通性可重复读取同一临时证书直至 TTL 或成功保存后的清理；上轮提及的中途失败、清理竞态仍需隔离故障测试。上述均为静态只读审查，没有调用真实升级服务、文件写入、数据库或浏览器。业务源码未改，CI/CD 和 Flyway 流程继续暂缓，其他全仓范围仍未完成。

### 2026-10-23 插件资源下载拒绝路径（阶段 1/7/9 继续）

- 从 ResourceController.fetch 的 Ignore 入口追至 PluginResourceServiceImpl、DefaultPluginResourceModel、ResourceRoute、ResourceObject 和 MySQL 编辑器关键词插件。新增 F-413：资源流在登录要求判断前已打开，匿名请求需登录的缓存关键词资源时直接返回 401，InputStream 未关闭且不进入 Spring 响应体。对照 MyEditorResourceSpi 的 true/true 缓存与需登录标志，确认存在可达资源；其他方言应按各自注册路由测试，不把所有插件资源都当作受保护。
- 已核对路由对 resourcePath 的 ../ 做拒绝，此处不把 F-412 的版本缓存路径问题迁移到插件资源路由。资源拒绝分支没有返回内容，不报越权读取；重复请求下文件描述符和插件流累积需离线压力测试量化。有效会话 200 的流由响应体生命周期处理，仍需验证框架实际关闭。
- 后续覆盖首次缓存生成、缓存已存在、非缓存受保护流、MIME 异常、无效路由和匿名/有效会话，并核查插件资源中是否有其他在授权判断后才释放的分支。未运行 HTTP、插件加载、文件/数据库测试，未改业务源码。CI/CD 与 Flyway 继续暂缓，全仓审查未完成。

### 2026-10-23 插件缓存与 SQL 附件预览空页（阶段 3/7/9 继续）

- 复核已注册 ResourceSpi：MySQL 与 PostgreSQL 编辑器关键词均是 classpath 静态资源、cache=true/loginRequired=true；WebsiteResourceSpi 的图标/logo 是静态资源、cache=true/loginRequired=false。当前已读插件没有按 ResourceRequest.userId 生成并缓存个性化正文的证据，暂不新增“跨用户缓存内容泄露”编号；未来第三方 ResourceSpi 仍需按内容是否依赖用户/参数与缓存键契约验证。MySQL/PG 受保护关键词使 F-413 的拒绝路径样例成立。
- 从 ResourceController.previewSqlFile→UploadService4SqlFileImpl→SqlFilePreviewReader→ticket.vue 的 startLine 回写，新增 F-414：lineCount=1 命中合法空行时 content 为空，后端把它误认为超出文件末尾并回退到最后一页，页面随响应跳到末尾。已限定为预览/定位缺陷，不推断附件存储或执行 SQL 被改变；与 F-113 长行有损导出不同。
- 后续用离线 UTF-8 附件覆盖首/中/尾空行、单行与多行页、真实越界、MySQL/PG 文件名以及浏览器行号。仅静态只读审查，未运行 HTTP、浏览器、文件或数据库测试；未改业务源码。CI/CD 与 Flyway 仍暂缓，其余全仓功能继续审查。

### 2026-10-23 SQL 附件上传到工单锁定的事务边界（阶段 3/4/8 继续）

- 追踪 ResourceController.sqlfile/upload、preview → UploadService4SqlFileImpl → LocalFileServiceImpl.addAsEditing/consumeEditing/renewEditing/lockEditing → ApprovalControlServiceImpl.createSqlTicket。上传先按配置大小限制复制并验证 UTF-8，元数据与本地临时文件登记为 EDITING；预览按调用 UID 验证 EDITING 归属和 TTL，读取本身不消费附件。旧工单提交方法由 TransactionTemplate 包住；插入审批行后 checkSqlFile 先验证类型/存在并续期，confirmSqlFile 再在同一元库事务内 SELECT FOR UPDATE，检查 UID/状态/TTL，持久化附件并将状态改 CONFIRMED；临时文件删除只注册 afterCommit。
- 在已读事务边界下，后续 createProcess 失败应回滚审批与附件状态，也不会执行 afterCommit 删除，上传者仍可在 TTL 内重试；没有把“先检查后锁定”的普通时间窗口误报为无保护，因为锁定阶段重查。已记录的 F-114 是另一任务包排队过期路径，F-414 是附件预览空行定位错误，不能混同。
- 待隔离验证：元库写附件内容成功但后续步骤失败时的事务回滚与重试、afterCommit 删除文件失败时的清理、上传文件恰逢 TTL 清扫、重复提交同一 attachmentId、跨 UID 附件、长文件和当前 sqlFileMaxSize 配置上限。SystemDalImpl.writeAttachment 使用同一元库 JDBC 更新 blob_content，未见它另启独立事务；仍需真实事务故障测试确认回滚。此次仅静态审查，没有创建工单、文件、数据库连接或运行测试，业务源码保持原样；CI/CD/Flyway 暂缓，其余全仓审查继续。

### 2026-10-23 自动执行任务包同名生命周期（阶段 2/8 继续）

- 从 AutoExecServiceImpl.dispatchJob 的 claimJobForPackaging、create(jobId)、本地 writingFile、LocalFileServiceImpl.addAsEditing 与 worker 下载 read 追到文件名：每个 jobId 使用固定 jobId.tasks.zip，创建前的 writingFile 是同 jobId 的 .tmp；addAsEditing 会查找并删除同名旧 EDITING 附件，再登记新附件并移动文件。正常派发必须先把 INIT 状态 CAS 领为 PACKAGING，第二次 dispatchJob 的 claim 失败会直接返回。因此仅凭固定文件名，不能认定两个正常并发派发必然互相截断文件；没有新增该类缺陷编号。
- 已有 F-114 记录排队包一小时过期，另有既有任务包读取未绑定 jobId/attachmentId 的发现；本轮只检查同名替换分支，不重新编号。补查后纠正前述范围：AutoExecScheduleService 每分钟调用 updateOverOutJob，Mapper 将五分钟无心跳的 PACKAGING/WAIT_EXEC 重置为 INIT；另一 Console 可以重新领取同一 jobId。故重打包不是只能靠外部/运维改状态，既有 F-322 正是该跨轮次代次隔离缺口。正常未超时的并发派发仍受 INIT→PACKAGING CAS 保护，不能把两类场景混同。
- 待验：同 jobId 超时重领、共享/独立 Console 临时目录、旧打包线程在 Files.deleteIfExists/createFile/写入/移动各点恢复、新包正在分块读取时异常重打包、addAsEditing 插库/移动失败的元库回滚与孤儿文件清理、worker 收到包 ID 后的下载权限/MD5 校验。尤其 create() 的 jobId.tasks.zip.tmp 和最终 jobId.tasks.zip 都未绑定 attempt，旧轮次若恢复在新轮次仍为 PACKAGING，旧 heartbeatPackaging 可对新轮次返回成功；实际文件互扰与执行次数需受控屏障测试，不能仅从文件名断言每次都发生。只读静态检查，未创建/删除任务包、运行 worker 或目标 MySQL/PG SQL；CI/CD 与 Flyway 流程仍暂缓，全仓审查未完成。

### 2026-10-23 数据源环境绑定与旧版工单消费（阶段 2/4/8 继续）

- 从 DmDsController.addDs/updateDs 的对象权限与可选 clusterId 检查追至 DsConfigSubmitFO、DmDsWebServiceImpl.resolveSubmitEntity/persistAddDs/persistUpdateDs、配置转换和旧版工单消费。新增 F-415：直接 API 可为合法 MySQL/PG 数据源保存不存在的 envId，服务端未校验环境存在/归属；旧版 SQL 工单 createSqlTicketInTransaction 随后按当前主账号查该 envId 得 null，而在配置默认内部审批路径继续执行到 ticket.setEnvName(envDO.getEnvName()) 抛空指针。工单事务不应留下已提交/执行 SQL，因此只记录配置完整性和工单不可用，不扩称生产绕过或跨租户越权。
- 保存接口的 dsId/clusterId 校验和普通 UI 环境选择不能替代 envId 的服务端约束。当前历史表定义允许 ds_env_id 为 null、未见环境外键；本次只引用当前结构事实，没有展开 Flyway 迁移流程。后续要决定“无环境数据源”是否产品合法：如果合法，旧版工单等下游必须显式拒绝或支持；如果不合法，新增/更新入口及历史数据清理都要保持同一契约。
- 回归以隔离元库和 MySQL/PG 目标配置覆盖有效/无效/null/异主环境 ID，重读数据源列表与旧版/v2 工单；失败场景不得留下半更新，既有脏数据需返回可定位业务错误。只读静态审查，未调用管理 API、数据库或浏览器，未修改业务源码。CI/CD、Flyway 流程继续暂缓，全仓仍未完成。

### 2026-10-23 环境删除的绑定与配置残留（阶段 2/4/8 继续）

- 追 EnvController.delete → RdpDsEnvServiceImpl.deleteDsEnv → DmDsMapper.listByDsEnvId 与 DmSysEnvMapper.deleteDsEnv。正常已绑定数据源会被拒绝删除，避免单线程路径直接产生 F-415 的孤儿绑定；但“先查空、后删环境”没有与 addDs/updateDs 建立共同环境锁，后两者也不校验环境，故并发删除与绑定可形成同根因孤儿数据源。F-415 已追加该条件性时序和隔离回归，不重复编号。
- 新增 F-416：无数据源但有审批/规则参数的环境可删除；服务仅删环境行，不清理 dm_sys_env_param，也不走外部审批模板退订/引用对账。普通环境配置列表因只遍历现存环境而看不到残留，但参数元库行仍在，飞书订阅可能继续存在。与 F-356 单个参数解绑会误退共享订阅的相反问题应统一设计引用生命周期；不能简单在删除环境时逐条全局退订，避免伤及其他环境或在途工单。
- 删除不存在或不属于当前 puid 的环境时，Controller 在服务返回 0 后仍对先前查询的 null 调 getEnvName，产生 NPE；它需要无效 ID 且没有已绑定数据源，暂作为错误契约/输入验证缺口，不另计高优先级编号。后续回归要覆盖有效环境、带数据源、带参数、共享模板、并发绑定、重复删除和异主 ID。只读静态审查，未执行删除、审批调用或数据库测试，业务源码未改；CI/CD 与 Flyway 流程继续暂缓。

### 2026-10-23 环境名称并发唯一性（阶段 1/2/8 继续）

- 继续核对 EnvController.add/update、RdpDsEnvServiceImpl 的 queryByEnvName→insert/update 及当前环境表结构。新增 F-417：同一主账号下两个新增或两个改名请求并发时都可能在写入前读到目标名不存在，元库没有 (owner_uid,env_name) 唯一约束兜底，最终可留同名环境；普通串行重复请求有应用层拒绝，问题限定并发交错。queryByEnvName 的 LIMIT 1 后续只选其中一行，按名配置可能有歧义，但已读数据源绑定按 ID，不扩称必然错库执行。
- 后续需产品确认名称大小写和空白规范化，再做隔离 MySQL 并发回归与历史重复行清点。这里只核当前结构是否有唯一性约束，不审或修改 Flyway 迁移流程；未运行并发、服务或数据库测试，业务源码无改动。CI/CD 与 Flyway 继续暂缓，全仓审查仍未完成。

### 2026-10-24 环境页权限与搜索契约（阶段 1/9 继续）

- 对照 frontend/src/views/system/env.vue、路由/侧栏、EnvController、DmEnvParamController 及角色标签声明，新增 F-418：RDP_ENV_READ/RDP_ENV_MANAGE 用户可见规则集、审批模板和 SQL 限制等写控件，但实际 bind/unbind 接口要求独立的 DM_DS_MANAGE；后端仍拒绝无权请求，所以是前端能力提示/交互错配，不是授权绕过。创建/删除环境本身按 RDP_ENV_MANAGE 控制，已与其他配置按钮分开。
- 新增 F-419：环境名称搜索框提交 envName 到 listEnvParamForSec，但控制器无搜索入参，服务返回 puid 下全部环境，页面只按返回数组分页、不再过滤。含搜索文本时列表与总数仍为全量，属于确定性查询体验缺陷。正常列表与参数展示的 owner 过滤仍存在，不报数据越权。
- 另核删除确认页只显示通用“确定删除”，没有展示环境已有审批/规则参数；这会放大 F-416 的残留风险，但目前没有独立功能契约要求必须在确认文案列出依赖，因此只列后续 UI 验收关注项。后续要用只读、环境管理、数据源管理和全权限子账号做浏览器权限矩阵，以及搜索/分页/失败恢复测试；本轮未运行浏览器或改前端源码/测试文档。CI/CD 和 Flyway 继续暂缓，全仓审查未完成。

### 2026-10-24 审批配置确认弹窗 HTML 信任边界（阶段 1/9 继续）

- 沿环境名新增/改名 FO→服务落库→环境参数列表 VO→env.vue.handleBindTicket 确认弹窗，结合本地安装的 View UI Plus confirm.js 源码，新增 F-420：环境名（以及模板名）被直接拼入富文本 content，组件以 innerHTML 渲染；输入仅有非空校验，合法长度内短事件属性可以成为脚本执行载荷。最低确认输入来自有 RDP_ENV_MANAGE 的环境管理者，触发点是有 DM_DS_MANAGE 的配置人员打开该环境审批确认弹窗；两标签没有包含关系，不宣称匿名可利用或已在真实浏览器复现。
- 普通列表行使用 Vue 插值转义，不是相同 sink；模板名外部来源的信任边界、有效 CSP 与事件实际执行仍需隔离浏览器核验。修复时动态字段应作为文本节点，固定强调格式使用静态 VNode，不能简单让所有文案降为纯文本而丢失必要标签结构。与 F-418 的权限按钮错配、F-419 的搜索无效彼此独立。
- 后续测试使用隔离环境和两个不同权限子账号，验证短 HTML/引号/Unicode 名称、模板名和禁用分支；不得对生产注入脚本。此次只读代码及本地依赖源码，未运行服务、浏览器或数据写入，业务源码无改动；CI/CD 与 Flyway 继续暂缓，全仓审查尚未完成。

### 2026-10-24 环境参数首次并发绑定（阶段 4/8/9 继续）

- 从 DmEnvParamController.bindEnvParam 追到 DmEnvParamServiceImpl.queryByParamKey→processTicketEnvParam→insert，以及 dm_sys_env_param 当前主键/Mapper LIMIT 1 与列表 VO 反复覆盖。新增 F-421：同一主账号、环境、配置键的两个首次并发绑定可各读到不存在并分别插入；元库没有业务键唯一约束。对于 SQL_TICKET_INFO 的 T/U 两个模板，页面最后覆盖显示和工单按键 LIMIT 1 实际取用可能不同，外部飞书可同时订阅两个模板。对规则/SQL 限制键的相同结构风险需逐消费入口确认，不把审批绕过当作已证明结果。
- 这与 F-356 的共享模板退订误解除、F-416 的环境删除不清理参数是相邻但不同的生命周期缺口；修复需先明确唯一业务键，再对外部订阅做可重试对账。结构约束与历史重复行处理属于后续 Flyway 改造阶段，本轮只读当前表定义、不审迁移实施。
- 后续隔离 MySQL 双事务屏障覆盖 T/U 首次绑定、重复 T、已有行并发更新、绑定/解绑、远端/元库故障及 MySQL/PG 工单读取；未执行接口、审批调用或数据库测试，业务源码无改动。CI/CD 与 Flyway 流程继续暂缓，全仓审查未完成。

### 2026-10-24 环境规则集参数坏值传播（阶段 3/4/9 继续）

- 继续查 DmBindEnvParamFO→DmEnvParamServiceImpl.bindEnvParam/listEnvParamOpen→env.vue。新增 F-422：check_spec_id/sensitive_spec_id 可经有 DM_DS_MANAGE 的直接 API 写入非数字非空值；列表为整个 puid 的环境逐项构造 VO，读取相应参数时先 Long.parseLong 再查规则，无异常隔离，一条坏值就使该租户环境列表请求失败。普通 UI 从数值规则列表选择，通常不会产生坏值；缺失但数字 ID 有 invalid 显示分支，边界已区分。
- 规则执行端遇坏值的 fail-closed 行为、统一异常响应形式与既有脏数据修复策略仍需另核。后续用隔离元库测试合法/不存在数字/非数字/超界 ID、多个环境其中一个坏值、MySQL/PG 预检和脱敏出站路径；不能以页面可加载替代规则执行安全验收。未调用 API、数据库或浏览器，未改业务源码，CI/CD 与 Flyway 继续暂缓，全仓审查未完成。

### 2026-10-24 MySQL/PG 会话及规则坏值执行链复核（阶段 2/3/7 继续）

- 复核 AbstractDsSession.executeQuery、DefaultRdbSession 的 JDBC 提交/回滚、取消、结果接收和 PgSession 保存点分支。commit/rollback 异常被吞后仍可能通知成功已由 F-31 覆盖；PgSession.setSavepoint 失败没有结果协议错误由 F-87 覆盖；取消信号过早复位与 MySQL abort 提前清 executing 分别已有 F-35/F-377。不为同一失效链重复编号。
- 针对 F-422 追到 SecRulesServiceImpl.resolveBoundSpec：非数字非空配置会被判为 DANGLING，不会按未绑定直接放行；但可被 NumberUtils.isNumber 接受而超出 long 范围的输入仍会在 Long.parseLong 抛异常，且列表端对所有非数字都直接抛异常。规则的下游预检/执行与脱敏分支已有复杂三态处理，不把页面全量失败泛化成规则绕过。隔离回归应把非数字、数值超界、禁用/删除规则、有旧规则回退分别传到 MySQL/PG 预检、新查询和缓存读取，确认既有 F-329 的 DANGLING 风险是否触发。
- 本轮没有新的独立、证据闭合缺陷编号；会话的所有方言 hooks、驱动特性与故障注入仍未完成。仅静态只读检查，未运行 JDBC、数据库、浏览器或测试；CI/CD 和 Flyway 流程继续暂缓。

### 2026-10-24 规则启用状态展示与执行契约（阶段 3/9 继续）

- 从规则集 specConfig(force=true,enable=false) 到 configStatus、环境参数列表 VO 和 env.vue 状态文案，再对照 SecRulesServiceImpl 与 QueryAnalysisServiceImpl，新增 F-423：列表仅检查规则集存在，不检查 enable，已禁用规则仍显示已启用；实际解析却是 DANGLING，无有效旧规则时普通新查询被拒绝，有回退时展示名称可能不是实际策略。记录正常管理操作即可触发的前后端状态错配，不把它直接等同于脱敏绕过。
- F-422 补充执行侧坏值类型：已阅读 NumberUtils.isNumber:679-776，该函数接受小数、指数、十六进制等数值语法，不等于 long ID 验证；resolveBoundSpec 随后的 Long.parseLong 可抛错。现有 SecRulesServiceImplTest 的 abc→DANGLING 测试不覆盖这些形式和数值超界。参考 .trellis/tasks/archive/2026-10/10-11-masking-fail-closed/design.md 的三态及回退契约，不能把有效零规则策略、未绑定与坏配置混为一类。
- 会话候选问题排除：DefaultRdbSession.execQuery 的 refreshStatus 抛错可跳过本线程取消信号复位，但 cancel 自身另有 finally 复位，未闭合后续查询永久被截断的链条，不新增该缺陷。状态刷新异常的错误协议上报仍属于已有 F-87 相关故障覆盖范围，需隔离 JDBC 注入验证。
- 后续验收：QUERY/SENSITIVE 绑定→强制禁用→刷新→查询→重新启用/删除，覆盖 MySQL/PG、旧规则有效回退、无回退及零规则；环境页状态必须与实际规则契约一致。此次只读静态检查并维护两份台账，未运行测试、服务、数据库或浏览器，业务源码无改动；CI/CD 与 Flyway 仍暂缓，全仓审查未完成。

### 2026-10-24 规则类型绑定与单条解绑目标（阶段 3/8/9 继续）

- 对照 .trellis/spec/backend/desensitization-rules.md 的 kind 分型、旧混合规则回退及合法零规则契约，追 bindEnvParam→resolveBoundSpec→configMasking→ConfigRServiceProvider→SecValueProcessServiceProvider，新增 F-424：写入与执行解析都不验证环境键所需 kind，纯 QUERY 集可被配置到 sensitive_spec_id 并被标 VALID，阻止旧策略回退却不产生脱敏规则。限定有 DM_DS_MANAGE 的直接 API 错误配置，普通 UI 的候选按 kind 筛选；不是匿名或普通查询用户越权。反向绑定、占用检查遗漏归同根因，不重复计数。
- 从 specDeleteRule 控制器→deleteSpecRules→两个 mapper 确认 F-425：请求 ruleId 被用作 dm_sec_referer.id，而范围按 refId 删除；specId 虽被控制器校验，却不约束实际删除。存在同 owner ID 碰撞时可误删其他集合绑定，没有碰撞也会留下目标绑定但清除范围。当前前端未找到该接口调用，因此限定仍暴露的管理 API，不描述成页面必现；owner 过滤存在，不报跨租户删除。
- 已读 SecRulesServiceImplTest 的双键/三态测试，createSpec helper 默认 SENSITIVE，正常双绑定例子显式设置旧 QUERY；没有据此证明错误类型拒绝已测试。console 测试定向搜索未见 specDeleteRule/deleteSpecRules 覆盖。下一步继续规则范围增删改的对象归属、占用检查和请求字段契约，避免只审环境页而漏掉规则管理 API。
- 回归建议分别覆盖错绑与合法零规则/旧混合回退、ruleId/refId 不同及碰撞、集合匹配、force、重复删除与数据库失败；MySQL/PG 使用各自规则命中样例。此次只读源码与实施文档，只改两份审查台账，未执行 API、SQL、构建、浏览器或测试；CI/CD 和 Flyway 流程继续暂缓，全仓审查仍在进行。

### 2026-10-24 规则范围对象关联与层级匹配（阶段 3/7/8/9 继续）

- 逐段读取 DmSecRangeController 的范围读写/候选树接口、saveRange/deleteRange、DmSecRangeMapper、请求 FO 与 ruleRange.vue 请求组装，新增 F-426：修改/删除检查的是请求 specId 的环境占用，实际范围却仅按 owner+rangeId 修改；缺少 refSpec/refId 一致性约束。同租户 A 的确认可被用于 B 的范围，跨 owner 写过滤仍在。新增范围正确设置 refSpec/refId，不能把新增分支也描述成相同误改。
- 继续追 FetchRangeUtils→DmConvertUtils→Utils.checkRangeIncludeDomain→AbstractCheckerSpiProvider/SecSensitiveChecker，新增 F-427：chooseAll、SUFFIX、INCLUDE 使用父路径裸 startsWith，普通 t/t2 名称即可跨父表错误命中；MySQL 的 schema 层级与 PG 的 catalog+schema 分别给出路径样例。属于适用范围扩大与额外脱敏/拦截，未据此声称数据泄露或授权绕过。EXACT 完整比较和 PREFIX 最后节点语义已分开。
- 已核 testSkipByRange 的多范围 OR 逻辑、RdbValueDomain 原始 catalog/schema/table/column 到 targetPath 的流转；RangeTestCase 仅测试环境 EXACT，未覆盖父级边界。规则范围页面 chooseAll 后仍保留必填校验、范围坏值读取/错误提示及异步候选回包顺序仍需继续核验，不在本轮提前编号或宣称完成。
- 隔离回归应覆盖集合/绑定/范围不一致、force、零影响行以及父表 t/t2、各级同前缀、全量/精确/前缀/后缀/包含模式，核 MySQL/PG 生效策略。此次仅静态只读审查及台账更新，未运行 API、数据库、浏览器或测试；CI/CD、Flyway 流程继续暂缓，全仓尚未审完。

### 2026-10-24 规则范围页面保存、候选时序及确认文案（阶段 3/9 继续）

- 复核 ruleRange.vue 表单构建、chooseAll 分支、View UI Plus 本地安装的 Form/FormItem 验证实现，新增 F-428：非精确末层“全部”复选后输入隐藏，但 required 规则保留且新建模型为空，直接选择全部无法通过校验；先填旧文本再勾会使请求带无意义节点，匹配器因 chooseAll 跳过节点。该结论是静态组件契约，需隔离浏览器确认实际交互。
- 继续追环境/实例/catalog/schema/表/列候选列表请求与父节点清空逻辑，新增 F-429：响应回写只按 scope.key 匹配，没有冻结父路径或请求代次；A→B 快速切换、B 先 A 后回包可把 A 候选写到 B 当前列表。前端候选错位不自动证明后端跨租户读取或范围误写，回归要配合 F-426 的对象关联校验。
- 规则集创建/改名仅非空校验，范围写接口的使用确认消息将名称插入 HTML 模板，ruleRange.vue 用 v-html 渲染。新增 F-430 条件性存储型脚本注入；触发者和打开弹窗者都需要规则管理权限，浏览器实际事件执行与 CSP 尚未动态验证。它与 F-420 的环境名→审批确认弹窗是不同入口和 sink。
- 本轮没有运行浏览器、接口、数据库或测试；所有新增项的动态回归仍为验证缺口。只更新两份审查台账，业务源码保持不动；CI/CD 和 Flyway 继续暂缓，其余全仓功能仍未审完。

### 2026-10-24 规则集管理影响确认补查（阶段 3/9 继续）

- 复核上一轮 F-430 的消息出口：规则集使用确认的 HTML 模板除范围页外，还从 specConfig、specDelete、specSaveRule、批量 saveSpecRules 返回并被 spec/index.vue、specDetail.vue、rule/index.vue 的 v-html 展示；已作为同根因扩展加入 F-430，不为相同输入/模板另编号。规则模板名称进入 CHECKRULES_RULE_INUSE_MESSAGE 的独立路径仅列后续核查，未借用本条结论。
- 新增 F-431：单条 specSaveRule 和批量 saveSpecRules 只有原绑定已启用才检查环境占用；已绑定规则集的首次启用、禁用条目重新启用直接落库，不走页面已有的强制确认。createSpec 初始化为禁用条目使该时序正常可达；具体 SQL 拦截/脱敏变化取决于规则和范围，不能说每次都改变结果。单条与批量同根因合并编号。
- 下阶段继续核规则模板名称的前端富文本出口、范围父对象校验的其他入口，以及认证/启动、MySQL/PG 方言与前端剩余页面；不把规则管理局部审查等同全仓完成。仅静态只读检查并维护两份台账，未调用 API/数据库或运行浏览器/测试。CI/CD 和 Flyway 继续暂缓。

### 2026-10-24 规则模板名称确认链（阶段 3/9 继续）

- 从 RuleSaveFO.ruleName→DmSecRulesController.ruleSave→CheckRulesServiceImpl.createRule/updateRule→querySpecListByRuleId→CHECKRULES_RULE_INUSE_MESSAGE→rule/index.vue 与 rule/ruleDetail.vue 的 v-html，新增 F-432：有管理权限者可保存含 HTML 标记的模板名称，另一管理人员更新/删除已引用模板时确认弹窗将其作为 HTML 渲染。普通名称不以 i18n:: 开头时 tryRuleI18nMessage 原样返回；I18nUtils 的 MessageFormat 不执行 HTML 转义。实际事件执行/CSP 仍需隔离浏览器核实，不声称匿名可达。
- 此输入链与 F-430 的规则集名称分别记录，两者修复应共用文本节点/参数编码方案。规则管理其他 sink、规则 DSL 与插件执行、范围页面浏览器行为仍未全面审完；继续按功能逐项推进。
- 本轮仅静态只读检查，未运行请求、数据库、浏览器或测试；只修改审查台账，业务源码无改动。CI/CD、Flyway 流程继续暂缓。

### 2026-10-24 规则模板删除、更新与执行消费复核（阶段 3/7/8 继续）

- 继续核 RuleSaveFO→DmSecRulesController.ruleSave/ruleDelete→CheckRulesServiceImpl.createRule/updateRule/deleteRule、DmSecRefererMapper/DmSecRangeMapper 及 SecRulesServiceImpl→SecRulesCheckSession4Batch/SecSensitiveChecker。删除模板先按当前 owner 和 kind 读取模板/引用，强制确认后 deleteRule 在一个 REQUIRED 事务内依每个引用 ID 删除绑定及范围，再按 owner/id/inner_share=0 删除模板。所读正常路径尚未发现独立缺陷；没有把“未发现”写成动态验收通过。
- 更新模板时先解析 DSL、更新 rule_content/rule_md5，既有绑定仍存储旧 ref_md5，详情页 convertToDmSecRulesVO 将其标为 ruleChange。当前执行解析直接取规则表的新脚本和 referer 参数；变更后的参数兼容与告警提示仍待核查，不能仅凭 ref_md5 不同步声称规则执行仍使用旧脚本。
- RuleSaveFO.ruleType 枚举含 JavaClass，但当前管理服务的 extractParameters 在 plus-sec-rules 对非 DetectRules 类型明确 UnsupportedOperationException，scriptVerify 也总按 DetectRules DSL 解析；直接 API 的 JavaClass 选项通常会失败，不足以认定可执行任意 Java。已记录为协议/输入回归关注点，尚未编号。
- 后续用隔离 MySQL 元库故障注入验证模板删除时多个引用及范围的事务回滚、重复删除、并发引用变更；MySQL/PG 目标库核删除或更新后的真实规则行为与审计。此次仅静态只读检查，未跑测试或目标 SQL，业务源码无改动；CI/CD、Flyway 流程继续暂缓，全仓仍未完成。

### 2026-10-24 通用 QUERY 规则创建及编辑强制确认（阶段 3/7/9 继续）

- 对照 .trellis/spec/backend/desensitization-rules.md 高风险规则说明、MySQL/PG SecRulesSupportSpi、前端 ruleDetail.vue 的“对象类型可选”与 CheckRulesServiceImpl.checkQueryRuleSupport，新增 F-433：QUERY 模板携有效 dsRange 但 targetType=null 时，服务端无条件 getType 导致 NPE，创建/更新在写入前失败。直接 API 的 null 输入静态可达；页面默认空字符串是否先被枚举反序列化拒绝，还要浏览器/HTTP 契约确认。内置规则初始化不是该入口，不扩大为已上线规则停止生效。
- 初看 ruleDetail.vue.handleEditRule→ruleSave 的引用确认分支时，曾误以为强制确认会重放 force=false；复核本地 View UI Plus modal.vue:315-323 后撤回 F-434：组件先把 v-model 置 false，再发出 on-ok，回调中的 modal.show 已为 false，handleEditRule(true) 可走重建请求并设置 force=true。仍需浏览器验证确认后取的是当前草稿还是首次冻结内容、失败重试和取消行为，但不能保留“必然重复确认”的确认缺陷。
- 尚需隔离回归：空/省略/具体 targetType 的双方言规则创建与执行；已引用模板编辑后强制确认、取消、草稿变化和重试。以上静态审查未调用真实 API、未运行 MySQL/PG SQL 或浏览器；仅更新两份台账。CI/CD 与 Flyway 继续暂缓，全仓仍未完成。

### 2026-10-24 强制确认时序纠错与批量影响全集（阶段 3/9 继续）

- 补查本地 View UI Plus Modal 的 ok()：先 visible=false、发 update:modelValue(false)，后发 on-ok。ruleDetail.vue 的回调因此可能重建 force=true 请求；撤回此前 F-434“必然重复确认”的确认缺陷，问题台账不再保留该编号。剩余风险是校验异步期间草稿变化和冻结内容语义，需要浏览器验证，不能用已撤回结论替代。
- 对 F-431 补齐批量路径：saveSpecRules 对 specIds×rules 遇到第一个已启用且被使用的条目即 return，确认弹窗只展示该集合环境；前端确认时发送完整原批次 force=true，服务端写入全部集合。因此批量提示可能遗漏 B 集合的环境，也可叠加原禁用条目首次启用不提示。已作为同一影响确认对象集问题写入 F-431，不另编号；回归需比较确认清单与最终变更的全部环境并集。
- 本轮静态复核 MySQL/PG 插件 supportModel 和规则模板管理页，F-433 的 null targetType 解引用结论保持，UI 空字符串发送时的具体 HTTP 反序列化结果仍为验证缺口。未运行服务、数据库、浏览器或测试，业务源码无改动；CI/CD、Flyway 继续暂缓，全仓未完成。

### 2026-10-24 PostgreSQL 锁等待预备事务边界（阶段 2/9 继续）

- 追 LockAnalysisController→LockAnalysisServiceImpl 的 PG SQL→行映射→锁分析前端空态，并对照 .trellis 锁分析设计与现有单测。新增 F-435：当预备事务持锁阻塞会话时，pg_blocking_pids 以 PID 0 返回阻塞者，活动会话内连接会过滤等待关系，页面可能误报无锁等待。限定启用两阶段提交且存在该阻塞条件；普通阻塞者路径不受此项影响。现有 mock 单测只检验 SQL 调度，没有覆盖数据库对 PID 0 的真实行为。
- 先前 F-434 候选已撤回，本项跳号以保留审计顺序。下一步在隔离 PG 做预备事务、普通阻塞者、多个阻塞者、权限和超时回归；需清理所有测试预备事务。当前未运行数据库、服务或浏览器，仅静态审查并维护台账；CI/CD 与 Flyway 流程仍暂缓，全仓审查未完成。

### 2026-10-24 PostgreSQL 锁等待时长口径（阶段 2/9 继续）

- 对照 MySQL 的 trx_wait_started、PG SQL 的 query_start、页面“等待时长”列和 PostgreSQL 15 官方 pg_locks.waitstart 定义，新增 F-436：PG 把 SQL 执行时间当作锁等待时间，遇到执行一段时间后才争锁的语句会高估等待秒数，排序也失真。现有测试只给预制秒数做映射断言，未验证目标数据库计算结果。
- 这与 F-435 的预备事务阻塞漏报分别处理。后续隔离 PG 回归应同时验证真实 waitstart、短时 null、多锁记录及排序；MySQL 原口径保持。当前未执行数据库、浏览器或测试，仅更新审查文档；CI/CD 和 Flyway 仍暂缓，全仓审查未完成。

### 2026-10-24 空间统计复核与插件加载生命周期（阶段 1/2/7/9 继续）

- 复核 SpaceController→SpaceServiceImpl→OpsDiagnosticExecutor→space/index.vue 的库/表查询、对象授权、目标库连接、错误、摘要聚合和同键并发刷新，并对照 .trellis 的 B4 设计及现有单测。F-255（子账号对象授权）、F-256（旧快照覆盖）、F-258（PG 一库无 CONNECT 导致库级整体失败）仍覆盖所见主要风险；本次未找到证据足够闭合的独立新缺陷。设计明确 PG 分区父表自身接近零且子分区独立列出，暂不把父表大小口径当 bug。MySQL 元信息统计缓存、权限可见性、非常规库名/SQL 模式、PG 目标库断连与前端空态仍需隔离环境验证。
- 进一步追 PluginLoadHelper.loadPlugins 的路径扫描、物理包内多个插件类、排序与逐个激活，PluginManager 的 datasource SPI 缓存/ready 标记，以及 alone/console/sidecar/init 调用点。单插件激活异常被记录后继续、整体仍置 ready，已是 F-29 中插件缺失可达性的既有证据；不为同一情况重复编号。新增验证缺口：插件在注册全局 SPI/feature/tool 后抛错时共享 GlobalMeta 是否残留半成品、同类型重复插件与扫描失败的确定性、首次查找后重载时 dsSpiCache 是否仍指向旧 SPI。需按实际支持的启动/热加载契约判断风险，不能仅凭静态容器可变性推断生产中一定热替换。
- 本轮只读静态走查并维护两份审查台账，未运行构建、服务、数据库或浏览器，业务源码无修改。CI/CD 与 Flyway 流程继续暂缓，其余全仓功能尚未审完。

### 2026-10-24 单机模式嵌入式 worker 启动调用图（阶段 1/2/7 继续）

- 从 DmAloneLauncher 的 full 模式启动顺序追到 EmbeddedWorkerBootstrap、DmAlonePluginLoader、UnifiedPostConstructUtils、ReportService/TaskHeartbeatReport、WorkerRSocketClient，对照 DmWorkerLauncher 独立 worker 初始化。新增 F-437：单机模式会启动心跳任务和 worker 通用初始化，但没有调用唯一会执行 WorkerRSocketClient.start 的 RSocketClientServiceImpl.init；后续请求的 requesterMono 尚未建立，嵌入式 worker 无法靠心跳自行连到 console。单机 ready 与 worker 在线之间也没有同步门禁。限定该启动入口，动态复现尚缺。
- 后续隔离验收要同时观察元库连接状态、Web 健康状态、RSocket 首连/重连及 MySQL/PG 最小查询，注入 console 不可达和通用初始化异常，并验证正常停机是否对称释放；不能用独立 worker 模式的启动成功证明单机模式可用。当前仅静态审查并更新台账，未启动服务或改业务源码；CI/CD/Flyway 仍暂缓，全仓未审完。

### 2026-10-24 单机模式现有 worker 身份与状态复核（阶段 1/2/8 继续）

- 进一步检查 EmbeddedWorkerBootstrap.ensureCluster/ensureWorker、ClusterServiceImpl/WorkerServiceImpl 与两条 MyBatis 列表 SQL。新增 F-438：单机启动在已有元库上按创建时间选最新集群、最新 worker，未确认嵌入式身份或有效生命周期，即重置所选行的 worker/连接/心跳状态并复用 WSN；部署形态切换或多 worker 时可能改写独立 worker 记录。与 F-437 缺客户端启动是独立问题，前者即使未连上也会执行元数据重置。
- 查 RSocketClientServiceImpl 的唯一生产调用点仍只在独立 worker 启动器；WorkerRSocketClient.start 才建立 requesterMono，普通心跳经 DmClientSender.getWorkingRequester 不会隐式启动。因此 F-437 静态结论保持。新增隔离回归缺口：单机重启、已有独立 worker、多集群、已删除/卸载最新记录、重复/并发启动、首连失败和停机对称释放；须验证非嵌入式记录在整个启动窗口内均未被改写。
- 本轮仅静态只读核查并维护台账，未运行启动器、MySQL/PG 或浏览器，业务源码无改动；CI/CD 与 Flyway 流程继续暂缓，全仓仍未完成。

### 2026-10-24 MySQL/PG 会话工厂及 PostgreSQL 取消结果（阶段 2/7/9 继续）

- 沿 My/PgSessionFactory→RdbSessionFactory→DefaultRdbSession/各方言 Hooks 复核建连、会话初始化、执行和取消。RdbSessionFactory 已对 newSession 失败关闭返回的 DsObject；建连后、DsObject 返回前的原始 JDBC 连接泄漏仍是已有 F-376，不重复编号。MySession.killCurrentQuery 的执行标志提前清除属于 F-377；取消信号与结果接收交错属于 F-35。
- 新增 F-439：PgHooks.killProcess 读取 pg_cancel_backend/pg_terminate_backend 的布尔结果但未判断 false，控制台上层在 RPC 无异常时发“取消完成”和 CancelDone。它不依赖 F-35 的并发交错，且 true 也仅表示信号已发送；隔离 PG 需要验证 false、权限异常、目标自然结束和事务/后续语句状态。MySQL read-only 支持 SPI 明确为 No，虽 Hooks 不设置连接只读，不能单凭字段名认定产品承诺该方言可动态切只读；平台环境策略另有独立门禁与已记录的跨入口差异。
- 本轮仅静态走查并核 PostgreSQL 15 官方函数返回类型，未运行数据库、服务、浏览器或新增测试，业务源码无改动；CI/CD 与 Flyway 流程仍暂缓，全仓未审完。

### 2026-10-24 worker 会话创建后的所有权交接（阶段 2/7/8 继续）

- 继续追 SessionRServiceProvider.createSession→SessionManagerImpl.createSession→SessionAgent 构造、sessionMap 登记、异常清理和 idle 回收。发现 factory.createSession 返回后至 sessionMap.put 之间的狭窄所有权窗口：若 addCloseListener、getExecutor、SessionAgent 构造或状态初始化抛异常，catch 只回减会话计数并关闭 SSH tunnel，不调用 session.close；该 session 未进入 map，后续 idle 清理也无法找到它。RdbSessionFactory 对自身 newSession 失败有 DsObject 关闭保护，不能覆盖成功返回后的这个窗口。当前未闭合普通配置下稳定触发的条件，先列为故障注入验证缺口，不新增确认缺陷编号。
- 同一 worker 的 sessionMap.containsKey→sessionMap.put 不是原子操作，但 console createSession 先插入元库会话行，是否可由普通用户同一 sessionId 并发突破元库唯一约束仍要核查；不凭 worker 层片段直接报可达重复会话。下一轮对照 mapper 唯一键、RPC 入口信任边界、异常注入和资源计数，再决定是否列独立问题。
- 此段只读静态检查未创建 JDBC 会话或运行测试，业务源码无改动。CI/CD/Flyway 继续暂缓，全仓审查未完成。

### 2026-10-24 worker 会话关闭并发与元库唯一性（阶段 2/7/8 继续）

- 核对 dm_ds_session 的 session_id 唯一键及后续 dm_exec_session 重命名、QueryServiceImpl 插入顺序：普通同 ID 创建会先受元库唯一约束，暂不把 worker 的 containsKey→put 片段直接报成可达重复会话。上轮提到的创建后、登记前资源所有权窗口仍列为故障注入缺口，未提升为确认缺陷。
- 去重纠正：初步把 worker SessionManagerImpl.closeSessionById 的 containsKey/get/remove 非原子关闭与计数重复回减记录为 F-440；本轮对照早期问题台账后确认 F-97 已完整记录同一执行链和并发验收，故撤回 F-440，不重复计数。F-97 仍未运行 latch 并发或 MySQL/PG 连接数验证。
- 此轮只读检查并更新两份台账，未改业务源码、未启动 worker/数据库。CI/CD 与 Flyway 流程仍暂缓，全仓审查继续。

### 2026-10-24 worker 闲置回收与新提交交错（阶段 2/7/8 继续）

- 对照 SessionAgent.tryIdle/submitQueries 的 activeQueue 锁与 recycling 标记，以及 SessionManagerImpl 清理线程、SessionRServiceProvider/QueryServiceImpl 的受理契约，新增 F-441：提交线程在锁外读 recycling=false 后，清理线程可先在锁内标记回收；提交再入队并返回 success，而清理随后移除/关闭会话。结果可能是成功受理后批次被取消、丢失或错误收尾，需隔离并发复现区分具体终态。与 F-98 消费者空队列漏调度及 F-97 并发关闭额度低报均独立。
- worker stop 仅停止 idle 清理线程，不遍历普通 sessionMap；资源管理器 stop 会关闭执行器。对纯 JVM 退出可由 OS 收连接，不据此断言永久物理连接泄漏；组件热停/重启与未提交事务的应用层有序关闭仍需验证，当前不贸然另编号。会话构造后、登记前失败的资源所有权窗口也继续保留为故障注入缺口。
- 本轮只读静态审查并修正 F-440 与早期 F-97 重复编号，未启动服务/数据库、未改业务源码。CI/CD、Flyway 流程仍暂缓，全仓审查继续。

### 2026-10-24 钉钉审批 Provider 与桥接撤销响应契约（阶段 4/7/9 继续）

- 复核 DingApprovalProviderSpi、DingApprovalStreamHandler 的启动、回调和主动详情刷新，逐项对照既有 F-341~F-346 等发现；旧审批实例复用、任务 CANCEL 空指针、取消任务缺席、刷新覆盖新回调及半启动残留均已有独立记录，不重复编号。主动详情时间的字面量 Z 解析存在口径疑问，但尚缺钉钉真实响应样本和平台消费证据，先保留为验证缺口，不据此称时间错位已发生。
- 沿 DingBridgeOutboundService.notifyCancelFlow/doCancelAttempt→DingBridgeClient.cancelFlow/toFlowResult 对照 .trellis 10-09 设计与 openapi-orchestration 契约，新增 F-442：撤销接口约定任意 2xx 成功，但客户端把 204/空 2xx 响应当作创建响应 JSON 解析，正常撤销可被误报失败并发出告警。本地撤销原事务已提交，不声称状态回滚。与 F-78 创建成功缺 flowId 的契约错误区分；既有单测只覆盖 404 撤销幂等和创建响应，未覆盖 cancel 204。
- 后续隔离验证：cancel 200 空/204/404/4xx/5xx/超时，create 空 flowId 对照，以及桥接真实响应格式、告警次数和本地状态。仅静态检查并维护台账，未请求钉钉/桥接服务、未运行测试或改业务源码；CI/CD 与 Flyway 继续暂缓，全仓未完成。

### 2026-10-24 桥接创建在途与人工终止交错（阶段 4/8 继续）

- 对照 DingBridgeOutboundService 的 create 三阶段、notifyCancelFlow 空 flowId 守卫、ApprovalFlowServiceImpl 的工单关闭/撤销、ProdReleaseServiceImpl 的发布单退回与退回后取消，以及 DmApprovalMapper 回写条件，新增 F-443：已 claim 并发出 flows/create 后，人工终止可先提交却因 identity 尚空跳过撤销；迟到的创建成功仍可把终态审批行标为 STARTED 并写入 flowId，未见随回填自动触发的撤销/对账。发布单退回后若再取消有第二次通知机会，故不把所有发布单取消情形都算作永久遗漏。
- 现有 noFlowId_zeroCallSkip 测试只覆盖静态空 identity，未覆盖延迟 create 与人工终止交错。隔离回归需用受控桥接桩、并发屏障和 MySQL 元库，覆盖 claim 前、HTTP 在途、回填后终止，以及成功、失败、超时后实际成功、多 console；核本地状态不倒退、远端实例最终撤销或进入明确待对账状态。此项是静态时序推演，未运行服务、数据库、网络请求或浏览器。
- 本轮只修订两份审查台账，业务代码未变。CI/CD 功能流程与 Flyway 迁移流程维持暂缓，既有发现保留，其未审部分不计当前剩余量；其他功能的全仓逐项审查仍未完成。

### 2026-10-24 飞书/企业微信登录 Provider 与平台绑定首轮复核（阶段 1/7 继续）

- 逐项读取 FeishuLoginProviderSpi/WechatLoginProviderSpi 的启停、登录跳转、授权码换令牌、用户资料、角色映射，并沿 LoginServiceImpl.loginByProvider 核对 root 主账号、Provider 返回、首次注册、已有绑定、账号状态、MFA 和 JWT。平台对已有账号以 unionId 优先、bindAccount 兜底查询；本轮没有证据表明飞书/企微返回的稳定外部 ID 在正常路径被抛弃，不能套用 LDAP 的 F-220 身份复用结论。Provider 配置角色取 ROOT_USER_UID 命名空间，现有路径没有按任意租户角色名全局选择的证据。
- 已有 F-234 的角色重名歧义影响范围补充飞书与企业微信首次注册：两个 Provider 同样按 findRoleByName 的第一个结果选 roleId，再经 addProviderUser 写入新账号。已有绑定账号不会仅因角色重名自动换角色；这是既有根因扩展，未另编号。
- WechatClient.getAccessToken 与 WechatApi.getUserTicket/getUserInfo 的三个手工 HTTP 调用均读取 body.string；因此撤回“成功登录每次必然遗留未消费 Response”的候选，不另编号。异常/半读取时是否有连接占用，以及响应体上限、空 body/失败码语义，需要隔离 HTTP 桩验证，不能静态断言永久泄漏。WechatClient 的 timer 生命周期、SDK 缓存键与企业微信外层错误分类已有 F-39 扩展和既有记录，本轮不重复。
- 现有 plus-provider-feishu 测试主要是手工 API/关闭探针，plus-provider-wechat 仅见禁用的手工测试；未见覆盖上述真实 Provider→平台首次注册/复登、角色映射、禁用账号、MFA、授权码错误、令牌错误、空资料及并发停启的自动化矩阵。此处是测试证据缺口，不等于这些路径必然有新的缺陷。后续继续核回调 state、错误响应和身份/令牌生命周期，并与已有 F-73~F-76 等去重。
- 只读静态审查；未改业务源码或配置，未运行登录、HTTP 请求、数据库、服务或测试。CI/CD 与 Flyway 迁移仍暂缓，全仓审查继续。

### 2026-10-24 飞书登录配置热更新失败恢复（阶段 1/7 继续）

- 沿配置保存 upsertConfigValue→LoginStarter.restartModifiedProviders/restartProvider→FeishuLoginProviderSpi.stop/start 追踪到已有 F-215 的另一种可达情形：已运行的飞书登录配置超时值被管理 API 改为非数字时，旧 client 先移除/关闭，新 start 在 Integer.parseInt 抛错；数据库事务回滚却无运行态恢复。该键虽然在 RootUserConfig 声明默认 5，但 fetchSettings/getSpecifiedConfigs 不会把未存的默认值补给 Provider，且保存仅 trim、数值范围校验不含此键。已把触发前提、边界和回归矩阵补入 F-215，属于同一根因，不新增编号。
- 飞书 SDK 的授权码/用户资料失败响应语义仍需受控响应样本核实；本轮不把 SDK 返回空 data 导致的可能异常直接推成认证绕过。现有手工探针不足以证明配置热更失败恢复或完整 OAuth 登录测试通过。
- 仅修改审查台账，未保存认证配置、启动 Provider、运行测试或连接身份源。CI/CD 与 Flyway 迁移流程仍暂缓，全仓其他功能继续审查。

### 2026-10-24 飞书登录失败响应契约（阶段 1/7 继续）

- 从 FeishuLoginProviderSpi.authLogin→FeishuApi.getUserAccessToken/getUserInfo→FeishuClient.callApi→CallbackController.auth 复核两段认证 API 的错误链，并只读反汇编当前 Gradle 缓存 oapi-sdk:2.7.1 的 BaseResponse、OidcAccessToken、UserInfo、UnmarshalRespUtil。新增 F-444：SDK 对可解析的业务失败响应返回 BaseResponse，平台未检查 code/success 即解引用 data；非零 code 且无 data 转为 NullPointerException，再被包装为通用飞书错误，回调页丢失原始错误分类。此结论不扩大为登录绕过或 JWT 误签发。
- 现有 FeiShuTest 是禁用的手工网络探针，未覆盖正常/失败/缺字段响应矩阵；需离线 SDK/HTTP 桩覆盖授权码交换与 user_info、首次注册/复登、state 消费和失败页提示。未调用真实飞书接口、未运行测试/服务/数据库；仅维护两份台账。
- CI/CD 功能流程与 Flyway 迁移流程继续暂缓；全仓逐项审查仍在进行中。

### 2026-10-24 会话管理前后端与 PostgreSQL 时长口径（阶段 6/9 继续）

- 读取 frontend/src/views/session/index.vue 的实例选择、过滤、刷新、排序、确认终止与自动轮询，对照 SessionManageController/SessionManageServiceImpl 的权限、puid 数据源归属、目标会话重查、系统/复制线程保护、PG 布尔终止结果及操作审计。服务端并不直接信任前端 killable，未把弹窗期间实例切换的候选直接写成可跨实例任意终止；该交互是否可在正常 Modal 中触发仍需浏览器复测。相同目标多请求乱序已由 F-256 覆盖，不重复编号。
- 新增 F-445：PG 会话列表把 now()-query_start 作为统一时长，页面用于过滤和排序；PG 15 官方文档明确非 active 时 query_start 是最近查询开始时间，state_change 是当前状态开始时间。长查询刚结束转为 idle/idle in transaction 时，会被显示为较长的“时长”，误导空闲会话排查。当前 .trellis PG 设计也沿用这一 SQL；现有单测只映射预制 time 值，没有真实状态切换验证。此项与 F-436 的锁等待时长和 F-256 的陈旧快照不同。
- 回归需在隔离 PG 15 比较 active、刚转 idle、长期 idle、idle in transaction 的 query_start/state_change 与页面过滤排序，并用 MySQL Sleep/Query 对照列语义；若测试执行真实 kill，只能在测试数据源。此轮仅静态源码、设计、测试及官方文档核对，未启动服务/数据库/浏览器、未终止会话，也未修改业务代码。
- CI/CD 功能流程、Flyway 迁移流程维持暂缓，全仓其他已实现功能仍未审完。

### 2026-10-24 集群列表只读/管理权限的前后端契约（阶段 1/8/9 继续）

- 选取此前未逐项走查的 Cluster.vue，核列表/搜索/分页、新增、删除、修改描述入口与 ClusterHeader、ClusterController 和 SecRoleAuthLabel。新增 F-446：READ 与 MANAGE 可分，后端列表需 READ、updateDesc 需 MANAGE；前端新增/删除按 MANAGE 隐藏，但描述编辑图标未限制，READ-only 用户仍能打开可编辑弹窗，提交后被后端拒绝。后端鉴权未见绕过，缺陷限定为误导性操作入口及失败态草稿丢失。
- 集群搜索、分页及多次请求到达顺序还需单独核对；本轮没有因未加请求代次就机械复制 F-276 的数据源列表结论。tests/frontend/ 当前未见集群页专门复测流程，后续如改用户可见行为应补可复用流程。此次只读静态检查，未登录不同角色、调用写接口、运行浏览器或修改业务代码。
- CI/CD 功能流程与 Flyway 迁移流程继续暂缓，其他功能全仓审查仍在进行中。

### 2026-10-24 Worker 子页权限与部署凭据出站（阶段 1/7/9 继续）

- 沿 workerList.vue 列表、详情、操作列和配置弹窗，对照 WorkerController、WorkerServiceImpl、ObjectCacheDaoImpl 与 DmServerSideRegistry。F-446 补充 Worker 子页的同根 UI 权限错配：READ-only 用户仍可点机器描述编辑并提交，后端 MANAGE+ownWorker 会拒绝，不另编号。
- 新增 F-447：clientCoreConfig 只要求 HIGH+DM_WORKER_READ，验证 worker 与会话 PUID 同主账号后，把该主账号的 accessKey 和解密 secretKey 连同 WSN/Console 地址返回；READ-only 子账号在页面可点“查看配置文件”并复制明文。此凭据用于 RSocket 握手，与既有 F-267（已接入 Worker 读取跨租户数据库密码）和 F-268（AK/SK 与 WSN 归属未绑定）来源不同，可能叠加；本轮不宣称现有在线 Worker 必然可被接管，也不声称跨主账号 HTTP 读取成立。
- 后续隔离回归需覆盖 READ-only/MANAGE/无权限/跨主账号角色矩阵、配置响应是否含秘密、RSocket 凭据轮换和日志/剪贴板扩散；测试只用哨兵凭据。仅静态阅读，未发 HTTP/RSocket 请求、未运行浏览器、未变更 Worker/角色/业务代码。CI/CD 与 Flyway 迁移继续暂缓，全仓审查未完成。

### 2026-10-24 Worker 列表搜索、刷新与分页一致性（阶段 9 继续）

- 逐项追踪 workerList.vue 的搜索输入→handleQuery 本地过滤→pageNum/showWorkerList，以及新增、改名、启停、删除成功后的 getWorkerList 结果回填。新增 F-448：搜索后单次正常刷新就会把 workerList/total 重设为全量，输入框仍保留旧 search；删除末页记录后刷新只按旧 pageNum 切片，可能出现 total 非零而当前表格空白。与 F-276 的并发旧响应覆盖新结果不同，本项不需要请求乱序。
- 核对 WorkerController.listWorkers 使用 DM_WORKER_READ 且先 ownCluster，后端返回按目标集群的列表；F-448 仅是前端集合、筛选与分页状态不一致，不推断后端数据丢失。隔离浏览器回归应覆盖搜索后各操作刷新、末页删除、空结果/清空搜索、页大小变化和只读/管理角色；此前 tests/frontend/ 未见 Worker 列表专门流程。
- 本轮只读检查并更新两份审查台账，未运行前端、服务、数据库或写接口；未变更业务文件。CI/CD 功能流程与 Flyway 迁移流程继续暂缓，其余全仓审查未完成。

### 2026-10-24 集群搜索请求代次与末页收缩（阶段 1/9 继续）

- 追踪 ClusterHeader.created/搜索→Cluster.vue.handleRefresh/getClusterList→ClusterController.listByCondition→ClusterServiceImpl 的 owner 过滤，并核前端列表/分页回填。将集群页的条件 A 慢响应覆盖条件 B 新结果补入已有 F-276：同为缺请求代次导致旧列表覆盖，子组件 created 和父组件 mounted 还会各发一次初始列表请求；不重复新编号。服务端列表按 ownerUid 查询，本项不扩大为跨租户读取。
- 新增 F-449：第 2 页唯一一个可删除的空集群被删除后，父组件仍以 page=2 对长度已缩为一页的结果切片，表格为空。只读核对当前 view-ui-plus Page 的 total watcher：它只把内部 currentPage 钳回 1，不发 update:modelValue/on-change，不能修正父组件 page。与 F-448 Worker 子页类似症状但不同组件与服务端筛选链；与 F-276 的乱序无依赖关系。
- 隔离浏览器回归需覆盖 A/B 乱序搜索、初始双请求、末页删除、描述改名后不再匹配、页大小与空列表；不在生产集群做删除。仅静态源码与现有组件实现检查，未启动前端/后端或执行接口，业务代码未改。CI/CD 与 Flyway 迁移继续暂缓，全仓审查未完成。

### 2026-10-24 SSH 配置详情切换与新建草稿（阶段 3/9 继续）

- 对照 sshConfig/index.vue 的 loadList/selectRow/selectInitialConfig/loadDetail/handleCreate、嵌入式 SshTunnelField 与 SshConfigController.detail/SshConfigServiceImpl.detail，新增 F-450：详情请求返回后无条件回填选中 ID、表单及编辑态。快速 A→B 选择时 A 迟到可覆盖 B；A 请求在途后新建并输入的草稿也可被迟到详情改回只读 A。切换嵌入式 clusterId 的 resetSelection 不使旧详情请求失效。结论限定前端状态/操作目标错位，不与 F-289 的服务端资源授权缺失混同，也不宣称已发生误删。
- 页面列表加载、测试连接、known-host 更新和保存后的异步结果版本仍需分别核；既有 F-91~F-94 与 F-289 覆盖了 SSH 凭据使用、首次主机信任和租户归属，不重复编号。隔离浏览器/HTTP 桩应验证详情 A/B 响应重排、新建/复制/切集群期间的迟到响应及草稿保存，tests/frontend/ 当前未见 SSH 配置专门流程。
- 本轮只读静态审查并维护台账，未连接 SSH/Worker、未运行浏览器或接口、未改业务文件。CI/CD 功能流程和 Flyway 迁移流程继续暂缓，全仓其他功能尚未审完。

### 2026-10-24 SSH 测试结论和主机指纹探测的迟到写回（阶段 3/9 继续）

- 继续沿 sshConfig/index.vue 的 handleModalTest→showTestResult、handleUpdateKnownHostsAndRetry→this.form.knownHosts→handleModalTest 核时序，补充 F-450 同一表单代次根因。A 测试在途时切换到 B，A 迟到结果可把 B 页面标为成功/失败；A 的指纹探测在途时切到并编辑 B，A 的响应可进入 B 当前表单的 knownHosts，随后自动以 B 参数重测，若再保存 B 则有持久化错误指纹的条件性风险。迟到响应本身没有写库，且不证明 B 实际连接通过。
- 已有 F-91/F-92/F-289 分别覆盖只读凭据用途、首次指纹信任及资源归属；本轮扩展的是前端异步结果与当前表单未绑定，不另编号。隔离 HTTP 桩需要同时延迟详情、连接测试、probeKnownHosts，并在切换/新建/编辑后检查标记、草稿、指纹和保存 payload；未连接 SSH、未运行浏览器或外部接口。
- 仅修改两份审查台账，业务代码与配置未变。CI/CD 功能流程及 Flyway 迁移流程继续暂缓，其余全仓审查尚未完成。

### 2026-10-24 SSH 配置保存完成后的表单归属（阶段 3/9 继续）

- 沿 sshConfig/index.vue.handleSave 的 payload 构造→create/update→loadList→解析响应 ID→loadDetail/resetSelection 复核 F-450。保存成功回调没有保存请求时的表单代次，update 接口又返回空 data：A 更新在途时用户新建 C，A 成功后以当前空 form.id 走 resetSelection，可清掉 C 草稿；切到 B 时可按 B 的 ID 回填。create 返回新 ID 时也能覆盖后来选择的 B。服务端仍按 A 发出的 payload 写入，不声称 A 请求改写了 B 行。
- 该路径与详情、测试、指纹探测的迟到结果同属“异步结果未绑定用户意图/表单版本”，已扩展 F-450，不另编号。隔离 HTTP 桩需延迟 A 的 create/update 及后续列表刷新，并在期间切 B、新建 C，断言后台 A 成功不改变新草稿/选中项；同时核嵌入式 saved 事件不错误改写外层选择。未运行浏览器/接口或修改业务代码。
- CI/CD 功能流程和 Flyway 迁移流程继续暂缓，全仓审查尚未完成。

### 2026-10-24 环境 SQL 只读开关双击交错（阶段 3/9 继续）

- 复核环境页 listEnv/删除链时，F-415 已覆盖环境删除与数据源绑定竞态，F-416 已覆盖删除后环境参数残留，F-419 已覆盖搜索无效；不重复编号。进一步追 env.vue 的 allowAllStatements 双向绑定与 bind/unbindEnvParam、DmEnvParamServiceImpl 及 ConsoleQueryService 消费路径，新增 F-451：开关在上一请求未完成时仍可操作，两次相反请求若服务端乱序提交，页面最后选择与元库值可相反；迟到失败回滚还可能按旧方向误改页面。
- 特别校正键名直觉：当前 ConsoleQueryService 在 dm_allow_all_statements=true 时拒绝非 READ 行为，true 是普通查询通道更严格的只读限制。风险交错是页面最终显示启用，但迟到的解绑请求将元库 true 删除，使这道只读门禁不再生效；不宣称其他权限/预检均被绕过。隔离回归要覆盖 false→true→false、true→false→true 两方向、A/B 请求重排、成功/失败与结果未知，并对 MySQL/PG 目标查询作只读门禁对照。
- 仅静态源码检查与台账记录，未切换真实环境策略、发请求、执行 SQL 或运行浏览器。业务代码未改；CI/CD、Flyway 迁移流程继续暂缓，全仓审查仍未完成。

### 2026-10-24 环境审批模板删除目标核对（阶段 4/9 继续）

- 沿 env.vue 的模板下拉项删除图标、确认回调、删除请求与 ApprovalController/ApprovalProviderServiceImpl 的实际 ID 消费路径核查，新增 F-452。点击项只传数组下标，本地先 splice 该项；HTTP 请求却使用当前下拉框选中的 templateId。选中 A 后点删 B，会向服务端删除 A 而非 B；未选中时可能被后端拒绝，但本地列表已少一项。服务端按传入 ID、当前主账号和类型执行，未证实跨租户删除。
- 隔离回归需对飞书/企业微信分别覆盖选中项与点击项相同/不同、未选中、失败/超时、确认期间切类型，以及环境已绑定模板；请求成功后才应改列表。此次只读静态审查并维护两份台账，未调用审批接口、运行浏览器或修改业务源码。CI/CD 与 Flyway 流程仍暂缓，全仓审查未完成。

### 2026-10-24 环境规则集弹窗请求重排（阶段 3/9 继续）

- 追踪 env.vue.handleSwitchSpecChange/listSpec/handleBindSpec 与 EnvController、CheckRulesServiceImpl、DmSecSpecMapper.searchSpec、DmEnvParamServiceImpl.bindEnvParam。补充 F-424 的普通页面可达路径：QUERY 与 SENSITIVE 两类规则列表请求在弹窗打开前并发，后到的旧响应可覆盖共享 specList 和默认选中 ID，而 currentEnv/currentSpecKind 已指向另一环境/类型；提交遂把错型规则 ID 绑定到当前参数键。列表 SQL 确有 rule_kind 过滤，但绑定入口未重验类型。该扩展不另编号。
- 隔离浏览器/HTTP 桩应重排不同环境与不同类型的列表响应，核弹窗候选、标题、envId/paramKey/specId 一致；服务端直连错型 ID 也必须拒绝，以免仅靠前端代次守卫。未运行浏览器、接口、数据库或测试；仅维护审查台账，CI/CD 与 Flyway 流程继续暂缓，其他功能仍未审完。

### 2026-10-24 MySQL/PostgreSQL 建连与 PostgreSQL 会话参数（阶段 2/7 继续）

- 复核 MyConfig/PgConfig、各自 SessionFactory、RdbSessionFactory 与 MySqlDsFactory/PostgresqlDsFactory。F-376 的建连后初始化异常未关闭物理连接、F-107 的 PG 超时属性类型错误仍有源码证据，本轮不重复编号。MySQL/PG 默认 URL 的 host 使用冒号切分，IPv6/多地址的可达性与产品支持契约尚需进一步核实；未据此直接新增确认缺陷。
- 新增 F-453：PG 连接建立后 SET TIME ZONE、可选 client_encoding/intervalstyle 的 SQLException 仅写日志，随后仍可返回 DsObject，调用方无法区别配置已生效与静默失败。普通 PG 配置中 clientTimeZone 是直接可达字段；其他两项需要显式属性来源。与 F-376 的抛错泄漏路径分开记录。隔离 PG 回归需检查有效/无效时区、SET 被拒绝、连接中断后的实际 SHOW 值及连接释放；MySQL 走不同的驱动属性路径。
- 本轮只读静态核对，未连接数据库、启动服务、运行测试或修改业务源码；仅更新两份审查台账。CI/CD 与 Flyway 迁移流程继续暂缓，全仓其他功能仍未审完。

### 2026-10-24 MySQL/PostgreSQL 地址到 JDBC URL 的契约（阶段 2/7/9 继续）

- 从数据源 NetworkAddressField、DmDsConfigUiDataFactory、MyConfig/PgConfig.asDriverProperties 追至 MySqlDsFactory/PostgresqlDsFactory.buildJdbcUrl，新增 F-454：常规地址路径以 address:port 保存 host，两个 URL builder 均按裸冒号切分，只容许一或两段；IPv6 字面地址会在驱动连接前被拒绝。由于所查规划未明确 IPv6 支持承诺，定性为已知能力边界与验收决策，不夸大为已违反需求。DNS 名称或其他连接路径需另测。
- 下一步继续核库名、端口和 URL 特殊字符，结合服务端校验与驱动语义去重；本轮未调用数据源写接口、浏览器或数据库，只维护两份台账。CI/CD 与 Flyway 流程仍暂缓，全仓其他功能未审完。

### 2026-10-24 PostgreSQL 默认数据库名与 JDBC URL 属性优先级（阶段 2/7 继续）

- 从数据源配置输入、UiDataFactory、PgConfig.asDriverProperties、PostgresqlDsFactory.buildJdbcUrl 追到当前 pgjdbc 42.7.10 Driver.parseURL，新增 F-455。defaultCatalog 原样拼入 URL 路径；离线调用驱动公开解析方法验证，库名内的 ?sslmode=disable 会被解释为查询参数，覆盖 Properties 中预设的 verify-full，同时 PGDBNAME 被截断。该检查没有建立网络连接，不证明生产环境实际 TLS 降级或错误库读写；影响需目标库、权限和握手条件同时成立。
- 回归需先做纯解析矩阵，再在隔离 PG 15/16 验证 current_database()、TLS 状态及测试连接/持久连接一致性。MySQL 默认 schema 同样被拼入 URL，但 Connector/J 的对应解析与属性优先级尚未核实，故不沿用 PG 结论。仅维护两份台账，未运行平台测试或连接外部数据库；CI/CD 和 Flyway 流程继续暂缓，全仓审查未完成。

### 2026-10-24 MySQL Connector/J URL 解析对照与端口输入（阶段 2/7/9 继续）

- 使用仓库当前 Connector/J 9.6.0 的公开 ConnectionUrl.getConnectionUrlInstance 做纯内存解析，对照 F-455：defaultSchema 含问号时 database 被截断，URL 后段被解释为参数；但在本次样本中，显式 Properties 的 sslMode=VERIFY_IDENTITY 优先于 URL 内 sslMode=DISABLED，因此不把 PostgreSQL 的 SSL 属性覆盖结论扩展为 MySQL 已确认问题。此边界与对照结果已补入 F-455，不重复编号。
- 核对 NetworkAddressField、DataSourceInfo 必填校验、DmDsConfigUiDataFactory.addressKvData 及两个 URL builder：目前所查链只要求地址/端口非空，没有发现前后端 1–65535 数值范围校验；但非法端口通常会被驱动拒绝，现阶段列为错误提示/回归缺口，不单独报安全漏洞。后续需查实际保存是否容许不可连接配置及错误回显；尚未运行浏览器、平台测试或网络连接。只维护审查台账，CI/CD/Flyway 暂缓，其他功能未审完。

### 2026-10-24 数据源测试连接与保存配置链对照（阶段 2/7 继续）

- 沿 DmDsController.connectDs→DmDsWebServiceImpl.testConnect→resolveConfigMap/mergeExistingConfig→DmDsServiceImpl.testConnect→RemoteDsSchemaService.realTimeFetchVersion 核对测试路径；对照 addDs/updateDs→persistAddDs/persistUpdateDs→upsertDsConfigs→fetchFullDsConfigFromExists 的正式路径。新建/编辑测试与保存共享 UI 数据转换、fetchDsConfigFromNotExist 和插件配置构造，测试使用临时 instanceId 并经 Worker 获取版本；保存后使用持久行、加密材料和后续缓存/Worker 取配置，不能将前半段一致性误当全链一致性证明。
- 编辑测试在 dsId>0 时继承已存密码及其他配置并可覆盖目标，已由 F-108 记录对象授权/凭据目的地址风险，不另编号。证书上传值经 UploadService4CertificateImpl.readCertificateData 从本人 EDITING 附件转为编码材料，成功保存后删除该临时附件；现有代码路径未证明测试/保存必然错位，但两请求之间附件过期、配置变更、存储/通知失败及 Worker 缓存更新仍需隔离验证。F-105 已覆盖证书文件缓存忽略 configVersion 的轮换问题。
- 后续回归应以同一草稿对照测试连接、保存、ID-only testConnect 与普通查询连接的真实 host/catalog/schema、SSH/TLS 模式和服务器身份；注入保存事务失败、附件过期、通知失败、多 Worker 轮换，核失败是否留孤儿证书或旧配置。当前没有执行上述动态验证；仅静态审查并更新进度台账，未修改业务代码。CI/CD 与 Flyway 流程继续暂缓，全仓其他功能仍未审完。

### 2026-10-24 DAO 对象缓存定时清理与失效（阶段 1/8 继续）

- 沿数据源新建时 upsertDsConfig→ObjectCacheDaoImpl.queryByDsId 追到 dal-cache-cleaner，新增 F-456。User/Worker/Cluster/DataSource 四类 CacheEntry 的 addTime 初始化为当前时间，但清理条件是 addTime+1h 晚于现在时删除，导致未到期条目每分钟被提前驱逐；真正过期条目在该条件下不会清理。idEnvCache 不在扫描内，也无对应显式清理方法。新建数据源的 queryByDsId 可在已插入行的同事务内读到行，因此未把首次配置写入机械判为必然静默跳过。
- F-456 目前只确认 TTL 与清理覆盖错误；对象变更/删除后的权限、路由、环境名旧值影响需沿具体消费者复核，不能由缓存存在直接宣称越权。回归需可控时间、更新/删除、多实例和 Context 停止矩阵。未运行定时器、测试或数据库，未修改业务代码。CI/CD 与 Flyway 流程继续暂缓，全仓仍在逐项审查。

### 2026-10-24 环境缓存与规则名称范围消费（阶段 3/8 继续）

- 将 F-456 延伸到环境改名→缓存→规则检查：updateDsEnv 更新元库但未失效 idEnvCache；SecRulesEngineImpl/SecRulesCheckSession4Batch 从该缓存把 envName 写入检查域；plus-sec-rules 对 Environment 范围的 PREFIX/SUFFIX/INCLUDE 使用名称匹配，命中结果控制 testSkipByRange。已缓存环境在同一 Console 改名后，名称范围可继续按旧名判断；EXACT 用 envId，与此不同。FetchRangeUtils 的范围展示同样可能滞后。该条件性影响已补原编号，不另起同根问题。
- 后续隔离回归需在改名前先预热缓存，分别测试名称前缀/后缀/包含、EXACT、改名/删除、双 Console 与不同规则动作；仅凭静态调用图不宣称所有安全规则或生产 SQL 已发生绕过。本轮未改业务代码、运行测试或数据库。CI/CD/Flyway 暂缓，全仓审查仍在进行。

### 2026-10-24 用户、Worker 与数据源对象缓存消费者边界（阶段 1/8 继续）

- 继续追 ObjectCacheDaoImpl.queryByAk/queryByWsn/ownWorker/ownDataSource 与 AbstractBasicProvider、WorkerController、DmDsController、WorkerServiceImpl.deleteWorker、DmDsWebServiceImpl.delDataSource。缓存的 TTL 反向和变更失效问题仍归 F-456。Worker 上报的 AbstractBasicProvider 会把缓存中的 WSN owner 与 AK owner 比较；握手阶段 AK/WSN 未绑定归属的独立缺陷已是 F-268，禁用账号 AK/SK 检查缺口已是 F-80，均不重复编号。
- 删除 Worker 后缓存可能短暂保留对象，但所查 WorkerServiceImpl.deleteWorker/其他具体 service 的后续数据库重查和状态条件需要按入口区分；不能仅凭 ownWorker 命中就说已删除 Worker 可继续执行管理动作。删除数据源时服务层 fetchAndCheckById 和生命周期更新也存在，不把缓存命中等同于仍可查询。后续需对配置下载、路由、删除重试及跨实例缓存分别做隔离动态矩阵。此次仅静态核对并维护台账，无服务/数据库请求、业务代码变更；CI/CD 与 Flyway 流程仍暂缓，全仓审查未完成。

### 2026-10-24 数据源改绑集群后的缓存路由（阶段 2/8 继续）

- 将 F-456 延伸到数据源 clusterId 更新：persistUpdateDs 更新 dm_ds.bindClusterId 并通知 onDsUpdate，但该通知只改配置版本与凭据/host，不失效 idDsCache。QueryServiceImpl.createSession 与 RemoteDsSchemaService.genClusterSendDTO、DmDsConfigServiceImpl.fetchSqlParserParameters 用旧 DsCacheEntry.clusterId 建立 Worker 路由，而新配置另按 dsId 加载。预热缓存后立即改绑时，保存成功后的新查询/元数据可能发向旧集群；旧集群是否可连接或执行取决于 Worker 与目标网络，未宣称跨租户泄露。
- 隔离回归应先预热旧缓存，再从集群 A 改绑 B，在同一 Console 及多 Console、清理 tick 前后分别核发送的 clusterId/WSN、持久 session 记录、实际连接结果和失败清理。作为缓存失效同根影响补 F-456，不重复编号。只读静态审查，未改业务代码或运行数据库/Worker；CI/CD/Flyway 暂缓，其他功能继续审查。

### 2026-10-24 数据源改绑环境后的规则与脱敏读取（阶段 3/8 继续）

- 将 F-456 再追到 dsEnvId：persistUpdateDs 更新元库环境绑定，但未失效 DsCacheEntry.envId。SecRulesServiceImpl.resolveCheckerRules 从旧环境读取查询/脱敏规则绑定，供 QueryAnalysisServiceImpl 普通查询预分析及 ConfigRServiceProvider 的 Worker 敏感配置 RPC 使用。预热后从无绑定 A 改到有脱敏 B，缓存窗口内可能仍得到 NOT_BOUND/无敏感规则；反向可能继续应用旧策略。configMasking 对 DANGLING 拒绝，但 NOT_BOUND 按当前契约允许继续查询并观察；实际明文字段返回还取决于权限、列和 Worker 等条件，不把静态链路等同动态泄露事实。
- 隔离回归需预热缓存，按 A/B 两环境的 QUERY/SENSITIVE 规则组合、MySQL/PG 目标、普通用户/root、同 Console/多 Console、清理 tick 前后，核查询预检、Worker 掩码配置、审计三态与真实结果一致。仅补 F-456 原编号；未运行测试、连接数据库或更改业务代码。CI/CD/Flyway 仍暂缓，全仓审查未完成。

### 2026-10-24 MySQL/PostgreSQL 会话只读初始化（阶段 2/7 继续）

- 核对 MyHooks/PgHooks、MySessionSpi/RdbSessionSpi、DefaultRdbSession、QueryEditorController 和 ConsoleQueryService 的只读配置链，新增 F-457：数据源 readOnly=true 会进入 MySQL 的 SessionContextDTO 并作为页面默认值展示，但 MyHooks.configSession 不设置它，MySupportSpi 又声明不支持会话切换；实际状态从服务器全局 read_only 读取，不能证明当前会话按配置只读。PG hook 走 Connection.setReadOnly，不能把 MySQL 结论泛化到 PG。平台环境 SQL 门禁与对象权限另行存在，本项不宣称任意写入越权。
- PgHooks.killProcess 对布尔取消结果的忽略已在 F-439，PgSession 保存点异常处理的覆盖/恢复仍需后续逐项检查。隔离回归要在 MySQL 8.0/8.4 与 PG 15/16 区分配置值、实际会话状态、权限门禁和受控写入结果。此次只读静态核查，未运行数据库/服务/测试，也未改业务源码；CI/CD 与 Flyway 流程继续暂缓，全仓未审完。

### 2026-10-24 PostgreSQL 保存点失败与自动重试（阶段 2/7 继续）

- 沿 PgSession.beforeQueryRequest/afterQueryRequest/throwQueryRequest、AbstractDsSession.executeQuery、DefaultRdbSession.execQuery 及 AutoExecJob.jobRunItem 复核事务保存点。正常 SQL 执行抛错会先形成 Error ResultMessage，不能写成“所有 PG 失败都没有错误消息”；setSavepoint 前置失败的无错误结果问题已有 F-87。补充一个同根条件交错：SQL 出错后 rollback(savepoint) 也失败且异常被忽略，RETRY 再次建保存点失败时进入 F-87 的缺失结果协议路径。首次 SQL 错误已触发重试，后续轮次才可能误判；不新增编号。
- 后续隔离验证应注入保存点创建/释放/回滚异常，核事务状态、重试轮次的 ResultMessage、自动任务终态和连接释放；分别覆盖 MySQL 无保存点路径与 PG 正常回滚路径。没有运行 JDBC/数据库故障注入或修改源码。CI/CD 与 Flyway 流程仍暂缓，全仓逐项审查继续。

### 2026-10-24 MySQL Socket 超时属性消费（阶段 2/7 继续）

- 核 MyConfig→MySqlDsFactory→当前 Connector/J 9.6.0 的纯内存 URL/Properties 解析，扩展 F-107：MySQL 工厂将秒级 soTimeoutSec 转为毫秒 Long 后放进 props，驱动解析后的 HostInfo 属性不含 socketTimeout；字符串值对照则保留该属性。MySQL connectTimeout 本来以字符串放入，样本中正常保留，不将其与 PG 的全部数字超时错配混为一谈。
- 真实黑洞网络/连接后无响应的等待边界尚未动态验证；Statement 超时与系统网络超时可能另行限制操作。后续 MySQL 8.0/8.4 和 PG 15/16 隔离回归要同时核属性映射与故障等待时间。仅更新两份台账，未调用 Driver.connect、数据库或平台测试，不改业务源码。CI/CD 和 Flyway 仍暂缓，全仓审查未完成。

### 2026-10-24 PostgreSQL 手工事务的 schema 切换与回滚（阶段 2/7/9 继续）

- 追踪 PgHooks.configSession/setCurrentSchema→QueryServiceImpl.changeSchema/rollbackSession→SessionAgent.updateStatus→PgMetaService.getCurrentSchema 与 ConsoleQueryService.txRollback。手工事务初始化先关闭 autoCommit 再以 SQL 设置 search_path；在事务中再次切换 schema 后执行 rollback，数据库设置可能随事务回滚。Worker 的 rollback finally 会尝试用 current_schema() 更新 StatusDTO，Console 的下一次 createQueryCtx 也会重取状态；因此不能仅凭 SET 的事务性断言后续查询永久使用错误 schema。
- 当前 txRollback 给前端发送 Info 和 Done，不单独发送新的 Status；切换期间/回滚后页面 tab.node、服务端会话状态、真实 current_schema() 是否保持一致，仍需浏览器+隔离 PG 真库验证。已有 F-32 覆盖 search_path 标识符拼接风险，F-31 覆盖 JDBC rollback 异常被吞，不能与本时序混同。回归应在 PG 15/16 覆盖初始 schema A、手工事务切 B、回滚/提交后同一会话查询裸表及恢复状态，另测 savepoint 错误与 schema 切换交错；MySQL USE 的事务语义独立核对。仅记录验证缺口，未新增确认缺陷；本轮未连库/浏览器、未改业务源码。CI/CD/Flyway 仍暂缓，全仓审查未完成。

### 2026-10-24 PostgreSQL 自动提交结果集的流式边界（阶段 2/7 继续）

- 对照 PgHooks.setFetchSize(200)、DataSourceConfig.autoCommit 默认 true、RdbSessionSpi/PgHooks 初始化及 DefaultRdbSession.receiveResultRows 的应用层上限，再只读检查当前 pgjdbc 42.7.10 PgStatement.executeInternal 字节码。新增 F-458：普通 autoCommit=true 查询不满足驱动游标条件，即使 fetchSize=200 也不能限制驱动在 ResultSet 交付前整批接收；平台 3000 行/结果字节上限在 next() 循环中，无法作为首次接收内存上限。手工事务 autoCommit=false 的路径有条件可用游标，不扩大为 PG 全部查询都非流式。
- 需隔离 PG 15/16 做宽列大结果集、自动提交/手工事务、在线/任务、取消/超时的 Worker 峰值内存和服务器事务观测；MySQL 的流式条件独立验证。未实际运行 SQL、压测或连接数据库，只更新两份台账并维持源码只读。CI/CD 和 Flyway 流程暂缓，其余全仓仍未审完。

### 2026-10-24 结果行数/文件字节限制的配置入口再核（阶段 2/3/7 继续）

- 追 DmDsUtils.safeGetConfSize/fetchResultLimit/fillRequestConfig、RootUserConfig 的在线/任务默认值及范围、DefaultRdbSession.receiveResultRows、ImplResultSetMetaBuild/ResultStorage/FileResultSetOutputStream 的实际消费。任务 taskMaxRecordCount=-1 是明确“不限”契约，不能仅以循环只在 >0 时截断报缺陷；经自动执行打包时漏加载 taskMax 键并回退 3000/200 的问题已有 F-331。basic 在线配置使用正数范围；full 数值校验反转已是 F-391。文件触限异常类型不匹配/结果终态问题已有 F-378/F-380，不重复。
- safeGetConfSize 仅 parseInt、不在消费端钳位；若外部错误配置进入元库，实际效果需按配置模式、缓存开关与 FileResultSetOutputStream 的负值比较分别验证，不能把负数字节上限一律称为“无限制”。后续隔离回归须组合 basic/full、在线/任务、0/-1/超大值、缓存开/关、MySQL/PG 及驱动侧大结果接收；未运行 SQL/文件/数据库测试，也未改业务代码。CI/CD/Flyway 暂缓，全仓审查继续。

### 2026-10-24 结果文件下载的主账号/子账号授权一致性（阶段 2/3/9 继续）

- 沿 QueryEditorController.exportResult/downloadResult、DmAuthServiceForBizImpl.checkResultFile/checkRoleAuth、DsQueryEditorServiceImpl.queryUserFileByUniqueId 与文件 mapper 核对，新增 F-459。主账号可通过角色与结果文件前置归属检查，但下载服务只返回 file.userId==当前 uid 的行；主账号下载同主账号下子账号已生成的有效文件时拿到 null 并在 Controller 解引用报错。导出路径直接取文件行，不经此窄化方法，两个入口契约不一致。需已知 ID、非空文件与在线 Worker；不是跨租户文件读取。
- F-43 已覆盖直接下载原始结果的脱敏问题，F-403 已覆盖失败转换文件可下载，F-405 已覆盖短读仍报 100%，本项只记录主账号访问矩阵错配，不重复安全结论。隔离回归应对主账号、创建者、同租户其他子账号、跨租户及文件状态做 export/download/page 一致性矩阵；未调用 HTTP、下载真实文件或运行浏览器。业务源码未改，CI/CD 与 Flyway 流程暂缓，全仓审查仍未完成。

### 2026-10-24 关闭结果页与异步导出源文件生命周期（阶段 2/3/9 继续）

- 沿 Result.vue 的关闭标签/导出状态、QueryEditorController.closeResultWindow/exportResult、ResultSetRServiceProvider.convertFile 队列以及 RemoteFileServiceImpl 定时清理追踪，新增 F-460：转换任务已受理但还在队列时，关闭源结果标签会把源文件标为 Delete；每分钟清理对 Delete 优先物理删除，不受容量与两分钟活跃文件保护。若清理先于转换任务读取源文件，导出失败且标签上的 trackId/进度也已被清掉。转换已读完源时不受此交错影响；与 F-44 的通知先于建档、F-403/F-404 的产物状态门禁不同。
- 隔离回归应占满转换队列，提交后关闭源标签并触发清理，再释放任务；核源文件租约、导出终态和用户可恢复的任务入口。普通未导出标签仍需按策略清理，不能为修复导出而永久保留所有缓存。本轮只读静态审查，未运行浏览器、文件清理、Worker 或数据库；仅维护两份台账。CI/CD/Flyway 暂缓，全仓其他功能仍未审完。

### 2026-10-24 MySQL/PostgreSQL 执行计划解析与估算消费首轮（阶段 2/3/7 继续）

- 读取 datasource 插件的 MyExplainPlanSpi/PgExplainPlanSpi、ExplainPlanSpi.supportByQueryType、SplitQueryType.allowPlan、SqlRowEstimator 的分析/改写/执行/估算节点匹配及已有 F-331 等台账去重。MySQL 以表格 EXPLAIN 行创建节点，再以行为关系补对象路径及字面量插入行数；PG 解析文本计划的 cost/rows，supportByQueryType 只允许 SELECT 且排除 INSERT/UPDATE/DELETE/MERGE，字面量 INSERT 可走行为行数。PG UPDATE/DELETE 无此原生估算是当前能力边界，不从函数名称推断它们已有完整优化建议。
- 尚需隔离 MySQL 8.0/8.4 与 PG 15/16 核单表/多表 UPDATE、DELETE、INSERT VALUES、INSERT SELECT、CTE、带参数/分区表、计划格式变化、无权限/超时、零行/估算未知及结果解析失败矩阵；不能用已有函数级测试替代真实驱动计划和工单风险/路由验收。本轮未运行 EXPLAIN、数据库或服务，未新增未经证实的缺陷编号；仅维护进度台账。CI/CD/Flyway 暂缓，全仓审查继续。

### 2026-10-24 MySQL 多目标 DML 估算关联复核（阶段 2/3/7 继续）

- MyExplainPlanSpi 的两个实现均把传统 EXPLAIN 的 table 列存为初始 objectPath，再按行为 action 名或对象路径末段匹配第一个节点，并把该节点改写为受影响对象的完整路径。SqlRowEstimator 与 DmlExplainPreInitHandler 仅汇总路径与行为 subject 精确相同的节点。对于表别名、同名跨 schema 或多个受影响目标，存在匹配不到目标或多条行为复用同一节点的静态风险；具体行数偏差仍取决于 MySQL EXPLAIN 实际 table/select_type 输出和解析器关系集合，本轮不新增确认缺陷编号。
- MyRewriteSpiBatchTest 明确拒绝多表 UPDATE/DELETE 的分批执行，因此不能把该风险直接写成“分批变更会错估多表”；普通工单 DML EXPLAIN 和 SqlRowEstimator 的适用性仍须按调用入口验证。下一步用隔离 MySQL 8.0/8.4 对照单表、JOIN 单目标、双目标及 alias/同名跨 schema 的真实计划、行为 subject 和最终 estimatedAffectedRows；还应核实估算未知时审批/风控的降级策略。未运行真库或平台测试，业务源码未改，CI/CD/Flyway 暂缓。

### 2026-10-24 旧工单预分析部分估算与页面摘要（阶段 3/9 继续）

- 对照 DmlExplainPreInitHandler 的 UNSUPPORTED/FAILED/跳过分支、部分 null 行数汇总、已有 DmlExplainPreInitHandlerTest、ticketDetail.vue 摘要文案和已有 F-406/F-119。新增 F-461：旧工单页面只用 skipped/failed 选择“至少 N 行”文案，没有把 UNSUPPORTED 或其他 null 估算计入未知。可估算 INSERT 与不可估算 PG UPDATE 并存时会显示“预计影响 1 行”，但实际只有部分下界。F-406 是 v2 风险输入问题，本项是旧页面展示契约错误；不把它误报成审批必然放行。
- 回归需让预分析完整结束并核逐条状态、摘要、风险字段，覆盖成功+不支持、成功+失败/跳过、全未知及多目标场景；MySQL/PG 均须包含。没有运行浏览器或数据库，仅维护审查台账；CI/CD/Flyway 流程暂缓，全仓剩余功能继续审查。
- 进一步核 RiskLevelConfig.levelByRows 与 RiskAssessor：未知或非正行数的行数维度为 LOW，但最终等级是 SQL 类型、规则命中和行数三维最大值；无 WHERE、危险 DDL、命中高等级规则仍可抬高风险。因此 F-461 只断言摘要错误，F-406 的部分行数低估只在其他维度未抬高时可能影响最终等级，不宣称所有不支持 EXPLAIN 的工单必为 LOW。旧工单 DmlExplainPreInitHandlerTest 已明确覆盖部分 null 求和，未覆盖页面文案与真库行为。

### 2026-10-24 JWT 来源优先级与 Cookie 续签身份（阶段 1/9 继续）

- 核 JwtServiceImpl.verify 查询参数→header→Cookie 的来源优先级、JwtManager.preHandle 选中身份后的用户/AK/权限检查，以及 refreshJwtTokenPeriodOfValidity 始终读取 Cookie、却按选中身份生成新 JWT 的交叉路径。新增 F-462：当 A 的 URL JWT 与浏览器 B 的 Cookie 同时到达时，请求按 A 鉴权，却可能用 A 身份覆盖浏览器 Cookie，后续会话随之切到 A。触发需有效 A 凭证、B Cookie 实际随请求发送并被浏览器接受写回；不是匿名授权绕过。URL 凭证本身可进历史/日志等是相关设计风险，但本项重点是多来源凭证混用后的会话植入。
- 查 WebConfigurer 注册拦截器与无请求体的受保护 POST 路由作为静态可达例；控制台大部分接口是 POST，普通跨站 GET 链接和默认 SameSite=Lax 不能直接视为复现。需隔离浏览器按同站/跨站、Domain/Path/SameSite、URL/header/Cookie 身份组合验证请求身份及 Set-Cookie。此前 F-03/F-11/F-231 涉不同根因，不重复。本轮未调用真实接口、运行浏览器或改源码；CI/CD/Flyway 继续暂缓，认证与其他模块仍未全量完成。

### 2026-10-24 已建立 WebSocket 的账号状态与会话撤销（阶段 1/2/9 继续）

- 沿 WebSoInterceptor 握手→WsChannel 保存连接/处理消息→WsChannelStore 注入握手 uid/puid→ConsoleQueryService 角色检查→QueryServiceImpl 按 uid 查询 session，新增 F-463。账号禁用/退出/JWT 到期后，已有 WebSocket 没有后续认证状态复核或服务端撤销；子账号角色变更会影响后续查询，但禁用标志不在角色检查中，主账号的角色检查直接通过。管理员更新子账号 disable 的 RdpUserServiceImpl 路径只写用户行；未找到 WsChannel 撤销调用。正常前端退出会主动 closeWebSocket，这不能代替其他设备/非标准客户端连接的服务端失效。
- 该风险以合法旧连接、属于同 uid 的已建查询 session、未撤销的数据源/对象权限和数据库账号为前提；不扩大为匿名建连或跨 uid session 劫持。应在隔离环境用禁用主/子账号、角色移除、AK 轮换、JWT 到期、异地退出与多 Console 节点矩阵验证 SQL/语言/事务请求的拒绝和会话清理。本轮未运行服务、WebSocket 或 SQL，也未修改业务源码；CI/CD/Flyway 流程继续暂缓，全仓审查仍未完成。

### 2026-10-24 WebSocket 普通断连与应用上下文停止的生命周期（阶段 1/2/9 继续）

- 对照 WsChannel.afterConnectionClosed/closeAndLog、WsChannelStore.closeChannel：正常 WebSocket 关闭回调会移除对应 channelKey，最后一条连接在 closeAndLog 路径也会移除 sessionMap 的 uid；未把正常断连直接报成连接映射永久泄漏。异常消息的解析失败当前仅记错误日志、不主动关闭连接，是否需要错误率/负载限流仍待协议与压测验证，本轮不单列未经证明的资源耗尽缺陷。
- 另查 WsChannel.init/stop 与 DmGlobalEventBus、UnifiedPostConstructUtils、Console 启动/停止调用，并只读反汇编当前 dami-0.56.jar：Dami.bus 静态单例，TopicListenPipeline.add 追加监听器，unlisten 可用；WsChannel.stop 为空。新增 F-464，限于同 JVM/类加载器内重复 init 或应用上下文重建时旧监听器无法回收并重复接收事件，不宣称整 JVM 退出后仍泄漏。回归需在隔离环境进行 init→stop→init、事件单次投递、旧实例可回收、旧 socket 清理与并发解绑矩阵；未启动 Console、修改源码或运行测试。CI/CD/Flyway 暂缓，其他已实现功能仍待逐项审查。

### 2026-10-24 WebSocket Origin 与浏览器 Cookie 边界（阶段 1/2/9 继续）

- 沿 WebSoMetadata.setAllowedOrigins("*")、WebSoInterceptor/JwtManager 握手认证、JwtServiceImpl Cookie 兜底和 WsChannelStore 消息派发，新增 F-465。服务端未限定可信网页来源；当浏览器在第三方页面发起的握手实际携带目标站会话 Cookie 时，该页面可建立并读写受害身份的 WebSocket。SQL 仍受既有角色/资源/规则/数据库账号约束，本项不等于任意 SQL 执行。
- 可达性必须区分跨源与跨站：默认 SameSite=Lax 通常阻断不同站点的跨站 WebSocket Cookie，但同站不同源、显式 SameSite=None 或代理改写等可能满足条件；RdpWebUtils.newCookie 自身未设 SameSite。下一步以隔离浏览器抓实际握手 Cookie、Origin、Set-Cookie 和回显，再对照部署域名/代理策略验收；本轮仅静态代码与配置检索，未运行浏览器或发送网络请求。CI/CD/Flyway 仍暂缓，全仓审查继续。
- 对照握手失败路径：WebSoInterceptor 把 JwtCheckResult 放入 attributes，WsChannel.afterConnectionEstablished 在检查失败时写错误并关闭，不把“先返回 true 完成握手”误判为未认证消息可继续执行。连接关闭与已建立连接后授权状态变化分别由本轮普通断连检查和 F-463 覆盖，F-465 只针对允许任意来源且浏览器实际携带 Cookie 的初始握手。

### 2026-10-24 查询消息错误终态与 executor 停止（阶段 2/9 继续）

- 复核 WsChannelStore 的语言请求反序列化、ConsoleLanguageService 的上下文构造/异常边界、frontend/src/services/socket.js 的 pendingRequests 与 5 秒超时：可关联 requestId 的语言异常被服务端通用 catch 吞掉、客户端只能等超时，已由 F-254 覆盖；pending 项会在超时或 WebSocket 断连时清除，不重复声称浏览器 Promise 永久悬挂。SQL 查询异步轮询出错不保证 Done 已由 F-37 覆盖；WsUtils 发送失败只记日志和 DROP 丢消息已由 F-33 涉及。本轮未由这些路径另起编号。
- 沿 ConsoleQueryService.stop→QueryTaskExecutor.close→UnifiedPostConstructUtils.doDestroyConstruct 发现独立的 F-466：close 等待所有 worker TERMINATED，没有整体时限，3 秒只周期打印；在途任务若被不响应中断的 I/O 卡住，统一停止会停在此处，后续 bean 的 stop 无法执行。该风险需要真实阻塞前提，不把常规 RPC 说成无超时；F-39 的 timer 未停止是另一问题。需隔离故障注入验证停机期限、query/session 对账与后续资源关闭。本轮未运行服务/测试、未改业务源码；CI/CD/Flyway 仍暂缓，其余全仓继续审查。

### 2026-10-24 MySQL/PostgreSQL 建连、会话初始化与取消入口去重（阶段 2/7 继续）

- 重新沿 MySqlDsFactory/PostgresqlDsFactory.create→RdbSessionFactory.createSession→AbstractDsSession/DefaultRdbSession.initSession→MyHooks/PgHooks.configSession 核连接所有权与状态初始化。驱动建连成功、返回 DsObject 前初始化抛错时物理连接不关闭已是 F-376；PG 可选 SET 失败只记日志继续交付是 F-453；MySQL readOnly 配置未设置到会话是 F-457。PG 配置顺序为 isolation/readOnly/autoCommit/schema，MySQL 为 schema/autoCommit/isolation，当前静态检查未由顺序本身证明新的必现错误；手工事务下 schema 切换/回滚状态仍需 PG 15/16 真库矩阵。
- 核 MyHooks.killProcess 的 KILL QUERY 参数化实现与 DefaultRdbSession.killCurrentQuery，确认普通 MySQL 会话由 MySession.killCurrentQuery 覆盖，实际走 Connector/J abortInternal；其提前清执行标志、吞取消异常已在 F-377。不能仅凭 MyHooks 中备用 hook 的参数化语法，误报普通 MySQL 查询取消必然失败。PG 取消 hook 对 pg_cancel_backend/pg_terminate_backend 布尔结果不判断已有相关发现。需隔离 MySQL 8.0/8.4 与 PG 15/16 测正常取消、权限不足、连接已断、取消与执行线程竞态、事务回滚/只读切换及资源 close 次数；本轮未连库或运行测试，未改业务源码。CI/CD/Flyway 仍暂缓，全仓审查继续。

### 2026-10-24 多结果读取、异常终态与 JDBC 关闭（阶段 2/7 继续）

- 沿 RdbSessionSpi 默认 fetchMoreResult=true→DefaultRdbSession.execQuery/handleRs/receiveResultRows→AbstractDsSession.executeQuery→SessionAgent.failedAndContinue→AutoExecJob.jobRunItem 检查。单个 ResultSet 由 try-with-resources 关闭，PreparedStatement 在 execQuery finally 关闭；不能概括为多结果遍历均泄漏。已记录的 F-35（取消截断）、F-36（结果缓存最终 flush 错报成功）、F-37（Console 轮询异常缺 Done）和 F-87（底层执行异常无 Error ResultMessage）分别保留。
- 将“首结果成功后 Statement.getMoreResults/getUpdateCount 抛错”作为 F-87 同根路径扩展：异常发生在内层结果错误包装之外，统一 catch 与 Agent 的 After phase 没有补 Error ResultMessage，自动执行仅凭 Error 消息判失败，可能误报多结果任务成功。初次 executeStatement 异常有 Error ResultMessage，不能混为一谈。后续需隔离 MySQL 8.0/8.4、PG 15/16 以可控 Statement 注入推进阶段错误，再以真库存储过程/多结果场景验证语义、文件状态、审计及资源关闭；本轮仅静态源码检查，未连库/运行测试或改业务源码。CI/CD/Flyway 暂缓，全仓尚未完成。

### 2026-10-24 数据源前端草稿、测试连接与临时证书生命周期（阶段 2/9 继续）

- 对照 AddDataSource.vue 两个按钮、DataSourceInfo.buildDsSubmitPayload/syncAddDsUiFormToKvConfigs、DmDsWebServiceImpl.resolveConfigMap/testConnect/addDs/updateDs 与证书 consumeEditing/deleteRecord。测试与保存确实都使用相同 payload 构造函数；编辑空密码服务端会与持久配置合并，不能概括为测试与保存表单字段不一致。仍存在保存后持久配置/Worker 缓存和临时测试路径的动态验证缺口，原台账已记录。
- 新增 F-467：两按钮 loading 独立，可并发提交含同一 upload:id 证书引用的草稿；保存事务成功后 deleteCertificates 删除 EDITING 附件，而稍后才执行 resolveConfigMap 的测试请求会在 readCertificateData/consumeEditing 找不到附件，呈现测试报错，尽管持久配置已保存。testConnect 的 resolveConfigMap 位于其内部连接 try/catch 外，因此不是必然返回结构化 success=false。需隔离控制请求/证书读取顺序，覆盖新增/编辑、MySQL/PG、CA/双向 TLS、失败保存与多次点击，并核最终配置、附件清理和 Worker 实际连接。本轮未运行浏览器/HTTP/数据库或改业务源码；CI/CD/Flyway 暂缓，全仓继续。

### 2026-10-24 数据源编辑回填、主机与认证/TLS 字段转换（阶段 2/9 继续）

- 继续对照 DmDsConfigUiPanelFactory.generalPanel/splitHostPort、DataSourceInfo.initAddDsUiPanels/collectAddDsFieldDefaults/getAddDsConfigMap、UiFormField/NetworkAddressField、DmDsConfigUiDataFactory.toKvMap/authData/sshSslData 和 DmDsWebServiceImpl.mergeExistingConfig。MySQL/PG 普通 host 的已保存值按最后一个冒号拆成地址/端口，前端 NetworkAddressField 再生成 host:port；IPv6 字面量的冒号能力边界已有 F-454，不另编号。端口目前主要检查非空，未找到 1–65535 范围强校验；驱动一般会拒绝非法端口，仍列输入提示与真库回归缺口，不单独报安全漏洞。
- 现有证书回填为 configured://certificate 占位值，前端 getAddDsConfigMap 跳过该占位，服务端编辑时 mergeExistingConfig 保留旧材料；密码字段空字符串也被前端省略并在服务端合并。认证方式切换时 authData 会按新 securityType 清除不再适用的用户名/密码；SSL 禁用/TRUST 或 CA 等分支也清除不适用证书字段，不能仅凭隐藏字段仍在前端对象中断言旧秘密会参与实际连接。仍需隔离浏览器验证编辑回填→改 host/port→测试→保存→重开页面的 MySQL/PG、SSH/TLS、不同认证模式及空/上传证书矩阵；本轮只读代码核对，未运行浏览器/HTTP/数据库，也未修改业务源码。CI/CD/Flyway 暂缓，全仓未审完。

### 2026-10-24 SQL 工作台页签本地持久化与退出（阶段 2/9 继续）

- 检索当前 SQL 页面与 QueryEditorController 未找到用户可操作的“查询历史/收藏”实现入口，不把未实现能力误报为执行链缺陷。转而核当前页签恢复：storeQueryTabs 对 localStorage 克隆会清空 rawTableData/result，保留 SQL 草稿文本并按 uid 存储；storeActiveTab 对 DATA 页签将整个响应式 currentTab 交给 TabManager.setTabData。初步误判其 resultSet 必然写入 IndexedDB，进一步核当前 Dexie 4.0.11 的 Table.add 直接传 core.mutate、以及结构化克隆对 Proxy 抛 DataCloneError 后，撤销 F-468 的已确认本地结果留存结论；该编号保留为已撤销、不计独立缺陷。实际写入成功/失败和旧缓存状态需浏览器检查，不能仅从调用语句推断。正常关闭单页签请求 deleteTabData，“关闭全部”分支未发现当前 UI 调用，不作为普通用户场景。
- 回归应隔离 MySQL/PG 表数据，在切页签/离开/退出/切账号/重开时直接观察 IndexedDB 的写入结果、Promise 拒绝与 localStorage 草稿，区分“恢复失败”与“原始结果落盘”两种互斥结论；再按真实行为评估设计允许保留的 SQL 草稿、脱敏后内容和旧版本缓存升级。未运行浏览器或读取真实数据，仅静态源码/本地依赖核对，业务代码未改。CI/CD/Flyway 暂缓，全仓仍未完成。

### 2026-10-24 SQL 页面原生可见性监听与卸载（阶段 9 继续）

- 核 frontend/src/views/sql/index.vue mounted/beforeUnmount、handleGetDsSetting 与事件总线实现：应用总线四个主题有卸载解绑，且定向检索未见其他页面订阅同名主题，不能直接说其 off(event) 已破坏其他当前监听。document.visibilitychange 则是匿名闭包，mounted 注册后没有 removeEventListener；新增 F-469。页面离开后旧组件仍被 document 引用，切回浏览器标签时若旧 currentTab 有 dsId、msgFromWs=false，可重复请求状态 API，并可能向当前 WebSocket 发旧 sessionId 的 RECOVER_STATUS。后端鉴权仍独立生效，不把旧请求等同于越权。
- 下一步隔离浏览器在反复进入/离开、退出/切账号、旧页签有/无 sessionId 和状态请求晚到时观察监听数、HTTP/WS 次数及内存保留；本轮未运行浏览器、服务或数据库，业务代码未改。F-468 仍为已撤销待验证的 IndexedDB 结论；两者不能混为同一缺陷。CI/CD/Flyway 暂缓，全仓审查继续。

### 2026-10-24 SQL 数据编辑页签切换与未提交草稿（阶段 3/9 继续）

- 沿 SQL 页面 handleChangeTab、sqlMixin.dataViewIsEditing、LuckySheetDataView.handleEmptyUpdate/handleGetTableData/handleSubmit 追踪 DATA 页签的未提交增删改。新增 F-470：切换时虽计算 isEditing，仍无确认地清空 addRows、deleteRows、updateCellList；离开 DATA 时组件卸载并销毁 Luckysheet，返回后的 mounted 路径跳过未提交确认。已确认追踪状态与提交候选丢失，不把具体可见单元格是否留在 tab.options 说成必然，也不推断服务端已执行任何写入。
- 单页签关闭有未提交确认，但它不覆盖普通页签切换。后续需在隔离浏览器/库对 MySQL 8.0/8.4、PG 15/16 的新增、删除、更新及组合操作，验证切换/返回、确认与取消、刷新、在途提交、生成 SQL 和数据库最终状态。当前只读静态审查，未运行服务、浏览器、数据库或测试；仅维护两份审查文档。CI/CD 与 Flyway 流程继续暂缓，全仓仍未审完。
- 追加核对右键菜单与 handleTabAction：当前可见“关闭其他标签”直接批量移除其他页签并关闭查询会话，不经过单页签 DATA/STRUCT 草稿提示；新增 F-471。仅确认前端丢失草稿/恢复入口及关闭请求发出，不断言后端事务最终提交或回滚。隔离回归需覆盖保留页签之外的 DATA/STRUCT 未提交修改、确认/取消、关闭失败及 MySQL/PG 会话状态。
- 再核 removeTab 与 LuckySheetDataView 的全局表格元数据：关闭非当前页签时 removeTab 错删 this.active 键，当前 DATA 组件仍可继续挂载并按 activeKey 读取已删除的 column 映射；新增 F-472，限定表头重绘/排序等再次访问该映射时触发，后续刷新数据可重建。需在隔离浏览器复测多页签关闭顺序、当前 DATA 的表头/排序/编辑及元数据清理；未运行动态测试，CI/CD/Flyway 继续暂缓。
- 继续核对 LuckySheetDataView 取数与 WHERE/ORDER BY 输入：取数成功无条件写同一页签的结果、定位键和分页，输入可在前请求期间再次触发；新增 F-473，限定旧请求晚到时的数据编辑视图/条件错配。F-470、F-472、F-473 的 DATA 初次取数场景受既有 F-51 阻断，须在恢复转换或隔离响应桩后动态验证，不能宣称当前浏览器正常路径已复现。F-471 的 STRUCT 草稿路径不受 F-51 限制。全仓未审完，未执行浏览器、服务或数据库测试。
- 纠错：LuckySheetDataView 取数在 await 后才 setLoading(false) 看似缺 finally，但公共 services/http/request.js 的一般 HTTP 错误路径 catch 后返回错误对象，业务 success=false 也正常返回，因此不能由 F-51 直接推出全页 loading 卡住。只有调用链真的抛出或后续同步处理异常时才可能留下 loading；当前无新增独立编号。

### 2026-10-24 表结构同类页签复用与初始化归属（阶段 3/9 继续）

- 复核 StructView 的定义加载、生成、逐条执行和关闭报告；F-179～F-184 已覆盖生成预览版本、失败继续/重放、初始化失败和执行未终态关闭，不重复编号。新增 F-474：SQL 页仅按 type=STRUCT 挂载单个无 key 的组件，而 StructView 的初始化 watcher 只看 editorType；两个 EDIT_TABLE（或两个 CREATE_TABLE）页签之间切换不会触发新页签初始化。组件局部预览/权限/面板状态也跨页签沿用；已初始化页签的 formData watcher 可能把旧预览标为过期，故不声称旧 SQL 必然可直接执行。
- 还追到 A 定义请求在途时切至同类型 B 的交错：响应处理使用动态 this.tab，把 A 的定义写入 B，并随后以 B 为目标加载结构，形成混合版本。隔离浏览器回归应覆盖首次打开 B、已初始化 B、不同 MySQL/PG 方言、A 请求慢返、旧预览/权限显示和执行/工单目标一致性。当前只读静态审查，未运行浏览器、服务或数据库；CI/CD 与 Flyway 流程继续暂缓，全仓仍未完成。

### 2026-10-24 已有 QUERY 页签重复打开与会话替换（阶段 2/9 继续）

- 沿 handleAddTab(hasSameTab)→createSession→QueryEditorController→DsQueryEditorServiceImpl→QueryServiceImpl 复核：同 key QUERY 页签被再次打开时，无条件请求新 sessionId；手动事务模式每次产生新 UUID 并创建 Worker 会话，前端覆盖旧 ID 而不关闭旧会话，新增 F-475。进一步追 ConsoleQueryService 后修正自动提交边界：此模式打开时只分配 UUID，查询按需建会话，但正常完成路径会主动关闭，故不将“曾执行过自动提交查询”直接等同持续滞留；仅查询在途或关闭失败的交错另验。Worker 有 idle 清理，滞留多久取决于配置和实际活动；静态结论不等于永久泄漏或事务被提交。
- 隔离回归需覆盖 MySQL/PG 手动事务未提交锁、自动提交首次执行前/后、连续重开、创建/关闭失败与页面关闭，核 Worker 真实会话数、旧 ID 可达性和事务终态。未运行数据库/浏览器测试；仅更新两份审查台账，CI/CD 与 Flyway 流程仍暂缓，全仓继续。

### 2026-10-24 Faker 启动/关闭线程边界（阶段 3/7/8 继续）

- 重走 FakerServiceImpl.execute→FakerTools.START→FakerEngine.waitThreadStart，以及任务取消/工具会话关闭→FakerTools.close→FakerEngine.stop(true)；启动建档顺序已有 F-277，会话消失/空状态和通用 Future 取消屏障已有 F-132/F-284/F-129，不重复。新增 F-476：START 仅调用 Thread.start，不等待 worker 在 run 内赋值线程字段；若紧接着 CLOSE，waitThreadExit 的 isTerminated 对仍为 null 的字段调用 getState 抛错。ToolObject.close 吞关闭异常后移除目标，平台可误以为工具会话已关闭，实际 worker 收敛未经确认。限定 startup→close 交错，不声称正常运行时必现或线程永久泄漏。
- 下一步隔离回归需用受控 ThreadFactory 固定 start→run 窗口，再分别测部分/全部 worker 未进入 run、写入中取消、MySQL/PG 连接清理和异步任务终态。现阶段只读源码，未启动 Faker、改代码、运行数据库或并发测试；CI/CD/Flyway 仍暂缓，全仓未完成。
- 继续沿 FakerController.close→FakerService.close→ToolsServiceImpl.closeSession 和 AsyncTaskServiceServiceImpl.cancelTask 核授权：按 uid 找不到他人工具会话时 closeSession 静默返回，Controller 仍按全局 bizId 取消其异步任务。扩展既有 F-58 到取消/关闭入口，不另编号；仅确认他人任务状态可能被取消，不断言其数据库写线程已可靠终止。复测须含 A/B 用户知道对方 sessionId 的暂停、恢复、取消、读配置权限边界。
- 新增 F-477：producer/writer 建立数据库 Session 失败等不可恢复异常使 worker finally 调 engine.stop(false)，RUNNING 被发布为 COMPLETE；FakerAsyncTask 只看该状态就把任务标成功，不核目标数量或失败原因。与 F-132 的会话消失误报完成不同，此处工具会话仍可存在。需隔离 MySQL/PG 连接失败、部分写入后故障与正常达标矩阵核终态/进度/真实行数；未运行实际任务、改源码或连库。
- 追正常达标后资源链，新增 F-478：FakerAsyncTask 见 COMPLETE 只 finishTask，通用回调只写异步任务 COMPLETE，未调用工具会话关闭；Worker ToolSessionManagerImpl 的 idle 清理/stop 均无实质关闭逻辑，完成的会话持续计入 maxToolsCount。已纠正 F-277 之前“任务正常完成即会话也关闭”的过强边界。工作 JDBC Session 由 worker try-with-resources 关闭，本项仅断言工具会话槽与对象留存；MySQL/PG 连续任务和日志保留策略须隔离验证。CI/CD/Flyway 继续暂缓，全仓审查仍在进行。
- 测试证据：plus-faker/src/test 现有配置、seed 与 realdb 示例，但定向搜索 FakerEngine 引用只见 Dm/Hana/MySQL/Oracle/Redshift 示例里的注释调用；未发现本轮 F-476～F-478 的生命周期、故障注入和槽位回收专项测试。此为当前检索范围的覆盖缺口，不断言全仓/外部测试均不存在，也不把未运行的测试标为失败。

### 2026-10-24 Faker 页面历史与 Dock 取消时序（阶段 3/8/9 继续）

- 对照 TableList 的 COMPLETE 按钮/handleCloseModal，确认普通“关闭”只清本地弹窗，不调用 dmFakerClose；补充 F-478 的前端可达性。完成后用户不会自动释放工具会话；历史查看若依赖该会话应另有快照设计。Faker 专用 close API 又先按 uid 查会话，找不到他人会话静默返回，之后按全局 bizId 取消任务，已纳入 F-58。DockTaskController 则按当前 uid 查任务，不把它误报为同一跨用户授权缺陷。
- 对照 AsyncTaskServiceImpl.cancelSchedule、CgFutureObj、ScheduleExecutor 的 Future 终态与 FakerAsyncTask 的检查顺序，扩展 F-129：Dock 取消先发布 CANCEL，若发生在 Faker tick 的 isInterrupted 检查之后、Delay 排程之前，TaskWorker 因 Future 已 done 不再重排，FakerTools.close 无机会执行；已排好的 tick 一般可走关闭，但若它先看到 COMPLETE，也会在中断检查前返回。结论限定这些可构造交错，不声称每次取消都会留写线程。需隔离 MySQL/PG 验证任务状态、工具会话和实际数据库写入在各交错的最终一致性。未运行浏览器或 DB；CI/CD/Flyway 继续暂缓，全仓仍在审查。

### 2026-10-24 外部登录 Provider 与 SSO state 清理生命周期（阶段 1/7 继续）

- 沿 DmHomeController.requestJumpUrl→CsrfTokenServiceImpl.storeJumpUrl/pullToken→CallbackController.auth→钉钉/飞书/企业微信 LoginProviderSpi.authLogin→LoginServiceImpl/queryProviderBindUser 检查。三个 Provider 正常返回的外部身份键分别为 unionId/unionId/userid，平台优先按 externalUID+bindType 查绑定；当前 CallbackController 和 LoginServiceImpl 都选固定 ROOT_USER_UID 的主账号。queryByUnionInfo 的 mapper 只有 union_id+bind_type、无 puid，但仅凭这一点及当前部署模型不能证明跨租户登录，本轮不新增此结论。state 未绑定浏览器、消费非原子且不检有效期已有 F-73/F-74；飞书失败响应缺 success 检查已有 F-444，角色映射重复名/首次注册已有既存发现，不重复编号。
- 新增 F-479：CsrfTokenServiceImpl.init 启动 daemon 清理线程，cleanerToken 无退出条件，stop 为空。同 JVM 重建 Console 上下文时旧线程继续持有旧 DAO、与新线程重复清理；普通 JVM 退出 daemon 会结束，不能表述为进程外永久泄漏。需要隔离 init→stop→init、DAO 关闭/失败和令牌到期矩阵验证。未调用外部 IdP、运行 Spring 或改业务源码；CI/CD/Flyway 仍暂缓，全仓审查继续。
- 对照 DingApi 的模板创建、实例详情、节点预测、撤销与 DingClient.retryCall 的异常边界，扩展 F-355 到存量直连钉钉：DingClient 先把 TeaException 包成 ThirdPartyApiException，DingApi 外层 catch(TeaException) 的预期错误特化因此不能命中。仅确认错误分类/提示失真，不从中直接推出审批已执行或本地状态一定无法同步。飞书/企微的同根现象已在 F-355，故不重复编号。需要 SDK 桩跨真实 retryCall 验证模板不存在、实例不存在、撤销 15 秒限制、普通 403/500 和调用方补偿。此轮无外部请求。

### 2026-10-24 钉钉应用令牌缓存与失效恢复（阶段 1/4/7 继续）

- 沿 DingClient.getToken/cacheToken→retryCall/callApi→DingApi 审批与组织接口核对，新增 F-480：应用 token 只在首次获取后长期缓存，没有有效期；唯一清缓存分支依赖普通 Exception 的中文消息匹配，SDK 的 TeaException/ApiException 会先被其他 catch 包装并抛出，因此这些失效响应不会触发刷新，后续调用继续使用旧 token。条件是远端以对应 SDK 异常报告令牌过期/撤销，不宣称所有失效格式都必现，也不把用户 OAuth access token 登录链混入应用 token 缓存。
- 需隔离 SDK 桩核真实错误类型/码、并发刷新、旧响应晚到、重启以及钉钉存量直连审批读取/创建/撤销的失败恢复；MySQL/PG 目标数据源在审批层共用此逻辑。本轮未访问钉钉、运行服务或修改业务代码；CI/CD/Flyway 继续暂缓，全仓未完成。

### 2026-10-24 外部账号绑定与停用后登录边界（阶段 1/7 继续）

- 复核 LoginServiceImpl.loginByProvider→queryProviderBindUser/addProviderUser、CallbackController.auth 和 DmAuthUserMapper 的 union_id/bind_type 查询。钉钉/飞书/企微正常用户资料分别提供稳定外部标识；登录与回调优先用该标识查绑定，查不到才走首次注册。mapper 本身没有 puid 条件，但本轮 callback/login 都由固定 ROOT_USER_UID 选择当前部署主账号，且没有构造两个可用主账号及相同外部 ID 的证据；不能仅凭 mapper 少一个条件报告跨租户登录。需在多主账号确实为受支持部署形态且身份域可能碰撞时再单独验证；本轮不立项。
- 回调入口显式检查 Provider 启用，首次注册补资料的 loginByProvider 没有重复检查配置，但 LoginStarter 在禁用时 stopProvider，钉钉/飞书/企微/OIDC 的 loginApi 对已移除 client 拒绝，LDAP loginCtx 对已移除配置拒绝；正常停用路径不把旧临时 token 自动视为仍可登录。配置变更失败后运行态回滚问题已有既存发现，不在此据此断言停用后可登录。SSO state 不绑定浏览器/用途、一次性与过期问题分别由 F-74/F-73 覆盖。仅静态源码核对，未调用外部 IdP、构造账号或修改代码。

### 2026-10-24 告警配置、事件日志与推送通道复核（阶段 6/8 继续）

- 重查 AlertConfigController→AlertConfigServiceImpl.onOffWorkerAlert→DmMonAlertConfigDetailMapper：管理入口要求 HIGH+DM_WORKER_MANAGE，但 mapper 的 updateSwitchByWorker 未映射，仍由 F-28 覆盖；不重复编号。RdpAlertEventController→RdpAlertEventLogServiceImpl→DmMonAlertEventLogMapper 的登录后列表、uid 过滤及游标排序问题已有 F-01/F-375，未把已知缺陷重新记账。
- 定向检索当前仓库发现 RdpAlertEventLogService.save 无生产调用；.trellis/tasks/archive/2026-10/09-17-online-ddl-activation/research/alert-push-channel.md §1/§4.4 明确把 dm_mon_alert_event_log 标为遗留读侧，当前新场景 AlertPushService 复用 dm_sys_messenger/ImSenderService 的群机器人通道及工单事件，不要求写回旧告警表。因此不把两套告警数据未合并报成新缺陷。AlertPushService 的失败返回未检查、同步 afterCommit 慢 I/O 已有既存专项发现；本轮只核分层边界，未发通知、调用接口或连数据库。其余告警事件来源与留痕能力仍待逐项验收；CI/CD/Flyway 流程暂缓。

### 2026-10-24 登录资格与首次角色绑定补查（阶段 1/7 继续）

- 复核 LoginServiceImpl 本地密码和 Provider 路径：签发前均调用 checkAccountStatus，禁用与未过期锁定会拒绝；MFA 完成后状态/认证版本复核缺口仍为 F-221，不重复。外部 Provider 已绑定用户按稳定 externalUID 优先查询，更新 accessToken 后进入状态检查；首次注册的角色由 Provider 给出。钉钉 DingLoginProviderSpi 也调用 findRoleByName 并取 roles.get(0)，补齐 F-234 的 Provider 覆盖与 LDAP/AD/飞书/企微/钉钉回归矩阵，没有新增同根缺陷。未验证多主账号/同外部 ID 碰撞，不能仅凭 mapper 无 puid 条件报告跨租户登录。
- 本轮没有运行登录、MFA、外部身份源或数据库测试；仅维护两份审查台账。CI/CD 与 Flyway 流程继续暂缓，账号权限与全仓其它面仍需继续审查。
- 补核 AlertPushService.isAlertPushEnabled：代码注释有“读失败静默跳过”字样，但 RootUserConfig 将 alertPushEnable 默认值设为 true，AlertPushServiceTest 的 switchUnset_failSafeOn 与 switchReadFailure_failSafeOn 也明确断言缺配置/读取失败时发送。故这里是注释与行为不符，不能按现有设计证据单列“开关故障时违规发送”；实际生产防误发仍依赖显式 false 与未配置 messenger，两项配置是否符合公司的测试/预发隔离策略需部署验收。未触发任何外部消息。

### 2026-10-24 MFA失效恢复会话边界（阶段 1/9 继续）

- 沿 LoginServiceImpl.loginDone→LoginMFAServiceImpl.isInvalidMFA→DmHomeController.commonLoginResult→JwtServiceImpl/JwtManager→前端登录页与路由核对。新增 F-481：已启用MFA但密钥非ACTIVE或缺失时，第一因素通过即可获取无用途限制的普通JWT；页面虽引导重新设置，也提供“稍后处理”，服务端没有受限恢复会话。与 F-225 更新失败造成意外MFA失效的事务缺陷不同，合法变更后预期失效亦触发此路径。
- 结论边界：需具备有效第一因素和已有账号原权限，不是匿名或无凭据绕过；若产品明确允许临时降级，仍须定义持续时间和可访问接口，当前令牌未承载恢复用途。需隔离 MySQL/PG 后台账号场景分别核普通查询、导出、审批与权限管理及MFA重新绑定的服务端限制；本轮未登录、生成令牌或调用数据库。CI/CD与Flyway流程继续暂缓，全仓其余功能尚未审查完成。

### 2026-10-24 数据源驱动管理及Worker下发（阶段 2/7/9 继续）

- 沿 DmDsController.checkDriverStatus/downloadDriver→DmDriverServiceImpl→DmDriverDownloadTask→DmSysWorkerMapper/DriversRServiceProvider 核对：新增 F-482，角色标签 RDP_DS_MANAGE 可调用任意已知 clusterId 的状态刷新或异步下载，下层仅按 cluster_id 查在线 Worker，没有与当前 puid 的归属比较；不同于同控制器 connectDs/updateDs 的 ownCluster。影响限定为跨集群驱动/Worker 状态探测及在需要传输时修改对方驱动资源，不推断任意文件上传或数据库凭据读取。
- 再核运行队列与驱动加载器：新增 F-483，runningTasks 键含 uid+clusterId，但同版本共享本地 DriverVersion/可写目录，两个合法集群的任务可并行 reset→prepare→传输；非用户管理资源的 reset 会删除共享版本目录，存在删除/写索引/读文件竞争。已有 DmDriverDownloadTaskTest 只覆盖 files.idx 列表，不覆盖并发互斥。需隔离多集群及双Console共享目录验证，未发起下载、触碰驱动目录或连接 Worker。
- 此次未重复 F-108（编辑连接测试可代用既有凭据）、F-105（正式连接证书缓存）等既有项；CI/CD与Flyway流程仍暂缓，整个前端驱动交互尚未浏览器验收。
- 补核前端 DriverSelectionField：检查状态响应按所选驱动与请求key过滤，下载事件按 family/version/clusterId过滤，COMPLETED后重新请求实际状态；这些前端局部保护不能替代 F-482 的服务端集群授权或 F-483 的共享目录互斥。没有据此另立“前端错误显示成功”的缺陷；浏览器竞态、Worker端真实文件状态仍待隔离验收。

### 2026-10-24 驱动失败终态与数据源状态缓存（阶段 2/7/9 继续）

- 追 DmDriverDownloadTask.syncFilesToWorkers：单Worker删除/传输失败会捕获并继续，末尾checkDriverStatus再查询Worker驱动准备状态；DriverSelectionField收到COMPLETED后也会刷新实际状态。因此本轮不把单次传输异常笼统报告为必然成功，真正RPC返回与文件落盘一致性仍需故障注入。
- 新增 F-484：DmDsServiceImpl将Authentication分类持久化为NoAuthentication，却把本机statusCache固定写ConnectionFailed；同一Console连续失败会重复写相同持久状态，并触发onDsUpdate配置版本/通知。MySQL/PG异常分类中都有密码失败识别，需隔离真库验证异常消息命中、连续失败与多Console行为；未连接数据库。
- 新增 F-485：checkDriverStatus及下载终态在集群没有CONNECTED Worker时以Console本地驱动准备作为available=true，前端自动检查亦可emit driverReady，测试连接/查询却仍因无Worker失败。手动按钮已有runningCount保护，不能说所有页面交互均会误报；需0/1/多Worker与下线/重连矩阵核前后端契约。
- 本轮未运行服务、测试、浏览器、驱动下载或外部系统；未改业务源码。CI/CD与Flyway流程继续暂缓，全仓其他模块仍在审查中。

### 2026-10-24 驱动准备失败的事件顺序与环境配置去重（阶段 2/7/9 继续）

- 追 AbstractDriverLoader.prepareDriverVersion→DmDriverDownloadTask.ensurePreparedResources/run→DriverSelectionField.handleDriverDownloadEvent，新增 F-486：资源准备异常被加载器转换成 onError+return，任务回调已发布 FAILED 却仍发布 PREPARING/100%、SYNCING，最后可能 COMPLETED(false)；前端后续非终态事件覆盖失败提示。边界是失败资源的回调正常返回、后续未再抛出；真实 Worker 同步结果及浏览器显示需隔离故障注入，不能说所有失败都变成可执行驱动。
- 环境参数/环境删除初步回查命中既有 F-356、F-415、F-420~F-421 等归属、孤儿参数、配置契约与前端交错问题；本轮不重复编号，环境服务完整链与其他功能点仍待继续。仅两份审查台账有改动，业务源码、配置与测试无改动；CI/CD/Flyway流程仍暂缓。
- 环境入口补核：EnvController 的更新/删除按 puid+envId 查或条件删除，新增将 ownerUid 固定为当前 puid；DmEnvParamController 将当前 puid 传给参数服务，参数 mapper 的单键查询/删除也含 primary_uid。bind/unbind 没有验证 envId 存在，但仅凭传入其他租户 envId 不能推出更改对方参数：记录会写到调用方 primary_uid 命名空间，对方正常读取按其自己的 primary_uid 查询。无效 envId/孤儿配置及远端模板副作用需要结合既有 F-416/F-356 验收，不单列未经证实的跨租户覆盖。
- 环境只读接口补核：listEnvParamForSec按当前puid查环境和参数，再逐环境组合规则名称/说明、三类审批模板ID/名称与allowAllStatements；fetchTicketParamForSec按当前puid和envId查单项并返回相同模板元信息，不直接返回审批平台密钥或原始凭据。两入口的Ignore仍要求登录；这些配置对同租户普通账号是否属于可见业务信息须产品明确，不仅凭角色标签缺失报敏感信息泄露。非数字规则ID导致列表整体失败已有 F-422；未知审批类型可能导致异常，但绑定路径会先valueOfCode并拒绝，历史脏数据/导入前提需另验，当前不新增独立缺陷。

### 2026-10-24 数据源编辑保存与状态缓存补查（阶段 2/9 继续）

- 沿 AddDataSource/DataSourceInfo→DmDsController.updateDs→DmDsWebServiceImpl.persistUpdateDs→DmDsServiceImpl.statusCache 补证 F-484 的反向错位：编辑保存直接将元库状态设Normal，onDsUpdate仅更新配置版本和同步配置，不清本机statusCache。此前连接失败缓存为ConnectionFailed时，若保存后的目标仍连接失败，下一次handleException会把缓存等于目标当作无需更新，元库可能继续显示Normal；该同根场景已并入F-484，不另编号。MySQL/PG隔离回归应把失败状态下改配置、继续失败与恢复成功列为矩阵。
- 前端DataSourceInfo.fetchAddDsConfig已有addDsConfigRequestKey防旧响应覆盖当前配置；不因普通异步加载直接报编辑页乱序缺陷。保存与测试并行争用上传证书的路径仍归F-467；解析证书读失败及保存后清理的真实浏览器/Worker表现尚待隔离验证。
- 数据源删除按服务端控制器先检查归属及管理授权，parseLevels会拒绝DELETED/DELETING对象；旧已建立会话和任务是否在删除时撤销，不能仅据删除服务没有显式close就断言仍可执行，后续需追会话请求入口、远端配置快照及底层连接存活。此轮未启动服务或触碰数据源。
- 新增 F-487：同一数据源的两个有权限编辑会话读取同一旧配置后，先保存者的主机/TLS等非密码字段可被后保存者未修改的旧表单值回写。DataSourceInfo发送全表单非秘密字段，persistUpdateDs合并并逐键写入，没有以加载时configVersion/gmtModified做CAS。空Password正常会被前端省略，未据此声称顺序保存会抹掉秘密；需要两个会话或陈旧标签页。隔离MySQL/PG双管理会话测持久dm_ds+KV与Worker新连接，不对生产数据源修改。

### 2026-10-24 数据源删除与旧手动事务（阶段 2/8/9 继续）

- 追 DmDsWebServiceImpl.delDataSource→RdpNotifyService.onDsDelete→ConsoleQueryService.requestQuery/TxCommit→QueryServiceImpl→SessionRServiceProvider/SessionAgent，新增 F-488：删除清授权、标DELETED并清KV，但未撤销已存在的Worker手动事务；普通新SQL会在parseLevels被拒，然而删除前已执行且未提交的DML可在旧sessionId仍存活时由TxCommit调用JDBC commit。影响限定有效登录与角色、本人旧会话、Worker/DB连接存活；具体“删除应等待/回滚/允许提交”需产品确认，至少删除响应与审计不能误示再无写入。
- 同时确认 TxRollback 可用于旧会话清理，不能把它本身报成新的越权执行；无效/已关闭 sessionId 会被uid+sessionId查询或Worker hasSession阻断。现有控制器新查询的生命周期校验不是旧事务提交的屏障。隔离MySQL/PG需在删除前DML、COMMIT交错、Worker断线/超时、角色撤销等矩阵验证；本轮无真实删除或SQL。CI/CD/Flyway流程继续暂缓。

### 2026-10-24 驱动文件重传内容边界与删除后旧编辑页（阶段 2/7 继续）

- 新增 F-489：Worker驱动同步对 file 类型资源重置会保留本地版本目录；若同名旧文件比Console传来的新文件长且该Worker需重传，RandomAccessFile按offset覆盖但不截断，后续准备状态仅按文件存在判断，可把旧尾部混入新文件并仍报告可用。普通非file资源重置会删目录，已全部prepared的Worker跳过传输，因此仅记录所述保留型重传条件。需受控文件/摘要与Worker加载测试；未写驱动目录。
- 旧数据源编辑页与删除交错初核：updateDsController先查ownDataSource及管理授权，持久化服务的updateById不会把lifeCycleState从DELETED恢复；不能笼统报告“删除后复活”。陈旧更新是否写入已删除行及残留KV需按主账号/全局授权、缓存状态、数据库条件更新与并发时序单独验证，保留在F-487/F-488的生命周期回归矩阵，不凭静态部分路径另报确定缺陷。
- Worker SessionManagerImpl每5秒检查可回收idle，SessionAgent按maxIdleTimeSec与执行状态判断，故F-488旧事务提交窗口不是永久有效；若在回收/断线之前提交仍可到达JDBC。现有测试定向检索未命中delDataSource+TxCommit及Worker驱动重传短文件组合，外部集成覆盖未知。本轮业务代码无改，CI/CD/Flyway流程暂缓。

### 2026-10-24 驱动分块中断后的完整性复核（阶段 7 继续）

- 扩展 F-489 并提升到P1条件性风险：普通会删目录的资源若已收前缀块、后续块RPC失败，Console捕获单Worker异常后仍继续传files.idx；Worker刷新对FileDef主要检查路径存在，没有总长/摘要校验，可能把截断文件标available。file资源短重传保留旧尾部是同一缺少原子文件发布/完整性校验的另一子场景，不另编号。两者均需受控分块失败桩和Worker目录字节级验证，未下载驱动。
- 其他边界：传输首块即失败且目标无旧文件时通常不会被判准备完成；files.idx失败、builtin目录回退和不同资源preparer需各自验证，不把单一故障注入的结果推广为所有驱动。CI/CD/Flyway流程继续暂缓。

### 2026-10-24 驱动下载并发额度与生命周期（阶段 7/10 继续）

- 新增 F-490：DmDriverServiceImpl下载Executor为无界cachedThreadPool，runningTasks只去重同uid/clusterId/family/version；多个不同合法键可同时准备并向Worker传输，没有全局/租户/集群额度或stop/shutdown。与F-483同版本目录竞争不同，即使各版本各目录不共享也有线程/网络/磁盘容量问题。服务关闭时daemon线程不会阻止整JVM退出，但同JVM上下文重建与长时阻塞的旧任务仍需检查；未做压测，不宣称默认配置必然耗尽。
- 重复完全同键会被runningTasks拒绝并仍发布PREPARING事件；任务正常或异常进入finally后释放该键，基本去重保护存在。不同键和多Console不受其限制。需受控离线仓库/Worker桩验证有界队列、取消、超时与终态事件；本轮未发下载、启动服务或修改业务文件。CI/CD/Flyway流程仍暂缓。

### 2026-10-24 file驱动绝对路径下发契约（阶段 7 继续）

- 新增 F-491：file资源若由Console绝对路径/file:URI配置，FileResourcePreparer和FilesIndexEntry把Console绝对路径写入files.idx；Console实际RPC却只用文件名作为Worker目标相对路径，Worker把内容写在自己的版本目录，随后从索引恢复原Console绝对路径。分机Worker无该路径则仍未准备；若有同路径旧文件则可能误示准备好但不使用新传文件。相对路径资源与同机共享路径另作对照，不能泛化到所有驱动。
- 已复核F-489索引列表通过appendFilesIndex追加，正常按数据文件后同步；Worker对file的refresh以路径存在而非字节校验为准，失败块后的前缀误认条件仍成立。绝对路径错位是清单路径身份问题，区别于文件内容完整性；两者须用隔离Console/Worker不同根目录与受控故障注入验收。未创建文件、同步驱动、运行服务或外部系统；CI/CD与Flyway继续暂缓。

### 2026-10-24 配置版本消费与file资源准备失败补核（阶段 2/7 继续）

- DmDataSourceNotify.onDsUpdate的configVersion为读字符串→加一→普通UPDATE，并发确可丢一次递增；但定向检索当前后端未找到getConfigVersion/setConfigVersion调用，现有缓存问题F-105/F-166也不是靠该字段生效。故本轮不把计数冲突直接升级为新的运行时缓存缺陷，保留多Console/并发通知验证缺口。
- 扩展F-486：FileResourcePreparer.resolve在路径不存在或不可读时调用onError后正常return，AbstractDriverLoader随后仍调用onComplete，再由DmDriverDownloadTask发后续PREPARING/SYNCING/COMPLETED(false)。比原记录仅注入preparer异常更贴近可达配置故障；仍只确认静态事件顺序，不宣称实际浏览器或Worker已复现。CI/CD/Flyway流程暂缓，未改业务代码。

### 2026-10-24 数据源编辑页测试与保存配置同源核对（阶段 2/9 继续）

- AddDataSource.handleTestConnection与handleAdd均调用DataSourceInfo.buildDsSubmitPayload，后端testConnect/addDs/updateDs均经resolveConfigMap→DmDsConfigUiDataFactory；编辑页空Password被getAddDsConfigMap省略，测试及保存都以mergeExistingConfig补全当前保存秘密，不能报告“测试旧秘密而保存空秘密”。两请求之间若另有管理员改配置，仍会产生F-487的陈旧草稿并发语义，属于既有根因。
- 测试Connection使用随机instanceId、正式保存沿原instanceId，证书lazy缓存差异已由F-105覆盖；上传附件并发清理导致测试假失败已由F-467覆盖。不另编号。仍需隔离MySQL/PG核实际JDBC属性、TLS与SSH、保存后新建连接，而不只看测试成功响应；本轮未连库、浏览器或Worker。

### 2026-10-24 TLS证书上传附件与本地生命周期（阶段 2/8/10 继续）

- 沿 DmDsController.uploadCertificate→UploadService4CertificateImpl→AbstractUploadService→LocalFileServiceImpl核对：扩展名限制pem/key/crt/cer/pk8/p7b/p12/pfx，文本1MiB、二进制10MiB，先用MultipartFile大小再流式计数复核；staging失败尝试删除。LocalFileService.addAsEditing持久记录与文件哈希，consumeEditing验证EDITING、上传者UID、1小时期限和本地文件存在；清理任务每10分钟删过期EDITING记录/文件并清部分孤儿文件，stop会shutdown调度器。上述具体防护存在，不另报“无限上传”或“任意用户读证书”。
- readCertificateData未显式核attachmentType，但当前其它两个addAsEditing生产入口分别固定SQL_FILE且上传后缀.sql、SQL_FILE_TASK执行包；证书读取还核存储文件扩展名与声明格式一致。现有入口无法仅凭ID把他人证书读出；跨类型要有同一UID可生成允许证书后缀的其它类型附件才具真实触发条件，当前未证实，列验证缺口而非确认漏洞。
- 集群示例docker-cluster.yml/k8s-cluster.yml只有单Console，不能把不同Console本地temporary/upload不可见直接判为默认部署故障。若后续支持多Console，需明确共享上传存储或请求粘性，并用上传落A、保存落B、节点重启、过期清理交错验证；目前未运行多副本或读取真实证书。F-467仍覆盖保存清理与并发测试的同附件竞争。CI/CD/Flyway流程暂缓。
- 方言覆盖澄清：当前dsc-common-mysql与dsc-common-postgres的drivers.xml均列出maven驱动资源；F-489分块中断后文件前缀误判适用于较大JAR的MySQL/PG隔离复测。F-489旧尾部和F-491绝对路径清单错位则需要file型资源，默认MySQL/PG驱动清单不满足，不把这两个子场景称为主库默认配置已触发。
- 上传事务补核：LocalFileServiceImpl.addAsEditing在事务中插入带owner/type/大小/SHA-256的EDITING记录，再移动staging文件；异常删除目标并让事务回滚，调用方亦清理staging。若移动成功但提交失败，清理器扫描upload目录中的数字ID文件并在对应行缺失/非EDITING时删除；过期行先条件删除再删文件。因此不能仅凭数据库与文件两种资源不在同一事务就断言证书会永久泄漏。仍需隔离注入移动失败、DB提交失败、崩溃及清理器暂不可用，核1小时TTL与10分钟清理间隔内的短暂孤儿空间和敏感文件访问权限；未制造故障或读取真实证书。

### 2026-10-24 自动执行任务包文件与领取代次补核（阶段 5/8 继续）

- 扩展 F-322 的条件性文件层后果：任务包 staging 名固定为 jobId，创建及异常清理均按同一路径；多 Console 共用 app.data/temporary 且旧打包停顿超时重领时，旧/新线程可删除对方正在使用的路径，新尝试可能打包失败。单 Console 有本地队列去重，当前模板仅单 Console，独立临时目录不发生同路径覆盖，故不泛化成默认部署必现。Worker 还有文件大小、MD5 与原子替换保护，不宣称错误 SQL 会被直接执行。
- 回归重点增加共享/独立临时目录、Linux/Windows 文件语义、旧线程异常清理与新附件移动交错；未启动双 Console/Worker、未执行测试，业务源码保持只读。CI/CD 和 Flyway 流程仍暂缓。

### 2026-10-24 对象属性定义与 PostgreSQL 插件能力补核（阶段 2/7/9 继续）

- 新增 F-492：PropertyController.propertiesDef 的 Table 分支经 Console→Worker 调用 PostgreSQL PgDefService 的表属性面板；插件实现了 TableEditorUiDefService，却未覆写该属性方法，AbstractDefService 默认返回 null 后在 Worker 端调用 initI18n 时抛空指针。上一轮把异常位置误记为 Console 缓存写入，本次按源码纠正。MySQL 有对应覆写。继续查到 TableList.vue 确有属性接口调用，但 PostgreSQL 插件过滤属性菜单，前端对 TABLE 又再次过滤；因此本项是可直调后端 API 缺陷，不声称当前 PostgreSQL 表右键菜单可触发。
- 已检查 MySQL 表属性工厂的字段定义，当前所查字段不依赖传入 DataSourceConfig/Connection，故不把服务端“类型＋对象＋语言”缓存键立即列为跨数据源泄露缺陷；其他方言动态表单及缓存失效仍待逐项检查。PostgreSQL 其他对象属性类型也需分别核能力声明、默认 null 路径及产品预期。
- 需用隔离 MySQL/PG Worker 对 propertiesDef 做能力与错误矩阵，若前端实际接入则补浏览器复测。未连数据库、未运行测试或浏览器；CI/CD/Flyway 流程继续暂缓。

### 2026-10-24 插件资源下载与授权前流生命周期（阶段 1/7/10 继续）

- 资源流复核归并既有 F-413（原记录已含 MySQL/PG 关键词资源与匿名 401 后未关流），撤销重复编号 F-493，不重复计入发现数量。仍限定为句柄/首次缓存副作用，不报告关键词内容泄露；未运行 FD 压测。
- 复核前端属性分支：TableList.vue 确实调用 propertiesDef/getProperties，但 PostgreSQL PgDsBrowseSpi 过滤各对象属性菜单，TABLE 还被 TableList.onContextmenu 二次过滤。F-492 保留后端 API 可直调错误，撤销“未找到前端调用”的旧表述，也不声称当前 PG 表右键必触发。MySQL View/Function/Procedure/Trigger 的菜单与 MyDefService 属性覆写相符；其他方言和资源 SPI 继续逐项核。
- 需隔离 Console 对匿名/有效/失效 JWT 与不存在/公开资源做流关闭计数和 HTTP 结果矩阵。仅静态审查，未访问部署环境或修改业务文件；CI/CD 与 Flyway 流程继续暂缓。
- 新增 F-494：/resource/fetch 的手工登录判断不复用 JwtManager 的 ACCESSKEY claim 与当前用户 access_key 比较。主账号 resetUserAkSk 后，旧 token 对普通业务 API 已失效，但对当前需登录的 MySQL/PG 静态关键词资源仍会被视为已登录；限定为资源接口撤销语义不一致，不报告数据库数据泄露。需隔离环境做旧/新 JWT、重置前后、禁用/过期与公开资源矩阵。

### 2026-10-24 SQL 附件上传/预览容量边界补核（阶段 4/8/10 继续）

- 去重纠正：上一轮临时新增的 F-493 与既有 F-413 完全同根因，已撤销独立编号并把 PostgreSQL 关键词资源证据并入 F-413；不能将二者当两个缺陷计数。F-494 为独立的旧 JWT 在资源接口撤销不一致，保留。
- 新增 F-495：已登录用户可连续上传合法 .sql 文件；单文件有 1–20 MiB 和 multipart 每请求上限，但 LocalFileServiceImpl 为每次上传创建新 EDITING 行/本地文件，一小时 TTL 与十分钟扫描不约束窗口内累计数量或大小。按条件性磁盘容量风险记录，不声称已压测耗尽；需隔离小容量目录做用户/租户/并发额度与过期清理验证。
- 预览入口已有 F-414（单空行页跳末页），本轮未重复立项；SQL_FILE 附件以 UID+EDITING 状态消费，单文件 UTF-8/后缀/大小校验存在。未上传、预览、启动服务或修改业务源码；CI/CD/Flyway 流程继续暂缓。

### 2026-10-24 SSH 配置变更到 Worker 新建连接的缓存一致性（阶段 2/7/8 继续）

- 新增 F-496：合法更新或删除 SSH 配置后，Console 只写元库；Worker 的 SshConnectionManager 仍按 ssh-config:<id> 缓存完整 SshConfig 五分钟，LocalCacheComponent 命中时不重取，变更也无广播失效。已缓存 Worker 可在剩余 TTL 内为 MySQL/PG 数据源新建隧道时使用旧主机/旧秘密或已删除配置。限定“新建隧道使用旧配置”，不把既有连接未断开直接判为同一缺陷。
- 与既有 F-91/F-92/F-289 区分：此项不依赖只读测试覆盖或跨租户越权，合法管理员修改自己的配置也可触发；旧 knownHosts 在编辑主机时的可用性需按严格校验和实际主机指纹另验，不在本轮断言必然错误信任。
- 回归需两个 Worker 与受控 SSH 主机，先缓存再更新 host/密码/指纹或删除，在 TTL 内外对 MySQL/PG 新建会话，核实际目标与凭据；未连接 SSH、Worker 或目标库，未改业务源码。CI/CD/Flyway 流程继续暂缓。

### 2026-10-24 会话管理终止链与前端契约复核（阶段 6/9 继续）

- 已从 SessionManageController 的 listInstances/list/kill 追到 SessionManageServiceImpl、OpsDiagnosticExecutor、DiagResultUtils 及前端 session/index.vue。服务端按 puid+dsId 与方言白名单校验；kill 在开短会话前拒绝非数字 ID，在同一诊断短会话中取得自身连接 ID、重新查目标行并重算系统/复制/自身保护，然后才发送 MySQL KILL 或 PG pg_terminate_backend。PG 只把明确 true/t 当成功，false/f 拒绝；失败/正常完成均走 finally 的短会话关闭尝试。前端按 killable 置灰、转义确认弹窗中来自数据库的字符串，成功后请求刷新。上述具体路径未发现新的独立缺陷，不抵消已有 F-255（子账号对象授权）、F-259（审计失败被吞）、F-256（同目标旧快照覆盖）和 F-445（PG 空闲时长口径）。
- SessionManageServiceImplTest 覆盖跨租户 dsId、类型白名单、数字 ID、目标消失、受保护目标、MySQL DB 错误/无权限/成功、PG 后台进程保护、pg_terminate_backend 的 t/f、短会话关闭调用与单个超时场景；这些是 mock ResultList/QueryService 的单元证据，未证明真实 MySQL/PG 驱动、数据库权限矩阵、断连与操作密码/审计 HTTP 链。未运行测试，不能将“有测试”写成“本轮通过”。
- 前端 handleKill 的确认回调在点击时冻结了 row.id，却在确认时读取当前 selectedDsId；理论上若弹窗保持打开同时目标数据源改变且新库存在相同会话 ID，可能作用于不同目标。当前只读代码检查未确认确认弹窗打开期间能通过正常 UI 改变数据源，故只列浏览器/非标准客户端验证缺口，不新增确认缺陷。验收需核弹窗打开后数据源切换/路由切换/自动轮询、确认目标 dsId 与会话身份一致，以及 MySQL/PG 目标消失与 ID 重用时服务端 recheck 行为。
- 依据：SessionManageController.java:53-92；SessionManageServiceImpl.java:174-237,268-356,410-486；OpsDiagnosticExecutor.java:95-150；DiagResultUtils.java:37-92；SessionManageServiceImplTest.java:201-563；frontend/src/views/session/index.vue:321-451；.trellis/tasks/archive/2026-09/09-17-session-management/design.md；tests/frontend/session/session_manage.md。未启动浏览器、元库、目标数据库或 Worker；业务源码保持只读，CI/CD/Flyway 继续暂缓。

### 2026-10-24 SQL 执行审计查询与 Worker 通知顺序复核（阶段 6/8/9 继续）

- 已从 SqlAuditController.queryAll/listDs 追到 SqlAuditServiceImpl、DmExecSqlAuditMapper、BrowseServiceImpl 与前端 SqlLog.vue。分页/计数共用 sqlAuditCondition，SQL 审计行强制限制在当前主账号及其子账号 uid；页面筛选数据源列表从当前 puid 的数据源读取。不能把 XML 中另一个未在本入口调用的 queryByCondition 无租户过滤，误写成当前审计页面已越权。已知 F-210 的分页输入边界和前端同目标请求乱序仍有效。
- 复核 AuditServiceImpl.prepareAudit→Worker SessionAgent.doQuery→SidecarSqlNotifyServiceImpl→SqlAuditRServiceProvider.reportSqlAudit：正常执行先把 SQL_START 写入同一 Worker 文件队列，然后才执行 SQL 并产生 SQL_END；队列按文件偏移依序取批，Console 逐条在事务内处理。Mapper.completeByQueryId 虽允许 PENDING 直接结束而不补 operate_time，SqlAuditVO 转换终态行又依赖 operate_time 计算 cost，但当前正常单 Worker/同队列路径未证明 END 能越过 START；暂列协议/异常恢复验证缺口，不新增“必现空指针”缺陷。需要验证旧版本事件、坏帧恢复、START 持久化失败、RPC 重放与通知批次边界，尤其不能用 SQL_END 更新允许 PENDING 一点推断实际时序。
- 已有 F-99（Worker 重注册后 ERROR 拒绝终态补报）、F-100（本地审计帧部分追加损坏）、F-208（派发前失败留下 PENDING）分别覆盖独立恢复边界，本轮不重复编号。现有 AuditRetentionTest 等测试不能代替 START/END 跨重连、失败注入和真实元库事务测试；未运行测试、服务或数据库。业务源码保持只读，CI/CD 与 Flyway 流程继续暂缓。
- 依据：SqlAuditController.java:60-105；SqlAuditServiceImpl.java:43-79；DmExecSqlAuditMapper.xml:68-102,111-131,245-280；BrowseServiceImpl.java:121-147；AuditServiceImpl.java:78-126,130-188；SessionAgent.java:288-316；SidecarSqlNotifyServiceImpl.java:103-163,202-223,226-274；SqlAuditRServiceProvider.java:50-74；DmConvertUtils.java:182-215；frontend/src/views/system/SqlLog.vue:476-505。

### 2026-10-24 v2 SQL 预检→提交与路由计划复核（阶段 3/5 继续）

- 已追 /check、/submit 到 GovTicketV2ServiceImpl.runPrecheck：提交在服务端逐组重跑权威预检，任一 FAIL 拒绝整单；不会信任页面上一次 PASS。预检先核 SQL 非空、配对启用、目标数据源存在，再按目标方言拆句、跑安全规则；规则异常为 FAIL，行数 EXPLAIN 异常按设计降级为未知。/check 只返回预览，不落工单。
- MySQL gh-ost 候选只针对 PRE_DDL 中识别到的 ALTER，超阈值且直连/可用唯一键才进入 GHOST 分段；隧道、SSL、缺键返回告警放行直执行。DML_BATCH 对 PROD_DML/PRE_DDL 的 UPDATE/DELETE 逐句做形状、阈值、键探测，并对组内会话状态做降级；路由段保存完整 SQL、语句序号与键。当前核对未发现这些顺序中新的独立缺陷，不以此替代真库/Worker 故障矩阵。
- 现存缺陷在这条链仍有效：F-406 的部分行数估算误报完整，F-408 的前端旧预检展示，F-409 的重复配对组，F-410 的非 DML 类型门禁；SqlRowEstimator 超时后资源不一定收敛已归 F-27。不要把同根问题重复编号。GroupInput.pairId 空值会在 long 拆箱处失败，当前未见持久化副作用，已归 F-409 的输入边界。
- 配对的 PRE/PROD 目标在 CRUD 中创建后不可编辑；提交预检后再次读取配对写组，若此时被删除，提交事务会失败回滚，不能直接断言落到另一个目标。状态改为 DISABLED 与预检并发、以及已建工单执行时配对状态变化的产品语义仍需隔离 MySQL 元库交错测试，暂不列确认缺陷。resubmitInternal 对修改组也重跑相同预检，修订并发另由既有发现跟踪。
- 依据：GovTicketV2ServiceImpl.java:217-258,397-413,1350-1411,1885-2160,2289-2588,2949-2967；GovTicketV2CheckFO.java、GovTicketV2SubmitFO.java；SqlRowEstimator.java:88-185,259-315；DbPairServiceImpl.java:105-164；.trellis/tasks/archive/2026-09/09-11-gov-ticket-v2/design.md:39-57,89-90。仅静态审查，未运行预检、提交、数据库、Worker 或浏览器；业务源码未改，CI/CD 和 Flyway 继续暂缓。

### 2026-10-24 分段计划入执行链与预检载体容量（阶段 3/5/8 继续）

- V2GroupDispatch 的三个主派发入口共用 segments→flags→legacy 顺序。正常 DML_BATCH-only 计划也走分段协调器，TicketSegmentService 在工单行锁下重读组、初始化 runtime，再按 AUTOEXEC/GHOST/DML_BATCH 派发；批次任务保存 taskId，完成时校验任务身份。AUTOEXEC createGroupJob 对已存在但不可解析的 runtime 拒绝执行全组。这些保护不能概括为整个执行链已通过动态验收。
- 新增 F-497：同一工单组的 sql_content 列为 LONGTEXT，precheck_result 列为 TEXT；预检逐句保存最多 500 字符的预览，路由分段还保存完整语句，而 /check 和提交前均未对最终 JSON 字节数校验。足够多合法语句或单条长路由语句可得到预检 PASS，却在 MySQL 元库 INSERT 时因 TEXT 容量失败并回滚。未连真库验证具体阈值；仅把已发布列定义用于容量契约分析，Flyway 迁移流程本身继续暂缓。
- 异常载体复核：TicketSegment.parsePlan 解析失败会返回 null，随后走 flags 或 legacy；V2GroupDispatchTest 明确把损坏预检载体当 legacy 兼容行为。正常提交时 flags 与 plan 同源写入；若计划独坏而路由 flag 仍在，DML_BATCH 组会进入 ghost 分支，但 GhostServiceImpl.executeForTicket 会再次以严格 ALTER checker 拒绝非 ALTER，不据此报告“批量 UPDATE 静默直发”。若 plan、flag 双载体同时缺损则属于外部数据损坏/升级兼容前提，当前未证实正常写入可发生，暂列异常恢复矩阵而非新确认缺陷。runtime 损坏时回调使用 legacy 组终态，可能丢分段历史；需注入载体损坏并核对审批/告警/人工恢复，不能用现有 mock 单测代替生产路径。
- 依据：V2GroupDispatch.java:98-128；TicketSegment.java:204-255；TicketSegmentService.java:140-192,575-680,1190-1200；AutoExecServiceImpl.java:275-432,1220-1275；GhostServiceImpl.java:580-600；V2GroupDispatchTest.java:130-250；TicketSegmentServiceTest.java:317-330；GovTicketV2ServiceImpl.java:239-255,398-410,1984-1991,2730-2744,2857-2898；当前 dm_ticket_db_stmt 列定义与 Mapper。未运行构建、服务、数据库或浏览器；业务源码未改，CI/CD/Flyway 流程继续暂缓。

### 2026-10-24 DML_BATCH 任务提交、逐批执行与错误日志出口（阶段 3/5/6 继续）

- 已追 TicketSegmentService.dispatchFirstSegment→GovTicketV2ServiceImpl.dispatchBatchSegment→DmlBatchServiceImpl.submitForTicket：任务配置冻结组目标、完整语句、批次键、有效参数、续跑 checkpoint 和待消费人工裁决；首段分派在工单锁与同一事务内保存 runtime/taskId。任务 tick 使用独立会话、读边界、写 intent、执行批 SQL、提交后写 done；通信/超时错误进入结果未知，普通数据库错误进入有预算的同批重试。此处与已有 F-120/F-124/F-127/F-128 等批次恢复发现对照，尚不能仅凭代码注释证明所有窗口均安全。
- 新增 F-498：普通 DB 错误进入自动重试时，intent.lastBatchError 和用户失败文案已用 DbErrorSanitizer 净化，但该分支应用 WARN 日志仍直接写原始 dbError。已知 MySQL/PG 唯一键错误可能带真实值；与 F-326 的用户结果出口、F-328 的受控批次取证证据不同。需用隔离目标库、日志捕获及哨兵值验证具体数据源/约束组合；未连接数据库或读取用户日志。
- 重复核对：DmlBatchAsyncTask.done 保存失败后内存 cursor/intent 已推进且补偿写可能保存错位，既有 F-127 已覆盖；字符串键 trim/空白游标由既有 F-122 覆盖；非事务型表单条错误自动重试由既有 F-124 覆盖。本轮不重复编号。runSkipTick 的 lo/hi 会进入取证日志及 skips 摘要，普通组响应披露已在 F-328；未当成新问题。
- 后续需继续验证 task/configData 写入返回值、任务被删除/重领时 checkpoint 所有权、崩溃时 sweep 对 intent/done 的判定，以及 MySQL/PG 真实错误码矩阵。仅静态审查，未运行测试、服务、Worker、数据库或浏览器；业务源码未改，CI/CD 和 Flyway 流程仍暂缓。

### 2026-10-24 GHOST/DML_BATCH 任务绑定查找与假失联（阶段 5/8 继续）

- 新增 F-499：两套 findTaskForTicketGroup 都对 config_data 用数字前缀 LIKE，先按 task.id 倒序 LIMIT 200，再在 Java 中精确比较 ticketId/groupId/segmentIndex。前缀误命中超过 200 条且目标活跃任务较旧时，真实绑定被截断、lookup 返回 null。当前测试只覆盖少量误命中和精确比较，未覆盖真实 SQL LIMIT 的高基数场景。
- 下游已闭合到 TicketSegmentService 的 DML_BATCH/GHOST 分段 sweep：lookup=null 被直接判任务记录缺失，写段/组 FAILED；DML_BATCH 暂停/停止入口同样报任务不存在。M1 GHOST 组 sweep 与重试活跃检查也使用该查找，假失联可改变工单状态并削弱防重复启动，但实际二次迁移还取决于会话/容量/数据库效果。分段 retryGroup 有独立 runtime.taskId 活跃检查，不把 M1 后果泛化到所有分段。
- 后续需用隔离 MySQL 元库生成 200+ 同前缀不同 ID 的真实任务行，并在目标 MySQL/PG 保持旧任务活跃，以验证 MyBatis LIKE、LIMIT 顺序、sweep 与控制入口；不对生产工单创建噪声。此轮仅读代码、测试与 .trellis 设计，未运行服务、数据库、Worker 或浏览器，业务源码未改，CI/CD/Flyway 仍暂缓。

### 2026-10-24 数据库配对 CRUD 与工单目标引用（阶段 2/4/9 继续）

- 已从 DbPairController 的 8 个 GOV_DB_PAIR_MANAGE 入口追到 DbPairServiceImpl 的配对/服务 CRUD、元库模型与表定义、availablePairs、v2 预检及创建页。配对与服务为全局表，.trellis 治理契约明确 availablePairs 全员可见；仅见无 puid WHERE 不能直接按设计外的“列表越权”立项。前端创建页的 dsList 走 useVisibility=true、库名可手填；这不是后端引用真实性约束。
- 新增 F-500：pairCreate 只校验 PRE 半空/PROD 必填，直接保存任意 DS ID；replaceServices 不核服务 ID 是否存在并保存关联，表定义无相应 FK。有效权限者可创建指向不存在/已删除目标的 ENABLED 配对，availablePairs 仍列为可选，工单预检/parseLevels 后续才失败；无效服务关联在列表展示中被静默过滤。与 F-152 的同物理目标隔离及 F-153 的删除后引用断裂分开记录。
- 不能仅凭该配置缺口断言跨租户实际 SQL 执行：若多主账号共用元库，配对可引用另一账号真实 DS 的事实需要结合规则插件开关、查询会话、Worker 数据库账号及审批逐层验证；当前只确证配对配置入口没有归属/存在性校验。建议在隔离多主账号 MySQL 元库和 MySQL/PG 目标下建立跨租户只读/写入矩阵，任何生产写入须受控替身库，不在真实生产执行。Flyway 仅用于读取当前列/索引定义，不审迁移流程。
- 服务更新/删除与配对更新并发、前端数据库名候选迟到响应及实际方言显示仍待继续；本轮未运行测试或浏览器、未调用 API，也未更改业务源码。CI/CD/Flyway 流程继续暂缓。

### 2026-10-24 配对创建页目标切换补核（阶段 2/9 继续）

- F-500 增补普通页面可达路径：同侧先选数据源 A/库名 a，改选数据源 B 时 handlePreDsChange/handleProdDsChange 只清候选、不清已选库名；提交会发送 B+a，后端不核对库名目标。B 上没有 a 时配对依然可能保存为 ENABLED，预检/执行在更后面才失败；若 B 也有 a，组合可能是用户未明确选择的新目标，需页面确认交互。清空预发 DS 后旧库名触发后端半空拒绝，不误写为成功入库。
- 旧库名候选请求在新 DS 选中后迟到可覆盖新候选列表，但请求结果没有直接修改已填值；该并发子场景只列浏览器交错测试，未立第二编号。需要验证切换 A→B、两响应重排、弹窗关闭重开，确认 DS/库名/候选来自同一代请求。未运行浏览器或更改前端源码；CI/CD/Flyway 仍暂缓。

### 2026-10-24 配对停用与旧编辑弹窗并发（阶段 4/9 继续）

- 新增 F-501：配对编辑页把打开时的 status、remark、serviceIds 一并提交；pairUpdate 把请求状态写回当前行，并对服务关联做全量替换，没有版本/CAS。管理员 A 停用映射成功后，B 的旧弹窗即使只改备注，也会把旧 ENABLED 写回，重新进入 availablePairs 并通过工单预检的启用检查。无需并发 SQL 重叠；两个顺序保存即可触发。普通同字段有意后写覆盖不算本项的核心风险。
- 已检查 DbPairServiceImpl 的 pairCreate/update/delete 与 v2 runPrecheck：启用状态在预检确实被消费，故后果不只是管理页标签错误。仍不能据此声称已经绕过审批或目标数据库权限。需要隔离 MySQL 元库做双会话实际保存、停用/备注/服务关联与旧弹窗交错，并检查 MySQL/PG 配对在 /check 的状态；未运行测试、API 或浏览器，业务源码未改。CI/CD/Flyway 继续暂缓。

### 2026-10-24 全局配对的跨主账号提交与 PRE 自动执行边界（阶段 1/2/4/5/8 继续）

- 新增 F-502：规划明确配对全员可见、提交侧只需 RDP_WORKER_ORDER_REQUEST，这本身是设计而非列表越权。但多主账号共用元库且目标属于另一主账号时，/check、/submit 的权威预检无目标 DS/环境授权复核；提交时查询不到申请人所属环境仅把 envName 留空。PRE_DDL 后续由 SYSTEM 自动审批/确认，普通 AUTOEXEC 组及 Worker 以保存的 dsId 取得连接配置执行；执行守卫目前直接 PASS。若主账号是部署的隔离边界，需要明确的跨账号委托或补齐目标授权门禁。
- 不能扩大为所有 SQL 必定执行：配对有效、规则通过、数据库凭据有权、自动推进与 Worker 可用是前提；PROD_DML 仍需审批/确认。也不能简单把 DM_DAUTH_TICKET 加回提交，它的处理/审批语义正是规划拆分原因。多主账号是否为生产支持形态、全局配对是否构成组织级授权，需产品裁定。
- 隔离回归使用两个主账号、MySQL 元库、MySQL/PG 替身目标与可回滚哨兵表，覆盖可见→预检→提交→SYSTEM 派发→Worker 执行→审计，比较同租户/跨租户、目标授权有无、规则启停、停用配对及 PROD 审批。仅静态审查，未运行测试、服务、Worker、浏览器或数据库；业务源码未改。CI/CD 和 Flyway 流程继续暂缓。

### 2026-10-24 告警事件列表游标与慢 SQL 前端去重复核（阶段 6/8/9 继续）

- 慢 SQL 的 listInstances→listTopSqls→sqlAdvice 链路、前端慢 SQL 列表和建议弹窗重读后，确认数据源/查询条件切换后旧异步结果回填已经由 F-261 覆盖；列排序事件错误由 F-260 覆盖，云映射和凭据问题分别由 F-02/F-373/F-374 覆盖。未新增重复编号。SlowSqlServiceTest 是服务层 mock 证据，不能证明浏览器事件、跨租户授权和云端行为。
- 新增 F-503（P3 条件性）：告警列表 Mapper 按 gmt_create DESC、id ASC 排序，却只以 id<startId 翻页；MySQL 当前列定义的 datetime 为秒精度，表中若有同秒多条行，ID 小的页会重复、ID 大的页会漏读。问题与 F-01 的无 uid 过滤相互独立。当前未找到前端页面消费该 API，也未找到本仓业务链调用事件日志 save，故仅报告表中存在相应记录且直调 API 时的分页契约错误，不宣称现有 UI 或日常告警已复现。目标部署的实际写入来源与游标扫描需隔离 MySQL 元库验证。
- 回归需覆盖同秒多条、跨秒、不同 pageSize、时间/status/uid 条件和并发插入；如保留时间主排序，应使用时间+ID 复合游标。此次只读取当前表定义以分析排序精度，不审 Flyway 迁移执行或升级。未运行数据库、HTTP、浏览器或测试，业务源码和已跟踪文件 diff 均未改变；CI/CD 与 Flyway 继续暂缓。

### 2026-10-24 治理告警推送到 IM Provider 的序列化与结果链（阶段 4/5/6/7 继续）

- 本轮从 AlertPushService 四种真实治理场景追到租户 Messenger、ImSenderServiceImpl、钉钉/飞书/企业微信 MsgSendSpi、DML 无键拒绝审计和已有 mock 单测。事务内注册 afterCommit，回滚不发；无事务路径即时发送；Messenger 按 puid 查询并跳过 disabled。相关测试只 mock 发送，不构成真实 webhook 成功证据。底层发送类虽然放在 cicd 包中，本次只检查工单/批量 DML/钉钉桥接告警所用的通用消息组件，不审 CI/CD 业务流程。
- 新增 F-504：飞书的内层 text JSON 和企业微信的整段 HTTP JSON 都直接拼接未转义 message.body；四类告警正文固定换行，因此配置这两个 Provider 时，合法治理告警即可形成非法 JSON。钉钉 SDK Text 对象不在同一缺陷范围。优先隔离 webhook 捕获并分别解析外层、内层 JSON 与原文往返，覆盖 MySQL/PG 工单的实际告警文案。
- 新增 F-505：三个 Provider 均可返回 MsgSendResult.failed，ImSenderServiceImpl 捕获发送异常后也转 failed；AlertPushService 丢弃返回值，只对抛异常 WARN。普通业务失败码会静默丢失，且 sendRecord/sendDone 尚为空实现；无每机器人送达状态。DML 拒绝审计 alertPushed 已按规划定义为“accepted”而非“delivered”，本项不误判该字段本身的含义错误。建议对失败值做净化后的可观测记录、有界重试/死信，不阻断主业务。
- 尚未运行替身 webhook、真实机器人、服务、数据库或测试；不能断言具体平台容错响应或已发生的生产告警丢失。后续需覆盖多机器人部分成功、业务码失败、网络超时、提交/回滚和开关关闭。业务源码未改，CI/CD 与 Flyway 功能流程仍暂缓。
- 可达性补核：FeishuPlugin 与 WechatPlugin 均在 loadPlugin 中把各自 MsgSendSpi 加入全局 SPI，ImType 枚举包含两者；AlertPushService 读取的 queryMessengerByOwner 按 owner_uid 限定租户，随后通过 ImType providerType 解析相应插件。因此 F-504 是启用对应 Provider/Messenger 后的实际告警链，不是孤立未注册类；具体部署是否安装并启用插件仍需目标环境确认。

### 2026-10-24 MySQL/PG Worker 会话创建后的资源所有权与同 ID 并发（阶段 2/7/8 继续）

- 已追 SessionManagerImpl.createSession→MySessionFactory/PgSessionFactory→RdbSessionFactory→DefaultRdbSession→SessionAgent→sessionMap 登记/关闭监听。工厂内 newSession 失败会关闭已申请 DsObject；这不覆盖工厂成功返回后、Worker 代理构造/登记失败窗口。新增 F-506：该窗口 catch 只释放 counter/SSH 隧道，不关底层 session；在 RM 停止与建连交错、executor 获取抛错等条件下，可留下无法通过 map 寻址的 JDBC 会话。SessionAgent.updateStatus 对普通 Exception 自捕获，不作为 F-506 的触发点。
- 新增 F-507：同 sessionId 两次创建在慢建连前都通过 containsKey 后，最终无条件 put 会覆盖先建成的代理；旧连接失去管理入口，旧 listener 还可能按字符串 ID 误关新代理。普通入口多生成 UUID，需同 ID 重放/复用与请求重叠，故定为条件性风险。与 F-97 的并发关闭双扣计数区分。
- 既有 F-06（Console 先建元库行后远端失败）、F-95（SSH 建连临时文件）、F-96（已注册会话关闭异常）、F-97（并发关闭）、F-98（消费队列判空竞态）仍有效，本轮不重复编号。后续需在隔离 MySQL/PG 与可控 RM/Worker 上做建连失败注入、同 ID 屏障、资源计数及连接/隧道收敛验证；仓库当前无 cgdm-sidecar/src/test，未运行测试或数据库。只维护审查台账，CI/CD 与 Flyway 流程继续暂缓。

### 2026-10-24 Worker 停机与 MySQL/PG 会话排空（阶段 1/2/7/8/10 继续）

- 新增 F-508：正常 doStart 停机路径调用 UnifiedPostConstructUtils 的 stop，SessionManagerImpl.stop 只中断闲置清理线程，不遍历会话、不逐会话 cancel/rollback/close，也不等待执行结果；执行器 stop 不代替会话事务/结果对账。与 F-304 的 gh-ost 子进程孤儿不同，JVM 退出后 TCP 通常由操作系统释放，本项限定优雅停止期间缺有界排空、明确终态及 Console 会话/审计一致性，不报告数据库连接永久泄漏。
- 需要隔离 MySQL/PG Worker 做只读长查询、未提交事务、多语句执行、空闲会话四组，比较优雅停机、System.exit、强杀、网络断开；核 JDBC 后端会话/锁、SQL 审计、结果 Done、Console dm_exec_session、工单/任务与重启对账。当前无进程或数据库动态验证，不能把停机后各类 SQL 实际结果写成必然。CI/CD 与 Flyway 流程继续暂缓，业务源码不改。

### 2026-10-24 共享 ShutdownHook 与组件 stop 完成保障（阶段 1/7/8/10 继续）

- 新增 F-509：ShutdownHook.run 仅完成 BasicFuture 并返回；主线程醒来后才开始 doDestroyConstruct，但 JVM shutdown 只等待 hook 线程，不等待主线程。Worker、Console、Alone 正式入口均如此，且 Spring 自身 shutdown hook 被禁用。因此收到正常 JVM 关闭信号时，组件 stop 可能尚未完成就被结束；既有 F-304 对 gh-ost 停机链的“stop 会被调用”措辞已收窄为“即使主线程执行到 stop 也无资源清理”，不能据此宣称 stop 必然执行。
- 该全局竞态与 F-508 的 SessionManagerImpl.stop 内容缺口不同：即使未来为所有组件补齐 stop，也仍需把有序清理放进受 JVM 等待的 hook 或实现可靠握手。应以隔离进程和可控阻塞 stop 对 Worker/Console/Alone 分别发送 SIGTERM，核 stop 是否全部完成、顺序、总超时、MySQL/PG 事务/审计/结果及子进程收敛。未发送信号、未启动服务/数据库，业务源码未改；CI/CD 与 Flyway 流程继续暂缓。

### 2026-10-24 MySQL/PG 客户端 TLS 私钥落盘与轮换留存（阶段 2/7/8/10 继续）

- 复核 SslConfigManager.fetch→FileResourceManager.cacheFile→LocalCacheComponent.cacheFile：CLIENT_CERT 的 sslClientKeyData 被解码并按内容哈希生成 client-key 文件，写入 Worker 安装目录 files/<instanceId>/；New FileOutputStream 无显式 0600/专用 ACL，实际权限依赖宿主 umask/目录 ACL。新密钥生成新文件，旧文件没有随轮换、删除数据源、关闭会话或 clearFiles 被清理；clearFiles 自身只清内存索引且当前无调用点。新增 F-510（P1 条件性私钥留存）。
- 与 F-105 区分：F-105 是正式连接继续读取旧证书/私钥缓存，F-510 是磁盘密钥权限与留存期限。即使解决连接用旧材料，旧文件仍可残留；也不能仅凭源码断言默认 Docker root 文件可被外部读取。需以测试证书在隔离 Linux/Windows Worker 验证实际权限、持久卷/备份、两次轮换、并发旧新连接、数据源删除和重启清理；MySQL/PG CLIENT_CERT 均覆盖，KEYSTORE_TRUSTSTORE 是否含私钥另验。未读取生产材料、未创建/删除文件或连接数据库。
- 本轮仍只读业务源码并维护两份审查台账；CI/CD 功能流程与 Flyway 迁移流程暂缓。已跟踪文件 diff 应保持为空。

### 2026-10-24 数据源删除与旧配置更新交错（阶段 2/8/9 继续）

- 从 DmDsController.delete/updateDs、DmDsWebServiceImpl.delDataSource/persistUpdateDs 追到授权、生命周期、KV Mapper、通知实现与证书附件转换。删除事务会清授权、标 DELETED、删 KV，普通新 SQL 的 parseLevels 拒绝已删目标；旧手动事务仍可提交已由 F-488 完整覆盖。本轮不重复报告该后果，也不将删除后的旧更新写成“数据源重新启用”：updateDO 不覆盖 lifeCycleState。
- 新增 F-511（P2 条件性）：更新先通过控制器授权、删除事务随后提交、更新事务再读已删除行时，persistUpdateDs 只检查行存在和方言，不核 DELETED；可更新基础字段并通过 upsertDsConfigs 重新写入配置 KV，接口与审计均可能报成功。根因是删除与更新无共同生命周期/CAS 门禁，区别于 F-487 的活跃配置陈旧草稿覆盖。最终新会话仍应被生命周期校验拒绝，风险是已删除对象的秘密/KV 残留和配置一致性。
- 需隔离 MySQL 元库设置事务屏障，覆盖更新在授权后/读取行前、更新行前、KV upsert 前与删除交错；验证响应、审计、DELETED 状态、秘密/KV、MySQL/PG 目标新会话拒绝及证书附件清理。现有测试/浏览器/真库均未运行，其他未跟踪文件不动；CI/CD 与 Flyway 流程继续暂缓。

### 2026-10-24 数据源删除后诊断/列表入口与证书附件去重（阶段 2/7/9 继续）

- 已追 DmDsController.delete/updateDs/testConnect 到 DmDsWebServiceImpl、DmDsServiceImpl、DmDsConfigServiceImpl、ObjectCacheDaoImpl、Mapper 和前端 DataSource.vue。删除事务内清对象授权、标 DELETED、删 KV；列表 Mapper 固定排除 DELETED。testConnect(long dsId) 的服务方法单独看只按 ID 读取并未核生命周期，但正常 HTTP 控制器先做 ownDataSource 与 RDP_DAUTH_DS_MANAGER，删除会清授权；因此不能仅凭服务方法缺检查断言普通用户删除成功后可直调已删目标并连接。主账号的全局权限、缓存和更新/删除交错仍需隔离双账号测试。
- DataSource.vue 删除成功后请求重载、列表请求无代次导致旧结果复现已由 F-276 覆盖；与 F-511 的服务端配置回填是不同层，但不新增重复前端编号。F-488 覆盖旧事务提交，F-105/F-510 覆盖 Worker 证书缓存/磁盘旧私钥，F-457 已覆盖测试与保存共享上传附件的交错；本轮读 UploadService4CertificateImpl 与 LocalFileServiceImpl 证实 consumeEditing 按 owner/EDITING 读文件、不立即消费行，deleteCertificates 在保存事务返回后清理临时附件，不能误报“读取一次就销毁、导致单次保存第二个证书失败”。
- 对 F-511 的最小顺序再核：更新在控制器授权后暂停，删除先独立提交，更新的 TransactionTemplate 随后开启并以 selectById 读取仍保留的 DELETED 行；updateById 不写 lifeCycleState，upsertDsConfig 不核生命周期且可插入非空 KV。此顺序不依赖两个 MySQL 事务的 RR 旧快照，因此代码证据支持条件性结论；并发事务真正重叠与受影响行数仍须数据库屏障验证。未运行接口、浏览器或数据库，业务源码未改；CI/CD 与 Flyway 流程继续暂缓。

### 2026-10-24 数据源测试连接与保存后正式建连配置对照（阶段 2/7/9 继续）

- 已追编辑/新增页 buildDsSubmitPayload 到 DmDsController.connectDs、DmDsWebServiceImpl.testConnect、DmDsServiceImpl.testConnect(ConnectDsFO)、配置转换及远端 getVersion。测试与保存共用 resolveConfigMap 和 fetchDsConfigFromNotExist；编辑测试先合并完整旧配置。远端版本探测经 Worker metaSession 建会话并在正常调用路径用 try-with-resources 关闭，不是纯粹的 Console 端参数校验。
- 已有 F-108 覆盖 connectDs 的 dsId 对象授权缺口；F-105 覆盖测试用随机 instanceId/显式证书材料而正式连接使用原 instanceId/lazy 缓存的差异；F-467 覆盖测试与保存共享上传附件的交错；驱动状态假就绪亦已有对应发现。本轮不重复立项。testConnect(long dsId) 服务层缺生命周期校验，但普通 HTTP /datasource/testConnect 另有归属和对象管理权限检查；不能直接推断已删除目标普通账号可通过该接口连接。
- 保存写 dm_ds 基础列及配置 KV，正式连接通过 fetchFullDsConfigFromExists/运行时 lazy 配置加载；测试用随机临时 instanceId 不读已保存的 dm_ds 行。成功获取版本仅证明测试路径一次连接，不能替代正式连接、目标库权限、默认库/schema、TLS 主机名与 SSH 组合、长查询超时的验收。后续隔离 MySQL/PG 分别做新增和编辑：测试成功→保存→新建正式会话；证书/密码轮换、SSH/TLS、驱动无 Worker/多 Worker、切换库名/schema、删除/更新交错，核实际连接身份与版本、资源释放及审计。
- 本轮只读静态复核，无新增确认缺陷；未执行 HTTP、浏览器、测试、Worker 或数据库，也未修改业务源码。CI/CD 功能流程和 Flyway 迁移流程继续按用户要求暂缓。

### 2026-10-24 数据源 Open API 资源 owner 与管理端点复核（阶段 1/2/9 继续）

- 发现并记录 F-512（P1）：当前唯一数据源新增路径固定 dm_ds.uid/owner 为 Root，主账号 Open API listDs 则按 Root 行生成可见集合；五个 Open API 管理端点以及控制台 Web 编辑/删除/改描述/已保存测试连接等入口随后用请求 puid 调 ObjectCacheDaoImpl.ownDataSource，严格比较 dm_ds.uid，普通主账号在这些动作前被拒。新增草稿的 connectDs 是另一条路径，不等于保存后测试。与列表/管理的同一对象契约不一致；尚未执行 API 或读取实际租户数据。
- 原 F-278 关于子账号凭 AK 操作主账号自有行的推断，经过当前写入路径复核后降为 P2 条件性：仅在历史/导入的非 Root owner 行、Root 签名身份或其他 owner 相等形态下有可达性；不能把普通租户当前新增的 Root 行当成已确认越权。需要在隔离环境分别验证 Root/主/子账号及历史行，决定资源容器与管理授权模型，不可直接放宽所有 Root 行。
- 顺序“删除后继续改描述/凭据/KV”在服务层可见生命周期判断缺口，但普通调用者经 Open API 的 owner 检查可能先失败；当前不独立立项。F-511 只在两请求均能通过 owner/对象授权的 Root 身份或历史/导入行条件下覆盖更新与删除交错，不能用它证明普通租户当前新增行可完成该操作。Open API needCreateConfigs 分支没有 updateConfigs 分支的 readOnly 判断，且可给缺失的只读定义插入 KV；需确认具体字段对运行态的影响及在 owner 修正后的可达性，暂记验证缺口，不宣称可改写 host/instanceId。
- 基线仍为 32255e1c；只更新两份审查台账，业务源码与已跟踪文件未改。CI/CD 功能流程和 Flyway 迁移流程继续暂缓。

### 2026-10-24 F-512 页面可达性及 Open API KV 只读字段补核（阶段 2/9 继续）

- F-512 补全前端实际链：DataSource.vue 从 listByCondition 展示数据源行，canManageDataSource 为真时提供编辑/删除/已保存测试按钮；编辑携 dsId 路由到 /datasource/add。主账号的 listDsAuth 从 Root 非 DELETED 行生成授权集合，Web 列表不再按 puid 过滤主行，只用 listByOwnerAndIds(puid) 计算 enableQuery 投影。于是可出现显示行及管理按钮、点击后在 ownDataSource(puid, dsId) 拒绝的静态路径；enableQuery=false 不等于行不可见，也不证明 SQL 执行成功。F-512 已追加该证据，动态浏览器/HTTP 仍待隔离验证。
- Open API upsertdsconfig 的 updateConfigs 分支拒绝 readOnly 定义，needCreateConfigs 分支在 KV 缺失时没有这一判断，能插入定义内的只读字段；但当前 Root 持有的新行通常先被 ownDataSource 拦截。即使对 owner 相符的历史行可达，genDsConfig 会用 dm_ds 基础列覆盖 KV 中的 instanceId/dataSourceType/version 等值；未证实通过此缺口改变正式连接目标。configVersion 的只读 KV 若缺失可被创建，通知 onDsUpdate 会在存在时递增，但其实际运行影响仍需隔离样本。现归类为条件性配置契约验证缺口，不新增独立安全编号。
- 这轮只读源码和既有设计/台账，未运行接口、浏览器、Worker、数据库或测试；已跟踪文件保持无差异。CI/CD 功能流程与 Flyway 迁移流程继续暂缓。

### 2026-10-24 数据源旧账号操作页面残留（阶段 2/9 继续）

- DataSource.vue 仍保留账号编辑/删除弹窗、handleEditAccount/handleShowDeleteAccountModal/handleDeleteAccount 以及调用 rdpDataSourceUpdateAccountAndPassword、rdpDataSourceDeleteAccount 的旧方法；在当前文件模板/脚本中，两种打开弹窗的方法均没有调用点。frontend/src/services/http/api/datasource.js 仍把它们映射为 /api/entry/datasource/updateAccountAndPassword 与 /deleteAccount；当前 DmDsController 未注册这两个 Web 路由，相关账号更新服务方法只见 Open API 调用。
- 因当前页面无触发入口，本轮按遗留死路径和前后端契约清理项记录，不把它当作普通员工已可点击后得到 404 的确认缺陷，也不因服务方法存在就声称 Web 端可改密。需要检查旧书签/外部直接调用、路由扫描和构建产物是否仍引用；若计划恢复账号管理，须重新设计授权、凭据审计和 MySQL/PG 连接回归。没有执行浏览器或 HTTP。
- 另核 DataSource.vue 两处描述编辑图标：主名称旁图标按 MANAGE 隐藏，instanceDesc 列的第二图标没有同一条件，READ-only 用户能打开弹窗并提交，后端 updateDsDesc 仍做 MANAGE 与对象授权，不构成实际越权。同根 UI 误导与集群/Worker 描述编辑已记录 F-446 合并，不重复编号；F-512 的 Root owner 阻断是独立后端问题。需在浏览器按 READ/MANAGE/Root 行三维复测。

### 2026-10-24 Root 数据源列表的跨主账号范围（阶段 1/2/9 继续）

- 新增 F-513（P1 条件性）：若同一元库的多个普通主账号应互相隔离，任一主账号的 listDsAuth 都直接枚举 Root 非 DELETED 数据源全集，再交给 Web/Open API 列表；后者不以创建者/租户收缩主行，返回实例 ID、host、账号名、类型等元数据。F-512 说明这些行在普通主账号管理入口又被严格 owner 检查挡住，形成“全局可见但不可管理”的不一致。全局数据库配对台账的全员可见设计不能自动扩展到数据源元数据；产品是否支持多主账号共库及共享策略仍需确认。
- 该静态路径不证明跨账号 SQL 执行、读取存储密码或修改对象；子账号/全局授权与查询执行门禁须独立验证。需在隔离元库准备两个主账号及 MySQL/PG 替身数据源，按列表→详情→浏览→查询→管理矩阵动态复测。只更新两份审查台账，未启动环境或连接数据库；CI/CD、Flyway 流程继续暂缓。

### 2026-10-24 数据源管理列表到浏览树/查询执行的边界（阶段 1/2/3/9 继续）

- 对 F-512/F-513 追踪普通主账号的 Root 行：BrowseServiceImpl.listDs 在环境/数据源查询树按 puid 取 dm_ds.uid，并再次按 owner 过滤；对象层入口做 ownDataSource。QueryEditorController.createSession 的显式手工事务同样先校验 owner，availableDataSource 按 puid+dsId 查询，带表关系的 SQL 在 DmAuthServiceForBizImpl.checkDsAuth 拒绝 Root != puid。因此管理列表显示行并不意味着正常浏览树或有表 SQL 可用。
- 与 F-10 现有发现相接：WebSocket 由服务端连接属性覆盖 uid/puid，Open API 用签名身份设置 uid/puid；自动提交查询的 ConsoleQueryService.createQueryCtx 按 levels 的 dsId 读取配置，不经管理/浏览 HTTP 的 owner 守卫。无对象引用 SQL 的 checkQueryRelationAuth 可以无行为对象而通过，再尝试建立 Worker 会话。结果依赖后续规则、Worker/驱动/DB 账号与网络；未在多主账号替身库动态复现。F-512/F-513 已补限定语，避免误称所有数据库连接被挡住或所有表 SQL 可执行。
- 仍需隔离双主账号 MySQL/PG，分别验证管理列表、查询树、手工事务、WebSocket/Open API 自动提交 SELECT 1、有表 SELECT、会话状态、审计和终态。CI/CD/Flyway 流程暂缓，业务源码不改。
- F-10 旧描述已按现行入口修正：QueryApi.syncQuery 的 DmConvertUtils.convertToWsQueryFO 固定 rdbAutoCommit=true，DsQueryEditorServiceImpl.createSession 对该模式仅生成 sessionId，不在预检前建立持久事务会话；先前“Open API 非自动提交模式会提前建连接”不适用。WebSocket/自动提交的 relation-free SQL 仍缺数据源级 owner/授权兜底，真正 Worker 会话在 specialCheck 后才尝试创建。未发 SQL 或运行 Worker，实际返回和数据库副作用待替身环境验证。

### 2026-10-24 WebSocket 非 SQL 建连与已有会话目标绑定（阶段 1/2/3/6/7 继续）

- 新增 F-514：WebSocket 消息仅重写 uid/puid，客户端仍可指定 TxStatus/SwitchCtx、levels、sessionId 和事务参数。无会话且 rdbAutoCommit=false 时，两条分支均可由 createQueryCtx 直接调用 QueryServiceImpl.createSession；无统一目标 owner/数据源级授权门禁，也不经过 RequestQuery 专属 hasMoreSessionQuota/查询队列检查。可在未授权数据源尝试建持久事务会话，也可对合法目标超过 Console 的用户会话额；实际 Worker/DB 连接仍受容量与网络限制。前端 SqlViewer.handleSetTx 正常发送 TxStatus，故不只是手写协议。Open API syncQuery 固定自动提交，不在本项范围。
- 新增 F-515：已有会话 S 属于 A 时，请求用同一 uid+S 携 B 的 levels；createQueryCtx 按 B 取解析/规则配置，却未比较 sessionInfo.datasourceId，prepareAudit 记 B；QueryServiceImpl.asyncExecuteQuery 从 S 的持久行取 A 的 WSN/目标，将请求 dsId 改 A 后交给 A 的 Worker SessionAgent。若 A/B 同方言且 B 规则许可，SQL 可能在 A 的实际连接执行，导致授权/审计与执行目标错绑。Worker 按 sessionId 取旧会话，不做 B 目标绑定。SQL 是否成功、结果/脱敏外溢取决于表结构、DB 权限、规则及 Worker 状态，未动态复现，不宣称必然发生明文泄露。
- 验证重点：隔离 MySQL/PG，分别用 TxStatus/SwitchCtx 空会话、已有 A 会话+B levels 的 RequestQuery/RequestPlan，核 Console 持久行、Worker 会话/JDBC 目标、查询分析/规则、SQL 审计 dsId、结果和掩码、容量 N/N+1、断线恢复及旧会话回滚。跨用户 sessionId 仍由 queryBySessionId(uid,sessionId) 限定，不能把它写成接管他人会话。当前仅静态审查；未发 WebSocket、未跑测试、未改业务代码。CI/CD 与 Flyway 功能流程继续暂缓。
- F-515 补核：同一 U+S 的 SwitchCtx 在 B context 计算能力、实际 setCurrentCatalog/Schema 对 A 会话生效；TxStatus 也以 B 的 support 能力决定是否调用 A 的 setIsolation/setReadOnly/commit+close。TxCommit/TxRollback 本身不读 B levels，只按 U+S 处理旧会话，其删除后提交问题已由 F-488 覆盖，不重复立项。普通 Root 新增行上 B 的有表 SQL 往往因 checkDsAuth 先失败；完整“B 授权通过但 A 无权仍执行”的后果要求有效全局授权、历史非 Root owner 行或其他委托形态；无对象 SQL 的 A/B 目标错位则需与 F-10 一并评估。未在隔离库验证成功执行或结果泄露。
- F-515 审计链补核：prepareAudit 把请求目标 B 的 ds_id/描述落库；实际 A Worker 的 SQL_START 用同一 queryId 只补 sessionId/WSN 和运行状态，completeByQueryId 只补终态/结果，不覆盖 ds_id。因此 B 目标标签与 A 会话/Worker 标识可共存于持久审计行；是否成功、是否完成仍取决于实际执行/回调，未将所有错绑请求断言为已执行成功。
- F-515 结果脱敏补核：B 的 QueryAnalysisServiceImpl 决定 usingValueProcess/列来源与敏感授权；派发前 QueryServiceImpl 改 request.dsId 为旧会话 A。Worker 为 false 时跳过 doMask，为 true 时按 A 的 dsId 拉规则、却继续使用 B 分析的 columnList/sourceNames。若 B 侧整条/列豁免而 A 的实际结果本应脱敏，存在条件性错误放行；需要同方言且 A SQL 成功、敏感规则及用户授权差异与目标列真实命中，不能只凭静态错绑断言生产明文泄露。后续隔离 MySQL/PG 加 A/B 敏感哨兵列、不同脱敏策略/豁免权限，并核页面、分页缓存、导出与审计源目标一致。
- 二次读取出口：QueryEditorController 的 fetchResultPage/fetchResultData/exportResult 以 resultId 做用户范围检查后按文件 URI/Worker 路由，并未对原请求 B 与旧会话 A 的目标一致性重新验证；它们不能补救首次执行时的错绑。文件是否已含原值、分页或转换是否再次掩码要与 F-43 等既有结果文件问题分开隔离验证，不从当前静态链断言所有导出必泄露。当前未发 HTTP/Worker 请求或生成结果文件。
- F-515 权限前提校准：checkDsAuth 的全局数据授权若同时覆盖 A/B，就不能拿它证明 A 对象授权被绕过。应以历史非 Root owner 或产品支持的局部委托形态设置 B 有权限、A 权限在会话建立后撤销，以及 A/B 不同规则和敏感策略；若无法构造，仍可验证同方言无对象 SQL 的审计/实际连接错位，但该路径也受 F-10 缺口影响。跨账号生产写入和明文泄露均尚未动态证实。

### 2026-10-24 自动提交首次切换上下文的消息终态（阶段 2/9 继续）

- 新增 F-516（P2）：查询页自动提交时 createSession 只分配 sessionId，不立即建 Worker 会话；首次切换 Schema/Catalog 发 SwitchCtx 后，ConsoleQueryService.switchCtx 若 hasSession=false 且 rdbAutoCommit=true 直接返回，没有 Done、状态或提示。UI 在请求前已改节点/标题并清 message.show，但该页面函数本身不设 tab.running，不能把“无 Done”扩写为页面必然永久加载或后续 SQL 必连错库。会话过期后的切换亦可能到同一分支。需 MySQL/PG 浏览器/Worker 回归确认后续新建会话所用上下文和 WebSocket 终态。
- F-515 的二次结果读取只按 resultId/文件 URI/WSN 走，不能补救最初 A/B 的目标、审计或掩码错绑；具体缓存/导出是否含原始值受文件处理路径约束，另按 F-43 等既有发现验证。本轮未发 WebSocket/HTTP，未启动数据库、Worker 或浏览器，未修改业务源码；CI/CD 与 Flyway 功能流程仍暂缓。
- F-516 同根异常路径扩展：TxStatus/SwitchCtx 在 createQueryCtx 后的建连、状态、切库/Schema、事务参数与关闭会话 I/O 无统一异常终态；WsChannel.handleMessage 顶层 catch 只记日志，不向原 channel/session 回 Error+Done。SwitchCtxForNewSession 的 closeSession 还在 try 之前，故重建异常时旧会话可能已关闭且前端未得到明确恢复指令。F-06 的失败会话行遗留是另一层，不重复编号。隔离注入各失败点验证恰一次终态与实际 JDBC 状态。
### 2026-10-24 模拟数据长度与随机插入边界（阶段 3 继续）

- 逐项核 StringSeedFactory、BytesSeedFactory、ArraySeedFactory、MySQL/PG 默认 TPC、UiPanel、FakerTable.apply 到 InsertAction 的实际生成链，新增 F-517：字符/字节配置的最大长度在 min<max 时不可达；min=max 时 RandomUtils 返回该值，不能误报异常。默认 TPC 为二进制列设置长度，不能把未配置的 BytesSeedConfig(0,0) 直接当成默认真实路径。需隔离 MySQL/PG 长度边界和批量插入验证，未运行测试。
- 新增 F-518：显式随机插入列策略在无可省略列时调用 nextInt(0,-1) 并在 SQL 生成前失败；可省略列数为 1/2 时不会发生省略。候选列只在 InsertAction 构造时 shuffle 一次，后续挑列只从前 maxCut 个位置取，因此同一任务尾部至少两列始终不被省略；它与 F-63 的混合模板写错列是不同层。需 MySQL/PG 全非空/有默认/可空列矩阵及固定随机源验证。
- 新增 F-519：共用 RandomUtils.nextBigInteger 的全负数区间偏移计算错误；以 [-10,-5] 为例可生成 -10 到 -25。NumberSeedFactory 的自定义 minMax、nextDecimal 和 DateSeedFactory 间隔会调用；默认 extreme TPC 的负浮点条目可能因 precision 优先分支而绕开该 minMax，不能称默认配置已触发。普通数字 UI 负值在进入种子前还有 F-520 的前置解析失败，Date 选项当前也被注释，故不能把日期 Interval 写成页面现行入口。需先做纯随机工具边界测试，再做隔离 MySQL/PG 模拟数据验证。
- 新增 F-520：数字 UI min/max 经 ConfigConvertYamlUtils 拼成连字符分隔的 minMax，NumberSeedConfig.setMinMax 再以连字符拆分；负数输入产生空段并在 BigDecimal 解析时失败。它与 F-519 的范围算术错误不同，修复须覆盖预览和异步执行的负负/负正/零负/科学计数法。
- 审查仍进行中：其他种子、增量读取队列和任务退出链需继续；目前仅静态读代码、配置与现有测试，未运行浏览器、Worker、MySQL/PG 或外部系统，未修改业务源码。CI/CD 功能流程与 Flyway 迁移流程仍按要求暂缓。

### 2026-10-24 MySQL TIME 与负 epoch 日期种子（阶段 3 继续）

- 新增 F-521：MySQL extreme TIME 负时长可通过 MySqlTimeSeedFactory.passerDateTime 进入 DateSeedFactory.nextNanoTime。负 epoch 纳秒拆成商与负余数后直接对余数取绝对值，例 -0.5 秒被重建为 +0.5 秒、-1.5 秒重建为 -0.5 秒；自定义负小数区间端点也有错误的减纳秒计算。默认跨零 TIME 与 F-519 的全负范围算法问题不是同一条件，需隔离 MySQL TIME 和 1970 年前日期回归。
- 新增 F-522：MySqlTimeSeedFactory.convertType 把纳秒整数去尾零后直接拼到小数点后，未补足左侧零；.001 秒和 .1 秒都可格式化为 .1，负值还重复去尾零。widely 默认 precision=0 暂不触发小数格式化，extreme 或自定义 TIME(1/3/6) 可触发。需与 F-521 一起按生成文本、JDBC 写入、读回值验收。
- 新增 F-523：MySQL widely/extreme 的 ENUM/SET 默认字典为空，EnumSeedFactory 对空字典返回 null，而页面的 Enums 选项被注释且未提供字典编辑字段；默认 FullCol 插入非空枚举列会传显式 NULL，有默认值也通常不因显式 NULL 而生效。需核严格/非严格 SQL 模式、可空/默认值及自定义字典/忽略列，不能外推为所有 ENUM/SET 表失败。PG 自定义 enum 元数据问题另见 F-193。
- 仍只读源码/配置/既有台账；未启动 Worker、浏览器、数据库或测试，也未修改业务源码。模拟数据其余种子、配置边界与任务退出链仍需继续；CI/CD 功能流程与 Flyway 迁移流程仍暂缓。

### 2026-10-24 模拟数据日志页失败恢复（阶段 3/9 继续）

- 新增 F-524：TableList.vue 的 handleShowLog 在发请求前更新 startLine 并置翻页/刷新 loading，dmFakerTailLog 网络异常会由 HTTP 层拒绝，但页面方法无 finally/状态回滚。下一页失败时上一页与刷新被禁用，下一页仍可发起请求，旧日志却对应已前移的起点；关闭重开或部分后续成功请求可能恢复。需浏览器/组件隔离注入超时、断网和业务失败，验证页码、按钮与日志一致性。F-282 是服务端分页/内存问题，分开记录。
- 本轮只读静态检查；未运行浏览器、HTTP、Worker、MySQL/PG 或测试，未修改业务代码。CI/CD 功能流程与 Flyway 迁移流程继续暂缓，全仓覆盖仍进行中。

### 2026-10-24 对象属性读取入口复核（阶段 2/7/9 继续）

- 为轮转覆盖，重读 PropertyController.propertiesDef/getProperties、DsObjPropertyServiceImpl 的定义缓存与对象详情转换。getProperties 在进入 detailLeaf 前要求 DM_QUERY_CONSOLE、当前主账号 ownDataSource，并以 levels+leafName 做 DM_DAUTH_QUERY 对象路径授权；此具体入口未见新增授权绕过证据。propertiesDef 只做数据源归属校验而非对象 QUERY，但它返回的是类型/语言属性表单定义，不能直接据此称对象属性泄露。
- PostgreSQL Table 属性定义的远端缺实现/NPE 已由 F-492 覆盖；零参数函数/过程元数据漏读已由 F-156 覆盖，PG 自定义 enum/composite 元数据读取另见 F-193，不重复立项。不同对象类型的远端面板实现、基于 dsType 的定义缓存是否遗漏实例级能力、实际 MySQL/PG 对象详情和前端可达菜单仍待逐项核；本次仅静态路径复核，未跑接口或数据库。

### 2026-10-24 首页设置与账号预检入口复核（阶段 1/9 继续）

- 已读 DmHomeController 的登录、MFA、退出、SSO 跳转、globalSettings、dmConsoleSettings 与 checkSupplement。JWT Cookie、SSO state/MFA、外部 Provider 登出等已有 F-03/F-74/F-311/F-395 等记录，本轮不重复立项。checkSupplement 是登录页的匿名账号可用性预检，只返回布尔成功/重复文案，仍需单独核限流及错误信息枚举策略；不凭入口公开就认定认证绕过。
- dmConsoleSettings 按服务端 uid/puid 和角色过滤菜单/数据源定义；filterMenuBy 虽对 DsConfig.setMenus 修改对象，但 dsConstantSettings() 返回逐项 clone，包含菜单列表深拷贝，故此处未证实跨用户共享缓存菜单污染。动态角色切换、插件热更新与白名单变化后的 UI/后端能力一致性仍待查。未请求接口、修改账号或启动服务。

### 2026-10-24 版本提示与环境参数入口去重（阶段 1/2/9 继续）

- 复核 VersionPromptController→VersionPromptServiceImpl：check() 当前只返回 false/false，detail() 才访问配置的升级服务并按远端版本键缓存发布说明；远端版本键路径未约束已有 F-412，不重复编号。ignore() 写本地忽略版本文件，当前只以 versionCache 首项为准；网络/缓存初始化与多账号共享忽略语义仍待隔离验收，未调用升级服务或落文件。
- 复核 DmEnvParamController 的读写入口及 DmEnvParamServiceImpl 列表/参数读取：写端 DM_DS_MANAGE、普通读端当前 puid/uid，先前 F-356/F-418/F-419/F-421～F-424 等已覆盖远端订阅、前端权限、搜索无效、重复键和配置值边界。本轮没有新证据证明跨主账号参数泄露；fetchTicketParamForSec 以请求 envId 和服务端 puid 读参数，仍需核同租户环境 ID 存在性与返回语义，不把未做环境行校验直接称为跨租户读取。未发请求或连接外部审批 Provider。

### 2026-10-24 SSH 与安全规则定义入口复核（阶段 2/3/7 继续）

- 重读 SshConfigController 的 list/detail/create/update/delete/testConnection/probeKnownHosts：角色门禁与解密边界已在 F-91～F-94、F-289、F-450、F-496 覆盖，当前未发现需新增编号的相异执行链。尤其 testConnection 仅 READ 却可重定向已保存密码的 F-91 仍需隔离 SSH 主机动态验证；不读取实际密钥或连跳板。
- DmSecSupportController.ruleSettingDef 要求 DM_SECRULES_READ，服务只按当前规则能力构造 Query/Sensitive 规则设置定义，不查询某租户规则实例或修改状态；本入口未见新增跨租户数据问题。规则能力缓存与环境绑定后执行效果另按既有脱敏发现复测，不把定义接口本身当成规则执行证明。

### 2026-10-24 SQL 审计历史范围与插件资源复核（阶段 1/6/7 继续）

- 新增 F-525：SqlAuditController.queryAll 的分页/总数都通过 DmExecSqlAuditMapper.sqlAuditCondition 用当前 dm_auth_user 主子关系限定 uid；RdpUserServiceImpl.deleteSubAccount 物理删除子账号后，其旧 dm_exec_sql_audit 行虽仍在库，却不再能由主账号查询到。与保存 owner_uid 的操作审计范围不同。需隔离 MySQL 元库和 MySQL/PG 目标，按删除前后、跨主账号、同名重建及筛选/count 回归；未发 SQL 或删账号。
- 复核 ResourceController/FaviconController→PluginResourceServiceImpl→PluginResourceManager→DefaultPluginResourceModel 及 MySQL/PG/Website ResourceSpi：资源路由拒绝 path 中的 .. 或前导 /，当前内置 SPI 只返回固定关键词/站点资产；匿名受保护流在授权判断前已打开由 F-413 覆盖，重置 AK/SK 后旧 JWT 的特殊资源认证由 F-494 覆盖。FaviconController 的正常 200 StreamingResponseBody 用 try-with-resources 关闭流，不能把 F-413 的拒绝分支直接扩写到 favicon 正常路径。缓存目录、并发首次写入、资源索引热更新与其他插件 SPI 仍需细查。
- AlertConfigController、SqlAuditController 与 VersionPromptController 入口亦复核：Worker 告警开关 Mapper 缺 statement 已有 F-28，SQL 审计非法分页已有 F-210，升级版本键缓存路径已有 F-412；本轮不重复编号。上述均为静态执行链，未启动服务、浏览器、Worker 或数据库。CI/CD 功能与 Flyway 迁移流程继续暂缓。
- 新增 F-526：PluginResourceManager 每次请求构造新 DefaultPluginResourceModel，但相同资源共用一个 cachePath；缓存缺失时 Files.copy 直接写最终路径，无键级同步/临时原子发布。首次并发 GET 可能读到半文件或在双复制交错时报 500，复制失败后也可能把半文件作为有效缓存；MySQL/PG 关键词及站点 favicon 均是缓存资源。需慢流/故障注入的隔离并发验证，不能称当前小静态资源线上已发生损坏。与 F-413 的拒绝后流未关闭是不同问题。

### 2026-10-24 MySQL/PG JDBC 会话错误路径复核（阶段 2/7 继续）

- 重读 DefaultRdbSession/AbstractDsSession、MySession/PgSession、PgHooks 的提交/回滚、取消、执行前后 hook 与多结果推进。commit/rollback 异常被吞已由 F-31 覆盖；PgSession 保存点前置或多结果推进失败缺 Error ResultMessage 已由 F-87 覆盖；关闭/取消及建连初始化资源问题分别由 F-96、F-376/F-377、F-508 覆盖。本轮未见足以独立编号的新执行路径，不将相同异常在两个方言重复立项。
- 当前所查代码中 PgSession 在非自动提交请求前 setSavepoint，正常 afterQueryRequest 尝试 release；失败路径尝试 rollback 到该保存点，但 rollback SQLException 被忽略。F-87 已记录后续重试可能误报的条件。还需隔离 MySQL/PG JDBC 故障注入和真实事务回归：前置保存点失败、多结果 getMoreResults/getUpdateCount 失败、取消与关闭交错、连接断开、commit/rollback 不确定结果，核消息终态、审计与资源释放。只读静态复核，未发 SQL、构建或启动环境。

### 2026-10-24 集群删除与数据源绑定完整性（阶段 2/6/8 继续）

- 新增 F-527：ClusterController.delete 通过 ownCluster 后，ClusterServiceImpl 只检查 dm_sys_worker 中是否有 Worker，空集群即删行；未检查仍绑定该集群的未删除数据源。WorkerServiceImpl 删除最后一个 Worker 时反而通过 DmDsMapper.listByClusterId 检查此引用，两个删除门禁不一致。空集群+绑定数据源可由 Root/历史形态成立，普通主账号新增链受 F-275/F-512 归属错配限制，需隔离构造；删除前本就没有可用 Worker，不能把已有 SQL 不可用归咎于删除动作。需验证 MySQL 元库的悬空绑定、迁出/重绑、并发删除与 MySQL/PG 目标新会话。
- ClusterServiceImpl.listWithWorkersNet 只遍历 Worker 行构造返回值，故空集群不会出现在该接口结果中；本地 frontend/src 未找到该端点调用，暂记接口能力边界，不新增用户可见缺陷编号。未调用删除、创建集群或连接数据库；CI/CD 功能与 Flyway 流程继续暂缓。

### 2026-10-24 Worker 管理状态与心跳回报交错（阶段 1/2/6 继续）

- 重读 WorkerController 的列表、详情、创建、删除、上下线、下载与部署配置入口；listWorkers/queryWorkerById 等在服务前用 ownCluster/ownWorker，clientCoreConfig 的明文 AK/SK 边界已有 F-447；删除最后 Worker 的数据源绑定门禁与 F-527 的集群删除门禁不一致。创建 Worker 与默认告警配置写在 WorkerServiceImpl 的同一事务，不能误报为任一步失败就留下半成品。
- 新增 F-528：合法 Worker 的 reportStatus 与管理员 waitToOffline/waitToOnline 都是读旧状态后按 ID 无条件更新。迟到 ONLINE 回报可将较新的 WAIT_TO_OFFLINE 改回 ONLINE，使本轮及后续心跳不再看到下线指令；反向 OFFLINE 覆盖重上线意图还叠加 Worker 退出行为，需按真实存活验收。与 F-268/F-270 的身份和路由竞争不同。需要 MySQL 元库屏障与 Worker 心跳交错测试，未启动服务、Worker 或数据库。
- 部署客户端下载按钮对照：WorkerServiceImpl.getClientDownloadUrl 当前只返回空字符串，workerList.vue 留有 download modal 和 handleAction('download') 分支；但当前模板未找到该 action 的调用点，showDownloadModal=true 仅在此分支。故按遗留/未接入能力记录，不把空 URL 报成当前用户可点击的下载失败。部署配置的 clientCoreConfig 仍可由自维护 Worker 的“查看配置文件”按钮触发，明文 AK/SK 边界已在 F-447，需继续验证权限与审计。

### 2026-10-24 授权树目标用户与环境管理复核（阶段 1/2/6 继续）

- DmResAuthController.listUserElementsOfLevel/listUserElementOfLeaf 仅要求 RDP_AUTH_READ，目标 UID 由请求体提供，方法中未显式核目标用户与当前 puid 的归属。空路径分支对当前租户环境求交；单层分支对当前 puid 的数据源列表与目标授权 ID 求交；深层/叶子分支先核当前 puid 的数据源 owner，再按目标 UID 的 getAllowBrowseInfo 过滤对象。DmResAuthServiceImpl 直接按目标 UID 查用户与授权，尚未看到下层的目标租户限制。是否可构造同一数据源上的跨租户授权、是否泄露目标用户的具体权限，还受 F-25/F-512/F-513 的实际账号/资源模型约束；本轮按条件性验证缺口记录，不单凭缺少显式检查另立已确认信息泄露编号。隔离环境须用两个主账号、子账号和相交/不相交资源授权分别验证返回集合与越权拒绝；无效 UID 也应验证是否稳定返回业务错误，而非空指针。
- EnvController 的列表走当前 puid，新增把 ownerUid 设为当前 puid；更新先按 puid+envId 读取原行并按同租户名称查重，删除以 puid 为条件。RdpDsEnvServiceImpl.deleteDsEnv 删除前通过 DmDsMapper.listByDsEnvId 检查仍绑定该环境的非 DELETED 数据源；此具体顺序未发现与 F-527 相同的无引用校验缺口。并发绑定/删除及引用完整性仍需隔离元库验证，不把静态检查称为动态通过。
- 本轮仅只读源码与既有台账；未运行接口、浏览器、Worker、MySQL/PostgreSQL 或测试，业务源码未改。CI/CD 功能流程与 Flyway 迁移流程继续按用户要求暂缓，不计入本轮待审量。

