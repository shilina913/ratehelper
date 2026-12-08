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
