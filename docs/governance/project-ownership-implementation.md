# 工单项目归属实施与验收说明

本次按已批准的两级归属设计实施。Trellis 任务：`11-04-ticket-project-ownership`。当前是代码交付与自动化验证完成，数据库升级、部署及真实业务验收尚未完成。

## 已实现

- 管理 → 项目归属：主项目、项目组/产品线新增、重命名、停用；默认初始化“灵启项目”“记忆科学项目”，实际产品线由管理员建立。维护权限沿用主账号/系统维护员，普通用户只能读取字典。
- 新治理 SQL 工单控制台和 Open API 必传 `projectGroupId`，服务端解析父项目和名称，验证启用状态。权限申请等其他类型不受新增必填影响。
- 工单列表、详情、变更台账展示两级归属；工单列表及台账支持服务端项目/组过滤；台账支持“未归属”。外部 API 在分页前应用条件，保留既有可见性与租户规则。
- 未合并台账允许申请人本人或同租户管理员纠正；服务端校验真实身份、台账资格、全部 SQL 明细的发布关联和旧归属值，事务内保存审计。只更新归属字段，不改执行 SQL/结果。
- 创建、自动转发布单和退回重提都走同组 ID 校验；源工单按 ID 升序加行锁，与纠正操作串行。缺失归属不能加入新发布单，同名不同 ID 也不能合并。
- 发布单与本轮审批冻结两级归属，出站读取审批快照；字典重命名不追写工单和旧审批轮次。历史无归属审批继续原链路，退回重提适用新规则。
- autoOps 接收四个归属字段，回查发布单核对、入库、纳入幂等指纹，并生成钉钉“项目选择”“项目组/产品线”表单值。历史空归属保持原哈希和表单字段。

## 数据与部署顺序

1. autoOps 数据库先执行 `docs/sql/20261104_project_ownership.sql`，新增四个归属列；随后编译部署 autoOps 新代码。该脚本不应重复执行。
2. OpenCDM 部署包含 `V202611040001__ticket_project_ownership` 的后端，通过项目既有升级流程执行迁移。检查升级历史成功、三张新表及工单/发布单字段和索引。
3. 部署本次 Web 资源。主账号/系统维护员在“管理 → 项目归属”配置实际组。新工单提交前，字典中至少需要一个父项目与组均启用的条目。
4. 钉钉 SQL 模板配置精确控件名称“项目选择”“项目组/产品线”，当前适配为 `DDSelectField`，选项与 OpenCDM 名称一致。不会自动修改钉钉模板。
5. 按复测文档在隔离测试库执行 PRE、PROD_DML 手动入台账、自动转发布单、退回纠正重提及外部创建路径。确认模板显示后再完成验收。

本轮没有修改实际业务 SQL、手工补历史归属或执行数据库迁移，也没有部署/重启 autoOps。当前运行中的服务不能据此视为已加载新代码。

## 接口

- 控制台：`POST /api/entry/ownership/list`、`/ownership/project/save`、`/ownership/group/save`。
- 纠正：`POST /api/entry/govledger/ownership`，请求 `{ticketId, projectGroupId, currentProjectGroupId}`；审计表 `dm_gov_ownership_audit`。
- 外部字典：`POST /api/open/dbchange/ownership/list`，沿用 AK/SK；字段与示例见 [Open API 参考](../reference/openapi-reference.cn.md#416-项目归属字典--post-apiopendbchangeownershiplist)。
- 工单与台账筛选：`projectId`、`projectGroupId`、`unassignedOnly`，最后一项不能和具体 ID 同传。
- autoOps 出站：`context.projectId/projectName/projectGroupId/projectGroupName`，ID 为十进制字符串，名称为本轮快照。

## 自动化验证

- 后端 console/init 编译通过。
- 13 个相关既有测试类共 265 个用例通过；覆盖新提交约束、归属纠正权限/冲突/审计、台账候选集、同组校验/锁顺序、Open API 隔离，以及既有预检路由、计划传播、退回重提和轮次重置。
- 受影响前端文件 ESLint 通过；完整 `cd package && NODE_OPTIONS=--max-old-space-size=3072 ./all_build.sh web` 构建通过。
- 新归属 i18n key 已核对中英文对应，后端三份资源一致。`check-i18n` 无暂存文件而空转，未以其退出码作为文案校验依据。
- autoOps 根包 `go test .` 通过，包括归属完整性、快照不匹配拒绝、真实表单对象构造、指纹变更及历史哈希兼容。
- 曾误运行 autoOps `go test ./...`，其中 `test/` 为真实服务集成用例：本地 49000 服务未启动，钉钉调用被 IP 白名单拒绝；全量结果失败，不能当作联调通过。

## 待验收与限制

- 本次没有真实 MySQL 升级、事务回滚/并发竞争验收。行锁顺序和事务边界有代码与 mock 测试证据，不能替代数据库运行验证。
- 当前没有可用的 `chrome:control-chrome` skill，按仓库 Chrome 规则未改用其他浏览器；页面交互、权限入口与视口布局尚未实际验收。可复用流程见 [project_ownership.md](../../tests/frontend/governance/project_ownership.md)。
- 真实钉钉模板控件类型、精确选项、审批单展示、外部先发起流程及服务间实际认证仍待联调。
- 不将代码/测试通过等同于业务验收，不把 Trellis 完成标记当作实现证据。任务保留待验收状态，不自动归档。

## 提交安排

工作区包含本轮开始前的大量未提交变更。本轮不会将它们整体提交，也不修改数据库凭证等本机配置。建议在获批后按以下批次只暂存本次归属新增文件及对应差异块：

1. `feat(governance): add project ownership and same-group release rules`：新迁移/DO/Mapper/表单/VO/归属服务与控制台接口；工单、台账、Open API、发布快照、桥接请求的本轮差异；对应现有测试。
2. `feat(ui): add project ownership configuration and ledger filters`：归属选择组件、管理页面、工单/台账/发布详情展示、路由/导航、文案本轮差异。
3. `docs(governance): document project ownership contracts and validation`：本说明、设计状态、接口文档、复测流程和 Trellis code-spec/任务记录。
4. autoOps 仓库 `feat(sql-bridge): carry project ownership into DingTalk forms`：`sqlBridge.go`、`sqlBridgeReleaseCreate.go`、`openCdmClient.go`、`dingWorkflow.go`、`sqlBridge_test.go` 本轮差异，新增增量 SQL 及接口文档本轮差异。

共享文件中此前的钉钉身份、临时链接、审批配置页等修改不属于本轮提交。autoOps 的部分桥接文件原本即未跟踪，正式提交前必须先核对其历史基线，不能盲目整文件纳入。提交前清单见 Trellis `commit-plan.md`，尚未提交或推送。


## 库映射归属改造

部署包含 `V202611080001__db_pair_project_ownership` 的后端并走既有数据库升级流程，新增 `dm_db_pair.project_id/project_group_id` 及索引；同时更新前端，无需更新插件。旧映射不自动猜归属，管理员在库映射列表中逐条编辑指定主项目，可选项目组/产品线。

服务列表及库映射的服务绑定接口、表单和新工单字段已移除。仅保留旧服务表及历史工单读取，避免破坏历史记录。主项目共用映射可供其下所有启用组使用；组专属映射仅供对应组选择。查询过滤与新提交校验共同生效，既有已受理工单不因管理员后续调整映射归属而重做新提交校验。工单原有项目组必填约束不变。
