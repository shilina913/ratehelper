# 模拟银行接口

在项目根目录执行 `./start-mock.sh`。需要 Java 21，独立监听本机 9000 端口。按 Ctrl+C 停止。可用 `MOCK_BANK_PORT=9001 ./start-mock.sh` 更换端口。

配置台的 API 插件填入 `http://127.0.0.1:9000/quotes`，勾选启用，保留默认入参出参定义。选择日元和现钞卖出，点击「试调当前配置」，成功后点击「保存插件」。

示例请求为 `GET /quotes?baseCurrency=JPY&quoteCurrency=CNY&rateType=CASH_SELL`。返回价格为字符串 4.72，单位为 100，表示 100 日元等于 4.72 元人民币。支持 USD、EUR、JPY、HKD 兑 CNY，牌价类型支持 SPOT_BUY、SPOT_SELL、CASH_BUY、CASH_SELL。

报价样例来自原型，发布时间为每次请求时间。它们用于开发演练。修改 MockBank.java 中 PRICES 后重启，可以验证聊天是否读取新价格。

| 接口路径 | 返回行为 |
| --- | --- |
| /quotes | 正常报价 |
| /stale | 上期报价，保留服务启动时确定的上期时间 |
| /missing | 当前未挂牌 |
| /timeout | 延迟 35 秒，供插件超时测试 |
| /unavailable | HTTP 503 |
| /requests | 当前进程累计收到的报价请求数 |

异常测试时在配置台替换路径后试调。报价接口均检查三个必需参数名，改错币种字段映射会返回 HTTP 400。/requests 不计入报价请求数，重启服务后计数归零。每次报价请求的原始参数打印在启动终端。
