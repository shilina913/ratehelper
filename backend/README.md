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
