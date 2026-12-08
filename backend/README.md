# 银行汇率助手后端脚手架

使用 Java 21、Spring Boot 3.5.16、AgentScope Java Core 2.0.4 和 Maven。模型服务、银行插件和对话接口可在方案确定后接入。当前启动无需模型 API Key。

从项目根目录启动后端。

```sh
mvn -f backend/pom.xml spring-boot:run
```

默认监听 `127.0.0.1:8080`。启动成功时，日志会显示 `Started RateHelperApplication`。

构建并运行可执行 JAR。

```sh
mvn -f backend/pom.xml package
java -jar backend/target/ratehelper-backend-0.1.0-SNAPSHOT.jar
```

服务配置在 `src/main/resources/application.yml`，Java 启动类在 `src/main/java/com/ratehelper/RateHelperApplication.java`。

## 本机工作区

默认根目录为 `~/RateHelper/workspaces`。可在启动前用 `RATEHELPER_WORKSPACE_ROOT` 指定专用资料目录。启动时自动创建根目录。将已有工作区放到根目录下，或使用配置台新建。每个工作区根部须有 UTF-8 编码的 Agent.md。

目录接口要求请求头 `X-RateHelper: workspace`。GET /api/workspaces 列出目录，POST 创建，PUT 对比上次读取的指令后原子替换 Agent.md。GET /api/workspaces/context?path=目录名 返回当前指令和 Markdown、TXT 资料。仅在本机单用户环境使用，工作区内的文本会传给本机浏览器。每个文本最大 64 KB，资料总量最大 512 KB，最多 500 个文件。隐藏目录、符号链接、独立子工作区中的资料会跳过。

## AgentScope 对话

后端模型调用默认关闭。要开启，请设置 `RATEHELPER_MODEL_ENABLED=true` 及后端环境变量 `RATEHELPER_MODEL_BASE_URL`（OpenAI 兼容服务的 API 基址，通常以 `/v1` 结尾）、`RATEHELPER_MODEL_NAME` 和 `RATEHELPER_MODEL_API_KEY`，然后启动 Spring Boot。密钥只由后端读取。前端以 `VITE_CHAT_MODE=agentscope` 启动后，发送消息调用 `POST /api/chat`。

后端为浏览器 HTTP 会话绑定工作区与对话 ID，并在内存里保存 AgentScope 会话上下文。每轮从磁盘重读当前本机目录的 Agent.md。用「查看 docs/说明.md」可以把指定文本交给模型。浏览器快照模式会发送当前快照的指令。服务重启或 HTTP 会话过期后，模型对话上下文从新一轮开始，浏览器仍保留已显示的历史。

AgentScope 对话需要支持工具调用的模型。设置 `RATEHELPER_BANK_QUOTE_URL` 为银行挂牌价 HTTP 接口（完整路径，查询参数由服务端拼接），并在当前工作区启用银行插件。接口使用 [挂牌价响应契约](../frontend/README.md#spring-boot-接入)。汇率演练工作区默认启用，其他工作区默认停用。计划模式在本地演练链路中提供。

AgentScope 模式下通过配置台上传 Skill ZIP，选择后发送消息。每个工作区有一个安装槽位，登记保存在工作区根目录的 `.ratehelper` 子目录下。手动停用清除选择，历史追踪仍保留使用记录。
