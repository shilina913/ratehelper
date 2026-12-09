# Proposal

## Why

当前 AgentScope 对话的银行地址来自启动环境变量，页面只控制启用状态。需要让用户在工作区配置接口及字段映射，使用相同配置试调和对话查询，满足 PRD 及用例 3、4。

## What Changes

- 配置并保存当前工作区的银行只读 API 插件名称、地址、超时、入参和出参定义及映射。
- 在配置台选择币种和牌价类型进行真实 HTTP 试调，展示请求、银行响应与校验结果。
- 对话查价读取当前工作区已保存配置，通过 AgentScope 工具调用统一执行器。
- 分别显示银行拒绝请求、响应校验失败和插件停用，错误时保持报价结果一致。

## Capabilities

### New Capabilities

- `workspace-api-plugins`：只读业务接口配置、映射、试调与会话执行。

### Modified Capabilities

## Impact

涉及 ConfigPanel、工作区插件持久化、BankQuoteTool 及聊天追踪。复用模型与 Skill 链路。已配置工作区优先读取页面保存的地址，兼容旧环境地址作为迁移后备来源。
