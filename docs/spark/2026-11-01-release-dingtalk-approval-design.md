# 生产发布单创建钉钉审批流程设计

日期：2026-11-01。状态：已确认的实现方案，尚未实施。

## 目标与边界

申请人在变更台账中选择一个或多个合格工单，填写变更说明并生成生产发布单。OpenCDM 创建本地发布单及审批工单，事务提交后调用 autoOps 的 POST /api/v1/sql-bridge/flows/create 创建钉钉审批实例。控制台创建、Open API 创建、退回后重提使用相同身份、风险和表单规则。沿用 releaseId → approvalId → flowId 的关系、External 审批通道守卫、审批轮次、出站重试与重发、skipOutbound=true 的语义。创建不自动 approve 或 execute。

依据：frontend/src/views/dbChange/ledger.vue、ProdReleaseServiceImpl、DingBridgeOutboundService、BridgeCreateRequest，以及 autoOps/docs/api-reference.cn.md、sqlBridgeReleaseCreate.go。

## 已确认的业务规则

1. OIDC access_token 中的 oauth_DingTalk_id 是钉钉审批 originatorUserId 所需的 userId。OpenCDM 自动保存到对应账号。
2. dingtalk_dept_ids 可能有多个值。按现有 DingDeptClaimParser 的解析顺序，跳过空值、根部门哨兵 -1 及不满足桥接数字格式的值，自动取第一个有效部门。申请人只填写变更说明；页面和 Open API 不接收部门选择值。此规则覆盖此前讨论的人工选择和 Open API 传 deptId 方案。
3. 每张源工单的缺失或无法解析的风险等级按 LOW 参与比较；发布单取本轮最终工单集合的最高级，全部缺失时也是 LOW。重提重新计算。映射为 LOW→低、MEDIUM→中、HIGH→高、CRITICAL→紧急；模板选项须与映射值一致。
4. 需要发起钉钉流程时，账号缺钉钉 userId 或有效部门，或变更说明为空，创建或重提前明确报错。skipOutbound=true 不受钉钉身份和变更说明必填约束；若提供说明仍保存。桥接创建失败不回滚已创建的本地发布单。

## 方案

### OIDC 身份同步

从同一次 OIDC code exchange 的 access_token 读取 oauth_DingTalk_id，并沿 UserData、首次建号服务端一次性 carry-through、已有账号回调登录路径传递。access_token 可能是非 JWT；解析失败不阻断登录，诊断不得记录 token 原文。不能用 sub、unionId 或 OpenCDM UID 猜测钉钉 userId。

新增 Flyway migration，为 dm_auth_user 增加可空的钉钉 userId 和首个有效部门 ID 字段，同步实体、mapper 和账号读取路径。部门字典和权限组逻辑保持原有职责。有效 claim 到达时同步；claim 缺失时不清空旧值。前端和 Open API 无权直接写身份字段。若有序部门列表的第一个有效值发生变化，后续新审批轮次使用新值；既有轮次使用本轮快照。

### 三条发布单入口

台账创建弹窗增加变更说明输入，保留标题和多选。控制台重提、Open API releases/create 及 releases/resubmit 同步支持变更说明。服务层统一校验说明及账号身份，以覆盖全部入口；变更说明非空且不超过桥接现有 2048 字符上限。Open API 的 creatorAccount 仍限定同租户；省略时使用 AK 所属账号，钉钉身份从解析后的申请人账号读取。重提使用发布单原申请人的身份，不能以代操作维护者或 AK 服务账号冒充申请人。重提的本轮说明由请求明确提供，不能静默沿用未知旧值。

### 本轮快照与桥接

创建或重提的业务事务中，将本轮变更说明、钉钉 userId 和部门 ID 保存到新审批工单的 ticketInfo；风险继续使用现有 ApprovalMO.riskLevel。业务服务根据最终源工单重新计算风险，缺失及不可解析的单项按 LOW。重提生成新审批工单、新快照和递增 round。同轮自动重试与人工重发均读取审批快照，避免用户身份后来变化导致同轮请求内容变化。

DingBridgeOutboundService.buildCreateRequest 仅对 DM_PROD_RELEASE 使用这些快照：summary 为申请人填写的变更说明；applicant.account 仍为 OpenCDM UID；新增 applicant.dingUserId、applicant.dingDeptId；context.riskLevel 为映射后的钉钉模板值。其他工单类型的既有请求行为不变。autoOps 的 /flows/create 对 RELEASE 使用传入 userId/deptId，继续核对租户、releaseId、releaseNo、APPROVING、approvalId 和 round；校验部门格式与模板风险选项，并将身份、部门、说明、风险纳入请求哈希。相同 releaseId 加 round 的重试内容须一致；创建结果未知时先对账，不更换业务编号盲目再建。autoOps 现有环境变量身份映射可作为旧请求过渡兼容，但不能覆盖新请求的显式身份。

### 结果和失败处理

本地创建接口成功只代表发布单已提交，不能展示为钉钉实例已创建。详情页沿用 DingBridgeOutboundPanel 的出站状态和 flowId 展示。桥接拒绝、超时或未知结果沿用现有告警、重试和人工重发能力；本地发布单不回滚。skipOutbound=true 只跳过钉钉流程创建，保留本地发布单及审批工单创建。日志和审计不得记录完整 access_token，桥接鉴权继续使用 X-Bridge-Auth。

## 交付与验收

先升级 autoOps 接口、校验和文档，验证对新字段的接收与旧请求兼容；再更新 OpenCDM 的迁移、OIDC 同步、三入口表单、审批快照、出站请求、前端文案和 Open API 文档。两侧联调前保持原有桥接开关约束。

验证应覆盖：OIDC 首次建号和已有账号登录；JWT 与非 JWT access_token、claim 缺失；单部门、多部门和 -1；三入口创建及重提；风险最高级和缺失按 LOW；申请人说明的同轮快照；creatorAccount 与代操作重提；skipOutbound；桥接成功、失败、重复请求、未知结果和同轮重试；创建后不自动 approve/execute。前端变更按仓库规则执行构建和浏览器流程复测。真实 IdP token 与钉钉模板需核对 claim、部门顺序和四个单选值。
