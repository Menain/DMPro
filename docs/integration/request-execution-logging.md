# 请求与 SQL 执行日志

更新并重启后端生效；分离部署时同时更新执行节点（sidecar）。无需更新插件或数据库表结构。

`/api/*` 请求记录 `[HttpRequest] start/end`，响应头 `X-Request-Id` 返回服务端生成的请求编号。认证失败和业务异常也使用这个编号。结束日志包含 HTTP 状态、业务异常标记和耗时；业务异常沿用原来的响应协议，即 HTTP 200 也可能有 `businessError=true`。

查询参数及已读取的 JSON 请求体仅输出允许的字段，包括主项目/项目组名称、是否涉及数据库变更、工单/发布单/执行任务 ID、分页和状态。其他字段显示 `[redacted]`，不打印请求头、签名、token、密码或完整 SQL。参数值移除换行并截断，超过限制的请求体只记录省略标记。普通 JSON 请求体在业务读取后可见；Open API 使用已有可重放请求体，在请求开始时即可记录。该日志用于排障，不是完整请求存档。

例如缺少 `involvesDatabaseChange` 时，可以按 `requestId` 找到：

```text
[HttpRequest] start requestId=..., method=GET, path=/api/open/dbchange/ledger/list, params={...}
[OpenApiAuth] requestId=..., mode=dingoa_hmac, accepted=true, ...
[LedgerQuery] requestId=..., stage=received, ...
[HttpRequest] exception requestId=..., params={...}, ... involvesDatabaseChange is required ...
[HttpRequest] end requestId=..., status=200, businessError=true, costMs=...
```

台账查询增加 `scope_resolved`、`projection`、`filtered`、`completed`（数量）或 `skipped`。认证拒绝记录原因码，不打印凭证。发布单创建记录来源工单 ID、发布单 ID、审批工单 ID；链接绑定只记录发布单和租户 ID，不输出 token。发布单状态机记录预期源状态、目标状态与数据库影响行数。事务内 `*_write`、`create_prepared` 日志表示写入尝试，事务最终可能回滚，不能单凭该行判断提交成功。

异步 SQL 执行使用 `jobId` 串联调度与执行节点，再用 `planId`、`attemptId`、`unitId`、revision 定位具体尝试和单元。记录领取调度、守卫拒绝、发送与确认、执行节点起止、单元开始/结果和尝试结束。高频运行进度不逐次新增 INFO 日志。异步链依靠这些业务 ID 关联，不假定 HTTP 的 MDC 能跨线程或节点传播。

正常心跳成功、定时会话清理检查，以及 `/api/entry/dmGlobalSettings` 的正常状态查询降为 DEBUG；该状态接口发生 HTTP 4xx/5xx、业务异常或耗时超过 1500ms 时，结束日志保留 WARN。心跳异常、节点离线、请求拒绝及 SQL 异常继续保留 WARN/ERROR。无需将全局日志级别改为 DEBUG。

WebSocket 通道（`/ws/channel`）在浏览器关闭页面、刷新、网络切换或前置代理空闲超时时，TCP 连接会直接断开，Tomcat 读到 EOF 后回调 `handleTransportError`。这类客户端主动断开属于正常生命周期（前端 `reconnecting-websocket` 会每 3 秒重连），记录为 WARN `TRANSPORT_CLOSED`（无堆栈），不再记 ERROR；其他传输异常仍保留 ERROR `TRANSPORT_ERROR` 并回写 `WS_RES_ERROR`。若 `TRANSPORT_CLOSED` 频繁且集中在固定间隔，通常是代理的空闲超时，可调整 nginx `proxy_read_timeout` / `proxy_send_timeout`。
