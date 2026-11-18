# 治理工单创建页表单规格

页面：`frontend/src/views/ticket/components/GovTicketV2Create.vue`，路由 `/ticket_create`（标准工单模式 `views/ticket/ticket.vue` 不变；`?govV2=1` 或全局设置 `hideStandardTicketEntry=true` 时进入本页）。
后端入口：`/dbChangeV2/check`、`/dbChangeV2/submit`（FO `GovTicketV2SubmitFO`）。

## 表单行规格（自上而下，每项独占一行）

| 序 | 标签（i18n key） | 控件 | 必填 | 行下方说明文案（key） |
|---|---|---|---|---|
| 1 | 工单类型 `gov-ledger-ticket-type` | Radio：`预发变更` / `生产库 DML`，默认选中 **预发变更** | 是 | 随选中项切换：`gov-v2-type-pre-ddl-hint` / `gov-v2-type-prod-dml-hint` |
| 2 | 提交后处理方式 `gov-v2-approval-mode` | Radio：`直接创建审批流`(DIRECT) / `仅进入变更台账`(VIA_RELEASE)，**无默认选中** | 是（仅 PROD_DML 显示时） | 随选中项切换：`gov-v2-approval-mode-direct-desc` / `gov-v2-approval-mode-via-release-desc`；未选中时不显示 |
| 3 | 项目归属 `ownership-title` | `ProjectOwnershipSelect`（主项目 + 项目组/产品线，同一行依次排开） | 主项目与项目组都必填 | `dbPairOwnership.ticketHint` |
| 4 | SQL变更映射库 `gov-v2-mapped-db` | 多选 Select，选项来自 `dbChangeV2AvailablePairs`（即库映射列表内容） | 是 | `gov-v2-sql-groups-hint` |
| 5 | 工单标题 `gov-ledger-ticket-title` | 单行 Input（`maxlength=480`） | 是 | 无（提交时自动追加创建时间后缀，见下） |
| 6 | 需求描述 `xu-qiu-miao-shu` | 多行文本（`rows=4`，`maxlength=2048`，与后端描述长度上限一致） | 是 | 无 |

第 1、3、4、5、6 项恒定显示；第 2 项只在工单类型 = 生产库 DML 时出现。第 4 项选中若干映射后，页面下方按库分组各给一个 SQL 编辑器（`groups[].sqlContent`），预检结果仍就地显示在对应分组下方。页面最底部为「预检」`gov-v2-check` 与「提交」`gov-v2-submit` 两个按钮。

回滚 SQL 输入区本页已隐藏（多库并行提交时回滚材料需按库区分，本期不做）；`dbChangeV2/submit` 不再携带 `rollBackSql`，回滚材料与恢复类型全部由服务端按既有规则生成。工单详情页的重新提交弹窗仍保留回滚 SQL 输入位，隐藏范围只限创建页。

## 校验顺序（`validateForm`，短路返回）

1. 库映射列表加载中/未就绪 → 静默拒绝（不重复提示）
2. PROD_DML 未选处理方式 → `gov-v2-approval-mode-required`
3. 未选主项目 → `dbPairOwnership.projectRequired`
4. 未选项目组/产品线 → `ownership-required`
5. 未选映射库 → `gov-v2-pair-required`
6. 某库 SQL 为空 → `gov-v2-sql-required`
7. 工单标题为空 → `biao-ti-bu-neng-wei-kong`
8. 需求描述为空 → `xu-qiu-miao-shu-bu-neng-wei-kong`

「预检」与「提交」共用同一套校验；服务端仍独立重跑权威预检，前端校验只是入口收敛。

## 工单标题后缀

提交载荷 `ticketTitle = 用户输入（trim 后） + "-" + yyyyMMddHHmmss`，时间取本次表单内容首次点击提交的一刻并冻结（`titleSuffix`，任一处表单编辑都会重置）。这样同一次提交里指纹计算与实际请求体的标题一致，丢响应重试仍是同一 `submissionKey`，服务端幂等有效。`dm_approval.ticket_title` 为 `varchar(512)`，故输入框限 480 字符。原先的自动前缀标题（`服务工单-时间` / key `gov-v2-title-prefix`）已取消，标题改由申请人自填。

## 提交后处理方式的真实语义

`approvalMode` 由后端 `GovTicketV2ServiceImpl.resolveApprovalMode` 处理：PROD_DML + DIRECT 预检通过后建单工单生产发布单并发起钉钉审批；PROD_DML + VIA_RELEASE 只进变更台账待发布池（`WAIT_RELEASE`，无审批流、无单独执行入口）；PRE_DDL + VIA_RELEASE 直接 400，因此该行只在 PROD_DML 下出现且 `approvalMode` 只在 PROD_DML 时随请求发送。空/非法值服务端缺省回落 DIRECT——前端已不允许空值提交，不给后端兜底机会。

## 验收要点（浏览器）

1. 第 1 行默认「预发变更」，说明小字随两个选项切换；切到「生产库 DML」才出现第 2 行，且两个选项都没有预选。
2. 第 2 行不选就点预检/提交：提示「请选择提交后处理方式」，网络面板无 `dbChangeV2/check`、`dbChangeV2/submit`。
3. 第 2 行两个选项的说明文案逐字对应上表 key。
4. 六项全部按序独占一行，说明小字紧贴其上行控件下方；页面只有一个滚动区（编辑器分组不再自带滚动）。
5. 提交后工单详情页标题 = 输入内容 + `-14位时间`；请求体无 `rollBackSql`。
6. 切回「预发变更」，第 2 行消失且不再出现在请求体中。

## 变更记录

- 2026-11-15：创建页由「左侧工具栏 + 右侧信息栏」双列布局改为单列六行表单（顺序与文案按上表）；工单类型改为带标签的独立行并补两态说明；「提交后处理方式」取消默认选中并改为必选，标签/选项/说明文案改为「提交后处理方式」「直接创建审批流」及新的说明措辞；「映射库」行改名「SQL变更映射库」；工单标题改为自填 + 时间后缀（取消自动前缀）；需求描述改为两态皆必填；隐藏回滚 SQL 输入区。清理 key：`gov-v2-title-prefix`、`gov-v2-change-description`、`gov-v2-prod-dml-release-hint`、`gov-v2-prod-dml-description-required`；新增 key：`gov-v2-type-pre-ddl-hint`、`gov-v2-type-prod-dml-hint`、`gov-v2-sql-groups-hint`、`gov-v2-approval-mode-required`。
