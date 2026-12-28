# 外部 API Key 申请指南（可直接交给 Agent 获取）

本项目所需的 4 组外部数据源均提供**免费开发者额度**。申请完成后，本地开发请写入 `backend-worker/.dev.vars`（已被 `.gitignore` 忽略，**严禁提交进 Git**），生产环境通过 `npx wrangler secret put <KEY_NAME>` 配置。

| 变量名 | 平台入口 | 用途 | 备注 |
| :--- | :--- | :--- | :--- |
| `FUELCHECK_CLIENT_ID`<br>`FUELCHECK_CLIENT_SECRET` | https://api.nsw.gov.au/ | NSW FuelPriceCheck API v2 实时油站与油价 | 创建 App 并订阅 **Fuel** 产品 |
| `TFNSW_API_KEY` | https://opendata.transport.nsw.gov.au/ | TfNSW Live Traffic Hazards 实时路况 | 右上角头像 -> **API Tokens** -> Create |
| `OCM_API_KEY` | https://openchargemap.org/site/profile/applications | Open Charge Map v3 澳洲公共充电桩数据 | My Profile -> My Apps -> Register Application |
| `ROUTING_PROVIDER`<br>`ROUTING_API_KEY` | https://developer.tomtom.com/ (`TOMTOM`) 或<br>https://console.cloud.google.com/apis/library/routes.googleapis.com (`GOOGLE`) | 基础路线与候选站含路况绕路耗时计算 | TomTom 免信用卡每日 2,500 次免费；未填时默认使用 `MOCK` |

## `.dev.vars` 配置模板

```ini
TFNSW_API_KEY=your_tfnsw_opendata_token
FUELCHECK_CLIENT_ID=your_api_nsw_client_id
FUELCHECK_CLIENT_SECRET=your_api_nsw_client_secret
OCM_API_KEY=your_openchargemap_api_key
ROUTING_PROVIDER=TOMTOM
ROUTING_API_KEY=your_tomtom_or_google_routes_key
```
