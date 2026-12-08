# Proposal

## Why

当前演练页只保存资料文件名，无法用资料内容回答问题。需要通过用例 1 确认切换目录后，指令、会话、配置及报价均限定在当前工作区。

## What Changes

- 通过 Spring Boot 新建工作区并生成默认 Agent.md，支持编辑保存、打开已有目录及每轮重读指令，装入指令与支持的文本资料，追踪展示本轮来源。
- 独立保存各目录的会话与配置，阻止跨区取价和未启用插件的调用。
- 切回时直接回看历史，使用模拟银行收到的请求数验收。

## Capabilities

### New Capabilities

- `workspace-isolation`：目录上下文、配置与会话隔离及只读历史回看。

### Modified Capabilities

## Impact

涉及 Vue 目录选择、会话状态、运行追踪和报价调用入口。沿用本地演练模式，通过测试替身核验 HTTP 请求。
