"""
生成作业关系调度的mock数据
- 生成4个工程内部作业关系调度文件，每个1000条数据
- 生成1个工程间作业关系调度文件，1000条数据（包含源文件/目标文件信息）
- 生成工程mock表（子系统名称就是工程名称）
- 生成文件节点和文件-作业关系边
- 使用标准csv库避免pandas性能问题

关键改进：
1. 链路结构完整：每个作业有1-3个上游依赖，形成多层级链路
2. 跨工程依赖引用真实存在的作业名称
3. 每个作业支持多个上游依赖（空格分隔）
4. 跨系统作业通过文件传递，包含源文件和目标文件信息
"""

import os
import random
import csv
from datetime import datetime, timedelta

OUTPUT_DIR = 'data'
ENGINEERS = ['ENGINEER_A', 'ENGINEER_B', 'ENGINEER_C', 'ENGINEER_D']
ENGINEER_JOBS_COUNT = 1000
CROSS_ENGINEER_JOBS_COUNT = 1000

JOB_TYPES = ['cd', 'exp', 'proc', 'load', 'transform']

BUSINESS_DOMAINS = [
    'IFM_AA', 'IFM_AE', 'IFM_P02', 'IFM_P03', 'IFM_P05',
    'PRF_ACCT', 'PRF_ACD', 'PRF_ALL', 'PRF_APPL', 'PRF_APPT',
    'PRF_BDHA', 'PRF_BDH', 'PRF_C1', 'PRF_CCBS', 'PRF_CMNTY',
    'PRF_CMPGN', 'PRF_CONF', 'PRF_COPR', 'PRF_CS', 'PRF_CUST',
    'PRF_CUS', 'PRF_DBOC', 'PRF_DCCS', 'PRF_DCCY', 'PRF_DESK'
]

APPLICATION_SYSTEMS = ['应用系统A', '应用系统B', '应用系统C', '应用系统D']

FILE_CATEGORIES = ['配置文件', '数据文件', '日志文件', '参数文件', '映射文件', '临时文件', '校验文件', '报告文件']

FILE_DESCRIPTIONS = {
    'input': ['上游系统推送的源数据文件', '批量作业输入参数配置', '外部系统传输的业务数据', 'ETL抽取的原始数据', '接口接收的对账数据', '系统间交换的配置信息'],
    'output': ['批量作业处理结果输出', '加工后的业务数据文件', '作业执行日志输出', '对账结果文件', '数据质量校验报告', '汇总统计结果文件']
}

SCRIPT_TYPES = ['shell', 'python', 'perl', 'bat']


def generate_job_name(engineer, job_type, domain, index):
    eng_suffix = engineer.split('_')[-1]
    return f"job_{eng_suffix}_{job_type}_{domain}_{index}"


def generate_internal_engineering_jobs(engineer, count):
    """生成工程内部作业关系，确保链路完整
    
    策略：
    1. 先生成基础作业（无依赖），约20%
    2. 后续作业从已有作业中选择1-3个作为上游
    3. 每个作业记录所有上游依赖（用空格分隔）
    """
    jobs = []
    all_job_names = []
    
    base_jobs_count = max(50, count // 5)
    
    for i in range(1, base_jobs_count + 1):
        job_name = generate_job_name(engineer, 'exp', random.choice(BUSINESS_DOMAINS), i)
        all_job_names.append(job_name)
        
        script_name = f"{job_name}.{random.choice(SCRIPT_TYPES)}"
        
        jobs.append([i, engineer, job_name, script_name, ''])
    
    for i in range(base_jobs_count + 1, count + 1):
        job_type = random.choice(JOB_TYPES)
        domain = random.choice(BUSINESS_DOMAINS)
        job_name = generate_job_name(engineer, job_type, domain, i)
        
        script_name = f"{job_name}.{random.choice(SCRIPT_TYPES)}"
        
        upstream_count = random.randint(1, min(3, len(all_job_names)))
        upstream_jobs = random.sample(all_job_names, upstream_count)
        upstream_job_str = ' '.join(upstream_jobs)
        
        jobs.append([i, engineer, job_name, script_name, upstream_job_str])
        all_job_names.append(job_name)
    
    return jobs, all_job_names


def generate_cross_engineering_jobs(engineers, all_jobs_by_engineer, count):
    """生成工程间文件传递关系
    
    跨系统作业通过文件传递，cross_jobs仅记录源文件和目标文件信息。
    作业与文件的关联关系由files.csv定义。
    
    返回:
        cross_jobs: 跨系统文件传递记录（不含作业名称）
        cross_files: 跨系统文件列表，需加入files.csv
    """
    cross_jobs = []
    cross_files = []
    step_index = 1
    
    for i in range(count):
        upstream_engineer = random.choice(engineers)
        downstream_engineer = random.choice([e for e in engineers if e != upstream_engineer])
        
        upstream_job = random.choice(all_jobs_by_engineer[upstream_engineer])
        downstream_job = random.choice(all_jobs_by_engineer[downstream_engineer])
        
        file_ext = random.choice(['csv', 'txt', 'dat', 'xml'])
        file_seq = random.randint(1000, 9999)
        source_file = f"{upstream_job}_output_{file_seq}.{file_ext}"
        # 目标文件名：源系统输出文件被目标系统接收后，文件名可能不同
        # 模拟场景：源文件下发后，目标系统以不同序号接收
        recv_seq = random.randint(1000, 9999)
        received_file = f"{downstream_job}_input_{recv_seq}.{file_ext}"
        
        # cross_jobs仅保留文件信息，不含作业名称
        cross_jobs.append([step_index, upstream_engineer, downstream_engineer, source_file, received_file])
        
        # 源文件属于源系统，作为源作业的输出文件
        cross_files.append([source_file, upstream_engineer, 'output', upstream_job, '数据文件', '跨系统下发数据文件'])
        # 目标文件属于目标系统，作为目标作业的输入文件
        cross_files.append([received_file, downstream_engineer, 'input', downstream_job, '数据文件', '跨系统接收数据文件'])
        
        step_index += 1
    
    return cross_jobs, cross_files


def generate_projects(engineers):
    projects = []
    for i, engineer in enumerate(engineers):
        project_name = engineer
        application_system = APPLICATION_SYSTEMS[i]
        projects.append([project_name, application_system])
    return projects


def generate_file_name_for_job(job_name, project_name, file_index):
    job_suffix = job_name.split('_')[-1] if '_' in job_name else '1'
    file_types = ['csv', 'txt', 'dat', 'xml']
    file_type = random.choice(file_types)
    return f"data_{job_suffix}_{file_index}.{file_type}"


def generate_files_and_edges(engineers, all_jobs_by_engineer):
    """生成文件节点和文件-作业关系边，使用真实作业名称"""
    files = []
    file_index = 1
    
    for engineer in engineers:
        for job_name in all_jobs_by_engineer[engineer]:
            num_files = random.randint(1, 3)
            for f_idx in range(num_files):
                file_name = generate_file_name_for_job(job_name, engineer, file_index)
                direction = 'input' if random.random() < 0.5 else 'output'
                file_category = random.choice(FILE_CATEGORIES)
                description = random.choice(FILE_DESCRIPTIONS[direction])
                files.append([file_name, engineer, direction, job_name, file_category, description])
                file_index += 1
    
    return files


def write_csv_file(file_path, headers, data):
    os.makedirs(os.path.dirname(file_path), exist_ok=True)
    with open(file_path, 'w', newline='', encoding='utf-8') as f:
        writer = csv.writer(f)
        writer.writerow(headers)
        writer.writerows(data)
    print(f"生成文件: {file_path}, 数据量: {len(data)}")


def main():
    all_jobs_by_engineer = {}
    
    for engineer in ENGINEERS:
        data, job_names = generate_internal_engineering_jobs(engineer, ENGINEER_JOBS_COUNT)
        all_jobs_by_engineer[engineer] = job_names
        headers = ['操作步骤序号', '子系统名称', '作业名称', '脚本名称', '依赖作业']
        file_path = os.path.join(OUTPUT_DIR, 'internal_jobs', f'{engineer}_internal_jobs.csv')
        write_csv_file(file_path, headers, data)
    
    cross_data, cross_files = generate_cross_engineering_jobs(ENGINEERS, all_jobs_by_engineer, CROSS_ENGINEER_JOBS_COUNT)
    # cross_jobs仅保留文件信息，不含作业名称
    cross_headers = ['操作步骤序号', '上游工程', '下游工程', '源文件名称', '目标文件名称']
    file_path = os.path.join(OUTPUT_DIR, 'cross_jobs', 'cross_engineer_jobs.csv')
    write_csv_file(file_path, cross_headers, cross_data)
    
    data = generate_projects(ENGINEERS)
    headers = ['project_name', 'application_system']
    file_path = os.path.join(OUTPUT_DIR, 'projects', 'projects.csv')
    write_csv_file(file_path, headers, data)
    
    # 合并内部文件和跨系统文件
    internal_files = generate_files_and_edges(ENGINEERS, all_jobs_by_engineer)
    all_files = internal_files + cross_files
    write_csv_file(os.path.join(OUTPUT_DIR, 'files', 'files.csv'), ['file_name', 'project_name', 'direction', 'job_name', 'file_category', 'description'], all_files)
    
    print("\n所有文件生成完成！")
    for eng, names in all_jobs_by_engineer.items():
        print(f"  {eng}: {len(names)} 个作业")
    print(f"  跨系统文件传递: {len(cross_data)} 条")
    print(f"  文件总数: {len(all_files)} (内部: {len(internal_files)}, 跨系统: {len(cross_files)})")


if __name__ == '__main__':
    main()
