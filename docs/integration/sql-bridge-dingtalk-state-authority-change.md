# 钉钉终态与 OpenCDM 生产发布单同步契约

按 autoOps 的同名集成说明实施。审批阶段由钉钉事件驱动；审批通过不自动执行 SQL，执行由运维卡片点击驱动。本文只描述 OpenCDM，本次未修改 autoOps 源码或线上数据。

## 接口

沿用 `POST /api/open/dbchange/tickets/reject`、`tickets/cancel`，不新增 URL，不用 `releases/return` 替代撤销。发布单请求示例：

```json
{"ticketId": 100, "externalFlowId": "ding-instance-current", "externalRound": 3, "comment": "钉钉终态同步"}
```

`ticketId` 必须是 releases/detail 当前 `approvalId`。发布单 reject/cancel 必须携带外部流程标识及轮次；普通工单保留原有容错契约。流程已记录时必须一致，轮次必须等于当前审批轮次；流程标识为空的建单窗口允许按当前轮次首次回填。服务器从审批工单解析 releaseId，锁发布单后锁审批工单，在同一事务再次验证租户及双向绑定。

| 执行前状态 | reject | cancel |
| --- | --- | --- |
| APPROVING / WAIT_APPROVAL | REJECTED / REJECTED | CANCELLED / CANCELED |
| APPROVED / WAIT_CONFIRM | REJECTED / REJECTED | CANCELLED / CANCELED |
| APPROVED / WAIT_EXEC，尚未派发 | REJECTED / REJECTED | CANCELLED / CANCELED |

表中均先写发布单状态、后列审批工单状态。审批进度清理、发布单状态、语句/schema/执行段快照删除及审计共用事务；发布单未到目标终态则失败回滚。原始工单、SQL、预发执行结果保持，符合台账资格且无其他占用的来源再次可选。

仅当前审批/流程/轮次相同且两边均已到相同目标终态时，重复请求幂等返回成功，不重复写审批活动。不同终态、旧审批 ID、旧轮次均拒绝。错误使用明确业务 code/msg：`GOV_OPEN_RELEASE_BINDING_INVALID`、`GOV_OPEN_RELEASE_TERMINATION_INVALID`、`GOV_OPEN_COMMAND_FLOW_MISMATCH/ROUND_MISMATCH/FLOW_MISSING/ROUND_MISSING`。空国际化信息有包含错误码和参数的诊断回退，不返回空值或 `[null]`。

## 执行边界

终止和 execute 共用发布单→审批工单锁顺序。先终止则后续执行失败；先启动执行则终止失败。执行命令在同一事务确认并派发，核验当前 approvalId、租户、双向关联及携带的 externalFlowId/externalRound，旧轮次不能触发新轮次。已执行失败重试保留既有执行机制。

EXECUTING、DONE、PARTIAL_FAILED、REVISING、暂停状态不能靠审批终止释放来源。还查询持久化 `RELEASE_EXEC_STARTED` 事件及非 PENDING 快照执行状态，防止异常修订后回到 APPROVED 时误判为首次执行；执行历史使用锁定当前读。整单 return 同样拒绝已有执行历史的发布单。

所有页面移除发布单本地作废/撤销入口（**2026-12-05 起部分恢复，见下方修订**）；通用审批工单 cancel/close 禁止 DM_PROD_RELEASE。旧管理 `/govrelease/cancel` 仅保留主账号/维护员作废 RETURNED 单的能力，申请人不能调用。

> **2026-12-05 修订**：新增「审批流程由 DBMS 发起」的用户建单场景（`releases/create-with-approval`）后，平台侧重新提供撤销入口：控制台发布单详情页「撤销发布单」按钮与 `POST /api/open/dbchange/releases/cancel-with-approval` 使用同一套逻辑——创建人 / 主账号 / 维护者可在发布单 `APPROVING` / `APPROVED` 且**未开始执行**时撤销，本地终止的同时通知钉桥撤销钉钉流程。审批流程由桥接在外部发起时仍由桥接撤销，不走该入口。`/govrelease/cancel` 扩展为按状态分发：`RETURNED` 走既有作废逻辑，`APPROVING`/`APPROVED` 走上述撤销逻辑；执行开始后（`EXECUTING`/`PAUSED` 或存在执行历史）平台侧不再允许撤销。

## 部署与联调

本次更新 OpenCDM 后端与前端，无新增数据库迁移，无插件更新。autoOps 继续现有正式端点，发布单 reject/cancel 必须发送上面的流程/轮次字段。

**autoOps 配套待改：**当前 `sqlBridgeOutbox.go` 在 `classifySQLBridgeCommand` 返回 MANUAL 后，对发布单 reject/cancel 直接转 FAILED_MANUAL，提示旧接口仅接受 WAIT_APPROVAL。需要按本契约放开 WAIT_CONFIRM/WAIT_EXEC 的投递，先核验当前 release.approvalId、外部流程及轮次，再交给 OpenCDM 在事务中裁决未执行条件，不能只改错误文案。OpenCDM 单独发版无法让这段本地拦截发出请求。本次只读取该源码，没有修改 autoOps。

先在隔离测试环境分别验证三种未执行状态的拒绝和撤销：发布单与审批工单终态一致、台账来源可再次选择、原 SQL/预发结果保留。再测同轮重复、旧轮次、执行已开始及异常修订后迟到的钉钉终态，确认拒绝且来源占用保留。测试 execute 与 terminal 并发时只允许一方推进；行锁和回滚的最终行为仍需真实 MySQL 联调。

历史 `FAILED_MANUAL` 命令不会自动重放。本次不修改 commandId=3 等旧记录；需按 flow、round、releaseId、approvalId 逐项核对当前事实和日志，再选择定向对账。不要批量重置人工失败命令，不要盲目重放 execute。

浏览器操作流程见 tests/frontend/governance/release_return_resubmit.md；本地没有仓库要求的 chrome:control-chrome 时，浏览器及真实钉钉联调记为未执行，编译和 mock 用例不能替代数据库并发验收。
