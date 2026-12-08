# Proposal

## Why

当前 Skills 的上传和回复前缀只在浏览器演练模式生效。AgentScope 后端对话需要在当前工作区加载选用的 Skill，并通过银行接口完成实际的挂牌价请求，以通过测试用例 2。

## What Changes

- 支持将 ZIP 安装到当前工作区，校验 SKILL.md 并显示名称和启用状态。
- 支持在对话输入区手动选用，后端按会话所属工作区加载 Skill，并在追踪中记录实际选用的 Skill。
- 柜面样例启用并选用时展示「柜面参考」。停用后恢复默认回复格式，两轮均使用银行接口的当次响应。

## Capabilities

### New Capabilities

- `workspace-skills`：工作区内的 Skill 安装、手动选用、停用及报价追踪。

### Modified Capabilities

## Impact

涉及 Vue 配置台与聊天输入区、Spring Boot 的 Skill 管理和聊天接口、AgentScope Java 的上下文与查价工具。用独立模拟银行验收。
