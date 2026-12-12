#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
Nebula 批量作业系统 —— MCP 服务（stdio）

把后端的只读工具包装成 MCP 协议，供支持 MCP 的 Agent / 客户端直接接入
（Claude Desktop、Cursor、DeepSeek Harness 等）。

依赖：仅标准库。

用法：
    NEBULA_TOOLS_URL=http://127.0.0.1:8080 python3 mcp_server.py
    # 需要鉴权时：NEBULA_ADMIN_TOKEN=xxx

客户端配置示例（MCP stdio）：
{
  "mcpServers": {
    "nebula-batch": {
      "command": "python3",
      "args": ["/path/to/mcp_server.py"],
      "env": { "NEBULA_TOOLS_URL": "http://12.244.196.91:8001" }
    }
  }
}
"""

import json
import os
import sys
import urllib.error
import urllib.request

BASE = os.environ.get('NEBULA_TOOLS_URL', 'http://127.0.0.1:8080').rstrip('/')
TOKEN = os.environ.get('NEBULA_ADMIN_TOKEN', '').strip()
PROTOCOL = '2024-11-05'
SERVER_INFO = {'name': 'nebula-batch-tools', 'version': '1.0.0'}

_cache = {'tools': None}


def _headers():
    h = {'Content-Type': 'application/json'}
    if TOKEN:
        h['X-Admin-Token'] = TOKEN
    return h


def _get(path):
    req = urllib.request.Request(BASE + path, headers=_headers(), method='GET')
    with urllib.request.urlopen(req, timeout=30) as resp:
        return json.loads(resp.read().decode('utf-8'))


def _post(path, payload):
    data = json.dumps(payload, ensure_ascii=False).encode('utf-8')
    req = urllib.request.Request(BASE + path, data=data, headers=_headers(), method='POST')
    with urllib.request.urlopen(req, timeout=180) as resp:
        return json.loads(resp.read().decode('utf-8'))


def mcp_tools():
    if _cache['tools'] is None:
        try:
            payload = _get('/api/tools')
            tools = []
            for t in payload.get('tools', []):
                fn = t.get('function', t)
                tools.append({
                    'name': fn.get('name'),
                    'description': fn.get('description', ''),
                    'inputSchema': fn.get('parameters') or {'type': 'object', 'properties': {}},
                })
            _cache['tools'] = tools
        except Exception as e:
            print('[mcp] 拉取工具清单失败: %s' % e, file=sys.stderr)
            _cache['tools'] = []
    return _cache['tools']


def call_tool(name, arguments):
    payload = {'name': name, 'arguments': arguments or {}}
    try:
        res = _post('/api/tools/call', payload)
    except urllib.error.HTTPError as e:
        body = e.read().decode('utf-8', 'replace')
        return {'content': [{'type': 'text', 'text': body}], 'isError': True}
    except Exception as e:
        return {'content': [{'type': 'text', 'text': '调用失败: %s' % e}], 'isError': True}

    if not res.get('ok', False):
        return {'content': [{'type': 'text', 'text': res.get('error', '未知错误')}], 'isError': True}
    return {
        'content': [{'type': 'text', 'text': json.dumps(res.get('result'), ensure_ascii=False)}],
        'isError': False,
    }


def handle(msg):
    method = msg.get('method')
    msg_id = msg.get('id')
    if msg_id is None:
        return None  # 通知，无需响应

    if method == 'initialize':
        return {'jsonrpc': '2.0', 'id': msg_id, 'result': {
            'protocolVersion': PROTOCOL,
            'capabilities': {'tools': {}},
            'serverInfo': SERVER_INFO,
        }}
    if method == 'ping':
        return {'jsonrpc': '2.0', 'id': msg_id, 'result': {}}
    if method == 'tools/list':
        return {'jsonrpc': '2.0', 'id': msg_id, 'result': {'tools': mcp_tools()}}
    if method == 'tools/call':
        params = msg.get('params') or {}
        return {'jsonrpc': '2.0', 'id': msg_id,
                'result': call_tool(params.get('name'), params.get('arguments'))}

    return {'jsonrpc': '2.0', 'id': msg_id,
            'error': {'code': -32601, 'message': 'Method not found: %s' % method}}


def main():
    for line in sys.stdin:
        line = line.strip()
        if not line:
            continue
        try:
            msg = json.loads(line)
        except json.JSONDecodeError:
            continue
        reply = handle(msg)
        if reply is not None:
            sys.stdout.write(json.dumps(reply, ensure_ascii=False) + '\n')
            sys.stdout.flush()


if __name__ == '__main__':
    main()
