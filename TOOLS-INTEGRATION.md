# 工具接入指南（给外部系统 / Agent 用）

本系统内置 7 个**只读**查询工具，可以接给你现有的项目或 Agent 调用。
不依赖 Java/Python 客户端，两种方式任选：

| 方式 | 适用 | 依赖 |
|---|---|---|
| **A. HTTP 工具接口** | 任何语言的服务、自研 Agent、工作流平台 | 无（普通 HTTP） |
| **B. MCP 服务** | 支持 Model Context Protocol 的客户端（Claude Desktop、Cursor、DSH 等） | Python 3（仅标准库） |

两者的工具清单和执行逻辑完全一致，都是调用后端同一套实现。

---

## 一、工具清单

| 工具 | 用途 | 必填参数 | 可选参数 |
|---|---|---|---|
| `search_jobs` | 按子系统/作业名检索作业 | — | `projectName` `jobName` `page` `pageSize` |
| `trace_job` | 查作业的上下游链路 | `jobName` `projectName` | `upstreamMaxLength` `downstreamMaxLength`（默认 3，最大 10） |
| `job_topology_summary` | 作业拓扑规模摘要（节点/边/类型统计） | `jobName` `projectName` | `upstreamMaxLength` `downstreamMaxLength` |
| `subsystem_summary` | 子系统概览（作业数、依赖边数） | `projectName` | — |
| `search_files` | 按文件名/分类检索文件 | — | `fileName` `fileCategory` `page` `pageSize` |
| `job_error_records` | 作业的历史异常处理记录 | `jobName` | — |
| `error_statistics` | 按子系统统计异常 Top N | — | `topN`（默认 5，最大 20） |

所有工具**只读**，不会修改图库。

---

## 二、方式 A：HTTP 工具接口

### 2.1 获取工具定义

```bash
curl -s http://<服务器>:8001/api/tools
```

返回 OpenAI `tools` 格式，可直接塞给模型的 `tools` 参数：

```json
{
  "tools": [
    {
      "type": "function",
      "function": {
        "name": "trace_job",
        "description": "查询指定作业的上下游链路，返回路径条数与路径列表。",
        "parameters": {
          "type": "object",
          "properties": {
            "jobName": { "type": "string", "description": "作业名，必须精确" },
            "projectName": { "type": "string", "description": "作业所属子系统，必须精确" },
            "upstreamMaxLength": { "type": "integer", "description": "上游最大深度，默认 3，最大 10" },
            "downstreamMaxLength": { "type": "integer", "description": "下游最大深度，默认 3，最大 10" }
          },
          "required": ["jobName", "projectName"]
        }
      }
    }
  ]
}
```

### 2.2 执行工具

```bash
curl -s -X POST http://<服务器>:8001/api/tools/call \
  -H 'Content-Type: application/json' \
  -d '{
    "name": "trace_job",
    "arguments": {"jobName": "ABSS00", "projectName": "ABSS",
                  "upstreamMaxLength": 2, "downstreamMaxLength": 2}
  }'
```

返回：

```json
{
  "ok": true,
  "tool": "trace_job",
  "result": { "targetJob": {...}, "upstreamPathCount": 1, "downstreamPathCount": 29, ... }
}
```

- `arguments` 也可以直接传 JSON 字符串（方便透传模型返回的 `tool_calls[].function.arguments`）
- 未知工具返回 **400**，执行失败返回 **502**，响应体都是 `{"ok": false, "error": "..."}`

### 2.3 在你的项目里跑通一轮（Python 示例）

```python
import json, requests
from openai import OpenAI

BASE = "http://12.244.196.91:8001"

# 1. 拿工具清单
tools = requests.get(f"{BASE}/api/tools").json()["tools"]

client = OpenAI(base_url="https://api.deepseek.com", api_key="sk-xxx")
messages = [{"role": "user", "content": "ABSS00 的下游有哪些作业？影响面大吗？"}]

resp = client.chat.completions.create(model="deepseek-chat", messages=messages, tools=tools)
msg = resp.choices[0].message

# 2. 模型要调工具 → 转发到工具接口
for call in msg.tool_calls or []:
    result = requests.post(f"{BASE}/api/tools/call", json={
        "name": call.function.name,
        "arguments": json.loads(call.function.arguments),
    }).json()
    messages.append({"role": "assistant", "tool_calls": [call.model_dump()]})
    messages.append({
        "role": "tool",
        "tool_call_id": call.id,
        "content": json.dumps(result["result"], ensure_ascii=False),
    })

# 3. 二次调用生成最终回答
final = client.chat.completions.create(model="deepseek-chat", messages=messages, tools=tools)
print(final.choices[0].message.content)
```

> 工具返回的 JSON 可能较大（拓扑、路径列表），送模型前建议按需裁剪。

### 2.4 JavaScript / Node 示例

```js
const BASE = 'http://12.244.196.91:8001';

const { tools } = await (await fetch(`${BASE}/api/tools`)).json();

// 模型返回 tool_calls 后：
const res = await fetch(`${BASE}/api/tools/call`, {
  method: 'POST',
  headers: { 'Content-Type': 'application/json' },
  body: JSON.stringify({ name: call.function.name, arguments: JSON.parse(call.function.arguments) }),
});
const { ok, result, error } = await res.json();
```

---

## 三、方式 B：MCP 服务

`tools/mcp_server.py` 是一个标准 MCP stdio 服务，内部转发到上面的 HTTP 接口。

### 3.1 启动方式

由 MCP 客户端拉起（不需要常驻）：

```json
{
  "mcpServers": {
    "nebula-batch": {
      "command": "python3",
      "args": ["/opt/nebula_graph_manager/tools/mcp_server.py"],
      "env": {
        "NEBULA_TOOLS_URL": "http://12.244.196.91:8001"
      }
    }
  }
}
```

环境变量：

| 变量 | 说明 | 默认 |
|---|---|---|
| `NEBULA_TOOLS_URL` | 后端地址（不带 `/api`） | `http://127.0.0.1:8080` |
| `NEBULA_ADMIN_TOKEN` | 可选，若前面加了 token 校验则填 | 空 |

### 3.2 支持的方法

| 方法 | 作用 |
|---|---|
| `initialize` | 返回协议版本与 serverInfo |
| `tools/list` | 返回 7 个工具的 name / description / inputSchema |
| `tools/call` | 执行工具，返回 `content: [{type:"text", text: "<JSON>"}]` |
| `ping` | 健康检查 |

### 3.3 本地自测（不用客户端）

```bash
printf '%s\n%s\n%s\n' \
 '{"jsonrpc":"2.0","id":1,"method":"initialize","params":{}}' \
 '{"jsonrpc":"2.0","id":2,"method":"tools/list"}' \
 '{"jsonrpc":"2.0","id":3,"method":"tools/call","params":{"name":"subsystem_summary","arguments":{"projectName":"ABSS"}}}' \
 | NEBULA_TOOLS_URL=http://127.0.0.1:8080 python3 tools/mcp_server.py
```

---

## 三·五、写入接口（不是工具，需 token）

除只读工具外，另有一个**单条写入**接口，供机器人把「异常处理记录」写回系统：

```http
POST /api/admin/errors/record?dryRun=true|false
X-Admin-Token: <ADMIN_TOKEN>

{"jobName":"ABSS00","errorTime":"2026-12-12 08:00","errorType":"ORA-01861","solution":"改 YYYYMMDD 后重跑"}
```

- `errorTime` 支持 `2026-12-12 08:00` / `2026-12-12` / `12-12 08:00` / `08:30`，统一归一化到**分钟**
- 同一作业同一分钟重复写入 = **覆盖**（`dryRun` 会返回 `overwrites: true`）
- 作业不存在会返回 400，避免错别字造出孤儿记录
- 该接口在 `/api/admin/**` 下，**必须带 token**，与只读工具不同

> 只读工具清单里**没有**写入工具，写入只能走这个需要 token 的接口。

## 四、安全与权限

- 工具接口**只读**，不会写图库、不会删数据
- 默认与主应用其他接口一样不做鉴权（内网部署），如果需要对公网/跨网段暴露，建议：
  - 在 nginx 层对 `/api/tools` 加白名单或 Basic Auth，或
  - 给接口加 `X-Admin-Token` 校验（需要改 `ToolController`，可作为下一步）
- 返回内容包含作业名、子系统名、异常记录，本身不含密钥

---

## 五、部署说明

工具接口是后端新增的 `ToolController`，**需要更新后端镜像**才会生效：

```bash
# 有构建环境
docker compose -f docker-compose.yml -f docker-compose.nebula.yml build backend
docker compose -f docker-compose.yml -f docker-compose.nebula.yml up -d backend

# 无构建环境：替换 jar 后重启并固化
docker cp nebula-backend-1.0.0.jar nb-backend:/app/app.jar
docker restart nb-backend
docker commit nb-backend nebula-backend:1.0.0
```

验证：

```bash
curl -s http://127.0.0.1:8080/api/tools | head -c 200
```

MCP 服务只是 Python 脚本，拷贝 `tools/mcp_server.py` 即可，无需部署。

---

## 六、常见问题

| 现象 | 原因 | 处理 |
|---|---|---|
| `404 /api/tools` | 后端还是旧镜像 | 更新后端镜像 |
| `ok:false 未知工具` | 工具名拼错 | 用 `/api/tools` 返回的 name |
| `trace_job` 返回 `作业不存在` | 作业名或子系统不精确 | 先用 `search_jobs` 搜一下 |
| MCP 客户端连不上 | 命令或路径不对 | 手动跑一次 `printf ... \| python3 mcp_server.py` 验证 |
| 工具结果太大 | 拓扑/路径过多 | 调小 `upstreamMaxLength` / `downstreamMaxLength` / `pageSize` |
