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
