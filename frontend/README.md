# 银行汇率助手前端

Vue 3、TypeScript 和 Vite。默认使用浏览器内的演练数据，工作区、会话、配置和运行记录保存在当前浏览器。模型测试 Key 只用于演练，不保存其值。

## 本地启动

需要支持 Vite 7 的 Node.js 版本。本项目验证时使用 Node.js 24 和 pnpm 11。

```sh
cd frontend
pnpm install
pnpm dev
```

打开 http://localhost:5173。运行 `pnpm build` 进行类型检查并生成 `dist/`，运行 `pnpm preview` 本地预览构建结果。

## Spring Boot 接入

在 `.env.local` 中设置 `VITE_QUOTE_MODE=api` 并重新启动开发服务或重新构建。开发时 Vite 将 `/api` 转给 `http://localhost:8080`。部署时可由 Spring Boot 在同一来源下提供前端静态文件和 API。

当前接入点是以下只读报价接口。后续 AgentScope Java 可接手聊天理解、模型调用与运行追踪，本项目的会话编排目前在浏览器内演练。

```http
GET /api/quotes?baseCurrency=JPY&quoteCurrency=CNY&rateType=CASH_SELL
```

```json
{
  "status": "ok",
  "baseCurrency": "JPY",
  "quoteCurrency": "CNY",
  "rateType": "CASH_SELL",
  "price": "4.72",
  "unit": 100,
  "publishedAt": "2026-12-08T02:00:00Z",
  "source": "教学银行挂牌价服务"
}
```

`rateType` 可为 `SPOT_BUY`、`SPOT_SELL`、`CASH_BUY` 或 `CASH_SELL`。上期报价保留原发布时间并返回 `stale`。未挂牌返回 `{"status":"missing"}`。超时可返回 `{"status":"timeout"}`，其他非成功 HTTP 响应会提示查询失败。

## 工作区使用

启动 Spring Boot 后，在配置台的 Workspace 页签输入名称新建工作区，或选择后端根目录下的已有目录。选择本机目录后，保存指令会写入 Agent.md。每轮对话会重新加载磁盘内容。遇到外部修改冲突时，先复制草稿，再点击「重新读取」。

演练模式识别单独一行的「回复前缀：柜面参考」。输入「查看 Agent.md」或「查看 docs/说明.md」可按相对路径读取当前目录的文本。运行追踪展示本轮指令及引用路径。任意自然语言指令的模型执行留待模型接入。

内置工作区和手动导入的目录快照只在浏览器中编辑，快照需要重新导入才能更新。各目录的会话、配置与追踪保存在当前浏览器来源中。通过原工作区列表项回看历史。

## 通过 AgentScope 发送对话

设置后端 `RATEHELPER_MODEL_ENABLED=true` 并完成模型配置后，以 `VITE_CHAT_MODE=agentscope pnpm dev` 启动前端。发送消息会调用 `POST /api/chat`，由 Spring Boot 加载工作区指令并经 AgentScope Java 请求模型。默认仍可启动本地演练。

在 AgentScope 模式下，通过配置台的 Skills 页上传样例 ZIP，再在输入区手动指定。查价须在后端配置 `RATEHELPER_BANK_QUOTE_URL` 并启用当前工作区的银行插件。

配置台的模型页支持默认和备用两个配置。测试连接成功后保存，再点「设为当前模型」。运行追踪会显示实际使用的模型名称和槽位。本地演练继续提供模拟连接，AgentScope 模式则调用已开启的后端模型服务。

API 插件页现在支持在 AgentScope 模式编辑真实接口和字段定义。先填写地址，保留或调整输入输出 JSON，选择日元、现钞卖出进行试调。试调成功后保存，再在聊天中查询。错误映射可在试调或运行追踪中查看银行返回和缺失字段。停用后须点保存才能作用于下一轮。原本地演练表单继续使用模拟数据。
