# 离线升级包

| 文件 | 内容 | 适用 |
|---|---|---|
| `nebula-upgrade-20261214.tar.gz` | 后端 jar + 前端 dist + nginx.conf + 升级脚本 | 内网已有部署，替换代码即可 |

## 用法

```bash
cd <部署目录>
tar xzf nebula-upgrade-20261214.tar.gz
bash upgrade-intranet.sh --check     # 先看当前版本
bash upgrade-intranet.sh             # 升级（自动备份镜像 tag）
bash upgrade-intranet.sh --rollback  # 出问题回滚
```

## 本次包含的功能

- 调度表 8 列直导（主作业名 / 是否首节点 / 告警联系人 / 报表日期）
- 导入上限可配（默认 20 万行）、上传 100MB
- 按表对齐（全量同步）与月度批量导入（续跑 / 自动备份 / 保留 N 份）
- 单条异常记录写入 `POST /api/admin/errors/record`
- 工具接口 `GET /api/tools`、`POST /api/tools/call`（供 dd-bridge / Agent 调用）
- 作业批量列举/导出/删除：`/api/admin/jobs/{names,export,delete}`

## 说明

- 包内 jar 与 dist 与 CPU 架构无关，arm64 构建的包在 x86 服务器可直接用
- 升级只替换代码文件，不触碰图库数据、sqlite、`.env`
- 二进制放仓库会持续增大体积，后续版本建议改用 GitHub Release 附件（`gh release upload`）
