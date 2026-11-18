# 项目交接索引(需求 ↔ 任务 ↔ 交付物 ↔ 验收证据,带源路径)

> 生成:2026-10-24;基线:`main` = `origin/main` = `32255e1c`(GitHub `Menain/DMPro`,已同步)。
> 用途:交接方(人或新 AI 会话)按本索引最短路径建立全貌。所有路径相对仓库根 `/home/myan/open-cdm`;标 ⚠ 的引用指向 git-ignored(`.trellis/`)或未跟踪文件,需要同一工作区才能访问。
> 本索引只指路,不复制内容;每项细节以指向的源文件为准。

## 0. 接手三步

1. 读需求与裁决:§1 两份文件(约 30 分钟);
2. 对账交付:§2 总表逐行核对 commit 与归档件(全部已落库推送);
3. 接当前阶段:项目处于**统一联调+回归**阶段(功能实现 C1~C10 已收官),从 §4 的 `tests/uat/README.md` Runbook 六步开始;联调前必须先处理 §6 静态审查 A 类清单(其中 5 条已对代码实锤,含 2 条直接削弱 C10 交付)。

## 1. 项目定位与验收口径(裁决源)

| 内容 | 源路径 |
|---|---|
| 项目定位:公司内部 SQL 功能平台;路线=功能实现→整体联调测试→部分人内部试用→全公司推广;用户只关心「结果与需求一致 + 测试过程能验收各项功能」;治理机制按多用户组织形态设计不降维 | ⚠ `/home/myan/.claude/projects/-home-myan-open-cdm/memory/project-rollout-and-acceptance-focus.md`(auto-memory) |
| P0 需求源文档(用户起草):§2 P0 差距表(G1~G6)、§6 真库测试矩阵、§7 上线硬门槛 17 条(9 P0+7 F+1 PF)、§9 多角色分工(已降维裁决) | `docs/governance/internal-db-platform-improvement-plan.md` |
| 父任务 PRD:G1~G6 三路核验结论、ADR-A/B 裁决、C1~C10 波次地图与进度、观察项池(O-*)、跨子任务验收 A1~A4、非目标清单 | ⚠ `.trellis/tasks/10-11-db-platform-p0-security-hardening/prd.md` |
| P0 差距核验底稿(verify §N) | ⚠ `.trellis/tasks/10-11-db-platform-p0-security-hardening/research/p0-gap-verification.md` |
| ADR 裁决输入件 | ⚠ 同目录 `research/adr-a-schema-gate-input.md`、`research/adr-b-round-binding-input.md`、`research/c6-masking-compat-survey.md` |

## 2. 需求 → 任务 → 交付 → 验收 对账总表(C1~C10,全部落库归档)

归档根:`.trellis/tasks/archive/2026-10/`(⚠ git-ignored)。契约落点:`.trellis/spec/backend/governance-contracts.md`(C10 M1/M2 契约节在文末)+ `index.md`。

| 子任务 | 需求差距 | commit | 归档目录(archive/2026-10/ 下) | ADR/专项件 | UAT 对照(tests/uat/) |
|---|---|---|---|---|---|
| C1 `ds-audit-credential-sanitization` | G6(updateDs 密码入审计) | `e5ce2b6e` | `10-11-ds-audit-credential-sanitization/` | — | e8;矩阵 C 级 |
| C2 `rejected-command-audit` | G2(被拒命令审计) | `be0f2f8c` | `10-11-rejected-command-audit/` | — | e3、e7 |
| C3 `pg-estimation-unknown` | G4(PG 估算 UNKNOWN) | `53b5e5cf` | `10-11-pg-estimation-unknown/` | — | e3、e4 |
| C4 `schema-gate-fail-closed` | G1(fail-closed+受治理 override) | `9b4d70ef` | `10-11-schema-gate-fail-closed/` | `docs/adr/ADR-011.md` | e4;IS 场景 |
| C5 `approval-round-binding` | G2(flowId 比对+round+幂等) | `4c31d85c` | `10-11-approval-round-binding/` | `docs/adr/ADR-012.md`;`tests/governance/dingtalk_bridge.md`(G5 七套 106 钉) | e3、e7 |
| C6 `masking-fail-closed` | G6(四出口+默认拒绝) | `a9599a46` | `10-11-masking-fail-closed/` | `.trellis/spec/backend/desensitization-rules.md` | e2;IS-MASK-6、IS-SEC-5 |
| C7 `release-chain-frozen-routing` | G3(冻结计划+段感知派发) | `380d8d6c`(M1)/`478e4f8e`(M2)/`f6180cb7`(M3) | `10-12-release-chain-frozen-routing/` | `docs/adr/ADR-013.md`;`.trellis/spec/backend/ghost-online-ddl.md` §5.10 | e4、e5;IS-C7 真库六场景 |
| C8 `audit-chain-enhancement` | G1/G2/G6(审计链字段+检索) | `a36cea1f` | `10-13-audit-chain-enhancement/` | `tests/governance/audit-legacy-cleanup.md`(O-C1-2 存量清理手册,用户执行留联调) | e8 |
| C10 `recovery-type-grading` | G5(recoveryType 贯穿) | `3ace7316`(M1)/`9a0e6352`(M2) | `10-14-recovery-type-grading/` | governance-contracts.md C10 M1/M2 节 | e3、e4 |
| C9 `uat-acceptance-suite` | 全功能 UAT 验收集 | `070b7a3a`(M1)/`32255e1c`(M2) | `10-14-uat-acceptance-suite/` | 交付即 §4 全部 12 文件 | —(本身是验收载体) |

其余提交链(时间序):`c83615c3`(计划文档入库)→ `61993ca6`(ADR-011/012)→ 上表各 commit → HEAD `32255e1c`。

**测试基线**:后端治理套件 1876(C8 时 1805 → C10 M1 1867 → C10 M2 1876)→ **W5 后 1945**(C11 +28/C12 +18/C13 +14/C14 +9);全后端 2438 → **2507** 通过/10 skip/0 fail(22 模块)。测试纪律见 §8。

## 3. 在途任务与挂起事项

| 事项 | 路径/载体 | 状态与下一步 |
|---|---|---|
| 钉钉审批桥接(10-09) | ⚠ `.trellis/tasks/10-09-dingtalk-approval-bridge/` | in_progress;M5 联调压项目末尾;联调通过后按 A1~A9 勾选归档 |
| 开放命令 API(09-16) | ⚠ `.trellis/tasks/09-16-gov-open-command-api/` | 归档压联调通过后;注意 §6 A 类中 Open API/MCP 面发现(F-80/89/90/273/312) |
| 其余活跃任务目录(状态以 `task.py list` 为准) | ⚠ `.trellis/tasks/` 下:`09-11-dbchange-gov-v2`、`09-11-dbpair-dialog-fix`、`09-11-frontend-debranding`、`09-11-gov-legacy-cleanup`、`09-12-ledger-release-multiselect`、`09-13-desens-admin-page`、`09-13-spec-kind-split`、`09-17-sql-precheck-risk-levels`、`00-bootstrap-guidelines` | 交接时逐个 `task.py` 查状态,勿凭目录名推断 |
| 统一联调(当前主线) | `tests/uat/README.md` Runbook 六步 | 用户重启前后端(后端 cwd 必须 `backend/`)→ MIG 九迁移首启幂等(含 V202610140001)→ IS 联调场景 → 九域 115 用例 → 五元组证据回填 → 矩阵对账 → 缺口回流(O-C9-1) |
| 联调债 | `tests/uat/integration-scenarios.md`:IS-D3 债 14 项 + IS-C7 六场景 + IS-SEC-5/IS-MASK-6 | 联调期逐项消 |
| 父任务收官报告 | ⚠ 父任务 prd.md | 联调通过 + 桥接/09-16 归档后出 |

## 4. 验收载体(tests/)

| 文件 | 内容 |
|---|---|
| `tests/uat/README.md` | Runbook 六步总纲(迁移首启→联调场景→UAT 手工→证据回填→矩阵对账→缺口回流) |
| `tests/uat/traceability-matrix.md` | 需求追踪矩阵:C 级 12 行主表 + 计划 §7 硬门槛 17 条对照 + R 级 91 行附录;六列含证据五元组留位(执行日期\|执行人\|结果\|证据指针\|豁免记录) |
| `tests/uat/integration-scenarios.md` | 联调场景汇总(IS-D3 债 14 项、IS-C7 真库六场景、IS-SEC-5、IS-MASK-6、MIG 九迁移首启) |
| `tests/uat/e1-datasource.md` ~ `e9-openapi.md` | 九域 UAT 用例 115 条(e1=8/e2=18/e3=16/e4=21/e5=13/e6=6/e7=索引15行+6增量/e8=16/e9=11),每用例带出处与证据留位;**本阶段不执行验收,联调时执行** |
| `tests/governance/dingtalk_bridge.md` | 桥接面契约(G5 已修正:仅 C5 additive 改动,七套 106 钉) |
| `tests/governance/prod-verification.md` | 生产核验(G9 增量 N1~N6:C4~C10 波次门禁抽查点+零削弱声明) |
| `tests/governance/audit-legacy-cleanup.md` | C8 存量审计明文凭据清理手册(仅测试库执行;用户执行,留联调) |

## 5. 规格 / 契约 / ADR

- 规格索引:⚠ `.trellis/spec/backend/index.md`(状态行已更新至 C10 M1-M2);前端 `.trellis/spec/frontend/index.md`;通用 `.trellis/spec/guides/index.md`
- 治理契约(核心):⚠ `.trellis/spec/backend/governance-contracts.md` — C10 M1 契约节(RecoveryType 7 值严度枚举、IRREVERSIBLE=8 值数据毁灭类、生成器双方言 MySQL 16 pin 逐字节红线、五写点 D7 三分支、存量读时派生不回填、ROLLBACK_MATERIAL 审计 obj 恰 4 字段)+ C10 M2 节(groupList 读时投影、恒常「未演练」、OA 表单接入契约、措辞纪律禁语清单)
- 专项规格:⚠ `desensitization-rules.md`(C6)、`ghost-online-ddl.md`(C7 §5.10)、`lockfree-dml.md`、`ops-diagnostics.md`、`database-guidelines.md`、`error-handling.md`、`quality-guidelines.md`
- ADR:`docs/adr/ADR-011.md`(schema gate fail-closed)、`ADR-012.md`(审批轮次绑定)、`ADR-013.md`(冻结计划路由);历史 ADR-001~010 同目录

## 6. 静态审查台账(2026-10-24 新输入,三份文件均未入库/untracked)

> **W5 整改完结状态(2026-10-25)**:需求限定报告 D-01~D-09 九项已全部经 C11~C14 四批修复落库——commit 链 `54c7d882`(C11:D-02/04/05/08)→`c7c20aca`(C12:D-01/06/07)→`63879b03`(C13:D-03)→`194c7f3d`(C14:D-09),另 3 笔 hash 回填(`f996ea09`/`a9ace611`/`f69e016c`);治理套件 1876→**1945**(+69),全后端 2438→**2507**(+69),既有 pin 全程零翻转,四任务均已归档 `archive/2026-10/10-25-*`。真库/真调用/浏览器证据成文留统一联调:IS-DMLBATCH-1、IS-ROUND-3、IS-MCP-1(integration-scenarios §6/§7)+E8-17、E9-10。A 类余项处置:F-298→O-C10-6(待红线修订裁决)、F-43→O-C6-1(推广前产品复裁)、F-406→O-REV-C12-1(部分估算语义待产品裁决)、F-329/F-216→O-REV-1、F-90/312/313→MCP 启用前提清单(C14 prd N5)、O-REV-D05W/D04P/C13-1 见父 prd 观察池。

### 6.1 文档定位

| 文件 | 规模 | 性质 |
|---|---|---|
| `docs/governance/full-project-code-review.md` | 2741 行 | 全仓静态审查**台账**:11 阶段进度、结论纪律(确认缺陷/条件性风险/已知边界/未检查四分)、基线 `32255e1c`;**未运行任何测试/构建/数据库**;CICD 与 Flyway 逐条审查按用户 2026-10-23 指示暂缓 |
| `docs/governance/full-project-code-review-findings.md` | 4803 行 | **528 条发现明细**(P1=193、P2=311、P3=15),每条含触发条件/执行链/影响/建议/静态回归用例/**依据行(源文件:行号)**;定位单条:`grep -n "^## F-<id> " full-project-code-review-findings.md` |
| `docs/governance/code-execution-logic-review.md` | 28 行 | 九域(E1~E9)静态预审:R-01(plan hash 编码可碰撞,`ReleasePlanHashUtils`)、R-02(生产 DML_BATCH 无 batch executor,=观察池 O-C7-1 同项)、R-03(strict flow 默认宽松,=C5 容忍模式显式契约)、R-04(静态审查不能替代 UAT/真库/钉钉联调——与 tests/uat 定位一致) |
| `docs/governance/requirements-scoped-static-review.md` | 117 行 | **需求限定复核报告**(2026-10-25 核查):从发散台账收敛出 D-01~D-09 九项正式问题(=F-117/319/26/211/80/118/119/125/89),另将 F-43/F-140/F-298/F-329/F-216/F-78/F-443 等降级为候选并给出规格依据;**九项经代码逐条核验全部属实**(D-02/D-08 附可达前提);其降级判定与 C6 PRD R1、C10 红线#1、O-C4-1 原文相符 |

**质量评估(交接方已抽查)**:专挑与 C1~C10 交付冲突的 5 条对代码逐行核验,**5/5 实锤为真**(见 6.2);台账措辞克制、前提与条件性分级明确,不是噪音。但其「确认缺陷」仅为代码级确认,未经运行时验证;条件性风险项误报率未知——**用法=联调前风险清单与待验证池输入,不是缺陷结论**。

### 6.2 已实锤 5 条(源码全路径,可直接复核)

| F-ID | 断言 | 实锤证据(仓库路径:行) | 冲击的交付 |
|---|---|---|---|
| F-298 [P1] | 回滚生成器六缺陷:①备份表名分钟精度同表多语句必撞名 ②表名提取非锚定,字面量含 `UPDATE` 备份错表 ③首个 WHERE 不辨子查询→非法 SQL ④逗号多表漏判 ⑤splitStatements 缺 `#`/块注释/`\'`/`$$` 词法 ⑥标识符长度未校验;**均以成功语义+BACKUP_TEMPLATE 上报** | `backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/component/governance/RollbackSqlGenerator.java`:81(`yyyyMMddHHmm`)、209(循环外一次 timestamp)、288(`_bak_` 拼接)、345-346(六 pattern 顺序 `find()`);接入点 `GovTicketV2ServiceImpl.java:341,1453,3240`、`ApprovalControlServiceImpl.java:1156` | **C10 M1**(生成器 29 用例全部绕开这六个边界) |
| F-117 [P1] | 复合 SQL 类型被 `types.iterator().next()` 压成首项写入持久化 JSON;`ALTER TABLE DROP COLUMN` 的 HIGH 风险与 IRREVERSIBLE 恢复分支在生产链上不可达 | `backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/service/govticket/impl/GovTicketV2ServiceImpl.java`:1986(单值写入)、2734-2744(单值落 JSON);parser 侧 `backend/clouddm-plugins/clouddm-sql/sql-mysql/src/main/java/com/clougence/sql/mysql/parser/MySplitVisitor.java` | **C10 分级链 + C3 风险评级**(单测直接构造类型集,未覆盖转换链——1876 基线的真实盲点) |
| F-43 [P1] | `downloadResult` 只校验归属即字节读文件,不拒绝 innerFormat 原始结果缓存(存脱敏前原值),普通导出权限可绕过掩码 | `backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/editor/query/QueryEditorController.java`:318-354;`.../web/service/editor/DsQueryEditorServiceImpl.java`:245-255(仅 ownerUid/userId 比对) | 代码事实成立;**2026-10-25 修正判定:非 C6 漏网——C6 PRD R1 原文「downloadResult 二进制直读不动(低风险,survey §4)」+ `desensitization-rules.md`「unmasked-by-design」= 已裁决接受;推广前是否收紧属产品再裁决** |
| F-80 [P1] | 禁用账号仍可 AK/SK 认证:`queryByAccessKey` 无禁用条件,拦截器只判 null;MCP 同根因 | `backend/clouddm-platform/cgdm-dao/src/main/resources/mybatis/mapper/DmAuthUserMapper.xml`:355-362;`backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/rdp/component/openapi/OpenApiSessionManager.java`:92-96 | **09-16 开放命令面 / C5 外围** |
| F-25 [P1] | 权限组加成员仅查 UID 全局存在,不校验主账号归属 → 跨租户授权写入 | `backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/service/permpgroup/impl/PermGroupServiceImpl.java`(`addMembers`/`buildAuthResDO`) | 需求外(权限域),但试点资格级 |

### 6.3 A 类对账清单(与 C1~C10/桥接/09-16 交付面交叠;证据锚点为文件名:行号,完整依据见 findings 对应条目)

**处置口径**:每条→与现行 spec/契约/测试 pin 对表→属实开修复任务(建议 F-298、F-117、F-43、F-80 四件实锤项优先)/可证伪记「审查假阳性」回写台账。

**C10 恢复分级/回滚材料**(`3ace7316`/`9a0e6352`)

| F-ID | 级别 | 断言(短) | 证据锚点 | 建议 |
|---|---|---|---|---|
| F-298 | P1 确认✔实锤 | 生成器六缺陷(见 6.2) | `RollbackSqlGenerator.java:80-97,203-236,277-298,345-388,426-471` | 代码事实成立;**2026-10-25 修正:与 C10 红线#1(MySQL 16 pin 逐字节不变)冲突,非本期违约;修复需红线修订裁决,建议独立加固任务(O-C10-1 关联)** |
| F-117 | P1 确认✔实锤 | 类型压首项→IRREVERSIBLE 不可达 | `GovTicketV2ServiceImpl.java:1984-1989,2734-2744`;`RecoveryTypeInferrer.java:179-188,213-223` | 开修复任务(与 F-118/119 同批) |
| F-118 | P1 确认 | impactScope.tables 误填库名 | `GovTicketV2ServiceImpl`(runPrecheck/assessRisk);`RiskAssessor.java:149-162` | 随 F-117 复核 |
| F-119 | P1 确认 | 预分析从旧汇总重建,附件 DDL 未进评级 | `ApprovalControlServiceImpl.java:1043-1103`;`DmlExplainPreInitHandler.java:120-232` | 复核(冲击 C3/C4 评级链) |
| F-406 | P1 条件 | 部分估算成功仍标完整参与定级 | `SqlRowEstimator.java:160-228`;`GovTicketV2ServiceImpl.java:2050-2061` | 对照 C3 UNKNOWN 契约复核 |

**C7 发布链/override + C4 门禁**(`380d8d6c`/`478e4f8e`/`f6180cb7`/`9b4d70ef`)

| F-ID | 级别 | 断言(短) | 证据锚点 | 建议 |
|---|---|---|---|---|
| F-335 | P1 确认 | sweep 外层锁 stmt+内层 REQUIRES_NEW 同行 → 补偿无法完成 | `ProdReleaseApprovalHandler.java:210-221`;`AutoExecServiceImpl.java:841-894` | 优先复核(补偿链失效) |
| F-140 | P1 条件 | 快照采集失败不传播→门禁全缺失误判 legacy | `SchemaSnapshotServiceImpl.java:127-136,205-228`;`ProdReleaseServiceImpl.java:1623-1678` | 复核;**与观察池 O-C4-1 同项,合并证据** |
| F-304 | P1 条件 | worker 关闭不清工具会话→孤儿 gh-ost 可独立生产 cut-over | `ToolSessionManagerImpl.java:42-76`;`GhostExecutor.java:192-256` | 优先复核(生产破坏面) |
| F-134 | P1 条件 | gh-ost ABORTED 追踪任务 COMPLETE 被判迁移成功 | `GhostAsyncTask.java:96-110,182-189`;`ReleaseSegmentService.java:603-680` | 复核 |
| F-302 | P1 条件 | /ghost/stop 发布绑定形态无主回写,终止可判成功 | `GhostServiceImpl.java:634-661,1012-1041` | 复核 |
| F-334/F-336 | P1 条件 | GHOST 重试遗漏活跃检查/并发重试覆盖新绑定 | `ReleaseSegmentService.java:452-586`;`ProdReleaseServiceImpl.java:489-605,1828-1846` | 复核(与 O-C7-4 竞态同族) |
| F-84 | P1 条件 | 手动重试可直接派发同库后继 PENDING | `ProdReleaseServiceImpl.java:490-605`;`ReleaseSegmentService.java:137-159` | 对照 predecessorsAllSucceeded 契约复核 |
| F-82 | P1 条件 | 确认提交与内存派发间不可恢复窗口 | `ApprovalControlServiceImpl.java:1207-1220,1399-1487`;`ApprovalTaskScheduler.java:202-222` | 复核 |
| F-499 | P1 条件 | 绑定查找 JSON 前缀匹配 LIMIT 200 → 活跃任务假失联 | `DmlBatchServiceImpl.java:578-611`;`TicketSegmentService.java:875-885` | 复核 |
| F-23 | P1 条件 | V202610130004 唯一索引冲突被迁移器忽略记成功 | `AbstractUpgradeJavaMigration.java:27-51`;`V202610130004__override_active_unique.java` | 复核(C8 M5.3 交付的迁移) |
| F-24 | P2 条件 | override 消费 CAS 未复核过期时间 | `DmGovRouteOverrideMapper.xml`/`DmGovSchemaGateOverrideMapper.xml` 的 `consumeCas`;`GovRouteOverrideServiceImpl.java:138-148` | 低成本加固(CAS 加 expire 条件) |

**DML 分批(观察池 O-C7-1 压后面;台账发现密度高)**

| F-ID | 级别 | 断言(短) | 证据锚点 | 建议 |
|---|---|---|---|---|
| F-125 | P1 确认 | MySQL 无前缀 SQL 用默认库而非工单目标库 | `DmlBatchAsyncTask.java:337-392` | **并入 O-C7-1 时置顶**(错误目标库=最高危) |
| F-121/F-122/F-123 | P1 确认 | 游标键可被 UPDATE 修改/字符串键 trim/边界读展示前缀 | `MyRewriteSpi.java:278-303`;`DmlBatchLiterals.java:88-129`;`DmlBatchAsyncTask.java:429-460` | 并入 O-C7-1 评估包 |
| F-120 | P1 条件 | 重试前未撤零副作用标记→崩溃可判安全重跑 | `DmlBatchAsyncTask.java:179-188,414-426` | 同上 |
| F-299 | P2 确认 | 取消分支漏判窗口崩溃→UNRESOLVED 标记丢失静默重放 | `DmlBatchAsyncTask.java:156-190`;`TicketSegmentService.java:512-523`(契约 javadoc) | 同上(直接违 C7 UNRESOLVED 契约) |

**C5/C2 审批回调 + 桥接(10-09 在途)**(`4c31d85c`/`be0f2f8c`)

| F-ID | 级别 | 断言(短) | 证据锚点 | 建议 |
|---|---|---|---|---|
| F-319 | P1 条件 | 发布单连续重提轮次恒 2,第三轮起无法区分迟到命令 | `ProdReleaseServiceImpl.java:825,976-1008`;`V202610110002__dm_approval_round.java:44-46` | **优先对表 ADR-012**(直接冲击轮次绑定契约) |
| F-78 | P1 | 桥接缺 flowId 仍记成功 | `DingBridgeOutboundService`(doCreateAttempt/prepareAndClaim) | 联调必验(E7 用例对照) |
| F-443 | P1 条件 | 创建在途时撤销因无 flowId 跳过通知→远端僵尸审批 | `DingBridgeOutboundService.java:154-224,402-512` | 并入桥接 M5 联调场景 |
| F-341/F-342 | P1 条件 | 存量直连 OA 重提复用旧实例可旧结果批新内容/迟到回写状态回退 | `ApprovalProviderServiceImpl.java:76-85,382-468`;`DingApprovalStreamHandler.java:61-133` | 复核(旧直连面,当前配置已禁用直连——确认不可达性) |
| F-18 | P1 条件 | 并发审批决定互相覆盖终态 | `ApprovalFlowServiceImpl.java:167-232`;`DmApprovalMapper.xml:103-117` | 复核(C5 状态守卫面) |

**C6 脱敏**(`a9599a46`)

| F-ID | 级别 | 断言(短) | 证据锚点 | 建议 |
|---|---|---|---|---|
| F-43 | P1 确认✔实锤 | downloadResult 放行原始缓存(见 6.2) | `QueryEditorController.java:317-381`;`DsQueryEditorServiceImpl.java:245-255` | **已裁决接受**(C6 PRD R1+spec 明文);推广前产品复裁,不开修复任务 |
| F-329 | P1 条件(链已确认) | 策略绑定失效后 DANGLING 当无策略返回原值(缓存分页/长字段) | `QueryEditorController.java:384-417`;`ResultSetRServiceProvider.java:196-301` | 2026-10-25 核对:C6 规格把 DANGLING 拒绝限定在**分析期**;旧结果缓存是否按新策略重检缺产品/缓存生命周期依据 → 待裁决,非本期违约 |
| F-262 | P1 条件 | 列标签大小写不同→敏感值经非敏感列元数据再输出 | `ImplResultSetRowsBuild.java:70-143`;`RowStorage.java:83-137` | 复核 |
| F-41 | P1 条件 | row-mode 长字段按单列重算脱敏 | 见 findings F-41 依据行 | 复核 |
| F-35/F-47 | P1/P2 | JSON 导出掩码类型/转义 | `JsonRowData`、`JsonFileFormatConvert` | 复核(出口正确性) |

**C8 审计链**(`a36cea1f`)

| F-ID | 级别 | 断言(短) | 证据锚点 | 建议 |
|---|---|---|---|---|
| F-216 | P1 确认 | 配置名/新旧值结构绕过键名脱敏→认证秘密入日志与审计详情 | `UserConfigServiceImpl.java:194-234`;`RdpOpAuditServiceImpl.java:299-414`;`AuditSanitizeUtils` | **优先对表 C1/C8「凭据不入审计正文」红线** |
| F-211 | P1 确认 | 审计导出 exportId 直拼文件路径,可越目录写/删 | `RdpOpAuditController.java:121-128`;`ResultFileWriter.java:34-50` | 开修复任务(路径穿越) |
| F-212 | P1 条件 | 相同 exportId 共用全局临时文件→跨请求覆盖/串租户 | `RdpOpAuditServiceImpl.java:600-645` | 与 F-211 同批 |
| F-259 | P1 确认 | 审计落库失败被吞仍返回成功 | `RdpOpAuditServiceImpl.java:186-322` | 复核(审计可靠性) |
| F-206 | P1 条件 | 删除账号后其审计不可查询(SYSTEM 归属面) | `AuditServiceImpl.java:104-300`;`RdpUserServiceImpl.java:944-954` | 对表 C8 SYSTEM 归属设计 |
| F-26 | P2 确认 | 按用户名查审计忽略用户名返回整租户 | `RdpOpAuditController.java:85-99`;`DmMonOpAuditMapper.xml`(queryByUidsJoinUrlAuth) | 小修复 |

**09-16 开放命令 API / Open API / MCP(在途任务)**

| F-ID | 级别 | 断言(短) | 证据锚点 | 建议 |
|---|---|---|---|---|
| F-80 | P1 确认✔实锤 | 禁用账号 AK/SK 仍认证(见 6.2) | `OpenApiSessionManager.java:92`;`DmAuthUserMapper.xml:355-362` | 开修复任务 |
| F-273 | P1 条件 | AK/SK 不区分 External 审批与执行服务主体 | `GovOpenApiServiceImpl.java:331-531`;`ApprovalProviderServiceImpl.java:448-524` | 设计级裁决(信任边界) |
| F-89/F-90 | P1 | MCP 转发旧签名被 Open API 拒绝/三参签名无时间体绑定 | `McpToolsController.java:158-179`;`McpSessionManager.java:45-107` | 复核(MCP 默认关,启用前必修) |
| F-312 | P1 条件 | nonce 去重外置,端到端防重放缺证据 | `OpenApiSessionManager.java:68-165`;`OpenApiSigner.java:125-150` | 对表 09-16 契约 |
| F-81 | P1 条件 | 鉴权前无界缓存请求体 | `OpenApiBodyCachingFilter`;`CachedBodyHttpServletRequest` | 低成本加固(413 上限) |
| F-263/F-264/F-265 | P1 | Open API 查询超时后台续跑/多结果集混排/失败仍成功信封 | `QueryApi.java:72-200`;`DmApiQueryResultVO.java:31-55`;⚠ 依据含未跟踪文件 `docs/reference/openapi-reference.cn.md:596-635` | 复核(对外契约正确性) |

### 6.4 B 类(需求外 P1,试点资格相关;按域分组,明细见 findings 依据行)

- **认证/JWT/MFA/会话**:F-03、F-11、F-70、F-71、F-72、F-74、F-214、F-215、F-220、F-221、F-222、F-225、F-229、F-231、F-396、F-462、F-463、F-465、F-481
- **权限/租户/授权**:F-10、F-16、F-25(✔实锤)、F-109、F-238、F-242、F-243、F-246、F-248、F-249、F-255、F-275、F-447、F-482、F-502、F-512、F-513、F-514、F-515
- **Worker/RPC 通道**:F-85、F-267(跨租户凭据读取,重)、F-268、F-269(SK 入日志,违凭据红线)、F-270、F-324、F-528
- **SSH/凭据/TLS**:F-91、F-92、F-105、F-289、F-496、F-510
- **配置/初始化/部署**:F-66、F-67、F-68(运行时密码/JWT secret 回显,重)、F-291(k8s 清单硬编码凭据)、F-292、F-295、F-391、F-393、F-437、F-438、F-509
- **数据编辑/表结构/对象动作**:F-48、F-49、F-50、F-51、F-54、F-55、F-158、F-168、F-171、F-180、F-183、F-188、F-198、F-203
- **模拟数据 Faker**:F-57、F-58、F-59、F-63、F-477、F-519
- **查询/导出/前端结果面**:F-02、F-32(PG schema 注入)、F-40、F-42、F-263、F-397、F-398、F-403、F-470、F-471、F-472、F-474
- **IM/审批 Provider**:F-347(**测试文件硬编码应用秘密已入库 git,违凭据纪律,建议立即单独处理**)、F-349、F-357、F-480、F-504
- **CICD/SCM(用户已裁决暂缓审查面,发现保留)**:F-20、F-21、F-290、F-362、F-365、F-366、F-368、F-369
- **结构指纹/配对/规则集**:F-139、F-152、F-155、F-421、F-425、F-430、F-432、F-451、F-501
- **异步框架/执行语义**:F-27、F-86、F-87、F-88、F-107、F-108、F-110、F-115、F-129、F-279、F-321、F-322、F-488、F-489

### 6.5 C/D 类与冻结面

- **C 类**:P2=311、P3=15(明细在 findings 文件,按台账阶段 0~10 组织)——生命周期/泄漏/时序/前端交互为主;建议并入观察池机制,试用期按实际流量评估,不阻塞联调;
- **D 类**:非规划数据源方言(Oracle/DB2/HANA 等;规划仅腾讯云/阿里云 MySQL8.0+PG15.0)与 2600+ 插件源文件未逐项面——登记即止;
- **冻结面**:CICD 功能流程、Flyway 迁移逐条审查(用户 2026-10-23 裁决暂缓;已记录发现保留,功能改造后按届时版本重定基线)。

## 7. 观察池(⚠ 父 prd L50-76 为权威源)

开放项:O-C1-1、O-C3-1、O-C3-2、O-C4-1(与 F-140 合并)、O-C4-2、O-C7-1(DML 分批 release 侧,与 R-02/F-120~125/299 汇聚)、O-C7-3、O-C7-4(与 F-334/336 同族)、O-C8-1~5、O-C9-1(联调缺口回流机制)、O-C9-2(R 级 pin 抽样复核)、O-C10-1~5。已闭 6 项(O-C1-2、O-C2-1、O-C4-3、O-C7-2、O-C7-5、O-C7-6)在 prd 内有闭注。

## 8. 纪律红线(接手必读,源路径)

- 项目指令:`.claude/CLAUDE.md` → `.claude/AGENTS.md`(仓库内,权威);⚠ auto-memory:`/home/myan/.claude/projects/-home-myan-open-cdm/memory/`(用户自管进程重启、后端 cwd=backend/ 等)
- 硬红线(父 prd A4 + 用户 verbatim 约束):密码/令牌/AK/SK/桥接 token 不入任何文档、截图、工单、记录表(curl 凭据用环境变量注入);生产环境禁创建/删除/批量/上传/并发/极限测试;真库验证仅测试环境(腾讯云/阿里云 mysql8.0+postgres15.0);钉钉联调只用测试群/测试模板;手工改平台元数据仅测试环境且 UPDATE 必须带 `gmt_modified = gmt_modified` 中和;共享 stash 栈禁裸 `git stash`/`git stash pop`;**提交必须先报计划等用户确认**;commit 尾注 `Co-Authored-By: Claude Code <noreply@anthropic.com>`
- 测试纪律:JUnit4+手写 mock+ReflectionTestUtils;禁 Spring 上下文/MockMvc/mockStatic;新增测试类需任务内显式授权;测试裸跑严禁管道掩盖 exit code
- 代码纪律:@Lazy 铁律;缓存 Map 必须方法局部,严禁 singleton 字段;前端改造后必须 `cd package && ./all_build.sh web` 终验;eslint 用 `frontend/node_modules/.bin/eslint` 勿 npx
- 流程纪律:Trellis 每子任务 implement→check→提交计划报确认→落库→归档→父任务更新;`.trellis/` git-ignored;并行会话脏文件与 `docs/new/`、`docs/reference/*.cn.md` 用户未跟踪文件不碰;始终中文回复;Bash 会剥离 cd(用 `env -C`/绝对路径)

## 9. 常用命令速查

```bash
python3 ./.trellis/scripts/task.py list --mine          # 任务清单
python3 ./.trellis/scripts/task.py current              # 当前任务
python3 ./.trellis/scripts/get_context.py --mode phase --step <X.Y>   # 流程步骤详情
grep -n "^## F-<id> " docs/governance/full-project-code-review-findings.md   # 定位单条发现
find backend frontend -name "<FileName>.java" -not -path "*/build/*"         # 文件名→全路径
git log --oneline -16                                    # 交付提交链
```

## 10. 入库状态备注

- 已入库推送:§2/§4/§5 全部交付物(main=origin/main=`32255e1c`);
- **未入库(untracked)**:本索引 + `docs/governance/` 三份审查文件;另有用户自有未跟踪文件(`docs/new/`、`docs/reference/dms-gap-analysis.cn.md`、`docs/reference/openapi-reference.cn.md`——**不碰**,但注意 F-264/F-502 等依据行引用了它们);
- 建议:6.3 A 类对账出结果后,三份审查文件连同本索引一并入库为活文档(沿用父 prd A2「文档随波次更新」约定);F-347(测试文件硬编码秘密已在 git 历史)需单独裁决处理方式。
