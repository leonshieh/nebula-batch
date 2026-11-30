# 导入样例文件

三份 CSV 可以直接在 **<http://localhost:8083/backend> → 数据导入 / 异常记录** 里上传。

编码是 **UTF-8 带 BOM**（Excel 双击不乱码），导入程序会自动处理 BOM；
如果你用 Excel 自己另存为 CSV（GBK），同样支持。

## 导入顺序（重要）

| 顺序 | 文件 | 上传到 | 作用 |
|---|---|---|---|
| 1 | `01-作业与链路.csv` | 数据导入 → 作业与链路 | 新建 5 个作业（**带中文名**）、2 个工程、4 条依赖 |
| 2 | `02-链路关系.csv` | 数据导入 → 链路关系 | 给已存在的作业补 1 条内部边 + 1 条跨系统边 |
| 3 | `04-文件与边.csv` | 数据导入 → 文件与边 | 6 个文件节点（带中文名）+ 6 条输入/输出边 |
| 4 | `03-异常记录.csv` | 异常记录 | 6 条处置记录，双写图库 + sqlite |

**顺序**：01 → 02 → 04 → 03。
02/04 都只连接已存在的作业，顺序反了会提示「上游作业不存在」；
04 要放在 03 之前或之后都行，但它建的文件边会影响 03 之后的拓扑图展示。

## 每个文件的内容

### 01-作业与链路.csv

```
job_A_demo_load_ORDER_9001   订单日装载（装载，无上游）
        └─> job_A_demo_proc_ORDER_9002   （加工）
                 ├─> job_A_demo_exp_ORDER_9003   （导出）
                 └─> job_A_demo_qc_ORDER_9004    （质检，同时依赖 9002 和 9003）

job_B_demo_load_SETTLE_9001   （B 系统装载，由 02 文件挂上跨系统依赖）
```

预期结果：`5` 个作业、`2` 个工程、`4` 条依赖边，`0` 条问题。

### 02-链路关系.csv

```
job_A_demo_load_ORDER_9001 -> job_A_demo_exp_ORDER_9003   INTERNAL   （直连，跳过加工）
job_A_demo_exp_ORDER_9003  -> job_B_demo_load_SETTLE_9001 EXTERNAL   （跨系统传文件）
```

预期结果：`2` 条边，其中 `1` 条跨系统。

### 04-文件与边.csv

给示例作业挂上输入/输出文件，其中 `ORDER_EXP_20261128.dat` 与 `SETTLE_RECV_20261128.dat`
正好对应 02 里那条 EXTERNAL 边，导入后拓扑图会出现**红色跨系统文件链路**。

预期结果：6 个文件节点、3 条 `INPUT_FILE`、3 条 `OUTPUT_FILE`。

### 03-异常记录.csv

6 条记录，覆盖 5 个作业、4 种报错类型（上游文件未到达 / 脚本执行失败 / 内存溢出 / 参数文件格式错误 / 依赖作业失败 / 数据格式异常）。

预期结果：图库 `6` 条、sqlite `6` 条，异常统计总数 +6。

## 导入后能看什么

- **作业检索**：作业名称填 `demo_ORDER` 或 `demo_SETTLE`，能看到这 5 个作业
- **链路溯源**：子系统 `ENGINEER_A` + `job_A_demo_qc_ORDER_9004`，深度 3 → 4 个节点 5 条边，
  目标作业带 ⚠ 标记，下方「历史异常处置」能看到两条处置方案
- **异常统计**：多出 ENGINEER_A / ENGINEER_B 各几条记录

![导入后的链路](../.shots/sample-trace.png)

## 关于跨系统边的一点说明

`02` 里的跨系统边是**作业级**的：`DEPENDS_ON_JOB` 边上记了 `upstream_file_name` / `received_file_name`，
所以在拓扑图里会多一条依赖箭头。但图上那条**红色虚线（文件传递）**需要 `file` 节点存在——
生产数据是 `batch-job/scripts/import_mock_data.py` 从 `files.csv` 一起建的，
本样例只建了作业，因此不会出现红色文件链路，链路数据本身是完整的。

要补文件节点：在 **节点路径维护 → 节点管理** 里新增 `file` 类型节点，再在「路径管理」里加
`OUTPUT_FILE`（作业→文件）和 `INPUT_FILE`（文件→作业）两条边即可。

## 改成你自己的数据

- 列名必须用中文表头（也认 `job_name` / `project_name` 这类英文别名）
- `中文名称` 是可选列，填了会写进 `job_name_cn`，拓扑图悬浮时展示；不填不影响导入
- `依赖作业` 一列空格分隔多个上游
- 作业名 ≤ 255 字符（直接作 VID）
- 单次最多 5000 行、20MB；超了拆文件

## 清理示例数据

> 试导过、或以后导错了想撤回，按下面三步删干净（作业删掉会级联删依赖边）。

```bash
cd ~/dsh/nebula-deploy
TOKEN=$(grep '^ADMIN_TOKEN=' .env | cut -d= -f2)

# 1) 删 5 个示例作业（依赖边会级联删除）
for j in job_A_demo_load_ORDER_9001 job_A_demo_proc_ORDER_9002 \
         job_A_demo_exp_ORDER_9003 job_A_demo_qc_ORDER_9004 \
         job_B_demo_load_SETTLE_9001; do
  curl -s -X DELETE -H "X-Admin-Token: $TOKEN" \
    "http://localhost:8080/api/maintenance/nodes/job/$j" > /dev/null && echo "deleted $j"
done

# 1.5) 删 6 个示例文件节点
for f in job_A_demo_load_ORDER_9001_output_9101.csv job_A_demo_proc_ORDER_9002_input_9102.csv \
         job_A_demo_proc_ORDER_9002_output_9103.csv job_A_demo_qc_ORDER_9004_input_9104.csv \
         ORDER_EXP_20261128.dat SETTLE_RECV_20261128.dat; do
  curl -s -X DELETE -H "X-Admin-Token: $TOKEN" \
    "http://localhost:8080/api/maintenance/nodes/file/$f" > /dev/null && echo "deleted $f"
done

# 2) 删 6 条示例异常记录（图库；首次会拉 nebula-console 镜像）
docker run --rm --network nebula-batch-job_nebula-net vesoft/nebula-console:v3.6.0 \
  -addr graphd -port 9669 -u root -p nebula -e 'USE batch_job_space;
    DELETE VERTEX "job_A_demo_load_ORDER_9001#2026-11-25 02:10:00";
    DELETE VERTEX "job_A_demo_proc_ORDER_9002#2026-11-26 03:40:00";
    DELETE VERTEX "job_A_demo_exp_ORDER_9003#2026-11-27 09:15:00";
    DELETE VERTEX "job_A_demo_exp_ORDER_9003#2026-11-28 09:20:00";
    DELETE VERTEX "job_A_demo_qc_ORDER_9004#2026-11-29 10:00:00";
    DELETE VERTEX "job_B_demo_load_SETTLE_9001#2026-11-29 11:30:00";'

# 3) 删 sqlite 里的同 6 条
python3 - <<'PY'
import sqlite3
c = sqlite3.connect('batch-job/data/job_error.sqlite')
print('deleted', c.execute(
    "delete from job_error where job_name like 'job_%_demo_%'").rowcount)
c.commit()
PY
```

## 已验证

这三个文件在本机环境完整跑过一遍：

- `01` → 5 作业 / 5 归属边 / 4 依赖边，0 问题
- `02` → 2 边（1 条 EXTERNAL），0 问题
- `03` → 图库 6 + sqlite 6，异常统计 48 → 54
- 链路溯源从 `job_A_demo_qc_ORDER_9004` 上溯得到 3 条路径，处置记录命中 5 条
- 清理脚本执行后回到 1000 作业 / 48 条记录，图库与 sqlite 一致

当前环境已清理干净，三个文件可以随时重新导入。
