# 代码执行逻辑审查记录

> 审查日期：2026-10-15；基线：32255e1c。按 tests/uat/README.md 的 E1–E9 做静态审查；不代表 UAT、真库或钉钉联调通过。

## 结论

- R-01 [P1，代码缺陷]：ReleasePlanHashUtils 用原始竖线连接字段、LF 连接行，未转义/长度编码；SQL 文本与相邻字段可重新分配而得到同一规范串，削弱冻结计划 drift gate。建议采用版本化无歧义编码并补碰撞测试。
- R-02 [P1，能力缺口]：ReleaseSegmentService 对生产 DML_BATCH 明确报 RELEASE_ROUTE_UNSUPPORTED；route override 改为单条 SQL 直发，不等价于分批。需实现生产 batch executor 或明确退回受控工单链。
- R-03 [P1，安全兼容风险]：ApprovalProviderServiceImpl 对缺失 flow/round 默认跳过绑定；govExternalCommandStrictFlow 默认 false，配置读取失败也回到宽松模式。生产准入需 bridge 必传、identity-empty/旧轮次/重复回调联调及 strict 灰度；否则明确限定 ID-only 流程并风险接受。
- R-04 [P1，验收阻断]：UAT README 声明证据待统一联调，C9 仍进行中；九域、MySQL/PostgreSQL 真库、迁移、钉钉不能由静态审查证明。历史测试基线不是本次执行结果。

## 九域执行逻辑审查

| 域 | 覆盖结论与必须补测的路径 |
|---|---|
| E1 数据源 | 未确认新增逻辑缺陷；测凭据轮换、异常日志、审计详情与历史记录不泄密。 |
| E2 查询/脱敏 | 早期局部检查；2026-10-16 更正：后续全仓追踪确认 downloadResult 可下载本人内部原始缓存，普通导出权限不能替代敏感原文权限，见 full-project-code-review-findings.md 的 F-43；原先“仅授权用户可达”的描述不能作为脱敏验收结论。其余出口也须按后续 F-35/F-41 等记录补测。 |
| E3 工单/审批 | R-03；验证状态守卫、旧轮次拒绝。恢复类型是风险分类，不代表真实回滚成功。 |
| E4 发布 | hash→plan→schema precheck→schema diff→dispatch；R-01/R-02。测漂移拒绝、失败终态、重试、重复回调、override 单次消费。 |
| E5 无锁变更 | 未确认额外缺陷；测 worker 中断/重连、checkpoint、部分成功不重放、终态回调、清理/回滚边界，覆盖 MySQL/PG。 |
| E6 诊断/会话 | 未确认额外缺陷；测双方言、kill 实例/租户绑定、权限拒绝、慢 SQL 外部凭据缺失行为。 |
| E7 钉钉桥接 | R-03/R-04；测超时、重复投递、重启重试、撤销竞态、密钥轮换和审批轮次绑定。 |
| E8 审计/权限 | 未确认额外缺陷；执行五角色拒绝矩阵、跨租户详情/导出拒绝、读侧脱敏和 retention 边界。 |
| E9 开放 API | R-03/R-04；按 event ID 契约验证端到端幂等，不能用重复状态被拒绝替代投递及审计副作用幂等验证。 |

## 限制与处置顺序

仅静态阅读代码、计划与关键调用链；未改业务代码，未运行 Gradle/npm 测试/构建，未连数据库、worker 或钉钉。“未确认缺陷”不等于全路径验证。先修 R-01 并加碰撞测试，明确 R-02 生产路线，完成 R-03 联调/strict 灰度，再执行九域 UAT 及矩阵硬门槛。
